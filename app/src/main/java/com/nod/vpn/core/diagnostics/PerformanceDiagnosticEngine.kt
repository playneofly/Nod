package com.nod.vpn.core.diagnostics

import com.nod.vpn.data.xray.XrayConfigBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.abs

enum class BottleneckType(val labelFa: String, val summaryFa: String) {
    HEALTHY("مسیر بهینه", "تأخیر و سرعت انتقال در وضعیت مطلوب قرار دارند."),
    DNS_BOTTLENECK("گلوگاه تفکیک نام (DNS)", "تفکیک نام دامنه زمان زیادی می‌برد؛ کش و DNS پرسرعت اعمال می‌شود."),
    TLS_HANDSHAKE_SLOW("تأخیر دست‌تکانی TLS", "برقراری رمزنگاری TLS کند است؛ مسیرهای Reality/Hysteria2 سریع‌تر هستند."),
    HIGH_TTFB_CONGESTION("ازدحام سرور / TTFB بالا", "دریافت اولین بایت از مقصد با تأخیر بالا انجام می‌شود."),
    LOW_DOWNLOAD_SPEED("محدودیت پهنای باند دانلود", "سرعت دانلود پایین‌تر از حد استاندارد برای وب‌گردی و اینستاگرام است."),
    LOW_UPLOAD_SPEED("محدودیت پهنای باند آپلود", "سرعت ارسال داده محدود است."),
    PACKET_LOSS_HIGH("افت بسته / نوسان بالا", "نوسان یا اتلاف بسته باعث بارگذاری ناقص صفحات می‌شود."),
    PARTIAL_DESTINATION_BLOCK("اختلال در برخی مقصدها", "بعضی مقصدهای وب (مثل گوگل یا اینستاگرام) پاسخ ناقص یا کند دارند.")
}

data class DestinationCheckResult(
    val name: String,
    val url: String,
    val reachable: Boolean,
    val httpCode: Int = -1,
    val ttfbMs: Long = -1L,
    val totalMs: Long = -1L,
    val note: String = ""
)

data class EndpointTransportMetrics(
    val dnsLatencyMs: Long = -1L,
    val tcpLatencyMs: Long = -1L,
    val tlsLatencyMs: Long = -1L,
    val resolvedIp: String? = null,
    val error: String? = null
)

data class TunnelPerformanceReport(
    val measuredAtMs: Long = System.currentTimeMillis(),
    val ttfbMs: Long = -1L,
    val httpResponseMs: Long = -1L,
    val downloadBps: Long = 0L,
    val uploadBps: Long = 0L,
    val packetLossPct: Float = 0f,
    val jitterMs: Long = 0L,
    val stabilityScore: Int = 0,
    val bottleneck: BottleneckType = BottleneckType.HEALTHY,
    val destinationChecks: List<DestinationCheckResult> = emptyList()
)

/**
 * Real Performance Diagnostic Engine.
 * Measures actual DNS, TCP, TLS, TTFB, download/upload throughput, packet loss,
 * and multi-destination web reachability (Google, Instagram, Telegram, Cloudflare)
 * without ever fabricating metrics.
 */
object PerformanceDiagnosticEngine {

    private val webDestinations = listOf(
        "Google Search" to "https://www.google.com/generate_204",
        "Instagram Web" to "https://www.instagram.com/robots.txt",
        "Telegram API" to "https://core.telegram.org/robots.txt",
        "HTTPS General" to "https://cp.cloudflare.com/generate_204"
    )

