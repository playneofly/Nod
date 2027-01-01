package com.nod.vpn.data.parser

import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

object ConfigParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val supportedSchemes = listOf("vless://", "vmess://", "trojan://", "ss://")

    fun parseBatch(rawInput: String, subscriptionId: Long? = null): List<ServerConfigEntity> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return emptyList()

        val directMatches = extractLines(trimmed)
        if (directMatches.isNotEmpty()) {
            return directMatches
                .mapNotNull { parseSingle(it, subscriptionId) }
                .distinctBy { it.rawUri }
        }

        val decoded = decodeBase64Flexible(trimmed) ?: return emptyList()
        return extractLines(decoded)
            .mapNotNull { parseSingle(it, subscriptionId) }
            .distinctBy { it.rawUri }
    }

    fun parseSingle(rawUri: String, subscriptionId: Long? = null): ServerConfigEntity? {
        val uri = rawUri.trim()
        return when {
            uri.startsWith("vless://", ignoreCase = true) -> parseStandardUri(uri, Protocol.VLESS, subscriptionId)
            uri.startsWith("trojan://", ignoreCase = true) -> parseStandardUri(uri, Protocol.TROJAN, subscriptionId)
            uri.startsWith("vmess://", ignoreCase = true) -> parseVmess(uri, subscriptionId)
            uri.startsWith("ss://", ignoreCase = true) -> parseShadowsocks(uri, subscriptionId)
            else -> null
        }
    }

    private fun extractLines(text: String): List<String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { line ->
                supportedSchemes.any { scheme -> line.startsWith(scheme, ignoreCase = true) }
            }
            .toList()

    private fun parseStandardUri(
        rawUri: String,
        protocol: Protocol,
        subscriptionId: Long?
    ): ServerConfigEntity? {
        return runCatching {
            val normalized = sanitizeUriForJava(rawUri)
            val parsed = URI(normalized)
            val host = parsed.host?.trim('[', ']') ?: return null
            val port = parsed.port
            if (host.isBlank() || port !in 1..65535) return null
            val userInfo = parsed.rawUserInfo ?: return null
            if (userInfo.isBlank()) return null

            val remark = parsed.rawFragment
                ?.takeIf { it.isNotBlank() }
                ?.let { urlDecode(it) }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "${protocol.label} $host:$port"

            ServerConfigEntity(
                name = remark,
                protocol = protocol.name,
                address = host,
                port = port,
                rawUri = rawUri,
                subscriptionId = subscriptionId
            )
        }.getOrNull()
    }

    private fun parseVmess(rawUri: String, subscriptionId: Long?): ServerConfigEntity? {
        return runCatching {
            val payload = rawUri.substringAfter("://").substringBefore("#").trim()
            val decoded = decodeBase64Flexible(payload) ?: return null
            val obj = json.parseToJsonElement(decoded).jsonObject
            val host = obj["add"]?.jsonPrimitive?.content?.trim().orEmpty()
            val port = obj["port"]?.jsonPrimitive?.intOrNull
                ?: obj["port"]?.jsonPrimitive?.content?.toIntOrNull()
                ?: return null
            val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (host.isBlank() || port !in 1..65535 || id.isBlank()) return null

            val remark = obj["ps"]?.jsonPrimitive?.content?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "VMess $host:$port"

            ServerConfigEntity(
                name = remark,
                protocol = Protocol.VMESS.name,
                address = host,
                port = port,
                rawUri = rawUri,
                subscriptionId = subscriptionId
            )
        }.getOrNull()
    }

    private fun parseShadowsocks(rawUri: String, subscriptionId: Long?): ServerConfigEntity? {
        return runCatching {
            val withoutScheme = rawUri.substringAfter("://")
            val remarkPart = withoutScheme.substringAfter("#", missingDelimiterValue = "")
            val mainPart = withoutScheme.substringBefore("#").substringBefore("?").trim()
            if (mainPart.isEmpty()) return null

            val hostPort: String
            val credentials: String
            if (mainPart.contains("@")) {
                val userPart = mainPart.substringBeforeLast("@")
                hostPort = mainPart.substringAfterLast("@")
                credentials = if (userPart.contains(":")) {
                    urlDecode(userPart)
                } else {
                    decodeBase64Flexible(urlDecode(userPart)) ?: return null
                }
            } else {
                val decodedAll = decodeBase64Flexible(mainPart) ?: return null
                if (!decodedAll.contains("@")) return null
                credentials = decodedAll.substringBeforeLast("@")
                hostPort = decodedAll.substringAfterLast("@")
            }

            if (!credentials.contains(":")) return null
            val method = credentials.substringBefore(":").trim()
            val password = credentials.substringAfter(":")
            if (method.isEmpty() || password.isEmpty()) return null

            val (host, port) = splitHostPort(hostPort) ?: return null
            val remark = remarkPart.takeIf { it.isNotBlank() }
                ?.let { urlDecode(it).trim() }
                ?.takeIf { it.isNotEmpty() }
                ?: "SS $host:$port"

            ServerConfigEntity(
                name = remark,
                protocol = Protocol.SHADOWSOCKS.name,
                address = host,
                port = port,
                rawUri = rawUri,
                subscriptionId = subscriptionId
            )
        }.getOrNull()
    }

    fun splitHostPort(hostPort: String): Pair<String, Int>? {
        val trimmed = hostPort.trim().trimEnd('/')
        val host: String
        val portStr: String
        if (trimmed.startsWith("[")) {
            val closeBracket = trimmed.indexOf(']')
            if (closeBracket <= 1 || closeBracket + 2 > trimmed.length || trimmed[closeBracket + 1] != ':') {
                return null
            }
            host = trimmed.substring(1, closeBracket)
            portStr = trimmed.substring(closeBracket + 2)
        } else {
            val lastColon = trimmed.lastIndexOf(':')
            if (lastColon <= 0 || lastColon == trimmed.lastIndex) return null
            host = trimmed.substring(0, lastColon)
            portStr = trimmed.substring(lastColon + 1)
        }
        val port = portStr.toIntOrNull() ?: return null
        if (host.isBlank() || port !in 1..65535) return null
        return host to port
    }

    fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split("&")
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else urlDecode(pair.substring(0, idx)).lowercase() to urlDecode(pair.substring(idx + 1))
            }
            .toMap()
    }

    fun decodeBase64Flexible(input: String): String? {
        val cleaned = input.replace("\n", "").replace("\r", "").replace(" ", "").trim()
        if (cleaned.isEmpty()) return null
        val normalized = cleaned.replace('-', '+').replace('_', '/')
        val padded = when (normalized.length % 4) {
            2 -> "$normalized=="
            3 -> "$normalized="
            else -> normalized
        }
        return runCatching {
            String(Base64.getDecoder().decode(padded), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    fun urlDecode(value: String): String =
        runCatching {
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(value)

    fun sanitizeUriForJava(rawUri: String): String {
        val hashIndex = rawUri.indexOf('#')
        return if (hashIndex >= 0) {
            val base = rawUri.substring(0, hashIndex).replace(" ", "%20")
            val frag = rawUri.substring(hashIndex + 1)
                .replace(" ", "%20")
                .replace("|", "%7C")
                .replace("[", "%5B")
                .replace("]", "%5D")
            "$base#$frag"
        } else {
            rawUri.replace(" ", "%20")
        }
    }
}
