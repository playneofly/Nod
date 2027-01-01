package com.nod.vpn

import android.app.Application
import com.nod.vpn.core.engine.BuildCoreCapabilities
import com.nod.vpn.core.engine.CandidateMatrixGenerator
import com.nod.vpn.core.engine.CoreCapabilities
import com.nod.vpn.data.db.NodDatabase
import com.nod.vpn.data.edge.EdgeHunter
import com.nod.vpn.data.network.SourceManager
import com.nod.vpn.data.repository.NodRepository
import com.nod.vpn.data.security.EncryptedLocalStore
import com.nod.vpn.data.settings.NodSettingsStore
import com.nod.vpn.vpn.VpnStateHolder
import com.nod.vpn.vpn.XrayCoreBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    val encryptedStore: EncryptedLocalStore = EncryptedLocalStore()
    val settingsStore: NodSettingsStore = NodSettingsStore(application, encryptedStore)
    val sourceManager: SourceManager = SourceManager(application, encryptedStore)
    val database: NodDatabase = NodDatabase.getInstance(application)
    val repository: NodRepository = NodRepository(database, sourceManager)
    val edgeHunter: EdgeHunter = EdgeHunter(application)
    val xrayCoreBridge: XrayCoreBridge = XrayCoreBridge(application)
    val matrixGenerator: CandidateMatrixGenerator = CandidateMatrixGenerator()
    val coreCapabilities: BuildCoreCapabilities by lazy { CoreCapabilities.inspect(application) }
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
        appScope.launch {
            container.repository.seedBundledSourcesIfNeeded()
        }
    }
}
