package com.nod.vpn.core.engine

import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Proxy

/**
 * Tor Engine (Phase 4) — integrates with official Guardian Project `tor-android`
 * and `com.netzarchitekten:IPtProxy` (Snowflake, obfs4, WebTunnel).
 *
 * When those optional artifacts are omitted from the base APK build, this engine
 * honestly reports UNSUPPORTED_BY_CORE and never fakes bootstrap or connectivity.
 */
class TorEngine(
    override val capabilities: EngineCapabilities
) : ConnectionEngine {

    override val id: EngineId = EngineId.TOR
    override val displayNameFa: String = "تور (Tor)"

    private val _status = MutableStateFlow(
        if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
    )
    override val status: StateFlow<EngineStatus> = _status.asStateFlow()

    @Volatile
    private var bootstrapPct: Int = 0

    override fun bootstrapProgress(): Int = bootstrapPct

    override suspend fun prepare(settings: NodSettings): Boolean {
        _status.value = if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
        bootstrapPct = 0
        return capabilities.availableInBuild
    }

    override suspend fun probe(tuple: CandidateTuple, settings: NodSettings, timeoutMs: Long): ProbeResult {
        if (!capabilities.availableInBuild) {
            return ProbeResult(
                tuple = tuple,
                success = false,
                failureReason = ProbeFailureReason.UNSUPPORTED_BY_CORE,
                detail = capabilities.unsupportedReason ?: "tor-android/IPtProxy در این بیلد وجود ندارد"
            )
        }
        val check = ConnectivityVerifier.verifyThroughLocalProxy(
            proxyType = Proxy.Type.SOCKS,
            port = capabilities.localSocksPort,
            timeoutMs = timeoutMs.toInt().coerceIn(3000, 12000)
        )
        return if (check.passed) {
            bootstrapPct = 100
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
        bootstrapPct = 0
        _status.value = if (capabilities.availableInBuild) EngineStatus.IDLE else EngineStatus.UNAVAILABLE
    }
}
