package com.nod.vpn.data.xray

import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.parser.ConfigParser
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

object XrayConfigBuilder {

    const val LOCAL_SOCKS_HOST = "127.0.0.1"
    const val LOCAL_SOCKS_PORT = 10808
    const val LOCAL_HTTP_PORT = 10809
    const val DELAY_TEST_URL = "https://www.gstatic.com/generate_204"

    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true; isLenient = true }

    fun buildFullConfig(config: ServerConfigEntity): String {
        val outbound = buildProxyOutbound(config)
            ?: error("Unsupported or invalid proxy URI for ${config.protocolEnum.label}")

        val root = buildJsonObject {
            put("log", buildJsonObject {
                put("loglevel", "none")
            })
            put("inbounds", buildJsonArray {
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
                add(buildJsonObject {
                    put("tag", "http")
                    put("port", LOCAL_HTTP_PORT)
                    put("listen", LOCAL_SOCKS_HOST)
                    put("protocol", "http")
                    put("settings", buildJsonObject {
                        put("allowTransparent", false)
                    })
                })
            })
            put("outbounds", buildJsonArray {
                add(outbound)
                add(buildJsonObject {
                    put("protocol", "freedom")
                    put("tag", "direct")
                    put("settings", buildJsonObject {
                        put("domainStrategy", "UseIP")
                    })
                })
                add(buildJsonObject {
                    put("protocol", "blackhole")
                    put("tag", "block")
                    put("settings", buildJsonObject {
                        put("response", buildJsonObject {
                            put("type", "http")
                        })
                    })
                })
            })
            put("dns", buildJsonObject {
                put("servers", buildJsonArray {
                    add(JsonPrimitive("1.1.1.1"))
                    add(JsonPrimitive("8.8.8.8"))
                })
            })
            put("routing", buildJsonObject {
                put("domainStrategy", "IPIfNonMatch")
                put("rules", buildJsonArray {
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
                    add(buildJsonObject {
                        put("type", "field")
                        put("network", "tcp,udp")
                        put("outboundTag", "proxy")
                    })
                })
            })
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    private fun buildProxyOutbound(config: ServerConfigEntity): JsonObject? {
        return when (config.protocolEnum) {
            Protocol.VLESS -> buildVlessOutbound(config.rawUri)
            Protocol.VMESS -> buildVmessOutbound(config.rawUri)
            Protocol.TROJAN -> buildTrojanOutbound(config.rawUri)
            Protocol.SHADOWSOCKS -> buildShadowsocksOutbound(config.rawUri)
        }
    }

    private fun buildVlessOutbound(rawUri: String): JsonObject? = runCatching {
        val uri = URI(ConfigParser.sanitizeUriForJava(rawUri))
        val host = uri.host?.trim('[', ']') ?: return null
        val port = uri.port.takeIf { it in 1..65535 } ?: return null
        val uuid = ConfigParser.urlDecode(uri.rawUserInfo ?: return null)
        val q = ConfigParser.parseQueryParams(uri.rawQuery)

        val encryption = q["encryption"]?.takeIf { it.isNotBlank() } ?: "none"
        val flow = q["flow"]?.takeIf { it.isNotBlank() }

        buildJsonObject {
            put("tag", "proxy")
            put("protocol", "vless")
            put("settings", buildJsonObject {
                put("vnext", buildJsonArray {
                    add(buildJsonObject {
                        put("address", host)
                        put("port", port)
                        put("users", buildJsonArray {
                            add(buildJsonObject {
                                put("id", uuid)
                                put("encryption", encryption)
                                if (flow != null) put("flow", flow)
                            })
                        })
                    })
                })
            })
            put("streamSettings", buildStreamSettings(q, defaultHost = host))
        }
    }.getOrNull()

    private fun buildTrojanOutbound(rawUri: String): JsonObject? = runCatching {
        val uri = URI(ConfigParser.sanitizeUriForJava(rawUri))
        val host = uri.host?.trim('[', ']') ?: return null
        val port = uri.port.takeIf { it in 1..65535 } ?: return null
        val password = ConfigParser.urlDecode(uri.rawUserInfo ?: return null)
        val q = ConfigParser.parseQueryParams(uri.rawQuery).toMutableMap()
        if (!q.containsKey("security")) q["security"] = "tls"

        buildJsonObject {
            put("tag", "proxy")
            put("protocol", "trojan")
            put("settings", buildJsonObject {
                put("servers", buildJsonArray {
                    add(buildJsonObject {
                        put("address", host)
                        put("port", port)
                        put("password", password)
                    })
                })
            })
            put("streamSettings", buildStreamSettings(q, defaultHost = host))
        }
    }.getOrNull()

    private fun buildVmessOutbound(rawUri: String): JsonObject? = runCatching {
        val payload = rawUri.substringAfter("://").substringBefore("#").trim()
        val decoded = ConfigParser.decodeBase64Flexible(payload) ?: return null
        val obj = json.parseToJsonElement(decoded).jsonObject
        val host = obj["add"]?.jsonPrimitive?.content?.trim().orEmpty()
        val port = obj["port"]?.jsonPrimitive?.intOrNull
            ?: obj["port"]?.jsonPrimitive?.content?.toIntOrNull()
            ?: return null
        val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
        val alterId = obj["aid"]?.jsonPrimitive?.intOrNull
            ?: obj["aid"]?.jsonPrimitive?.content?.toIntOrNull()
            ?: 0
        val security = obj["scy"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "auto"
        val net = obj["net"]?.jsonPrimitive?.content?.lowercase()?.takeIf { it.isNotBlank() } ?: "tcp"
        val tls = obj["tls"]?.jsonPrimitive?.content?.lowercase().orEmpty()

        val q = mutableMapOf<String, String>()
        q["type"] = net
        q["security"] = if (tls == "tls") "tls" else "none"
        obj["sni"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["sni"] = it }
        obj["host"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["host"] = it }
        obj["path"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["path"] = it }
        obj["type"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["headerType"] = it }
        obj["fp"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["fp"] = it }
        obj["alpn"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { q["alpn"] = it }

        buildJsonObject {
            put("tag", "proxy")
            put("protocol", "vmess")
            put("settings", buildJsonObject {
                put("vnext", buildJsonArray {
                    add(buildJsonObject {
                        put("address", host)
                        put("port", port)
                        put("users", buildJsonArray {
                            add(buildJsonObject {
                                put("id", id)
                                put("alterId", alterId)
                                put("security", security)
                            })
                        })
                    })
                })
            })
            put("streamSettings", buildStreamSettings(q, defaultHost = host))
        }
    }.getOrNull()

    private fun buildShadowsocksOutbound(rawUri: String): JsonObject? = runCatching {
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
        val (host, port) = ConfigParser.splitHostPort(hostPort) ?: return null
        val q = ConfigParser.parseQueryParams(queryPart)

        buildJsonObject {
            put("tag", "proxy")
            put("protocol", "shadowsocks")
            put("settings", buildJsonObject {
                put("servers", buildJsonArray {
                    add(buildJsonObject {
                        put("address", host)
                        put("port", port)
                        put("method", method)
                        put("password", password)
                    })
                })
            })
            if (q.containsKey("type") || q.containsKey("security")) {
                put("streamSettings", buildStreamSettings(q, defaultHost = host))
            } else {
                put("streamSettings", buildJsonObject {
                    put("network", "tcp")
                })
            }
        }
    }.getOrNull()

    private fun buildStreamSettings(q: Map<String, String>, defaultHost: String): JsonObject {
        val network = when (val raw = q["type"]?.lowercase() ?: "tcp") {
            "splithttp" -> "xhttp"
            else -> raw
        }
        val security = q["security"]?.lowercase() ?: "none"
        val sni = q["sni"]?.takeIf { it.isNotBlank() }
            ?: q["peer"]?.takeIf { it.isNotBlank() }
            ?: q["host"]?.takeIf { it.isNotBlank() }
            ?: defaultHost
        val hostHeader = q["host"]?.takeIf { it.isNotBlank() } ?: sni
        val path = q["path"]?.takeIf { it.isNotBlank() } ?: "/"
        val fp = q["fp"]?.takeIf { it.isNotBlank() } ?: "chrome"
        val alpnList = q["alpn"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val allowInsecure = q["allowinsecure"] == "1" || q["allowinsecure"].equals("true", true)

        return buildJsonObject {
            put("network", network)
            put("security", security)

            when (security) {
                "tls" -> put("tlsSettings", buildJsonObject {
                    put("serverName", sni)
                    put("allowInsecure", allowInsecure)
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
                    put("headers", buildJsonObject {
                        put("Host", hostHeader)
                    })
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
                "tcp" -> {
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
        }
    }
}
