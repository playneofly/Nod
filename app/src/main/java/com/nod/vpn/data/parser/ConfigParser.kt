package com.nod.vpn.data.parser

import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

object ConfigParser {

    const val UNSUPPORTED_BY_CORE = "UNSUPPORTED_BY_CORE"
    const val DEFAULT_MAX_POOL_SIZE = 500

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val supportedSchemes = listOf(
        "vless://",
        "vmess://",
        "trojan://",
        "ss://",
        "socks5://",
        "socks://",
        "http://",
        "https://",
        "hysteria2://",
        "hy2://",
        "wireguard://",
        "wg://"
    )

    data class ParseBatchStats(
        val configs: List<ServerConfigEntity>,
        val rejectedInsecureTls: Int,
        val rejectedInvalid: Int,
        val markedUnsupported: Int
    )

    fun parseBatch(
        rawInput: String,
        subscriptionId: Long? = null,
        sourceId: String? = null,
        maxPoolSize: Int = DEFAULT_MAX_POOL_SIZE
    ): List<ServerConfigEntity> = parseBatchWithStats(
        rawInput = rawInput,
        subscriptionId = subscriptionId,
        sourceId = sourceId,
        maxPoolSize = maxPoolSize
    ).configs

    fun parseBatchWithStats(
        rawInput: String,
        subscriptionId: Long? = null,
        sourceId: String? = null,
        maxPoolSize: Int = DEFAULT_MAX_POOL_SIZE
    ): ParseBatchStats {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ParseBatchStats(emptyList(), 0, 0, 0)

        val directMatches = extractLines(trimmed)
        val lines = if (directMatches.isNotEmpty()) {
            directMatches
        } else {
            val decoded = decodeBase64Flexible(trimmed) ?: return ParseBatchStats(emptyList(), 0, 0, 0)
            extractLines(decoded)
        }

        val seenKeys = mutableSetOf<String>()
        val result = mutableListOf<ServerConfigEntity>()
        var rejectedInsecure = 0
        var rejectedInvalid = 0
        var markedUnsupported = 0

        for (line in lines) {
            if (result.size >= maxPoolSize) break
            when (val parsed = parseSingleDetailed(line, subscriptionId, sourceId)) {
                is ParseResult.Ok -> {
                    val key = canonicalKey(parsed.entity)
                    if (seenKeys.add(key)) {
                        result.add(parsed.entity)
                        if (!parsed.entity.isUsable) markedUnsupported++
                    }
                }
                ParseResult.RejectedInsecureTls -> rejectedInsecure++
                ParseResult.Invalid -> rejectedInvalid++
            }
        }

        return ParseBatchStats(
            configs = result,
            rejectedInsecureTls = rejectedInsecure,
            rejectedInvalid = rejectedInvalid,
            markedUnsupported = markedUnsupported
        )
    }

    sealed class ParseResult {
        data class Ok(val entity: ServerConfigEntity) : ParseResult()
        data object RejectedInsecureTls : ParseResult()
        data object Invalid : ParseResult()
    }

    fun parseSingle(
        rawUri: String,
        subscriptionId: Long? = null,
        sourceId: String? = null
    ): ServerConfigEntity? = (parseSingleDetailed(rawUri, subscriptionId, sourceId) as? ParseResult.Ok)?.entity

