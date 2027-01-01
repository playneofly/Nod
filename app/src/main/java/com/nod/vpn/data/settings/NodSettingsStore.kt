package com.nod.vpn.data.settings

import android.content.Context
import android.content.SharedPreferences
import com.nod.vpn.data.security.EncryptedLocalStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class AppThemeMode {
    DARK,
    LIGHT,
    SYSTEM
}

@Serializable
enum class RoutingProfile {
    IRAN_DIRECT,
    STEALTH,
    SURVIVAL
}

@Serializable
enum class EngineId(val displayName: String, val shortTag: String) {
    XRAY("Xray-core", "Direct"),
    WARP("Cloudflare WARP", "WARP"),
    PSIPHON("Psiphon", "Psiphon"),
    TOR("Tor", "Tor-Snowflake"),
    DNSTT("DNS Tunnel (Opt-In)", "DNS-Tunnel")
}

@Serializable
data class NodSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val routingProfile: RoutingProfile = RoutingProfile.IRAN_DIRECT,
    val killSwitchEnabled: Boolean = false,
    val dataSaverEnabled: Boolean = false,
    val backgroundFasterSearch: Boolean = false,
    val autoReconnectOnNetworkSwitch: Boolean = true,
    val maxParallelProbes: Int = 10,
    val enabledEngines: List<EngineId> = listOf(EngineId.XRAY, EngineId.WARP, EngineId.PSIPHON, EngineId.TOR),
    val engineOrder: List<EngineId> = listOf(EngineId.XRAY, EngineId.WARP, EngineId.PSIPHON, EngineId.TOR, EngineId.DNSTT),
    val excludedPackages: Set<String> = emptySet(),
    val userMirrors: List<String> = emptyList(),
    val cfWorkerEndpoint: String = "",
    val cfManualSni: String = "",
    val cfManualEdgeIp: String = "",
    val psiphonManualIp: String = "",
    val psiphonManualSni: String = "",
    val torCustomBridges: String = "",
    val dnsttOptInEnabled: Boolean = false,
    val dnsttDomain: String = "",
    val dnsttResolver: String = "",
    val sourcesSeeded: Boolean = false
)

@Serializable
data class WarpAccount(
    val deviceId: String,
    val privateKeyBase64: String,
    val publicKeyBase64: String,
    val peerPublicKeyBase64: String,
    val clientIpv4: String,
    val clientIpv6: String,
    val endpointHost: String,
    val endpointPort: Int,
    val clientIdReserved: String = "",
    val accessToken: String = ""
)

class NodSettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<NodSettings> = _settings.asStateFlow()

    private fun loadSettings(): NodSettings {
        val raw = prefs.getString(KEY_SETTINGS_JSON, null) ?: return NodSettings()
        return runCatching { json.decodeFromString<NodSettings>(raw) }.getOrDefault(NodSettings())
    }

    fun update(transform: (NodSettings) -> NodSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        prefs.edit().putString(KEY_SETTINGS_JSON, json.encodeToString(updated)).apply()
    }

    fun saveWarpAccount(account: WarpAccount) {
        val encoded = EncryptedLocalStore.encryptToBase64(json.encodeToString(account))
        prefs.edit().putString(KEY_WARP_ACCOUNT_ENC, encoded).apply()
    }

    fun loadWarpAccount(): WarpAccount? {
        val enc = prefs.getString(KEY_WARP_ACCOUNT_ENC, null) ?: return null
        val decrypted = EncryptedLocalStore.decryptFromBase64(enc) ?: return null
        return runCatching { json.decodeFromString<WarpAccount>(decrypted) }.getOrNull()
    }

    fun clearWarpAccount() {
        prefs.edit().remove(KEY_WARP_ACCOUNT_ENC).apply()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
        _settings.value = NodSettings()
    }

    companion object {
        private const val PREFS_NAME = "nod_private_settings"
        private const val KEY_SETTINGS_JSON = "settings_json"
        private const val KEY_WARP_ACCOUNT_ENC = "warp_account_enc"
    }
}
