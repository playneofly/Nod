package com.nod.vpn.data.network

import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.parser.ConfigParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI

object SubscriptionFetcher {

    sealed class FetchResult {
        data class Success(val configs: List<ServerConfigEntity>, val title: String?) : FetchResult()
        data class Error(val message: String) : FetchResult()
    }

    fun isValidSubscriptionUrl(url: String): Boolean {
        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val scheme = parsed.scheme?.lowercase() ?: return false
        return (scheme == "http" || scheme == "https") && !parsed.host.isNullOrBlank()
    }

    suspend fun fetch(url: String, subscriptionId: Long): FetchResult = withContext(Dispatchers.IO) {
        val trimmed = url.trim()
        if (!isValidSubscriptionUrl(trimmed)) {
            return@withContext FetchResult.Error("آدرس اشتراک نامعتبر است")
        }

        var connection: HttpURLConnection? = null
        try {
            val endpoint = URI(trimmed).toURL()
            connection = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Nod/1.0")
                setRequestProperty("Accept", "*/*")
            }

            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                return@withContext FetchResult.Error("HTTP $statusCode")
            }

            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val profileTitle = connection.getHeaderField("profile-title")
                ?.let { raw ->
                    if (raw.startsWith("base64:", ignoreCase = true)) {
                        ConfigParser.decodeBase64Flexible(raw.substringAfter(":"))?.trim()
                    } else {
                        raw.trim()
                    }
                }
                ?.takeIf { it.isNotEmpty() }

            val configs = ConfigParser.parseBatch(body, subscriptionId = subscriptionId)
            if (configs.isEmpty()) {
                FetchResult.Error("هیچ کانفیگ معتبری در پاسخ اشتراک نبود")
            } else {
                FetchResult.Success(configs = configs, title = profileTitle)
            }
        } catch (e: Exception) {
            FetchResult.Error(e.localizedMessage ?: "خطای شبکه")
        } finally {
            connection?.disconnect()
        }
    }
}
