package com.nod.vpn.data.repository

import com.nod.vpn.data.db.NodDatabase
import com.nod.vpn.data.model.ConnectionHistoryEntity
import com.nod.vpn.data.model.EdgeScanResultEntity
import com.nod.vpn.data.model.NetworkPathMemoryEntity
import com.nod.vpn.data.model.OperatorInfo
import com.nod.vpn.data.model.OperatorPreferenceEntity
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.SubscriptionEntity
import com.nod.vpn.data.network.BundleImportResult
import com.nod.vpn.data.network.SourceManager
import com.nod.vpn.data.network.SubscriptionFetcher
import com.nod.vpn.data.parser.ConfigParser
import kotlinx.coroutines.flow.Flow

class NodRepository(
    database: NodDatabase,
    private val sourceManager: SourceManager
) {
    private val serverDao = database.serverConfigDao()
    private val subscriptionDao = database.subscriptionDao()
    private val operatorDao = database.operatorPreferenceDao()
    private val pathMemoryDao = database.networkPathMemoryDao()
    private val edgeScanDao = database.edgeScanDao()
    private val historyDao = database.connectionHistoryDao()

    val servers: Flow<List<ServerConfigEntity>> = serverDao.observeAll()
    val subscriptions: Flow<List<SubscriptionEntity>> = subscriptionDao.observeAll()
    val operatorPreferences: Flow<List<OperatorPreferenceEntity>> = operatorDao.observeAll()
    val pathMemory: Flow<List<NetworkPathMemoryEntity>> = pathMemoryDao.observeAll()
    val edgeResults: Flow<List<EdgeScanResultEntity>> = edgeScanDao.observeAll()
    val connectionHistory: Flow<List<ConnectionHistoryEntity>> = historyDao.observeRecent()

    suspend fun seedBundledSourcesIfNeeded() {
        val existing = subscriptionDao.getAll()
        if (existing.isNotEmpty()) return
        val bundled = sourceManager.loadBundledSources()
        if (bundled.isNotEmpty()) {
            subscriptionDao.insertAllIgnore(bundled)
        }
    }

    suspend fun getAllServers(): List<ServerConfigEntity> = serverDao.getAll()

    suspend fun getServerById(id: Long): ServerConfigEntity? = serverDao.getById(id)

    suspend fun getAllSubscriptions(): List<SubscriptionEntity> = subscriptionDao.getAll()

    suspend fun getEnabledSubscriptions(): List<SubscriptionEntity> = subscriptionDao.getEnabled()

    suspend fun importFromText(rawText: String, subscriptionId: Long? = null, maxPoolSize: Int = 500): Int {
        val parsed = ConfigParser.parseBatch(rawText, subscriptionId = subscriptionId, maxPoolSize = maxPoolSize)
        if (parsed.isEmpty()) return 0
        val ids = serverDao.insertAllIgnore(parsed)
        return ids.count { it != -1L }
    }

    suspend fun updateServerDelay(id: Long, delayMs: Long) {
        serverDao.updateDelay(id, delayMs)
    }

    suspend fun recordServerSuccess(id: Long, delayMs: Long) {
        serverDao.recordSuccess(id, delayMs)
    }

    suspend fun recordServerFailure(id: Long) {
        serverDao.recordFailure(id)
    }

    suspend fun updateServerReadiness(id: Long, state: com.nod.vpn.data.model.ServerReadinessState) {
        serverDao.updateReadinessState(id, state.name)
    }

    suspend fun saveServerPreparationResult(
        id: Long,
        state: com.nod.vpn.data.model.ServerReadinessState,
        preparedAt: Long,
        delayMs: Long,
        dnsLatencyMs: Long?,
        tcpLatencyMs: Long?,
        tlsLatencyMs: Long?,
        ttfbMs: Long?,
        downloadBps: Long,
        uploadBps: Long,
        packetLossPct: Float,
        failureReason: String?,
        passed: Boolean
    ) {
        serverDao.savePreparationResult(
            id = id,
            state = state.name,
            preparedAt = preparedAt,
            delayMs = delayMs,
            dnsLatencyMs = dnsLatencyMs,
            tcpLatencyMs = tcpLatencyMs,
            tlsLatencyMs = tlsLatencyMs,
            ttfbMs = ttfbMs,
            downloadBps = downloadBps,
            uploadBps = uploadBps,
            packetLossPct = packetLossPct,
            failureReason = failureReason,
            passed = passed
        )
    }

    suspend fun expireStaleReadiness(ttlMs: Long = ServerConfigEntity.DEFAULT_READINESS_TTL_MS) {
        serverDao.expireStaleReadiness(System.currentTimeMillis() - ttlMs)
    }

    suspend fun setServerPinned(id: Long, pinned: Boolean) {
        serverDao.setPinned(id, pinned)
    }

    suspend fun setServerFavorite(id: Long, favorite: Boolean) {
        serverDao.setFavorite(id, favorite)
    }

    suspend fun recordConnectionHistory(entry: ConnectionHistoryEntity) {
        historyDao.insert(entry)
    }

    suspend fun clearConnectionHistory() {
        historyDao.clearAll()
    }

    suspend fun deleteServer(id: Long) {
        operatorDao.deleteByServerId(id)
        serverDao.deleteById(id)
    }

    suspend fun getPreferredServerId(operatorKey: String): Long? =
        operatorDao.getByOperatorKey(operatorKey)?.serverId

    suspend fun rememberWorkingServer(
        operator: OperatorInfo,
        server: ServerConfigEntity,
        delayMs: Long?
    ) {
        operatorDao.upsert(
            OperatorPreferenceEntity(
                operatorKey = operator.key,
                operatorDisplayName = operator.displayName,
                serverId = server.id,
                serverName = server.name,
                lastWorkedDelayMs = delayMs,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun rememberWorkingTuple(
        operatorKey: String,
        tupleKey: String,
        engineId: String,
        serverId: Long?,
        displayName: String,
        delayMs: Long?
    ) {
        val existing = pathMemoryDao.getEntry(operatorKey, tupleKey)
        pathMemoryDao.upsert(
            NetworkPathMemoryEntity(
                operatorKey = operatorKey,
                tupleKey = tupleKey,
                engineId = engineId,
                serverId = serverId,
                displayName = displayName,
                delayMs = delayMs ?: existing?.delayMs,
                successCount = (existing?.successCount ?: 0) + 1,
                failCount = existing?.failCount ?: 0,
                lastSuccessAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun recordTupleFailure(operatorKey: String, tupleKey: String, engineId: String, displayName: String) {
        val existing = pathMemoryDao.getEntry(operatorKey, tupleKey) ?: return
        pathMemoryDao.upsert(existing.copy(failCount = existing.failCount + 1))
    }

    suspend fun getTopWorkingTuples(operatorKey: String): List<NetworkPathMemoryEntity> =
        pathMemoryDao.getTopForOperator(operatorKey)

    suspend fun saveEdgeScanResults(results: List<EdgeScanResultEntity>) {
        if (results.isNotEmpty()) edgeScanDao.upsertAll(results)
    }

    suspend fun getBestEdgesForOperator(operatorKey: String): List<EdgeScanResultEntity> =
        edgeScanDao.getBestForOperator(operatorKey)

    suspend fun clearOperatorPreference(operatorKey: String) {
        operatorDao.deleteByOperatorKey(operatorKey)
        pathMemoryDao.deleteForOperator(operatorKey)
    }

    suspend fun clearAllOperatorMemory() {
        operatorDao.clearAll()
        pathMemoryDao.clearAll()
    }

    suspend fun addOrUpdateSubscription(
        nameInput: String,
        urlInput: String,
        mirrorGroup: String = "",
        fetchNow: Boolean = true,
        customMirrors: List<String> = emptyList(),
        useLocalTunnelProxy: Boolean = false
    ): SubscriptionFetcher.FetchResult {
        val url = urlInput.trim()
        if (!SubscriptionFetcher.isValidSubscriptionUrl(url)) {
            return SubscriptionFetcher.FetchResult.Error("آدرس نامعتبر است")
        }
        val existing = subscriptionDao.getByUrl(url)
        val finalName = nameInput.trim().ifEmpty { existing?.name ?: "منبع جدید" }
        val subId = if (existing != null) {
            subscriptionDao.update(existing.copy(name = finalName, mirrorGroup = mirrorGroup.trim(), enabled = true))
            existing.id
        } else {
            subscriptionDao.upsert(
                SubscriptionEntity(
                    name = finalName,
                    url = url,
                    mirrorGroup = mirrorGroup.trim(),
                    enabled = true,
                    isUserAdded = true,
                    cacheKey = sourceManager.cacheKeyFor(url)
                )
            )
        }
        return if (fetchNow) {
            refreshSubscription(
                subscriptionId = subId,
                preferredName = nameInput.trim().takeIf { it.isNotEmpty() },
                customMirrors = customMirrors,
                useLocalTunnelProxy = useLocalTunnelProxy
            )
        } else {
            SubscriptionFetcher.FetchResult.Success(
                configs = emptyList(),
                rawBody = "",
                title = finalName,
                etag = null,
                lastModified = null,
                fetchedUrl = url,
                notModified = true
            )
        }
    }

    suspend fun editSubscription(subscription: SubscriptionEntity) {
        if (!SubscriptionFetcher.isValidSubscriptionUrl(subscription.url)) return
        subscriptionDao.update(
            subscription.copy(
                name = subscription.name.trim().ifEmpty { "منبع" },
                url = subscription.url.trim(),
                cacheKey = sourceManager.cacheKeyFor(subscription.url)
            )
        )
    }

    suspend fun setSubscriptionEnabled(id: Long, enabled: Boolean) {
        subscriptionDao.setEnabled(id, enabled)
    }

    suspend fun refreshSubscription(
        subscriptionId: Long,
        preferredName: String? = null,
        customMirrors: List<String> = emptyList(),
        useLocalTunnelProxy: Boolean = false
    ): SubscriptionFetcher.FetchResult {
        val sub = subscriptionDao.getById(subscriptionId)
            ?: return SubscriptionFetcher.FetchResult.Error("منبع پیدا نشد")

        val allSources = subscriptionDao.getAll()
        return when (
            val result = sourceManager.fetchWithMirrors(
                subscription = sub,
                allSources = allSources,
                customMirrors = customMirrors,
                useLocalTunnelProxy = useLocalTunnelProxy
            )
        ) {
            is SubscriptionFetcher.FetchResult.Success -> {
                if (!result.notModified && result.configs.isNotEmpty()) {
                    val existing = serverDao.getAll().filter { it.subscriptionId == subscriptionId }
                    val incomingKeys = result.configs.map { it.rawUri }.toSet()
                    // Preserve pinned/favorite or previously validated servers even if temporarily absent from feed
                    existing
                        .filter { it.rawUri !in incomingKeys && !it.isPinned && !it.isFavorite && it.successCount == 0 }
                        .forEach { stale -> serverDao.deleteById(stale.id) }
                    serverDao.insertAllIgnore(result.configs)
                }
                val count = serverDao.countBySubscriptionId(subscriptionId)
                val finalName = preferredName ?: result.title ?: sub.name
                val now = System.currentTimeMillis()
                subscriptionDao.update(
                    sub.copy(
                        name = finalName,
                        serverCount = count,
                        etag = result.etag ?: sub.etag,
                        lastModified = result.lastModified ?: sub.lastModified,
                        lastSuccessAt = now,
                        lastUpdatedAt = now,
                        lastError = null,
                        failureCount = 0,
                        successFetchCount = sub.successFetchCount + 1
                    )
                )
                result
            }
            is SubscriptionFetcher.FetchResult.Error -> {
                subscriptionDao.update(
                    sub.copy(
                        lastUpdatedAt = System.currentTimeMillis(),
                        lastError = result.message,
                        failureCount = sub.failureCount + 1
                    )
                )
                result
            }
        }
    }

    suspend fun refreshAllSubscriptions(
        customMirrors: List<String> = emptyList(),
        useLocalTunnelProxy: Boolean = false
    ): Pair<Int, Int> {
        val enabled = subscriptionDao.getEnabled()
        var succeeded = 0
        var totalConfigs = 0
        for (sub in enabled) {
            when (
                val res = refreshSubscription(
                    subscriptionId = sub.id,
                    customMirrors = customMirrors,
                    useLocalTunnelProxy = useLocalTunnelProxy
                )
            ) {
                is SubscriptionFetcher.FetchResult.Success -> {
                    succeeded++
                    totalConfigs += res.configs.size
                }
                is SubscriptionFetcher.FetchResult.Error -> Unit
            }
        }
        return succeeded to totalConfigs
    }

    suspend fun deleteSubscription(subscriptionId: Long, deleteConfigs: Boolean) {
        if (deleteConfigs) {
            serverDao.deleteBySubscriptionId(subscriptionId)
        } else {
            serverDao.detachFromSubscription(subscriptionId)
        }
        subscriptionDao.deleteById(subscriptionId)
    }

    suspend fun exportPeerBundle(): String {
        val allServers = serverDao.getAll()
        val allSources = subscriptionDao.getAll()
        return sourceManager.exportBundleJson(allServers, allSources)
    }

    suspend fun importPeerBundle(rawJson: String): BundleImportResult {
        val bundle = sourceManager.parseAndValidateBundle(rawJson)
            ?: return BundleImportResult.Error("ساختار بسته نامعتبر است یا با قالب Nod مطابقت ندارد")
        var configsAdded = 0
        if (bundle.configs.isNotEmpty()) {
            val parsed = ConfigParser.parseBatch(bundle.configs.joinToString("\n"), sourceId = "peer_bundle")
            configsAdded = serverDao.insertAllIgnore(parsed).count { it != -1L }
        }
        var sourcesAdded = 0
        for (url in bundle.sourceUrls) {
            if (subscriptionDao.getByUrl(url) == null) {
                subscriptionDao.upsert(
                    SubscriptionEntity(
                        name = "منبع دوستانه",
                        url = url,
                        enabled = true,
                        isUserAdded = true,
                        cacheKey = sourceManager.cacheKeyFor(url)
                    )
                )
                sourcesAdded++
            }
        }
        return BundleImportResult.Success(
            configsAdded = configsAdded,
            sourcesAdded = sourcesAdded,
            warning = bundle.warning.takeIf { it.isNotBlank() }
        )
    }

    suspend fun clearAllData() {
        serverDao.clearAll()
        subscriptionDao.clearAll()
        operatorDao.clearAll()
        pathMemoryDao.clearAll()
        edgeScanDao.clearAll()
        historyDao.clearAll()
        sourceManager.clearAllCaches()
    }
}
