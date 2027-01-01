package com.nod.vpn

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nod.vpn.ui.screens.AboutNodScreen
import com.nod.vpn.ui.screens.ConnectionHistoryScreen
import com.nod.vpn.ui.screens.DiagnosticsScreen
import com.nod.vpn.ui.screens.HomeScreen
import com.nod.vpn.ui.screens.SettingsScreen
import com.nod.vpn.ui.theme.LocalReduceMotion
import com.nod.vpn.ui.theme.NodTheme
import com.nod.vpn.ui.viewmodel.NodViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private enum class NodTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    HOME(R.string.nav_home, Icons.Rounded.Home, Icons.Outlined.Home, "nav_home_tab"),
    SETTINGS(R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings_tab")
}

private sealed interface SecondaryScreen {
    data object Diagnostics : SecondaryScreen
    data object ConnectionHistory : SecondaryScreen
    data object AboutNod : SecondaryScreen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: NodViewModel = viewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()
            NodTheme(themeMode = settings.themeMode) {
                NodAppRoot(vm)
            }
        }
    }
}

@Composable
private fun NodAppRoot(viewModel: NodViewModel) {
    val context = LocalContext.current
    val reduceMotion = LocalReduceMotion.current
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val countryOptions by viewModel.countryOptions.collectAsStateWithLifecycle()
    val connectionHistory by viewModel.connectionHistory.collectAsStateWithLifecycle()
    val vpnState by viewModel.vpnState.collectAsStateWithLifecycle()
    val currentOperator by viewModel.currentOperator.collectAsStateWithLifecycle()
    val isRefreshingLocations by viewModel.isRefreshingSubs.collectAsStateWithLifecycle()
    val diagnosticProbes by viewModel.diagnosticProbes.collectAsStateWithLifecycle()
    val isProbingDiagnostics by viewModel.isProbingDiagnostics.collectAsStateWithLifecycle()
    val preparationProgress by viewModel.preparationProgress.collectAsStateWithLifecycle()
    val tunnelPerformance by viewModel.tunnelPerformance.collectAsStateWithLifecycle()
    val isBenchmarkingPerformance by viewModel.isBenchmarkingPerformance.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(NodTab.HOME) }
    var secondaryScreen by remember { mutableStateOf<SecondaryScreen?>(null) }
    var showSplash by remember { mutableStateOf(!reduceMotion) }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startConnectAfterPermission(null)
        } else {
            viewModel.onVpnPermissionDenied()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* optional notification permission */ }

    LaunchedEffect(Unit) {
        if (!reduceMotion) {
            delay(550L)
            showSplash = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.refreshNetworkSnapshot()
        // Silently load available countries in the background on first launch (zero user clicks)
        viewModel.silentRefreshLocationsIfEmpty()
        if (settings.autoConnectOnLaunch && viewModel.prepareVpnIntent() == null) {
            viewModel.startConnectAfterPermission(null)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collectLatest { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val requestConnect: () -> Unit = {
        val prepareIntent = viewModel.prepareVpnIntent()
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            viewModel.onConnectOrToggle(null)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!useRail && secondaryScreen == null) {
                        NavigationBar {
                            NodTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        secondaryScreen = null
                                        currentTab = tab
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail && secondaryScreen == null) {
                        NavigationRail {
                            NodTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = {
                                        secondaryScreen = null
                                        currentTab = tab
                                    },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(tab.labelRes)) },
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        when (secondaryScreen) {
                            SecondaryScreen.Diagnostics -> DiagnosticsScreen(
                                capabilities = viewModel.coreCapabilities,
                                vpnState = vpnState,
                                probes = diagnosticProbes,
                                isProbing = isProbingDiagnostics,
                                tunnelPerformance = tunnelPerformance,
                                isBenchmarkingPerformance = isBenchmarkingPerformance,
                                onRunProbes = { viewModel.runDiagnosticProbes() },
                                onRunPerformanceBenchmark = { viewModel.runPerformanceBenchmark() },
                                onCopyReport = { viewModel.copySanitizedDiagnosticReport() },
                                onBack = { secondaryScreen = null }
                            )
                            SecondaryScreen.ConnectionHistory -> ConnectionHistoryScreen(
                                history = connectionHistory,
                                onClearHistory = { viewModel.clearConnectionHistory() },
                                onBack = { secondaryScreen = null }
                            )
                            SecondaryScreen.AboutNod -> AboutNodScreen(
                                coreVersion = viewModel.coreCapabilities.xrayVersion,
                                onBack = { secondaryScreen = null }
                            )
                            null -> when (currentTab) {
                                NodTab.HOME -> HomeScreen(
                                    vpnState = vpnState,
                                    operator = currentOperator,
                                    isRefreshingLocations = isRefreshingLocations,
                                    selectedCountryCode = settings.selectedCountryCode,
                                    countryOptions = countryOptions,
                                    preparationProgress = preparationProgress,
                                    onConnectClick = requestConnect,
                                    onSelectCountry = { code -> viewModel.selectCountry(code) },
                                    onRefreshLocations = { viewModel.triggerDiscoveryNow() },
                                    onPrepareServers = { viewModel.prepareAllServers() }
                                )
                                NodTab.SETTINGS -> SettingsScreen(
                                    settings = settings,
                                    capabilities = viewModel.coreCapabilities,
                                    loadInstalledApps = { viewModel.loadInstalledUserApps() },
                                    onThemeModeChange = { viewModel.setThemeMode(it) },
                                    onRoutingProfileChange = { viewModel.setRoutingProfile(it) },
                                    onAutoConnectChange = { viewModel.setAutoConnectOnLaunch(it) },
                                    onAutoReconnectChange = { viewModel.setAutoReconnect(it) },
                                    onDataSaverChange = { viewModel.setDataSaver(it) },
                                    onKillSwitchHintChange = { viewModel.setKillSwitchHint(it) },
                                    onConnectionTimeoutChange = { viewModel.setConnectionTimeout(it) },
                                    onDnsServersChange = { p, s -> viewModel.setDnsServers(p, s) },
                                    onToggleExcludedPackage = { viewModel.toggleExcludedPackage(it) },
                                    onOpenDiagnostics = { secondaryScreen = SecondaryScreen.Diagnostics },
                                    onOpenHistory = { secondaryScreen = SecondaryScreen.ConnectionHistory },
                                    onOpenAbout = { secondaryScreen = SecondaryScreen.AboutNod },
                                    onClearAllData = { viewModel.clearAllData() }
                                )
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showSplash,
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_nod_splash_logo),
                        contentDescription = "Nod",
                        modifier = Modifier.size(104.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Nod",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
        }
    }
}
