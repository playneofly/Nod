package com.nod.vpn.core.engine

import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.data.xray.FragmentProfile
import com.nod.vpn.data.xray.XrayBuildOptions
import com.nod.vpn.data.xray.XrayConfigBuilder
import com.nod.vpn.vpn.XrayCoreBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController

class XrayEngine(
    private val coreBridge: XrayCoreBridge,
    override val capabilities: EngineCapabilities,
    private val serverLookup: suspend (Long) -> ServerConfigEntity?,
    private val fragmentLookup: (String) -> FragmentProfile?
) : ConnectionEngine {

    override val id: EngineId = EngineId.XRAY
    override val displayNameFa: String = "هسته Xray"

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
        val server = tuple.serverId?.let { serverLookup(it) }
            ?: return ProbeResult(tuple, false, failureReason = ProbeFailureReason.MISSING_CONFIG)
        if (!server.isUsable) {
            return ProbeResult(tuple, false, failureReason = ProbeFailureReason.UNSUPPORTED_BY_CORE)
        }

        _status.value = EngineStatus.PROBING
        val options = buildOptions(tuple, settings)
        val outcome = withTimeoutOrNull(timeoutMs + 2000L) {
            coreBridge.measureConfigDelayDetailed(server, options, timeoutMs = timeoutMs)
        } ?: return ProbeResult(tuple, false, failureReason = ProbeFailureReason.TIMEOUT, detail = "probe coroutine timeout")

        return if (outcome.delayMs > 0L) {
            ProbeResult(tuple, true, delayMs = outcome.delayMs)
        } else {
            val detail = outcome.errorDetail.orEmpty()
            val reason = when {
                detail.contains("tls", ignoreCase = true) ||
                    detail.contains("handshake", ignoreCase = true) ||
                    detail.contains("reset", ignoreCase = true) -> ProbeFailureReason.TLS_RESET
                detail.contains("timeout", ignoreCase = true) ||
                    detail.contains("deadline", ignoreCase = true) -> ProbeFailureReason.TIMEOUT
                detail.contains("refused", ignoreCase = true) -> ProbeFailureReason.CONNECTION_REFUSED
                detail.contains("delay=-1", ignoreCase = true) || detail.contains("delay=0", ignoreCase = true) -> ProbeFailureReason.TIMEOUT
                detail.isNotBlank() -> ProbeFailureReason.CORE_ERROR
                else -> ProbeFailureReason.CONNECTION_REFUSED
            }
            ProbeResult(tuple, false, failureReason = reason, detail = detail)
        }
    }

    override suspend fun start(tuple: CandidateTuple, settings: NodSettings): Boolean {
        if (!capabilities.availableInBuild) {
            _status.value = EngineStatus.UNAVAILABLE
            return false
        }
        val server = tuple.serverId?.let { serverLookup(it) } ?: return false
        _status.value = EngineStatus.STARTING
        return try {
            stop()
            val baseOptions = buildOptions(tuple, settings)
            val resolvedIp = if (baseOptions.overrideAddress.isNullOrBlank()) {
                coreBridge.resolveHostIp(server.address)?.takeIf { it != server.address }
            } else {
                null
            }
            val startOptions = if (resolvedIp != null) baseOptions.copy(overrideAddress = resolvedIp) else baseOptions
            val configJson = XrayConfigBuilder.buildFullConfig(server, startOptions)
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
        val http204 = ConnectivityVerifier.verifyThroughLocalProxy(timeoutMs = timeoutMs.toInt().coerceIn(2000, 7000))
        return if (http204.passed) http204.delayMs else -1L
    }

    private fun buildOptions(tuple: CandidateTuple, settings: NodSettings): XrayBuildOptions = XrayBuildOptions(
        routingProfile = settings.routingProfile,
        fragmentProfile = tuple.fragmentProfileId?.let(fragmentLookup),
        overrideAddress = tuple.overrideAddress,
        overrideSni = tuple.sni.takeIf { it.isNotBlank() },
        overrideFingerprint = tuple.fingerprint,
        dnsServers = com.nod.vpn.core.network.SmartDnsManager.buildXrayDnsServers(
            primaryDns = settings.primaryDns,
            secondaryDns = settings.secondaryDns
        )
    )
}
