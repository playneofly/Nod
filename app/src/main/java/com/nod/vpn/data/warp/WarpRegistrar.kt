package com.nod.vpn.data.warp

import com.nod.vpn.data.settings.WarpAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID

object WarpRegistrar {

    private const val REG_ENDPOINT = "https://api.cloudflareclient.com/v0a2158/reg"
    private const val CLIENT_VERSION = "a-6.10-2158"
    private const val DEFAULT_WARP_ENDPOINT = "162.159.192.1:2408"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    sealed class RegisterResult {
        data class Success(val account: WarpAccount) : RegisterResult()
        data class Error(val message: String) : RegisterResult()
    }

    suspend fun registerFreeAccount(): RegisterResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val keyPair = X25519KeyGen.generateKeyPair()
            val installId = UUID.randomUUID().toString().replace("-", "").take(22)
            val tos = DateTimeFormatter.ISO_OFFSET_DATE_TIME
                .withZone(ZoneOffset.UTC)
                .format(Instant.now())

            val payload = buildJsonObject {
                put("key", keyPair.publicKeyBase64)
                put("install_id", installId)
                put("fcm_token", "$installId:APA91b")
                put("tos", tos)
                put("model", "Android")
                put("serial_number", installId.take(16))
                put("locale", "fa_IR")
            }.toString()

            connection = (URI(REG_ENDPOINT).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("CF-Client-Version", CLIENT_VERSION)
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", "okhttp/3.12.1")
            }

            connection.outputStream.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                return@withContext RegisterResult.Error("پاسخ سرور WARP: HTTP $code")
            }

            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = json.parseToJsonElement(body).jsonObject
            val deviceId = root["id"]?.jsonPrimitive?.content.orEmpty()
            val token = root["token"]?.jsonPrimitive?.content.orEmpty()
            val cfg = root["config"]?.jsonObject ?: return@withContext RegisterResult.Error("پاسخ config ناقص بود")
            val iface = cfg["interface"]?.jsonObject?.get("addresses")?.jsonObject
            val addrV4 = iface?.get("v4")?.jsonPrimitive?.content ?: "172.16.0.2"
            val addrV6 = iface?.get("v6")?.jsonPrimitive?.content ?: "2606:4700:110:8a00::1"
            val peer = cfg["peers"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: return@withContext RegisterResult.Error("پاسخ peer ناقص بود")
            val peerPub = peer["public_key"]?.jsonPrimitive?.content.orEmpty()
            val peerHost = peer["endpoint"]?.jsonObject?.get("host")?.jsonPrimitive?.content
                ?.takeIf { it.isNotBlank() }
                ?: DEFAULT_WARP_ENDPOINT

            val clientIdB64 = cfg["client_id"]?.jsonPrimitive?.content.orEmpty()
            val reserved = decodeClientIdReserved(clientIdB64)

            if (peerPub.isBlank()) {
                return@withContext RegisterResult.Error("کلید عمومی peer در پاسخ نبود")
            }

            RegisterResult.Success(
                WarpAccount(
                    deviceId = deviceId,
                    privateKeyBase64 = keyPair.privateKeyBase64,
                    publicKeyBase64 = keyPair.publicKeyBase64,
                    peerPublicKeyBase64 = peerPub,
                    clientIpv4 = addrV4,
                    clientIpv6 = addrV6,
                    endpointHost = peerHost.substringBeforeLast(":").takeIf { it != peerHost } ?: peerHost,
                    endpointPort = peerHost.substringAfterLast(":", "2408").toIntOrNull() ?: 2408,
                    clientIdReserved = reserved.joinToString(","),
                    accessToken = token
                )
            )
        } catch (e: Exception) {
            RegisterResult.Error(e.javaClass.simpleName + ": " + (e.message?.take(80) ?: "خطا در ثبت‌نام WARP"))
        } finally {
            connection?.disconnect()
        }
    }

    internal fun decodeClientIdReserved(clientIdBase64: String): List<Int> {
        if (clientIdBase64.isBlank()) return emptyList()
        return runCatching {
            val bytes = Base64.getDecoder().decode(clientIdBase64.trim())
            if (bytes.size >= 3) {
                listOf(bytes[0].toInt() and 0xff, bytes[1].toInt() and 0xff, bytes[2].toInt() and 0xff)
            } else {
                emptyList()
            }
        }.getOrDefault(emptyList())
    }
}
