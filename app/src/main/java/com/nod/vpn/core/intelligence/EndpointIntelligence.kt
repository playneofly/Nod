package com.nod.vpn.core.intelligence

import com.nod.vpn.core.evaluation.EndpointGrade
import com.nod.vpn.core.evaluation.ServerEvaluationEngine
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.parser.ConfigParser

data class CatalogSummary(
    val totalDiscovered: Int,
    val validatedConnectable: Int,
    val unsupportedCount: Int,
    val offlineCount: Int,
    val expiredCount: Int
)

/**
 * Automatic IP and Endpoint Intelligence module.
 * Handles deduplication, expiration detection, compatibility checks, ranking,
 * and conservative region detection ONLY from explicit verified metadata (never invented).
 */
object EndpointIntelligence {

    const val DEFAULT_EXPIRATION_MS = 7L * 24L * 3_600_000L

    fun deduplicate(configs: List<ServerConfigEntity>): List<ServerConfigEntity> {
        val seen = linkedSetOf<String>()
        return configs.filter { seen.add(ConfigParser.canonicalKey(it)) }
    }

    fun isExpired(entity: ServerConfigEntity, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (entity.isPinned) return false
        val lastActivity = entity.lastTestedAt ?: entity.createdAt
        return (nowMs - lastActivity) > DEFAULT_EXPIRATION_MS && entity.successCount == 0
    }

    fun rankCandidates(configs: List<ServerConfigEntity>, nowMs: Long = System.currentTimeMillis()): List<ServerConfigEntity> =
        configs.sortedWith(
            compareByDescending<ServerConfigEntity> { it.isPinned }
                .thenByDescending { it.isUsable }
                .thenByDescending { ServerEvaluationEngine.evaluateEntity(it, nowMs).score }
                .thenBy { if ((it.lastDelayMs ?: -1L) > 0L) it.lastDelayMs!! else Long.MAX_VALUE }
        )

    fun summarizeCatalog(configs: List<ServerConfigEntity>, nowMs: Long = System.currentTimeMillis()): CatalogSummary {
        var connectable = 0
        var unsupported = 0
        var offline = 0
        var expired = 0
        for (cfg in configs) {
            if (!cfg.isUsable) {
                unsupported++
                continue
            }
            if (isExpired(cfg, nowMs)) expired++
            val eval = ServerEvaluationEngine.evaluateEntity(cfg, nowMs)
            when (eval.grade) {
                EndpointGrade.EXCELLENT, EndpointGrade.GOOD, EndpointGrade.AVERAGE -> connectable++
                EndpointGrade.OFFLINE -> offline++
                else -> Unit
            }
        }
        return CatalogSummary(
            totalDiscovered = configs.size,
            validatedConnectable = connectable,
            unsupportedCount = unsupported,
            offlineCount = offline,
            expiredCount = expired
        )
    }

    /**
     * Infers region label ONLY when an explicit ISO/flag token exists in the config remark.
     * Returns empty string when unknown — never fabricates a country.
     */
    fun extractDeclaredRegion(name: String): String {
        val flagPatterns = listOf(
            "🇩🇪" to "آلمان", "🇳🇱" to "هلند", "🇺🇸" to "آمریکا", "🇬🇧" to "بریتانیا",
            "🇫🇷" to "فرانسه", "🇫🇮" to "فنلاند", "🇸🇪" to "سوئد", "🇹🇷" to "ترکیه",
            "🇨🇭" to "سوئیس", "🇨🇦" to "کانادا", "🇯🇵" to "ژاپن", "🇸🇬" to "سنگاپور",
            "🇮🇷" to "ایران", "🇦🇪" to "امارات", "🇵🇱" to "لهستان", "🇦🇹" to "اتریش"
        )
        for ((flag, label) in flagPatterns) {
            if (name.contains(flag)) return label
        }
        val upper = name.uppercase()
        return when {
            "GERMANY" in upper || "FRANKFURT" in upper -> "آلمان"
            "NETHERLANDS" in upper || "AMSTERDAM" in upper -> "هلند"
            "FINLAND" in upper || "HELSINKI" in upper -> "فنلاند"
            "TURKEY" in upper || "ISTANBUL" in upper -> "ترکیه"
            "SWEDEN" in upper || "STOCKHOLM" in upper -> "سوئد"
            "UNITED STATES" in upper || "USA" in upper -> "آمریکا"
            "FRANCE" in upper || "PARIS" in upper -> "فرانسه"
            "SINGAPORE" in upper -> "سنگاپور"
            else -> ""
        }
    }
}
