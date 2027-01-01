package com.nod.vpn

import android.app.Application
import com.nod.vpn.data.db.NodDatabase
import com.nod.vpn.data.repository.NodRepository
import com.nod.vpn.vpn.VpnStateHolder
import com.nod.vpn.vpn.XrayCoreBridge

class AppContainer(application: Application) {
    val database: NodDatabase = NodDatabase.getInstance(application)
    val repository: NodRepository = NodRepository(database)
    val xrayCoreBridge: XrayCoreBridge = XrayCoreBridge(application)
}

class NodApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        VpnStateHolder.update { it.copy(coreVersion = container.xrayCoreBridge.getCoreVersion()) }
    }
}
