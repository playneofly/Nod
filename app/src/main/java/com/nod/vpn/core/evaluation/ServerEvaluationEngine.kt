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
    val ageHours: Long = 0L,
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
 * verified protocol probes, latency, stability, packet loss, recency, and throughput.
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
            metrics.latencyMs <= 120 -> 35f
            metrics.latencyMs <= 250 -> 28f
            metrics.latencyMs <= 500 -> 20f
            metrics.latencyMs <= 900 -> 12f
            else -> 5f
        }
        val reliabilityScore = (metrics.successRatePct.coerceIn(0f, 100f) / 100f) * 30f
        val lossPenalty = (metrics.packetLossPct.coerceIn(0f, 100f) / 100f) * 20f
        val freshnessScore = when {
            metrics.ageHours <= 1 -> 15f
            metrics.ageHours <= 12 -> 12f
            metrics.ageHours <= 48 -> 8f
            else -> 3f
        }
        val throughputBonus = when {
            metrics.throughputBps >= 500_000L -> 20f
            metrics.throughputBps >= 100_000L -> 12f
            metrics.throughputBps >= 10_000L -> 6f
            else -> 0f
        }

        val total = (latencyScore + reliabilityScore + freshnessScore + throughputBonus - lossPenalty)
            .roundToInt()
            .coerceIn(0, 100)

        val grade = when {
            total >= 78 && metrics.packetLossPct < 5f -> EndpointGrade.EXCELLENT
            total >= 60 -> EndpointGrade.GOOD
            total >= 42 -> EndpointGrade.AVERAGE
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
                EndpointGrade.EXCELLENT -> "پینگ پایین و پایداری بالا"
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
        val packetLoss = if (totalAttempts > 0) (entity.failCount * 100f) / totalAttempts else 0f
        val ageHours = entity.lastTestedAt?.let { ((nowMs - it) / 3_600_000L).coerceAtLeast(0L) } ?: 999L
        val delay = entity.lastDelayMs ?: -1L
        return scoreAndClassify(
            EvaluationMetrics(
                dnsResolved = delay > 0L || entity.lastTestedAt == null,
                latencyMs = delay,
                packetLossPct = packetLoss,
                successRatePct = successRate,
                ageHours = ageHours
            )
        )
    }

    suspend fun resolveDns(host: String): Boolean = withContext(Dispatchers.IO) {
        if (host.isBlank()) return@withContext false
        runCatching { InetAddress.getByName(host).hostAddress != null }.getOrDefault(false)
    }
}
