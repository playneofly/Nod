package com.nod.vpn.core.diagnostics

import com.nod.vpn.core.engine.ProbeFailureReason
import com.nod.vpn.core.network.NetworkEnvironment
import com.nod.vpn.core.network.NetworkSnapshot

enum class DiagnosticCause(val labelFa: String, val recommendationFa: String) {
    NONE("", ""),
    INVALID_SOURCE(
        "منبع نامعتبر",
        "آدرس یا ساختار منابع اشتراک را بررسی کنید یا همگام‌سازی خودکار را بزنید."
    ),
    DNS_FAILURE(
        "خطای DNS",
        "تفکیک نام دامنه‌ها ناموفق بود. DNS جایگزین را در تنظیمات بررسی کنید."
    ),
    DESTINATION_UNREACHABLE(
        "مقصد غیرقابل‌دسترسی",
        "پاسخی از سرور مقصد دریافت نشد. شبکه یا مسیرهای دیگر به‌طور خودکار آزمایش می‌شوند."
    ),
    AUTH_ERROR(
        "خطای احراز هویت",
        "مشخصات یا کلید سرور توسط مقصد رد شد (HTTP 401/403/407)."
    ),
    TLS_ERROR(
        "خطای TLS",
        "دست‌تکانی TLS قطع شد. مسیرهای دارای Fragment یا SNI متفاوت اولویت می‌گیرند."
    ),
    ROUTE_ERROR(
        "خطای مسیریابی (Route)",
        "مسیر داخلی/بین‌المللی پیکربندی تونل به مقصد نرسید."
    ),
    TUN_ERROR(
        "خطای رابط TUN",
        "ایجاد یا راه‌اندازی رابط VPN اندروید ناموفق بود. مجوز VPN را بررسی کنید."
    ),
    CORE_PORT_CONFLICT(
        "تداخل پورت داخلی هسته",
        "پورت محلی Xray به‌موقع آزاد نشد؛ اتصال مجدد خودکار مشکل را برطرف می‌کند."
    ),
    NETWORK_RESTRICTED(
        "محدودیت شبکه / Captive Portal",
        "پاسخ شبکه شبیه صفحه محدودیت یا تغییر مسیر بود و به‌عنوان اتصال سالم قبول نشد."
    ),
    NO_GLOBAL_INTERNET(
        "عدم دسترسی به اینترنت بین‌الملل",
        "اینترنت بین‌الملل مستقیم در دسترس نیست؛ فقط مسیرهای تونل‌شده امتحان می‌شوند."
    ),
    NO_INTRANET(
        "عدم دسترسی به شبکه داخلی",
        "اتصال به سرویس‌های داخلی ایران نیز برقرار نیست."
    ),
    MISSING_CORE(
        "نبود کتابخانه هسته بومی",
        "فایل‌های رسمی libv2ray.aar یا hev-socks5-tunnel.aar در این بیلد وجود ندارند."
    ),
    TIMEOUT(
        "اتمام مهلت اتصال",
        "سرور در زمان تعیین‌شده پاسخ نداد."
    )
}

data class DiagnosticFinding(
    val cause: DiagnosticCause,
    val detail: String = ""
)

object DiagnosticEngine {

