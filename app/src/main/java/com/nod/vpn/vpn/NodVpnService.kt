package com.nod.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.net.VpnService
import android.os.BatteryManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.core.app.NotificationCompat
import com.nod.vpn.MainActivity
import com.nod.vpn.NodApplication
import com.nod.vpn.R
import com.nod.vpn.core.diagnostics.DiagnosticCause
import com.nod.vpn.core.diagnostics.DiagnosticEngine
import com.nod.vpn.core.diagnostics.DiagnosticFinding
import com.nod.vpn.core.diagnostics.PerformanceDiagnosticEngine
import com.nod.vpn.core.engine.AutoConnector
import com.nod.vpn.core.engine.CandidateStatus
import com.nod.vpn.core.engine.CandidateTuple
import com.nod.vpn.core.engine.ConnectionEngine
import com.nod.vpn.core.engine.ConnectivityVerifier
import com.nod.vpn.core.engine.DnsTunnelEngine
import com.nod.vpn.core.engine.ProbeFailureReason
import com.nod.vpn.core.engine.PsiphonEngine
import com.nod.vpn.core.engine.TorEngine
import com.nod.vpn.core.engine.WarpEngine
import com.nod.vpn.core.engine.XrayEngine
import com.nod.vpn.core.intelligence.AUTO_COUNTRY_CODE
import com.nod.vpn.core.intelligence.EndpointIntelligence
import com.nod.vpn.core.network.ExitIpChecker
import com.nod.vpn.core.network.NetworkEnvironment
import com.nod.vpn.core.network.NetworkIntelligenceEngine
import com.nod.vpn.core.network.NetworkSnapshot
import com.nod.vpn.core.network.SmartDnsManager
import com.nod.vpn.data.model.ConnectionHistoryEntity
import com.nod.vpn.data.model.OperatorInfo
import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerReadinessState
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.data.network.OperatorDetector
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.warp.WarpRegistrar
import com.nod.vpn.data.xray.XrayConfigBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class NodVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var connectJob: Job? = null
    private var healthJob: Job? = null
    private var speedJob: Job? = null
    private var backgroundOptimizeJob: Job? = null

    private var vpnInterface: ParcelFileDescriptor? = null
    private var activeEngine: ConnectionEngine? = null
    private var activeTuple: CandidateTuple? = null
    private var failoverCount: Int = 0
    private var manualDisconnect = false
    private var lastOperatorKey: String = ""
    @Volatile
    private var lastDiagnosticFinding: DiagnosticFinding? = null
    @Volatile
    private var lastNetworkSnapshot: NetworkSnapshot? = null

    private val container by lazy { (application as NodApplication).container }
    private val repository by lazy { container.repository }
    private val settingsStore by lazy { container.settingsStore }
    private val coreBridge by lazy { container.xrayCoreBridge }
    private val edgeHunter by lazy { container.edgeHunter }
    private val matrixGenerator by lazy { container.matrixGenerator }

    private val fragmentLookup by lazy {
        val map = edgeHunter.loadFragmentProfiles().associateBy { it.id }
        return@lazy { id: String -> map[id] }
    }

    private val engines: Map<EngineId, ConnectionEngine> by lazy {
        val caps = container.coreCapabilities
        mapOf(
            EngineId.XRAY to XrayEngine(
                coreBridge = coreBridge,
                capabilities = caps.engineCapability(EngineId.XRAY),
                serverLookup = { repository.getServerById(it) },
                fragmentLookup = fragmentLookup
            ),
            EngineId.WARP to WarpEngine(
                coreBridge = coreBridge,
                capabilities = caps.engineCapability(EngineId.WARP),
                accountProvider = { settingsStore.loadWarpAccount() },
                fragmentLookup = fragmentLookup
            ),
            EngineId.PSIPHON to PsiphonEngine(caps.engineCapability(EngineId.PSIPHON)),
            EngineId.TOR to TorEngine(caps.engineCapability(EngineId.TOR)),
            EngineId.DNS_TUNNEL to DnsTunnelEngine(caps.engineCapability(EngineId.DNS_TUNNEL))
        )
    }

    private val orchestrator by lazy {
        AutoConnector(
            engines = engines,
            onTimelineUpdate = { timeline ->
                VpnStateHolder.update { it.copy(pathsTimeline = timeline) }
            },
            onTelemetryUpdate = { telemetry ->
                VpnStateHolder.update { it.copy(matrixTelemetry = telemetry) }
            },
            speedMeasureFn = { probeResult ->
                measureCandidateThroughput(probeResult.tuple)
            }
        )
    }

    private suspend fun measureCandidateThroughput(tuple: CandidateTuple): Long {
        val settings = settingsStore.settings.value
        val dnsServers = SmartDnsManager.buildXrayDnsServers(settings.primaryDns, settings.secondaryDns)
        return when (tuple.engineId) {
            EngineId.XRAY -> {
                val srv = tuple.serverId?.let { repository.getServerById(it) } ?: return 0L
                val resolvedIp = if (tuple.overrideAddress.isNullOrBlank()) {
                    coreBridge.resolveHostIp(srv.address)?.takeIf { it != srv.address }
                } else {
                    tuple.overrideAddress
                }
                coreBridge.measureThroughputForConfigJson(
                    buildConfigForHttpPort = { httpPort ->
                        XrayConfigBuilder.buildFullConfig(
                            config = srv,
                            options = com.nod.vpn.data.xray.XrayBuildOptions(
                                routingProfile = settings.routingProfile,
                                fragmentProfile = tuple.fragmentProfileId?.let(fragmentLookup),
                                overrideAddress = resolvedIp,
                                overrideSni = tuple.sni.takeIf { it.isNotBlank() },
                                overrideFingerprint = tuple.fingerprint,
                                dnsServers = dnsServers,
                                localHttpPortOverride = httpPort,
                                includeSocksInbound = false
                            )
                        )
                    },
                    timeoutMs = 2600
                )
            }
            EngineId.WARP -> {
                val account = settingsStore.loadWarpAccount() ?: return 0L
                val rawHost = tuple.overrideAddress?.takeIf { it.isNotBlank() } ?: tuple.hostOrIp
                val resolved = coreBridge.resolveHostIp(rawHost) ?: rawHost
                val formatted = if (resolved.contains(":") && !resolved.startsWith("[")) "[$resolved]" else resolved
                val endpoint = if (rawHost.isNotBlank() && tuple.port in 1..65535) "$formatted:${tuple.port}" else account.endpoint
                coreBridge.measureThroughputForConfigJson(
                    buildConfigForHttpPort = { httpPort ->
                        XrayConfigBuilder.buildWarpConfig(
                            account = account,
                            routingProfile = settings.routingProfile,
                            endpointOverride = endpoint,
                            dnsServers = dnsServers,
                            localHttpPortOverride = httpPort,
                            includeSocksInbound = false
                        )
                    },
                    timeoutMs = 2600
                )
            }
            else -> 0L
        }
    }

    private var networkCallbackRegistered = false
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handleNetworkTransition()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            handleNetworkTransition()
        }

        override fun onLost(network: Network) {
            if (manualDisconnect) return
            serviceScope.launch {
                val snap = NetworkIntelligenceEngine.assess(this@NodVpnService, timeoutMs = 2500)
                lastNetworkSnapshot = snap
                VpnStateHolder.update { current ->
                    current.copy(
                        networkSnapshot = snap,
                        phase = if (activeTuple != null && !snap.hasActiveInterface) VpnPhase.UNSTABLE else current.phase,
                        statusText = if (activeTuple != null && !snap.hasActiveInterface) {
                            snap.environment.labelFa
                        } else {
                            current.statusText
                        }
                    )
                }
            }
        }
    }

    private fun handleNetworkTransition() {
        if (manualDisconnect) return
        val settings = settingsStore.settings.value
        if (!settings.autoReconnectOnNetworkSwitch) return
        val currentOp = OperatorDetector.detectCurrent(this@NodVpnService)
        if (lastOperatorKey.isNotEmpty() && currentOp.key != lastOperatorKey && activeTuple != null) {
            lastOperatorKey = currentOp.key
            connectJob?.cancel()
            healthJob?.cancel()
            connectJob = serviceScope.launch {
                VpnStateHolder.update {
                    it.copy(
                        phase = VpnPhase.SWITCHING,
                        statusText = getString(R.string.status_network_changed),
                        operatorDisplayName = currentOp.displayName
                    )
                }
                connectFlow(requestedServerId = null, excludedKeys = emptySet(), isSwitchAttempt = true)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerNetworkWatcher()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                manualDisconnect = true
                disconnectAndStop()
            }
            ACTION_CONNECT -> {
                manualDisconnect = false
                val requestedServerId = intent.getLongExtra(EXTRA_SERVER_ID, -1L).takeIf { it > 0 }
                startForegroundWithStatus(getString(R.string.notif_title_connecting), getString(R.string.status_searching_paths))
                connectJob?.cancel()
                healthJob?.cancel()
                speedJob?.cancel()
                backgroundOptimizeJob?.cancel()
                connectJob = serviceScope.launch {
                    connectFlow(requestedServerId = requestedServerId, excludedKeys = emptySet())
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        manualDisconnect = true
        disconnectAndStop()
        super.onRevoke()
    }

    override fun onDestroy() {
        unregisterNetworkWatcher()
        stopTunnelEngines()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun connectFlow(
        requestedServerId: Long?,
        excludedKeys: Set<String>,
        isSwitchAttempt: Boolean = false
    ) {
        val operator = OperatorDetector.detectCurrent(this)
        lastOperatorKey = operator.key
        val selectedCountry = settingsStore.settings.value.selectedCountryCode.ifBlank { AUTO_COUNTRY_CODE }
        // Step 1: Real Network Intelligence assessment (Wi-Fi/Mobile, DNS, Intranet vs Global)
        VpnStateHolder.update {
            it.copy(
                phase = if (isSwitchAttempt) VpnPhase.SWITCHING else VpnPhase.TESTING,
                statusText = getString(R.string.status_checking_network),
                operatorDisplayName = operator.displayName,
                selectedCountryCode = selectedCountry,
                exitIp = null,
                exitCountryCode = null,
                exitCountryNameFa = null,
                exitCountryFlag = null,
                errorMessage = null,
                diagnosticCause = DiagnosticCause.NONE,
                diagnosticDetail = null
            )
        }
        val netSnap = NetworkIntelligenceEngine.assess(this, timeoutMs = 3000)
        lastNetworkSnapshot = netSnap
        VpnStateHolder.update { it.copy(networkSnapshot = netSnap) }

        if (netSnap.environment == NetworkEnvironment.OFFLINE) {
            failAndStopWithDiagnosis(
                DiagnosticEngine.diagnoseFailure(
                    network = netSnap,
                    probeFailures = emptyList(),
                    hasUsableServers = false,
                    hasCoreAvailable = container.coreCapabilities.xrayAvailable && container.coreCapabilities.tun2SocksAvailable
                )
            )
            return
        }

        val settings = settingsStore.settings.value
        val targetCountry = settings.selectedCountryCode.trim().uppercase().ifBlank { AUTO_COUNTRY_CODE }
        var servers = repository.getAllServers()
        var warpAccount = settingsStore.loadWarpAccount()

        val countryHasNodes = targetCountry == AUTO_COUNTRY_CODE ||
            servers.any { it.isUsable && EndpointIntelligence.extractCountry(it.name)?.code == targetCountry }

        // Step 2: Benchmark DNS resolvers early so Xray routing uses the fastest responsive DNS
        runCatching {
            SmartDnsManager.benchmarkResolvers(
                primaryDns = settings.primaryDns,
                secondaryDns = settings.secondaryDns
            )
        }

        // Step 3: Silently refresh real relay pools if local cache is empty or lacks the chosen country
        if ((servers.isEmpty() || !countryHasNodes) && (netSnap.globalInternetReachable || netSnap.intranetReachable)) {
            VpnStateHolder.update { it.copy(statusText = "در حال به‌روزرسانی لیست کشورها…") }
            runCatching { container.discoveryEngine.runFullDiscovery(useLocalTunnelProxy = false, validateTopLimit = 20) }
            servers = repository.getAllServers()
        }

        // Step 4: In AUTO mode, silently provision a real free Cloudflare WARP account once (zero user setup)
        if (targetCountry == AUTO_COUNTRY_CODE && requestedServerId == null && warpAccount == null && netSnap.globalInternetReachable) {
            VpnStateHolder.update { it.copy(statusText = "در حال آماده‌سازی مسیر هوشمند…") }
            val reg = runCatching { WarpRegistrar.registerFreeAccount() }.getOrNull()
            if (reg is WarpRegistrar.RegisterResult.Success) {
                settingsStore.saveWarpAccount(reg.account)
                warpAccount = reg.account
            }
        }

        val memory = repository.getTopWorkingTuples(operator.key)
        val edges = repository.getBestEdgesForOperator(operator.key)
        val capsMap = engines.mapValues { it.value.capabilities }
        val coreReady = container.coreCapabilities.xrayAvailable && container.coreCapabilities.tun2SocksAvailable

        VpnStateHolder.update {
            it.copy(
                phase = if (isSwitchAttempt) VpnPhase.SWITCHING else VpnPhase.TESTING,
                statusText = if (isSwitchAttempt) getString(R.string.status_switching_path) else getString(R.string.status_searching_paths),
                operatorDisplayName = operator.displayName,
                networkSnapshot = netSnap,
                errorMessage = null
            )
        }

        val matrix = matrixGenerator.generateInitialMatrix(
            servers = servers,
            memory = memory,
            edges = edges,
            settings = settings,
            warpAccount = warpAccount,
            capabilities = capsMap,
            requestedServerId = requestedServerId,
            excludedKeys = excludedKeys,
            budgetCap = if (settings.dataSaver) 28 else 64
        )

        if (matrix.orderedInitial.isEmpty()) {
            if (targetCountry != AUTO_COUNTRY_CODE && requestedServerId == null) {
                val cInfo = EndpointIntelligence.countryByCode(targetCountry)
                val label = cInfo?.let { "${it.flag} ${it.nameFa}" } ?: targetCountry
                failAndStop(
                    "در حال حاضر مسیری برای $label در دسترس نیست. حالت «خودکار» را انتخاب کنید یا لحظه‌ای دیگر دوباره تلاش کنید."
                )
                return
            }
            val finding = DiagnosticEngine.diagnoseFailure(
                network = netSnap,
                probeFailures = emptyList(),
                hasUsableServers = servers.any { it.isUsable } || warpAccount != null,
                hasCoreAvailable = coreReady
            )
            failAndStopWithDiagnosis(finding)
            return
        }

        // Prepare available engines cleanly before racing
        engines.values.forEach { engine ->
            if (engine.id in settings.enabledEngines && engine.capabilities.availableInBuild) {
                engine.prepare(settings)
            }
        }

        val outcome = orchestrator.findFirstWorking(
            matrix = matrix,
            settings = settings,
            batteryPercent = readBatteryPercent(),
            maxRetries = if (settings.dataSaver) 0 else 1
        )

        val winner = outcome.winner
        if (winner == null) {
            val probeReasons = outcome.timeline.map { it.failureReason }.filter { it != ProbeFailureReason.NONE }
            val probeDetails = outcome.timeline.mapNotNull { it.failureDetail }.filter { it.isNotBlank() }
            val finding = DiagnosticEngine.diagnoseFailure(
                network = netSnap,
                probeFailures = probeReasons,
                hasUsableServers = servers.any { it.isUsable } || warpAccount != null,
                hasCoreAvailable = coreReady,
                probeDetails = probeDetails
            )
            failAndStopWithDiagnosis(finding)
            return
        }

        if (manualDisconnect) return

        val started = startTunnelWithTuple(
            tuple = winner.tuple,
            measuredDelayMs = winner.delayMs,
            operator = operator
        )
        if (!started) {
            val nextExcluded = excludedKeys + winner.tuple.canonicalKey
            if (nextExcluded.size < matrix.orderedInitial.size && !manualDisconnect) {
                connectFlow(requestedServerId = null, excludedKeys = nextExcluded, isSwitchAttempt = true)
            } else {
                val probeReasons = outcome.timeline.map { it.failureReason }.filter { it != ProbeFailureReason.NONE }
                val probeDetails = outcome.timeline.mapNotNull { it.failureDetail }.filter { it.isNotBlank() }
                val finding = lastDiagnosticFinding ?: DiagnosticEngine.diagnoseFailure(
                    network = netSnap,
                    probeFailures = probeReasons,
                    hasUsableServers = servers.any { it.isUsable } || warpAccount != null,
                    hasCoreAvailable = coreReady,
                    probeDetails = probeDetails
                )
                failAndStopWithDiagnosis(finding)
            }
        }
    }

    private suspend fun startTunnelWithTuple(
        tuple: CandidateTuple,
        measuredDelayMs: Long,
        operator: OperatorInfo
    ): Boolean {
        val engine = engines[tuple.engineId] ?: return false
        val settings = settingsStore.settings.value

        VpnStateHolder.update {
            it.copy(
                phase = VpnPhase.CONNECTING,
                statusText = getString(R.string.status_verifying_tunnel),
                activeServerId = tuple.serverId,
                activeServerName = tuple.displayName,
                activeProtocol = Protocol.entries.firstOrNull { p -> p.name == tuple.protocol },
                activeEngineId = tuple.engineId.name,
                activePathTag = tuple.pathTag.labelFa,
                activeDelayMs = measuredDelayMs,
                errorMessage = null
            )
        }

        return try {
            stopTunnelEnginesSuspend()

            val builder = Builder()
                .setSession(tuple.displayName.take(40))
                .setMtu(Tun2SocksBridge.TUN_MTU)
                .addAddress(Tun2SocksBridge.TUN_IPV4, 30)
                .addAddress(Tun2SocksBridge.TUN_IPV6, 126)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .addDnsServer(settings.primaryDns.ifBlank { "1.1.1.1" })
                .addDnsServer(settings.secondaryDns.ifBlank { "8.8.8.8" })

            // Disallow Nod itself plus any user-excluded apps (per-app tunneling)
            runCatching { builder.addDisallowedApplication(packageName) }
            settings.excludedPackages.forEach { pkg ->
                if (pkg.isNotBlank()) runCatching { builder.addDisallowedApplication(pkg) }
            }

            val pfd = builder.establish() ?: run {
                lastDiagnosticFinding = DiagnosticFinding(DiagnosticCause.TUN_ERROR, "VpnService.Builder.establish() returned null")
                error("VPN interface returned null")
            }
            vpnInterface = pfd

            val engineStarted = engine.start(tuple, settings)
            if (!engineStarted) {
                lastDiagnosticFinding = DiagnosticFinding(DiagnosticCause.ROUTE_ERROR, "Engine failed to start")
                error("Engine failed to start")
            }

            // Wait for local proxy port readiness before starting tun2socks & HTTP 204 verification
            val socksReady = ConnectivityVerifier.waitForLocalPort(
                port = engine.capabilities.localSocksPort,
                maxWaitMs = 2400L
            )
            val httpPort = engine.capabilities.localHttpPort
            val httpReady = httpPort == null || ConnectivityVerifier.waitForLocalPort(
                port = httpPort,
                maxWaitMs = 1500L
            )
            if (!socksReady || !httpReady) {
                lastDiagnosticFinding = DiagnosticFinding(
                    DiagnosticCause.CORE_PORT_CONFLICT,
                    "Local port not ready (socks=$socksReady, http=$httpReady)"
                )
                stopTunnelEnginesSuspend()
                return false
            }

            Tun2SocksBridge.start(
                context = this,
                tunFd = pfd.fd,
                socksHost = XrayConfigBuilder.LOCAL_SOCKS_HOST,
                socksPort = engine.capabilities.localSocksPort
            )

            // HARD RULE: Only enter CONNECTED after real HTTP 204 / valid empty 200 verification through the active tunnel!
            val verifyTimeoutMs = settings.connectionTimeoutSeconds.coerceIn(3, 15) * 1000
            val verifyResult = if (httpPort != null) {
                ConnectivityVerifier.verifyThroughLocalProxy(
                    proxyType = java.net.Proxy.Type.HTTP,
                    port = httpPort,
                    timeoutMs = verifyTimeoutMs,
                    startupRetries = 1
                )
            } else {
                val coreDelay = engine.checkActiveHealth(verifyTimeoutMs.toLong())
                com.nod.vpn.core.engine.Http204CheckResult(
                    passed = coreDelay > 0L,
                    delayMs = coreDelay,
                    diagnosticCause = if (coreDelay > 0L) DiagnosticCause.NONE else DiagnosticCause.DESTINATION_UNREACHABLE
                )
            }

            if (!verifyResult.passed) {
                lastDiagnosticFinding = DiagnosticFinding(
                    cause = verifyResult.diagnosticCause.takeIf { it != DiagnosticCause.NONE }
                        ?: DiagnosticEngine.fromProbeFailure(verifyResult.failureReason),
                    detail = verifyResult.detail
                )
                stopTunnelEnginesSuspend()
                tuple.serverId?.let { repository.recordServerFailure(it) }
                repository.recordTupleFailure(operator.key, tuple.canonicalKey, tuple.engineId.name, tuple.displayName)
                runCatching {
                    repository.recordConnectionHistory(
                        ConnectionHistoryEntity(
                            engineId = tuple.engineId.name,
                            serverName = tuple.displayName,
                            pathTag = tuple.pathTag.labelFa,
                            operatorDisplayName = operator.displayName,
                            delayMs = null,
                            success = false,
                            failureReason = "${lastDiagnosticFinding?.cause?.labelFa ?: "خطا"} (${verifyResult.detail})"
                        )
                    )
                }
                return false
            }

            lastDiagnosticFinding = null
            val finalDelay = verifyResult.delayMs.takeIf { it > 0L } ?: measuredDelayMs
            activeEngine = engine
            activeTuple = tuple

            // Persist working tuple for this operator/network
            repository.rememberWorkingTuple(
                operatorKey = operator.key,
                tupleKey = tuple.canonicalKey,
                engineId = tuple.engineId.name,
                serverId = tuple.serverId,
                displayName = tuple.displayName,
                delayMs = finalDelay
            )
            tuple.serverId?.let { id ->
                repository.recordServerSuccess(id, finalDelay)
                repository.getServerById(id)?.let { srv ->
                    repository.rememberWorkingServer(operator, srv, finalDelay)
                }
            }
            runCatching {
                repository.recordConnectionHistory(
                    ConnectionHistoryEntity(
                        engineId = tuple.engineId.name,
                        serverName = tuple.displayName,
                        pathTag = tuple.pathTag.labelFa,
                        operatorDisplayName = operator.displayName,
                        delayMs = finalDelay,
                        success = true
                    )
                )
            }

            val connectedNow = System.currentTimeMillis()
            VpnStateHolder.update { current ->
                current.copy(
                    phase = VpnPhase.CONNECTED,
                    statusText = getString(R.string.status_connected_calm),
                    activeServerId = tuple.serverId,
                    activeServerName = tuple.displayName,
                    activeProtocol = Protocol.entries.firstOrNull { p -> p.name == tuple.protocol },
                    activeEngineId = tuple.engineId.name,
                    activePathTag = tuple.pathTag.labelFa,
                    activeDelayMs = finalDelay,
                    connectedAtEpochMs = connectedNow,
                    failoverCount = failoverCount,
                    errorMessage = null,
                    coreVersion = container.coreCapabilities.xrayVersion
                )
            }

            updateNotification(
                title = getString(R.string.notif_title_connected),
                text = "${tuple.displayName} • $finalDelay ms"
            )
            // Verify real exit IP and exit country strictly through the active tunnel proxy
            serviceScope.launch {
                val exitInfo = if (httpPort != null) {
                    ExitIpChecker.fetchThroughLocalProxy(
                        proxyType = java.net.Proxy.Type.HTTP,
                        host = XrayConfigBuilder.LOCAL_SOCKS_HOST,
                        port = httpPort,
                        timeoutMs = 5500
                    )
                } else {
                    ExitIpChecker.fetchThroughLocalProxy(
                        proxyType = java.net.Proxy.Type.SOCKS,
                        host = XrayConfigBuilder.LOCAL_SOCKS_HOST,
                        port = engine.capabilities.localSocksPort,
                        timeoutMs = 5500
                    )
                }
                if (exitInfo != null && !manualDisconnect && activeTuple?.canonicalKey == tuple.canonicalKey) {
                    VpnStateHolder.update { cur ->
                        cur.copy(
                            exitIp = exitInfo.ip,
                            exitCountryCode = exitInfo.countryCode,
                            exitCountryNameFa = exitInfo.countryNameFa,
                            exitCountryFlag = exitInfo.countryFlag
                        )
                    }
                    updateNotification(
                        title = "${exitInfo.countryFlag} ${exitInfo.countryNameFa} • ${getString(R.string.notif_title_connected)}",
                        text = "${exitInfo.ip} • $finalDelay ms"
                    )
                }
            }

            // Record one-shot real tunnel TTFB & throughput telemetry into Room for future ranking
            if (!settings.dataSaver && tuple.serverId != null) {
                serviceScope.launch {
                    delay(2000L)
                    if (manualDisconnect || activeTuple?.canonicalKey != tuple.canonicalKey) return@launch
                    val report = runCatching {
                        PerformanceDiagnosticEngine.benchmarkActiveTunnel(
                            proxyType = if (httpPort != null) java.net.Proxy.Type.HTTP else java.net.Proxy.Type.SOCKS,
                            proxyPort = httpPort ?: engine.capabilities.localSocksPort,
                            includeThroughputTest = true,
                            timeoutMs = 5500
                        )
                    }.getOrNull() ?: return@launch
                    if (manualDisconnect || activeTuple?.canonicalKey != tuple.canonicalKey) return@launch
                    val existing = repository.getServerById(tuple.serverId)
                    repository.saveServerPreparationResult(
                        id = tuple.serverId,
                        state = ServerReadinessState.READY,
                        preparedAt = System.currentTimeMillis(),
                        delayMs = finalDelay,
                        dnsLatencyMs = existing?.dnsLatencyMs,
                        tcpLatencyMs = existing?.tcpLatencyMs,
                        tlsLatencyMs = existing?.tlsLatencyMs,
                        ttfbMs = report.ttfbMs.takeIf { it > 0L } ?: finalDelay,
                        downloadBps = report.downloadBps,
                        uploadBps = report.uploadBps,
                        packetLossPct = report.packetLossPct,
                        failureReason = null,
                        passed = true
                    )
                }
            }

            startSpeedMonitor()
            startHealthMonitor(tuple, operator)
            if (settings.backgroundFasterSearch && !settings.dataSaver) {
                startBackgroundTier2Search(tuple, operator)
            }
            true
        } catch (e: Exception) {
            if (lastDiagnosticFinding == null) {
                lastDiagnosticFinding = DiagnosticFinding(DiagnosticCause.ROUTE_ERROR, e.javaClass.simpleName)
            }
            stopTunnelEnginesSuspend()
            tuple.serverId?.let { repository.recordServerFailure(it) }
            false
        }
    }

    private fun startSpeedMonitor() {
        speedJob?.cancel()
        speedJob = serviceScope.launch {
            val uid = Process.myUid()
            var prevRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
            var prevTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
            while (isActive && !manualDisconnect) {
                delay(1000L)
                val nowRx = TrafficStats.getUidRxBytes(uid).coerceAtLeast(0L)
                val nowTx = TrafficStats.getUidTxBytes(uid).coerceAtLeast(0L)
                val rxRate = (nowRx - prevRx).coerceAtLeast(0L)
                val txRate = (nowTx - prevTx).coerceAtLeast(0L)
                prevRx = nowRx
                prevTx = nowTx
                val totalSample = rxRate + txRate
                VpnStateHolder.update { current ->
                    val nextHistory = (current.speedHistory + totalSample).takeLast(24)
                    current.copy(
                        rxBytesPerSec = rxRate,
                        txBytesPerSec = txRate,
                        speedHistory = nextHistory
                    )
                }
            }
        }
    }

    private fun startHealthMonitor(monitoredTuple: CandidateTuple, operator: OperatorInfo) {
        healthJob?.cancel()
        healthJob = serviceScope.launch {
            var consecutiveFailures = 0
            while (isActive && !manualDisconnect) {
                delay(HEALTH_CHECK_INTERVAL_MS)
                val engine = activeEngine ?: break
                val delayMs = engine.checkActiveHealth(6000L)

                if (delayMs > 0L) {
                    consecutiveFailures = 0
                    monitoredTuple.serverId?.let { repository.updateServerDelay(it, delayMs) }
                    VpnStateHolder.update {
                        it.copy(
                            phase = VpnPhase.CONNECTED,
                            statusText = getString(R.string.status_connected_calm),
                            activeDelayMs = delayMs,
                            diagnosticCause = DiagnosticCause.NONE,
                            diagnosticDetail = null
                        )
                    }
                    updateNotification(
                        title = getString(R.string.notif_title_connected),
                        text = "${monitoredTuple.displayName} • $delayMs ms"
                    )
                } else {
                    consecutiveFailures++
                    monitoredTuple.serverId?.let { repository.recordServerFailure(it) }
                    if (consecutiveFailures == 1) {
                        VpnStateHolder.update {
                            it.copy(
                                phase = VpnPhase.UNSTABLE,
                                statusText = getString(R.string.status_unstable)
                            )
                        }
                    } else if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                        failoverCount++
                        VpnStateHolder.update {
                            it.copy(
                                phase = VpnPhase.SWITCHING,
                                statusText = getString(R.string.status_switching_path),
                                failoverCount = failoverCount
                            )
                        }
                        updateNotification(getString(R.string.notif_title_switching), null)
                        connectFlow(
                            requestedServerId = null,
                            excludedKeys = setOf(monitoredTuple.canonicalKey),
                            isSwitchAttempt = true
                        )
                        return@launch
                    }
                }
            }
        }
    }

    private fun startBackgroundTier2Search(currentWinner: CandidateTuple, operator: OperatorInfo) {
        backgroundOptimizeJob?.cancel()
        backgroundOptimizeJob = serviceScope.launch {
            delay(25_000L)
            if (manualDisconnect || activeTuple?.canonicalKey != currentWinner.canonicalKey) return@launch
            if (readBatteryPercent() <= 20) return@launch

            val sniCfg = edgeHunter.loadSniCandidates()
            val edges = repository.getBestEdgesForOperator(operator.key)
            val mutations = matrixGenerator.generateTier2Mutations(
                winner = currentWinner,
                sniCandidates = sniCfg.snis,
                fingerprints = sniCfg.fingerprints,
                fragmentIds = sniCfg.fragmentProfiles.map { it.id },
                edges = edges,
                excludedKeys = setOf(currentWinner.canonicalKey),
                limit = 6
            )
            if (mutations.isEmpty()) return@launch
            val engine = engines[currentWinner.engineId] ?: return@launch
            val settings = settingsStore.settings.value
            for (mut in mutations) {
                if (manualDisconnect || activeTuple?.canonicalKey != currentWinner.canonicalKey) return@launch
                val res = engine.probe(mut, settings, timeoutMs = 4500L)
                if (res.success && res.delayMs > 0L) {
                    val existing = VpnStateHolder.state.value.pathsTimeline.filterNot { it.tupleKey == mut.canonicalKey }
                    val updated = existing + com.nod.vpn.core.engine.PathTimelineEntry(
                        tupleKey = mut.canonicalKey,
                        displayName = mut.displayName,
                        engineId = mut.engineId,
                        pathTag = mut.pathTag,
                        tier = mut.tier,
                        status = CandidateStatus.SUCCESS,
                        delayMs = res.delayMs
                    )
                    VpnStateHolder.update { it.copy(pathsTimeline = updated.take(40)) }
                    repository.rememberWorkingTuple(
                        operatorKey = operator.key,
                        tupleKey = mut.canonicalKey,
                        engineId = mut.engineId.name,
                        serverId = mut.serverId,
                        displayName = mut.displayName,
                        delayMs = res.delayMs
                    )
                }
            }
        }
    }

    private suspend fun stopTunnelEnginesSuspend() {
        Tun2SocksBridge.stop()
        val prev = activeEngine
        activeEngine = null
        activeTuple = null
        val socksPort = prev?.capabilities?.localSocksPort ?: XrayConfigBuilder.LOCAL_SOCKS_PORT
        val httpPort = prev?.capabilities?.localHttpPort ?: XrayConfigBuilder.LOCAL_HTTP_PORT
        runCatching { prev?.stop() }
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        // Wait briefly so the next candidate doesn't hit a local port collision
        ConnectivityVerifier.waitForPortReleased(port = socksPort, maxWaitMs = 500L)
        ConnectivityVerifier.waitForPortReleased(port = httpPort, maxWaitMs = 300L)
    }

    private fun stopTunnelEngines() {
        Tun2SocksBridge.stop()
        val prev = activeEngine
        activeEngine = null
        activeTuple = null
        if (prev != null) {
            serviceScope.launch { runCatching { prev.stop() } }
        }
        runCatching { vpnInterface?.close() }
        vpnInterface = null
    }

    private fun failAndStopWithDiagnosis(finding: DiagnosticFinding) {
        stopTunnelEngines()
        lastDiagnosticFinding = finding
        val statusMsg = finding.cause.labelFa.ifBlank { getString(R.string.msg_no_working_server) }
        VpnStateHolder.update {
            it.copy(
                phase = VpnPhase.ERROR,
                statusText = statusMsg,
                errorMessage = "${finding.cause.labelFa} — ${finding.cause.recommendationFa}",
                diagnosticCause = finding.cause,
                diagnosticDetail = finding.detail,
                networkSnapshot = lastNetworkSnapshot
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun failAndStop(message: String) {
        stopTunnelEngines()
        VpnStateHolder.update {
            it.copy(
                phase = VpnPhase.ERROR,
                statusText = message,
                errorMessage = message
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun disconnectAndStop() {
        connectJob?.cancel()
        healthJob?.cancel()
        speedJob?.cancel()
        backgroundOptimizeJob?.cancel()
        stopTunnelEngines()
        failoverCount = 0
        VpnStateHolder.reset()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun readBatteryPercent(): Int = runCatching {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return@runCatching 100
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level >= 0 && scale > 0) (level * 100) / scale else 100
    }.getOrDefault(100)

    private fun registerNetworkWatcher() {
        if (networkCallbackRegistered) return
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun unregisterNetworkWatcher() {
        if (!networkCallbackRegistered) return
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            cm.unregisterNetworkCallback(networkCallback)
            networkCallbackRegistered = false
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String?): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, NodVpnService::class.java).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nod_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notif_action_disconnect), disconnectIntent)
            .build()
    }

    private fun startForegroundWithStatus(title: String, text: String?) {
        val notification = buildNotification(title, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, text: String?) {
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(title, text))
    }

    companion object {
        const val ACTION_CONNECT = "com.nod.vpn.action.CONNECT"
        const val ACTION_DISCONNECT = "com.nod.vpn.action.DISCONNECT"
        const val EXTRA_SERVER_ID = "extra_server_id"

        private const val NOTIFICATION_CHANNEL_ID = "nod_vpn_status"
        private const val NOTIFICATION_ID = 1001
        private const val HEALTH_CHECK_INTERVAL_MS = 25_000L
        private const val MAX_CONSECUTIVE_FAILURES = 2

        fun startConnect(context: Context, serverId: Long? = null) {
            val intent = Intent(context, NodVpnService::class.java).apply {
                action = ACTION_CONNECT
                if (serverId != null) putExtra(EXTRA_SERVER_ID, serverId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun sendDisconnect(context: Context) {
            val intent = Intent(context, NodVpnService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            context.startService(intent)
        }
    }
}
