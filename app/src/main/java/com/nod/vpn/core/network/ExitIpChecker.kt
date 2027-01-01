package com.nod.vpn.core.network

import com.nod.vpn.core.intelligence.EndpointIntelligence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

data class ExitIpInfo(
    val ip: String,
    val countryCode: String,
    val countryNameFa: String,
    val countryFlag: String,
    val isp: String = ""
)

/**
 * Verifies the real exit IP and country strictly through the active local tunnel proxy.
 * Never persists the IP, never logs it remotely, and never guesses/fabricates a country.
 */
object ExitIpChecker {

    private val json = Json { ignoreUnknownKeys = true }

    private val endpoints = listOf(
        "https://ipwho.is/",
        "https://api.ip.sb/geoip",
        "https://ipapi.co/json/"
    )

    suspend fun fetchThroughLocalProxy(
        proxyType: Proxy.Type = Proxy.Type.HTTP,
        host: String = "127.0.0.1",
        port: Int = 10809,
        timeoutMs: Int = 5500
    ): ExitIpInfo? = withContext(Dispatchers.IO) {
        val proxy = Proxy(proxyType, InetSocketAddress(host, port))
        for (endpoint in endpoints) {
            val info = runCatching { queryEndpoint(endpoint, proxy, timeoutMs) }.getOrNull()
            if (info != null) return@withContext info
        }
        null
    }

    private fun queryEndpoint(endpoint: String, proxy: Proxy, timeoutMs: Int): ExitIpInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "curl/8.5.0")
            }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use {
                it.readText().take(4096)
            }
            parseGeoJson(body)
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Parses GeoIP JSON responses from ipwho.is, api.ip.sb/geoip, and ipapi.co/json/.
     */
    fun parseGeoJson(rawJson: String): ExitIpInfo? {
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        // ipwho.is returns {"success": false} on failure
        obj["success"]?.jsonPrimitive?.booleanOrNull?.let { ok ->
            if (!ok) return null
        }

        val ip = obj.stringField("ip")?.trim().orEmpty()
        if (ip.isBlank() || ip.length > 64) return null

        val rawCode = (
            obj.stringField("country_code")
                ?: obj.stringField("countryCode")
                ?: obj.stringField("country_iso")
                ?: obj.stringField("country")?.takeIf { it.length == 2 }
            )?.trim()?.uppercase().orEmpty()

        val info = if (rawCode.length == 2 && rawCode.all { it in 'A'..'Z' }) {
            EndpointIntelligence.countryByCode(rawCode)
        } else {
            null
        }

        val fallbackName = obj.stringField("country_name")
            ?: obj.stringField("country")
            ?: rawCode.ifBlank { "نامشخص" }

        val flag = info?.flag ?: if (rawCode.length == 2 && rawCode.all { it in 'A'..'Z' }) {
            countryCodeToFlag(rawCode)
        } else {
            "🌍"
        }

        val isp = (
            obj["connection"]?.let { runCatching { it.jsonObject.stringField("isp") ?: it.jsonObject.stringField("org") }.getOrNull() }
                ?: obj.stringField("isp")
                ?: obj.stringField("organization")
                ?: obj.stringField("org")
            ).orEmpty()

        return ExitIpInfo(
            ip = ip,
            countryCode = rawCode,
            countryNameFa = info?.nameFa ?: fallbackName,
            countryFlag = flag,
            isp = isp
        )
    }

    private fun JsonObject.stringField(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

    private fun countryCodeToFlag(iso2: String): String {
        val base = 0x1F1E6
        val first = base + (iso2[0] - 'A')
        val second = base + (iso2[1] - 'A')
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }
}
