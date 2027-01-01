package com.nod.vpn.core.engine

import com.nod.vpn.core.diagnostics.PerformanceDiagnosticEngine
import com.nod.vpn.core.evaluation.ServerEvaluationEngine
import com.nod.vpn.core.intelligence.AUTO_COUNTRY_CODE
import com.nod.vpn.core.intelligence.EndpointIntelligence
import com.nod.vpn.core.network.SmartDnsManager
import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.ServerReadinessState
import com.nod.vpn.data.repository.NodRepository
import com.nod.vpn.vpn.XrayCoreBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class PreparationProgressState(
    val isPreparing: Boolean = false,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    val currentServerName: String = "",
    val readyCount: Int = 0,
    val failedCount: Int = 0,
    val finished: Boolean = false,
    val bestServerId: Long? = null,
    val errorSummary: String? = null
) {
    val progressMessageFa: String?
        get() = when {
            isPreparing && totalCount > 0 -> "در حال آماده سازی سرور $currentIndex از $totalCount"
            finished && totalCount > 0 -> "آماده سازی تمام شد"
            else -> null
        }

    val summaryCountersFa: String?
        get() = if (finished && totalCount > 0) {
            "$readyCount سرور آماده • $failedCount سرور در دسترس نیستند"
        } else {
            null
        }
}

/**
 * Global Server Preparation System.
 *
 * Examines every configured server sequentially with bounded timeouts:
 * 1. Hostname DNS resolution & DNS latency
 * 2. TCP reachability & latency (for TCP protocols)
 * 3. TLS / Reality handshake where applicable
 * 4. Xray config validation & real protocol probe (HTTP 204 through proxy)
 * 5. Persistent readiness update in Room (`READY` / `FAILED` / `NEEDS_RECHECK`)
 *
 * Never launches a VPN tunnel and never interrupts an active VPN connection.
 */
