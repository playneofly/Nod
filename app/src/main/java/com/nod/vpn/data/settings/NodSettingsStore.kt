package com.nod.vpn.data.settings

import android.content.Context
import android.content.SharedPreferences
import com.nod.vpn.data.security.EncryptedLocalStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class AppThemeMode(val labelFa: String) {
    DARK("تاریک"),
    LIGHT("روشن"),
    SYSTEM("سیستم")
}

@Serializable
enum class AppLanguage(val labelFa: String) {
    FA("فارسی (RTL)"),
    EN("English")
}

@Serializable
enum class RoutingProfile(val labelFa: String) {
    IRAN_DIRECT("ایران مستقیم"),
    STEALTH("مخفی‌سازی"),
    SURVIVAL("بقا")
}

@Serializable
enum class EngineId(val labelFa: String, val shortTag: String) {
    XRAY("هسته Xray", "Direct"),
    WARP("Cloudflare WARP", "WARP"),
    PSIPHON("سایفون (Psiphon)", "Psiphon"),
    TOR("تور (Tor)", "Tor-Snowflake"),
    DNS_TUNNEL("تونل DNS (Opt-In)", "DNS-Tunnel")
}

@Serializable
data class NodSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val language: AppLanguage = AppLanguage.FA,
    val routingProfile: RoutingProfile = RoutingProfile.IRAN_DIRECT,
    val autoConnectOnLaunch: Boolean = false,
    val autoServerSelection: Boolean = true,
    val autoEngineSelection: Boolean = true,
    val autoSourceRefresh: Boolean = true,
    val autoReconnectOnNetworkSwitch: Boolean = true,
    val backgroundFasterSearch: Boolean = true,
    val batteryAwareMode: Boolean = true,
    val dataSaver: Boolean = false,
    val killSwitchEnabled: Boolean = false,
    val connectionTimeoutSeconds: Int = 6,
    val primaryDns: String = "1.1.1.1",
    val secondaryDns: String = "8.8.8.8",
    val maxParallelProbes: Int = 10,
    val enabledEngines: Set<EngineId> = setOf(EngineId.XRAY, EngineId.WARP, EngineId.PSIPHON, EngineId.TOR),
    val engineOrder: List<EngineId> = listOf(EngineId.XRAY, EngineId.WARP, EngineId.PSIPHON, EngineId.TOR, EngineId.DNS_TUNNEL),
    val excludedPackages: Set<String> = emptySet(),
    val customMirrors: List<String> = emptyList(),
    val cfWorkerEndpoint: String = "",
    val cfManualSni: String = "",
    val cfManualEdgeIp: String = "",
    val psiphonManualCdnIp: String = "",
    val psiphonManualSni: String = "",
    val torCustomBridges: String = "",
    val enableDnsTunnelOptIn: Boolean = false,
    val dnsTunnelDomain: String = "",
    val dnsTunnelResolver: String = "1.1.1.1",
    val selectedCountryCode: String = "AUTO",
    val sourcesSeeded: Boolean = false
)

@Serializable
data class WarpAccount(
    val deviceId: String,
    val token: String = "",
    val privateKey: String,
    val publicKey: String,
    val peerPublicKey: String,
    val addressV4: String,
    val addressV6: String,
    val endpoint: String,
    val reserved: List<Int> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis()
)

class NodSettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<NodSettings> = _settings.asStateFlow()

    private fun loadSettings(): NodSettings {
        val raw = prefs.getString(KEY_SETTINGS_JSON, null) ?: return NodSettings()
        return runCatching { json.decodeFromString(NodSettings.serializer(), raw) }
            .getOrDefault(NodSettings())
    }

    fun update(transform: (NodSettings) -> NodSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        prefs.edit().putString(KEY_SETTINGS_JSON, json.encodeToString(NodSettings.serializer(), updated)).apply()
    }

    fun saveWarpAccount(account: WarpAccount) {
        val encoded = EncryptedLocalStore.encryptToBase64(json.encodeToString(WarpAccount.serializer(), account))
        prefs.edit().putString(KEY_WARP_ACCOUNT_ENC, encoded).apply()
    }

    fun loadWarpAccount(): WarpAccount? {
        val enc = prefs.getString(KEY_WARP_ACCOUNT_ENC, null) ?: return null
        val decrypted = EncryptedLocalStore.decryptFromBase64(enc) ?: return null
        return runCatching { json.decodeFromString(WarpAccount.serializer(), decrypted) }.getOrNull()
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
