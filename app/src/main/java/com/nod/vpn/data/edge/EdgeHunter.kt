package com.nod.vpn.data.edge

import android.content.Context
import com.nod.vpn.data.model.EdgeScanResultEntity
import com.nod.vpn.data.xray.FragmentProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

@Serializable
data class CfPrefixesFile(
    val ipv4: List<String> = emptyList(),
    val ipv6: List<String> = emptyList(),
    val ports: List<Int> = listOf(443, 8443, 2053, 2083, 2087, 2096)
)

@Serializable
data class FragmentConfigDto(
    val id: String,
    val packets: String,
    val length: String,
    val interval: String
)

@Serializable
data class SniCandidatesFile(
    val snis: List<String> = emptyList(),
    val fingerprints: List<String> = listOf("chrome", "firefox", "safari", "randomized"),
    val fragmentProfiles: List<FragmentConfigDto> = emptyList()
)

data class EdgeScanProgress(
    val completed: Int,
    val total: Int,
    val reachableCount: Int,
    val bestMs: Long?
)

class EdgeHunter(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun loadCfPrefixes(): CfPrefixesFile = runCatching {
        val raw = context.assets.open("cf_prefixes.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        json.decodeFromString(CfPrefixesFile.serializer(), raw)
    }.getOrDefault(CfPrefixesFile())

    fun loadSniCandidates(): SniCandidatesFile = runCatching {
        val raw = context.assets.open("sni_candidates.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        json.decodeFromString(SniCandidatesFile.serializer(), raw)
    }.getOrDefault(SniCandidatesFile())

    fun loadFragmentProfiles(): List<FragmentProfile> =
        loadSniCandidates().fragmentProfiles.map {
            FragmentProfile(id = it.id, packets = it.packets, length = it.length, interval = it.interval)
        }

    suspend fun scanEdges(
        operatorKey: String,
        sni: String,
        port: Int = 443,
        maxCandidates: Int = 48,
        maxConcurrency: Int = 8,
        timeoutMs: Int = 1800,
        manualOverrides: List<String> = emptyList(),
        onProgress: (EdgeScanProgress) -> Unit = {}
    ): List<EdgeScanResultEntity> = coroutineScope {
        val prefixes = loadCfPrefixes().ipv4
        val expanded = expandSampledIpv4(prefixes, maxCandidates = maxCandidates)
        val candidates = (manualOverrides.map { it.trim() }.filter { isIpv4Literal(it) } + expanded)
            .distinct()
            .take(maxCandidates + manualOverrides.size)

        if (candidates.isEmpty()) return@coroutineScope emptyList()

        val sem = Semaphore(maxConcurrency.coerceIn(1, 10))
        val completed = AtomicInteger(0)
        val reachable = AtomicInteger(0)
        val bestMs = java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE)

        val results = candidates.map { ip ->
            async(Dispatchers.IO) {
                val res = sem.withPermit {
                    probeTlsEdge(ip = ip, port = port, sni = sni, operatorKey = operatorKey, timeoutMs = timeoutMs)
                }
                if (res != null) {
                    reachable.incrementAndGet()
                    bestMs.accumulateAndGet(res.handshakeMs) { prev, next -> if (next < prev) next else prev }
                }
                val done = completed.incrementAndGet()
                val currentBest = bestMs.get().takeIf { it != Long.MAX_VALUE }
                onProgress(EdgeScanProgress(done, candidates.size, reachable.get(), currentBest))
                res
            }
        }.awaitAll()

        results.filterNotNull().sortedWith(compareByDescending<EdgeScanResultEntity> { it.h2Reachable }.thenBy { it.handshakeMs })
    }

    private suspend fun probeTlsEdge(
        ip: String,
        port: Int,
        sni: String,
        operatorKey: String,
        timeoutMs: Int
    ): EdgeScanResultEntity? = withContext(Dispatchers.IO) {
        val rawSocket = Socket()
        try {
            val start = System.nanoTime()
            rawSocket.connect(InetSocketAddress(ip, port), timeoutMs)
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = (factory.createSocket(rawSocket, sni.ifBlank { ip }, port, true) as SSLSocket)
            ssl.soTimeout = timeoutMs
            val params = ssl.sslParameters
            if (sni.isNotBlank() && !isIpv4Literal(sni)) {
                runCatching { params.serverNames = listOf(SNIHostName(sni)) }
            }
            runCatching { params.applicationProtocols = arrayOf("h2", "http/1.1") }
            ssl.sslParameters = params
            ssl.startHandshake()
            val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            val alpn = runCatching { ssl.applicationProtocol }.getOrDefault("")
            ssl.close()
            EdgeScanResultEntity(
                ip = ip,
                port = port,
                operatorKey = operatorKey,
                handshakeMs = elapsedMs,
                h2Reachable = alpn == "h2",
                sni = sni.ifBlank { ip },
                scannedAt = System.currentTimeMillis()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            runCatching { rawSocket.close() }
            null
        }
    }

    companion object {
        /**
         * Deterministically samples valid IPv4 host addresses across official CIDRs
         * without allocating huge lists or inventing random unverified prefixes.
         */
        fun expandSampledIpv4(cidrs: List<String>, maxCandidates: Int = 48): List<String> {
            if (cidrs.isEmpty() || maxCandidates <= 0) return emptyList()
            val result = linkedSetOf<String>()
            val perPrefix = ((maxCandidates + cidrs.size - 1) / cidrs.size).coerceAtLeast(1)

            for ((cidrIndex, cidr) in cidrs.withIndex()) {
                val hosts = sampleFromSingleCidr(cidr, perPrefix, seedOffset = cidrIndex * 7 + 1)
                for (host in hosts) {
                    if (result.size >= maxCandidates) break
                    result.add(host)
                }
                if (result.size >= maxCandidates) break
            }
            return result.toList()
        }

        fun sampleFromSingleCidr(cidr: String, count: Int, seedOffset: Int = 1): List<String> {
            val parts = cidr.trim().split("/")
            if (parts.size != 2) return emptyList()
            val baseIp = ipv4ToLong(parts[0]) ?: return emptyList()
            val prefixLen = parts[1].toIntOrNull()?.takeIf { it in 8..30 } ?: return emptyList()
            val hostBits = 32 - prefixLen
            val mask = if (prefixLen == 0) 0L else (0xFFFFFFFFL shl hostBits) and 0xFFFFFFFFL
            val network = baseIp and mask
            val totalHosts = (1L shl hostBits) - 2L
            if (totalHosts <= 0L) return emptyList()

            val step = (totalHosts / count.coerceAtLeast(1)).coerceAtLeast(1L)
            val list = mutableListOf<String>()
            for (i in 0 until count) {
                val offset = ((i * step) + seedOffset.toLong()) % totalHosts
                val ip = network + 1L + offset
                list.add(longToIpv4(ip))
            }
            return list.distinct()
        }

        fun isIpv4Literal(text: String): Boolean {
            val parts = text.split(".")
            if (parts.size != 4) return false
            return parts.all { p ->
                val v = p.toIntOrNull()
                v != null && v in 0..255 && p == v.toString()
            }
        }

        private fun ipv4ToLong(ip: String): Long? {
            if (!isIpv4Literal(ip)) return null
            val parts = ip.split(".").map { it.toLong() }
            return (parts[0] shl 24) or (parts[1] shl 16) or (parts[2] shl 8) or parts[3]
        }

        private fun longToIpv4(value: Long): String {
            return listOf(
                (value ushr 24) and 0xFF,
                (value ushr 16) and 0xFF,
                (value ushr 8) and 0xFF,
                value and 0xFF
            ).joinToString(".")
        }
    }
}
