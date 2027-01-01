package com.nod.vpn.data.xray

import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.parser.ConfigParser
import com.nod.vpn.data.settings.RoutingProfile
import com.nod.vpn.data.settings.WarpAccount
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI

data class FragmentProfile(
    val id: String,
    val packets: String,
    val length: String,
    val interval: String
)

data class XrayBuildOptions(
    val routingProfile: RoutingProfile = RoutingProfile.IRAN_DIRECT,
    val fragmentProfile: FragmentProfile? = null,
    val overrideAddress: String? = null,
    val overridePort: Int? = null,
    val overrideSni: String? = null,
    val overrideFingerprint: String? = null,
    val dialerProxyTag: String? = null,
    val dnsServers: List<String> = emptyList(),
    val blockUdp443: Boolean? = null,
    val localHttpPortOverride: Int? = null,
    val includeSocksInbound: Boolean = true
)

object XrayConfigBuilder {

    const val LOCAL_SOCKS_HOST = "127.0.0.1"
    const val LOCAL_SOCKS_PORT = 10808
    const val LOCAL_HTTP_PORT = 10809
    const val DELAY_TEST_URL = "https://www.gstatic.com/generate_204"
    const val MAX_CHAIN_HOPS = 3

    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true; isLenient = true }
    private val tcpLikeNetworks = setOf("tcp", "raw", "ws", "httpupgrade", "xhttp", "grpc")

    fun buildFullConfig(
        config: ServerConfigEntity,
        options: XrayBuildOptions = XrayBuildOptions()
    ): String {
        val outbounds = mutableListOf<JsonObject>()
        val proxyOutbound = buildProxyOutbound(
            config = config,
            tag = "proxy",
            options = options
        ) ?: error("Unsupported or invalid proxy URI for ${config.protocolEnum.label}")

        outbounds.add(proxyOutbound)
        if (!options.dialerProxyTag.isNullOrBlank() && options.dialerProxyTag == "fragment-out" && options.fragmentProfile != null) {
            outbounds.add(buildFragmentFreedomOutbound(options.fragmentProfile))
        }
        outbounds.add(buildDirectOutbound())
        outbounds.add(buildDnsOutbound())
        outbounds.add(buildBlockOutbound())

        val shouldBlockUdp443 = options.blockUdp443
            ?: (config.protocolEnum != Protocol.HYSTERIA2 && config.protocolEnum != Protocol.WIREGUARD)

        return encodeFullConfig(
            outbounds = outbounds,
            routingProfile = options.routingProfile,
            dnsServers = options.dnsServers,
            blockUdp443 = shouldBlockUdp443,
            httpPort = options.localHttpPortOverride ?: LOCAL_HTTP_PORT,
            includeSocksInbound = options.includeSocksInbound
        )
    }

    /**
     * Port-free outbound-only config for Libv2ray.measureOutboundDelay().
     * Running parallel probes with hardcoded 10808/10809 inbounds causes immediate
     * "address already in use" / config failures across concurrent coroutines.
     */
    fun buildProbeConfig(
        config: ServerConfigEntity,
        options: XrayBuildOptions = XrayBuildOptions()
    ): String {
        val outbounds = mutableListOf<JsonObject>()
        val proxyOutbound = buildProxyOutbound(
            config = config,
            tag = "proxy",
            options = options
        ) ?: error("Unsupported or invalid proxy URI for ${config.protocolEnum.label}")

        outbounds.add(proxyOutbound)
        if (!options.dialerProxyTag.isNullOrBlank() && options.dialerProxyTag == "fragment-out" && options.fragmentProfile != null) {
            outbounds.add(buildFragmentFreedomOutbound(options.fragmentProfile))
        }
        outbounds.add(buildDirectOutbound())
        outbounds.add(buildBlockOutbound())

        return encodeProbeConfig(outbounds = outbounds)
    }

    /**
     * Builds a cascaded/chained hop configuration (e.g. [Edge/Fragment -> Xray -> WARP]).
     * Enforces cycle detection and hard hop limit (MAX_CHAIN_HOPS).
     */
    fun buildChainedConfig(
        hops: List<ServerConfigEntity>,
        routingProfile: RoutingProfile = RoutingProfile.STEALTH,
        fragmentProfile: FragmentProfile? = null
    ): String {
        require(hops.isNotEmpty()) { "Chain hops must not be empty" }
        require(hops.size <= MAX_CHAIN_HOPS) { "Chain exceeds max hop limit ($MAX_CHAIN_HOPS)" }

        val seenKeys = mutableSetOf<String>()
        for (hop in hops) {
            val key = ConfigParser.canonicalKey(hop)
            require(seenKeys.add(key)) { "Loop detected in outbound chain" }
        }

        val outbounds = mutableListOf<JsonObject>()
        hops.forEachIndexed { index, hop ->
            val tag = if (index == hops.lastIndex) "proxy" else "hop-$index"
            val nextDialer = if (index > 0) "hop-${index - 1}" else null
            val obj = buildProxyOutbound(
                config = hop,
                tag = tag,
                options = XrayBuildOptions(
                    routingProfile = routingProfile,
                    fragmentProfile = if (index == 0) fragmentProfile else null,
                    dialerProxyTag = nextDialer
                )
            ) ?: error("Unsupported hop protocol: ${hop.protocolEnum.label}")
            outbounds.add(obj)
        }

        outbounds.add(buildDirectOutbound())
        outbounds.add(buildDnsOutbound())
        outbounds.add(buildBlockOutbound())

        // Put final "proxy" outbound first for Xray default routing
        val ordered = outbounds.sortedByDescending {
            it["tag"]?.jsonPrimitive?.content == "proxy"
        }
        return encodeFullConfig(outbounds = ordered, routingProfile = routingProfile)
    }

    fun buildWarpConfig(
        account: WarpAccount,
        routingProfile: RoutingProfile = RoutingProfile.IRAN_DIRECT,
        fragmentProfile: FragmentProfile? = null,
        endpointOverride: String? = null,
        dnsServers: List<String> = emptyList(),
        localHttpPortOverride: Int? = null,
        includeSocksInbound: Boolean = true
    ): String {
        val outbounds = mutableListOf<JsonObject>()
        outbounds.add(buildWarpOutbound(account, endpointOverride))
        outbounds.add(buildDirectOutbound())
        outbounds.add(buildDnsOutbound())
        outbounds.add(buildBlockOutbound())

        return encodeFullConfig(
            outbounds = outbounds,
            routingProfile = routingProfile,
            dnsServers = dnsServers,
            blockUdp443 = false,
            httpPort = localHttpPortOverride ?: LOCAL_HTTP_PORT,
            includeSocksInbound = includeSocksInbound
        )
    }

    fun buildWarpProbeConfig(
        account: WarpAccount,
        fragmentProfile: FragmentProfile? = null,
        endpointOverride: String? = null
    ): String {
        val outbounds = mutableListOf<JsonObject>()
        outbounds.add(buildWarpOutbound(account, endpointOverride))
        outbounds.add(buildDirectOutbound())
        outbounds.add(buildBlockOutbound())

        return encodeProbeConfig(outbounds = outbounds)
    }

    private fun buildWarpOutbound(
        account: WarpAccount,
        endpointOverride: String?
    ): JsonObject {
        val endpoint = endpointOverride?.takeIf { it.isNotBlank() } ?: account.endpoint
        val addrV4 = account.addressV4.trim().substringBefore("/").ifBlank { "172.16.0.2" }
        val addrV6 = account.addressV6.trim().substringBefore("/").ifBlank { "2606:4700:110::2" }

        return buildJsonObject {
            put("tag", "proxy")
            put("protocol", "wireguard")
            put("settings", buildJsonObject {
                put("secretKey", account.privateKey)
                put("address", buildJsonArray {
                    add(JsonPrimitive("$addrV4/32"))
                    add(JsonPrimitive("$addrV6/128"))
                })
                put("peers", buildJsonArray {
                    add(buildJsonObject {
                        put("publicKey", account.peerPublicKey)
                        put("endpoint", endpoint)
                        put("allowedIPs", buildJsonArray {
                            add(JsonPrimitive("0.0.0.0/0"))
                            add(JsonPrimitive("::/0"))
                        })
                    })
                })
                put("mtu", 1380)
                if (account.reserved.size == 3) {
                    put("reserved", buildJsonArray {
                        account.reserved.forEach { add(JsonPrimitive(it)) }
                    })
                }
            })
        }
    }

    private fun encodeProbeConfig(outbounds: List<JsonObject>): String {
        val root = buildJsonObject {
            put("log", buildJsonObject {
                put("loglevel", "warning")
            })
            put("inbounds", buildJsonArray {})
            put("outbounds", JsonArray(outbounds))
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    private fun encodeFullConfig(
        outbounds: List<JsonObject>,
        routingProfile: RoutingProfile,
        dnsServers: List<String> = emptyList(),
        blockUdp443: Boolean = false,
        httpPort: Int = LOCAL_HTTP_PORT,
        includeSocksInbound: Boolean = true
    ): String {
        val resolvedDns = dnsServers.ifEmpty {
            listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query", "1.1.1.1", "8.8.8.8")
        }
        val root = buildJsonObject {
            put("log", buildJsonObject {
                put("loglevel", "none")
            })
            put("policy", buildJsonObject {
                put("levels", buildJsonObject {
                    put("0", buildJsonObject {
                        put("handshake", 4)
                        put("connIdle", 180)
                        put("uplinkOnly", 1)
                        put("downlinkOnly", 2)
                        put("bufferSize", 4096)
                    })
                })
            })
            put("inbounds", buildJsonArray {
                if (includeSocksInbound) {
                    add(buildJsonObject {
                        put("tag", "socks")
                        put("port", LOCAL_SOCKS_PORT)
                        put("listen", LOCAL_SOCKS_HOST)
                        put("protocol", "socks")
                        put("sniffing", buildJsonObject {
                            put("enabled", true)
                            put("destOverride", buildJsonArray {
                                add(JsonPrimitive("http"))
                                add(JsonPrimitive("tls"))
                                add(JsonPrimitive("quic"))
                            })
                            put("routeOnly", true)
                        })
                        put("settings", buildJsonObject {
                            put("auth", "noauth")
                            put("udp", true)
                        })
                    })
                }
                add(buildJsonObject {
                    put("tag", "http")
                    put("port", httpPort)
                    put("listen", LOCAL_SOCKS_HOST)
                    put("protocol", "http")
                    put("settings", buildJsonObject {
                        put("allowTransparent", false)
                    })
                })
            })
            put("outbounds", JsonArray(outbounds))
            put("dns", buildJsonObject {
                put("queryStrategy", "UseIPv4")
                put("disableCache", false)
                put("disableFallback", false)
                put("servers", buildJsonArray {
                    resolvedDns.forEach { add(JsonPrimitive(it)) }
                })
            })
            put("routing", buildRouting(routingProfile, blockUdp443 = blockUdp443))
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    private fun buildRouting(
        profile: RoutingProfile,
        blockUdp443: Boolean = false
    ): JsonObject = buildJsonObject {
        // AsIs avoids redundant per-domain remote DNS re-resolution before forwarding to proxy
        put("domainStrategy", "AsIs")
        put("rules", buildJsonArray {
            add(buildJsonObject {
                put("type", "field")
                put("inboundTag", buildJsonArray { add(JsonPrimitive("socks")) })
                put("port", "53")
                put("outboundTag", "dns-out")
            })
            if (blockUdp443) {
                // Force browsers/Instagram on TCP proxies to fall back immediately to HTTP/2 over TLS
                add(buildJsonObject {
                    put("type", "field")
                    put("network", "udp")
                    put("port", "443")
                    put("outboundTag", "block")
                })
            }
            add(buildJsonObject {
                put("type", "field")
                put("ip", buildJsonArray {
                    add(JsonPrimitive("127.0.0.0/8"))
                    add(JsonPrimitive("10.0.0.0/8"))
                    add(JsonPrimitive("192.168.0.0/16"))
                    add(JsonPrimitive("172.16.0.0/12"))
                    add(JsonPrimitive("::1/128"))
                })
                put("outboundTag", "direct")
            })
            if (profile == RoutingProfile.IRAN_DIRECT) {
                add(buildJsonObject {
                    put("type", "field")
                    put("domain", buildJsonArray {
                        add(JsonPrimitive("domain:ir"))
                    })
                    put("outboundTag", "direct")
                })
            }
            add(buildJsonObject {
                put("type", "field")
                put("network", "tcp,udp")
                put("outboundTag", "proxy")
            })
        })
    }

    private fun buildFragmentFreedomOutbound(profile: FragmentProfile): JsonObject = buildJsonObject {
        put("tag", "fragment-out")
        put("protocol", "freedom")
        put("settings", buildJsonObject {
            put("fragment", buildJsonObject {
                put("packets", profile.packets)
                put("length", profile.length)
                put("interval", profile.interval)
            })
        })
        put("streamSettings", buildJsonObject {
            put("sockopt", buildJsonObject {
                put("tcpNoDelay", true)
            })
        })
    }

    private fun buildDirectOutbound(): JsonObject = buildJsonObject {
        put("protocol", "freedom")
        put("tag", "direct")
        put("streamSettings", buildJsonObject {
            put("sockopt", buildJsonObject {
                put("domainStrategy", "UseIPv4")
                put("tcpNoDelay", true)
            })
        })
    }

    private fun buildDnsOutbound(): JsonObject = buildJsonObject {
        put("protocol", "dns")
        put("tag", "dns-out")
    }

    private fun buildBlockOutbound(): JsonObject = buildJsonObject {
        put("protocol", "blackhole")
        put("tag", "block")
        put("settings", buildJsonObject {
            put("response", buildJsonObject {
                put("type", "http")
            })
        })
    }

    private fun buildProxyOutbound(
        config: ServerConfigEntity,
        tag: String,
        options: XrayBuildOptions
    ): JsonObject? {
        if (!config.isUsable) return null
        return when (config.protocolEnum) {
            Protocol.VLESS -> buildVlessOutbound(config.rawUri, tag, options)
            Protocol.VMESS -> buildVmessOutbound(config.rawUri, tag, options)
            Protocol.TROJAN -> buildTrojanOutbound(config.rawUri, tag, options)
            Protocol.SHADOWSOCKS -> buildShadowsocksOutbound(config.rawUri, tag, options)
            Protocol.SOCKS5 -> buildSocksOutbound(config.rawUri, tag, options)
            Protocol.HTTP -> buildHttpOutbound(config.rawUri, tag, options)
            Protocol.WIREGUARD -> buildWireGuardUriOutbound(config.rawUri, tag, options)
            Protocol.HYSTERIA2 -> buildHysteria2Outbound(config.rawUri, tag, options)
        }
    }

    // Xray 26.x uses flat outbound "settings" (vnext/servers were removed).
    private fun buildVlessOutbound(rawUri: String, tag: String, options: XrayBuildOptions): JsonObject? = runCatching {
        val uri = URI(ConfigParser.sanitizeUriForJava(rawUri))
        val origHost = uri.host?.trim('[', ']') ?: return null
        val host = options.overrideAddress?.takeIf { it.isNotBlank() } ?: origHost
        val port = options.overridePort?.takeIf { it in 1..65535 } ?: uri.port.takeIf { it in 1..65535 } ?: return null
        val uuid = ConfigParser.urlDecode(uri.rawUserInfo ?: return null)
        val q = ConfigParser.parseQueryParams(uri.rawQuery)
        val encryption = q["encryption"]?.takeIf { it.isNotBlank() } ?: "none"
        val rawNetwork = q["type"]?.lowercase() ?: "tcp"
        val flow = q["flow"]?.takeIf { it.isNotBlank() && (rawNetwork == "tcp" || rawNetwork == "raw") }

        buildJsonObject {
            put("tag", tag)
            put("protocol", "vless")
            put("settings", buildJsonObject {
                put("address", host)
                put("port", port)
                put("id", uuid)
                put("encryption", encryption)
                if (flow != null) put("flow", flow)
            })
            put("streamSettings", buildStreamSettings(q, defaultHost = origHost, options = options))
        }
    }.getOrNull()

    private fun buildTrojanOutbound(rawUri: String, tag: String, options: XrayBuildOptions): JsonObject? = runCatching {
        val uri = URI(ConfigParser.sanitizeUriForJava(rawUri))
        val origHost = uri.host?.trim('[', ']') ?: return null
        val host = options.overrideAddress?.takeIf { it.isNotBlank() } ?: origHost
        val port = options.overridePort?.takeIf { it in 1..65535 } ?: uri.port.takeIf { it in 1..65535 } ?: return null
        val password = ConfigParser.urlDecode(uri.rawUserInfo ?: return null)
        val q = ConfigParser.parseQueryParams(uri.rawQuery).toMutableMap()
        if (!q.containsKey("security")) q["security"] = "tls"

        buildJsonObject {
            put("tag", tag)
            put("protocol", "trojan")
            put("settings", buildJsonObject {
                put("address", host)
                put("port", port)
                put("password", password)
            })
            put("streamSettings", buildStreamSettings(q, defaultHost = origHost, options = options))
        }
    }.getOrNull()

    private fun buildVmessOutbound(rawUri: String, tag: String, options: XrayBuildOptions): JsonObject? = runCatching {
        val payload = rawUri.substringAfter("://").substringBefore("#").trim()
        val decoded = ConfigParser.decodeBase64Flexible(payload) ?: return null
        val obj = json.parseToJsonElement(decoded).jsonObject
        val origHost = obj["add"]?.jsonPrimitive?.content?.trim().orEmpty()
        val host = options.overrideAddress?.takeIf { it.isNotBlank() } ?: origHost
        val port = options.overridePort?.takeIf { it in 1..65535 }
            ?: obj["port"]?.jsonPrimitive?.intOrNull
            ?: obj["port"]?.jsonPrimitive?.content?.toIntOrNull()
            ?: return null
        val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
        if (host.isBlank() || id.isBlank()) return null
        val security = obj["scy"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "auto"
        val net = obj["net"]?.jsonPrimitive?.content?.lowercase()?.takeIf { it.isNotBlank() } ?: "tcp"
        val tls = obj["tls"]?.jsonPrimitive?.content?.lowercase().orEmpty()

        val q = mutableMapOf<String, String>()
        q["type"] = net
        q["security"] = if (tls == "tls") "tls" else "none"
        obj["sni"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["sni"] = it }
        obj["host"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["host"] = it }
        obj["path"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["path"] = it }
        obj["type"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["headertype"] = it }
        obj["fp"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["fp"] = it }
        obj["alpn"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["alpn"] = it }

        buildJsonObject {
            put("tag", tag)
            put("protocol", "vmess")
            put("settings", buildJsonObject {
                put("address", host)
                put("port", port)
                put("id", id)
                put("security", security)
            })
            put("streamSettings", buildStreamSettings(q, defaultHost = origHost, options = options))
        }
    }.getOrNull()

    private fun buildShadowsocksOutbound(rawUri: String, tag: String, options: XrayBuildOptions): JsonObject? = runCatching {
        val withoutScheme = rawUri.substringAfter("://").substringBefore("#")
        val queryPart = withoutScheme.substringAfter("?", missingDelimiterValue = "")
        val mainPart = withoutScheme.substringBefore("?").trim()

        val credentials: String
        val hostPort: String
        if (mainPart.contains("@")) {
            val userPart = mainPart.substringBeforeLast("@")
            hostPort = mainPart.substringAfterLast("@")
            credentials = if (userPart.contains(":")) {
                ConfigParser.urlDecode(userPart)
            } else {
                ConfigParser.decodeBase64Flexible(ConfigParser.urlDecode(userPart)) ?: return null
            }
        } else {
            val decodedAll = ConfigParser.decodeBase64Flexible(mainPart) ?: return null
            if (!decodedAll.contains("@")) return null
            credentials = decodedAll.substringBeforeLast("@")
            hostPort = decodedAll.substringAfterLast("@")
        }

        val method = credentials.substringBefore(":").trim()
        val password = credentials.substringAfter(":")
        val (origHost, origPort) = ConfigParser.splitHostPort(hostPort) ?: return null
        val host = options.overrideAddress?.takeIf { it.isNotBlank() } ?: origHost
        val port = options.overridePort?.takeIf { it in 1..65535 } ?: origPort
        val q = ConfigParser.parseQueryParams(queryPart)

        buildJsonObject {
            put("tag", tag)
            put("protocol", "shadowsocks")
            put("settings", buildJsonObject {
                put("address", host)
                put("port", port)
                put("method", method)
                put("password", password)
            })
            if (q.containsKey("type") || q.containsKey("security") || options.dialerProxyTag != null) {
                put("streamSettings", buildStreamSettings(q, defaultHost = origHost, options = options))
            } else {
                put("streamSettings", buildJsonObject {
                    put("network", "tcp")
                })
            }
        }
    }.getOrNull()

    private fun buildSocksOutbound(rawUri: String, tag: String, options: XrayBuildOptions): JsonObject? = runCatching {
        val uri = URI(ConfigParser.sanitizeUriForJava(rawUri))
        val host = options.overrideAddress?.takeIf { it.isNotBlank() } ?: uri.host?.trim('[', ']') ?: return null
        val port = options.overridePort?.takeIf { it in 1..65535 } ?: uri.port.takeIf { it in 1..65535 } ?: return null
        val userInfo = uri.rawUserInfo?.let { ConfigParser.urlDecode(it) }

        buildJsonObject {
            put("tag", tag)
            put("protocol", "socks")
            put("settings", buildJsonObject {
                put("address", host)
                put("port", port)
                if (!userInfo.isNullOrBlank() && userInfo.contains(":")) {
                    put("user", userInfo.substringBefore(":"))
                    put("pass", userInfo.substringAfter(":"))
                }
            })
            if (!options.dialerProxyTag.isNullOrBlank()) {
                put("streamSettings", buildJsonObject {
                    put("sockopt", buildJsonObject { put("dialerProxy", options.dialerProxyTag) })
                })
            }
        }
    }.getOrNull()

    private fun buildHttpOutbound(rawUri: String, tag: String, options: XrayBuildOptions): JsonObject? = runCatching {
        val uri = URI(ConfigParser.sanitizeUriForJava(rawUri))
        val origHost = uri.host?.trim('[', ']') ?: return null
        val host = options.overrideAddress?.takeIf { it.isNotBlank() } ?: origHost
        val port = options.overridePort?.takeIf { it in 1..65535 } ?: uri.port.takeIf { it in 1..65535 } ?: return null
        val userInfo = uri.rawUserInfo?.let { ConfigParser.urlDecode(it) }
        val isTls = rawUri.startsWith("https://", ignoreCase = true)

        buildJsonObject {
            put("tag", tag)
            put("protocol", "http")
            put("settings", buildJsonObject {
                put("address", host)
                put("port", port)
                if (!userInfo.isNullOrBlank() && userInfo.contains(":")) {
                    put("user", userInfo.substringBefore(":"))
                    put("pass", userInfo.substringAfter(":"))
                }
            })
            if (isTls || !options.dialerProxyTag.isNullOrBlank()) {
                val q = if (isTls) mapOf("security" to "tls") else emptyMap()
                put("streamSettings", buildStreamSettings(q, defaultHost = origHost, options = options))
            }
        }
    }.getOrNull()

    private fun buildWireGuardUriOutbound(rawUri: String, tag: String, options: XrayBuildOptions): JsonObject? = runCatching {
        val uri = URI(ConfigParser.sanitizeUriForJava(rawUri))
        val host = options.overrideAddress?.takeIf { it.isNotBlank() } ?: uri.host?.trim('[', ']') ?: return null
        val port = options.overridePort?.takeIf { it in 1..65535 } ?: uri.port.takeIf { it in 1..65535 } ?: 2408
        val secretKey = ConfigParser.urlDecode(uri.rawUserInfo ?: return null)
        val q = ConfigParser.parseQueryParams(uri.rawQuery)
        val peerPub = q["publickey"]?.takeIf { it.isNotBlank() } ?: return null
        val addressList = (q["address"] ?: "172.16.0.2/32")
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { addr ->
                when {
                    addr.contains('/') -> addr
                    addr.contains(':') -> "$addr/128"
                    else -> "$addr/32"
                }
            }
            .ifEmpty { listOf("172.16.0.2/32") }
        val mtu = q["mtu"]?.toIntOrNull()?.coerceIn(1200, 1500) ?: 1280
        val reserved = q["reserved"]
            ?.split(",")
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.takeIf { it.size == 3 }

        buildJsonObject {
            put("tag", tag)
            put("protocol", "wireguard")
            put("settings", buildJsonObject {
                put("secretKey", secretKey)
                put("address", JsonArray(addressList.map { JsonPrimitive(it) }))
                put("peers", buildJsonArray {
                    add(buildJsonObject {
                        put("publicKey", peerPub)
                        put("endpoint", "$host:$port")
                        put("allowedIPs", buildJsonArray {
                            add(JsonPrimitive("0.0.0.0/0"))
                            add(JsonPrimitive("::/0"))
                        })
                    })
                })
                put("mtu", mtu)
                if (reserved != null) {
                    put("reserved", JsonArray(reserved.map { JsonPrimitive(it) }))
                }
            })
            if (!options.dialerProxyTag.isNullOrBlank()) {
                put("streamSettings", buildJsonObject {
                    put("sockopt", buildJsonObject { put("dialerProxy", options.dialerProxyTag) })
                })
            }
        }
    }.getOrNull()

    private fun buildHysteria2Outbound(rawUri: String, tag: String, options: XrayBuildOptions): JsonObject? = runCatching {
        val uri = URI(ConfigParser.sanitizeUriForJava(rawUri))
        val origHost = uri.host?.trim('[', ']') ?: return null
        val host = options.overrideAddress?.takeIf { it.isNotBlank() } ?: origHost
        val port = options.overridePort?.takeIf { it in 1..65535 } ?: uri.port.takeIf { it in 1..65535 } ?: 443
        val password = ConfigParser.urlDecode(uri.rawUserInfo ?: "")
        val q = ConfigParser.parseQueryParams(uri.rawQuery)
        val sni = options.overrideSni?.takeIf { it.isNotBlank() }
            ?: q["sni"]?.takeIf { it.isNotBlank() }
            ?: origHost
        val alpnList = q["alpn"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
            ?.ifEmpty { null }
            ?: listOf("h3")
        val obfs = q["obfs"]?.lowercase().orEmpty()
        val obfsPassword = q["obfs-password"]?.takeIf { it.isNotBlank() }

        buildJsonObject {
            put("tag", tag)
            put("protocol", "hysteria")
            put("settings", buildJsonObject {
                put("address", host)
                put("port", port)
                put("version", 2)
            })
            put("streamSettings", buildJsonObject {
                put("network", "hysteria")
                put("security", "tls")
                put("tlsSettings", buildJsonObject {
                    put("serverName", sni)
                    put("allowInsecure", false)
                    put("alpn", JsonArray(alpnList.map { JsonPrimitive(it) }))
                })
                put("hysteriaSettings", buildJsonObject {
                    put("version", 2)
                    put("auth", password)
                })
                if (obfs == "salamander" && obfsPassword != null) {
                    put("finalmask", buildJsonObject {
                        put("udp", buildJsonArray {
                            add(buildJsonObject {
                                put("type", "salamander")
                                put("settings", buildJsonObject {
                                    put("password", obfsPassword)
                                })
                            })
                        })
                    })
                }
                if (!options.dialerProxyTag.isNullOrBlank()) {
                    put("sockopt", buildJsonObject {
                        put("dialerProxy", options.dialerProxyTag)
                    })
                }
            })
        }
    }.getOrNull()

    private fun buildStreamSettings(
        q: Map<String, String>,
        defaultHost: String,
        options: XrayBuildOptions
    ): JsonObject {
        val network = when (val raw = q["type"]?.lowercase() ?: "tcp") {
            "splithttp" -> "xhttp"
            else -> raw
        }
        val security = q["security"]?.lowercase() ?: "none"
        val sni = options.overrideSni?.takeIf { it.isNotBlank() }
            ?: q["sni"]?.takeIf { it.isNotBlank() }
            ?: q["peer"]?.takeIf { it.isNotBlank() }
            ?: q["host"]?.takeIf { it.isNotBlank() }
            ?: defaultHost
        val hostHeader = options.overrideSni?.takeIf { it.isNotBlank() }
            ?: q["host"]?.takeIf { it.isNotBlank() }
            ?: sni
        val path = q["path"]?.takeIf { it.isNotBlank() } ?: "/"
        val fp = options.overrideFingerprint?.takeIf { it.isNotBlank() }
            ?: q["fp"]?.takeIf { it.isNotBlank() }
            ?: "chrome"
        val alpnList = q["alpn"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

        return buildJsonObject {
            put("network", network)
            put("security", security)

            // Never permit insecure TLS regardless of remote config flags
            when (security) {
                "tls" -> put("tlsSettings", buildJsonObject {
                    put("serverName", sni)
                    put("allowInsecure", false)
                    put("fingerprint", fp)
                    if (alpnList.isNotEmpty()) {
                        put("alpn", JsonArray(alpnList.map { JsonPrimitive(it) }))
                    }
                })
                "reality" -> put("realitySettings", buildJsonObject {
                    put("serverName", sni)
                    put("fingerprint", fp)
                    put("publicKey", q["pbk"].orEmpty())
                    put("shortId", q["sid"].orEmpty())
                    put("spiderX", q["spx"]?.takeIf { it.isNotBlank() } ?: "/")
                })
            }

            when (network) {
                "ws" -> put("wsSettings", buildJsonObject {
                    put("path", path)
                    put("host", hostHeader)
                })
                "httpupgrade" -> put("httpupgradeSettings", buildJsonObject {
                    put("path", path)
                    put("host", hostHeader)
                })
                "xhttp" -> put("xhttpSettings", buildJsonObject {
                    put("path", path)
                    put("host", hostHeader)
                    q["mode"]?.takeIf { it.isNotBlank() }?.let { put("mode", it) }
                })
                "grpc" -> put("grpcSettings", buildJsonObject {
                    val serviceName = q["servicename"]?.takeIf { it.isNotBlank() } ?: path.trimStart('/')
                    put("serviceName", serviceName)
                    put("multiMode", q["mode"].equals("multi", ignoreCase = true))
                })
                "tcp", "raw" -> {
                    val headerType = q["headertype"]?.lowercase()
                    if (headerType == "http") {
                        put("tcpSettings", buildJsonObject {
                            put("header", buildJsonObject {
                                put("type", "http")
                                put("request", buildJsonObject {
                                    put("path", buildJsonArray { add(JsonPrimitive(path)) })
                                    put("headers", buildJsonObject {
                                        put("Host", buildJsonArray { add(JsonPrimitive(hostHeader)) })
                                    })
                                })
                            })
                        })
                    }
                }
            }

            val frag = options.fragmentProfile
            if (frag != null &&
                options.dialerProxyTag.isNullOrBlank() &&
                (security == "tls" || security == "reality") &&
                network in tcpLikeNetworks
            ) {
                val packets = if (security == "reality" && frag.packets == "tlshello") "1-3" else frag.packets
                put("finalmask", buildJsonObject {
                    put("tcp", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "fragment")
                            put("settings", buildJsonObject {
                                put("packets", packets)
                                put("length", frag.length)
                                put("delay", frag.interval)
                                put("maxSplit", "10")
                            })
                        })
                    })
                })
            }

            put("sockopt", buildJsonObject {
                put("tcpKeepAliveInterval", 30)
                put("tcpNoDelay", true)
                if (!options.dialerProxyTag.isNullOrBlank()) {
                    put("dialerProxy", options.dialerProxyTag)
                }
            })
        }
    }
}
