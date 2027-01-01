package com.nod.vpn

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.ui.qr.QrScannerDialog
import com.nod.vpn.ui.qr.QrShareDialog
import com.nod.vpn.ui.screens.HomeScreen
import com.nod.vpn.ui.screens.ServersScreen
import com.nod.vpn.ui.screens.SubscriptionsScreen
import com.nod.vpn.ui.theme.NodTheme
import com.nod.vpn.ui.viewmodel.NodViewModel
import com.nod.vpn.vpn.NodVpnService
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data object RouteHome

@Serializable
data object RouteServers

@Serializable
data object RouteSubscriptions

private data class NavTab(
    val route: Any,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NodTheme {
                NodRootApp()
            }
        }
    }
}

@Composable
private fun NodRootApp(viewModel: NodViewModel = viewModel()) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var pendingServerId by remember { mutableStateOf<Long?>(null) }
    var qrShareServer by remember { mutableStateOf<ServerConfigEntity?>(null) }
    var showQrScanner by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Foreground VPN notification gracefully degrades if denied
    }

    val vpnPrepareLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            NodVpnService.startConnect(context, pendingServerId)
        } else {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.msg_vpn_permission_denied))
            }
        }
        pendingServerId = null
    }

    fun requestVpnConnect(serverId: Long? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val prepareIntent = VpnService.prepare(context)
        if (prepareIntent != null) {
            pendingServerId = serverId
            vpnPrepareLauncher.launch(prepareIntent)
        } else {
            NodVpnService.startConnect(context, serverId)
        }
    }

    fun handleClipboardImport() {
        val text = clipboard.getText()?.text?.trim().orEmpty()
        if (text.isEmpty()) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.msg_clipboard_empty))
            }
        } else {
            viewModel.importFromText(text)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshOperator()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val tabs = remember {
        listOf(
            NavTab(RouteHome, R.string.nav_home, Icons.Rounded.Shield, Icons.Outlined.Shield, "nav_home"),
            NavTab(RouteServers, R.string.nav_servers, Icons.Rounded.Dns, Icons.Outlined.Dns, "nav_servers"),
            NavTab(RouteSubscriptions, R.string.nav_subscriptions, Icons.Rounded.Link, Icons.Outlined.Link, "nav_subscriptions")
        )
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination

    fun navigateToTab(route: Any) {
        navController.navigate(route) {
            popUpTo(RouteHome) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        tabs.forEach { tab ->
                            val selected = when (tab.route) {
                                RouteHome -> destination?.hasRoute<RouteHome>() == true
                                RouteServers -> destination?.hasRoute<RouteServers>() == true
                                RouteSubscriptions -> destination?.hasRoute<RouteSubscriptions>() == true
                                else -> false
                            }
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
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
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        tabs.forEach { tab ->
                            val selected = when (tab.route) {
                                RouteHome -> destination?.hasRoute<RouteHome>() == true
                                RouteServers -> destination?.hasRoute<RouteServers>() == true
                                RouteSubscriptions -> destination?.hasRoute<RouteSubscriptions>() == true
                                else -> false
                            }
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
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

                Box(modifier = Modifier.weight(1f)) {
                    NavHost(
                        navController = navController,
                        startDestination = RouteHome
                    ) {
                        composable<RouteHome> {
                            HomeScreen(
                                state = uiState,
                                onConnectToggle = {
                                    when (uiState.vpn.phase) {
                                        VpnPhase.CONNECTED,
                                        VpnPhase.TESTING,
                                        VpnPhase.CONNECTING,
                                        VpnPhase.SWITCHING -> NodVpnService.sendDisconnect(context)
                                        VpnPhase.DISCONNECTED,
                                        VpnPhase.ERROR -> requestVpnConnect(serverId = null)
                                    }
                                },
                                onImportClipboard = ::handleClipboardImport,
                                onScanQr = { showQrScanner = true },
                                onGoSubscriptions = { navigateToTab(RouteSubscriptions) },
                                onShareQr = { server -> qrShareServer = server }
                            )
                        }
                        composable<RouteServers> {
                            ServersScreen(
                                state = uiState,
                                onTestAll = viewModel::testAllServers,
                                onConnectServer = { server ->
                                    requestVpnConnect(serverId = server.id)
                                    navigateToTab(RouteHome)
                                },
                                onShareQr = { server -> qrShareServer = server },
                                onDeleteServer = { server -> viewModel.deleteServer(server.id) },
                                onImportClipboard = ::handleClipboardImport,
                                onScanQr = { showQrScanner = true },
                                onImportManual = viewModel::importFromText,
                                onGoSubscriptions = { navigateToTab(RouteSubscriptions) }
                            )
                        }
                        composable<RouteSubscriptions> {
                            SubscriptionsScreen(
                                state = uiState,
                                onAddSubscription = viewModel::addSubscription,
                                onRefreshSubscription = viewModel::refreshSubscription,
                                onRefreshAll = viewModel::refreshAllSubscriptions,
                                onDeleteSubscription = viewModel::deleteSubscription,
                                onClearOperatorPreference = viewModel::clearOperatorPreference
                            )
                        }
                    }
                }
            }
        }
    }

    qrShareServer?.let { server ->
        QrShareDialog(
            server = server,
            onDismiss = { qrShareServer = null }
        )
    }

    if (showQrScanner) {
        QrScannerDialog(
            onCodeScanned = { decoded ->
                showQrScanner = false
                viewModel.importFromText(decoded)
            },
            onDismiss = { showQrScanner = false }
        )
    }
}
