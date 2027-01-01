package com.nod.vpn

import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.parser.ConfigParser
import com.nod.vpn.data.xray.XrayConfigBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ConfigParserTest {

    @Test
    fun parsesVlessRealityAndRejectsInsecureTls() {
        val valid = "vless://11111111-1111-1111-1111-111111111111@edge.example.com:443?encryption=none&security=reality&sni=www.cloudflare.com&pbk=abc&sid=01&type=tcp&flow=xtls-rprx-vision#Reality1"
        val entity = ConfigParser.parseSingle(valid)
        assertNotNull(entity)
        assertEquals(Protocol.VLESS, entity!!.protocolEnum)
        assertEquals("edge.example.com", entity.address)
        assertEquals(443, entity.port)
        assertEquals("reality", entity.security)
        assertTrue(entity.isUsable)

        val insecure = "vless://11111111-1111-1111-1111-111111111111@edge.example.com:443?security=tls&allowInsecure=1#Unsafe"
        val stats = ConfigParser.parseBatchWithStats(insecure)
        assertTrue(stats.configs.isEmpty())
        assertEquals(1, stats.rejectedInsecureTls)
    }

    @Test
    fun parsesVmessAndRejectsAllowInsecure() {
        val jsonOk = """{"v":"2","ps":"VM1","add":"v.example.com","port":"443","id":"uuid-1","aid":"0","net":"ws","tls":"tls","sni":"v.example.com","path":"/ws"}"""
        val uriOk = "vmess://" + Base64.getEncoder().encodeToString(jsonOk.toByteArray(Charsets.UTF_8))
        val parsed = ConfigParser.parseSingle(uriOk)
        assertNotNull(parsed)
        assertEquals(Protocol.VMESS, parsed!!.protocolEnum)
        assertEquals("ws", parsed.transport)

        val jsonBad = """{"v":"2","ps":"Bad","add":"v.example.com","port":"443","id":"uuid-1","tls":"tls","allowInsecure":true}"""
        val uriBad = "vmess://" + Base64.getEncoder().encodeToString(jsonBad.toByteArray(Charsets.UTF_8))
        assertNull(ConfigParser.parseSingle(uriBad))
    }

    @Test
    fun parsesSocks5HttpAndNativeHysteria2() {
        val socks = ConfigParser.parseSingle("socks5://user:pass@1.2.3.4:1080#MySocks")
        assertNotNull(socks)
        assertEquals(Protocol.SOCKS5, socks!!.protocolEnum)
        assertTrue(socks.isUsable)

        val http = ConfigParser.parseSingle("http://1.2.3.4:8080#MyHttp")
        assertNotNull(http)
        assertEquals(Protocol.HTTP, http!!.protocolEnum)

        val hy2 = ConfigParser.parseSingle("hysteria2://secret@h.example.com:443?sni=h.example.com#Hy2")
        assertNotNull(hy2)
        assertEquals(Protocol.HYSTERIA2, hy2!!.protocolEnum)
        assertEquals("hysteria", hy2.transport)
        assertEquals("tls", hy2.security)
        assertTrue(hy2.isUsable)
        assertNull(hy2.unsupportedReason)
    }

    @Test
    fun deduplicatesCanonicalKeysAndCapsPoolSize() {
        val line1 = "trojan://pass1@host.example.com:443?sni=host.example.com#A"
        val line2 = "trojan://pass2@host.example.com:443?sni=host.example.com#B"
        val line3 = "ss://YWVzLTEyOC1nY206cGFzcw==@2.2.2.2:8388#C"
        val batch = ConfigParser.parseBatch("$line1\n$line2\n$line3", maxPoolSize = 5)
        assertEquals(2, batch.size)

        val capped = ConfigParser.parseBatch(
            (1..20).joinToString("\n") { "ss://YWVzLTEyOC1nY206cGFzcw==@2.2.2.$it:8388#S$it" },
            maxPoolSize = 5
        )
        assertEquals(5, capped.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun chainBuilderDetectsLoop() {
        val srv = ServerConfigEntity(
            id = 1L,
            name = "Hop",
            protocol = Protocol.SOCKS5.name,
            address = "1.1.1.1",
            port = 1080,
            rawUri = "socks5://1.1.1.1:1080#Hop"
        )
        XrayConfigBuilder.buildChainedConfig(listOf(srv, srv))
    }
}
