package com.nod.vpn.core.network

/**
 * Standards-compliant HTTP response classifier used by Nod's connectivity verifier
 * and subscription validator.
 *
 * Key design rule:
 * - HTTP 204 on a generate_204 probe IS a valid empty success (not an error!).
 * - HTTP 200 on a generate_204 probe with a non-empty HTML/text body is a captive portal
 *   or DPI/block-page hijack, NOT valid internet access.
 * - HTTP 3xx on a generate_204 probe is a redirect/portal, NOT a valid tunnel pass.
 * - HTTP 200 on a CONTENT_200 probe is valid only when it returns a non-empty, non-error body.
 */
enum class ProbeExpectation {
    NO_CONTENT_204,
    CONTENT_200,
    SUBSCRIPTION_FEED
}

enum class HttpValidationOutcome {
    PASS_NO_CONTENT_204,
    PASS_EMPTY_200,
    PASS_CONTENT_200,
    NOT_MODIFIED_304,
    REDIRECT_3XX,
    SUSPECTED_PORTAL_OR_HIJACK,
    EMPTY_UNEXPECTED_BODY,
    AUTH_OR_FORBIDDEN,
    NOT_FOUND,
    RATE_LIMITED,
    SERVER_ERROR,
    CLIENT_ERROR
}

data class HttpValidationResult(
    val outcome: HttpValidationOutcome,
    val isValid: Boolean,
    val statusCode: Int,
    val summaryFa: String,
    val technicalDetail: String
)

object HttpValidationClassifier {

    private val portalMarkers = listOf(
        "<html",
        "<!doctype",
        "captive",
        "10.10.34.",
        "peyvandha",
        "login",
        "access denied"
    )

