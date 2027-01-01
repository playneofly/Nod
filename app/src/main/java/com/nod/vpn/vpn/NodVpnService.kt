package com.nod.vpn.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.nod.vpn.MainActivity
import com.nod.vpn.NodApplication
import com.nod.vpn.R
import com.nod.vpn.data.model.OperatorInfo
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.data.network.OperatorDetector
import com.nod.vpn.data.xray.XrayConfigBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController

class NodVpnService : VpnService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var connectJob: Job? = null
    private var healthJob: Job? = null

    private var vpnInterface: ParcelFileDescriptor? = null
    private var coreController: CoreController? = null
    private var activeServer: ServerConfigEntity? = null
    private var failoverCount: Int = 0
    private var manualDisconnect = false

    private val repository by lazy { (application as NodApplication).container.repository }
    private val coreBridge by lazy { (application as NodApplication).container.xrayCoreBridge }

    private val coreCallback = object : CoreCallbackHandler {
        override fun startup(): Long = 0L
        override fun shutdown(): Long = 0L
        override fun onEmitStatus(code: Long, message: String?): Long = 0L
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        coreController = coreBridge.newController(coreCallback)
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
                startForegroundWithStatus(getString(R.string.notif_title_connecting), null)
                connectJob?.cancel()
                healthJob?.cancel()
                connectJob = serviceScope.launch {
                    connectFlow(requestedServerId = requestedServerId, excludedIds = emptySet())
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
        stopTunnelEngines()
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun connectFlow(
        requestedServerId: Long?,
        excludedIds: Set<Long>,
        isSwitchAttempt: Boolean = false
    ) {
        val operator = OperatorDetector.detectCurrent(this)
        val allServers = repository.getAllServers()
        val candidates = allServers.filterNot { it.id in excludedIds }

        if (candidates.isEmpty()) {
            val msg = if (allServers.isEmpty()) {
                getString(R.string.home_empty_title)
            } else {
                getString(R.string.msg_no_working_server)
            }
            failAndStop(msg)
            return
        }

        if (requestedServerId != null && !isSwitchAttempt) {
            val selected = candidates.firstOrNull { it.id == requestedServerId }
            if (selected != null) {
                VpnStateHolder.update {
                    it.copy(
                        phase = VpnPhase.CONNECTING,
                        activeServerId = selected.id,
                        activeServerName = selected.name,
                        activeProtocol = selected.protocolEnum,
                        errorMessage = null
                    )
                }
                val delayMs = coreBridge.measureConfigDelay(selected)
                repository.updateServerDelay(selected.id, delayMs)
                if (delayMs > 0L) {
                    val started = startTunnelWithServer(selected, delayMs, operator)
                    if (started) return
                }
            }
        }

        val preferredId = repository.getPreferredServerId(operator.key)
        val preferredServer = preferredId?.let { id -> candidates.firstOrNull { it.id == id } }
        if (preferredServer != null) {
            VpnStateHolder.update {
                it.copy(
                    phase = if (isSwitchAttempt) VpnPhase.SWITCHING else VpnPhase.TESTING,
                    activeServerName = preferredServer.name,
                    activeProtocol = preferredServer.protocolEnum,
                    testedCount = 0,
                    totalToTest = candidates.size,
                    errorMessage = null
                )
            }
            val prefDelay = coreBridge.measureConfigDelay(preferredServer)
            repository.updateServerDelay(preferredServer.id, prefDelay)
            if (prefDelay > 0L) {
                val started = startTunnelWithServer(preferredServer, prefDelay, operator)
                if (started) return
            }
        }

        val remaining = if (preferredServer != null) {
            candidates.filterNot { it.id == preferredServer.id }
        } else {
            candidates
        }

        if (remaining.isEmpty()) {
            failAndStop(getString(R.string.msg_no_working_server))
            return
        }

        VpnStateHolder.update {
            it.copy(
                phase = if (isSwitchAttempt) VpnPhase.SWITCHING else VpnPhase.TESTING,
                testedCount = 0,
                totalToTest = remaining.size,
                errorMessage = null
            )
        }

        val results = coreBridge.measureBatchParallel(
            configs = remaining,
            maxParallel = XrayCoreBridge.MAX_PARALLEL_TESTS
        ) { result, completed, total ->
            repository.updateServerDelay(result.server.id, result.delayMs)
            VpnStateHolder.update { current ->
                current.copy(
                    testedCount = completed,
                    totalToTest = total
                )
            }
        }

        val sortedWorking = results
            .filter { it.delayMs > 0L }
            .sortedBy { it.delayMs }

        if (sortedWorking.isEmpty()) {
            failAndStop(getString(R.string.msg_no_working_server))
            return
        }

        for (winner in sortedWorking) {
            if (manualDisconnect) return
            val started = startTunnelWithServer(winner.server, winner.delayMs, operator)
            if (started) return
        }

        failAndStop(getString(R.string.msg_no_working_server))
    }

    private suspend fun startTunnelWithServer(
        server: ServerConfigEntity,
        measuredDelayMs: Long,
        operator: OperatorInfo
    ): Boolean {
        VpnStateHolder.update {
            it.copy(
                phase = VpnPhase.CONNECTING,
                activeServerId = server.id,
                activeServerName = server.name,
                activeProtocol = server.protocolEnum,
                activeDelayMs = measuredDelayMs,
                errorMessage = null
            )
        }

        return try {
            stopTunnelEngines()

            val configJson = XrayConfigBuilder.buildFullConfig(server)
            val controller = coreController ?: coreBridge.newController(coreCallback).also {
                coreController = it
            }

            val builder = Builder()
                .setSession(server.name)
                .setMtu(Tun2SocksBridge.TUN_MTU)
                .addAddress(Tun2SocksBridge.TUN_IPV4, 30)
                .addAddress(Tun2SocksBridge.TUN_IPV6, 126)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .addDnsServer("1.1.1.1")
                .addDnsServer("8.8.8.8")

            runCatching { builder.addDisallowedApplication(packageName) }

            val pfd = builder.establish() ?: error("VPN interface establishment returned null")
            vpnInterface = pfd

            controller.startLoop(configJson, 0)

            Tun2SocksBridge.start(
                context = this,
                tunFd = pfd.fd,
                socksHost = XrayConfigBuilder.LOCAL_SOCKS_HOST,
                socksPort = XrayConfigBuilder.LOCAL_SOCKS_PORT
            )

            activeServer = server
            repository.rememberWorkingServer(operator, server, measuredDelayMs)

            VpnStateHolder.update {
                it.copy(
                    phase = VpnPhase.CONNECTED,
                    activeServerId = server.id,
                    activeServerName = server.name,
                    activeProtocol = server.protocolEnum,
                    activeDelayMs = measuredDelayMs,
                    failoverCount = failoverCount,
                    errorMessage = null,
                    coreVersion = coreBridge.getCoreVersion()
                )
            }

            updateNotification(
                title = getString(R.string.notif_title_connected),
                text = "${server.name} • $measuredDelayMs ms"
            )
            startHealthMonitor(server.id)
            true
        } catch (e: Exception) {
            stopTunnelEngines()
            repository.updateServerDelay(server.id, -1L)
            VpnStateHolder.update {
                it.copy(
                    errorMessage = getString(R.string.msg_core_error, e.localizedMessage ?: "unknown")
                )
            }
            false
        }
    }

    private fun startHealthMonitor(monitoredServerId: Long) {
        healthJob?.cancel()
        healthJob = serviceScope.launch {
            var consecutiveFailures = 0
            while (isActive && !manualDisconnect) {
                delay(HEALTH_CHECK_INTERVAL_MS)
                val controller = coreController ?: break
                val isRunning = runCatching { controller.isRunning }.getOrDefault(false)
                val delayMs = if (isRunning) {
                    runCatching {
                        controller.measureDelay(XrayConfigBuilder.DELAY_TEST_URL)
                    }.getOrDefault(-1L)
                } else {
                    -1L
                }

                if (delayMs > 0L) {
                    consecutiveFailures = 0
                    repository.updateServerDelay(monitoredServerId, delayMs)
                    VpnStateHolder.update { current ->
                        current.copy(activeDelayMs = delayMs)
                    }
                    activeServer?.let { srv ->
                        updateNotification(
                            title = getString(R.string.notif_title_connected),
                            text = "${srv.name} • $delayMs ms"
                        )
                    }
                } else {
                    consecutiveFailures++
                    repository.updateServerDelay(monitoredServerId, -1L)
                    if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                        failoverCount++
                        VpnStateHolder.update {
                            it.copy(
                                phase = VpnPhase.SWITCHING,
                                failoverCount = failoverCount
                            )
                        }
                        updateNotification(
                            title = getString(R.string.notif_title_switching),
                            text = null
                        )
                        connectFlow(
                            requestedServerId = null,
                            excludedIds = setOf(monitoredServerId),
                            isSwitchAttempt = true
                        )
                        return@launch
                    }
                }
            }
        }
    }

    private fun stopTunnelEngines() {
        Tun2SocksBridge.stop()
        runCatching {
            coreController?.let { ctrl ->
                if (ctrl.isRunning) ctrl.stopLoop()
            }
        }
        runCatching {
            vpnInterface?.close()
        }
        vpnInterface = null
        activeServer = null
    }

    private fun failAndStop(message: String) {
        stopTunnelEngines()
        VpnStateHolder.update {
            it.copy(
                phase = VpnPhase.ERROR,
                errorMessage = message
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun disconnectAndStop() {
        connectJob?.cancel()
        healthJob?.cancel()
        stopTunnelEngines()
        failoverCount = 0
        VpnStateHolder.reset()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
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
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, text: String?) {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification(title, text))
    }

    companion object {
        const val ACTION_CONNECT = "com.nod.vpn.action.CONNECT"
        const val ACTION_DISCONNECT = "com.nod.vpn.action.DISCONNECT"
        const val EXTRA_SERVER_ID = "extra_server_id"

        private const val NOTIFICATION_CHANNEL_ID = "nod_vpn_status"
        private const val NOTIFICATION_ID = 1001
        private const val HEALTH_CHECK_INTERVAL_MS = 20_000L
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
