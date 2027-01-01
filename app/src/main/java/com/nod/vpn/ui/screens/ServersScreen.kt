package com.nod.vpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nod.vpn.R
import com.nod.vpn.core.evaluation.EndpointGrade
import com.nod.vpn.core.evaluation.ServerEvaluationEngine
import com.nod.vpn.core.intelligence.EndpointIntelligence
import com.nod.vpn.data.edge.EdgeScanProgress
import com.nod.vpn.data.model.EdgeScanResultEntity
import com.nod.vpn.data.model.ServerConfigEntity
import com.nod.vpn.data.model.ServerReadinessState
import com.nod.vpn.ui.components.ProtocolBadge
import com.nod.vpn.ui.components.TagChip
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ServerFilter(val labelFa: String, val testTag: String) {
    ALL("همه", "filter_all_chip"),
    CONNECTABLE("قابل اتصال", "filter_connectable_chip"),
    FAVORITES("علاقه‌مندی‌ها", "filter_favorites_chip"),
    PINNED("پین‌شده", "filter_pinned_chip")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(
    servers: List<ServerConfigEntity>,
    activeServerId: Long?,
    isTestingAll: Boolean,
    edgeResults: List<EdgeScanResultEntity>,
    isScanningEdges: Boolean,
    edgeProgress: EdgeScanProgress?,
    onConnectServer: (ServerConfigEntity) -> Unit,
    onTogglePin: (ServerConfigEntity) -> Unit,
    onToggleFavorite: (ServerConfigEntity) -> Unit,
    onDeleteServer: (Long) -> Unit,
    onShareQr: (ServerConfigEntity) -> Unit,
    onTestAll: () -> Unit,
    onImportClipboard: () -> Unit,
    onImportManual: (String) -> Unit,
    onOpenQrScanner: () -> Unit,
    onNavigateToSources: () -> Unit,
    onExportBundle: () -> Unit,
    onImportBundle: () -> Unit,
    onStartEdgeScan: (manualIp: String, sni: String) -> Unit,
    onCancelEdgeScan: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(ServerFilter.ALL) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var showEdgeSheet by remember { mutableStateOf(false) }

    val filteredServers by remember(servers, searchQuery, activeFilter) {
        derivedStateOf {
            val q = searchQuery.trim().lowercase()
            servers.filter { entity ->
                val passesFilter = when (activeFilter) {
                    ServerFilter.ALL -> true
                    ServerFilter.CONNECTABLE -> entity.isUsable && ServerEvaluationEngine.evaluateEntity(entity).connectable
                    ServerFilter.FAVORITES -> entity.isFavorite
                    ServerFilter.PINNED -> entity.isPinned
                }
                val passesQuery = q.isEmpty() ||
                    entity.name.lowercase().contains(q) ||
                    entity.protocol.lowercase().contains(q) ||
                    entity.address.lowercase().contains(q) ||
                    EndpointIntelligence.extractDeclaredRegion(entity.name).lowercase().contains(q)
                passesFilter && passesQuery
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = stringResource(R.string.servers_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${filteredServers.size} از ${servers.size} سرور",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = { showEdgeSheet = true },
                    modifier = Modifier.testTag("open_edge_hunter_button")
                ) {
                    Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("لبه CF")
                }
                Button(
                    onClick = { showAddSheet = true },
                    modifier = Modifier.testTag("servers_add_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.servers_import))
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.servers_search_hint)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("servers_search_input"),
                shape = RoundedCornerShape(14.dp)
            )
            FilledTonalButton(
                onClick = onTestAll,
                enabled = !isTestingAll && servers.isNotEmpty(),
                modifier = Modifier.testTag("servers_test_all_button")
            ) {
                if (isTestingAll) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Rounded.Speed, contentDescription = "تست همه سرورها", modifier = Modifier.size(18.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ServerFilter.entries.forEach { filter ->
                FilterChip(
                    selected = activeFilter == filter,
                    onClick = { activeFilter = filter },
                    label = { Text(filter.labelFa) },
                    modifier = Modifier.testTag(filter.testTag)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (filteredServers.isEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 20.dp),
                colors = CardDefaults.cardColors(containerColor = scheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (servers.isEmpty()) stringResource(R.string.servers_empty_title) else "سروری با این فیلتر پیدا نشد",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (servers.isEmpty()) stringResource(R.string.servers_empty_body) else "فیلتر یا عبارت جستجو را تغییر دهید.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredServers, key = { it.id }) { server ->
                    ServerItemCard(
                        server = server,
                        isActive = server.id == activeServerId,
                        onClick = { onConnectServer(server) },
                        onTogglePin = { onTogglePin(server) },
                        onToggleFavorite = { onToggleFavorite(server) },
                        onShareQr = { onShareQr(server) },
                        onDelete = { onDeleteServer(server.id) }
                    )
                }
            }
        }
    }

    if (showAddSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = scheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(stringResource(R.string.servers_add_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                SheetActionRow(Icons.Rounded.ContentPaste, stringResource(R.string.servers_import_clipboard), stringResource(R.string.servers_import_clipboard_desc)) {
                    showAddSheet = false
                    onImportClipboard()
                }
                SheetActionRow(Icons.Rounded.QrCodeScanner, stringResource(R.string.servers_import_qr), stringResource(R.string.servers_import_qr_desc)) {
                    showAddSheet = false
                    onOpenQrScanner()
                }
                SheetActionRow(Icons.Rounded.Add, stringResource(R.string.servers_import_manual), stringResource(R.string.servers_manual_hint)) {
                    showAddSheet = false
                    showManualDialog = true
                }
                SheetActionRow(Icons.Rounded.ContentCopy, stringResource(R.string.servers_export_bundle), "کپی JSON برای ارسال به دوستان") {
                    showAddSheet = false
                    onExportBundle()
                }
                SheetActionRow(Icons.Rounded.ContentPaste, stringResource(R.string.servers_import_bundle), "دریافت از کلیپ‌بورد با بررسی ساختار") {
                    showAddSheet = false
                    onImportBundle()
                }
                TextButton(onClick = { showAddSheet = false; onNavigateToSources() }) {
                    Text(stringResource(R.string.servers_import_sub))
                }
            }
        }
    }

    if (showManualDialog) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text(stringResource(R.string.servers_import_manual)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text(stringResource(R.string.servers_manual_hint)) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_config_input")
                )
            },
            confirmButton = {
                Button(onClick = { onImportManual(text); showManualDialog = false }) {
                    Text(stringResource(R.string.servers_manual_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showEdgeSheet) {
        EdgeHunterSheet(
            edgeResults = edgeResults,
            isScanning = isScanningEdges,
            progress = edgeProgress,
            onStartScan = onStartEdgeScan,
            onCancel = onCancelEdgeScan,
            onDismiss = { showEdgeSheet = false }
        )
    }
}

@Composable
private fun ServerItemCard(
    server: ServerConfigEntity,
    isActive: Boolean,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShareQr: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val eval = remember(server) { ServerEvaluationEngine.evaluateEntity(server) }
    val declaredRegion = remember(server.name) { EndpointIntelligence.extractDeclaredRegion(server.name) }
    val timeFmt = remember { SimpleDateFormat("MM/dd HH:mm", Locale.US) }

    val gradeColor = when (eval.grade) {
        EndpointGrade.EXCELLENT -> scheme.primary
        EndpointGrade.GOOD -> scheme.secondary
        EndpointGrade.AVERAGE, EndpointGrade.UNSTABLE -> scheme.tertiary
        EndpointGrade.OFFLINE, EndpointGrade.UNSUPPORTED, EndpointGrade.AUTH_REQUIRED -> scheme.error
    }

    Surface(
        onClick = onClick,
        enabled = server.isUsable,
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) scheme.primaryContainer else scheme.surface,
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) scheme.primary else scheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("server_item_card_${server.id}")
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (server.isUsable) scheme.onSurface else scheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        ProtocolBadge(server.protocolEnum, unsupported = !server.isUsable)
                        if (!server.isUsable) {
                            TagChip(label = server.unsupportedReason ?: "UNSUPPORTED", accent = scheme.error)
                        } else {
                            TagChip(
                                label = if (eval.score > 0) "${eval.grade.labelFa} (${eval.score})" else eval.grade.labelFa,
                                accent = gradeColor
                            )
                            val readiness = server.effectiveReadiness()
                            val readinessColor = when (readiness) {
                                ServerReadinessState.READY -> scheme.primary
                                ServerReadinessState.PREPARING -> scheme.tertiary
                                ServerReadinessState.FAILED -> scheme.error
                                ServerReadinessState.NEEDS_RECHECK -> scheme.onSurfaceVariant
                            }
                            TagChip(label = readiness.labelFa, accent = readinessColor)
                            val delay = server.lastDelayMs
                            val delayLabel = when {
                                delay == null -> stringResource(R.string.servers_delay_untested)
                                delay < 0 -> stringResource(R.string.servers_delay_failed)
                                else -> "$delay ms"
                            }
                            Text(
                                text = delayLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = when {
                                    delay == null -> scheme.onSurfaceVariant
                                    delay < 0 -> scheme.error
                                    delay < 400 -> scheme.primary
                                    else -> scheme.tertiary
                                }
                            )
                            if (declaredRegion.isNotEmpty()) {
                                TagChip(label = declaredRegion, accent = scheme.secondary)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val lastTestText = server.lastTestedAt?.let { "تست: ${timeFmt.format(Date(it))}" } ?: "تست‌نشده"
                Text(
                    text = lastTestText,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant
                )
                Row {
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.testTag("server_favorite_button_${server.id}")
                    ) {
                        Icon(
                            imageVector = if (server.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                            contentDescription = "علاقه‌مندی",
                            tint = if (server.isFavorite) scheme.tertiary else scheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onTogglePin) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = stringResource(R.string.servers_pin_cd),
                            tint = if (server.isPinned) scheme.primary else scheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onShareQr) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = stringResource(R.string.servers_share_cd),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.servers_delete_cd),
                            tint = scheme.error.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EdgeHunterSheet(
    edgeResults: List<EdgeScanResultEntity>,
    isScanning: Boolean,
    progress: EdgeScanProgress?,
    onStartScan: (String, String) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    var manualIp by remember { mutableStateOf("") }
    var sni by remember { mutableStateOf("speed.cloudflare.com") }
    val scheme = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(stringResource(R.string.servers_edge_hunter), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                text = "اسکن محدود آی‌پی‌های رسمی Cloudflare با سنجش هندشیک TLS و پشتیبانی HTTP/2 (ALPN h2) برای همین اپراتور.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = sni,
                onValueChange = { sni = it },
                label = { Text("SNI / دامنه") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = manualIp,
                onValueChange = { manualIp = it },
                label = { Text("آی‌پی دستی اختیاری (جداشده با کاما)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (isScanning && progress != null) {
                LinearProgressIndicator(
                    progress = { progress.completed.toFloat() / progress.total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "بررسی ${progress.completed} از ${progress.total} • پاسخگو: ${progress.reachableCount}" +
                        (progress.bestMs?.let { " • بهترین: $it ms" } ?: ""),
                    style = MaterialTheme.typography.labelMedium
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onStartScan(manualIp, sni) },
                    enabled = !isScanning,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("edge_scan_start_button")
                ) {
                    Text("شروع اسکن")
                }
                if (isScanning) {
                    OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                }
            }

            if (edgeResults.isNotEmpty()) {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                    items(edgeResults.take(15), key = { "${it.ip}:${it.port}:${it.operatorKey}" }) { r ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${r.ip}:${r.port}",
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (r.h2Reachable) TagChip("h2", scheme.primary)
                                Text(
                                    text = "${r.handshakeMs} ms",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = scheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
