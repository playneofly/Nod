package com.nod.vpn.core.intelligence

import com.nod.vpn.data.model.ServerConfigEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointIntelligenceTest {

    @Test
    fun `isExpired returns true for old untested unpinned config`() {
        val now = 100L * 24L * 3_600_000L
        val stale = ServerConfigEntity(
            name = "old",
            protocol = "VLESS",
            address = "old.example.com",
            port = 443,
            rawUri = "vless://1@old.example.com:443#old",
            createdAt = now - (10L * 24L * 3_600_000L),
            successCount = 0,
            isPinned = false
        )
        assertTrue(EndpointIntelligence.isExpired(stale, now))
    }

    @Test
    fun `isExpired never expires pinned config`() {
        val now = 100L * 24L * 3_600_000L
        val pinned = ServerConfigEntity(
            name = "pinned",
            protocol = "VLESS",
            address = "pin.example.com",
            port = 443,
            rawUri = "vless://1@pin.example.com:443#pinned",
            createdAt = now - (30L * 24L * 3_600_000L),
            successCount = 0,
            isPinned = true
        )
        assertFalse(EndpointIntelligence.isExpired(pinned, now))
    }

    @Test
    fun `extractDeclaredRegion only returns explicit matches and never invents`() {
        assertEquals("آلمان", EndpointIntelligence.extractDeclaredRegion("🇩🇪 Fast Node"))
        assertEquals("هلند", EndpointIntelligence.extractDeclaredRegion("NL Amsterdam Edge"))
        assertEquals("", EndpointIntelligence.extractDeclaredRegion("Node-42-Random"))
    }

    @Test
    fun `rankCandidates prioritizes pinned usable fast nodes`() {
        val now = System.currentTimeMillis()
        val pinned = ServerConfigEntity(
            id = 1, name = "Pinned", protocol = "VLESS", address = "p.example.com", port = 443,
            rawUri = "vless://1@p.example.com:443#p", isPinned = true, lastDelayMs = 400L, lastTestedAt = now, successCount = 1
        )
        val fast = ServerConfigEntity(
            id = 2, name = "Fast", protocol = "VLESS", address = "f.example.com", port = 443,
            rawUri = "vless://2@f.example.com:443#f", isPinned = false, lastDelayMs = 95L, lastTestedAt = now, successCount = 10
        )
        val unsupported = ServerConfigEntity(
            id = 3, name = "Hy2", protocol = "HYSTERIA2", address = "h.example.com", port = 443,
            rawUri = "hysteria2://pw@h.example.com:443#h", unsupportedReason = "UNSUPPORTED_BY_CORE"
        )
        val ranked = EndpointIntelligence.rankCandidates(listOf(unsupported, fast, pinned), now)
        assertEquals(listOf(1L, 2L, 3L), ranked.map { it.id })
    }

    @Test
    fun `summarizeCatalog accurately counts connectable and unsupported`() {
        val now = System.currentTimeMillis()
        val good = ServerConfigEntity(
            id = 1, name = "Good", protocol = "VLESS", address = "g.example.com", port = 443,
            rawUri = "vless://1@g.example.com:443#g", lastDelayMs = 150L, lastTestedAt = now, successCount = 5
        )
        val bad = ServerConfigEntity(
            id = 2, name = "Off", protocol = "VLESS", address = "b.example.com", port = 443,
            rawUri = "vless://2@b.example.com:443#b", lastDelayMs = -1L, lastTestedAt = now, failCount = 3
        )
        val unsup = ServerConfigEntity(
            id = 3, name = "Hy2", protocol = "HYSTERIA2", address = "h.example.com", port = 443,
            rawUri = "hysteria2://pw@h.example.com:443#h", unsupportedReason = "UNSUPPORTED_BY_CORE"
        )
        val summary = EndpointIntelligence.summarizeCatalog(listOf(good, bad, unsup), now)
        assertEquals(3, summary.totalDiscovered)
        assertEquals(1, summary.validatedConnectable)
        assertEquals(1, summary.offlineCount)
        assertEquals(1, summary.unsupportedCount)
    }
}