    suspend fun measureEndpointTransport(
        host: String,
        port: Int,
        sni: String,
        measureTls: Boolean,
        timeoutMs: Int = 2500
    ): EndpointTransportMetrics = withContext(Dispatchers.IO) {
        val dnsOutcome = com.nod.vpn.core.network.SmartDnsManager.resolveHost(host)
        if (!dnsOutcome.success || dnsOutcome.resolvedIp == null) {
            return@withContext EndpointTransportMetrics(
                dnsLatencyMs = dnsOutcome.latencyMs,
                error = dnsOutcome.error ?: "DNS failed"
            )
        }
        val ip = dnsOutcome.resolvedIp
        var tcpMs = -1L
        var tlsMs = -1L

        val socket = Socket()
        try {
            val tcpStart = System.nanoTime()
            socket.connect(InetSocketAddress(ip, port), timeoutMs)
            socket.soTimeout = timeoutMs
            tcpMs = ((System.nanoTime() - tcpStart) / 1_000_000L).coerceAtLeast(1L)

            if (measureTls) {
                val tlsStart = System.nanoTime()
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val ssl = factory.createSocket(socket, ip, port, true) as SSLSocket
                val targetSni = sni.takeIf { it.isNotBlank() && !com.nod.vpn.core.network.SmartDnsManager.isNumericIp(it) } ?: host
                if (!com.nod.vpn.core.network.SmartDnsManager.isNumericIp(targetSni)) {
                    ssl.sslParameters = SSLParameters().apply {
                        serverNames = listOf(SNIHostName(targetSni))
                        applicationProtocols = arrayOf("h2", "http/1.1")
                    }
                }
                ssl.startHandshake()
                tlsMs = ((System.nanoTime() - tlsStart) / 1_000_000L).coerceAtLeast(1L)
                runCatching { ssl.close() }
            }
            EndpointTransportMetrics(
                dnsLatencyMs = dnsOutcome.latencyMs,
                tcpLatencyMs = tcpMs,
                tlsLatencyMs = tlsMs,
                resolvedIp = ip
            )
        } catch (e: Exception) {
            EndpointTransportMetrics(
                dnsLatencyMs = dnsOutcome.latencyMs,
                tcpLatencyMs = tcpMs,
                tlsLatencyMs = tlsMs,
                resolvedIp = ip,
                error = "${e.javaClass.simpleName}: ${e.message?.take(80).orEmpty()}"
            )
        } finally {
            runCatching { socket.close() }
        }
    }

    /**
     * Benchmarks an active VPN tunnel via its local HTTP/SOCKS proxy.
     */
    suspend fun benchmarkActiveTunnel(
        proxyType: Proxy.Type = Proxy.Type.HTTP,
        proxyHost: String = XrayConfigBuilder.LOCAL_SOCKS_HOST,
        proxyPort: Int = XrayConfigBuilder.LOCAL_HTTP_PORT,
        includeThroughputTest: Boolean = true,
        timeoutMs: Int = 6000
    ): TunnelPerformanceReport = withContext(Dispatchers.IO) {
        val proxy = Proxy(proxyType, InetSocketAddress(proxyHost, proxyPort))

        // 1. Multi-destination reachability & TTFB (Google, Instagram, Telegram, Cloudflare)
        val destinations = coroutineScope {
            webDestinations.map { (name, url) ->
                async { probeDestination(proxy, name, url, timeoutMs) }
            }.awaitAll()
        }

        // 2. Packet loss & jitter estimate using 3 lightweight probes
        val rtts = mutableListOf<Long>()
        var failures = 0
        repeat(3) {
            val res = probeDestination(proxy, "RTT", XrayConfigBuilder.DELAY_TEST_URL, timeoutMs = 4000)
            if (res.reachable && res.ttfbMs > 0L) rtts.add(res.ttfbMs) else failures++
        }
        val lossPct = (failures * 100f) / 3f
        val jitterMs = if (rtts.size >= 2) {
            rtts.zipWithNext { a, b -> abs(a - b) }.average().toLong()
        } else {
            0L
        }

        // 3. Bounded real download & upload throughput tests (when requested)
        val dlBps = if (includeThroughputTest) measureDownloadThroughput(proxy, timeoutMs = 7000) else 0L
        val ulBps = if (includeThroughputTest) measureUploadThroughput(proxy, timeoutMs = 6000) else 0L

        val reachableTtfbs = destinations.filter { it.reachable && it.ttfbMs > 0L }.map { it.ttfbMs }
        val medianTtfb = if (reachableTtfbs.isNotEmpty()) reachableTtfbs.sorted()[reachableTtfbs.size / 2] else -1L
        val avgTotal = destinations.filter { it.reachable && it.totalMs > 0L }.map { it.totalMs }.average().takeIf { !it.isNaN() }?.toLong() ?: -1L

        val stability = computeStabilityScore(medianTtfb, lossPct, jitterMs, destinations)
        val bottleneck = diagnoseBottleneck(medianTtfb, dlBps, ulBps, lossPct, destinations)

        TunnelPerformanceReport(
            ttfbMs = medianTtfb,
            httpResponseMs = avgTotal,
            downloadBps = dlBps,
            uploadBps = ulBps,
            packetLossPct = lossPct,
            jitterMs = jitterMs,
            stabilityScore = stability,
            bottleneck = bottleneck,
            destinationChecks = destinations
        )
    }

