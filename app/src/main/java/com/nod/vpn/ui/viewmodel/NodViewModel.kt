package com.nod.vpn.ui.viewmodel

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nod.vpn.NodApplication
import com.nod.vpn.R
import com.nod.vpn.background.NodWorkScheduler
import com.nod.vpn.core.diagnostics.PerformanceDiagnosticEngine
import com.nod.vpn.core.diagnostics.TunnelPerformanceReport
import com.nod.vpn.core.discovery.DiscoveryStatus
import com.nod.vpn.core.engine.BuildCoreCapabilities
import com.nod.vpn.core.engine.EngineCapabilityRegistry
import com.nod.vpn.core.engine.EngineRegistryEntry
import com.nod.vpn.core.engine.PreparationProgressState
import com.nod.vpn.core.intelligence.AUTO_COUNTRY_CODE
import com.nod.vpn.core.intelligence.CatalogSummary
import com.nod.vpn.core.intelligence.CountryOption
import com.nod.vpn.core.intelligence.EndpointIntelligence
import com.nod.vpn.data.diagnostics.DiagnosticProbe
import com.nod.vpn.data.diagnostics.DiagnosticReportBuilder
import com.nod.vpn.data.diagnostics.ReachabilityProbeItem
import com.nod.vpn.data.edge.EdgeScanProgress
import com.nod.vpn.data.model.ConnectionHistoryEntity
import com.nod.vpn.data.model.EdgeScanResultEntity
import com.nod.vpn.data.model.OperatorInfo
import com.nod.vpn.data.model.OperatorPreferenceEntity
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.SubscriptionEntity
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.data.model.VpnRuntimeState
import com.nod.vpn.data.network.BundleImportResult
import com.nod.vpn.data.network.OperatorDetector
import com.nod.vpn.data.network.SubscriptionFetcher
import com.nod.vpn.data.parser.ConfigParser
import com.nod.vpn.data.settings.AppLanguage
import com.nod.vpn.data.settings.AppThemeMode
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.data.settings.RoutingProfile
import com.nod.vpn.data.settings.WarpAccount
import com.nod.vpn.data.warp.WarpRegistrar
import com.nod.vpn.vpn.NodVpnService
import com.nod.vpn.vpn.VpnStateHolder
import com.nod.vpn.vpn.XrayCoreBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledAppItem(
    val packageName: String,
    val label: String
)

class NodViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as NodApplication
    private val container = app.container
    private val repository = container.repository
    private val settingsStore = container.settingsStore
    private val coreBridge = container.xrayCoreBridge
    private val edgeHunter = container.edgeHunter
    private val discoveryEngine = container.discoveryEngine

    val coreCapabilities: BuildCoreCapabilities = container.coreCapabilities
    val settings: StateFlow<NodSettings> = settingsStore.settings
    val discoveryStatus: StateFlow<DiscoveryStatus> = discoveryEngine.status

    val servers: StateFlow<List<ServerConfigEntity>> = repository.servers
        .map { EndpointIntelligence.rankCandidates(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val catalogSummary: StateFlow<CatalogSummary> = servers
        .map { EndpointIntelligence.summarizeCatalog(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CatalogSummary(0, 0, 0, 0, 0))

    val countryOptions: StateFlow<List<CountryOption>> = servers
        .map { EndpointIntelligence.groupCountries(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val subscriptions: StateFlow<List<SubscriptionEntity>> = repository.subscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val operatorPreferences: StateFlow<List<OperatorPreferenceEntity>> = repository.operatorPreferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val edgeResults: StateFlow<List<EdgeScanResultEntity>> = repository.edgeResults
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val connectionHistory: StateFlow<List<ConnectionHistoryEntity>> = repository.connectionHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val vpnState: StateFlow<VpnRuntimeState> = VpnStateHolder.state

    private val _warpAccount = MutableStateFlow(settingsStore.loadWarpAccount())
    val warpAccount: StateFlow<WarpAccount?> = _warpAccount.asStateFlow()

    val engineRegistry: StateFlow<List<EngineRegistryEntry>> = combine(
        _warpAccount,
        vpnState
    ) { warp, vpn ->
        EngineCapabilityRegistry.buildSnapshot(
            caps = coreCapabilities,
            hasWarpAccount = warp != null,
            activeEngineId = vpn.activeEngineId,
            isConnecting = vpn.phase == VpnPhase.CONNECTING || vpn.phase == VpnPhase.TESTING || vpn.phase == VpnPhase.SWITCHING,
            isConnected = vpn.phase == VpnPhase.CONNECTED
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        EngineCapabilityRegistry.buildSnapshot(coreCapabilities, false, null, false, false)
    )

    private val _currentOperator = MutableStateFlow(OperatorDetector.detectCurrent(application))
    val currentOperator: StateFlow<OperatorInfo> = _currentOperator.asStateFlow()

    private val _isTestingAll = MutableStateFlow(false)
    val isTestingAll: StateFlow<Boolean> = _isTestingAll.asStateFlow()

    private val _isRefreshingSubs = MutableStateFlow(false)
    val isRefreshingSubs: StateFlow<Boolean> = _isRefreshingSubs.asStateFlow()

    private val _isRegisteringWarp = MutableStateFlow(false)
    val isRegisteringWarp: StateFlow<Boolean> = _isRegisteringWarp.asStateFlow()

    private val _edgeScanProgress = MutableStateFlow<EdgeScanProgress?>(null)
    val edgeScanProgress: StateFlow<EdgeScanProgress?> = _edgeScanProgress.asStateFlow()

    private val _isScanningEdges = MutableStateFlow(false)
    val isScanningEdges: StateFlow<Boolean> = _isScanningEdges.asStateFlow()

    private val _diagnosticProbes = MutableStateFlow<List<ReachabilityProbeItem>>(emptyList())
    val diagnosticProbes: StateFlow<List<ReachabilityProbeItem>> = _diagnosticProbes.asStateFlow()

    private val _isProbingDiagnostics = MutableStateFlow(false)
    val isProbingDiagnostics: StateFlow<Boolean> = _isProbingDiagnostics.asStateFlow()

    val preparationProgress: StateFlow<PreparationProgressState> = container.preparationEngine.progress

    private val _tunnelPerformance = MutableStateFlow<TunnelPerformanceReport?>(null)
    val tunnelPerformance: StateFlow<TunnelPerformanceReport?> = _tunnelPerformance.asStateFlow()

    private val _isBenchmarkingPerformance = MutableStateFlow(false)
    val isBenchmarkingPerformance: StateFlow<Boolean> = _isBenchmarkingPerformance.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var edgeScanJob: Job? = null
    private var prepareJob: Job? = null

    fun refreshOperator() {
        _currentOperator.value = OperatorDetector.detectCurrent(app)
    }

    fun triggerDiscoveryNow() {
        if (_isRefreshingSubs.value) return
        viewModelScope.launch {
            _isRefreshingSubs.value = true
            val useTunnel = vpnState.value.phase == VpnPhase.CONNECTED
            discoveryEngine.runFullDiscovery(useLocalTunnelProxy = useTunnel, validateTopLimit = 12)
            _isRefreshingSubs.value = false
            val count = countryOptions.value.size
            if (count > 0) {
                emitMessage("$count کشور به‌روزرسانی شد")
            } else {
                emitMessage("دریافت لیست کشورها ناموفق بود؛ وضعیت شبکه را بررسی کنید")
            }
        }
    }

    fun silentRefreshLocationsIfEmpty() {
        if (_isRefreshingSubs.value || servers.value.isNotEmpty()) return
        viewModelScope.launch {
            _isRefreshingSubs.value = true
            runCatching {
                discoveryEngine.runFullDiscovery(useLocalTunnelProxy = false, validateTopLimit = 8)
            }
            _isRefreshingSubs.value = false
        }
    }

    /**
     * Workflow B: Manual server preparation ("آماده سازی سرور ها").
     * Runs sequentially across configured servers without starting a VPN tunnel
     * and without interrupting any active VPN connection.
     */
    fun prepareAllServers() {
        if (preparationProgress.value.isPreparing || prepareJob?.isActive == true) return
        prepareJob = viewModelScope.launch {
            if (repository.getAllServers().isEmpty()) {
                val useTunnel = vpnState.value.phase == VpnPhase.CONNECTED
                runCatching {
                    discoveryEngine.runFullDiscovery(useLocalTunnelProxy = useTunnel, validateTopLimit = 10)
                }
            }
            val result = container.preparationEngine.prepareServersSequentially(
                countryCodeFilter = null,
                perServerTimeoutMs = 3000L,
                maxCandidates = 40,
                reuseFreshReadyWithinMs = 0L
            )
            val summary = result.summaryCountersFa ?: result.errorSummary
            if (!summary.isNullOrBlank()) {
                emitMessage(summary)
            }
        }
    }

    fun prepareVpnIntent(): Intent? = VpnService.prepare(app)

    fun onConnectOrToggle(serverId: Long? = null) {
        val currentPhase = vpnState.value.phase
        if (currentPhase == VpnPhase.CONNECTED ||
            currentPhase == VpnPhase.UNSTABLE ||
            currentPhase == VpnPhase.TESTING ||
            currentPhase == VpnPhase.CONNECTING ||
            currentPhase == VpnPhase.SWITCHING
        ) {
            NodVpnService.sendDisconnect(app)
        } else {
            refreshOperator()
            NodVpnService.startConnect(app, serverId = serverId)
        }
    }

    fun startConnectAfterPermission(serverId: Long? = null) {
        refreshOperator()
        NodVpnService.startConnect(app, serverId = serverId)
    }

    fun selectCountry(countryCode: String) {
        val normalized = countryCode.trim().uppercase().ifBlank { AUTO_COUNTRY_CODE }
        val previous = settings.value.selectedCountryCode
        settingsStore.update { it.copy(selectedCountryCode = normalized) }
        VpnStateHolder.update { it.copy(selectedCountryCode = normalized) }
        val label = if (normalized == AUTO_COUNTRY_CODE) {
            "خودکار (سریع‌ترین)"
        } else {
            EndpointIntelligence.countryByCode(normalized)?.let { "${it.flag} ${it.nameFa}" } ?: normalized
        }
        val activePhase = vpnState.value.phase
        val isActive = activePhase == VpnPhase.CONNECTED ||
            activePhase == VpnPhase.UNSTABLE ||
            activePhase == VpnPhase.TESTING ||
            activePhase == VpnPhase.CONNECTING ||
            activePhase == VpnPhase.SWITCHING
        if (isActive && previous != normalized && VpnService.prepare(app) == null) {
            emitMessage("در حال تغییر مسیر به $label…")
            NodVpnService.startConnect(app, serverId = null)
        } else {
            emitMessage("کشور مقصد: $label")
        }
    }

    fun onVpnPermissionDenied() {
        emitMessage(app.getString(R.string.msg_vpn_permission_denied))
    }

    fun importFromClipboard() {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(app)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            emitMessage(app.getString(R.string.msg_clipboard_empty))
            return
        }
        importRawText(text)
    }

    fun importRawText(rawText: String, onComplete: ((Int) -> Unit)? = null) {
        viewModelScope.launch {
            val stats = ConfigParser.parseBatchWithStats(rawText)
            val added = repository.importFromText(rawText)
            when {
                added > 0 -> {
                    val extra = if (stats.rejectedInsecureTls > 0) " (${stats.rejectedInsecureTls} مورد ناامن رد شد)" else ""
                    emitMessage(app.getString(R.string.msg_imported_count, added) + extra)
                }
                stats.rejectedInsecureTls > 0 -> emitMessage("${stats.rejectedInsecureTls} کانفیگ به‌دلیل TLS ناامن رد شد")
                else -> emitMessage(app.getString(R.string.msg_no_valid_configs))
            }
            onComplete?.invoke(added)
        }
    }

    fun testAllServers() {
        if (_isTestingAll.value) return
        val currentList = servers.value.filter { it.isUsable }
        if (currentList.isEmpty()) {
            emitMessage(app.getString(R.string.home_empty_title))
            return
        }
        viewModelScope.launch {
            _isTestingAll.value = true
            try {
                coreBridge.measureBatchParallel(
                    configs = currentList,
                    maxParallel = if (settings.value.batteryAwareMode) 5 else XrayCoreBridge.MAX_PARALLEL_TESTS
                ) { result, _, _ ->
                    if (result.delayMs > 0L) repository.recordServerSuccess(result.server.id, result.delayMs)
                    else repository.recordServerFailure(result.server.id)
                }
            } catch (e: Exception) {
                emitMessage(app.getString(R.string.msg_core_error, e.localizedMessage ?: "error"))
            } finally {
                _isTestingAll.value = false
            }
        }
    }

    fun toggleServerPin(server: ServerConfigEntity) {
        viewModelScope.launch { repository.setServerPinned(server.id, !server.isPinned) }
    }

    fun toggleServerFavorite(server: ServerConfigEntity) {
        viewModelScope.launch { repository.setServerFavorite(server.id, !server.isFavorite) }
    }

    fun deleteServer(id: Long) {
        viewModelScope.launch { repository.deleteServer(id) }
    }

    fun addSource(name: String, url: String, mirrorGroup: String = "", onDone: (() -> Unit)? = null) {
        viewModelScope.launch {
            _isRefreshingSubs.value = true
            val useTunnel = vpnState.value.phase == VpnPhase.CONNECTED
            val result = repository.addOrUpdateSubscription(
                nameInput = name,
                urlInput = url,
                mirrorGroup = mirrorGroup,
                fetchNow = true,
                customMirrors = settings.value.customMirrors,
                useLocalTunnelProxy = useTunnel
            )
            _isRefreshingSubs.value = false
            when (result) {
                is SubscriptionFetcher.FetchResult.Success -> {
                    emitMessage(app.getString(R.string.msg_sub_updated, result.configs.size))
                    onDone?.invoke()
                }
                is SubscriptionFetcher.FetchResult.Error -> {
                    emitMessage(app.getString(R.string.msg_sub_fetch_failed, result.message))
                }
            }
        }
    }

    fun setSourceEnabled(id: Long, enabled: Boolean) {
        viewModelScope.launch { repository.setSubscriptionEnabled(id, enabled) }
    }

    fun refreshSource(id: Long) {
        viewModelScope.launch {
            _isRefreshingSubs.value = true
            val useTunnel = vpnState.value.phase == VpnPhase.CONNECTED
            val res = repository.refreshSubscription(
                subscriptionId = id,
                customMirrors = settings.value.customMirrors,
                useLocalTunnelProxy = useTunnel
            )
            _isRefreshingSubs.value = false
            when (res) {
                is SubscriptionFetcher.FetchResult.Success -> {
                    if (res.notModified) emitMessage("کش محلی به‌روز است (۳۰۴)")
                    else emitMessage(app.getString(R.string.msg_sub_updated, res.configs.size))
                }
                is SubscriptionFetcher.FetchResult.Error -> emitMessage(app.getString(R.string.msg_sub_fetch_failed, res.message))
            }
        }
    }

    fun refreshAllSources() = triggerDiscoveryNow()

    fun deleteSource(id: Long, deleteConfigs: Boolean) {
        viewModelScope.launch { repository.deleteSubscription(id, deleteConfigs) }
    }

    fun exportPeerBundleToClipboard() {
        viewModelScope.launch {
            val json = repository.exportPeerBundle()
            copyToClipboard("nod-bundle", json)
            emitMessage(app.getString(R.string.msg_bundle_copied))
        }
    }

    fun importPeerBundleFromClipboard() {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(app)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            emitMessage(app.getString(R.string.msg_clipboard_empty))
            return
        }
        viewModelScope.launch {
            when (val res = repository.importPeerBundle(text)) {
                is BundleImportResult.Success -> emitMessage("${res.configsAdded} کانفیگ و ${res.sourcesAdded} منبع وارد شد")
                is BundleImportResult.Error -> emitMessage(res.message)
            }
        }
    }

    fun registerWarpAccount() {
        if (_isRegisteringWarp.value) return
        viewModelScope.launch {
            _isRegisteringWarp.value = true
            when (val res = WarpRegistrar.registerFreeAccount()) {
                is WarpRegistrar.RegisterResult.Success -> {
                    settingsStore.saveWarpAccount(res.account)
                    _warpAccount.value = res.account
                    emitMessage("حساب WARP رایگان با کلید رمزنگاری‌شده ثبت شد")
                }
                is WarpRegistrar.RegisterResult.Error -> emitMessage(res.message)
            }
            _isRegisteringWarp.value = false
        }
    }

    fun clearWarpAccount() {
        settingsStore.clearWarpAccount()
        _warpAccount.value = null
        emitMessage("کلیدهای WARP حذف شد")
    }

    fun startEdgeScan(manualIp: String, sni: String, port: Int = 443) {
        edgeScanJob?.cancel()
        edgeScanJob = viewModelScope.launch {
            _isScanningEdges.value = true
            _edgeScanProgress.value = EdgeScanProgress(0, 1, 0, null)
            try {
                val operator = OperatorDetector.detectCurrent(app)
                val chosenSni = sni.trim().ifBlank {
                    edgeHunter.loadSniCandidates().snis.firstOrNull() ?: "speed.cloudflare.com"
                }
                val overrides = manualIp.split(",", " ", "\n").map { it.trim() }.filter { it.isNotBlank() }
                val results = edgeHunter.scanEdges(
                    operatorKey = operator.key,
                    sni = chosenSni,
                    port = port,
                    maxCandidates = 40,
                    manualOverrides = overrides,
                    onProgress = { _edgeScanProgress.value = it }
                )
                repository.saveEdgeScanResults(results)
                emitMessage("${results.size} آی‌پی لبه پاسخگو ذخیره شد")
            } finally {
                _isScanningEdges.value = false
            }
        }
    }

    fun cancelEdgeScan() {
        edgeScanJob?.cancel()
        _isScanningEdges.value = false
    }

    fun refreshNetworkSnapshot() {
        viewModelScope.launch {
            val snap = com.nod.vpn.core.network.NetworkIntelligenceEngine.assess(app, timeoutMs = 3000)
            VpnStateHolder.update { it.copy(networkSnapshot = snap) }
        }
    }

    fun runDiagnosticProbes() {
        if (_isProbingDiagnostics.value) return
        viewModelScope.launch {
            _isProbingDiagnostics.value = true
            val snap = com.nod.vpn.core.network.NetworkIntelligenceEngine.assess(app, timeoutMs = 3500)
            VpnStateHolder.update { it.copy(networkSnapshot = snap) }
            _diagnosticProbes.value = DiagnosticProbe.runAll()
            _isProbingDiagnostics.value = false
        }
    }

    fun runPerformanceBenchmark() {
        if (_isBenchmarkingPerformance.value) return
        if (vpnState.value.phase != VpnPhase.CONNECTED) {
            emitMessage("ابتدا به VPN متصل شوید تا سرعت واقعی داخل تونل سنجیده شود")
            return
        }
        viewModelScope.launch {
            _isBenchmarkingPerformance.value = true
            val report = runCatching {
                PerformanceDiagnosticEngine.benchmarkActiveTunnel(
                    includeThroughputTest = true,
                    timeoutMs = 6000
                )
            }.getOrNull()
            _tunnelPerformance.value = report
            _isBenchmarkingPerformance.value = false
            if (report == null) {
                emitMessage("تست سرعت داخل تونل با خطا مواجه شد")
            } else {
                val activeId = vpnState.value.activeServerId
                if (activeId != null) {
                    val existing = repository.getServerById(activeId)
                    repository.saveServerPreparationResult(
                        id = activeId,
                        state = com.nod.vpn.data.model.ServerReadinessState.READY,
                        preparedAt = System.currentTimeMillis(),
                        delayMs = vpnState.value.activeDelayMs ?: report.ttfbMs.coerceAtLeast(1L),
                        dnsLatencyMs = existing?.dnsLatencyMs,
                        tcpLatencyMs = existing?.tcpLatencyMs,
                        tlsLatencyMs = existing?.tlsLatencyMs,
                        ttfbMs = report.ttfbMs.takeIf { it > 0L } ?: vpnState.value.activeDelayMs,
                        downloadBps = report.downloadBps,
                        uploadBps = report.uploadBps,
                        packetLossPct = report.packetLossPct,
                        failureReason = null,
                        passed = report.ttfbMs > 0L
                    )
                }
            }
        }
    }

    fun copySanitizedDiagnosticReport() {
        val version = runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "1.0.0"
        }.getOrDefault("1.0.0")
        val report = DiagnosticReportBuilder.buildSanitizedReport(
            appVersion = version,
            capabilities = coreCapabilities,
            settings = settings.value,
            runtimeState = vpnState.value,
            serverCount = servers.value.size,
            enabledSourceCount = subscriptions.value.count { it.enabled }
        )
        copyToClipboard("nod-diagnostic", report)
        emitMessage(app.getString(R.string.msg_report_copied))
    }

    fun clearConnectionHistory() {
        viewModelScope.launch {
            repository.clearConnectionHistory()
            emitMessage("تاریخچه اتصال‌ها پاک شد")
        }
    }

    fun clearAllOperatorMemory() {
        viewModelScope.launch {
            repository.clearAllOperatorMemory()
            emitMessage("حافظه اپراتورها پاک شد")
        }
    }

    fun clearAllData() {
        viewModelScope.launch {
            NodVpnService.sendDisconnect(app)
            repository.clearAllData()
            settingsStore.clearAll()
            _warpAccount.value = null
            emitMessage(app.getString(R.string.msg_data_cleared))
        }
    }

    fun setThemeMode(mode: AppThemeMode) = settingsStore.update { it.copy(themeMode = mode) }
    fun setLanguage(lang: AppLanguage) = settingsStore.update { it.copy(language = lang) }
    fun setRoutingProfile(profile: RoutingProfile) = settingsStore.update { it.copy(routingProfile = profile) }
    fun setAutoConnectOnLaunch(enabled: Boolean) = settingsStore.update { it.copy(autoConnectOnLaunch = enabled) }
    fun setAutoServerSelection(enabled: Boolean) = settingsStore.update { it.copy(autoServerSelection = enabled) }
    fun setAutoEngineSelection(enabled: Boolean) = settingsStore.update { it.copy(autoEngineSelection = enabled) }
    fun setAutoSourceRefresh(enabled: Boolean) {
        settingsStore.update { it.copy(autoSourceRefresh = enabled) }
        if (enabled) NodWorkScheduler.schedulePeriodicSync(app, settings.value.batteryAwareMode)
        else NodWorkScheduler.cancelPeriodicSync(app)
    }
    fun setBatteryAwareMode(enabled: Boolean) {
        settingsStore.update { it.copy(batteryAwareMode = enabled) }
        if (settings.value.autoSourceRefresh) NodWorkScheduler.schedulePeriodicSync(app, enabled)
    }
    fun setConnectionTimeout(seconds: Int) = settingsStore.update { it.copy(connectionTimeoutSeconds = seconds.coerceIn(3, 15)) }
    fun setDnsServers(primary: String, secondary: String) = settingsStore.update {
        it.copy(
            primaryDns = primary.trim().ifBlank { "1.1.1.1" },
            secondaryDns = secondary.trim().ifBlank { "8.8.8.8" }
        )
    }
    fun setDataSaver(enabled: Boolean) = settingsStore.update { it.copy(dataSaver = enabled) }
    fun setBackgroundSearch(enabled: Boolean) = settingsStore.update { it.copy(backgroundFasterSearch = enabled) }
    fun setAutoReconnect(enabled: Boolean) = settingsStore.update { it.copy(autoReconnectOnNetworkSwitch = enabled) }
    fun setKillSwitchHint(enabled: Boolean) = settingsStore.update { it.copy(killSwitchEnabled = enabled) }
    fun toggleEngineEnabled(engineId: EngineId) = settingsStore.update { current ->
        val next = current.enabledEngines.toMutableSet()
        if (engineId in next && next.size > 1) next.remove(engineId) else next.add(engineId)
        current.copy(enabledEngines = next)
    }
    fun moveEngineUp(engineId: EngineId) = settingsStore.update { current ->
        val list = current.engineOrder.toMutableList()
        val idx = list.indexOf(engineId)
        if (idx > 0) {
            val tmp = list[idx - 1]
            list[idx - 1] = list[idx]
            list[idx] = tmp
        }
        current.copy(engineOrder = list)
    }
    fun updatePsiphonOverrides(ip: String, sni: String) = settingsStore.update {
        it.copy(psiphonManualCdnIp = ip.trim(), psiphonManualSni = sni.trim())
    }
    fun updateTorBridges(bridges: String) = settingsStore.update { it.copy(torCustomBridges = bridges.trim()) }
    fun updateWorkerEndpoint(endpoint: String) = settingsStore.update { it.copy(cfWorkerEndpoint = endpoint.trim()) }
    fun updateCustomMirrors(rawLines: String) = settingsStore.update {
        val mirrors = rawLines.lines().map { l -> l.trim() }.filter { l -> l.startsWith("https://") }
        it.copy(customMirrors = mirrors)
    }
    fun updateDnsTunnelSettings(optIn: Boolean, domain: String, resolver: String) = settingsStore.update {
        it.copy(
            enableDnsTunnelOptIn = optIn,
            dnsTunnelDomain = domain.trim(),
            dnsTunnelResolver = resolver.trim().ifBlank { "1.1.1.1" }
        )
    }
    fun toggleExcludedPackage(pkg: String) = settingsStore.update { current ->
        val next = current.excludedPackages.toMutableSet()
        if (pkg in next) next.remove(pkg) else next.add(pkg)
        current.copy(excludedPackages = next)
    }

    suspend fun loadInstalledUserApps(): List<InstalledAppItem> = withContext(Dispatchers.IO) {
        val pm = app.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .mapNotNull { ri ->
                    val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg == app.packageName) return@mapNotNull null
                    InstalledAppItem(packageName = pkg, label = ri.loadLabel(pm).toString())
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
        }.getOrDefault(emptyList())
    }

    fun copyToClipboard(label: String, text: String) {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun emitMessage(message: String) {
        _messages.tryEmit(message)
    }
}
