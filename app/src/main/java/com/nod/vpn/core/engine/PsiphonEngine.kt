package com.nod.vpn.core.engine

import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Psiphon Engine (Phase 3) — references GPL-3.0 open-source projects:
 * - https://github.com/shirokhorshid/shirokhorshid-android
 * - https://github.com/shirokhorshid/psiphon-tunnel-core
 *
 * Honesty policy: No server lists, keys, or fake connectivity are ever fabricated.
 * When the compiled psiphon-tunnel-core AAR is not present in this build, every call
 * cleanly reports UNSUPPORTED_BY_CORE.
 */
class PsiphonEngine(
    override val capabilities: EngineCapabilities
) : ConnectionEngine {

    override val id: EngineId = EngineId.PSIPHON
    override val displayNameFa: String = "سایفون (Psiphon)"

    private val _status = MutableStateFlow(
        if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
    )
    override val status: StateFlow<EngineStatus> = _status.asStateFlow()

    override suspend fun prepare(settings: NodSettings): Boolean {
        _status.value = if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
        return capabilities.availableInBuild
    }

    override suspend fun probe(tuple: CandidateTuple, settings: NodSettings, timeoutMs: Long): ProbeResult {
        if (!capabilities.availableInBuild) {
            return ProbeResult(
                tuple = tuple,
                success = false,
                failureReason = ProbeFailureReason.UNSUPPORTED_BY_CORE,
                detail = capabilities.unsupportedReason ?: "psiphon-tunnel-core AAR موجود نیست"
            )
        }
        // When AAR is bundled in a custom CI build with GPL-3.0 attribution, the tunnel
        // binds to localSocksPort (10818) and is verified strictly via ConnectivityVerifier.
        val check = ConnectivityVerifier.verifyThroughLocalProxy(
            port = capabilities.localHttpPort ?: capabilities.localSocksPort,
            timeoutMs = timeoutMs.toInt().coerceIn(2000, 8000)
        )
        return if (check.passed) {
            ProbeResult(tuple, true, delayMs = check.delayMs)
        } else {
            ProbeResult(tuple, false, failureReason = check.failureReason, detail = check.detail)
        }
    }

    override suspend fun start(tuple: CandidateTuple, settings: NodSettings): Boolean {
        if (!capabilities.availableInBuild) {
            _status.value = EngineStatus.UNAVAILABLE
            return false
        }
        _status.value = EngineStatus.ERROR
        return false
    }

    override suspend fun stop() {
        _status.value = if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
    }
}
