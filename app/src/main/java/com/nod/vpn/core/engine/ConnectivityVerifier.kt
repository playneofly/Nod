package com.nod.vpn.core.engine

import com.nod.vpn.data.xray.XrayConfigBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URI
import javax.net.ssl.SSLException

data class Http204CheckResult(
    val passed: Boolean,
    val delayMs: Long = -1L,
    val httpCode: Int = -1,
    val failureReason: ProbeFailureReason = ProbeFailureReason.NONE,
    val detail: String = ""
)

/**
 * Verifies real internet reachability THROUGH the active local proxy (HTTP 204).
 * "Connected" may ONLY be displayed after this check returns passed = true.
 */
object ConnectivityVerifier {

    private val probeUrls = listOf(
        XrayConfigBuilder.DELAY_TEST_URL,
        "https://cp.cloudflare.com/generate_204"
    )

    suspend fun verifyThroughLocalProxy(
        proxyType: Proxy.Type = Proxy.Type.HTTP,
        host: String = XrayConfigBuilder.LOCAL_SOCKS_HOST,
        port: Int = XrayConfigBuilder.LOCAL_HTTP_PORT,
        timeoutMs: Int = 5500
    ): Http204CheckResult = withContext(Dispatchers.IO) {
        val proxy = Proxy(proxyType, InetSocketAddress(host, port))
        var lastResult = Http204CheckResult(false, failureReason = ProbeFailureReason.TIMEOUT)

        for (urlStr in probeUrls) {
            var conn: HttpURLConnection? = null
            val start = System.nanoTime()
            try {
                conn = (URI(urlStr).toURL().openConnection(proxy) as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = timeoutMs
                    readTimeout = timeoutMs
                    instanceFollowRedirects = false
                    useCaches = false
                    setRequestProperty("Connection", "close")
                }
                val code = conn.responseCode
                val elapsed = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                if (code == HttpURLConnection.HTTP_NO_CONTENT || code == HttpURLConnection.HTTP_OK) {
                    return@withContext Http204CheckResult(
                        passed = true,
                        delayMs = elapsed,
                        httpCode = code
                    )
                }
                lastResult = Http204CheckResult(
                    passed = false,
                    delayMs = elapsed,
                    httpCode = code,
                    failureReason = ProbeFailureReason.HTTP_NOT_204,
                    detail = "HTTP $code"
                )
            } catch (_: SocketTimeoutException) {
                lastResult = Http204CheckResult(
                    passed = false,
                    failureReason = ProbeFailureReason.TIMEOUT,
                    detail = "timeout"
                )
            } catch (_: SSLException) {
                lastResult = Http204CheckResult(
                    passed = false,
                    failureReason = ProbeFailureReason.TLS_RESET,
                    detail = "tls_reset"
                )
            } catch (_: ConnectException) {
                lastResult = Http204CheckResult(
                    passed = false,
                    failureReason = ProbeFailureReason.CONNECTION_REFUSED,
                    detail = "refused"
                )
            } catch (e: Exception) {
                lastResult = Http204CheckResult(
                    passed = false,
                    failureReason = ProbeFailureReason.CORE_ERROR,
                    detail = e.javaClass.simpleName
                )
            } finally {
                conn?.disconnect()
            }
        }
        lastResult
    }
}
