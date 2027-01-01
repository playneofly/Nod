package com.nod.vpn

import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.parser.ConfigParser
import com.nod.vpn.data.xray.XrayConfigBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ConfigParserTest {

    @Test
    fun parseVlessRealityAndBuildXrayJson() {
        val uri = "vless://11111111-1111-1111-1111-111111111111@example.com:443?encryption=none&security=reality&sni=www.cloudflare.com&fp=chrome&pbk=abc123&sid=01ab&type=tcp&flow=xtls-rprx-vision#Germany%20Node"
        val parsed = ConfigParser.parseSingle(uri)
        assertNotNull(parsed)
        assertEquals(Protocol.VLESS, parsed!!.protocolEnum)
        assertEquals("example.com", parsed.address)
        assertEquals(443, parsed.port)
        assertEquals("Germany Node", parsed.name)

        val jsonText = XrayConfigBuilder.buildFullConfig(parsed)
        val root = Json.parseToJsonElement(jsonText).jsonObject
        val outbounds = root["outbounds"]!!.jsonArray
        val proxy = outbounds[0].jsonObject
        assertEquals("vless", proxy["protocol"]!!.jsonPrimitive.content)
        assertEquals("reality", proxy["streamSettings"]!!.jsonObject["security"]!!.jsonPrimitive.content)
    }

    @Test
    fun parseVmessBase64Uri() {
        val payload = """{"v":"2","ps":"NL VMess","add":"nl.example.org","port":"8443","id":"22222222-2222-2222-2222-222222222222","aid":"0","net":"ws","host":"cdn.example.org","path":"/ws","tls":"tls"}"""
        val b64 = Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8))
        val parsed = ConfigParser.parseSingle("vmess://$b64")
        assertNotNull(parsed)
        assertEquals(Protocol.VMESS, parsed!!.protocolEnum)
        assertEquals("NL VMess", parsed.name)
        assertEquals(8443, parsed.port)

        val jsonText = XrayConfigBuilder.buildFullConfig(parsed)
        assertTrue(jsonText.contains("\"protocol\":\"vmess\""))
        assertTrue(jsonText.contains("\"network\":\"ws\""))
    }

    @Test
    fun parseTrojanAndShadowsocksBatch() {
        val ssCreds = Base64.getEncoder().encodeToString("aes-256-gcm:secretpass".toByteArray(Charsets.UTF_8))
        val batch = """
            trojan://mypassword@tr.example.com:443?sni=tr.example.com#Trojan%20One
            ss://$ssCreds@ss.example.com:8388#SS%20One
        """.trimIndent()
        val parsed = ConfigParser.parseBatch(batch)
        assertEquals(2, parsed.size)
        assertEquals(Protocol.TROJAN, parsed[0].protocolEnum)
        assertEquals(Protocol.SHADOWSOCKS, parsed[1].protocolEnum)
        assertTrue(XrayConfigBuilder.buildFullConfig(parsed[0]).contains("\"protocol\":\"trojan\""))
        assertTrue(XrayConfigBuilder.buildFullConfig(parsed[1]).contains("\"protocol\":\"shadowsocks\""))
    }
}
