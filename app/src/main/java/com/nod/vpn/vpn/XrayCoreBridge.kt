package com.nod.vpn.vpn

import android.content.Context
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.xray.XrayBuildOptions
import com.nod.vpn.data.xray.XrayConfigBuilder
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

    suspend fun measureConfigDelayDetailed(
        config: ServerConfigEntity,
        options: XrayBuildOptions = XrayBuildOptions(),
        timeoutMs: Long = 8000L
    ): CoreDelayOutcome = withContext(Dispatchers.IO) {
        if (!config.isUsable) {
            return@withContext CoreDelayOutcome(-1L, config.unsupportedReason ?: "UNSUPPORTED_BY_CORE")
        }
        try {
            ensureInitialized()
            // Use port-free probe config so concurrent probes never collide on 10808/10809
            val json = XrayConfigBuilder.buildProbeConfig(config, options)
            val delay = Libv2ray.measureOutboundDelay(json, XrayConfigBuilder.DELAY_TEST_URL, timeoutMs)
            if (delay > 0L) {
                CoreDelayOutcome(delayMs = delay)
            } else {
                CoreDelayOutcome(delayMs = -1L, errorDetail = "delay=$delay")
            }
        } catch (e: Throwable) {
            CoreDelayOutcome(
                delayMs = -1L,
                errorDetail = "${e.javaClass.simpleName}: ${e.message?.take(120).orEmpty()}"
            )
        }
    }

    suspend fun measureConfigDelay(
        config: ServerConfigEntity,
        options: XrayBuildOptions = XrayBuildOptions()
    ): Long = measureConfigDelayDetailed(config, options).delayMs

    suspend fun measureRawConfigDelayDetailed(
        configJson: String,
        timeoutMs: Long = 8000L
    ): CoreDelayOutcome = withContext(Dispatchers.IO) {
        try {
            ensureInitialized()
            val delay = Libv2ray.measureOutboundDelay(configJson, XrayConfigBuilder.DELAY_TEST_URL, timeoutMs)
            if (delay > 0L) {
                CoreDelayOutcome(delayMs = delay)
            } else {
                CoreDelayOutcome(delayMs = -1L, errorDetail = "delay=$delay")
            }
        } catch (e: Throwable) {
            CoreDelayOutcome(
                delayMs = -1L,
                errorDetail = "${e.javaClass.simpleName}: ${e.message?.take(120).orEmpty()}"
            )
        }
    }

    suspend fun measureRawConfigDelay(configJson: String): Long =
        measureRawConfigDelayDetailed(configJson).delayMs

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

    companion object {
        const val MAX_PARALLEL_TESTS = 10
    }
}