    fun classify(
        statusCode: Int,
        expectation: ProbeExpectation,
        contentType: String? = null,
        bodySample: String = "",
        contentLength: Long = -1L,
        locationHeader: String? = null
    ): HttpValidationResult {
        val sampleLower = bodySample.lowercase()
        val hasBody = bodySample.isNotEmpty() || contentLength > 0L
        val looksLikeHtml = contentType?.contains("text/html", ignoreCase = true) == true ||
            portalMarkers.any { sampleLower.contains(it) }

        return when (statusCode) {
            204 -> when (expectation) {
                ProbeExpectation.NO_CONTENT_204 -> HttpValidationResult(
                    outcome = HttpValidationOutcome.PASS_NO_CONTENT_204,
                    isValid = true,
                    statusCode = 204,
                    summaryFa = "پاسخ استاندارد HTTP 204 دریافت شد (مسیر سالم)",
                    technicalDetail = "HTTP 204 No Content"
                )
                ProbeExpectation.CONTENT_200, ProbeExpectation.SUBSCRIPTION_FEED -> HttpValidationResult(
                    outcome = HttpValidationOutcome.EMPTY_UNEXPECTED_BODY,
                    isValid = false,
                    statusCode = 204,
                    summaryFa = "سرور پاسخ بدون محتوا (HTTP 204) ارسال کرد",
                    technicalDetail = "HTTP 204 empty response for content endpoint"
                )
            }

            200 -> when (expectation) {
                ProbeExpectation.NO_CONTENT_204 -> {
                    if (!hasBody && !looksLikeHtml) {
                        HttpValidationResult(
                            outcome = HttpValidationOutcome.PASS_EMPTY_200,
                            isValid = true,
                            statusCode = 200,
                            summaryFa = "پاسخ HTTP 200 خالی دریافت شد (مسیر سالم)",
                            technicalDetail = "HTTP 200 empty body on 204 probe"
                        )
                    } else if (looksLikeHtml || bodySample.length > 64) {
                        HttpValidationResult(
                            outcome = HttpValidationOutcome.SUSPECTED_PORTAL_OR_HIJACK,
                            isValid = false,
                            statusCode = 200,
                            summaryFa = "پاسخ HTTP 200 مشکوک به صفحه فیلتر یا Captive Portal",
                            technicalDetail = "HTTP 200 unexpected body (${bodySample.length} bytes)"
                        )
                    } else {
                        HttpValidationResult(
                            outcome = HttpValidationOutcome.PASS_CONTENT_200,
                            isValid = true,
                            statusCode = 200,
                            summaryFa = "پاسخ HTTP 200 دریافت شد",
                            technicalDetail = "HTTP 200 short plain body"
                        )
                    }
                }
                ProbeExpectation.CONTENT_200 -> {
                    if (!hasBody) {
                        HttpValidationResult(
                            outcome = HttpValidationOutcome.EMPTY_UNEXPECTED_BODY,
                            isValid = false,
                            statusCode = 200,
                            summaryFa = "محتوای پاسخ HTTP 200 خالی بود",
                            technicalDetail = "HTTP 200 empty body"
                        )
                    } else {
                        HttpValidationResult(
                            outcome = HttpValidationOutcome.PASS_CONTENT_200,
                            isValid = true,
                            statusCode = 200,
                            summaryFa = "پاسخ معتبر HTTP 200 دریافت شد",
                            technicalDetail = "HTTP 200 OK"
                        )
                    }
                }
                ProbeExpectation.SUBSCRIPTION_FEED -> {
                    if (!hasBody) {
                        HttpValidationResult(
                            outcome = HttpValidationOutcome.EMPTY_UNEXPECTED_BODY,
                            isValid = false,
                            statusCode = 200,
                            summaryFa = "محتوای منبع اشتراک خالی است",
                            technicalDetail = "HTTP 200 empty feed"
                        )
                    } else if (looksLikeHtml && !sampleLower.contains("vless://") && !sampleLower.contains("vmess://") && !sampleLower.contains("trojan://")) {
                        HttpValidationResult(
                            outcome = HttpValidationOutcome.SUSPECTED_PORTAL_OR_HIJACK,
                            isValid = false,
                            statusCode = 200,
                            summaryFa = "پاسخ منبع شبیه صفحه HTML یا محدودیت شبکه است",
                            technicalDetail = "HTTP 200 HTML instead of subscription feed"
                        )
                    } else {
                        HttpValidationResult(
                            outcome = HttpValidationOutcome.PASS_CONTENT_200,
                            isValid = true,
                            statusCode = 200,
                            summaryFa = "فید منبع با موفقیت دریافت شد",
                            technicalDetail = "HTTP 200 feed"
                        )
                    }
                }
            }

            in 201..299 -> HttpValidationResult(
                outcome = HttpValidationOutcome.PASS_CONTENT_200,
                isValid = expectation != ProbeExpectation.NO_CONTENT_204 || !looksLikeHtml,
                statusCode = statusCode,
                summaryFa = "پاسخ موفق HTTP $statusCode دریافت شد",
                technicalDetail = "HTTP $statusCode"
            )

            304 -> HttpValidationResult(
                outcome = HttpValidationOutcome.NOT_MODIFIED_304,
                isValid = expectation == ProbeExpectation.SUBSCRIPTION_FEED,
                statusCode = 304,
                summaryFa = "کش محلی به‌روز است (HTTP 304)",
                technicalDetail = "HTTP 304 Not Modified"
            )

            in 300..399 -> HttpValidationResult(
                outcome = HttpValidationOutcome.REDIRECT_3XX,
                isValid = false,
                statusCode = statusCode,
                summaryFa = "تغییر مسیر HTTP $statusCode (احتمال Captive Portal یا فیلتر)",
                technicalDetail = "HTTP $statusCode -> ${locationHeader.orEmpty().take(60)}"
            )

            401, 403, 407 -> HttpValidationResult(
                outcome = HttpValidationOutcome.AUTH_OR_FORBIDDEN,
                isValid = false,
                statusCode = statusCode,
                summaryFa = "خطای احراز هویت یا دسترسی غیرمجاز (HTTP $statusCode)",
                technicalDetail = "HTTP $statusCode"
            )

            404, 410 -> HttpValidationResult(
                outcome = HttpValidationOutcome.NOT_FOUND,
                isValid = false,
                statusCode = statusCode,
                summaryFa = "منبع یا مسیر پیدا نشد (HTTP $statusCode)",
                technicalDetail = "HTTP $statusCode"
            )

            429 -> HttpValidationResult(
                outcome = HttpValidationOutcome.RATE_LIMITED,
                isValid = false,
                statusCode = statusCode,
                summaryFa = "محدودیت نرخ درخواست (HTTP 429)",
                technicalDetail = "HTTP 429 Too Many Requests"
            )

            in 500..599 -> HttpValidationResult(
                outcome = HttpValidationOutcome.SERVER_ERROR,
                isValid = false,
                statusCode = statusCode,
                summaryFa = "خطای داخلی سرور (HTTP $statusCode)",
                technicalDetail = "HTTP $statusCode"
            )

            else -> HttpValidationResult(
                outcome = HttpValidationOutcome.CLIENT_ERROR,
                isValid = false,
                statusCode = statusCode,
                summaryFa = "پاسخ غیرمنتظره سرور (HTTP $statusCode)",
                technicalDetail = "HTTP $statusCode"
            )
        }
    }
}
