package com.nod.vpn.core.engine

import android.content.Context
import com.nod.vpn.data.settings.EngineId
import java.io.File

data class BuildCoreCapabilities(
    val xrayAvailable: Boolean,
    val xrayVersion: String?,
    val tun2SocksAvailable: Boolean,
    val psiphonAvailable: Boolean,
    val torAvailable: Boolean,
    val iptProxyAvailable: Boolean,
    val dnsttBinaryAvailable: Boolean,
    val hysteria2Supported: Boolean = false
) {
    fun engineCapability(engineId: EngineId): EngineCapabilities = when (engineId) {
        EngineId.XRAY -> EngineCapabilities(
            engineId = EngineId.XRAY,
            availableInBuild = xrayAvailable && tun2SocksAvailable,
            unsupportedReason = when {
                !xrayAvailable -> "libv2ray.aar یافت نشد"
                !tun2SocksAvailable -> "hev-socks5-tunnel.aar یافت نشد"
                else -> null
            },
            supportedProtocols = setOf("VLESS", "VMESS", "TROJAN", "SHADOWSOCKS", "SOCKS5", "HTTP", "WIREGUARD", "HYSTERIA2"),
            localSocksPort = 10808,
            localHttpPort = 10809
        )
        EngineId.WARP -> EngineCapabilities(
            engineId = EngineId.WARP,
            availableInBuild = xrayAvailable && tun2SocksAvailable,
            unsupportedReason = when {
                !xrayAvailable -> "libv2ray.aar یافت نشد"
                !tun2SocksAvailable -> "hev-socks5-tunnel.aar یافت نشد"
                else -> null
            },
            supportedProtocols = setOf("WIREGUARD"),
            localSocksPort = 10808,
            localHttpPort = 10809
        )
        EngineId.PSIPHON -> EngineCapabilities(
            engineId = EngineId.PSIPHON,
            availableInBuild = psiphonAvailable && tun2SocksAvailable,
            unsupportedReason = if (!psiphonAvailable) "UNSUPPORTED_BY_CORE: psiphon-tunnel-core AAR در بیلد موجود نیست" else null,
            supportedProtocols = setOf("PSIPHON"),
            localSocksPort = 10818,
            localHttpPort = 10819
        )
        EngineId.TOR -> EngineCapabilities(
            engineId = EngineId.TOR,
            availableInBuild = torAvailable && tun2SocksAvailable,
            unsupportedReason = if (!torAvailable) "UNSUPPORTED_BY_CORE: tor-android/IPtProxy در بیلد فعال نشده است" else null,
            supportedProtocols = setOf("SNOWFLAKE", "OBFS4", "WEBTUNNEL"),
            localSocksPort = 9050,
            localHttpPort = null
        )
        EngineId.DNS_TUNNEL -> EngineCapabilities(
            engineId = EngineId.DNS_TUNNEL,
            availableInBuild = dnsttBinaryAvailable && tun2SocksAvailable,
            unsupportedReason = if (!dnsttBinaryAvailable) "UNSUPPORTED_BY_CORE: باینری libdnstt.so در بیلد موجود نیست" else null,
            supportedProtocols = setOf("DNSTT"),
            localSocksPort = 10828,
            localHttpPort = null
        )
    }
}

object CoreCapabilities {

    fun inspect(context: Context): BuildCoreCapabilities {
        val xrayOk = hasClass("libv2ray.Libv2ray")
        val xrayVersion = if (xrayOk) {
            runCatching {
                val cls = Class.forName("libv2ray.Libv2ray")
                cls.getMethod("checkVersionX").invoke(null) as? String
            }.getOrNull()
        } else {
            null
        }
        val tunOk = hasClass("hev.htproxy.TProxyService")
        val psiphonOk = hasClass("ca.psiphon.PsiphonTunnel")
        val torOk = hasClass("org.torproject.jni.TorService") || hasClass("info.guardianproject.tor.TorService")
        val iptOk = hasClass("IPtProxy.IPtProxy") || hasClass("com.netzarchitekten.iptproxy.IPtProxy")
        val dnsttOk = File(context.applicationInfo.nativeLibraryDir, "libdnstt.so").exists()

        return BuildCoreCapabilities(
            xrayAvailable = xrayOk,
            xrayVersion = xrayVersion,
            tun2SocksAvailable = tunOk,
            psiphonAvailable = psiphonOk,
            torAvailable = torOk,
            iptProxyAvailable = iptOk,
            dnsttBinaryAvailable = dnsttOk,
            hysteria2Supported = false
        )
    }

    private fun hasClass(name: String): Boolean = runCatching {
        Class.forName(name, false, CoreCapabilities::class.java.classLoader)
        true
    }.getOrDefault(false)
}
