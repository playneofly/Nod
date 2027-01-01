package com.nod.vpn.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
enum class Protocol(val label: String, val scheme: String) {
    VLESS("VLESS", "vless"),
    VMESS("VMess", "vmess"),
    TROJAN("Trojan", "trojan"),
    SHADOWSOCKS("SS", "ss");

    companion object {
        fun fromScheme(scheme: String): Protocol? =
            entries.firstOrNull { it.scheme.equals(scheme, ignoreCase = true) }
    }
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
    val createdAt: Long = System.currentTimeMillis()
) {
    val protocolEnum: Protocol
        get() = Protocol.entries.firstOrNull { it.name == protocol } ?: Protocol.VLESS
}

@Entity(
    tableName = "subscriptions",
    indices = [Index(value = ["url"], unique = true)]
)
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val serverCount: Int = 0,
    val lastUpdatedAt: Long? = null,
    val lastError: String? = null,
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
    SWITCHING,
    ERROR
}

data class VpnRuntimeState(
    val phase: VpnPhase = VpnPhase.DISCONNECTED,
    val activeServerId: Long? = null,
    val activeServerName: String? = null,
    val activeProtocol: Protocol? = null,
    val activeDelayMs: Long? = null,
    val testedCount: Int = 0,
    val totalToTest: Int = 0,
    val failoverCount: Int = 0,
    val errorMessage: String? = null,
    val coreVersion: String? = null
)
