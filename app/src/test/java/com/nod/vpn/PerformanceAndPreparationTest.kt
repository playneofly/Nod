package com.nod.vpn

import com.nod.vpn.core.diagnostics.BottleneckType
import com.nod.vpn.core.diagnostics.DestinationCheckResult
import com.nod.vpn.core.diagnostics.PerformanceDiagnosticEngine
import com.nod.vpn.core.engine.CandidateMatrixGenerator
import com.nod.vpn.core.engine.EngineCapabilities
import com.nod.vpn.core.engine.PreparationProgressState
import com.nod.vpn.core.evaluation.EvaluationMetrics
import com.nod.vpn.core.evaluation.ServerEvaluationEngine
import com.nod.vpn.core.network.SmartDnsManager
import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.ServerReadinessState
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.data.settings.WarpAccount
import com.nod.vpn.data.xray.XrayBuildOptions
import com.nod.vpn.data.xray.XrayConfigBuilder
import com.nod.vpn.vpn.Tun2SocksBridge
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceAndPreparationTest {

    private val caps = mapOf(
        EngineId.XRAY to EngineCapabilities(EngineId.XRAY, availableInBuild = true),
        EngineId.WARP to EngineCapabilities(EngineId.WARP, availableInBuild = true),
        EngineId.PSIPHON to EngineCapabilities(EngineId.PSIPHON, availableInBuild = false),
        EngineId.TOR to EngineCapabilities(EngineId.TOR, availableInBuild = false),
        EngineId.DNS_TUNNEL to EngineCapabilities(EngineId.DNS_TUNNEL, availableInBuild = false)
    )

    @Test
    fun xrayConfigUsesAsIsRoutingIpv4DnsAndBlocksUdp443ForTcpProxies() {
        val vless = ServerConfigEntity(
            id = 1L,
            name = "DE Fast",
            protocol = Protocol.VLESS.name,
            address = "1.2.3.4",
            port = 443,
            rawUri = "vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443?security=tls&type=ws#DE",
            transport = "ws",
            security = "tls",
            sni = "cdn.example.com"
        )
        val dnsList = SmartDnsManager.buildXrayDnsServers("1.1.1.1", "8.8.8.8")
        val raw = XrayConfigBuilder.buildFullConfig(vless, XrayBuildOptions(dnsServers = dnsList))
        val root = Json.parseToJsonElement(raw).jsonObject

        val routing = root["routing"]!!.jsonObject
        assertEquals("AsIs", routing["domainStrategy"]!!.jsonPrimitive.content)

        val rules = routing["rules"]!!.jsonArray
        val hasUdp443Block = rules.any { ruleEl ->
            val obj = ruleEl.jsonObject
            obj["network"]?.jsonPrimitive?.content == "udp" &&
                obj["port"]?.jsonPrimitive?.content == "443" &&
                obj["outboundTag"]?.jsonPrimitive?.content == "block"
        }
        assertTrue("TCP-based VLESS must block QUIC UDP/443 for instant HTTP/2 fallback", hasUdp443Block)

        val dns = root["dns"]!!.jsonObject
        assertEquals("UseIPv4", dns["queryStrategy"]!!.jsonPrimitive.content)
        assertEquals("false", dns["disableCache"]!!.jsonPrimitive.content)
        assertTrue(dns["servers"]!!.jsonArray.isNotEmpty())
    }

    @Test
    fun warpConfigPreservesUdp443AndUsesLowOverheadMtu() {
        val warp = WarpAccount(
            deviceId = "d",
            token = "t",
            privateKey = "priv",
            publicKey = "pub",
            peerPublicKey = "peer",
            addressV4 = "172.16.0.2/32",
            addressV6 = "2606:4700:110::2/128",
            endpoint = "162.159.192.1:2408"
        )
        val raw = XrayConfigBuilder.buildWarpConfig(
            account = warp,
            dnsServers = SmartDnsManager.buildXrayDnsServers("1.1.1.1", "8.8.8.8")
        )
        val root = Json.parseToJsonElement(raw).jsonObject
        val rules = root["routing"]!!.jsonObject["rules"]!!.jsonArray
        val blocksUdp443 = rules.any { ruleEl ->
            val obj = ruleEl.jsonObject
            obj["network"]?.jsonPrimitive?.content == "udp" &&
                obj["port"]?.jsonPrimitive?.content == "443" &&
                obj["outboundTag"]?.jsonPrimitive?.content == "block"
        }
        assertFalse("WARP over WireGuard/UDP must not block UDP/443", blocksUdp443)
        assertTrue(Tun2SocksBridge.TUN_MTU >= 4096)
    }

    @Test
    fun smartDnsManagerHandlesNumericIpsAndUserDnsOrdering() = runBlocking {
        SmartDnsManager.clearCache()
        val ipRes = SmartDnsManager.resolveHost("104.16.132.229")
        assertTrue(ipRes.success)
        assertEquals("104.16.132.229", ipRes.resolvedIp)
        assertEquals(0L, ipRes.latencyMs)

        val servers = SmartDnsManager.buildXrayDnsServers("9.9.9.9", "1.0.0.1")
        assertEquals("tcp://9.9.9.9", servers[0])
        assertEquals("tcp://1.0.0.1", servers[1])
        assertTrue(servers.any { it.startsWith("https://") })
    }

    @Test
    fun readinessExpirationTtlMarksStaleReadyAsNeedsRecheck() {
        val now = 1_700_000_000_000L
        val freshReady = ServerConfigEntity(
            name = "DE-1",
            protocol = Protocol.VLESS.name,
            address = "1.1.1.1",
            port = 443,
            rawUri = "vless://a@1.1.1.1:443#DE1",
            readinessState = ServerReadinessState.READY.name,
            lastPreparedAt = now - 5L * 60_000L
        )
        assertEquals(ServerReadinessState.READY, freshReady.effectiveReadiness(now))

        val expiredReady = freshReady.copy(lastPreparedAt = now - 45L * 60_000L)
        assertEquals(ServerReadinessState.NEEDS_RECHECK, expiredReady.effectiveReadiness(now))

        val failed = freshReady.copy(readinessState = ServerReadinessState.FAILED.name)
        assertEquals(ServerReadinessState.FAILED, failed.effectiveReadiness(now))
    }

    @Test
    fun candidateMatrixRanksReadyServersBeforeRecheckAndFailed() {
        val now = System.currentTimeMillis()
        val failedSrv = ServerConfigEntity(
            id = 1L, name = "DE-Failed", protocol = Protocol.VLESS.name,
            address = "1.1.1.1", port = 443, rawUri = "vless://1@1.1.1.1:443#DE1",
            readinessState = ServerReadinessState.FAILED.name,
            lastPreparedAt = now,
            lastDelayMs = 40L
        )
        val recheckSrv = ServerConfigEntity(
            id = 2L, name = "DE-Recheck", protocol = Protocol.VLESS.name,
            address = "2.2.2.2", port = 443, rawUri = "vless://2@2.2.2.2:443#DE2",
            readinessState = ServerReadinessState.NEEDS_RECHECK.name
        )
        val readySrv = ServerConfigEntity(
            id = 3L, name = "DE-Ready", protocol = Protocol.VLESS.name,
            address = "3.3.3.3", port = 443, rawUri = "vless://3@3.3.3.3:443#DE3",
            readinessState = ServerReadinessState.READY.name,
            lastPreparedAt = now,
            lastDelayMs = 110L,
            downloadBps = 900_000L,
            successCount = 3
        )

        val gen = CandidateMatrixGenerator()
        val snapshot = gen.generateInitialMatrix(
            servers = listOf(failedSrv, recheckSrv, readySrv),
            memory = emptyList(),
            edges = emptyList(),
            settings = NodSettings(),
            warpAccount = null,
            capabilities = caps
        )
        val xrayIds = snapshot.tier1.filter { it.engineId == EngineId.XRAY && it.fragmentProfileId == null }.map { it.serverId }
        assertEquals(3L, xrayIds.first())
    }

    @Test
    fun evaluationEngineRewardsThroughputAndLowLoss() {
        val fast = ServerEvaluationEngine.scoreAndClassify(
            EvaluationMetrics(
                dnsResolved = true,
                latencyMs = 120L,
                packetLossPct = 0f,
                successRatePct = 100f,
                throughputBps = 1_500_000L,
                uploadBps = 400_000L,
                protocolOverheadScore = 6f
            )
        )
        val slow = ServerEvaluationEngine.scoreAndClassify(
            EvaluationMetrics(
                dnsResolved = true,
                latencyMs = 120L,
                packetLossPct = 15f,
                successRatePct = 80f,
                throughputBps = 40_000L,
                uploadBps = 10_000L,
                protocolOverheadScore = 0f
            )
        )
        assertTrue(fast.score > slow.score)
    }

    @Test
    fun bottleneckDiagnosticsIdentifiesRealCausesAccurately() {
        val allReachable = listOf(
            DestinationCheckResult("Google", "https://www.google.com", true, 204, 180L, 190L),
            DestinationCheckResult("Instagram", "https://www.instagram.com", true, 200, 220L, 250L)
        )
        assertEquals(
            BottleneckType.HEALTHY,
            PerformanceDiagnosticEngine.diagnoseBottleneck(200L, 1_200_000L, 400_000L, 0f, allReachable)
        )
        assertEquals(
            BottleneckType.LOW_DOWNLOAD_SPEED,
            PerformanceDiagnosticEngine.diagnoseBottleneck(200L, 90_000L, 200_000L, 0f, allReachable)
        )
        assertEquals(
            BottleneckType.HIGH_TTFB_CONGESTION,
            PerformanceDiagnosticEngine.diagnoseBottleneck(2400L, 1_200_000L, 400_000L, 0f, allReachable)
        )
        assertEquals(
            BottleneckType.PACKET_LOSS_HIGH,
            PerformanceDiagnosticEngine.diagnoseBottleneck(200L, 1_200_000L, 400_000L, 33f, allReachable)
        )
        val partial = listOf(
            DestinationCheckResult("Google", "https://www.google.com", true, 204, 200L, 210L),
            DestinationCheckResult("Instagram", "https://www.instagram.com", false, note = "SocketTimeoutException")
        )
        assertEquals(
            BottleneckType.PARTIAL_DESTINATION_BLOCK,
            PerformanceDiagnosticEngine.diagnoseBottleneck(200L, 1_200_000L, 400_000L, 0f, partial)
        )
    }

    @Test
    fun preparationProgressFormatsExpectedPersianLabels() {
        val active = PreparationProgressState(isPreparing = true, currentIndex = 3, totalCount = 7)
        assertEquals("در حال آماده سازی سرور 3 از 7", active.progressMessageFa)

        val done = PreparationProgressState(
            isPreparing = false,
            currentIndex = 7,
            totalCount = 7,
            readyCount = 5,
            failedCount = 2,
            finished = true
        )
        assertEquals("آماده سازی تمام شد", done.progressMessageFa)
        assertEquals("5 سرور آماده • 2 سرور در دسترس نیستند", done.summaryCountersFa)
    }
}