    fun diagnoseBottleneck(
        ttfbMs: Long,
        downloadBps: Long,
        uploadBps: Long,
        packetLossPct: Float,
        destinations: List<DestinationCheckResult>
    ): BottleneckType {
        val reachableCount = destinations.count { it.reachable }
        if (destinations.isNotEmpty() && reachableCount in 1 until destinations.size) {
            return BottleneckType.PARTIAL_DESTINATION_BLOCK
        }
        if (packetLossPct >= 25f) return BottleneckType.PACKET_LOSS_HIGH
        if (ttfbMs > 1800L || ttfbMs <= 0L) return BottleneckType.HIGH_TTFB_CONGESTION
        if (downloadBps in 1L until 250_000L) return BottleneckType.LOW_DOWNLOAD_SPEED
        if (uploadBps in 1L until 80_000L) return BottleneckType.LOW_UPLOAD_SPEED
        return BottleneckType.HEALTHY
    }

    private fun computeStabilityScore(
        ttfbMs: Long,
        lossPct: Float,
        jitterMs: Long,
        destinations: List<DestinationCheckResult>
    ): Int {
        if (ttfbMs <= 0L) return 0
        var score = 100
        score -= (lossPct * 0.7f).toInt()
        if (ttfbMs > 1200L) score -= 25 else if (ttfbMs > 600L) score -= 12
        if (jitterMs > 250L) score -= 15 else if (jitterMs > 100L) score -= 6
        val failedDest = destinations.count { !it.reachable }
        score -= failedDest * 15
        return score.coerceIn(0, 100)
    }

    private fun probeDestination(
        proxy: Proxy,
        name: String,
        urlStr: String,
        timeoutMs: Int
    ): DestinationCheckResult {
        var conn: HttpURLConnection? = null
        val start = System.nanoTime()
        return try {
            conn = (URI(urlStr).toURL().openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Nod/2.0")
            }
            val code = conn.responseCode
            val ttfb = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            if (code == 200) {
                runCatching { conn.inputStream?.use { it.read(ByteArray(1024)) } }
            }
            val total = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            val ok = code in 200..399
            DestinationCheckResult(
                name = name,
                url = urlStr,
                reachable = ok,
                httpCode = code,
                ttfbMs = ttfb,
                totalMs = total,
                note = "HTTP $code"
            )
        } catch (e: Exception) {
            DestinationCheckResult(
                name = name,
                url = urlStr,
                reachable = false,
                note = e.javaClass.simpleName
            )
        } finally {
            conn?.disconnect()
        }
    }

    private fun measureDownloadThroughput(proxy: Proxy, timeoutMs: Int): Long {
        val urls = listOf(
            "https://speed.cloudflare.com/__down?bytes=262144",
            "https://www.google.com/images/branding/googlelogo/2x/googlelogo_color_272x92dp.png"
        )
        for (url in urls) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URI(url).toURL().openConnection(proxy) as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    useCaches = false
                }
                if (conn.responseCode !in 200..299) continue
                val startNs = System.nanoTime()
                var totalBytes = 0L
                val buffer = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        totalBytes += read
                        if (totalBytes >= 512 * 1024) break
                    }
                }
                val elapsedNs = (System.nanoTime() - startNs).coerceAtLeast(1_000_000L)
                if (totalBytes >= 4096L) {
                    return (totalBytes * 1_000_000_000L) / elapsedNs
                }
            } catch (_: Exception) {
                // try fallback
            } finally {
                conn?.disconnect()
            }
        }
        return 0L
    }

    private fun measureUploadThroughput(proxy: Proxy, timeoutMs: Int): Long {
        var conn: HttpURLConnection? = null
        return try {
            val payload = ByteArray(64 * 1024) { 0x4E }
            conn = (URI("https://speed.cloudflare.com/__up").toURL().openConnection(proxy) as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                useCaches = false
                setFixedLengthStreamingMode(payload.size)
                setRequestProperty("Content-Type", "application/octet-stream")
            }
            val startNs = System.nanoTime()
            conn.outputStream.use { out ->
                out.write(payload)
                out.flush()
            }
            val code = conn.responseCode
            val elapsedNs = (System.nanoTime() - startNs).coerceAtLeast(1_000_000L)
            if (code in 200..299) {
                (payload.size.toLong() * 1_000_000_000L) / elapsedNs
            } else {
                0L
            }
        } catch (_: Exception) {
            0L
        } finally {
            conn?.disconnect()
        }
    }
}
