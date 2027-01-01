package com.nod.vpn

import com.nod.vpn.core.diagnostics.DiagnosticCause
import com.nod.vpn.core.diagnostics.DiagnosticEngine
import com.nod.vpn.core.engine.ProbeFailureReason
import com.nod.vpn.core.network.NetworkEnvironment
import com.nod.vpn.core.network.NetworkSnapshot
import com.nod.vpn.core.network.NetworkTransportType
import org.junit.Assert.assertEquals
import org.junit.Test

class DiagnosticEngineTest {

    @Test
    fun reportsMissingCoreBeforeOtherCauses() {
        val finding = DiagnosticEngine.diagnoseFailure(
            network = null,
            probeFailures = listOf(ProbeFailureReason.TIMEOUT),
            hasUsableServers = true,
            hasCoreAvailable = false
        )
        assertEquals(DiagnosticCause.MISSING_CORE, finding.cause)
    }

    @Test
    fun reportsTunAndPortConflictAccurately() {
        assertEquals(
            DiagnosticCause.TUN_ERROR,
            DiagnosticEngine.diagnoseFailure(null, emptyList(), true, true, tunFailed = true).cause
        )
        assertEquals(
            DiagnosticCause.CORE_PORT_CONFLICT,
            DiagnosticEngine.diagnoseFailure(null, emptyList(), true, true, portConflict = true).cause
        )
    }

    @Test
    fun reportsDnsAndNoGlobalInternetOnIntranetOnly() {
        val dnsSnap = NetworkSnapshot(
            transport = NetworkTransportType.CELLULAR,
            environment = NetworkEnvironment.DNS_FAILURE,
            hasActiveInterface = true
        )
        assertEquals(
            DiagnosticCause.DNS_FAILURE,
            DiagnosticEngine.diagnoseFailure(dnsSnap, emptyList(), true, true).cause
        )

        val intranetSnap = NetworkSnapshot(
            transport = NetworkTransportType.CELLULAR,
            environment = NetworkEnvironment.IRAN_INTRANET_ONLY,
            hasActiveInterface = true,
            intranetReachable = true
        )
        assertEquals(
            DiagnosticCause.NO_GLOBAL_INTERNET,
            DiagnosticEngine.diagnoseFailure(
                intranetSnap,
                listOf(ProbeFailureReason.HTTP_NOT_204),
                true,
                true
            ).cause
        )
    }

    @Test
    fun reportsTlsResetAndInvalidSource() {
        assertEquals(
            DiagnosticCause.INVALID_SOURCE,
            DiagnosticEngine.diagnoseFailure(null, emptyList(), hasUsableServers = false, hasCoreAvailable = true).cause
        )
        assertEquals(
            DiagnosticCause.TLS_ERROR,
            DiagnosticEngine.diagnoseFailure(
                network = NetworkSnapshot(NetworkTransportType.WIFI, NetworkEnvironment.GLOBAL_INTERNET, true, globalInternetReachable = true),
                probeFailures = listOf(ProbeFailureReason.TLS_RESET, ProbeFailureReason.TLS_RESET, ProbeFailureReason.TIMEOUT),
                hasUsableServers = true,
                hasCoreAvailable = true
            ).cause
        )
    }

    @Test
    fun reportsCoreErrorWithRealProbeDetail() {
        val finding = DiagnosticEngine.diagnoseFailure(
            network = NetworkSnapshot(NetworkTransportType.WIFI, NetworkEnvironment.GLOBAL_INTERNET, true, globalInternetReachable = true),
            probeFailures = listOf(ProbeFailureReason.CORE_ERROR, ProbeFailureReason.CORE_ERROR),
            hasUsableServers = true,
            hasCoreAvailable = true,
            probeDetails = listOf("Xray config rejected", "Xray config rejected")
        )
        assertEquals(DiagnosticCause.ROUTE_ERROR, finding.cause)
        assertEquals("Xray config rejected", finding.detail)
    }
}
