package com.nod.vpn

import com.nod.vpn.core.engine.AutoConnector
import com.nod.vpn.core.engine.CandidateMatrixGenerator
import com.nod.vpn.core.engine.CandidateTuple
import com.nod.vpn.core.engine.ConnectionEngine
import com.nod.vpn.core.engine.EngineCapabilities
import com.nod.vpn.core.engine.EngineStatus
import com.nod.vpn.core.engine.ProbeFailureReason
import com.nod.vpn.core.engine.ProbeResult
import com.nod.vpn.core.engine.SearchTier
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AutoConnectorTest {

    private class FakeTestEngine(
        override val id: EngineId,
        private val behavior: suspend (CandidateTuple) -> ProbeResult
    ) : ConnectionEngine {
        override val displayNameFa: String = id.name
        override val status: StateFlow<EngineStatus> = MutableStateFlow(EngineStatus.IDLE)
        override val capabilities = EngineCapabilities(id, availableInBuild = true)
        override suspend fun prepare(settings: NodSettings): Boolean = true
        override suspend fun probe(tuple: CandidateTuple, settings: NodSettings, timeoutMs: Long): ProbeResult = behavior(tuple)
        override suspend fun start(tuple: CandidateTuple, settings: NodSettings): Boolean = true
        override suspend fun stop() = Unit
    }

    @Test
    fun picksTier0WinnerImmediatelyAndRecordsCacheHit() = runBlocking {
        val t0 = CandidateTuple("k0", EngineId.XRAY, "VLESS", "1.1.1.1", 443, tier = SearchTier.TIER_0_MEMORY, displayName = "Mem")
        val t1 = CandidateTuple("k1", EngineId.XRAY, "VLESS", "2.2.2.2", 443, tier = SearchTier.TIER_1_BEAM, displayName = "Beam")
        val engine = FakeTestEngine(EngineId.XRAY) { tuple ->
            if (tuple.canonicalKey == "k0") ProbeResult(tuple, true, delayMs = 95L)
            else ProbeResult(tuple, false, failureReason = ProbeFailureReason.TIMEOUT)
        }
        val connector = AutoConnector(mapOf(EngineId.XRAY to engine))
        val outcome = connector.findFirstWorking(
            matrix = CandidateMatrixGenerator.MatrixSnapshot(listOf(t0), listOf(t1), totalRaw = 2, prunedCount = 0),
            settings = NodSettings(),
            maxRetries = 0
        )
        assertNotNull(outcome.winner)
        assertEquals("k0", outcome.winner!!.tuple.canonicalKey)
        assertEquals(1, outcome.cacheHits)
    }

    @Test
    fun racesTier1AndReturnsFastestPassingTuple() = runBlocking {
        val slowFail = CandidateTuple("fail", EngineId.XRAY, "VLESS", "1.1.1.1", 443, displayName = "Fail")
        val winFast = CandidateTuple("win", EngineId.XRAY, "VLESS", "2.2.2.2", 443, displayName = "Win")
        val engine = FakeTestEngine(EngineId.XRAY) { tuple ->
            when (tuple.canonicalKey) {
                "win" -> { delay(40); ProbeResult(tuple, true, delayMs = 110L) }
                else -> { delay(100); ProbeResult(tuple, false, failureReason = ProbeFailureReason.TLS_RESET) }
            }
        }
        val connector = AutoConnector(mapOf(EngineId.XRAY to engine))
        val outcome = connector.findFirstWorking(
            matrix = CandidateMatrixGenerator.MatrixSnapshot(emptyList(), listOf(slowFail, winFast), totalRaw = 2, prunedCount = 0),
            settings = NodSettings(),
            maxRetries = 0
        )
        assertNotNull(outcome.winner)
        assertEquals("win", outcome.winner!!.tuple.canonicalKey)
    }

    @Test
    fun returnsNullWhenAllFailAndRespectsBatteryBudget() = runBlocking {
        val t1 = CandidateTuple("f1", EngineId.XRAY, "VLESS", "1.1.1.1", 443, displayName = "F1")
        val engine = FakeTestEngine(EngineId.XRAY) { tuple ->
            ProbeResult(tuple, false, failureReason = ProbeFailureReason.HTTP_NOT_204)
        }
        val connector = AutoConnector(mapOf(EngineId.XRAY to engine))
        assertEquals(3, connector.computeConcurrencyBudget(dataSaver = false, batteryPercent = 12))
        assertEquals(10, connector.computeConcurrencyBudget(dataSaver = false, batteryPercent = 90))
        val outcome = connector.findFirstWorking(
            matrix = CandidateMatrixGenerator.MatrixSnapshot(emptyList(), listOf(t1), totalRaw = 1, prunedCount = 0),
            settings = NodSettings(),
            maxRetries = 0
        )
        assertNull(outcome.winner)
    }
}
