package com.nod.vpn.core.engine

import com.nod.vpn.data.settings.EngineId

enum class RegistryState(val labelFa: String) {
    CONNECTED("متصل"),
    CONNECTING("در حال اتصال"),
    READY("آماده"),
    INITIALIZED("مقداردهی‌شده"),
    INSTALLED("نصب‌شده"),
    SUPPORTED("پشتیبانی‌شده"),
    FAILED("ناموفق"),
    UNSUPPORTED("پشتیبانی‌نشده در هسته")
}

data class EngineRegistryEntry(
    val engineId: EngineId,
    val title: String,
    val installed: Boolean,
    val supported: Boolean,
    val initialized: Boolean,
    val state: RegistryState,
    val licenseNote: String,
    val reason: String? = null
)

/**
 * Honest Engine Capability Registry.
 * Never reports a green/READY status for a missing engine or SDK.
 */
object EngineCapabilityRegistry {

    fun buildSnapshot(
        caps: BuildCoreCapabilities,
        hasWarpAccount: Boolean,
        activeEngineId: String?,
        isConnecting: Boolean,
        isConnected: Boolean
    ): List<EngineRegistryEntry> = EngineId.entries.map { id ->
        val cap = caps.engineCapability(id)
        val isThisActive = activeEngineId == id.name
        val state = when {
            !cap.availableInBuild -> RegistryState.UNSUPPORTED
            isThisActive && isConnected -> RegistryState.CONNECTED
            isThisActive && isConnecting -> RegistryState.CONNECTING
            id == EngineId.WARP && !hasWarpAccount -> RegistryState.INSTALLED
            cap.availableInBuild -> RegistryState.READY
            else -> RegistryState.FAILED
        }
        val license = when (id) {
            EngineId.XRAY -> "MPL-2.0 • 2dust/AndroidLibXrayLite"
            EngineId.WARP -> "Official Cloudflare WARP WireGuard interface"
            EngineId.PSIPHON -> "GPL-3.0 • shirokhorshid/psiphon-tunnel-core"
            EngineId.TOR -> "BSD-3-Clause • Guardian Project tor-android + IPtProxy"
            EngineId.DNS_TUNNEL -> "dnstt / Slipstream (Opt-In)"
        }
        EngineRegistryEntry(
            engineId = id,
            title = id.labelFa,
            installed = cap.availableInBuild,
            supported = cap.availableInBuild,
            initialized = cap.availableInBuild && (id != EngineId.WARP || hasWarpAccount),
            state = state,
            licenseNote = license,
            reason = when {
                !cap.availableInBuild -> cap.unsupportedReason
                id == EngineId.WARP && !hasWarpAccount -> "نیازمند ثبت‌نام کلید دستگاه WARP"
                else -> null
            }
        )
    }
}
