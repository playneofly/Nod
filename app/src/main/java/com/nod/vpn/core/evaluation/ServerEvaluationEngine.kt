package com.nod.vpn.core.evaluation

import com.nod.vpn.data.model.ServerConfigEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import kotlin.math.roundToInt

enum class EndpointGrade(val labelFa: String) {
    EXCELLENT("عالی"),
    GOOD("خوب"),
    AVERAGE("متوسط"),
    UNSTABLE("ناپایدار"),
    OFFLINE("آفلاین"),
    UNSUPPORTED("پشتیبانی‌نشده"),
    AUTH_REQUIRED("نیازمند احراز هویت")
}

data class EvaluationMetrics(
    val dnsResolved: Boolean,
    val latencyMs: Long = -1L,
    val packetLossPct: Float = 0f,
    val successRatePct: Float = 0f,
    val throughputBps: Long = 0L,
    val uploadBps: Long = 0L,
    val ageHours: Long = 0L,
    val protocolOverheadScore: Float = 0f,
    val authFailed: Boolean = false,
    val unsupported: Boolean = false
)

data class EvaluationResult(
    val score: Int,
    val grade: EndpointGrade,
    val connectable: Boolean,
    val reasonFa: String
)

/**
 * Real Server Evaluation Engine.
 * Computes transparent 0..100 scores and classifies endpoints based ONLY on
 * verified protocol probes, latency, stability, packet loss, recency, throughput, and protocol efficiency.
 */
object ServerEvaluationEngine {

    fun scoreAndClassify(metrics: EvaluationMetrics): EvaluationResult {
        if (metrics.unsupported) {
            return EvaluationResult(
                score = 0,
                grade = EndpointGrade.UNSUPPORTED,
                connectable = false,
                reasonFa = "پروتکل در هسته فعلی پشتیبانی نمی‌شود"
            )
        }
        if (metrics.authFailed) {
            return EvaluationResult(
                score = 0,
                grade = EndpointGrade.AUTH_REQUIRED,
                connectable = false,
                reasonFa = "اعتبارسنجی یا کلید نامعتبر است"
            )
        }
        if (!metrics.dnsResolved || metrics.latencyMs <= 0L) {
            return EvaluationResult(
                score = 0,
                grade = EndpointGrade.OFFLINE,
                connectable = false,
                reasonFa = if (!metrics.dnsResolved) "خطا در حل نام دامنه (DNS)" else "بدون پاسخ پروتکل"
            )
        }

        val latencyScore = when {
            metrics.latencyMs <= 120 -> 30f
            metrics.latencyMs <= 250 -> 24f
            metrics.latencyMs <= 500 -> 17f
            metrics.latencyMs <= 900 -> 10f
            else -> 4f
        }
        val reliabilityScore = (metrics.successRatePct.coerceIn(0f, 100f) / 100f) * 25f
        val lossPenalty = (metrics.packetLossPct.coerceIn(0f, 100f) / 100f) * 22f
        val freshnessScore = when {
            metrics.ageHours <= 1 -> 12f
            metrics.ageHours <= 12 -> 10f
            metrics.ageHours <= 48 -> 6f
            else -> 2f
        }
        val downloadBonus = when {
            metrics.throughputBps >= 1_500_000L -> 18f
            metrics.throughputBps >= 500_000L -> 14f
            metrics.throughputBps >= 150_000L -> 9f
            metrics.throughputBps >= 30_000L -> 4f
            else -> 0f
        }
        val uploadBonus = when {
            metrics.uploadBps >= 500_000L -> 7f
            metrics.uploadBps >= 150_000L -> 5f
            metrics.uploadBps >= 30_000L -> 2f
            else -> 0f
        }
        val protocolBonus = metrics.protocolOverheadScore.coerceIn(0f, 8f)

        val total = (latencyScore + reliabilityScore + freshnessScore + downloadBonus + uploadBonus + protocolBonus - lossPenalty)
            .roundToInt()
            .coerceIn(0, 100)

        val grade = when {
            total >= 75 && metrics.packetLossPct < 5f -> EndpointGrade.EXCELLENT
            total >= 56 -> EndpointGrade.GOOD
            total >= 38 -> EndpointGrade.AVERAGE
            total >= 20 -> EndpointGrade.UNSTABLE
            else -> EndpointGrade.OFFLINE
        }

        val connectable = grade == EndpointGrade.EXCELLENT ||
            grade == EndpointGrade.GOOD ||
            grade == EndpointGrade.AVERAGE

        return EvaluationResult(
            score = total,
            grade = grade,
            connectable = connectable,
            reasonFa = when (grade) {
                EndpointGrade.EXCELLENT -> "سرعت بالا و پینگ بهینه"
                EndpointGrade.GOOD -> "اتصال پایدار و مناسب"
                EndpointGrade.AVERAGE -> "قابل استفاده با تاخیر متوسط"
                EndpointGrade.UNSTABLE -> "نوسان یا افت بسته بالا"
                else -> "خارج از دسترس"
            }
        )
    }

    fun evaluateEntity(entity: ServerConfigEntity, nowMs: Long = System.currentTimeMillis()): EvaluationResult {
        if (!entity.isUsable) {
            return scoreAndClassify(EvaluationMetrics(dnsResolved = false, unsupported = true))
        }
        val totalAttempts = entity.successCount + entity.failCount
        val successRate = if (totalAttempts > 0) (entity.successCount * 100f) / totalAttempts else {
            if ((entity.lastDelayMs ?: -1L) > 0L) 75f else 0f
        }
        val packetLoss = if (entity.packetLossPct > 0f) {
            entity.packetLossPct
        } else if (totalAttempts > 0) {
            (entity.failCount * 100f) / totalAttempts
        } else {
            0f
        }
        val ageHours = (entity.lastPreparedAt ?: entity.lastTestedAt)?.let {
            ((nowMs - it) / 3_600_000L).coerceAtLeast(0L)
        } ?: 999L
        val delay = entity.lastDelayMs ?: -1L
        val protocolEfficiency = protocolEfficiencyScore(entity.protocol, entity.security, entity.transport)
        return scoreAndClassify(
            EvaluationMetrics(
                dnsResolved = delay > 0L || entity.lastTestedAt == null,
                latencyMs = delay,
                packetLossPct = packetLoss,
                successRatePct = successRate,
                throughputBps = entity.downloadBps,
                uploadBps = entity.uploadBps,
                ageHours = ageHours,
                protocolOverheadScore = protocolEfficiency
            )
        )
    }

    fun protocolEfficiencyScore(protocol: String, security: String = "", transport: String = ""): Float =
        when (protocol.uppercase()) {
            "HYSTERIA2" -> 8f
            "WIREGUARD" -> 7.5f
            "VLESS" -> if (security.equals("reality", ignoreCase = true)) 7.5f else if (transport == "grpc" || transport == "xhttp") 6.5f else 5.5f
            "TROJAN" -> 5.5f
            "VMESS" -> 4.5f
            "SHADOWSOCKS" -> 4f
            else -> 3f
        }

    suspend fun resolveDns(host: String): Boolean = withContext(Dispatchers.IO) {
        if (host.isBlank()) return@withContext false
        runCatching { InetAddress.getByName(host).hostAddress != null }.getOrDefault(false)
    }
}
