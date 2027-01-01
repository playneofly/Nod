package com.nod.vpn

import com.nod.vpn.core.network.NetworkEnvironment
import com.nod.vpn.core.network.NetworkIntelligenceEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkIntelligenceEngineTest {

    @Test
    fun detectsGlobalInternetWhen204Succeeds() {
        val env = NetworkIntelligenceEngine.classifyEnvironment(
            hasActiveInterface = true,
            dnsResolvedAny = true,
            dnsPoisonDetected = false,
            intranetReachable = true,
            globalReachable = true,
            captivePortalDetected = false
        )
        assertEquals(NetworkEnvironment.GLOBAL_INTERNET, env)
    }

    @Test
    fun detectsIranIntranetOnlyWhenDomesticWorksAndGlobalFails() {
        val env = NetworkIntelligenceEngine.classifyEnvironment(
            hasActiveInterface = true,
            dnsResolvedAny = true,
            dnsPoisonDetected = false,
            intranetReachable = true,
            globalReachable = false,
            captivePortalDetected = false
        )
        assertEquals(NetworkEnvironment.IRAN_INTRANET_ONLY, env)
    }

    @Test
    fun detectsDnsFailureWhenInterfaceUpButNothingResolves() {
        val env = NetworkIntelligenceEngine.classifyEnvironment(
            hasActiveInterface = true,
            dnsResolvedAny = false,
            dnsPoisonDetected = false,
            intranetReachable = false,
            globalReachable = false,
            captivePortalDetected = false
        )
        assertEquals(NetworkEnvironment.DNS_FAILURE, env)
    }

    @Test
    fun detectsCaptivePortalOrDnsPoisoning() {
        assertEquals(
            NetworkEnvironment.CAPTIVE_PORTAL_OR_RESTRICTED,
            NetworkIntelligenceEngine.classifyEnvironment(
                hasActiveInterface = true,
                dnsResolvedAny = true,
                dnsPoisonDetected = true,
                intranetReachable = false,
                globalReachable = false,
                captivePortalDetected = false
            )
        )
        assertEquals(
            NetworkEnvironment.CAPTIVE_PORTAL_OR_RESTRICTED,
            NetworkIntelligenceEngine.classifyEnvironment(
                hasActiveInterface = true,
                dnsResolvedAny = true,
                dnsPoisonDetected = false,
                intranetReachable = true,
                globalReachable = false,
                captivePortalDetected = true
            )
        )
    }

    @Test
    fun detectsOfflineAndNoDestinationAccess() {
        assertEquals(
            NetworkEnvironment.OFFLINE,
            NetworkIntelligenceEngine.classifyEnvironment(
                hasActiveInterface = false,
                dnsResolvedAny = false,
                dnsPoisonDetected = false,
                intranetReachable = false,
                globalReachable = false,
                captivePortalDetected = false
            )
        )
        assertEquals(
            NetworkEnvironment.NO_DESTINATION_ACCESS,
            NetworkIntelligenceEngine.classifyEnvironment(
                hasActiveInterface = true,
                dnsResolvedAny = true,
                dnsPoisonDetected = false,
                intranetReachable = false,
                globalReachable = false,
                captivePortalDetected = false
            )
        )
    }

    @Test
    fun identifiesKnownSinkholeIps() {
        assertTrue(NetworkIntelligenceEngine.isSinkholeIp("10.10.34.36"))
        assertTrue(NetworkIntelligenceEngine.isSinkholeIp("10.10.35.1"))
        assertTrue(NetworkIntelligenceEngine.isSinkholeIp("0.0.0.0"))
        assertFalse(NetworkIntelligenceEngine.isSinkholeIp("1.1.1.1"))
        assertFalse(NetworkIntelligenceEngine.isSinkholeIp("104.16.1.1"))
    }
}
