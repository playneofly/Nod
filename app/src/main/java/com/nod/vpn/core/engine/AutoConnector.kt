package com.nod.vpn.core.engine

import com.nod.vpn.data.settings.EngineId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class OrchestrationOutcome(
    val winner: ProbeResult?,
    val probedCount: Int,
    val cacheHits: Int,
    val activeTier: SearchTier,
    val timeline: List<PathTimelineEntry>
)

/**
 * Bounded-concurrency Connection Orchestrator (Phase 1).
 *
 * - Tries Tier 0 (last working paths for the current operator/SSID + pinned configs) first.
 * - Races Tier 1 diverse candidates with bounded concurrency (max 10 default, lower on data saver / low battery).
 * - Uses instant cancellation when the first verified winner is found.
 * - Applies exponential backoff on retries without infinite blind loops.
 */
class AutoConnector(
    private val engines: Map<EngineId, ConnectionEngine>,
    private val onTimelineUpdate: (List<PathTimelineEntry>) -> Unit = {},
    private val onTelemetryUpdate: (MatrixTelemetry) -> Unit = {},
    private val speedMeasureFn: (suspend (ProbeResult) -> Long)? = null
) {

    suspend fun findFirstWorking(
        matrix: CandidateMatrixGenerator.MatrixSnapshot,
        settings: com.nod.vpn.data.settings.NodSettings,
        batteryPercent: Int = 100,
        maxRetries: Int = 1,
        baseBackoffMs: Long = 800L
    ): OrchestrationOutcome {
        val timelineMap = ConcurrentHashMap<String, PathTimelineEntry>()
        val initialAll = matrix.orderedInitial
        for (t in initialAll) {
            timelineMap[t.canonicalKey] = PathTimelineEntry(
                tupleKey = t.canonicalKey,
                displayName = t.displayName,
                engineId = t.engineId,
                pathTag = t.pathTag,
                tier = t.tier,
                status = CandidateStatus.WAITING
            )
        }
        fun publishTimeline() {
            onTimelineUpdate(timelineMap.values.sortedWith(compareBy({ it.tier.code }, { it.status.ordinal }, { it.delayMs ?: Long.MAX_VALUE })))
        }
        publishTimeline()

        val probedCount = AtomicInteger(0)
        val cacheHits = AtomicInteger(0)
        var activeTier = if (matrix.tier0.isNotEmpty()) SearchTier.TIER_0_MEMORY else SearchTier.TIER_1_BEAM

        fun publishTelemetry() {
            onTelemetryUpdate(
                MatrixTelemetry(
                    totalCandidates = matrix.totalRaw,
                    pruned = matrix.prunedCount,
                    probedThisSession = probedCount.get(),
                    cacheHits = cacheHits.get(),
                    activeTier = activeTier
                )
            )
        }
        publishTelemetry()

        val concurrency = computeConcurrencyBudget(settings.dataSaver, batteryPercent)
        val perProbeTimeoutMs = if (settings.dataSaver) 4500L else 6000L

        for (attempt in 0..maxRetries) {
            if (attempt > 0) {
                val backoff = (baseBackoffMs shl (attempt - 1)).coerceAtMost(5000L)
                delay(backoff)
            }

            // Tier 0: sequential/small burst for instant reconnect using network memory
            if (matrix.tier0.isNotEmpty()) {
                activeTier = SearchTier.TIER_0_MEMORY
                publishTelemetry()
                val tier0Winner = raceBatch(
                    batch = matrix.tier0,
                    maxParallel = concurrency.coerceAtMost(3),
                    timeoutMs = perProbeTimeoutMs,
                    settings = settings,
                    timelineMap = timelineMap,
                    probedCount = probedCount,
                    cacheHits = cacheHits,
                    isTier0 = true,
                    onProgress = {
                        publishTimeline()
                        publishTelemetry()
                    }
                )
                if (tier0Winner != null) {
                    return OrchestrationOutcome(
                        winner = tier0Winner,
                        probedCount = probedCount.get(),
                        cacheHits = cacheHits.get(),
                        activeTier = activeTier,
                        timeline = timelineMap.values.toList()
                    )
                }
            }

            // Tier 1: diverse parallel race across engines & families
            if (matrix.tier1.isNotEmpty()) {
                activeTier = SearchTier.TIER_1_BEAM
                publishTelemetry()
                val tier1Winner = raceBatch(
                    batch = matrix.tier1,
                    maxParallel = concurrency,
                    timeoutMs = perProbeTimeoutMs,
                    settings = settings,
                    timelineMap = timelineMap,
                    probedCount = probedCount,
                    cacheHits = cacheHits,
                    isTier0 = false,
                    onProgress = {
                        publishTimeline()
                        publishTelemetry()
                    }
                )
                if (tier1Winner != null) {
                    return OrchestrationOutcome(
                        winner = tier1Winner,
                        probedCount = probedCount.get(),
                        cacheHits = cacheHits.get(),
                        activeTier = activeTier,
                        timeline = timelineMap.values.toList()
                    )
                }
            }
        }

        return OrchestrationOutcome(
            winner = null,
            probedCount = probedCount.get(),
            cacheHits = cacheHits.get(),
            activeTier = activeTier,
            timeline = timelineMap.values.toList()
        )
    }

    private suspend fun raceBatch(
        batch: List<CandidateTuple>,
        maxParallel: Int,
        timeoutMs: Long,
        settings: com.nod.vpn.data.settings.NodSettings,
        timelineMap: ConcurrentHashMap<String, PathTimelineEntry>,
        probedCount: AtomicInteger,
        cacheHits: AtomicInteger,
        isTier0: Boolean,
        onProgress: () -> Unit
    ): ProbeResult? = coroutineScope {
        val semaphore = Semaphore(maxParallel.coerceIn(1, MAX_PARALLEL_PROBES))
        val firstWinnerSignal = CompletableDeferred<ProbeResult?>()
        val winners = java.util.Collections.synchronizedList(mutableListOf<ProbeResult>())
        val remaining = AtomicInteger(batch.size)

        val jobs = batch.map { tuple ->
            launch(Dispatchers.IO) {
                try {
                    val result = semaphore.withPermit {
                        if (firstWinnerSignal.isCompleted && (isTier0 || winners.size >= 3)) return@withPermit null
                        timelineMap[tuple.canonicalKey] = PathTimelineEntry(
                            tupleKey = tuple.canonicalKey,
                            displayName = tuple.displayName,
                            engineId = tuple.engineId,
                            pathTag = tuple.pathTag,
                            tier = tuple.tier,
                            status = CandidateStatus.TESTING
                        )
                        onProgress()

                        val engine = engines[tuple.engineId]
                            ?: return@withPermit ProbeResult(tuple, false, failureReason = ProbeFailureReason.UNSUPPORTED_BY_CORE)

                        probedCount.incrementAndGet()
                        engine.probe(tuple, settings, timeoutMs)
                    }

                    if (result != null) {
                        if (result.success) {
                            if (isTier0) cacheHits.incrementAndGet()
                            winners.add(result)
                            timelineMap[tuple.canonicalKey] = PathTimelineEntry(
                                tupleKey = tuple.canonicalKey,
                                displayName = tuple.displayName,
                                engineId = tuple.engineId,
                                pathTag = tuple.pathTag,
                                tier = tuple.tier,
                                status = CandidateStatus.SUCCESS,
                                delayMs = result.delayMs
                            )
                            onProgress()
                            firstWinnerSignal.complete(result)
                        } else {
                            timelineMap[tuple.canonicalKey] = PathTimelineEntry(
                                tupleKey = tuple.canonicalKey,
                                displayName = tuple.displayName,
                                engineId = tuple.engineId,
                                pathTag = tuple.pathTag,
                                tier = tuple.tier,
                                status = CandidateStatus.FAILED,
                                failureReason = result.failureReason,
                                failureDetail = result.detail.takeIf { it.isNotBlank() }
                            )
                            onProgress()
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    timelineMap[tuple.canonicalKey] = PathTimelineEntry(
                        tupleKey = tuple.canonicalKey,
                        displayName = tuple.displayName,
                        engineId = tuple.engineId,
                        pathTag = tuple.pathTag,
                        tier = tuple.tier,
                        status = CandidateStatus.FAILED,
                        failureReason = ProbeFailureReason.CORE_ERROR,
                        failureDetail = e.message?.take(120)
                    )
                    onProgress()
                } finally {
                    if (remaining.decrementAndGet() == 0 && !firstWinnerSignal.isCompleted) {
                        firstWinnerSignal.complete(null)
                    }
                }
            }
        }

        val first = firstWinnerSignal.await()
        if (first != null && !isTier0 && batch.size > 1 && remaining.get() > 0) {
            // Brief window (up to 900ms) to collect up to 3 passing candidates for real-speed comparison
            val deadline = System.currentTimeMillis() + 900L
            while (System.currentTimeMillis() < deadline && winners.size < 3 && remaining.get() > 0) {
                delay(90L)
            }
        }
        jobs.forEach { it.cancel() }
        val collectedWinners = synchronized(winners) { winners.toList() }
        if (collectedWinners.isEmpty()) return@coroutineScope first
        if (collectedWinners.size == 1 || speedMeasureFn == null || settings.dataSaver) {
            return@coroutineScope collectedWinners.minByOrNull { compositeRankPenalty(it) } ?: first
        }

        // Stage 2: Measure real download throughput in parallel across top 3 diverse winners
        val topCandidates = selectDiverseTopWinners(collectedWinners, limit = 3)
        val measured = withTimeoutOrNull(3200L) {
            topCandidates.map { candidate ->
                async(Dispatchers.IO) {
                    val bps = runCatching { speedMeasureFn.invoke(candidate) }.getOrDefault(0L)
                    candidate to bps
                }
            }.awaitAll()
        }
        val fastestByThroughput = measured
            ?.filter { it.second > 0L }
            ?.maxByOrNull { it.second }
            ?.first

        fastestByThroughput ?: collectedWinners.minByOrNull { compositeRankPenalty(it) } ?: first
    }

    private fun selectDiverseTopWinners(winners: List<ProbeResult>, limit: Int): List<ProbeResult> {
        val sorted = winners.sortedBy { compositeRankPenalty(it) }
        val picked = mutableListOf<ProbeResult>()
        val seenEngines = mutableSetOf<EngineId>()
        for (w in sorted) {
            if (picked.size >= limit) break
            if (seenEngines.add(w.tuple.engineId)) picked.add(w)
        }
        for (w in sorted) {
            if (picked.size >= limit) break
            if (w !in picked) picked.add(w)
        }
        return picked
    }

    private fun compositeRankPenalty(res: ProbeResult): Long {
        val baseDelay = res.delayMs.coerceAtLeast(1L)
        val efficiencyBonusMs = (com.nod.vpn.core.evaluation.ServerEvaluationEngine.protocolEfficiencyScore(
            res.tuple.protocol, res.tuple.security, res.tuple.transport
        ) * 18f).toLong()
        return (baseDelay - efficiencyBonusMs).coerceAtLeast(1L)
    }

    fun computeConcurrencyBudget(dataSaver: Boolean, batteryPercent: Int): Int = when {
        dataSaver -> 3
        batteryPercent <= 15 -> 3
        batteryPercent <= 30 -> 5
        else -> MAX_PARALLEL_PROBES
    }

    companion object {
        const val MAX_PARALLEL_PROBES = 10
    }
}
