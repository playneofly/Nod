package com.nod.vpn.core.engine

import com.nod.vpn.core.diagnostics.DiagnosticCause
import com.nod.vpn.core.network.HttpValidationClassifier
import com.nod.vpn.core.network.HttpValidationOutcome
import com.nod.vpn.core.network.ProbeExpectation
import com.nod.vpn.data.xray.XrayConfigBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import javax.net.ssl.SSLException

data class Http204CheckResult(
    val passed: Boolean,
    val delayMs: Long = -1L,
    val httpCode: Int = -1,
    val failureReason: ProbeFailureReason = ProbeFailureReason.NONE,
    val diagnosticCause: DiagnosticCause = DiagnosticCause.NONE,
    val detail: String = ""
)

/**
 * Verifies real internet reachability THROUGH the active local proxy using standards-compliant
 * HTTP validation (distinguishing real HTTP 204 / empty 200 from HTML hijack or 3xx redirects).
 *
 * "Connected" may ONLY be displayed after this check returns passed = true.
 */
object ConnectivityVerifier {

    private val probeUrls = listOf(
        XrayConfigBuilder.DELAY_TEST_URL,
        "https://cp.cloudflare.com/generate_204",
        "https://connectivitycheck.gstatic.com/generate_204"
    )

    /**
     * Waits briefly for a local engine SOCKS/HTTP port to bind after engine.start()
     * so the initial HTTP 204 verification doesn't prematurely hit CONNECTION_REFUSED.
     */
    suspend fun waitForLocalPort(
        host: String = XrayConfigBuilder.LOCAL_SOCKS_HOST,
        port: Int,
        maxWaitMs: Long = 2200L,
        pollIntervalMs: Long = 100L
    ): Boolean = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val socket = Socket()
            val ok = try {
                socket.connect(InetSocketAddress(host, port), 200)
                true
            } catch (_: Exception) {
                false
            } finally {
                runCatching { socket.close() }
            }
            if (ok) return@withContext true
            delay(pollIntervalMs)
        }
        false
    }

    /**
     * Waits briefly for a local port to close after stopping an engine to avoid port collisions.
     */
    suspend fun waitForPortReleased(
        host: String = XrayConfigBuilder.LOCAL_SOCKS_HOST,
        port: Int,
        maxWaitMs: Long = 600L
    ): Boolean = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val socket = Socket()
            val inUse = try {
                socket.connect(InetSocketAddress(host, port), 120)
                true
            } catch (_: Exception) {
                false
            } finally {
                runCatching { socket.close() }
            }
            if (!inUse) return@withContext true
            delay(80L)
        }
        false
    }

    suspend fun verifyThroughLocalProxy(
        proxyType: Proxy.Type = Proxy.Type.HTTP,
        host: String = XrayConfigBuilder.LOCAL_SOCKS_HOST,
        port: Int = XrayConfigBuilder.LOCAL_HTTP_PORT,
        timeoutMs: Int = 5500,
        startupRetries: Int = 1
    ): Http204CheckResult = withContext(Dispatchers.IO) {
        val proxy = Proxy(proxyType, InetSocketAddress(host, port))
        var lastResult = Http204CheckResult(
            passed = false,
            failureReason = ProbeFailureReason.TIMEOUT,
            diagnosticCause = DiagnosticCause.TIMEOUT,
            detail = "timeout"
        )

        repeat(startupRetries + 1) { attempt ->
            if (attempt > 0) delay(350L)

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
                    val sample = if (code == HttpURLConnection.HTTP_OK) readSample(conn, 512) else ""
                    val classified = HttpValidationClassifier.classify(
                        statusCode = code,
                        expectation = ProbeExpectation.NO_CONTENT_204,
                        contentType = conn.contentType,
                        bodySample = sample,
                        contentLength = conn.contentLengthLong,
                        locationHeader = conn.getHeaderField("Location")
                    )
                    if (classified.isValid) {
                        return@withContext Http204CheckResult(
                            passed = true,
                            delayMs = elapsed,
                            httpCode = code,
                            detail = classified.technicalDetail
                        )
                    }
                    val cause = when (classified.outcome) {
                        HttpValidationOutcome.AUTH_OR_FORBIDDEN -> DiagnosticCause.AUTH_ERROR
                        HttpValidationOutcome.SERVER_ERROR -> DiagnosticCause.ROUTE_ERROR
                        HttpValidationOutcome.REDIRECT_3XX,
                        HttpValidationOutcome.SUSPECTED_PORTAL_OR_HIJACK -> DiagnosticCause.NETWORK_RESTRICTED
                        else -> DiagnosticCause.NETWORK_RESTRICTED
                    }
                    lastResult = Http204CheckResult(
                        passed = false,
                        delayMs = elapsed,
                        httpCode = code,
                        failureReason = ProbeFailureReason.HTTP_NOT_204,
                        diagnosticCause = cause,
                        detail = classified.technicalDetail
                    )
                } catch (_: SocketTimeoutException) {
                    lastResult = Http204CheckResult(
                        passed = false,
                        failureReason = ProbeFailureReason.TIMEOUT,
                        diagnosticCause = DiagnosticCause.TIMEOUT,
                        detail = "timeout"
                    )
                } catch (_: SSLException) {
                    lastResult = Http204CheckResult(
                        passed = false,
                        failureReason = ProbeFailureReason.TLS_RESET,
                        diagnosticCause = DiagnosticCause.TLS_ERROR,
                        detail = "tls_reset"
                    )
                } catch (_: ConnectException) {
                    lastResult = Http204CheckResult(
                        passed = false,
                        failureReason = ProbeFailureReason.CONNECTION_REFUSED,
                        diagnosticCause = DiagnosticCause.CORE_PORT_CONFLICT,
                        detail = "refused"
                    )
                } catch (e: Exception) {
                    lastResult = Http204CheckResult(
                        passed = false,
                        failureReason = ProbeFailureReason.CORE_ERROR,
                        diagnosticCause = DiagnosticCause.ROUTE_ERROR,
                        detail = e.javaClass.simpleName
                    )
                } finally {
                    conn?.disconnect()
                }
            }
            // Retry only on transient local startup refusal or timeout
            if (lastResult.failureReason != ProbeFailureReason.CONNECTION_REFUSED &&
                lastResult.failureReason != ProbeFailureReason.TIMEOUT
            ) {
                return@withContext lastResult
            }
        }
        lastResult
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
