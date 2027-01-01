package com.nod.vpn.data.network

import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.parser.ConfigParser
import com.nod.vpn.data.xray.XrayConfigBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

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
        val trimmed = url.trim()
        if (!isValidSubscriptionUrl(trimmed)) {
            return@withContext FetchResult.Error("آدرس منبع نامعتبر است")
        }

        var connection: HttpURLConnection? = null
        try {
            val endpoint = URI(trimmed).toURL()
            val opened = if (useLocalTunnelProxy) {
                val proxy = Proxy(
                    Proxy.Type.HTTP,
                    InetSocketAddress(XrayConfigBuilder.LOCAL_SOCKS_HOST, XrayConfigBuilder.LOCAL_HTTP_PORT)
                )
                endpoint.openConnection(proxy)
            } else {
                endpoint.openConnection()
            }

            connection = (opened as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 18_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Nod/2.0")
                setRequestProperty("Accept", "text/plain, */*")
                if (!etag.isNullOrBlank()) {
                    setRequestProperty("If-None-Match", etag)
                }
                if (!lastModified.isNullOrBlank()) {
                    setRequestProperty("If-Modified-Since", lastModified)
                }
            }

            val statusCode = connection.responseCode
            if (statusCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return@withContext FetchResult.Success(
                    configs = emptyList(),
                    rawBody = "",
                    title = null,
                    etag = connection.getHeaderField("ETag") ?: etag,
                    lastModified = connection.getHeaderField("Last-Modified") ?: lastModified,
                    fetchedUrl = trimmed,
                    notModified = true
                )
            }

            if (statusCode !in 200..299) {
                return@withContext FetchResult.Error("HTTP $statusCode")
            }

            val body = readLimitedUtf8(connection)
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
            if (configs.isEmpty()) {
                FetchResult.Error("هیچ کانفیگ امن و معتبری در پاسخ منبع نبود")
            } else {
                FetchResult.Success(
                    configs = configs,
                    rawBody = body,
                    title = profileTitle,
                    etag = connection.getHeaderField("ETag"),
                    lastModified = connection.getHeaderField("Last-Modified"),
                    fetchedUrl = trimmed
                )
            }
        } catch (e: Exception) {
            FetchResult.Error(e.javaClass.simpleName + ": " + (e.message?.take(80) ?: "خطای شبکه"))
        } finally {
            connection?.disconnect()
        }
    }

    private fun readLimitedUtf8(connection: HttpURLConnection): String {
        val buffer = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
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
