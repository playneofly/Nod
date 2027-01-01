package com.nod.vpn.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

data class DnsCacheEntry(
    val host: String,
    val primaryIpv4: String,
    val allIps: List<String>,
    val latencyMs: Long,
    val expiresAtMs: Long
)

data class DnsResolveOutcome(
    val success: Boolean,
    val resolvedIp: String? = null,
    val latencyMs: Long = -1L,
    val fromCache: Boolean = false,
    val error: String? = null
)

data class ResolverBenchmark(
    val ip: String,
    val label: String,
    val reachable: Boolean,
    val latencyMs: Long
)

/**
 * Smart DNS Optimizer:
 * - Caches verified IPv4-preferred resolutions in memory (eliminating repeated blocking lookups).
 * - Benchmarks public + user resolvers to pick the lowest-latency reliable resolvers.
 * - Builds Xray DNS configuration with UseIPv4 strategy + in-core caching to avoid IPv6 stalls & DNS leaks.
 */
object SmartDnsManager {

    private const val CACHE_TTL_MS = 5L * 60_000L
    private const val RESOLVER_BENCHMARK_TTL_MS = 10L * 60_000L

    private val cache = ConcurrentHashMap<String, DnsCacheEntry>()

    @Volatile
    private var cachedResolverOrder: List<ResolverBenchmark> = emptyList()

    @Volatile
    private var lastBenchmarkAtMs: Long = 0L

    private val defaultResolvers = listOf(
        "1.1.1.1" to "Cloudflare",
        "8.8.8.8" to "Google",
        "1.0.0.1" to "Cloudflare-Alt",
        "9.9.9.9" to "Quad9",
        "208.67.222.222" to "OpenDNS"
    )

    suspend fun resolveHost(
        host: String,
        allowCache: Boolean = true
    ): DnsResolveOutcome = withContext(Dispatchers.IO) {
        val clean = host.trim('[', ']')
        if (clean.isBlank()) {
            return@withContext DnsResolveOutcome(false, error = "Empty host")
        }
        if (isNumericIp(clean)) {
            return@withContext DnsResolveOutcome(true, resolvedIp = clean, latencyMs = 0L, fromCache = true)
        }

        val now = System.currentTimeMillis()
        if (allowCache) {
            val cached = cache[clean.lowercase()]
            if (cached != null && now < cached.expiresAtMs) {
                return@withContext DnsResolveOutcome(
                    success = true,
                    resolvedIp = cached.primaryIpv4,
                    latencyMs = cached.latencyMs,
                    fromCache = true
                )
            }
        }

        val start = System.nanoTime()
        return@withContext try {
            val addresses = InetAddress.getAllByName(clean)
            val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            val ipv4 = addresses.firstOrNull { it is Inet4Address }?.hostAddress
            val fallback = addresses.firstOrNull()?.hostAddress
            val chosen = ipv4 ?: fallback
            if (chosen.isNullOrBlank()) {
                DnsResolveOutcome(false, latencyMs = elapsedMs, error = "No A/AAAA record for $clean")
            } else {
                cache[clean.lowercase()] = DnsCacheEntry(
                    host = clean.lowercase(),
                    primaryIpv4 = chosen,
                    allIps = addresses.mapNotNull { it.hostAddress }.distinct(),
                    latencyMs = elapsedMs,
                    expiresAtMs = now + CACHE_TTL_MS
                )
                DnsResolveOutcome(
                    success = true,
                    resolvedIp = chosen,
                    latencyMs = elapsedMs,
                    fromCache = false
                )
            }
        } catch (e: Exception) {
            val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            DnsResolveOutcome(
                success = false,
                latencyMs = elapsedMs,
                error = "${e.javaClass.simpleName}: ${e.message?.take(80).orEmpty()}"
            )
        }
    }

    suspend fun benchmarkResolvers(
        primaryDns: String,
        secondaryDns: String,
        forceRefresh: Boolean = false,
        timeoutMs: Int = 1500
    ): List<ResolverBenchmark> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedResolverOrder.isNotEmpty() && (now - lastBenchmarkAtMs) < RESOLVER_BENCHMARK_TTL_MS) {
            return@withContext cachedResolverOrder
        }

        val candidates = linkedMapOf<String, String>()
        primaryDns.trim().takeIf { isNumericIp(it) }?.let { candidates[it] = "Primary" }
        secondaryDns.trim().takeIf { isNumericIp(it) }?.let { candidates[it] = "Secondary" }
        defaultResolvers.forEach { (ip, label) -> candidates.putIfAbsent(ip, label) }

        val measured = coroutineScope {
            candidates.entries.map { (ip, label) ->
                async {
                    val socket = Socket()
                    val start = System.nanoTime()
                    val ok = try {
                        socket.connect(InetSocketAddress(ip, 53), timeoutMs)
                        true
                    } catch (_: Exception) {
                        false
                    } finally {
                        runCatching { socket.close() }
                    }
                    val ms = if (ok) ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L) else Long.MAX_VALUE
                    ResolverBenchmark(ip = ip, label = label, reachable = ok, latencyMs = ms)
                }
            }.awaitAll()
        }.sortedWith(compareByDescending<ResolverBenchmark> { it.reachable }.thenBy { it.latencyMs })

        cachedResolverOrder = measured
        lastBenchmarkAtMs = now
        measured
    }

    /**
     * Produces ordered Xray DNS server entries:
     * 1. Encrypted DoH over HTTPS/443 (works cleanly across proxies that block or throttle port 53)
     * 2. Fast UDP/53 resolvers + user custom DNS fallback
     */
    fun buildXrayDnsServers(primaryDns: String, secondaryDns: String): List<String> {
        val ordered = linkedSetOf<String>()
        // DoH over port 443 maintains pooled HTTP/2 connections through the proxy without port-53 drops;
        // numeric IPs avoid any bootstrap DNS dependency.
        ordered.add("https://1.1.1.1/dns-query")
        ordered.add("https://8.8.8.8/dns-query")
        ordered.add("https://dns.google/dns-query")

        val cleanPrimary = primaryDns.trim().takeIf { isNumericIp(it) }
        val cleanSecondary = secondaryDns.trim().takeIf { isNumericIp(it) }
        if (cleanPrimary != null) ordered.add(cleanPrimary)
        if (cleanSecondary != null) ordered.add(cleanSecondary)

        cachedResolverOrder
            .filter { it.reachable }
            .take(2)
            .forEach { ordered.add(it.ip) }

        ordered.add("1.1.1.1")
        ordered.add("8.8.8.8")
        return ordered.toList()
    }

    fun clearCache() {
        cache.clear()
        cachedResolverOrder = emptyList()
        lastBenchmarkAtMs = 0L
    }

    fun cacheSize(): Int = cache.size

    fun isNumericIp(host: String): Boolean {
        val clean = host.trim('[', ']')
        if (clean.isBlank()) return false
        if (clean.contains(":")) return true
        val parts = clean.split(".")
        return parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }
    }
}
