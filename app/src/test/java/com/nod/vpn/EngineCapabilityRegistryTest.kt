package com.nod.vpn.core.engine

import com.nod.vpn.data.settings.EngineId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineCapabilityRegistryTest {

    @Test
    fun `missing optional engines honestly report UNSUPPORTED`() {
        val caps = BuildCoreCapabilities(
            xrayAvailable = true,
            xrayVersion = "1.8.24",
            tun2SocksAvailable = true,
            psiphonAvailable = false,
            torAvailable = false,
            iptProxyAvailable = false,
            dnsttBinaryAvailable = false
        )
        val snapshot = EngineCapabilityRegistry.buildSnapshot(
            caps = caps,
            hasWarpAccount = false,
            activeEngineId = null,
            isConnecting = false,
            isConnected = false
        ).associateBy { it.engineId }

        assertEquals(RegistryState.READY, snapshot[EngineId.XRAY]?.state)
        assertEquals(RegistryState.INSTALLED, snapshot[EngineId.WARP]?.state)
        assertFalse(snapshot[EngineId.WARP]!!.initialized)
        assertEquals(RegistryState.UNSUPPORTED, snapshot[EngineId.PSIPHON]?.state)
        assertEquals(RegistryState.UNSUPPORTED, snapshot[EngineId.TOR]?.state)
        assertEquals(RegistryState.UNSUPPORTED, snapshot[EngineId.DNS_TUNNEL]?.state)
    }

    @Test
    fun `connected active engine reports CONNECTED state`() {
        val caps = BuildCoreCapabilities(
            xrayAvailable = true,
            xrayVersion = "1.8.24",
            tun2SocksAvailable = true,
            psiphonAvailable = false,
            torAvailable = false,
            iptProxyAvailable = false,
            dnsttBinaryAvailable = false
        )
        val snapshot = EngineCapabilityRegistry.buildSnapshot(
            caps = caps,
            hasWarpAccount = true,
            activeEngineId = EngineId.WARP.name,
            isConnecting = false,
            isConnected = true
        ).associateBy { it.engineId }

        assertEquals(RegistryState.CONNECTED, snapshot[EngineId.WARP]?.state)
        assertTrue(snapshot[EngineId.WARP]!!.initialized)
    }

    @Test
    fun `missing libv2ray marks XRAY and WARP UNSUPPORTED`() {
        val caps = BuildCoreCapabilities(
            xrayAvailable = false,
            xrayVersion = null,
            tun2SocksAvailable = true,
            psiphonAvailable = false,
            torAvailable = false,
            iptProxyAvailable = false,
            dnsttBinaryAvailable = false
        )
        val snapshot = EngineCapabilityRegistry.buildSnapshot(
            caps = caps,
            hasWarpAccount = true,
            activeEngineId = EngineId.XRAY.name,
            isConnecting = false,
            isConnected = true
        ).associateBy { it.engineId }

        assertEquals(RegistryState.UNSUPPORTED, snapshot[EngineId.XRAY]?.state)
        assertEquals(RegistryState.UNSUPPORTED, snapshot[EngineId.WARP]?.state)
    }
}
