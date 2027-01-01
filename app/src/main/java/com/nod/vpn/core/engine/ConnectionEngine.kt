package com.nod.vpn.core.engine

import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import kotlinx.coroutines.flow.StateFlow

/**
 * Common contract implemented by every real transport engine in Nod.
 * No engine may report a healthy connection without a verified probe.
 */
interface ConnectionEngine {
    val id: EngineId
    val displayNameFa: String
    val status: StateFlow<EngineStatus>
    val capabilities: EngineCapabilities

    /** Prepare local runtime state (assets, keys, directories). */
    suspend fun prepare(settings: NodSettings): Boolean

    /** Probe a single candidate tuple with a real timeout-bounded check. */
    suspend fun probe(tuple: CandidateTuple, settings: NodSettings, timeoutMs: Long): ProbeResult

    /** Start the engine listening on its local SOCKS5 port for the TUN layer. */
    suspend fun start(tuple: CandidateTuple, settings: NodSettings): Boolean

    /** Stop the engine and release sockets/threads cleanly. */
    suspend fun stop()

    /** Optional live health check once the tunnel is active; returns delay ms or -1. */
    suspend fun checkActiveHealth(timeoutMs: Long): Long = -1L

    /** Optional bootstrap progress (0..100) for engines such as Tor. */
    fun bootstrapProgress(): Int = 0
}
