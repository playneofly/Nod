package com.nod.vpn

import com.nod.vpn.data.edge.EdgeHunter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeHunterTest {

    @Test
    fun validatesIpv4Literals() {
        assertTrue(EdgeHunter.isIpv4Literal("104.16.0.1"))
        assertFalse(EdgeHunter.isIpv4Literal("999.1.1.1"))
        assertFalse(EdgeHunter.isIpv4Literal("speed.cloudflare.com"))
    }

    @Test
    fun expandsCidrDeterministicallyWithinBounds() {
        val first = EdgeHunter.sampleFromSingleCidr("104.16.0.0/24", count = 4, seedOffset = 1)
        val second = EdgeHunter.sampleFromSingleCidr("104.16.0.0/24", count = 4, seedOffset = 1)
        assertEquals(4, first.size)
        assertEquals(first, second)
        assertTrue(first.all { it.startsWith("104.16.0.") })

        val multi = EdgeHunter.expandSampledIpv4(listOf("104.16.0.0/24", "172.64.0.0/24"), maxCandidates = 6)
        assertEquals(6, multi.size)
        assertEquals(6, multi.distinct().size)
    }
}