    fun parseSingleDetailed(
        rawUri: String,
        subscriptionId: Long? = null,
        sourceId: String? = null
    ): ParseResult {
        val uri = rawUri.trim()
        if (uri.length < 8 || uri.length > 4096) return ParseResult.Invalid
        return when {
            uri.startsWith("vless://", ignoreCase = true) ->
                parseStandardUri(uri, Protocol.VLESS, subscriptionId, sourceId)
            uri.startsWith("trojan://", ignoreCase = true) ->
                parseStandardUri(uri, Protocol.TROJAN, subscriptionId, sourceId)
            uri.startsWith("vmess://", ignoreCase = true) ->
                parseVmess(uri, subscriptionId, sourceId)
            uri.startsWith("ss://", ignoreCase = true) ->
                parseShadowsocks(uri, subscriptionId, sourceId)
            uri.startsWith("socks5://", ignoreCase = true) || uri.startsWith("socks://", ignoreCase = true) ->
                parseSimpleProxy(uri, Protocol.SOCKS5, subscriptionId, sourceId)
            uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true) ->
                parseSimpleProxy(uri, Protocol.HTTP, subscriptionId, sourceId)
            uri.startsWith("wireguard://", ignoreCase = true) || uri.startsWith("wg://", ignoreCase = true) ->
                parseStandardUri(uri, Protocol.WIREGUARD, subscriptionId, sourceId)
            uri.startsWith("hysteria2://", ignoreCase = true) || uri.startsWith("hy2://", ignoreCase = true) ->
                parseHysteria2(uri, subscriptionId, sourceId)
            else -> ParseResult.Invalid
        }
    }

    fun canonicalKey(entity: ServerConfigEntity): String = listOf(
        entity.protocol.lowercase(),
        entity.address.lowercase(),
        entity.port.toString(),
        entity.sni.lowercase(),
        entity.path,
        entity.transport.lowercase(),
        entity.security.lowercase()
    ).joinToString("|")

    private fun extractLines(text: String): List<String> =
        text.lineSequence()
            .map { it.trim() }
            .filter { line ->
                supportedSchemes.any { scheme -> line.startsWith(scheme, ignoreCase = true) }
            }
            .toList()

    private fun hasInsecureFlag(q: Map<String, String>): Boolean {
        val insecure = q["allowinsecure"] ?: q["insecure"] ?: q["skip-cert-verify"]
        return insecure == "1" || insecure.equals("true", ignoreCase = true)
    }

    private fun parseStandardUri(
        rawUri: String,
        protocol: Protocol,
        subscriptionId: Long?,
        sourceId: String?
    ): ParseResult {
        return runCatching {
            val normalized = sanitizeUriForJava(rawUri)
            val parsed = URI(normalized)
            val host = parsed.host?.trim('[', ']') ?: return ParseResult.Invalid
            val port = parsed.port
            if (host.isBlank() || port !in 1..65535) return ParseResult.Invalid
            val userInfo = parsed.rawUserInfo ?: return ParseResult.Invalid
            if (userInfo.isBlank()) return ParseResult.Invalid

            val q = parseQueryParams(parsed.rawQuery)
            if (hasInsecureFlag(q)) return ParseResult.RejectedInsecureTls

            val remark = parsed.rawFragment
                ?.takeIf { it.isNotBlank() }
                ?.let { urlDecode(it) }
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.take(80)
                ?: "${protocol.label} $host:$port"

            val transport = when (val raw = q["type"]?.lowercase() ?: "tcp") {
                "splithttp" -> "xhttp"
                else -> raw
            }
            val security = q["security"]?.lowercase()
                ?: if (protocol == Protocol.TROJAN) "tls" else "none"
            val sni = q["sni"] ?: q["peer"] ?: q["host"] ?: ""
            val path = q["path"] ?: q["servicename"] ?: ""

            ParseResult.Ok(
                ServerConfigEntity(
                    name = remark,
                    protocol = protocol.name,
                    address = host,
                    port = port,
                    rawUri = rawUri,
                    subscriptionId = subscriptionId,
                    sourceId = sourceId,
                    transport = transport,
                    security = security,
                    sni = sni.take(128),
                    path = path.take(256)
                )
            )
        }.getOrDefault(ParseResult.Invalid)
    }

    private fun parseSimpleProxy(
        rawUri: String,
        protocol: Protocol,
        subscriptionId: Long?,
        sourceId: String?
    ): ParseResult {
        return runCatching {
            val normalized = sanitizeUriForJava(rawUri)
            val parsed = URI(normalized)
            val host = parsed.host?.trim('[', ']') ?: return ParseResult.Invalid
            val port = parsed.port.takeIf { it in 1..65535 } ?: return ParseResult.Invalid
            val q = parseQueryParams(parsed.rawQuery)
            if (hasInsecureFlag(q)) return ParseResult.RejectedInsecureTls

            val isTls = rawUri.startsWith("https://", ignoreCase = true)
            val remark = parsed.rawFragment
                ?.takeIf { it.isNotBlank() }
                ?.let { urlDecode(it).trim().take(80) }
                ?.takeIf { it.isNotEmpty() }
                ?: "${protocol.label} $host:$port"

            ParseResult.Ok(
                ServerConfigEntity(
                    name = remark,
                    protocol = protocol.name,
                    address = host,
                    port = port,
                    rawUri = rawUri,
                    subscriptionId = subscriptionId,
                    sourceId = sourceId,
                    transport = "tcp",
                    security = if (isTls) "tls" else "none",
                    sni = if (isTls) host else ""
                )
            )
        }.getOrDefault(ParseResult.Invalid)
    }

    private fun parseHysteria2(
        rawUri: String,
        subscriptionId: Long?,
        sourceId: String?
    ): ParseResult {
        return runCatching {
            val normalized = sanitizeUriForJava(rawUri)
            val parsed = URI(normalized)
            val host = parsed.host?.trim('[', ']') ?: return ParseResult.Invalid
            val port = parsed.port.takeIf { it in 1..65535 } ?: 443
            val q = parseQueryParams(parsed.rawQuery)
            if (hasInsecureFlag(q)) return ParseResult.RejectedInsecureTls

            val remark = parsed.rawFragment
                ?.takeIf { it.isNotBlank() }
                ?.let { urlDecode(it).trim().take(80) }
                ?.takeIf { it.isNotEmpty() }
                ?: "Hysteria2 $host:$port"

            // Honestly flag as unsupported by standard Xray-core / AndroidLibXrayLite
            ParseResult.Ok(
                ServerConfigEntity(
                    name = remark,
                    protocol = Protocol.HYSTERIA2.name,
                    address = host,
                    port = port,
                    rawUri = rawUri,
                    subscriptionId = subscriptionId,
                    sourceId = sourceId,
                    transport = "quic",
                    security = "tls",
                    sni = q["sni"].orEmpty().take(128),
                    unsupportedReason = UNSUPPORTED_BY_CORE
                )
            )
        }.getOrDefault(ParseResult.Invalid)
    }

    private fun parseVmess(rawUri: String, subscriptionId: Long?, sourceId: String?): ParseResult {
        return runCatching {
            val payload = rawUri.substringAfter("://").substringBefore("#").trim()
            val decoded = decodeBase64Flexible(payload) ?: return ParseResult.Invalid
            val obj = json.parseToJsonElement(decoded).jsonObject
            val host = obj["add"]?.jsonPrimitive?.content?.trim().orEmpty()
            val port = obj["port"]?.jsonPrimitive?.intOrNull
                ?: obj["port"]?.jsonPrimitive?.content?.toIntOrNull()
                ?: return ParseResult.Invalid
            val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (host.isBlank() || port !in 1..65535 || id.isBlank()) return ParseResult.Invalid

            val allowInsecure = obj["allowInsecure"]?.jsonPrimitive?.booleanOrNull == true ||
                obj["allowInsecure"]?.jsonPrimitive?.content == "1" ||
                obj["allowInsecure"]?.jsonPrimitive?.content.equals("true", true)
            if (allowInsecure) return ParseResult.RejectedInsecureTls

            val remark = obj["ps"]?.jsonPrimitive?.content?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.take(80)
                ?: "VMess $host:$port"

            val net = obj["net"]?.jsonPrimitive?.content?.lowercase()?.takeIf { it.isNotBlank() } ?: "tcp"
            val tls = obj["tls"]?.jsonPrimitive?.content?.lowercase().orEmpty()
            val sni = obj["sni"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: obj["host"]?.jsonPrimitive?.content.orEmpty()
            val path = obj["path"]?.jsonPrimitive?.content.orEmpty()

            ParseResult.Ok(
                ServerConfigEntity(
                    name = remark,
                    protocol = Protocol.VMESS.name,
                    address = host,
                    port = port,
                    rawUri = rawUri,
                    subscriptionId = subscriptionId,
                    sourceId = sourceId,
                    transport = net,
                    security = if (tls == "tls") "tls" else "none",
                    sni = sni.take(128),
                    path = path.take(256)
                )
            )
        }.getOrDefault(ParseResult.Invalid)
    }

    private fun parseShadowsocks(rawUri: String, subscriptionId: Long?, sourceId: String?): ParseResult {
        return runCatching {
            val withoutScheme = rawUri.substringAfter("://")
            val remarkPart = withoutScheme.substringAfter("#", missingDelimiterValue = "")
            val queryPart = withoutScheme.substringBefore("#").substringAfter("?", missingDelimiterValue = "")
            val mainPart = withoutScheme.substringBefore("#").substringBefore("?").trim()
            if (mainPart.isEmpty()) return ParseResult.Invalid

            val q = parseQueryParams(queryPart)
            if (hasInsecureFlag(q)) return ParseResult.RejectedInsecureTls

            val hostPort: String
            val credentials: String
            if (mainPart.contains("@")) {
                val userPart = mainPart.substringBeforeLast("@")
                hostPort = mainPart.substringAfterLast("@")
                credentials = if (userPart.contains(":")) {
                    urlDecode(userPart)
                } else {
                    decodeBase64Flexible(urlDecode(userPart)) ?: return ParseResult.Invalid
                }
            } else {
                val decodedAll = decodeBase64Flexible(mainPart) ?: return ParseResult.Invalid
                if (!decodedAll.contains("@")) return ParseResult.Invalid
                credentials = decodedAll.substringBeforeLast("@")
                hostPort = decodedAll.substringAfterLast("@")
            }

            if (!credentials.contains(":")) return ParseResult.Invalid
            val method = credentials.substringBefore(":").trim()
            val password = credentials.substringAfter(":")
            if (method.isEmpty() || password.isEmpty()) return ParseResult.Invalid

            val (host, port) = splitHostPort(hostPort) ?: return ParseResult.Invalid
            val remark = remarkPart.takeIf { it.isNotBlank() }
                ?.let { urlDecode(it).trim().take(80) }
                ?.takeIf { it.isNotEmpty() }
                ?: "SS $host:$port"

            ParseResult.Ok(
                ServerConfigEntity(
                    name = remark,
                    protocol = Protocol.SHADOWSOCKS.name,
                    address = host,
                    port = port,
                    rawUri = rawUri,
                    subscriptionId = subscriptionId,
                    sourceId = sourceId,
                    transport = q["type"]?.lowercase() ?: "tcp",
                    security = q["security"]?.lowercase() ?: "none",
                    sni = q["sni"].orEmpty().take(128),
                    path = q["path"].orEmpty().take(256)
                )
            )
        }.getOrDefault(ParseResult.Invalid)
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