class ServerPreparationEngine(
    private val repository: NodRepository,
    private val coreBridge: XrayCoreBridge,
    private val xrayAvailable: Boolean
) {

    private val prepareMutex = Mutex()

    private val _progress = MutableStateFlow(PreparationProgressState())
    val progress: StateFlow<PreparationProgressState> = _progress.asStateFlow()

    suspend fun prepareServersSequentially(
        countryCodeFilter: String? = null,
        perServerTimeoutMs: Long = 3500L,
        maxCandidates: Int = 40,
        reuseFreshReadyWithinMs: Long = 0L,
        onStepProgress: ((PreparationProgressState) -> Unit)? = null
    ): PreparationProgressState = prepareMutex.withLock {
        val now = System.currentTimeMillis()
        repository.expireStaleReadiness()

        val allServers = repository.getAllServers()
        val normalizedCountry = countryCodeFilter?.trim()?.uppercase()?.takeIf { it.isNotBlank() && it != AUTO_COUNTRY_CODE }
        val scoped = if (normalizedCountry != null) {
            allServers.filter { EndpointIntelligence.extractCountry(it.name)?.code == normalizedCountry }
        } else {
            allServers
        }
        val usable = EndpointIntelligence.rankCandidates(scoped.filter { it.isUsable }, now)

        val freshReady = if (reuseFreshReadyWithinMs > 0L) {
            usable.filter { srv ->
                srv.effectiveReadiness(now, reuseFreshReadyWithinMs) == ServerReadinessState.READY
            }
        } else {
            emptyList()
        }

        val toExaminePool = when {
            reuseFreshReadyWithinMs > 0L && freshReady.isNotEmpty() -> {
                // User already ran preparation recently (or cached READY servers are still valid): skip re-probing
                emptyList()
            }
            reuseFreshReadyWithinMs > 0L -> {
                val recheckOnly = usable.filter { it.effectiveReadiness(now) == ServerReadinessState.NEEDS_RECHECK }
                recheckOnly.ifEmpty { usable }
            }
            else -> usable
        }
        val candidates = toExaminePool.take(maxCandidates.coerceAtLeast(1))
        val total = candidates.size

        if (total == 0) {
            val readyNow = usable.count { it.effectiveReadiness(now) == ServerReadinessState.READY }
            val failedNow = usable.count { it.effectiveReadiness(now) == ServerReadinessState.FAILED }
            val bestCached = usable.firstOrNull { it.effectiveReadiness(now) == ServerReadinessState.READY }
            val emptyState = PreparationProgressState(
                isPreparing = false,
                currentIndex = freshReady.size,
                totalCount = freshReady.size,
                readyCount = readyNow,
                failedCount = failedNow,
                finished = true,
                bestServerId = bestCached?.id,
                errorSummary = if (usable.isEmpty()) "هیچ سرور قابل‌بررسی در فهرست وجود ندارد." else null
            )
            _progress.value = emptyState
            onStepProgress?.invoke(emptyState)
            return@withLock emptyState
        }

        var readyCount = freshReady.size
        var failedCount = 0
        var bestId: Long? = freshReady.firstOrNull()?.id
        var bestScore: Int = freshReady.maxOfOrNull { ServerEvaluationEngine.evaluateEntity(it, now).score } ?: Int.MIN_VALUE

        candidates.forEachIndexed { idx, server ->
            currentCoroutineContext().ensureActive()
            val stepIndex = idx + 1
            val runningState = PreparationProgressState(
                isPreparing = true,
                currentIndex = stepIndex,
                totalCount = total,
                currentServerName = server.name,
                readyCount = readyCount,
                failedCount = failedCount,
                finished = false
            )
            _progress.value = runningState
            onStepProgress?.invoke(runningState)

            repository.updateServerReadiness(server.id, ServerReadinessState.PREPARING)

            val passed = try {
                examineSingleServer(server, perServerTimeoutMs)
            } catch (ce: CancellationException) {
                repository.updateServerReadiness(server.id, ServerReadinessState.NEEDS_RECHECK)
                _progress.value = PreparationProgressState(isPreparing = false)
                throw ce
            }

            if (passed.passed) {
                readyCount++
                val refreshed = repository.getServerById(server.id) ?: server
                val evalScore = ServerEvaluationEngine.evaluateEntity(refreshed).score
                if (evalScore > bestScore) {
                    bestScore = evalScore
                    bestId = server.id
                }
            } else {
                failedCount++
            }
        }

        val doneState = PreparationProgressState(
            isPreparing = false,
            currentIndex = total,
            totalCount = total,
            readyCount = readyCount,
            failedCount = failedCount,
            finished = true,
            bestServerId = bestId
        )
        _progress.value = doneState
        onStepProgress?.invoke(doneState)
        doneState
    }

    private data class SingleCheckResult(val passed: Boolean)

    private suspend fun examineSingleServer(
        server: ServerConfigEntity,
        timeoutMs: Long
    ): SingleCheckResult {
        val now = System.currentTimeMillis()
        if (!xrayAvailable) {
            repository.saveServerPreparationResult(
                id = server.id,
                state = ServerReadinessState.FAILED,
                preparedAt = now,
                delayMs = -1L,
                dnsLatencyMs = null,
                tcpLatencyMs = null,
                tlsLatencyMs = null,
                ttfbMs = null,
                downloadBps = 0L,
                uploadBps = 0L,
                packetLossPct = 100f,
                failureReason = "هسته Xray در دسترس نیست",
                passed = false
            )
            return SingleCheckResult(false)
        }

        // 1. Hostname DNS availability & latency
        val dnsOutcome = SmartDnsManager.resolveHost(server.address, allowCache = false)
        if (!dnsOutcome.success || dnsOutcome.resolvedIp == null) {
            repository.saveServerPreparationResult(
                id = server.id,
                state = ServerReadinessState.FAILED,
                preparedAt = now,
                delayMs = -1L,
                dnsLatencyMs = dnsOutcome.latencyMs.takeIf { it > 0L },
                tcpLatencyMs = null,
                tlsLatencyMs = null,
                ttfbMs = null,
                downloadBps = 0L,
                uploadBps = 0L,
                packetLossPct = 100f,
                failureReason = "DNS ناموفق: ${dnsOutcome.error ?: server.address}",
                passed = false
            )
            return SingleCheckResult(false)
        }

        // 2. TCP reachability & optional TLS handshake (for TCP-based transports)
        val isTcpProtocol = server.protocolEnum != Protocol.WIREGUARD && server.protocolEnum != Protocol.HYSTERIA2
        val checkTls = isTcpProtocol && server.security.equals("tls", ignoreCase = true)
        var transportMetrics = com.nod.vpn.core.diagnostics.EndpointTransportMetrics(
            dnsLatencyMs = dnsOutcome.latencyMs,
            resolvedIp = dnsOutcome.resolvedIp
        )
        if (isTcpProtocol) {
            transportMetrics = PerformanceDiagnosticEngine.measureEndpointTransport(
                host = server.address,
                port = server.port,
                sni = server.sni.ifBlank { server.address },
                measureTls = checkTls,
                timeoutMs = timeoutMs.toInt().coerceIn(1500, 3500)
            )
            if (transportMetrics.tcpLatencyMs <= 0L) {
                repository.saveServerPreparationResult(
                    id = server.id,
                    state = ServerReadinessState.FAILED,
                    preparedAt = now,
                    delayMs = -1L,
                    dnsLatencyMs = dnsOutcome.latencyMs,
                    tcpLatencyMs = null,
                    tlsLatencyMs = null,
                    ttfbMs = null,
                    downloadBps = 0L,
                    uploadBps = 0L,
                    packetLossPct = 100f,
                    failureReason = transportMetrics.error ?: "اتصال TCP برقرار نشد",
                    passed = false
                )
                return SingleCheckResult(false)
            }
            if (checkTls && transportMetrics.tlsLatencyMs <= 0L) {
                repository.saveServerPreparationResult(
                    id = server.id,
                    state = ServerReadinessState.FAILED,
                    preparedAt = now,
                    delayMs = -1L,
                    dnsLatencyMs = dnsOutcome.latencyMs,
                    tcpLatencyMs = transportMetrics.tcpLatencyMs,
                    tlsLatencyMs = null,
                    ttfbMs = null,
                    downloadBps = 0L,
                    uploadBps = 0L,
                    packetLossPct = 100f,
                    failureReason = transportMetrics.error ?: "دست‌تکانی TLS ناموفق",
                    passed = false
                )
                return SingleCheckResult(false)
            }
        }

        // 3. Config validation + real protocol handshake & HTTP 204 latency via Xray core
        val probeOutcome = withTimeoutOrNull(timeoutMs + 1500L) {
            coreBridge.measureConfigDelayDetailed(
                config = server,
                timeoutMs = timeoutMs
            )
        }

        return if (probeOutcome != null && probeOutcome.delayMs > 0L) {
            repository.saveServerPreparationResult(
                id = server.id,
                state = ServerReadinessState.READY,
                preparedAt = now,
                delayMs = probeOutcome.delayMs,
                dnsLatencyMs = transportMetrics.dnsLatencyMs.takeIf { it >= 0L },
                tcpLatencyMs = transportMetrics.tcpLatencyMs.takeIf { it > 0L },
                tlsLatencyMs = transportMetrics.tlsLatencyMs.takeIf { it > 0L },
                ttfbMs = probeOutcome.delayMs,
                downloadBps = server.downloadBps,
                uploadBps = server.uploadBps,
                packetLossPct = 0f,
                failureReason = null,
                passed = true
            )
            SingleCheckResult(true)
        } else {
            val detail = probeOutcome?.errorDetail ?: "عدم پاسخ پروتکل در مهلت مقرر"
            repository.saveServerPreparationResult(
                id = server.id,
                state = ServerReadinessState.FAILED,
                preparedAt = now,
                delayMs = -1L,
                dnsLatencyMs = transportMetrics.dnsLatencyMs.takeIf { it >= 0L },
                tcpLatencyMs = transportMetrics.tcpLatencyMs.takeIf { it > 0L },
                tlsLatencyMs = transportMetrics.tlsLatencyMs.takeIf { it > 0L },
                ttfbMs = null,
                downloadBps = server.downloadBps,
                uploadBps = server.uploadBps,
                packetLossPct = 100f,
                failureReason = detail,
                passed = false
            )
            SingleCheckResult(false)
        }
    }
}
