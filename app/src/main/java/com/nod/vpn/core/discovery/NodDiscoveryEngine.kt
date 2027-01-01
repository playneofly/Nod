package com.nod.vpn.core.discovery

import com.nod.vpn.core.intelligence.EndpointIntelligence
import com.nod.vpn.data.repository.NodRepository
import com.nod.vpn.data.settings.NodSettingsStore
import com.nod.vpn.vpn.XrayCoreBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DiscoveryPhase(val labelFa: String) {
    IDLE("آماده کشف خودکار"),
    SEEDING("در حال بارگذاری منابع پایه"),
    SYNCING_SOURCES("در حال همگام‌سازی منابع"),
    VALIDATING("در حال اعتبارسنجی پروتکل‌ها"),
    READY("کاتالوگ آماده است"),
    DEGRADED("برخی منابع در دسترس نبودند"),
    ERROR("خطا در کشف خودکار")
}

data class DiscoveryStatus(
    val phase: DiscoveryPhase = DiscoveryPhase.IDLE,
    val healthySources: Int = 0,
    val totalSources: Int = 0,
    val discoveredEndpoints: Int = 0,
    val validatedConnectable: Int = 0,
    val lastSyncEpochMs: Long? = null,
    val lastError: String? = null
)

/**
 * Nod Discovery Engine:
 * Automates INSTALL -> OPEN -> DISCOVER -> VALIDATE -> RANK -> READY.
 * Never fabricates server counts; preserves previously validated records during temporary source outages.
 */
class NodDiscoveryEngine(
    private val repository: NodRepository,
    private val settingsStore: NodSettingsStore,
    private val coreBridge: XrayCoreBridge,
    private val xrayAvailable: Boolean
) {

    private val _status = MutableStateFlow(DiscoveryStatus())
    val status: StateFlow<DiscoveryStatus> = _status.asStateFlow()

    suspend fun runFullDiscovery(
        useLocalTunnelProxy: Boolean = false,
        validateTopLimit: Int = 20
    ): DiscoveryStatus {
        _status.value = _status.value.copy(phase = DiscoveryPhase.SEEDING, lastError = null)
        repository.seedBundledSourcesIfNeeded()

        _status.value = _status.value.copy(phase = DiscoveryPhase.SYNCING_SOURCES)
        val settings = settingsStore.settings.value
        val (succeededSources, _) = repository.refreshAllSubscriptions(
            customMirrors = settings.customMirrors,
            useLocalTunnelProxy = useLocalTunnelProxy
        )

        val allSources = repository.getAllSubscriptions()
        val enabledCount = allSources.count { it.enabled }

        val allServers = repository.getAllServers()
        val now = System.currentTimeMillis()
        allServers.filter { EndpointIntelligence.isExpired(it, now) && !it.isPinned }
            .take(50)
            .forEach { expired -> repository.deleteServer(expired.id) }

        val freshServers = repository.getAllServers()
        val usableServers = EndpointIntelligence.rankCandidates(freshServers.filter { it.isUsable }, now)

        var validatedCount = freshServers.count { (it.lastDelayMs ?: -1L) > 0L }
        if (xrayAvailable && usableServers.isNotEmpty()) {
            _status.value = _status.value.copy(
                phase = DiscoveryPhase.VALIDATING,
                healthySources = succeededSources,
                totalSources = enabledCount,
                discoveredEndpoints = freshServers.size
            )
            val targetCount = validateTopLimit.coerceIn(1, 24)
            val batch = pickDiverseBatch(usableServers, targetCount)
            val probeResults = runCatching {
                coreBridge.measureBatchParallel(
                    configs = batch,
                    maxParallel = if (settings.batteryAwareMode) 5 else 10
                ) { res, _, _ ->
                    if (res.delayMs > 0L) repository.recordServerSuccess(res.server.id, res.delayMs)
                    else repository.recordServerFailure(res.server.id)
                }
            }.getOrDefault(emptyList())
            validatedCount = probeResults.count { it.delayMs > 0L }.coerceAtLeast(
                repository.getAllServers().count { (it.lastDelayMs ?: -1L) > 0L }
            )
        }

        val finalPhase = when {
            enabledCount > 0 && succeededSources == 0 && freshServers.isEmpty() -> DiscoveryPhase.ERROR
            enabledCount > 0 && succeededSources < enabledCount -> DiscoveryPhase.DEGRADED
            else -> DiscoveryPhase.READY
        }

        val result = DiscoveryStatus(
            phase = finalPhase,
            healthySources = succeededSources,
            totalSources = enabledCount,
            discoveredEndpoints = freshServers.size,
            validatedConnectable = validatedCount,
            lastSyncEpochMs = System.currentTimeMillis(),
            lastError = if (finalPhase == DiscoveryPhase.ERROR) "منابع در دسترس نبودند و کش محلی خالی است" else null
        )
        _status.value = result
        return result
    }

    private fun pickDiverseBatch(
        ranked: List<com.nod.vpn.data.model.ServerConfigEntity>,
        limit: Int
    ): List<com.nod.vpn.data.model.ServerConfigEntity> {
        if (ranked.size <= limit) return ranked
        val protocolOrder = listOf("VLESS", "HYSTERIA2", "TROJAN", "VMESS", "SHADOWSOCKS", "WIREGUARD", "SOCKS5", "HTTP")
        val grouped = ranked.groupBy { it.protocol.uppercase() }
        val iterators = (protocolOrder + (grouped.keys - protocolOrder.toSet()))
            .mapNotNull { proto -> grouped[proto]?.takeIf { it.isNotEmpty() }?.iterator() }
        val out = ArrayList<com.nod.vpn.data.model.ServerConfigEntity>(limit)
        while (out.size < limit && iterators.any { it.hasNext() }) {
            for (iter in iterators) {
                if (out.size >= limit) break
                if (iter.hasNext()) out.add(iter.next())
            }
        }
        return out
    }
}
