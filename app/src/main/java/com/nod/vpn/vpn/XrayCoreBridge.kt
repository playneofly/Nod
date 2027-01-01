package com.nod.vpn.vpn

import android.content.Context
import com.nod.vpn.data.model.Protocol
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.xray.XrayBuildOptions
import com.nod.vpn.data.xray.XrayConfigBuilder
import go.Seq
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

data class DelayTestResult(
    val server: ServerConfigEntity,
    val delayMs: Long,
    val errorDetail: String? = null
)

data class CoreDelayOutcome(
    val delayMs: Long,
    val errorDetail: String? = null
)

class XrayCoreBridge(private val context: Context) {

    @Volatile
    private var envInitialized = false

    fun ensureInitialized() {
        if (envInitialized) return
        synchronized(this) {
            if (envInitialized) return
            Seq.setContext(context.applicationContext)
            val assetsDir = context.filesDir.absolutePath
            Libv2ray.initCoreEnv(assetsDir, "")
            envInitialized = true
        }
    }

    fun getCoreVersion(): String? = runCatching {
        ensureInitialized()
        Libv2ray.checkVersionX()
    }.getOrNull()

    fun newController(handler: CoreCallbackHandler): CoreController {
        ensureInitialized()
        return Libv2ray.newCoreController(handler)
    }

    /**
     * Resolves a hostname to a concrete IP via Android's system resolver so Go's
     * probe instance (which strips the Xray dns module) never falls back to 127.0.0.1:53.
     */
    suspend fun resolveHostIp(host: String): String? =
        com.nod.vpn.core.network.SmartDnsManager.resolveHost(host).resolvedIp

    suspend fun measureConfigDelayDetailed(
        config: ServerConfigEntity,
        options: XrayBuildOptions = XrayBuildOptions(),
        timeoutMs: Long = 6000L
    ): CoreDelayOutcome = withContext(Dispatchers.IO) {
        if (!config.isUsable) {
            return@withContext CoreDelayOutcome(-1L, config.unsupportedReason ?: "UNSUPPORTED_BY_CORE")
        }
        try {
            ensureInitialized()
            val targetHost = options.overrideAddress?.takeIf { it.isNotBlank() } ?: config.address
            val dnsResult = com.nod.vpn.core.network.SmartDnsManager.resolveHost(targetHost)
            val resolvedIp = dnsResult.resolvedIp
                ?: return@withContext CoreDelayOutcome(-1L, "DNS lookup failed for $targetHost")

            // Fast TCP reachability check before spinning up a full Xray-core instance
            val targetPort = options.overridePort?.takeIf { it in 1..65535 } ?: config.port
            if (isTcpPrecheckEligible(config.protocolEnum)) {
                val tcpOk = tcpQuickConnect(resolvedIp, targetPort, timeoutMs = 1500)
                if (!tcpOk) {
                    return@withContext CoreDelayOutcome(-1L, "TCP connection timeout/refused ($resolvedIp:$targetPort)")
                }
            }

            val effectiveOptions = if (options.overrideAddress.isNullOrBlank() && resolvedIp != config.address) {
                options.copy(overrideAddress = resolvedIp)
            } else {
                options
            }
            val json = XrayConfigBuilder.buildProbeConfig(config, effectiveOptions)
            val timeoutSec = toLibTimeoutSeconds(timeoutMs)
            val delay = Libv2ray.measureOutboundDelay(json, XrayConfigBuilder.DELAY_TEST_URL, timeoutSec)
            if (delay > 0L) {
                CoreDelayOutcome(delayMs = delay)
            } else {
                CoreDelayOutcome(delayMs = -1L, errorDetail = "delay=$delay")
            }
        } catch (e: Throwable) {
            CoreDelayOutcome(
                delayMs = -1L,
                errorDetail = "${e.javaClass.simpleName}: ${e.message?.take(160).orEmpty()}"
            )
        }
    }

    suspend fun measureConfigDelay(
        config: ServerConfigEntity,
        options: XrayBuildOptions = XrayBuildOptions()
    ): Long = measureConfigDelayDetailed(config, options).delayMs

