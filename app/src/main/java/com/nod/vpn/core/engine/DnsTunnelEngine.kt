package com.nod.vpn.core.engine

import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Last-Resort DNS Tunnel Engine (Phase 10 — opt-in, disabled by default).
 * Only usable if a real `libdnstt.so` binary is bundled AND the user supplies both
 * a domain and a resolver. Clearly labeled low-bandwidth / text-only.
 */
class DnsTunnelEngine(
    override val capabilities: EngineCapabilities
) : ConnectionEngine {

    override val id: EngineId = EngineId.DNS_TUNNEL
    override val displayNameFa: String = "تونل DNS (اضطراری)"

    private val _status = MutableStateFlow(
        if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
    )
    override val status: StateFlow<EngineStatus> = _status.asStateFlow()

    override suspend fun prepare(settings: NodSettings): Boolean {
        _status.value = if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
        return capabilities.availableInBuild && settings.enableDnsTunnelOptIn
    }

    override suspend fun probe(tuple: CandidateTuple, settings: NodSettings, timeoutMs: Long): ProbeResult {
        if (!settings.enableDnsTunnelOptIn) {
            return ProbeResult(tuple, false, failureReason = ProbeFailureReason.DISABLED_OPT_IN)
        }
        if (!capabilities.availableInBuild) {
            return ProbeResult(
                tuple = tuple,
                success = false,
                failureReason = ProbeFailureReason.UNSUPPORTED_BY_CORE,
                detail = "باینری libdnstt.so در این بیلد وجود ندارد"
            )
        }
        if (settings.dnsTunnelDomain.isBlank() || settings.dnsTunnelResolver.isBlank()) {
            return ProbeResult(tuple, false, failureReason = ProbeFailureReason.MISSING_CONFIG)
        }
        return ProbeResult(tuple, false, failureReason = ProbeFailureReason.UNSUPPORTED_BY_CORE)
    }

    override suspend fun start(tuple: CandidateTuple, settings: NodSettings): Boolean {
        _status.value = EngineStatus.UNAVAILABLE
        return false
    }

    override suspend fun stop() {
        _status.value = if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
    }
}
