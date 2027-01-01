package com.nod.vpn.data.repository

import com.nod.vpn.data.db.NodDatabase
import com.nod.vpn.data.model.OperatorInfo
import com.nod.vpn.data.model.OperatorPreferenceEntity
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.SubscriptionEntity
import com.nod.vpn.data.network.SubscriptionFetcher
import com.nod.vpn.data.parser.ConfigParser
import kotlinx.coroutines.flow.Flow

class NodRepository(database: NodDatabase) {

    private val serverDao = database.serverConfigDao()
    private val subscriptionDao = database.subscriptionDao()
    private val operatorDao = database.operatorPreferenceDao()

    val servers: Flow<List<ServerConfigEntity>> = serverDao.observeAll()
    val subscriptions: Flow<List<SubscriptionEntity>> = subscriptionDao.observeAll()
    val operatorPreferences: Flow<List<OperatorPreferenceEntity>> = operatorDao.observeAll()

    suspend fun getAllServers(): List<ServerConfigEntity> = serverDao.getAll()

    suspend fun getServerById(id: Long): ServerConfigEntity? = serverDao.getById(id)

    suspend fun importFromText(rawText: String, subscriptionId: Long? = null): Int {
        val parsed = ConfigParser.parseBatch(rawText, subscriptionId = subscriptionId)
        if (parsed.isEmpty()) return 0
        val ids = serverDao.insertAllIgnore(parsed)
        return ids.count { it != -1L }
    }

    suspend fun updateServerDelay(id: Long, delayMs: Long) {
        serverDao.updateDelay(id, delayMs)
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

    suspend fun clearOperatorPreference(operatorKey: String) {
        operatorDao.deleteByOperatorKey(operatorKey)
    }

    suspend fun addAndFetchSubscription(nameInput: String, urlInput: String): SubscriptionFetcher.FetchResult {
        val url = urlInput.trim()
        if (!SubscriptionFetcher.isValidSubscriptionUrl(url)) {
            return SubscriptionFetcher.FetchResult.Error("آدرس نامعتبر است")
        }
        val placeholderName = nameInput.trim().ifEmpty { "اشتراک جدید" }
        val existingList = subscriptionDao.getAll()
        val existing = existingList.firstOrNull { it.url.equals(url, ignoreCase = true) }
        val subId = existing?.id ?: subscriptionDao.upsert(
            SubscriptionEntity(name = placeholderName, url = url)
        )
        return refreshSubscription(subId, preferredName = nameInput.trim().takeIf { it.isNotEmpty() })
    }

    suspend fun refreshSubscription(
        subscriptionId: Long,
        preferredName: String? = null
    ): SubscriptionFetcher.FetchResult {
        val sub = subscriptionDao.getById(subscriptionId)
            ?: return SubscriptionFetcher.FetchResult.Error("اشتراک پیدا نشد")

        return when (val result = SubscriptionFetcher.fetch(sub.url, subscriptionId)) {
            is SubscriptionFetcher.FetchResult.Success -> {
                serverDao.deleteBySubscriptionId(subscriptionId)
                serverDao.insertAllIgnore(result.configs)
                val count = serverDao.countBySubscriptionId(subscriptionId)
                val finalName = preferredName ?: result.title ?: sub.name
                subscriptionDao.update(
                    sub.copy(
                        name = finalName,
                        serverCount = count,
                        lastUpdatedAt = System.currentTimeMillis(),
                        lastError = null
                    )
                )
                result
            }
            is SubscriptionFetcher.FetchResult.Error -> {
                subscriptionDao.update(sub.copy(lastError = result.message))
                result
            }
        }
    }

    suspend fun refreshAllSubscriptions(): Pair<Int, Int> {
        val all = subscriptionDao.getAll()
        var succeeded = 0
        var totalConfigs = 0
        for (sub in all) {
            when (val res = refreshSubscription(sub.id)) {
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
}
