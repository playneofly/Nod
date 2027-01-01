package com.nod.vpn.data.network

import com.nod.vpn.core.network.HttpValidationClassifier
import com.nod.vpn.core.network.HttpValidationOutcome
import com.nod.vpn.core.network.ProbeExpectation
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.parser.ConfigParser
import com.nod.vpn.data.xray.XrayConfigBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import javax.net.ssl.SSLException

object SubscriptionFetcher {

    sealed class FetchResult {
        data class Success(
            val configs: List<ServerConfigEntity>,
            val rawBody: String,
            val title: String?,
            val etag: String?,
            val lastModified: String?,
            val fetchedUrl: String,
            val notModified: Boolean = false
        ) : FetchResult()

        data class Error(val message: String) : FetchResult()
    }

    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024 // 4 MB hard cap against abusive responses
    private const val DEFAULT_MAX_CONFIGS = 300
    private const val MAX_REDIRECT_HOPS = 5

    fun isValidSubscriptionUrl(url: String): Boolean {
        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase() ?: return false
        return (scheme == "https" || scheme == "http") && !parsed.host.isNullOrBlank()
    }

    suspend fun fetch(
        url: String,
        subscriptionId: Long,
        etag: String? = null,
        lastModified: String? = null,
        useLocalTunnelProxy: Boolean = false,
        maxConfigs: Int = DEFAULT_MAX_CONFIGS
    ): FetchResult = withContext(Dispatchers.IO) {
        var currentUrl = url.trim()
        if (!isValidSubscriptionUrl(currentUrl)) {
            return@withContext FetchResult.Error("آدرس منبع نامعتبر است")
        }

        val proxy = if (useLocalTunnelProxy) {
            Proxy(
                Proxy.Type.HTTP,
                InetSocketAddress(XrayConfigBuilder.LOCAL_SOCKS_HOST, XrayConfigBuilder.LOCAL_HTTP_PORT)
            )
        } else {
            null
        }

        for (hop in 0..MAX_REDIRECT_HOPS) {
            var connection: HttpURLConnection? = null
            try {
                val endpoint = URI(currentUrl).toURL()
                val opened = if (proxy != null) endpoint.openConnection(proxy) else endpoint.openConnection()
                connection = (opened as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12_000
                    readTimeout = 18_000
                    // Follow redirects manually so http <-> https redirects work cleanly
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "Nod/2.0")
                    setRequestProperty("Accept", "text/plain, */*")
                    if (hop == 0 && !etag.isNullOrBlank()) {
                        setRequestProperty("If-None-Match", etag)
                    }
                    if (hop == 0 && !lastModified.isNullOrBlank()) {
                        setRequestProperty("If-Modified-Since", lastModified)
                    }
                }

                val statusCode = connection.responseCode
                val location = connection.getHeaderField("Location")

                if (statusCode in listOf(301, 302, 303, 307, 308)) {
                    if (location.isNullOrBlank()) {
                        return@withContext FetchResult.Error("ریدایرکت بدون آدرس مقصد (HTTP $statusCode)")
                    }
                    val nextUrl = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                    if (nextUrl == null || !isValidSubscriptionUrl(nextUrl)) {
                        return@withContext FetchResult.Error("آدرس ریدایرکت نامعتبر است (HTTP $statusCode)")
                    }
                    currentUrl = nextUrl
                    continue
                }

                if (statusCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return@withContext FetchResult.Success(
                        configs = emptyList(),
                        rawBody = "",
                        title = null,
                        etag = connection.getHeaderField("ETag") ?: etag,
                        lastModified = connection.getHeaderField("Last-Modified") ?: lastModified,
                        fetchedUrl = currentUrl,
                        notModified = true
                    )
                }

                val body = if (statusCode == HttpURLConnection.HTTP_OK) readLimitedUtf8(connection) else ""
                val classification = HttpValidationClassifier.classify(
                    statusCode = statusCode,
                    expectation = ProbeExpectation.SUBSCRIPTION_FEED,
                    contentType = connection.contentType,
                    bodySample = body.take(1024),
                    contentLength = connection.contentLengthLong,
                    locationHeader = location
                )

                if (!classification.isValid) {
                    return@withContext FetchResult.Error(classification.summaryFa)
                }

                val profileTitle = connection.getHeaderField("profile-title")
                    ?.let { raw ->
                        if (raw.startsWith("base64:", ignoreCase = true)) {
                            ConfigParser.decodeBase64Flexible(raw.substringAfter(":"))?.trim()
                        } else {
                            raw.trim()
                        }
                    }
                    ?.takeIf { it.isNotEmpty() && it.length <= 64 }

                val configs = ConfigParser.parseBatch(
                    rawInput = body,
                    subscriptionId = subscriptionId,
                    sourceId = "sub_$subscriptionId",
                    maxPoolSize = maxConfigs
                )
                return@withContext if (configs.isEmpty()) {
                    if (classification.outcome == HttpValidationOutcome.EMPTY_UNEXPECTED_BODY) {
                        FetchResult.Error("پاسخ منبع بدون محتوا بود (HTTP $statusCode)")
                    } else {
                        FetchResult.Error("هیچ کانفیگ امن و معتبری در پاسخ منبع نبود")
                    }
                } else {
                    FetchResult.Success(
                        configs = configs,
                        rawBody = body,
                        title = profileTitle,
                        etag = connection.getHeaderField("ETag"),
                        lastModified = connection.getHeaderField("Last-Modified"),
                        fetchedUrl = currentUrl
                    )
                }
            } catch (_: UnknownHostException) {
                return@withContext FetchResult.Error("خطای DNS در دسترسی به منبع")
            } catch (_: SSLException) {
                return@withContext FetchResult.Error("خطای TLS در ارتباط با منبع")
            } catch (e: Exception) {
                return@withContext FetchResult.Error(e.javaClass.simpleName + ": " + (e.message?.take(80) ?: "خطای شبکه"))
            } finally {
                connection?.disconnect()
            }
        }
        FetchResult.Error("تعداد تغییر مسیرهای منبع بیش از حد مجاز بود")
    }

    private fun readLimitedUtf8(connection: HttpURLConnection): String {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > MAX_RESPONSE_BYTES) break
                out.write(buffer, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
