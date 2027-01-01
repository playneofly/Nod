package com.nod.vpn.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nod.vpn.NodApplication
import com.nod.vpn.R
import com.nod.vpn.data.model.OperatorInfo
import com.nod.vpn.data.model.OperatorPreferenceEntity
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.SubscriptionEntity
import com.nod.vpn.data.model.VpnRuntimeState
import com.nod.vpn.data.network.OperatorDetector
import com.nod.vpn.data.network.SubscriptionFetcher
import com.nod.vpn.vpn.VpnStateHolder
import com.nod.vpn.vpn.XrayCoreBridge
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class NodUiState(
    val vpn: VpnRuntimeState = VpnRuntimeState(),
    val servers: List<ServerConfigEntity> = emptyList(),
    val subscriptions: List<SubscriptionEntity> = emptyList(),
    val operatorPreferences: List<OperatorPreferenceEntity> = emptyList(),
    val currentOperator: OperatorInfo = OperatorInfo("unknown", "شبکه نامشخص", false),
    val isBatchTesting: Boolean = false,
    val batchTestedCount: Int = 0,
    val batchTotalCount: Int = 0,
    val isRefreshingSubs: Boolean = false
) {
    val preferredServerForCurrentOperator: ServerConfigEntity?
        get() {
            val prefId = operatorPreferences
                .firstOrNull { it.operatorKey == currentOperator.key }
                ?.serverId ?: return null
            return servers.firstOrNull { it.id == prefId }
        }

    val activeServer: ServerConfigEntity?
        get() = vpn.activeServerId?.let { id -> servers.firstOrNull { it.id == id } }
}

private data class TransientUiState(
    val currentOperator: OperatorInfo,
    val isBatchTesting: Boolean = false,
    val batchTestedCount: Int = 0,
    val batchTotalCount: Int = 0,
    val isRefreshingSubs: Boolean = false
)

class NodViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as NodApplication
    private val repository = app.container.repository
    private val coreBridge = app.container.xrayCoreBridge

    private val transientState = MutableStateFlow(
        TransientUiState(currentOperator = OperatorDetector.detectCurrent(application))
    )

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    val uiState: StateFlow<NodUiState> = combine(
        VpnStateHolder.state,
        repository.servers,
        repository.subscriptions,
        repository.operatorPreferences,
        transientState
    ) { vpn, servers, subs, prefs, transient ->
        NodUiState(
            vpn = vpn,
            servers = servers,
            subscriptions = subs,
            operatorPreferences = prefs,
            currentOperator = transient.currentOperator,
            isBatchTesting = transient.isBatchTesting,
            batchTestedCount = transient.batchTestedCount,
            batchTotalCount = transient.batchTotalCount,
            isRefreshingSubs = transient.isRefreshingSubs
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = NodUiState(
            currentOperator = OperatorDetector.detectCurrent(application)
        )
    )

    fun refreshOperator() {
        val detected = OperatorDetector.detectCurrent(app)
        transientState.value = transientState.value.copy(currentOperator = detected)
    }

    fun importFromText(rawText: String) {
        viewModelScope.launch {
            val count = repository.importFromText(rawText)
            if (count > 0) {
                _events.tryEmit(app.getString(R.string.msg_imported_count, count))
            } else {
                _events.tryEmit(app.getString(R.string.msg_no_valid_configs))
            }
        }
    }

    fun testAllServers() {
        if (transientState.value.isBatchTesting) return
        viewModelScope.launch {
            val all = repository.getAllServers()
            if (all.isEmpty()) {
                _events.tryEmit(app.getString(R.string.servers_empty_title))
                return@launch
            }
            transientState.value = transientState.value.copy(
                isBatchTesting = true,
                batchTestedCount = 0,
                batchTotalCount = all.size
            )
            try {
                coreBridge.measureBatchParallel(
                    configs = all,
                    maxParallel = XrayCoreBridge.MAX_PARALLEL_TESTS
                ) { result, completed, total ->
                    repository.updateServerDelay(result.server.id, result.delayMs)
                    transientState.value = transientState.value.copy(
                        batchTestedCount = completed,
                        batchTotalCount = total
                    )
                }
            } finally {
                transientState.value = transientState.value.copy(
                    isBatchTesting = false,
                    batchTestedCount = 0,
                    batchTotalCount = 0
                )
            }
        }
    }

    fun deleteServer(id: Long) {
        viewModelScope.launch {
            repository.deleteServer(id)
        }
    }

    fun addSubscription(name: String, url: String) {
        viewModelScope.launch {
            transientState.value = transientState.value.copy(isRefreshingSubs = true)
            try {
                when (val result = repository.addAndFetchSubscription(name, url)) {
                    is SubscriptionFetcher.FetchResult.Success -> {
                        _events.tryEmit(app.getString(R.string.msg_sub_updated, result.configs.size))
                    }
                    is SubscriptionFetcher.FetchResult.Error -> {
                        _events.tryEmit(app.getString(R.string.msg_sub_fetch_failed, result.message))
                    }
                }
            } finally {
                transientState.value = transientState.value.copy(isRefreshingSubs = false)
            }
        }
    }

    fun refreshSubscription(id: Long) {
        viewModelScope.launch {
            transientState.value = transientState.value.copy(isRefreshingSubs = true)
            try {
                when (val result = repository.refreshSubscription(id)) {
                    is SubscriptionFetcher.FetchResult.Success -> {
                        _events.tryEmit(app.getString(R.string.msg_sub_updated, result.configs.size))
                    }
                    is SubscriptionFetcher.FetchResult.Error -> {
                        _events.tryEmit(app.getString(R.string.msg_sub_fetch_failed, result.message))
                    }
                }
            } finally {
                transientState.value = transientState.value.copy(isRefreshingSubs = false)
            }
        }
    }

    fun refreshAllSubscriptions() {
        viewModelScope.launch {
            transientState.value = transientState.value.copy(isRefreshingSubs = true)
            try {
                val (_, totalConfigs) = repository.refreshAllSubscriptions()
                _events.tryEmit(app.getString(R.string.msg_sub_updated, totalConfigs))
            } finally {
                transientState.value = transientState.value.copy(isRefreshingSubs = false)
            }
        }
    }

    fun deleteSubscription(id: Long, deleteConfigs: Boolean) {
        viewModelScope.launch {
            repository.deleteSubscription(id, deleteConfigs)
        }
    }

    fun clearOperatorPreference(operatorKey: String) {
        viewModelScope.launch {
            repository.clearOperatorPreference(operatorKey)
        }
    }
}