    fun diagnoseFailure(
        network: NetworkSnapshot?,
        probeFailures: List<ProbeFailureReason>,
        hasUsableServers: Boolean,
        hasCoreAvailable: Boolean,
        tunFailed: Boolean = false,
        portConflict: Boolean = false,
        authFailed: Boolean = false,
        probeDetails: List<String> = emptyList()
    ): DiagnosticFinding {
        if (!hasCoreAvailable) {
            return DiagnosticFinding(DiagnosticCause.MISSING_CORE, "Native AAR missing in build")
        }
        if (tunFailed) {
            return DiagnosticFinding(DiagnosticCause.TUN_ERROR, "VpnService.Builder.establish() failed")
        }
        if (portConflict) {
            return DiagnosticFinding(DiagnosticCause.CORE_PORT_CONFLICT, "Local SOCKS/HTTP port did not bind in time")
        }
        if (network?.environment == NetworkEnvironment.OFFLINE) {
            return DiagnosticFinding(DiagnosticCause.NO_INTRANET, "No active network interface")
        }
        if (network?.environment == NetworkEnvironment.DNS_FAILURE) {
            return DiagnosticFinding(DiagnosticCause.DNS_FAILURE, network.detailFa)
        }
        if (network?.environment == NetworkEnvironment.CAPTIVE_PORTAL_OR_RESTRICTED) {
            return DiagnosticFinding(DiagnosticCause.NETWORK_RESTRICTED, network.detailFa)
        }
        if (!hasUsableServers) {
            return DiagnosticFinding(DiagnosticCause.INVALID_SOURCE, "Catalog has no valid usable server config")
        }
        if (authFailed) {
            return DiagnosticFinding(DiagnosticCause.AUTH_ERROR, "HTTP 401/403/407")
        }

        val counts = probeFailures.groupingBy { it }.eachCount()
        val top = counts.maxByOrNull { it.value }?.key
        val topDetail = probeDetails
            .filter { it.isNotBlank() }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
        return when (top) {
            ProbeFailureReason.CORE_ERROR -> DiagnosticFinding(
                DiagnosticCause.ROUTE_ERROR,
                topDetail ?: "Xray/WARP core error during probe"
            )
            ProbeFailureReason.MISSING_CONFIG -> DiagnosticFinding(
                DiagnosticCause.INVALID_SOURCE,
                topDetail ?: "Missing or malformed endpoint configuration"
            )
            ProbeFailureReason.TLS_RESET -> DiagnosticFinding(
                DiagnosticCause.TLS_ERROR,
                topDetail ?: "Most paths hit TLS reset"
            )
            ProbeFailureReason.CONNECTION_REFUSED -> DiagnosticFinding(
                DiagnosticCause.DESTINATION_UNREACHABLE,
                topDetail ?: "Connection refused by remote/local port"
            )
            ProbeFailureReason.TIMEOUT -> DiagnosticFinding(
                DiagnosticCause.TIMEOUT,
                topDetail ?: "All tested candidates timed out"
            )
            ProbeFailureReason.HTTP_NOT_204 -> DiagnosticFinding(
                cause = if (network?.environment == NetworkEnvironment.IRAN_INTRANET_ONLY) {
                    DiagnosticCause.NO_GLOBAL_INTERNET
                } else {
                    DiagnosticCause.NETWORK_RESTRICTED
                },
                detail = topDetail ?: "Probe returned non-204 or suspected hijack page"
            )
            ProbeFailureReason.UNSUPPORTED_BY_CORE -> DiagnosticFinding(
                DiagnosticCause.MISSING_CORE,
                topDetail ?: "Selected engine unsupported by current build"
            )
            else -> if (network?.environment == NetworkEnvironment.IRAN_INTRANET_ONLY) {
                DiagnosticFinding(DiagnosticCause.NO_GLOBAL_INTERNET, network.detailFa)
            } else {
                DiagnosticFinding(
                    DiagnosticCause.DESTINATION_UNREACHABLE,
                    topDetail ?: "No verified working path found"
                )
            }
        }
    }

    fun fromProbeFailure(reason: ProbeFailureReason): DiagnosticCause = when (reason) {
        ProbeFailureReason.NONE -> DiagnosticCause.NONE
        ProbeFailureReason.TIMEOUT -> DiagnosticCause.TIMEOUT
        ProbeFailureReason.TLS_RESET -> DiagnosticCause.TLS_ERROR
        ProbeFailureReason.HTTP_NOT_204 -> DiagnosticCause.NETWORK_RESTRICTED
        ProbeFailureReason.CONNECTION_REFUSED -> DiagnosticCause.DESTINATION_UNREACHABLE
        ProbeFailureReason.UNSUPPORTED_BY_CORE -> DiagnosticCause.MISSING_CORE
        ProbeFailureReason.INSECURE_TLS_REJECTED -> DiagnosticCause.TLS_ERROR
        ProbeFailureReason.CORE_ERROR -> DiagnosticCause.ROUTE_ERROR
        ProbeFailureReason.CANCELLED -> DiagnosticCause.NONE
        ProbeFailureReason.MISSING_CONFIG -> DiagnosticCause.INVALID_SOURCE
        ProbeFailureReason.DISABLED_OPT_IN -> DiagnosticCause.INVALID_SOURCE
    }
}
