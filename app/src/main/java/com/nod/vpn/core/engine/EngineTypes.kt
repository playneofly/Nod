package com.nod.vpn.core.engine

import com.nod.vpn.data.settings.EngineId

enum class EngineStatus {
    IDLE,
    PREPARING,
    PROBING,
    STARTING,
    RUNNING,
    STOPPING,
    UNAVAILABLE,
    ERROR
}

enum class PathTag(val labelFa: String, val badge: String) {
    DIRECT("مستقیم", "Direct"),
    CF_EDGE("لبه CF", "CF-Edge"),
    MIRROR("آینه", "Mirror"),
    FRAGMENT("تکه‌تکه TLS", "Fragment"),
    PSIPHON("سایفون", "Psiphon"),
    TOR_SNOWFLAKE("تور Snowflake", "Tor-Snowflake"),
    WARP("وارپ", "WARP"),
    DNS_TUNNEL("تونل DNS", "DNS-Tunnel"),
    CHAIN("زنجیره‌ای", "Chain")
}

enum class CandidateStatus(val labelFa: String) {
    WAITING("در انتظار"),
    TESTING("در حال آزمایش"),
    FAILED("ناموفق"),
    SUCCESS("موفق")
}

enum class ProbeFailureReason(val labelFa: String) {
    NONE(""),
    TIMEOUT("اتمام مهلت"),
    TLS_RESET("قطع TLS"),
    HTTP_NOT_204("پاسخ HTTP ≠ 204"),
    CONNECTION_REFUSED("اتصال رد شد"),
    UNSUPPORTED_BY_CORE("پشتیبانی‌نشده در هسته"),
    INSECURE_TLS_REJECTED("TLS ناامن رد شد"),
    CORE_ERROR("خطای هسته"),
    CANCELLED("لغو شد"),
    MISSING_CONFIG("پیکربندی ناقص"),
    DISABLED_OPT_IN("نیازمند فعال‌سازی دستی")
}

enum class SearchTier(val labelFa: String, val code: Int) {
    TIER_0_MEMORY("لایه ۰ • حافظه شبکه", 0),
    TIER_1_BEAM("لایه ۱ • پرتو متنوع", 1),
    TIER_2_MUTATE("لایه ۲ • بهینه‌سازی محلی", 2),
    TIER_3_SWEEP("لایه ۳ • پایش پس‌زمینه", 3)
}

data class EngineCapabilities(
    val engineId: EngineId,
    val availableInBuild: Boolean,
    val unsupportedReason: String? = null,
    val supportedProtocols: Set<String> = emptySet(),
    val localSocksPort: Int = 10808,
    val localHttpPort: Int? = 10809
)

data class CandidateTuple(
    val canonicalKey: String,
    val engineId: EngineId,
    val protocol: String,
    val hostOrIp: String,
    val port: Int,
    val sni: String = "",
    val path: String = "",
    val transport: String = "tcp",
    val security: String = "none",
    val pathTag: PathTag = PathTag.DIRECT,
    val tier: SearchTier = SearchTier.TIER_1_BEAM,
    val serverId: Long? = null,
    val displayName: String,
    val fragmentProfileId: String? = null,
    val fingerprint: String? = null,
    val overrideAddress: String? = null,
    val bridgeVariant: String? = null
)

data class ProbeResult(
    val tuple: CandidateTuple,
    val success: Boolean,
    val delayMs: Long = -1L,
    val failureReason: ProbeFailureReason = ProbeFailureReason.NONE,
    val detail: String = ""
)

data class PathTimelineEntry(
    val tupleKey: String,
    val displayName: String,
    val engineId: EngineId,
    val pathTag: PathTag,
    val tier: SearchTier,
    val status: CandidateStatus,
    val delayMs: Long? = null,
    val failureReason: ProbeFailureReason = ProbeFailureReason.NONE,
    val failureDetail: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class MatrixTelemetry(
    val totalCandidates: Int = 0,
    val pruned: Int = 0,
    val probedThisSession: Int = 0,
    val cacheHits: Int = 0,
    val activeTier: SearchTier = SearchTier.TIER_0_MEMORY
) {
    val cacheHitRatePercent: Int
        get() = if (probedThisSession <= 0) 0 else ((cacheHits * 100) / probedThisSession).coerceIn(0, 100)
}
