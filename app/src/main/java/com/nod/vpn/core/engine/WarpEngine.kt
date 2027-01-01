package com.nod.vpn.core.engine

import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.data.settings.WarpAccount
import com.nod.vpn.data.xray.FragmentProfile
import com.nod.vpn.data.xray.XrayConfigBuilder
import com.nod.vpn.vpn.XrayCoreBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController

class WarpEngine(
    private val coreBridge: XrayCoreBridge,
    override val capabilities: EngineCapabilities,
    private val accountProvider: () -> WarpAccount?,
    private val fragmentLookup: (String) -> FragmentProfile?
) : ConnectionEngine {

    override val id: EngineId = EngineId.WARP
    override val displayNameFa: String = "Cloudflare WARP"

    private val _status = MutableStateFlow(
        if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
    )
    override val status: StateFlow<EngineStatus> = _status.asStateFlow()

    @Volatile
    private var controller: CoreController? = null

    private val callbackHandler = object : CoreCallbackHandler {
        override fun startup(): Long = 0L
        override fun shutdown(): Long = 0L
        override fun onEmitStatus(code: Long, message: String?): Long = 0L
    }

    override suspend fun prepare(settings: NodSettings): Boolean {
        if (!capabilities.availableInBuild) {
            _status.value = EngineStatus.UNAVAILABLE
            return false
        }
        if (accountProvider() == null) {
            _status.value = EngineStatus.IDLE
            return false
        }
        return runCatching {
            coreBridge.ensureInitialized()
            if (controller == null) {
                controller = coreBridge.newController(callbackHandler)
            }
            _status.value = EngineStatus.IDLE
            true
        }.getOrElse {
            _status.value = EngineStatus.ERROR
            false
        }
    }

    override suspend fun probe(tuple: CandidateTuple, settings: NodSettings, timeoutMs: Long): ProbeResult {
        if (!capabilities.availableInBuild) {
            return ProbeResult(tuple, false, failureReason = ProbeFailureReason.UNSUPPORTED_BY_CORE)
        }
        val account = accountProvider()
            ?: return ProbeResult(tuple, false, failureReason = ProbeFailureReason.MISSING_CONFIG, detail = "WARP ثبت‌نام نشده است")

        _status.value = EngineStatus.PROBING
        val endpoint = resolveEndpoint(tuple, account)
        val configJson = XrayConfigBuilder.buildWarpProbeConfig(
            account = account,
            fragmentProfile = null,
            endpointOverride = endpoint
        )
        val outcome = withTimeoutOrNull(timeoutMs + 2000L) {
            coreBridge.measureRawConfigDelayDetailed(configJson, timeoutMs = timeoutMs)
        } ?: return ProbeResult(tuple, false, failureReason = ProbeFailureReason.TIMEOUT, detail = "WARP probe timeout")

        return if (outcome.delayMs > 0L) {
            ProbeResult(tuple, true, delayMs = outcome.delayMs)
        } else {
            val detail = outcome.errorDetail.orEmpty()
            val reason = when {
                detail.contains("tls", ignoreCase = true) || detail.contains("reset", ignoreCase = true) -> ProbeFailureReason.TLS_RESET
                detail.contains("timeout", ignoreCase = true) || detail.contains("deadline", ignoreCase = true) -> ProbeFailureReason.TIMEOUT
                detail.contains("refused", ignoreCase = true) -> ProbeFailureReason.CONNECTION_REFUSED
                detail.isNotBlank() -> ProbeFailureReason.CORE_ERROR
                else -> ProbeFailureReason.TIMEOUT
            }
            ProbeResult(tuple, false, failureReason = reason, detail = detail)
        }
    }

    override suspend fun start(tuple: CandidateTuple, settings: NodSettings): Boolean {
        if (!capabilities.availableInBuild) {
            _status.value = EngineStatus.UNAVAILABLE
            return false
        }
        val account = accountProvider() ?: return false
        _status.value = EngineStatus.STARTING
        return try {
            stop()
            val endpoint = resolveEndpoint(tuple, account)
            val configJson = XrayConfigBuilder.buildWarpConfig(
                account = account,
                routingProfile = settings.routingProfile,
                fragmentProfile = null,
                endpointOverride = endpoint,
                dnsServers = com.nod.vpn.core.network.SmartDnsManager.buildXrayDnsServers(
                    primaryDns = settings.primaryDns,
                    secondaryDns = settings.secondaryDns
                )
            )
            val ctrl = controller ?: coreBridge.newController(callbackHandler).also { controller = it }
            ctrl.startLoop(configJson, 0)
            _status.value = EngineStatus.RUNNING
            true
        } catch (_: Exception) {
            _status.value = EngineStatus.ERROR
            false
        }
    }

    override suspend fun stop() {
        _status.value = EngineStatus.STOPPING
        runCatching {
            controller?.let { if (it.isRunning) it.stopLoop() }
        }
        _status.value = if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
    }

    override suspend fun checkActiveHealth(timeoutMs: Long): Long {
        val ctrl = controller ?: return -1L
        val running = runCatching { ctrl.isRunning }.getOrDefault(false)
        if (!running) return -1L
        val timeoutSec = XrayCoreBridge.toLibTimeoutSeconds(timeoutMs)
        val fromCore = withTimeoutOrNull(timeoutMs + 1500L) {
            runCatching { ctrl.measureDelay(XrayConfigBuilder.DELAY_TEST_URL, timeoutSec) }.getOrDefault(-1L)
        } ?: -1L
        if (fromCore > 0L) return fromCore
        val check = ConnectivityVerifier.verifyThroughLocalProxy(timeoutMs = timeoutMs.toInt().coerceIn(2000, 7000))
        return if (check.passed) check.delayMs else -1L
    }

    private suspend fun resolveEndpoint(tuple: CandidateTuple, account: WarpAccount): String {
        val rawHost = tuple.overrideAddress?.takeIf { it.isNotBlank() } ?: tuple.hostOrIp
        val resolved = coreBridge.resolveHostIp(rawHost) ?: rawHost
        val formattedHost = if (resolved.contains(":") && !resolved.startsWith("[")) "[$resolved]" else resolved
        return if (rawHost.isNotBlank() && tuple.port in 1..65535) {
            "$formattedHost:${tuple.port}"
        } else {
            account.endpoint
        }
    }
}
