package com.nod.vpn

import com.nod.vpn.core.engine.CandidateMatrixGenerator
import com.nod.vpn.core.engine.EngineCapabilities
import com.nod.vpn.core.intelligence.AUTO_COUNTRY_CODE
import com.nod.vpn.core.intelligence.EndpointIntelligence
import com.nod.vpn.core.network.ExitIpChecker
import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.data.settings.WarpAccount
import com.nod.vpn.data.xray.XrayConfigBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CountryAndProbeConfigTest {

    private val caps = mapOf(
        EngineId.XRAY to EngineCapabilities(EngineId.XRAY, availableInBuild = true),
        EngineId.WARP to EngineCapabilities(EngineId.WARP, availableInBuild = true),
        EngineId.PSIPHON to EngineCapabilities(EngineId.PSIPHON, availableInBuild = false, unsupportedReason = "UNSUPPORTED_BY_CORE"),
        EngineId.TOR to EngineCapabilities(EngineId.TOR, availableInBuild = false, unsupportedReason = "UNSUPPORTED_BY_CORE"),
        EngineId.DNS_TUNNEL to EngineCapabilities(EngineId.DNS_TUNNEL, availableInBuild = false, unsupportedReason = "UNSUPPORTED_BY_CORE")
    )

    private val sampleWarp = WarpAccount(
        deviceId = "dev1",
        token = "tok1",
        privateKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        publicKey = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=",
        peerPublicKey = "bmXOC+F1FxEMF9dyiK2H5/1SUtzH0JuVo51h2wPfgyo=",
        addressV4 = "172.16.0.2/32",
        addressV6 = "2606:4700:110::2/128",
        endpoint = "162.159.192.1:2408"
    )

    @Test
    fun probeConfigsHaveEmptyInboundsToPreventParallelPortCollisions() {
        val srv = ServerConfigEntity(
            id = 1L,
            name = "🇩🇪 Germany Fast",
            protocol = Protocol.VLESS.name,
            address = "de.example.com",
            port = 443,
            rawUri = "vless://11111111-1111-1111-1111-111111111111@de.example.com:443?security=tls&type=ws#DE",
            transport = "ws",
            security = "tls",
            sni = "de.example.com"
        )
        val xrayProbe = XrayConfigBuilder.buildProbeConfig(srv)
        assertTrue(xrayProbe.contains("\"inbounds\":[]"))
        assertTrue(xrayProbe.contains("\"address\":\"de.example.com\""))
        assertTrue(xrayProbe.contains("\"id\":\"11111111-1111-1111-1111-111111111111\""))
        assertFalse(xrayProbe.contains("\"vnext\""))
        assertFalse(xrayProbe.contains("\"servers\""))
        assertFalse(xrayProbe.contains("10808"))
        assertFalse(xrayProbe.contains("10809"))

        val xrayFull = XrayConfigBuilder.buildFullConfig(srv)
        assertTrue(xrayFull.contains("\"tag\":\"dns-out\""))
        assertTrue(xrayFull.contains("\"protocol\":\"dns\""))
        assertTrue(xrayFull.contains("\"outboundTag\":\"dns-out\""))

        val hy2Srv = ServerConfigEntity(
            id = 2L,
            name = "🇳🇱 NL Hy2",
            protocol = Protocol.HYSTERIA2.name,
            address = "hy2.example.com",
            port = 443,
            rawUri = "hysteria2://secret@hy2.example.com:443?sni=hy2.example.com#NL",
            transport = "hysteria",
            security = "tls",
            sni = "hy2.example.com"
        )
        val hy2Probe = XrayConfigBuilder.buildProbeConfig(hy2Srv)
        assertTrue(hy2Probe.contains("\"protocol\":\"hysteria\""))
        assertTrue(hy2Probe.contains("\"hysteriaSettings\""))
        assertTrue(hy2Probe.contains("\"auth\":\"secret\""))

        val warpProbe = XrayConfigBuilder.buildWarpProbeConfig(sampleWarp)
        assertTrue(warpProbe.contains("\"inbounds\":[]"))
        assertFalse(warpProbe.contains("10808"))
        assertFalse(warpProbe.contains("10809"))
    }

    @Test
    fun extractsDeclaredCountriesAndNeverFabricatesUnknown() {
        assertEquals("DE", EndpointIntelligence.extractCountry("🇩🇪 Frankfurt #1")?.code)
        assertEquals("NL", EndpointIntelligence.extractCountry("VLESS | Amsterdam | WS")?.code)
        assertEquals("FI", EndpointIntelligence.extractCountry("[FI] Fast Node")?.code)
        assertNull(EndpointIntelligence.extractCountry("Fast WS TLS CDN Node 01"))

        val de = ServerConfigEntity(
            id = 1L, name = "🇩🇪 DE-1", protocol = Protocol.VLESS.name,
            address = "de.example.com", port = 443, rawUri = "vless://1@de.example.com:443#DE",
            lastDelayMs = 110L, successCount = 2
        )
        val nl = ServerConfigEntity(
            id = 2L, name = "🇳🇱 NL-1", protocol = Protocol.VLESS.name,
            address = "nl.example.com", port = 443, rawUri = "vless://2@nl.example.com:443#NL"
        )
        val unknown = ServerConfigEntity(
            id = 3L, name = "Unknown Edge", protocol = Protocol.VLESS.name,
            address = "u.example.com", port = 443, rawUri = "vless://3@u.example.com:443#U"
        )
        val grouped = EndpointIntelligence.groupCountries(listOf(de, nl, unknown))
        assertEquals(2, grouped.size)
        assertEquals("DE", grouped.first().info.code)
        assertEquals(1, grouped.first().connectableCount)
    }

    @Test
    fun matrixGeneratorStrictlyFiltersBySelectedCountryAndAddsAutoFragment() {
        val gen = CandidateMatrixGenerator()
        val de = ServerConfigEntity(
            id = 1L, name = "🇩🇪 Germany TLS", protocol = Protocol.VLESS.name,
            address = "de.example.com", port = 443,
            rawUri = "vless://u@de.example.com:443?security=tls&type=ws#DE",
            transport = "ws", security = "tls", sni = "de.example.com"
        )
        val nl = ServerConfigEntity(
            id = 2L, name = "🇳🇱 Netherlands TLS", protocol = Protocol.VLESS.name,
            address = "nl.example.com", port = 443,
            rawUri = "vless://u@nl.example.com:443?security=tls&type=ws#NL",
            transport = "ws", security = "tls", sni = "nl.example.com"
        )

        val strictDe = gen.generateInitialMatrix(
            servers = listOf(de, nl),
            memory = emptyList(),
            edges = emptyList(),
            settings = NodSettings(selectedCountryCode = "DE"),
            warpAccount = sampleWarp,
            capabilities = caps
        )
        val tuples = strictDe.orderedInitial
        assertTrue(tuples.isNotEmpty())
        assertTrue(tuples.all { it.engineId == EngineId.XRAY && it.serverId == 1L })
        assertTrue(tuples.any { it.fragmentProfileId == "tlshello-light" })
        assertTrue(tuples.any { it.fragmentProfileId == "tlshello-tight" })

        val autoMode = gen.generateInitialMatrix(
            servers = listOf(de, nl),
            memory = emptyList(),
            edges = emptyList(),
            settings = NodSettings(selectedCountryCode = AUTO_COUNTRY_CODE),
            warpAccount = sampleWarp,
            capabilities = caps
        )
        assertTrue(autoMode.orderedInitial.any { it.engineId == EngineId.WARP })
    }

    @Test
    fun exitIpCheckerParsesIpWhoIsAndIpSbAndRejectsFailure() {
        val ipWho = """{"success":true,"ip":"185.220.101.1","country":"Germany","country_code":"DE","connection":{"isp":"Example Net"}}"""
        val parsed1 = ExitIpChecker.parseGeoJson(ipWho)
        assertNotNull(parsed1)
        assertEquals("185.220.101.1", parsed1?.ip)
        assertEquals("DE", parsed1?.countryCode)
        assertEquals("آلمان", parsed1?.countryNameFa)
        assertEquals("🇩🇪", parsed1?.countryFlag)

        val ipSb = """{"ip":"91.108.56.10","country":"Netherlands","country_code":"NL","organization":"AS1234"}"""
        val parsed2 = ExitIpChecker.parseGeoJson(ipSb)
        assertNotNull(parsed2)
        assertEquals("NL", parsed2?.countryCode)
        assertEquals("هلند", parsed2?.countryNameFa)

        val fail = """{"success":false,"message":"reserved range"}"""
        assertNull(ExitIpChecker.parseGeoJson(fail))
    }
}
