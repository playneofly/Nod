package com.nod.vpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nod.vpn.R
import com.nod.vpn.core.discovery.DiscoveryPhase
import com.nod.vpn.core.discovery.DiscoveryStatus
import com.nod.vpn.core.intelligence.CatalogSummary
import com.nod.vpn.data.model.OperatorInfo
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.data.model.VpnRuntimeState
import com.nod.vpn.ui.components.ConnectOrb
import com.nod.vpn.ui.components.PathsTimelineSheet
import com.nod.vpn.ui.components.ProtocolBadge
import com.nod.vpn.ui.components.SpeedSparkline
import com.nod.vpn.ui.components.TagChip
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    vpnState: VpnRuntimeState,
    operator: OperatorInfo,
    serverCount: Int,
    catalogSummary: CatalogSummary,
    discoveryStatus: DiscoveryStatus,
    isRefreshingDiscovery: Boolean,
    activeServer: ServerConfigEntity?,
    preferredServer: ServerConfigEntity?,
    hasWarpAccount: Boolean,
    onConnectClick: () -> Unit,
    onTriggerDiscovery: () -> Unit,
    onOpenConnectionDetails: () -> Unit,
    onImportClipboard: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onNavigateToSources: () -> Unit,
    onShareServerQr: (ServerConfigEntity) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var showPathsSheet by remember { mutableStateOf(false) }

    var elapsedSeconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(vpnState.phase, vpnState.connectedAtEpochMs) {
        if (vpnState.phase == VpnPhase.CONNECTED && vpnState.connectedAtEpochMs != null) {
            while (true) {
                elapsedSeconds = ((System.currentTimeMillis() - vpnState.connectedAtEpochMs) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        } else {
            elapsedSeconds = 0L
        }
    }

    val statusText = when {
        vpnState.statusText.isNotBlank() && vpnState.phase != VpnPhase.DISCONNECTED -> vpnState.statusText
        vpnState.phase == VpnPhase.DISCONNECTED -> stringResource(R.string.status_disconnected)
        vpnState.phase == VpnPhase.TESTING -> stringResource(R.string.status_searching_paths)
        vpnState.phase == VpnPhase.CONNECTING -> stringResource(R.string.status_verifying_tunnel)
        vpnState.phase == VpnPhase.CONNECTED -> stringResource(R.string.status_connected_calm)
        vpnState.phase == VpnPhase.UNSTABLE -> stringResource(R.string.status_unstable)
        vpnState.phase == VpnPhase.SWITCHING -> stringResource(R.string.status_switching_path)
        vpnState.phase == VpnPhase.ERROR -> vpnState.errorMessage ?: stringResource(R.string.status_error)
        else -> stringResource(R.string.status_disconnected)
    }

    val statusColor = when (vpnState.phase) {
        VpnPhase.CONNECTED -> scheme.primary
        VpnPhase.UNSTABLE -> scheme.tertiary
        VpnPhase.TESTING, VpnPhase.SWITCHING -> scheme.secondary
        VpnPhase.CONNECTING -> scheme.tertiary
        VpnPhase.ERROR -> scheme.error
        VpnPhase.DISCONNECTED -> scheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar: Nod brand mark + operator pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_nod_splash_logo),
                        contentDescription = "Nod",
                        modifier = Modifier.size(38.dp)
                    )
                    Column {
                        Text(
                            text = "Nod",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = scheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = scheme.surfaceVariant,
                    border = BorderStroke(1.dp, scheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (operator.isWifi) Icons.Rounded.Wifi else Icons.Rounded.CellTower,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = operator.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Automatic Discovery Engine status strip
            val discoveryAccent = when (discoveryStatus.phase) {
                DiscoveryPhase.READY -> scheme.primary
                DiscoveryPhase.DEGRADED -> scheme.tertiary
                DiscoveryPhase.ERROR -> scheme.error
                DiscoveryPhase.SYNCING_SOURCES, DiscoveryPhase.VALIDATING, DiscoveryPhase.SEEDING -> scheme.secondary
                DiscoveryPhase.IDLE -> scheme.onSurfaceVariant
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surface,
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = discoveryAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = discoveryStatus.phase.labelFa,
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sourcesSummary = if (discoveryStatus.totalSources > 0) {
                            "${discoveryStatus.healthySources}/${discoveryStatus.totalSources} منبع سالم"
                        } else {
                            "$serverCount سرور ثبت‌شده"
                        }
                        Text(
                            text = "${catalogSummary.validatedConnectable} مسیر تاییدشده • $sourcesSummary",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onTriggerDiscovery,
                        enabled = !isRefreshingDiscovery,
                        modifier = Modifier.testTag("home_sync_discovery_button")
                    ) {
                        if (isRefreshingDiscovery) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "همگام‌سازی خودکار",
                                tint = scheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            ConnectOrb(phase = vpnState.phase, onClick = onConnectClick)

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = statusText,
                style = MaterialTheme.typography.titleLarge,
                color = statusColor,
                textAlign = TextAlign.Center
            )

            if (!vpnState.activePathTag.isNullOrBlank() || !vpnState.activeEngineId.isNullOrBlank() || vpnState.networkSnapshot != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    vpnState.networkSnapshot?.let { snap ->
                        val envColor = when (snap.environment) {
                            com.nod.vpn.core.network.NetworkEnvironment.GLOBAL_INTERNET -> scheme.primary
                            com.nod.vpn.core.network.NetworkEnvironment.IRAN_INTRANET_ONLY -> scheme.tertiary
                            com.nod.vpn.core.network.NetworkEnvironment.OFFLINE,
                            com.nod.vpn.core.network.NetworkEnvironment.DNS_FAILURE,
                            com.nod.vpn.core.network.NetworkEnvironment.CAPTIVE_PORTAL_OR_RESTRICTED -> scheme.error
                            else -> scheme.secondary
                        }
                        TagChip(label = snap.environment.labelFa, accent = envColor)
                    }
                    vpnState.activeEngineId?.let { TagChip(label = it, accent = scheme.secondary) }
                    vpnState.activePathTag?.let { TagChip(label = it, accent = scheme.primary) }
                    if (vpnState.torBootstrapPercent in 1..99) {
                        TagChip(label = "Tor ${vpnState.torBootstrapPercent}%", accent = scheme.tertiary)
                    }
                }
            }

            if (vpnState.phase == VpnPhase.ERROR && vpnState.diagnosticCause != com.nod.vpn.core.diagnostics.DiagnosticCause.NONE) {
                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = scheme.errorContainer.copy(alpha = 0.55f)),
                    border = BorderStroke(1.dp, scheme.error.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "تشخیص: ${vpnState.diagnosticCause.labelFa}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = scheme.error
                        )
                        Text(
                            text = vpnState.diagnosticCause.recommendationFa,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { showPathsSheet = true },
                    modifier = Modifier.testTag("open_paths_timeline_button")
                ) {
                    Icon(Icons.Rounded.Route, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    val tested = vpnState.matrixTelemetry.probedThisSession
                    Text(
                        text = if (tested > 0) "${stringResource(R.string.home_open_paths)} ($tested)" else stringResource(R.string.home_open_paths)
                    )
                }
                TextButton(
                    onClick = onOpenConnectionDetails,
                    modifier = Modifier.testTag("open_connection_details_button")
                ) {
                    Text("جزئیات اتصال")
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (vpnState.phase == VpnPhase.CONNECTED) {
                Card(
                    onClick = onOpenConnectionDetails,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_metrics_card"),
                    colors = CardDefaults.cardColors(containerColor = scheme.surface),
                    border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.28f))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MetricMini(
                                label = stringResource(R.string.home_timer_label),
                                value = formatDuration(elapsedSeconds),
                                icon = Icons.Rounded.Timer
                            )
                            MetricMini(
                                label = stringResource(R.string.home_latency_label),
                                value = vpnState.activeDelayMs?.let { "$it ms" } ?: "—",
                                valueColor = scheme.primary
                            )
                            MetricMini(
                                label = stringResource(R.string.home_down_label),
                                value = formatSpeed(vpnState.rxBytesPerSec),
                                icon = Icons.Rounded.ArrowDownward
                            )
                            MetricMini(
                                label = stringResource(R.string.home_up_label),
                                value = formatSpeed(vpnState.txBytesPerSec),
                                icon = Icons.Rounded.ArrowUpward
                            )
                        }
                        SpeedSparkline(samples = vpnState.speedHistory, lineColor = scheme.primary)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            val highlighted = activeServer ?: preferredServer
            if (highlighted != null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = scheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (activeServer != null) stringResource(R.string.home_active_server) else stringResource(R.string.home_preferred_server),
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = highlighted.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ProtocolBadge(highlighted.protocolEnum, unsupported = !highlighted.isUsable)
                                val d = vpnState.activeDelayMs ?: highlighted.lastDelayMs
                                if (d != null && d > 0) {
                                    Text(
                                        text = "$d ms",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = scheme.primary
                                    )
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = { onShareServerQr(highlighted) },
                            modifier = Modifier.testTag("home_share_qr_button")
                        ) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("QR")
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            } else if (serverCount == 0 && !hasWarpAccount) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = scheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(R.string.home_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.home_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickActionCard(
                    label = stringResource(R.string.home_quick_clipboard),
                    icon = Icons.Rounded.ContentPaste,
                    testTag = "home_quick_clipboard_button",
                    onClick = onImportClipboard,
                    modifier = Modifier.weight(1f)
                )
                QuickActionCard(
                    label = stringResource(R.string.home_quick_qr),
                    icon = Icons.Rounded.QrCodeScanner,
                    testTag = "home_quick_qr_button",
                    onClick = onOpenQrScanner,
                    modifier = Modifier.weight(1f)
                )
                QuickActionCard(
                    label = stringResource(R.string.home_quick_sub),
                    icon = Icons.Rounded.RssFeed,
                    testTag = "home_quick_sources_button",
                    onClick = onNavigateToSources,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    if (showPathsSheet) {
        PathsTimelineSheet(
            timeline = vpnState.pathsTimeline,
            telemetry = vpnState.matrixTelemetry,
            onDismiss = { showPathsSheet = false }
        )
    }
}

@Composable
private fun MetricMini(
    label: String,
    value: String,
    icon: ImageVector? = null,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = valueColor,
            maxLines = 1
        )
    }
}

@Composable
private fun QuickActionCard(
    label: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatDuration(totalSec: Long): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%02d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1_048_576L -> "%.1f MB/s".format(bytesPerSec / 1_048_576f)
    bytesPerSec >= 1024L -> "${bytesPerSec / 1024L} KB/s"
    else -> "$bytesPerSec B/s"
}
