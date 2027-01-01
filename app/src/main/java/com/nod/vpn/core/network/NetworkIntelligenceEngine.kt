package com.nod.vpn.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

enum class NetworkTransportType(val labelFa: String) {
    NONE("قطع"),
    WIFI("وای‌فای"),
    CELLULAR("دیتای موبایل"),
    ETHERNET("اترنت"),
    OTHER("سایر")
}

enum class NetworkEnvironment(val labelFa: String) {
    UNKNOWN("در حال بررسی شبکه"),
    GLOBAL_INTERNET("اینترنت بین‌الملل در دسترس"),
    IRAN_INTRANET_ONLY("اینترنت داخلی در دسترس"),
    CAPTIVE_PORTAL_OR_RESTRICTED("محدودیت شبکه یا Captive Portal"),
    DNS_FAILURE("خطای DNS"),
    NO_DESTINATION_ACCESS("متصل بدون دسترسی به مقصد"),
    OFFLINE("آفلاین — بدون اتصال شبکه")
}

data class NetworkSnapshot(
    val transport: NetworkTransportType = NetworkTransportType.NONE,
    val environment: NetworkEnvironment = NetworkEnvironment.UNKNOWN,
    val hasActiveInterface: Boolean = false,
    val dnsHealthy: Boolean = false,
    val dnsPoisonDetected: Boolean = false,
    val intranetReachable: Boolean = false,
    val globalInternetReachable: Boolean = false,
    val captivePortalDetected: Boolean = false,
    val intranetLatencyMs: Long? = null,
    val globalLatencyMs: Long? = null,
    val measuredAtEpochMs: Long = System.currentTimeMillis(),
    val detailFa: String = ""
) {
    val isUnstable: Boolean
        get() = hasActiveInterface && (
            (globalLatencyMs ?: 0L) > 2500L ||
                (intranetLatencyMs ?: 0L) > 2500L ||
                environment == NetworkEnvironment.CAPTIVE_PORTAL_OR_RESTRICTED
            )
}

/**
 * Real Network Intelligence Engine.
 * Independently evaluates:
 * - Physical transport (Wi-Fi / Mobile Data / Offline)
 * - DNS health & sinkhole/hijack detection (e.g., 10.10.34.x)
 * - Iran National Network (Intranet) reachability using legitimate domestic endpoints
 * - Global Internet reachability using real HTTP 204 endpoints
 */
object NetworkIntelligenceEngine {

    private val domesticTargets = listOf(
        "https://www.aparat.com/" to "www.aparat.com",
        "https://www.digikala.com/" to "www.digikala.com",
        "https://shaparak.ir/" to "shaparak.ir"
    )

    private val global204Targets = listOf(
        "https://www.gstatic.com/generate_204",
        "https://cp.cloudflare.com/generate_204"
    )

    private val dnsCheckDomains = listOf(
        "www.cloudflare.com",
        "www.google.com"
    )

    /**
     * Known filtering/sinkhole prefixes commonly returned by DNS hijacking in Iran.
     */
    fun isSinkholeIp(ip: String): Boolean {
        return ip.startsWith("10.10.34.") || ip.startsWith("10.10.35.") || ip == "0.0.0.0" || ip == "127.0.0.1"
    }

    /**
     * Pure classification function (fully unit-testable without Android dependencies).
     */
    fun classifyEnvironment(
        hasActiveInterface: Boolean,
        dnsResolvedAny: Boolean,
        dnsPoisonDetected: Boolean,
        intranetReachable: Boolean,
        globalReachable: Boolean,
        captivePortalDetected: Boolean
    ): NetworkEnvironment = when {
        !hasActiveInterface -> NetworkEnvironment.OFFLINE
        captivePortalDetected && !globalReachable -> NetworkEnvironment.CAPTIVE_PORTAL_OR_RESTRICTED
        globalReachable -> NetworkEnvironment.GLOBAL_INTERNET
        intranetReachable -> NetworkEnvironment.IRAN_INTRANET_ONLY
        dnsPoisonDetected -> NetworkEnvironment.CAPTIVE_PORTAL_OR_RESTRICTED
        !dnsResolvedAny -> NetworkEnvironment.DNS_FAILURE
        else -> NetworkEnvironment.NO_DESTINATION_ACCESS
    }

