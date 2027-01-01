package com.nod.vpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nod.vpn.R
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.ui.components.ProtocolBadge
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily
import com.nod.vpn.ui.theme.NodAmber
import com.nod.vpn.ui.theme.NodCoral
import com.nod.vpn.ui.theme.NodJade
import com.nod.vpn.ui.viewmodel.NodUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(
    state: NodUiState,
    onTestAll: () -> Unit,
    onConnectServer: (ServerConfigEntity) -> Unit,
    onShareQr: (ServerConfigEntity) -> Unit,
    onDeleteServer: (ServerConfigEntity) -> Unit,
    onImportClipboard: () -> Unit,
    onScanQr: () -> Unit,
    onImportManual: (String) -> Unit,
    onGoSubscriptions: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddSheet by remember { mutableStateOf(false) }
    var showManualInput by remember { mutableStateOf(false) }
    var manualUri by remember { mutableStateOf("") }

    val preferredId = state.operatorPreferences
        .firstOrNull { it.operatorKey == state.currentOperator.key }
        ?.serverId

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.servers_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.servers_count, state.servers.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedButton(
                    onClick = onTestAll,
                    enabled = state.servers.isNotEmpty() && !state.isBatchTesting,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("servers_test_all_button"),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    if (state.isBatchTesting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = "${state.batchTestedCount}/${state.batchTotalCount}",
                            fontFamily = JetBrainsMonoFontFamily
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(text = stringResource(R.string.servers_test_all))
                    }
                }
            }

            if (state.isBatchTesting && state.batchTotalCount > 0) {
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { state.batchTestedCount.toFloat() / state.batchTotalCount.toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (state.servers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(52.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.servers_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.servers_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.servers, key = { it.id }) { server ->
                        val isActive = state.vpn.phase == VpnPhase.CONNECTED &&
                            state.vpn.activeServerId == server.id
                        val isPreferred = server.id == preferredId
                        ServerItemCard(
                            server = server,
                            isActive = isActive,
                            isPreferred = isPreferred,
                            onConnect = { onConnectServer(server) },
                            onShareQr = { onShareQr(server) },
                            onDelete = { onDeleteServer(server) }
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = {
                showManualInput = false
                showAddSheet = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp)
                .testTag("servers_add_fab"),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.servers_import)
            )
        }
    }

    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.servers_add_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (!showManualInput) {
                    ImportOptionRow(
                        icon = Icons.Rounded.ContentPasteGo,
                        title = stringResource(R.string.servers_import_clipboard),
                        subtitle = stringResource(R.string.servers_import_clipboard_desc),
                        testTag = "import_clipboard_option",
                        onClick = {
                            showAddSheet = false
                            onImportClipboard()
                        }
                    )
                    ImportOptionRow(
                        icon = Icons.Rounded.QrCodeScanner,
                        title = stringResource(R.string.servers_import_qr),
                        subtitle = stringResource(R.string.servers_import_qr_desc),
                        testTag = "import_qr_option",
                        onClick = {
                            showAddSheet = false
                            onScanQr()
                        }
                    )
                    ImportOptionRow(
                        icon = Icons.Rounded.Link,
                        title = stringResource(R.string.servers_import_sub),
                        subtitle = stringResource(R.string.servers_import_sub_desc),
                        testTag = "import_sub_option",
                        onClick = {
                            showAddSheet = false
                            onGoSubscriptions()
                        }
                    )
                    ImportOptionRow(
                        icon = Icons.Rounded.EditNote,
                        title = stringResource(R.string.servers_import_manual),
                        subtitle = stringResource(R.string.servers_manual_hint),
                        testTag = "import_manual_option",
                        onClick = { showManualInput = true }
                    )
                } else {
                    OutlinedTextField(
                        value = manualUri,
                        onValueChange = { manualUri = it },
                        label = { Text(stringResource(R.string.servers_manual_hint)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("manual_uri_input"),
                        minLines = 3,
                        maxLines = 6,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { showManualInput = false }) {
                            Text(stringResource(R.string.action_cancel))
                        }
                        Spacer(modifier = Modifier.size(8.dp))
                        Button(
                            onClick = {
                                onImportManual(manualUri)
                                manualUri = ""
                                showAddSheet = false
                            },
                            enabled = manualUri.isNotBlank(),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("manual_uri_save_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(stringResource(R.string.servers_manual_save))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerItemCard(
    server: ServerConfigEntity,
    isActive: Boolean,
    isPreferred: Boolean,
    onConnect: () -> Unit,
    onShareQr: () -> Unit,
    onDelete: () -> Unit
) {
    val borderColor = when {
        isActive -> NodJade.copy(alpha = 0.65f)
        isPreferred -> NodAmber.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    val delayText = when (val d = server.lastDelayMs) {
        null -> stringResource(R.string.servers_delay_untested)
        in 0..Long.MAX_VALUE -> "$d ms"
        else -> stringResource(R.string.servers_delay_failed)
    }
    val delayColor = when (val d = server.lastDelayMs) {
        null -> MaterialTheme.colorScheme.onSurfaceVariant
        in 0..600 -> NodJade
        in 601..1500 -> NodAmber
        else -> NodCoral
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("server_card_${server.id}"),
        shape = RoundedCornerShape(18.dp),
        color = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProtocolBadge(protocol = server.protocolEnum)
                    if (isPreferred) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = stringResource(R.string.operator_remembered_badge),
                            tint = NodAmber,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = delayText,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = if (server.lastDelayMs != null && server.lastDelayMs >= 0) {
                            JetBrainsMonoFontFamily
                        } else {
                            MaterialTheme.typography.labelMedium.fontFamily
                        }
                    ),
                    color = delayColor
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${server.address}:${server.port}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onConnect,
                        modifier = Modifier.testTag("server_connect_${server.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.servers_connect_cd),
                            tint = if (isActive) NodJade else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onShareQr,
                        modifier = Modifier.testTag("server_share_${server.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = stringResource(R.string.servers_share_cd),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("server_delete_${server.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.servers_delete_cd),
                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
