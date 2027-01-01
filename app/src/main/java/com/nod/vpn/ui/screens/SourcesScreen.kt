package com.nod.vpn.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nod.vpn.R
import com.nod.vpn.core.discovery.DiscoveryPhase
import com.nod.vpn.core.discovery.DiscoveryStatus
import com.nod.vpn.core.engine.BuildCoreCapabilities
import com.nod.vpn.data.model.SubscriptionEntity
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.data.settings.WarpAccount
import com.nod.vpn.ui.components.TagChip
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SourcesScreen(
    sources: List<SubscriptionEntity>,
    settings: NodSettings,
    capabilities: BuildCoreCapabilities,
    discoveryStatus: DiscoveryStatus,
    warpAccount: WarpAccount?,
    isRefreshing: Boolean,
    isRegisteringWarp: Boolean,
    onAddSource: (name: String, url: String, mirrorGroup: String) -> Unit,
    onToggleSource: (Long, Boolean) -> Unit,
    onRefreshSource: (Long) -> Unit,
    onRefreshAll: () -> Unit,
    onDeleteSource: (Long, Boolean) -> Unit,
    onRegisterWarp: () -> Unit,
    onClearWarp: () -> Unit,
    onSavePsiphonOverrides: (ip: String, sni: String) -> Unit,
    onSaveTorBridges: (String) -> Unit,
    onSaveWorkerEndpoint: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var showAddDialog by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<SubscriptionEntity?>(null) }
    val dateFmt = remember { SimpleDateFormat("MM/dd HH:mm", Locale.US) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.sources_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = onRefreshAll,
                        enabled = !isRefreshing,
                        modifier = Modifier.testTag("sources_refresh_all_button")
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "همگام‌سازی همه", modifier = Modifier.size(18.dp))
                        }
                    }
                    Button(
                        onClick = { showAddDialog = true },
                        modifier = Modifier.testTag("sources_add_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("افزودن")
                    }
                }
            }
        }

        // Nod Discovery Engine banner
        item {
            val accent = when (discoveryStatus.phase) {
                DiscoveryPhase.READY -> scheme.primary
                DiscoveryPhase.DEGRADED -> scheme.tertiary
                DiscoveryPhase.ERROR -> scheme.error
                else -> scheme.secondary
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = accent)
                        Text("Nod Discovery Engine", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.weight(1f))
                        TagChip(discoveryStatus.phase.labelFa, accent)
                    }
                    Text(
                        text = "منابع سالم: ${discoveryStatus.healthySources}/${discoveryStatus.totalSources} • " +
                            "کشف‌شده: ${discoveryStatus.discoveredEndpoints} • تاییدشده: ${discoveryStatus.validatedConnectable}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                    val lastSyncLabel = discoveryStatus.lastSyncEpochMs?.let {
                        "آخرین همگام‌سازی: ${dateFmt.format(Date(it))}"
                    } ?: "هنوز همگام‌سازی انجام نشده است"
                    Text(lastSyncLabel, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                    if (!discoveryStatus.lastError.isNullOrBlank()) {
                        Text(discoveryStatus.lastError, style = MaterialTheme.typography.labelSmall, color = scheme.error)
                    }
                    OutlinedButton(
                        onClick = onRefreshAll,
                        enabled = !isRefreshing,
                        modifier = Modifier.testTag("sources_sync_now_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("همگام‌سازی و اعتبارسنجی اکنون")
                    }
                }
            }
        }

        // WARP Engine card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, scheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = scheme.primary)
                        Text("Cloudflare WARP", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.weight(1f))
                        TagChip(
                            label = if (warpAccount != null) "ثبت‌شده" else "آماده ثبت",
                            accent = if (warpAccount != null) scheme.primary else scheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = if (warpAccount != null) {
                            "کلیدهای X25519 به‌صورت رمزنگاری‌شده (AES-256-GCM) ذخیره شده‌اند. Endpoint: ${warpAccount.endpointHost}:${warpAccount.endpointPort}"
                        } else {
                            "ثبت‌نام دستگاه رایگان روی سرور Cloudflare بدون نیاز به سرور شخصی. کلید خصوصی هرگز از دستگاه خارج نمی‌شود."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onRegisterWarp,
                            enabled = !isRegisteringWarp,
                            modifier = Modifier.testTag("warp_register_button")
                        ) {
                            if (isRegisteringWarp) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(if (warpAccount != null) "ثبت کلید جدید" else "ثبت‌نام رایگان WARP")
                        }
                        if (warpAccount != null) {
                            OutlinedButton(onClick = onClearWarp) { Text("حذف کلید") }
                        }
                    }
                }
            }
        }

        // Psiphon CDN override card
        item {
            var psIp by remember(settings.psiphonManualIp) { mutableStateOf(settings.psiphonManualIp) }
            var psSni by remember(settings.psiphonManualSni) { mutableStateOf(settings.psiphonManualSni) }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, scheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.VpnKey, contentDescription = null, tint = scheme.secondary)
                        Text("سایفون (GPL-3.0)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.weight(1f))
                        TagChip(
                            label = if (capabilities.psiphonAvailable) "فعال" else "UNSUPPORTED_BY_CORE",
                            accent = if (capabilities.psiphonAvailable) scheme.primary else scheme.error
                        )
                    }
                    Text(
                        text = if (capabilities.psiphonAvailable) {
                            "ارجاع به shirokhorshid-android / psiphon-tunnel-core"
                        } else {
                            "هسته psiphon-tunnel-core در این بیلد گنجانده نشده است. هیچ لیست سرور یا کلید جعلی استفاده نمی‌شود."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = psIp,
                            onValueChange = { psIp = it },
                            label = { Text("IP لبه دستی") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = psSni,
                            onValueChange = { psSni = it },
                            label = { Text("SNI دستی") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedButton(onClick = { onSavePsiphonOverrides(psIp, psSni) }) {
                        Text("ذخیره تنظیمات سایفون")
                    }
                }
            }
        }

        // Tor Bridges card
        item {
            var bridges by remember(settings.torCustomBridges) { mutableStateOf(settings.torCustomBridges) }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, scheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Security, contentDescription = null, tint = scheme.tertiary)
                        Text("تور (Snowflake / obfs4 / WebTunnel)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    TagChip(
                        label = if (capabilities.torAvailable) "آماده در بیلد" else "UNSUPPORTED_BY_CORE",
                        accent = if (capabilities.torAvailable) scheme.primary else scheme.error
                    )
                    OutlinedTextField(
                        value = bridges,
                        onValueChange = { bridges = it },
                        label = { Text("پل‌های سفارشی (اختیاری)") },
                        placeholder = { Text("obfs4 ... یا webtunnel ...") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = { onSaveTorBridges(bridges) }) {
                        Text("ذخیره پل‌ها")
                    }
                }
            }
        }

        // Optional CF Worker/Pages endpoint
        item {
            var worker by remember(settings.cfWorkerEndpoint) { mutableStateOf(settings.cfWorkerEndpoint) }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, scheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("نقطه پایانی CF Worker / Tunnel (اختیاری)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = worker,
                        onValueChange = { worker = it },
                        placeholder = { Text("https://example.workers.dev") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = { onSaveWorkerEndpoint(worker) }) {
                        Text("ذخیره آدرس Worker")
                    }
                }
            }
        }

        item {
            Text(
                text = "فهرست منابع اشتراک (${sources.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        items(sources, key = { it.id }) { sub ->
            SourceRowCard(
                sub = sub,
                onToggleEnabled = { onToggleSource(sub.id, it) },
                onRefresh = { onRefreshSource(sub.id) },
                onDelete = { deleteTarget = sub }
            )
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var mirrorGroup by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(stringResource(R.string.subs_add)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.subs_name_label)) }, singleLine = true)
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text(stringResource(R.string.subs_url_label)) }, singleLine = true)
                    OutlinedTextField(value = mirrorGroup, onValueChange = { mirrorGroup = it }, label = { Text(stringResource(R.string.subs_mirror_label)) }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = { onAddSource(name, url, mirrorGroup); showAddDialog = false }) {
                    Text(stringResource(R.string.subs_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.subs_delete_confirm_title)) },
            text = { Text(stringResource(R.string.subs_delete_confirm_body)) },
            confirmButton = {
                Button(onClick = { onDeleteSource(target.id, true); deleteTarget = null }) {
                    Text(stringResource(R.string.subs_delete_with_configs))
                }
            },
            dismissButton = {
                TextButton(onClick = { onDeleteSource(target.id, false); deleteTarget = null }) {
                    Text(stringResource(R.string.subs_delete_only_sub))
                }
            }
        )
    }
}

@Composable
private fun SourceRowCard(
    sub: SubscriptionEntity,
    onToggleEnabled: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val dateFmt = remember { SimpleDateFormat("MM/dd HH:mm", Locale.US) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = scheme.surface),
        border = BorderStroke(1.dp, scheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sub.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = sub.url,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(checked = sub.enabled, onCheckedChange = onToggleEnabled)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    TagChip("${sub.serverCount} سرور", scheme.primary)
                    TagChip("موفق ${sub.successFetchCount} / خطا ${sub.failureCount}", if (sub.failureCount > 0) scheme.tertiary else scheme.secondary)
                    if (!sub.etag.isNullOrBlank()) TagChip("ETag", scheme.secondary)
                }
                Row {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.subs_refresh_cd), modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.subs_delete_cd), tint = scheme.error, modifier = Modifier.size(20.dp))
                    }
                }
            }
            val timeTxt = sub.lastSuccessAt?.let { "آخرین دریافت موفق: ${dateFmt.format(Date(it))}" } ?: "تست‌نشده"
            Text(timeTxt, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            if (!sub.lastError.isNullOrBlank()) {
                Text(
                    text = "خطا: ${sub.lastError}",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.error,
                    maxLines = 2
                )
            }
        }
    }
}
