package com.nod.vpn.core.evaluation

import com.nod.vpn.data.model.ServerConfigEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerEvaluationEngineTest {

    @Test
    fun `unsupported endpoint yields zero score and UNSUPPORTED grade`() {
        val result = ServerEvaluationEngine.scoreAndClassify(
            EvaluationMetrics(dnsResolved = true, latencyMs = 50L, unsupported = true)
        )
        assertEquals(0, result.score)
        assertEquals(EndpointGrade.UNSUPPORTED, result.grade)
        assertFalse(result.connectable)
    }

    @Test
    fun `auth failure yields AUTH_REQUIRED grade`() {
        val result = ServerEvaluationEngine.scoreAndClassify(
            EvaluationMetrics(dnsResolved = true, latencyMs = 80L, authFailed = true)
        )
        assertEquals(0, result.score)
        assertEquals(EndpointGrade.AUTH_REQUIRED, result.grade)
        assertFalse(result.connectable)
    }

    @Test
    fun `unresolved DNS yields OFFLINE`() {
        val result = ServerEvaluationEngine.scoreAndClassify(
            EvaluationMetrics(dnsResolved = false, latencyMs = 100L)
        )
        assertEquals(0, result.score)
        assertEquals(EndpointGrade.OFFLINE, result.grade)
        assertFalse(result.connectable)
    }

    @Test
    fun `fast reliable fresh endpoint with throughput scores EXCELLENT`() {
        val result = ServerEvaluationEngine.scoreAndClassify(
            EvaluationMetrics(
                dnsResolved = true,
                latencyMs = 90L,
                packetLossPct = 0f,
                successRatePct = 100f,
                throughputBps = 600_000L,
                ageHours = 0L
            )
        )
        assertTrue(result.score >= 78)
        assertEquals(EndpointGrade.EXCELLENT, result.grade)
        assertTrue(result.connectable)
    }

    @Test
    fun `evaluateEntity classifies unusable entity as UNSUPPORTED`() {
        val entity = ServerConfigEntity(
            name = "hy2",
            protocol = "HYSTERIA2",
            address = "example.com",
            port = 443,
            rawUri = "hysteria2://pw@example.com:443#hy2",
            unsupportedReason = "UNSUPPORTED_BY_CORE"
        )
        val result = ServerEvaluationEngine.evaluateEntity(entity)
        assertEquals(EndpointGrade.UNSUPPORTED, result.grade)
        assertFalse(result.connectable)
    }

    @Test
    fun `evaluateEntity ranks high success low latency above failing node`() {
        val now = System.currentTimeMillis()
        val healthy = ServerConfigEntity(
            name = "good",
            protocol = "VLESS",
            address = "a.example.com",
            port = 443,
            rawUri = "vless://1@a.example.com:443#good",
            lastDelayMs = 110L,
            lastTestedAt = now,
            successCount = 10,
            failCount = 0
        )
        val failing = ServerConfigEntity(
            name = "bad",
            protocol = "VLESS",
            address = "b.example.com",
            port = 443,
            rawUri = "vless://2@b.example.com:443#bad",
            lastDelayMs = -1L,
            lastTestedAt = now,
            successCount = 0,
            failCount = 6
        )
        val goodEval = ServerEvaluationEngine.evaluateEntity(healthy, now)
        val badEval = ServerEvaluationEngine.evaluateEntity(failing, now)
        assertTrue(goodEval.score > badEval.score)
        assertTrue(goodEval.connectable)
        assertFalse(badEval.connectable)
    }
}
