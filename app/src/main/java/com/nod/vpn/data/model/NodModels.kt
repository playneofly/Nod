package com.nod.vpn.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
enum class Protocol(val label: String, val scheme: String, val supportedByXrayCore: Boolean = true) {
    VLESS("VLESS", "vless", true),
    VMESS("VMess", "vmess", true),
    TROJAN("Trojan", "trojan", true),
    SHADOWSOCKS("SS", "ss", true),
    SOCKS5("SOCKS5", "socks5", true),
    HTTP("HTTP", "http", true),
    WIREGUARD("WireGuard", "wireguard", true),
    HYSTERIA2("Hysteria2", "hysteria2", false);

    companion object {
        fun fromScheme(scheme: String): Protocol? = when (scheme.lowercase()) {
            "vless" -> VLESS
            "vmess" -> VMESS
            "trojan" -> TROJAN
            "ss" -> SHADOWSOCKS
            "socks", "socks5" -> SOCKS5
            "http", "https" -> HTTP
            "wireguard", "wg" -> WIREGUARD
            "hysteria2", "hy2" -> HYSTERIA2
            else -> null
        }
    }
}

@Serializable
enum class ServerReadinessState(val labelFa: String) {
    READY("آماده اتصال"),
    PREPARING("در حال آماده سازی"),
    FAILED("بررسی ناموفق"),
    NEEDS_RECHECK("نیازمند بررسی مجدد")
}

@Entity(
    tableName = "server_configs",
    indices = [
        Index(value = ["rawUri"], unique = true),
        Index(value = ["subscriptionId"])
    ]
)
data class ServerConfigEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val protocol: String,
    val address: String,
    val port: Int,
    val rawUri: String,
    val subscriptionId: Long? = null,
    val lastDelayMs: Long? = null,
    val lastTestedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val successCount: Int = 0,
    val failCount: Int = 0,
    val isPinned: Boolean = false,
    val unsupportedReason: String? = null,
    val sourceId: String? = null,
    val transport: String = "tcp",
    val security: String = "none",
    val sni: String = "",
    val path: String = "",
    val chainTag: String? = null,
    val isFavorite: Boolean = false,
    val readinessState: String = ServerReadinessState.NEEDS_RECHECK.name,
    val lastPreparedAt: Long? = null,
    val dnsLatencyMs: Long? = null,
    val tcpLatencyMs: Long? = null,
    val tlsLatencyMs: Long? = null,
    val ttfbMs: Long? = null,
    val downloadBps: Long = 0L,
    val uploadBps: Long = 0L,
    val packetLossPct: Float = 0f,
    val lastFailureReason: String? = null
) {
    val protocolEnum: Protocol
        get() = Protocol.entries.firstOrNull { it.name == protocol } ?: Protocol.VLESS

    val isUsable: Boolean
        get() = unsupportedReason.isNullOrBlank()

    val readinessEnum: ServerReadinessState
        get() = ServerReadinessState.entries.firstOrNull { it.name == readinessState }
            ?: ServerReadinessState.NEEDS_RECHECK

    fun effectiveReadiness(nowMs: Long = System.currentTimeMillis(), ttlMs: Long = DEFAULT_READINESS_TTL_MS): ServerReadinessState {
        if (!isUsable) return ServerReadinessState.FAILED
        val current = readinessEnum
        if (current == ServerReadinessState.READY) {
            val preparedAt = lastPreparedAt ?: return ServerReadinessState.NEEDS_RECHECK
            if ((nowMs - preparedAt) > ttlMs) return ServerReadinessState.NEEDS_RECHECK
        }
        return current
    }

    companion object {
        const val DEFAULT_READINESS_TTL_MS = 30L * 60_000L
    }
}

@Entity(
    tableName = "subscriptions",
    indices = [Index(value = ["url"], unique = true)]
)
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val mirrorGroup: String = "",
    val enabled: Boolean = true,
    val isUserAdded: Boolean = true,
    val serverCount: Int = 0,
    val etag: String? = null,
    val lastModified: String? = null,
    val cacheKey: String? = null,
    val lastSuccessAt: Long? = null,
    val lastUpdatedAt: Long? = null,
    val lastError: String? = null,
    val failureCount: Int = 0,
    val successFetchCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "operator_preferences")
data class OperatorPreferenceEntity(
    @PrimaryKey val operatorKey: String,
    val operatorDisplayName: String,
    val serverId: Long,
    val serverName: String,
    val lastWorkedDelayMs: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "network_path_memory",
    primaryKeys = ["operatorKey", "tupleKey"]
)
data class NetworkPathMemoryEntity(
    val operatorKey: String,
    val tupleKey: String,
    val engineId: String,
    val serverId: Long? = null,
    val displayName: String,
    val delayMs: Long? = null,
    val successCount: Int = 0,
    val failCount: Int = 0,
    val lastSuccessAt: Long = 0L
)

@Entity(
    tableName = "edge_scan_results",
    primaryKeys = ["ip", "port", "operatorKey"]
)
data class EdgeScanResultEntity(
    val ip: String,
    val port: Int,
    val operatorKey: String,
    val handshakeMs: Long,
    val h2Reachable: Boolean,
    val sni: String,
    val scannedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "connection_history")
data class ConnectionHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val engineId: String,
    val serverName: String,
    val pathTag: String = "",
    val operatorDisplayName: String,
    val delayMs: Long? = null,
    val success: Boolean,
    val failureReason: String? = null,
    val durationSec: Long = 0L,
    val connectedAt: Long = System.currentTimeMillis()
)

data class OperatorInfo(
    val key: String,
    val displayName: String,
    val isWifi: Boolean
)

enum class VpnPhase {
    DISCONNECTED,
    TESTING,
    CONNECTING,
    CONNECTED,
    UNSTABLE,
    SWITCHING,
    ERROR
}

@Serializable
data class SpeedSample(
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long
)

data class VpnRuntimeState(
    val phase: VpnPhase = VpnPhase.DISCONNECTED,
    val statusText: String = "",
    val activeServerId: Long? = null,
    val activeServerName: String? = null,
    val activeProtocol: Protocol? = null,
    val activeEngineId: String? = null,
    val activePathTag: String? = null,
    val activeDelayMs: Long? = null,
    val connectedAtEpochMs: Long? = null,
    val rxBytesPerSec: Long = 0L,
    val txBytesPerSec: Long = 0L,
    val speedHistory: List<Long> = emptyList(),
    val testedCount: Int = 0,
    val totalToTest: Int = 0,
    val failoverCount: Int = 0,
    val torBootstrapPercent: Int = 0,
    val errorMessage: String? = null,
    val diagnosticCause: com.nod.vpn.core.diagnostics.DiagnosticCause = com.nod.vpn.core.diagnostics.DiagnosticCause.NONE,
    val diagnosticDetail: String? = null,
    val networkSnapshot: com.nod.vpn.core.network.NetworkSnapshot? = null,
    val coreVersion: String? = null,
    val operatorDisplayName: String = "",
    val selectedCountryCode: String = "AUTO",
    val exitIp: String? = null,
    val exitCountryCode: String? = null,
    val exitCountryNameFa: String? = null,
    val exitCountryFlag: String? = null,
    val pathsTimeline: List<com.nod.vpn.core.engine.PathTimelineEntry> = emptyList(),
    val matrixTelemetry: com.nod.vpn.core.engine.MatrixTelemetry = com.nod.vpn.core.engine.MatrixTelemetry(),
    val preparationProgressText: String? = null
)
