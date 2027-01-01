package com.nod.vpn

import com.nod.vpn.core.network.HttpValidationClassifier
import com.nod.vpn.core.network.HttpValidationOutcome
import com.nod.vpn.core.network.ProbeExpectation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpValidationClassifierTest {

    @Test
    fun http204OnGenerate204ProbePasses() {
        val result = HttpValidationClassifier.classify(
            statusCode = 204,
            expectation = ProbeExpectation.NO_CONTENT_204
        )
        assertTrue(result.isValid)
        assertEquals(HttpValidationOutcome.PASS_NO_CONTENT_204, result.outcome)
    }

    @Test
    fun http200EmptyBodyOnGenerate204ProbePasses() {
        val result = HttpValidationClassifier.classify(
            statusCode = 200,
            expectation = ProbeExpectation.NO_CONTENT_204,
            contentLength = 0L,
            bodySample = ""
        )
        assertTrue(result.isValid)
        assertEquals(HttpValidationOutcome.PASS_EMPTY_200, result.outcome)
    }

    @Test
    fun http200HtmlCaptivePortalOnGenerate204ProbeIsRejected() {
        val result = HttpValidationClassifier.classify(
            statusCode = 200,
            expectation = ProbeExpectation.NO_CONTENT_204,
            contentType = "text/html; charset=utf-8",
            bodySample = "<html><body>Redirect to 10.10.34.36</body></html>"
        )
        assertFalse(result.isValid)
        assertEquals(HttpValidationOutcome.SUSPECTED_PORTAL_OR_HIJACK, result.outcome)
    }

    @Test
    fun http302RedirectOnGenerate204ProbeIsRejected() {
        val result = HttpValidationClassifier.classify(
            statusCode = 302,
            expectation = ProbeExpectation.NO_CONTENT_204,
            locationHeader = "http://10.10.34.36/block"
        )
        assertFalse(result.isValid)
        assertEquals(HttpValidationOutcome.REDIRECT_3XX, result.outcome)
    }

    @Test
    fun http200WithRealContentPassesContentProbeAndFeed() {
        val contentRes = HttpValidationClassifier.classify(
            statusCode = 200,
            expectation = ProbeExpectation.CONTENT_200,
            contentType = "text/plain",
            bodySample = "success"
        )
        assertTrue(contentRes.isValid)
        assertEquals(HttpValidationOutcome.PASS_CONTENT_200, contentRes.outcome)

        val feedRes = HttpValidationClassifier.classify(
            statusCode = 200,
            expectation = ProbeExpectation.SUBSCRIPTION_FEED,
            contentType = "text/plain",
            bodySample = "vless://uuid@example.com:443?security=tls#Node1"
        )
        assertTrue(feedRes.isValid)
    }

    @Test
    fun http200HtmlBlockPageRejectedForSubscriptionFeed() {
        val result = HttpValidationClassifier.classify(
            statusCode = 200,
            expectation = ProbeExpectation.SUBSCRIPTION_FEED,
            contentType = "text/html",
            bodySample = "<!doctype html><html><body>Access Denied</body></html>"
        )
        assertFalse(result.isValid)
        assertEquals(HttpValidationOutcome.SUSPECTED_PORTAL_OR_HIJACK, result.outcome)
    }

    @Test
    fun http204OnSubscriptionFeedReportsEmptyBodyNotPass() {
        val result = HttpValidationClassifier.classify(
            statusCode = 204,
            expectation = ProbeExpectation.SUBSCRIPTION_FEED
        )
        assertFalse(result.isValid)
        assertEquals(HttpValidationOutcome.EMPTY_UNEXPECTED_BODY, result.outcome)
    }

    @Test
    fun authAndServerErrorsClassifiedExplicitly() {
        assertEquals(
            HttpValidationOutcome.AUTH_OR_FORBIDDEN,
            HttpValidationClassifier.classify(403, ProbeExpectation.NO_CONTENT_204).outcome
        )
        assertEquals(
            HttpValidationOutcome.NOT_FOUND,
            HttpValidationClassifier.classify(404, ProbeExpectation.SUBSCRIPTION_FEED).outcome
        )
        assertEquals(
            HttpValidationOutcome.SERVER_ERROR,
            HttpValidationClassifier.classify(502, ProbeExpectation.NO_CONTENT_204).outcome
        )
        assertEquals(
            HttpValidationOutcome.NOT_MODIFIED_304,
            HttpValidationClassifier.classify(304, ProbeExpectation.SUBSCRIPTION_FEED).outcome
        )
        assertTrue(HttpValidationClassifier.classify(304, ProbeExpectation.SUBSCRIPTION_FEED).isValid)
    }
}