    suspend fun measureRawConfigDelayDetailed(
        configJson: String,
        timeoutMs: Long = 6000L
    ): CoreDelayOutcome = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            val timeoutSec = toLibTimeoutSeconds(timeoutMs)
            val delay = Libv2ray.measureOutboundDelay(configJson, XrayConfigBuilder.DELAY_TEST_URL, timeoutSec)
            if (delay > 0L) {
                CoreDelayOutcome(delayMs = delay)
            } else {
                CoreDelayOutcome(delayMs = -1L, errorDetail = "delay=$delay")
            }
        } catch (e: Throwable) {
            CoreDelayOutcome(
                delayMs = -1L,
                errorDetail = "${e.javaClass.simpleName}: ${e.message?.take(160).orEmpty()}"
            )
        }
    }

    suspend fun measureRawConfigDelay(configJson: String): Long =
        measureRawConfigDelayDetailed(configJson).delayMs

    /**
     * Spins up an isolated temporary Xray CoreController on an unused ephemeral HTTP port
     * to measure real download bandwidth (bytes/sec) without touching 10808/10809 or VPN TUN.
     */
    suspend fun measureThroughputForConfigJson(
        buildConfigForHttpPort: (httpPort: Int) -> String,
        timeoutMs: Int = 2600
    ): Long = withContext(Dispatchers.IO) {
        var ctrl: CoreController? = null
        try {
            ensureInitialized()
            val ephemeralPort = ServerSocket(0).use { it.localPort }
            val json = buildConfigForHttpPort(ephemeralPort)
            val handler = object : CoreCallbackHandler {
                override fun startup(): Long = 0L
                override fun shutdown(): Long = 0L
                override fun onEmitStatus(code: Long, message: String?): Long = 0L
            }
            ctrl = newController(handler)
            ctrl.startLoop(json, 0)
            val ready = com.nod.vpn.core.engine.ConnectivityVerifier.waitForLocalPort(
                host = XrayConfigBuilder.LOCAL_SOCKS_HOST,
                port = ephemeralPort,
                maxWaitMs = 900L,
                pollIntervalMs = 50L
            )
            if (!ready) return@withContext 0L

            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(XrayConfigBuilder.LOCAL_SOCKS_HOST, ephemeralPort))
            val testUrls = listOf(
                "https://speed.cloudflare.com/__down?bytes=131072",
                "https://www.google.com/images/branding/googlelogo/2x/googlelogo_color_272x92dp.png"
            )
            for (url in testUrls) {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URI(url).toURL().openConnection(proxy) as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = timeoutMs
                        readTimeout = timeoutMs
                        useCaches = false
                    }
                    if (conn.responseCode !in 200..299) continue
                    val startNs = System.nanoTime()
                    var totalBytes = 0L
                    val buf = ByteArray(16 * 1024)
                    conn.inputStream.use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes >= 131_072L) break
                        }
                    }
                    val elapsedNs = (System.nanoTime() - startNs).coerceAtLeast(1_000_000L)
                    if (totalBytes >= 4096L) {
                        return@withContext (totalBytes * 1_000_000_000L) / elapsedNs
                    }
                } catch (_: Exception) {
                    // try next test URL
                } finally {
                    conn?.disconnect()
                }
            }
            0L
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching {
                ctrl?.let { if (it.isRunning) it.stopLoop() }
            }
        }
    }

    suspend fun measureBatchParallel(
        configs: List<ServerConfigEntity>,
        maxParallel: Int = MAX_PARALLEL_TESTS,
        onEachResult: suspend (result: DelayTestResult, completed: Int, total: Int) -> Unit
    ): List<DelayTestResult> = coroutineScope {
        if (configs.isEmpty()) return@coroutineScope emptyList()
        ensureInitialized()

        val semaphore = Semaphore(permits = maxParallel.coerceIn(1, MAX_PARALLEL_TESTS))
        val completed = AtomicInteger(0)
        val total = configs.size

        configs.map { config ->
            async(Dispatchers.IO) {
                val outcome = semaphore.withPermit {
                    measureConfigDelayDetailed(config)
                }
                val result = DelayTestResult(
                    server = config,
                    delayMs = outcome.delayMs,
                    errorDetail = outcome.errorDetail
                )
                onEachResult(result, completed.incrementAndGet(), total)
                result
            }
        }.awaitAll()
    }

    private fun isTcpPrecheckEligible(protocol: Protocol): Boolean =
        protocol != Protocol.WIREGUARD && protocol != Protocol.HYSTERIA2

    private fun tcpQuickConnect(ip: String, port: Int, timeoutMs: Int): Boolean {
        val socket = Socket()
        return try {
            socket.connect(InetSocketAddress(ip, port), timeoutMs)
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun isNumericIp(host: String): Boolean {
        if (host.contains(":")) return true
        val parts = host.split(".")
        return parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }
    }

    companion object {
        const val MAX_PARALLEL_TESTS = 10

        /** AndroidLibXrayLite expects timeout in SECONDS, not milliseconds. */
        fun toLibTimeoutSeconds(timeoutMs: Long): Long =
            ((timeoutMs + 999L) / 1000L).coerceIn(3L, 12L)
    }
}
