package com.nod.vpn.background

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nod.vpn.NodApplication
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.vpn.VpnStateHolder
import java.util.concurrent.TimeUnit

/**
 * Battery-aware background synchronization worker for Nod Discovery Engine.
 * Refreshes sources, removes expired non-pinned endpoints, and validates top candidates.
 */
class NodSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? NodApplication ?: return Result.failure()
        val settings = app.container.settingsStore.settings.value
        if (!settings.autoSourceRefresh) return Result.success()

        return runCatching {
            val useTunnel = VpnStateHolder.state.value.phase == VpnPhase.CONNECTED
            app.container.discoveryEngine.runFullDiscovery(
                useLocalTunnelProxy = useTunnel,
                validateTopLimit = if (settings.batteryAwareMode) 8 else 14
            )
            Result.success()
        }.getOrElse {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}

object NodWorkScheduler {

    private const val PERIODIC_SYNC_NAME = "nod_periodic_discovery_sync"
    private const val IMMEDIATE_SYNC_NAME = "nod_immediate_discovery_sync"

    fun schedulePeriodicSync(context: Context, batteryAware: Boolean = true) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(batteryAware)
            .build()

        val request = PeriodicWorkRequestBuilder<NodSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_SYNC_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun cancelPeriodicSync(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_SYNC_NAME)
    }

    fun enqueueImmediateSync(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<NodSyncWorker>()
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_SYNC_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }
}
