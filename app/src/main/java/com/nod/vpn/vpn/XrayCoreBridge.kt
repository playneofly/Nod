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
    val delayMs: Long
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

    suspend fun measureConfigDelay(
        config: ServerConfigEntity,
        options: XrayBuildOptions = XrayBuildOptions()
    ): Long = withContext(Dispatchers.IO) {
        if (!config.isUsable) return@withContext -1L
        ensureInitialized()
        runCatching {
            val json = XrayConfigBuilder.buildFullConfig(config, options)
            val delay = Libv2ray.measureOutboundDelay(json, XrayConfigBuilder.DELAY_TEST_URL, 10000L)
            if (delay > 0L) delay else -1L
        }.getOrDefault(-1L)
    }

    suspend fun measureRawConfigDelay(configJson: String): Long = withContext(Dispatchers.IO) {
        ensureInitialized()
        runCatching {
            val delay = Libv2ray.measureOutboundDelay(configJson, XrayConfigBuilder.DELAY_TEST_URL, 10000L)
            if (delay > 0L) delay else -1L
        }.getOrDefault(-1L)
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
                val delay = semaphore.withPermit {
                    measureConfigDelay(config)
                }
                val result = DelayTestResult(server = config, delayMs = delay)
                onEachResult(result, completed.incrementAndGet(), total)
                result
            }
        }.awaitAll()
    }

    companion object {
        const val MAX_PARALLEL_TESTS = 10
    }
}