    suspend fun assess(context: Context, timeoutMs: Int = 3500): NetworkSnapshot = withContext(Dispatchers.IO) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }

        val transport = when {
            caps == null -> NetworkTransportType.NONE
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkTransportType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkTransportType.CELLULAR
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkTransportType.ETHERNET
            else -> NetworkTransportType.OTHER
        }

        val hasInterface = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (!hasInterface) {
            return@withContext NetworkSnapshot(
                transport = transport,
                environment = NetworkEnvironment.OFFLINE,
                hasActiveInterface = false,
                detailFa = "هیچ رابط شبکه‌ای متصل نیست"
            )
        }

        coroutineScope {
            val dnsDeferred = async { checkDnsHealth() }
            val intranetDeferred = async { checkDomesticIntranet(timeoutMs) }
            val globalDeferred = async { checkGlobalInternet(timeoutMs) }

            val (dnsHealthy, dnsPoison) = dnsDeferred.await()
            val (intranetOk, intranetMs) = intranetDeferred.await()
            val (globalOk, globalMs, portalHit) = globalDeferred.await()

            val env = classifyEnvironment(
                hasActiveInterface = true,
                dnsResolvedAny = dnsHealthy || intranetOk || globalOk,
                dnsPoisonDetected = dnsPoison,
                intranetReachable = intranetOk,
                globalReachable = globalOk,
                captivePortalDetected = portalHit
            )

            val detail = when (env) {
                NetworkEnvironment.GLOBAL_INTERNET -> "دسترسی مستقیم به اینترنت بین‌الملل برقرار است"
                NetworkEnvironment.IRAN_INTRANET_ONLY -> "فقط شبکه داخلی ایران پاسخ می‌دهد — نیازمند مسیر تونل فعال"
                NetworkEnvironment.CAPTIVE_PORTAL_OR_RESTRICTED -> "پاسخ ریدایرکت یا DNS آلوده تشخیص داده شد"
                NetworkEnvironment.DNS_FAILURE -> "تفکیک نام دامنه‌ها ناموفق بود"
                NetworkEnvironment.NO_DESTINATION_ACCESS -> "شبکه متصل است اما دسترسی واقعی به مقصد وجود ندارد"
                NetworkEnvironment.OFFLINE -> "اتصال شبکه برقرار نیست"
                NetworkEnvironment.UNKNOWN -> "در حال ارزیابی"
            }

            NetworkSnapshot(
                transport = transport,
                environment = env,
                hasActiveInterface = true,
                dnsHealthy = dnsHealthy,
                dnsPoisonDetected = dnsPoison,
                intranetReachable = intranetOk,
                globalInternetReachable = globalOk,
                captivePortalDetected = portalHit,
                intranetLatencyMs = intranetMs,
                globalLatencyMs = globalMs,
                detailFa = detail
            )
        }
    }

    private fun checkDnsHealth(): Pair<Boolean, Boolean> {
        var resolvedAny = false
        var poisonDetected = false
        for (domain in dnsCheckDomains) {
            runCatching {
                val addrs = InetAddress.getAllByName(domain)
                if (addrs.isNotEmpty()) {
                    resolvedAny = true
                    if (addrs.any { isSinkholeIp(it.hostAddress.orEmpty()) }) {
                        poisonDetected = true
                    }
                }
            }
        }
        return resolvedAny to poisonDetected
    }

    private fun checkDomesticIntranet(timeoutMs: Int): Pair<Boolean, Long?> {
        for ((urlStr, host) in domesticTargets) {
            var conn: HttpURLConnection? = null
            val start = System.nanoTime()
            try {
                conn = (URI(urlStr).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    instanceFollowRedirects = true
                    useCaches = false
                    setRequestProperty("Connection", "close")
                }
                val code = conn.responseCode
                val ms = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                if (code in 200..399) {
                    return true to ms
                }
            } catch (_: Exception) {
                // Fall back to direct TCP 443 reachability check for domestic host
                val tcpMs = tcpPing(host, 443, timeoutMs)
                if (tcpMs != null) return true to tcpMs
            } finally {
                conn?.disconnect()
            }
        }
        return false to null
    }

    private data class GlobalProbeResult(val ok: Boolean, val latencyMs: Long?, val portalDetected: Boolean)

    private fun checkGlobalInternet(timeoutMs: Int): GlobalProbeResult {
        var portalDetected = false
        for (urlStr in global204Targets) {
            var conn: HttpURLConnection? = null
            val start = System.nanoTime()
            try {
                conn = (URI(urlStr).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    instanceFollowRedirects = false
                    useCaches = false
                    setRequestProperty("Connection", "close")
                }
                val code = conn.responseCode
                val ms = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                val bodySample = if (code == 200) readSample(conn, 512) else ""
                val result = HttpValidationClassifier.classify(
                    statusCode = code,
                    expectation = ProbeExpectation.NO_CONTENT_204,
                    contentType = conn.contentType,
                    bodySample = bodySample,
                    contentLength = conn.contentLengthLong,
                    locationHeader = conn.getHeaderField("Location")
                )
                if (result.isValid) {
                    return GlobalProbeResult(ok = true, latencyMs = ms, portalDetected = false)
                }
                if (result.outcome == HttpValidationOutcome.REDIRECT_3XX ||
                    result.outcome == HttpValidationOutcome.SUSPECTED_PORTAL_OR_HIJACK
                ) {
                    portalDetected = true
                }
            } catch (_: Exception) {
                // continue to next endpoint
            } finally {
                conn?.disconnect()
            }
        }
        return GlobalProbeResult(ok = false, latencyMs = null, portalDetected = portalDetected)
    }

    private fun tcpPing(host: String, port: Int, timeoutMs: Int): Long? {
        val socket = Socket()
        return try {
            val start = System.nanoTime()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun readSample(conn: HttpURLConnection, maxBytes: Int): String = runCatching {
        val stream = conn.inputStream ?: return@runCatching ""
        val out = ByteArrayOutputStream()
        val buf = ByteArray(256)
        stream.use { input ->
            var total = 0
            while (total < maxBytes) {
                val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
        }
        out.toString(Charsets.UTF_8.name())
    }.getOrDefault("")
}
