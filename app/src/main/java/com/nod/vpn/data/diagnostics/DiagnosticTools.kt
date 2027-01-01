package com.nod.vpn.data.diagnostics

import android.os.Build
import com.nod.vpn.core.engine.BuildCoreCapabilities
import com.nod.vpn.data.model.VpnRuntimeState
import com.nod.vpn.data.settings.NodSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

data class ReachabilityProbeItem(
    val label: String,
    val reachable: Boolean,
    val latencyMs: Long = -1L,
    val note: String
)

/**
 * Diagnostic reachability probes (Phase 10) — explicitly NOT a VPN tunnel.
 * Helps users understand whether direct TCP/DNS/HTTPS is blocked on their operator.
 */
object DiagnosticProbe {

    private val targets = listOf(
        Triple("DNS (UDP/TCP 53)", "1.1.1.1", 53),
        Triple("Cloudflare HTTPS (443)", "1.1.1.1", 443),
        Triple("Google DNS (443)", "8.8.8.8", 443)
    )

    suspend fun runAll(timeoutMs: Int = 2500): List<ReachabilityProbeItem> = withContext(Dispatchers.IO) {
        targets.map { (label, ip, port) ->
            val socket = Socket()
            try {
                val start = System.nanoTime()
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
                val ms = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                socket.close()
                ReachabilityProbeItem(label = label, reachable = true, latencyMs = ms, note = "پاسخ TCP دریافت شد")
            } catch (e: Exception) {
                runCatching { socket.close() }
                ReachabilityProbeItem(label = label, reachable = false, note = e.javaClass.simpleName)
            }
        }
    }
}

/**
 * Generates a strictly sanitized diagnostic report:
 * ZERO visited domains, ZERO server URIs, ZERO private keys, ZERO tokens, ZERO SSIDs.
 */
object DiagnosticReportBuilder {

    fun buildSanitizedReport(
        appVersion: String,
        capabilities: BuildCoreCapabilities,
        settings: NodSettings,
        runtimeState: VpnRuntimeState,
        serverCount: Int,
        enabledSourceCount: Int
    ): String = buildString {
        appendLine("=== Nod Diagnostic Report (Sanitized) ===")
        appendLine("app_version=$appVersion")
        appendLine("android_sdk=${Build.VERSION.SDK_INT}")
        appendLine("device_abi=${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
        appendLine("xray_available=${capabilities.xrayAvailable}")
        appendLine("xray_version=${capabilities.xrayVersion ?: "none"}")
        appendLine("tun2socks_available=${capabilities.tun2SocksAvailable}")
        appendLine("psiphon_available=${capabilities.psiphonAvailable}")
        appendLine("tor_available=${capabilities.torAvailable}")
        appendLine("iptproxy_available=${capabilities.iptProxyAvailable}")
        appendLine("dnstt_available=${capabilities.dnsttBinaryAvailable}")
        appendLine("hysteria2_supported=${capabilities.hysteria2Supported}")
        appendLine("routing_profile=${settings.routingProfile.name}")
        appendLine("enabled_engines=${settings.enabledEngines.joinToString(",") { it.name }}")
        appendLine("data_saver=${settings.dataSaver}")
        appendLine("background_search=${settings.backgroundFasterSearch}")
        appendLine("auto_reconnect=${settings.autoReconnectOnNetworkSwitch}")
        appendLine("kill_switch_hint=${settings.killSwitchEnabled}")
        appendLine("dns_tunnel_opt_in=${settings.enableDnsTunnelOptIn}")
        appendLine("servers_count=$serverCount")
        appendLine("enabled_sources_count=$enabledSourceCount")
        appendLine("vpn_phase=${runtimeState.phase.name}")
        appendLine("network_env=${runtimeState.networkSnapshot?.environment?.name ?: "UNKNOWN"}")
        appendLine("network_transport=${runtimeState.networkSnapshot?.transport?.name ?: "NONE"}")
        appendLine("intranet_ok=${runtimeState.networkSnapshot?.intranetReachable ?: false}")
        appendLine("global_ok=${runtimeState.networkSnapshot?.globalInternetReachable ?: false}")
        appendLine("dns_healthy=${runtimeState.networkSnapshot?.dnsHealthy ?: false}")
        appendLine("dns_poison=${runtimeState.networkSnapshot?.dnsPoisonDetected ?: false}")
        appendLine("diagnostic_cause=${runtimeState.diagnosticCause.name}")
        appendLine("active_engine=${runtimeState.activeEngineId ?: "none"}")
        appendLine("active_delay_ms=${runtimeState.activeDelayMs ?: -1}")
        appendLine("failover_count=${runtimeState.failoverCount}")
        appendLine("matrix_total=${runtimeState.matrixTelemetry.totalCandidates}")
        appendLine("matrix_pruned=${runtimeState.matrixTelemetry.pruned}")
        appendLine("matrix_probed=${runtimeState.matrixTelemetry.probedThisSession}")
        appendLine("matrix_cache_hit_pct=${runtimeState.matrixTelemetry.cacheHitRatePercent}")
        appendLine("matrix_tier=${runtimeState.matrixTelemetry.activeTier.name}")
        appendLine("note=no_domains_no_keys_no_tokens_no_uris")
    }
}
