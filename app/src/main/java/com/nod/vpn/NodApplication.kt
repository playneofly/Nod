package com.nod.vpn

import android.app.Application
import com.nod.vpn.background.NodWorkScheduler
import com.nod.vpn.core.discovery.NodDiscoveryEngine
import com.nod.vpn.core.engine.BuildCoreCapabilities
import com.nod.vpn.core.engine.CandidateMatrixGenerator
import com.nod.vpn.core.engine.CoreCapabilities
import com.nod.vpn.data.db.NodDatabase
import com.nod.vpn.data.edge.EdgeHunter
import com.nod.vpn.data.network.SourceManager
import com.nod.vpn.data.repository.NodRepository
import com.nod.vpn.data.settings.NodSettingsStore
import com.nod.vpn.vpn.VpnStateHolder
import com.nod.vpn.vpn.XrayCoreBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    val settingsStore: NodSettingsStore = NodSettingsStore(application)
    val sourceManager: SourceManager = SourceManager(application)
    val database: NodDatabase = NodDatabase.getInstance(application)
    val repository: NodRepository = NodRepository(database, sourceManager)
    val edgeHunter: EdgeHunter = EdgeHunter(application)
    val xrayCoreBridge: XrayCoreBridge = XrayCoreBridge(application)
    val matrixGenerator: CandidateMatrixGenerator = CandidateMatrixGenerator()
    val coreCapabilities: BuildCoreCapabilities by lazy { CoreCapabilities.inspect(application) }
    val discoveryEngine: NodDiscoveryEngine by lazy {
        NodDiscoveryEngine(
            repository = repository,
            settingsStore = settingsStore,
            coreBridge = xrayCoreBridge,
            xrayAvailable = coreCapabilities.xrayAvailable
        )
    }
    val preparationEngine: com.nod.vpn.core.engine.ServerPreparationEngine by lazy {
        com.nod.vpn.core.engine.ServerPreparationEngine(
            repository = repository,
            coreBridge = xrayCoreBridge,
            xrayAvailable = coreCapabilities.xrayAvailable
        )
    }
}

class NodApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        VpnStateHolder.update {
            it.copy(coreVersion = container.coreCapabilities.xrayVersion ?: container.xrayCoreBridge.getCoreVersion())
        }
        val settings = container.settingsStore.settings.value
        if (settings.autoSourceRefresh) {
            NodWorkScheduler.schedulePeriodicSync(this, batteryAware = settings.batteryAwareMode)
        }
        appScope.launch {
            container.repository.seedBundledSourcesIfNeeded()
            container.repository.expireStaleReadiness()
            if (settings.autoSourceRefresh && container.repository.getAllServers().isEmpty()) {
                container.discoveryEngine.runFullDiscovery(useLocalTunnelProxy = false, validateTopLimit = 10)
            }
        }
    }
}
