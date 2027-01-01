package com.nod.vpn

import com.nod.vpn.core.engine.CandidateMatrixGenerator
import com.nod.vpn.core.engine.EngineCapabilities
import com.nod.vpn.core.engine.SearchTier
import com.nod.vpn.data.model.EdgeScanResultEntity
import com.nod.vpn.data.model.NetworkPathMemoryEntity
import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateMatrixGeneratorTest {

    private val gen = CandidateMatrixGenerator()

    private val caps = mapOf(
        EngineId.XRAY to EngineCapabilities(EngineId.XRAY, availableInBuild = true),
        EngineId.WARP to EngineCapabilities(EngineId.WARP, availableInBuild = true),
        EngineId.PSIPHON to EngineCapabilities(EngineId.PSIPHON, availableInBuild = false, unsupportedReason = "UNSUPPORTED_BY_CORE"),
        EngineId.TOR to EngineCapabilities(EngineId.TOR, availableInBuild = false, unsupportedReason = "UNSUPPORTED_BY_CORE"),
        EngineId.DNS_TUNNEL to EngineCapabilities(EngineId.DNS_TUNNEL, availableInBuild = false, unsupportedReason = "UNSUPPORTED_BY_CORE")
    )

    @Test
    fun putsMemoryAndPinnedInTier0AndPrunesUnsupportedAndDuplicates() {
        val srv1 = ServerConfigEntity(
            id = 1L, name = "Fast", protocol = Protocol.VLESS.name,
            address = "a.example.com", port = 443, rawUri = "vless://u@a.example.com:443?security=tls&type=ws#Fast",
            transport = "ws", security = "tls", sni = "a.example.com"
        )
        val srvDup = srv1.copy(id = 2L, name = "Dup")
        val srvHy2 = ServerConfigEntity(
            id = 3L, name = "Hy2", protocol = Protocol.HYSTERIA2.name,
            address = "h.example.com", port = 443, rawUri = "hysteria2://p@h.example.com:443#Hy2",
            unsupportedReason = "UNSUPPORTED_BY_CORE"
        )
        val mem = listOf(
            NetworkPathMemoryEntity("op_43211", "k1", EngineId.XRAY.name, serverId = 1L, displayName = "Fast", delayMs = 120L, successCount = 3)
        )
        val snapshot = gen.generateInitialMatrix(
            servers = listOf(srv1, srvDup, srvHy2),
            memory = mem,
            edges = emptyList(),
            settings = NodSettings(),
            warpAccount = null,
            capabilities = caps
        )

        assertEquals(1, snapshot.tier0.size)
        assertEquals(1L, snapshot.tier0.first().serverId)
        assertEquals(SearchTier.TIER_0_MEMORY, snapshot.tier0.first().tier)
        assertTrue(snapshot.prunedCount >= 2)
    }

    @Test
    fun generatesTier2MutationsFromWinnerAndEdges() {
        val srv = ServerConfigEntity(
            id = 1L, name = "Base", protocol = Protocol.VLESS.name,
            address = "a.example.com", port = 443, rawUri = "vless://u@a.example.com:443?security=tls&type=ws#Base",
            transport = "ws", security = "tls", sni = "a.example.com"
        )
        val init = gen.generateInitialMatrix(listOf(srv), emptyList(), emptyList(), NodSettings(), null, caps)
        val winner = init.orderedInitial.first()
        val edges = listOf(
            EdgeScanResultEntity("104.16.1.1", 443, "op_43211", 80L, true, "speed.cloudflare.com")
        )
        val muts = gen.generateTier2Mutations(
            winner = winner,
            sniCandidates = listOf("cdn.jsdelivr.net"),
            fingerprints = listOf("firefox"),
            fragmentIds = listOf("tlshello-light"),
            edges = edges,
            excludedKeys = setOf(winner.canonicalKey),
            limit = 10
        )
        assertTrue(muts.isNotEmpty())
        assertTrue(muts.all { it.tier == SearchTier.TIER_2_MUTATE })
    }
}
