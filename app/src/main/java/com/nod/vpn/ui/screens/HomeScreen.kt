package com.nod.vpn.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nod.vpn.R
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.ui.components.ConnectOrb
import com.nod.vpn.ui.components.ProtocolBadge
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily
import com.nod.vpn.ui.theme.NodAmber
import com.nod.vpn.ui.theme.NodBackground
import com.nod.vpn.ui.theme.NodCoral
import com.nod.vpn.ui.theme.NodJade
import com.nod.vpn.ui.theme.NodSky
import com.nod.vpn.ui.viewmodel.NodUiState

@Composable
fun HomeScreen(
    state: NodUiState,
    onConnectToggle: () -> Unit,
    onImportClipboard: () -> Unit,
    onScanQr: () -> Unit,
    onGoSubscriptions: () -> Unit,
    onShareQr: (ServerConfigEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val vpn = state.vpn
    val accent = when (vpn.phase) {
        VpnPhase.CONNECTED -> NodJade
        VpnPhase.TESTING, VpnPhase.CONNECTING -> NodSky
        VpnPhase.SWITCHING -> NodAmber
        VpnPhase.ERROR -> NodCoral
        VpnPhase.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val statusTitle = when (vpn.phase) {
        VpnPhase.DISCONNECTED -> stringResource(R.string.status_disconnected)
        VpnPhase.TESTING -> if (vpn.totalToTest > 0) {
            stringResource(R.string.status_testing_progress, vpn.testedCount, vpn.totalToTest)
        } else {
            stringResource(R.string.status_testing)
        }
        VpnPhase.CONNECTING -> stringResource(
            R.string.status_connecting,
            vpn.activeServerName.orEmpty().ifEmpty { "…" }
        )
        VpnPhase.CONNECTED -> stringResource(R.string.status_connected)
        VpnPhase.SWITCHING -> stringResource(R.string.status_switching)
        VpnPhase.ERROR -> vpn.errorMessage ?: stringResource(R.string.status_error)
    }

    val highlightedServer = state.activeServer ?: state.preferredServerForCurrentOperator

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        accent.copy(alpha = if (vpn.phase == VpnPhase.DISCONNECTED) 0.04f else 0.12f),
                        NodBackground,
                        NodBackground
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
                .align(Alignment.TopCenter)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Brand & Real Operator Chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.app_subtitle),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (state.currentOperator.isWifi) {
                                Icons.Rounded.Wifi
                            } else {
                                Icons.Rounded.CellTower
                            },
                            contentDescription = null,
                            tint = if (vpn.phase == VpnPhase.CONNECTED) NodJade else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = state.currentOperator.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(34.dp))

            // Primary hero Connect button
            ConnectOrb(
                phase = vpn.phase,
                onClick = onConnectToggle
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Clear status headline
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = statusTitle,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (vpn.phase == VpnPhase.ERROR) NodCoral else MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Live metrics strip when connected
            AnimatedVisibility(
                visible = vpn.phase == VpnPhase.CONNECTED,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, NodJade.copy(alpha = 0.28f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp, horizontal = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MetricColumn(
                            label = stringResource(R.string.home_latency_label),
                            value = vpn.activeDelayMs?.let { "$it ms" } ?: "—",
                            valueColor = NodJade,
                            mono = true
                        )
                        HorizontalDivider(
                            modifier = Modifier
                                .height(28.dp)
                                .padding(horizontal = 4.dp),
                            thickness = 0.dp,
                            color = Color.Transparent
                        )
                        MetricColumn(
                            label = stringResource(R.string.home_protocol_label),
                            value = vpn.activeProtocol?.label ?: "—",
                            valueColor = MaterialTheme.colorScheme.onSurface,
                            mono = true
                        )
                        MetricColumn(
                            label = stringResource(R.string.home_failover_label),
                            value = vpn.failoverCount.toString(),
                            valueColor = if (vpn.failoverCount > 0) NodAmber else MaterialTheme.colorScheme.onSurface,
                            mono = true
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            if (highlightedServer != null) {
                val isActive = vpn.phase == VpnPhase.CONNECTED && vpn.activeServerId == highlightedServer.id
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = null,
                                    tint = if (isActive) NodJade else NodAmber,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (isActive) {
                                        stringResource(R.string.home_active_server)
                                    } else {
                                        stringResource(R.string.home_preferred_server)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            ProtocolBadge(protocol = highlightedServer.protocolEnum)
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = highlightedServer.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${highlightedServer.address}:${highlightedServer.port}",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            IconButton(
                                onClick = { onShareQr(highlightedServer) },
                                modifier = Modifier.testTag("home_share_qr_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCode2,
                                    contentDescription = stringResource(R.string.home_share_qr),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            } else if (state.servers.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = stringResource(R.string.home_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.home_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            QuickImportButton(
                                label = stringResource(R.string.home_quick_clipboard),
                                icon = Icons.Rounded.ContentPasteGo,
                                onClick = onImportClipboard,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("home_quick_clipboard_button")
                            )
                            QuickImportButton(
                                label = stringResource(R.string.home_quick_qr),
                                icon = Icons.Rounded.QrCodeScanner,
                                onClick = onScanQr,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("home_quick_qr_button")
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        QuickImportButton(
                            label = stringResource(R.string.home_quick_sub),
                            icon = Icons.Rounded.Link,
                            onClick = onGoSubscriptions,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("home_quick_sub_button")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun MetricColumn(
    label: String,
    value: String,
    valueColor: Color,
    mono: Boolean
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                fontFamily = if (mono) JetBrainsMonoFontFamily else MaterialTheme.typography.titleMedium.fontFamily
            ),
            color = valueColor
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun QuickImportButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        contentPadding = PaddingValues(horizontal = 12.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.size(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
