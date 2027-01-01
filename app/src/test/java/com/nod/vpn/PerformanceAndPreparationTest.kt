package com.nod.vpn

import com.nod.vpn.core.diagnostics.BottleneckType
import com.nod.vpn.core.diagnostics.DestinationCheckResult
import com.nod.vpn.core.diagnostics.PerformanceDiagnosticEngine
import com.nod.vpn.core.engine.AutoConnector
import com.nod.vpn.core.engine.CandidateMatrixGenerator
import com.nod.vpn.core.engine.CandidateTuple
import com.nod.vpn.core.engine.ConnectionEngine
import com.nod.vpn.core.engine.EngineCapabilities
import com.nod.vpn.core.engine.EngineStatus
import com.nod.vpn.core.engine.ProbeResult
import com.nod.vpn.core.engine.SearchTier
import com.nod.vpn.core.evaluation.EvaluationMetrics
import com.nod.vpn.core.evaluation.ServerEvaluationEngine
import com.nod.vpn.core.network.SmartDnsManager
import com.nod.vpn.data.model.NetworkPathMemoryEntity
import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.data.settings.WarpAccount
import com.nod.vpn.data.xray.XrayBuildOptions
import com.nod.vpn.data.xray.XrayConfigBuilder
import com.nod.vpn.vpn.Tun2SocksBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun xrayConfigUsesAsIsRoutingIpv4DnsBufferPolicyAndBlocksUdp443ForTcpProxies() {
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

        val policyLevel0 = root["policy"]!!.jsonObject["levels"]!!.jsonObject["0"]!!.jsonObject
        assertEquals(4096, policyLevel0["bufferSize"]!!.jsonPrimitive.int)
    }

    @Test
    fun ephemeralHttpOnlyConfigExcludesSocksAndBindsCustomHttpPort() {
        val vless = ServerConfigEntity(
            id = 2L,
            name = "NL Speed",
            protocol = Protocol.VLESS.name,
            address = "5.6.7.8",
            port = 443,
            rawUri = "vless://11111111-1111-1111-1111-111111111111@5.6.7.8:443?security=tls&type=ws#NL",
            transport = "ws",
            security = "tls",
            sni = "nl.example.com"
        )
        val raw = XrayConfigBuilder.buildFullConfig(
            config = vless,
            options = XrayBuildOptions(
                localHttpPortOverride = 45678,
                includeSocksInbound = false
            )
        )
        val root = Json.parseToJsonElement(raw).jsonObject
        val inbounds = root["inbounds"]!!.jsonArray
        assertEquals(1, inbounds.size)
        val httpInbound = inbounds.first().jsonObject
        assertEquals("http", httpInbound["protocol"]!!.jsonPrimitive.content)
        assertEquals(45678, httpInbound["port"]!!.jsonPrimitive.int)
    }

    @Test
    fun warpConfigPreservesUdp443AndUsesStandard1500TunMtu() {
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
        assertEquals(1500, Tun2SocksBridge.TUN_MTU)
    }

    @Test
    fun smartDnsManagerPrioritizesDohBeforeFallbackIps() = runBlocking {
        SmartDnsManager.clearCache()
        val ipRes = SmartDnsManager.resolveHost("104.16.132.229")
        assertTrue(ipRes.success)
        assertEquals("104.16.132.229", ipRes.resolvedIp)
        assertEquals(0L, ipRes.latencyMs)

        val servers = SmartDnsManager.buildXrayDnsServers("9.9.9.9", "1.0.0.1")
        assertEquals("https://1.1.1.1/dns-query", servers[0])
        assertEquals("https://8.8.8.8/dns-query", servers[1])
        assertTrue(servers.contains("9.9.9.9"))
        assertTrue(servers.contains("1.0.0.1"))
    }

    @Test
    fun candidateMatrixRejectsSlowRelayFromTier0MemoryAndRanksFastServerHigher() {
        val slowSrv = ServerConfigEntity(
            id = 1L, name = "DE-Slow", protocol = Protocol.VLESS.name,
            address = "1.1.1.1", port = 443, rawUri = "vless://1@1.1.1.1:443#DE1",
            lastDelayMs = 95L,
            downloadBps = 30_000L, // congested relay
            successCount = 2
        )
        val fastSrv = ServerConfigEntity(
            id = 2L, name = "DE-Fast", protocol = Protocol.VLESS.name,
            address = "2.2.2.2", port = 443, rawUri = "vless://2@2.2.2.2:443#DE2",
            lastDelayMs = 110L,
            downloadBps = 1_500_000L,
            successCount = 3
        )
        val mem = listOf(
            NetworkPathMemoryEntity("op_1", "k1", EngineId.XRAY.name, serverId = 1L, displayName = "DE-Slow", delayMs = 95L, successCount = 2),
            NetworkPathMemoryEntity("op_1", "k2", EngineId.XRAY.name, serverId = 2L, displayName = "DE-Fast", delayMs = 110L, successCount = 3)
        )

        val gen = CandidateMatrixGenerator()
        val snapshot = gen.generateInitialMatrix(
            servers = listOf(slowSrv, fastSrv),
            memory = mem,
            edges = emptyList(),
            settings = NodSettings(),
            warpAccount = null,
            capabilities = caps
        )
        assertEquals(listOf(2L), snapshot.tier0.map { it.serverId })
        assertTrue(snapshot.tier1.any { it.serverId == 1L })
    }

    @Test
    fun autoConnectorPicksHigherRealBandwidthWinnerOverLowLatency204Relay() = runBlocking {
        val lowLatencySlow = CandidateTuple("slow204", EngineId.XRAY, "VLESS", "1.1.1.1", 443, displayName = "Slow204")
        val fastBandwidth = CandidateTuple("fastBw", EngineId.XRAY, "VLESS", "2.2.2.2", 443, displayName = "FastBw")
        val engine = object : ConnectionEngine {
            override val id: EngineId = EngineId.XRAY
            override val displayNameFa: String = "Xray"
            override val status: StateFlow<EngineStatus> = MutableStateFlow(EngineStatus.IDLE)
            override val capabilities = EngineCapabilities(EngineId.XRAY, availableInBuild = true)
            override suspend fun prepare(settings: NodSettings): Boolean = true
            override suspend fun probe(tuple: CandidateTuple, settings: NodSettings, timeoutMs: Long): ProbeResult {
                return if (tuple.canonicalKey == "slow204") {
                    delay(20)
                    ProbeResult(tuple, true, delayMs = 90L)
                } else {
                    delay(60)
                    ProbeResult(tuple, true, delayMs = 180L)
                }
            }
            override suspend fun start(tuple: CandidateTuple, settings: NodSettings): Boolean = true
            override suspend fun stop() = Unit
        }
        val connector = AutoConnector(
            engines = mapOf(EngineId.XRAY to engine),
            speedMeasureFn = { res ->
                if (res.tuple.canonicalKey == "slow204") 25_000L else 1_800_000L
            }
        )
        val outcome = connector.findFirstWorking(
            matrix = CandidateMatrixGenerator.MatrixSnapshot(emptyList(), listOf(lowLatencySlow, fastBandwidth), totalRaw = 2, prunedCount = 0),
            settings = NodSettings(),
            maxRetries = 0
        )
        assertNotNull(outcome.winner)
        assertEquals("fastBw", outcome.winner!!.tuple.canonicalKey)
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
}
