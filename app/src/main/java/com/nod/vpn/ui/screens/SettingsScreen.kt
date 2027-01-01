package com.nod.vpn.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nod.vpn.R
import com.nod.vpn.core.engine.BuildCoreCapabilities
import com.nod.vpn.data.settings.AppLanguage
import com.nod.vpn.data.settings.AppThemeMode
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.data.settings.RoutingProfile
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily
import com.nod.vpn.ui.viewmodel.InstalledAppItem
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: NodSettings,
    capabilities: BuildCoreCapabilities,
    loadInstalledApps: suspend () -> List<InstalledAppItem>,
    onThemeModeChange: (AppThemeMode) -> Unit,
    onLanguageChange: (AppLanguage) -> Unit,
    onRoutingProfileChange: (RoutingProfile) -> Unit,
    onAutoConnectChange: (Boolean) -> Unit,
    onAutoServerSelectionChange: (Boolean) -> Unit,
    onAutoEngineSelectionChange: (Boolean) -> Unit,
    onAutoSourceRefreshChange: (Boolean) -> Unit,
    onBatteryAwareChange: (Boolean) -> Unit,
    onDataSaverChange: (Boolean) -> Unit,
    onBackgroundSearchChange: (Boolean) -> Unit,
    onAutoReconnectChange: (Boolean) -> Unit,
    onKillSwitchHintChange: (Boolean) -> Unit,
    onConnectionTimeoutChange: (Int) -> Unit,
    onDnsServersChange: (String, String) -> Unit,
    onToggleExcludedPackage: (String) -> Unit,
    onUpdateDnsTunnel: (Boolean, String, String) -> Unit,
    onUpdateMirrors: (String) -> Unit,
    onOpenEngineManagement: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenAbout: () -> Unit,
    onClearOperatorMemory: () -> Unit,
    onClearAllData: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var showClearAllDialog by remember { mutableStateOf(false) }
    var showPerAppDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            SectionCard("ابزارها و صفحات مدیریت") {
                NavigationRow(
                    icon = Icons.Rounded.Memory,
                    title = "مدیریت موتورهای شبکه",
                    subtitle = "وضعیت واقعی، اولویت‌بندی و مجوز هر هسته",
                    testTag = "open_engine_management_button",
                    onClick = onOpenEngineManagement
                )
                NavigationRow(
                    icon = Icons.Rounded.BugReport,
                    title = "عیب‌یابی و تست دسترسی",
                    subtitle = "آزمایش اتصال تشخیصی و کپی گزارش امن",
                    testTag = "open_diagnostics_button",
                    onClick = onOpenDiagnostics
                )
                NavigationRow(
                    icon = Icons.Rounded.History,
                    title = "تاریخچه اتصال‌ها",
                    subtitle = "ثبت‌های محلی موفق و ناموفق بدون ارسال به سرور",
                    testTag = "open_history_button",
                    onClick = onOpenHistory
                )
                NavigationRow(
                    icon = Icons.Rounded.Info,
                    title = "درباره Nod",
                    subtitle = "معماری، حریم خصوصی و وضعیت واقعی هسته",
                    testTag = "open_about_button",
                    onClick = onOpenAbout
                )
            }
        }

        item {
            SectionCard("ظاهر و زبان") {
                Text("پوسته", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.labelFa) }
                        )
                    }
                }
                Text("زبان رابط کاربری", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguage.entries.forEach { lang ->
                        FilterChip(
                            selected = settings.language == lang,
                            onClick = { onLanguageChange(lang) },
                            label = { Text(lang.labelFa) }
                        )
                    }
                }
                if (settings.language == AppLanguage.EN) {
                    Text(
                        text = "نسخه اصلی رابط کاربری به فارسی (RTL) نوشته شده و نام برند همیشه Nod است.",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            SectionCard("اتوماسیون و هوشمندسازی") {
                ToggleRow("اتصال خودکار هنگام باز شدن برنامه", settings.autoConnectOnLaunch, onAutoConnectChange)
                ToggleRow("انتخاب خودکار بهترین سرور", settings.autoServerSelection, onAutoServerSelectionChange)
                ToggleRow("انتخاب خودکار موتور شبکه", settings.autoEngineSelection, onAutoEngineSelectionChange)
                ToggleRow("به‌روزرسانی خودکار منابع (WorkManager)", settings.autoSourceRefresh, onAutoSourceRefreshChange)
                ToggleRow("حالت بهینه باتری", settings.batteryAwareMode, onBatteryAwareChange)
                ToggleRow("جستجوی مسیر سریع‌تر در پس‌زمینه", settings.backgroundFasterSearch, onBackgroundSearchChange)
                ToggleRow("اتصال مجدد هنگام تغییر شبکه", settings.autoReconnectOnNetworkSwitch, onAutoReconnectChange)
                ToggleRow("حالت صرفه‌جویی داده", settings.dataSaver, onDataSaverChange)
            }
        }

        item {
            SectionCard("پروفایل مسیریابی") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RoutingProfile.entries.forEach { profile ->
                        FilterChip(
                            selected = settings.routingProfile == profile,
                            onClick = { onRoutingProfileChange(profile) },
                            label = { Text(profile.labelFa) }
                        )
                    }
                }
            }
        }

        item {
            var primaryDns by remember(settings.primaryDns) { mutableStateOf(settings.primaryDns) }
            var secondaryDns by remember(settings.secondaryDns) { mutableStateOf(settings.secondaryDns) }
            SectionCard("DNS و زمان انتظار اتصال") {
                Text(
                    text = "زمان انتظار هر آزمایش اتصال: ${settings.connectionTimeoutSeconds} ثانیه",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = settings.connectionTimeoutSeconds.toFloat(),
                    onValueChange = { onConnectionTimeoutChange(it.roundToInt()) },
                    valueRange = 3f..15f,
                    steps = 11,
                    modifier = Modifier.testTag("connection_timeout_slider")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = primaryDns,
                        onValueChange = { primaryDns = it },
                        label = { Text("DNS اصلی") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = secondaryDns,
                        onValueChange = { secondaryDns = it },
                        label = { Text("DNS جایگزین") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedButton(
                    onClick = { onDnsServersChange(primaryDns, secondaryDns) },
                    modifier = Modifier.testTag("save_dns_button")
                ) {
                    Text("ذخیره تنظیمات DNS")
                }
            }
        }

        item {
            SectionCard("تنظیمات سیستمی و Kill Switch") {
                ToggleRow("یادآوری Kill Switch اندروید", settings.killSwitchEnabled, onKillSwitchHintChange)
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تنظیمات VPN سیستم (Always-on / Block without VPN)")
                }
                OutlinedButton(
                    onClick = { showPerAppDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("per_app_tunneling_button")
                ) {
                    Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("تونل‌سازی انتخابی برنامه‌ها (${settings.excludedPackages.size} مستثنا)")
                }
            }
        }

        item {
            var mirrorText by remember(settings.customMirrors) { mutableStateOf(settings.customMirrors.joinToString("\n")) }
            SectionCard("آینه‌های سفارشی GitHub (اختیاری)") {
                OutlinedTextField(
                    value = mirrorText,
                    onValueChange = { mirrorText = it },
                    placeholder = { Text("https://mirror.example.com") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Nod هیچ پروکسی شخص ثالثی را به‌طور پنهانی تزریق نمی‌کند.",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant
                )
                OutlinedButton(onClick = { onUpdateMirrors(mirrorText) }) { Text("ذخیره آینه‌ها") }
            }
        }

        item {
            var domain by remember(settings.dnsTunnelDomain) { mutableStateOf(settings.dnsTunnelDomain) }
            var resolver by remember(settings.dnsTunnelResolver) { mutableStateOf(settings.dnsTunnelResolver) }
            SectionCard("حالت اضطراری تونل DNS (پیش‌فرض خاموش)") {
                Text(
                    text = "فقط برای شرایط نزدیک به قطع کامل و سرعت بسیار پایین (متنی). نیازمند باینری libdnstt.so و دامنه/ریزولور اختصاصی است.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant
                )
                ToggleRow("فعال‌سازی دستی Opt-In", settings.enableDnsTunnelOptIn) {
                    onUpdateDnsTunnel(it, domain, resolver)
                }
                OutlinedTextField(value = domain, onValueChange = { domain = it }, label = { Text("دامنه تونل") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = resolver, onValueChange = { resolver = it }, label = { Text("ریزولور") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = { onUpdateDnsTunnel(settings.enableDnsTunnelOptIn, domain, resolver) }) {
                    Text("ذخیره تنظیمات تونل DNS")
                }
            }
        }

        item {
            SectionCard(stringResource(R.string.privacy_title)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Rounded.PrivacyTip, contentDescription = null, tint = scheme.primary)
                    Text(
                        text = stringResource(R.string.privacy_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "Xray: ${capabilities.xrayVersion ?: "—"} • tun2socks: ${if (capabilities.tun2SocksAvailable) "OK" else "Missing"}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = scheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showLicensesDialog = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Gavel, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("مجوزها (GPL-3.0)")
                    }
                    OutlinedButton(onClick = onClearOperatorMemory, modifier = Modifier.weight(1f)) {
                        Text("پاک‌سازی حافظه")
                    }
                }
                Button(
                    onClick = { showClearAllDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.error, contentColor = scheme.onError),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clear_all_data_button")
                ) {
                    Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("پاک‌سازی کامل تمام داده‌ها")
                }
            }
        }
    }

    if (showPerAppDialog) {
        var apps by remember { mutableStateOf<List<InstalledAppItem>>(emptyList()) }
        LaunchedEffect(Unit) { apps = loadInstalledApps() }
        AlertDialog(
            onDismissRequest = { showPerAppDialog = false },
            title = { Text("برنامه‌های مستثنا از VPN") },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(apps, key = { it.packageName }) { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = item.packageName in settings.excludedPackages,
                                onCheckedChange = { onToggleExcludedPackage(item.packageName) }
                            )
                            Text(item.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPerAppDialog = false }) { Text(stringResource(R.string.qr_close)) }
            }
        )
    }

    if (showLicensesDialog) {
        AlertDialog(
            onDismissRequest = { showLicensesDialog = false },
            title = { Text("مجوزهای متن‌باز") },
            text = {
                Text(
                    text = "• Xray-core / AndroidLibXrayLite (MPL-2.0)\n" +
                        "• hev-socks5-tunnel (MIT)\n" +
                        "• ارجاع سایفون: shirokhorshid-android و psiphon-tunnel-core (GPL-3.0)\n" +
                        "• ارجاع تور: Guardian Project tor-android و IPtProxy\n" +
                        "• فونت Vazirmatn (OFL-1.1)\n" +
                        "• ZXing / CameraX (Apache-2.0)",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(onClick = { showLicensesDialog = false }) { Text(stringResource(R.string.qr_close)) }
            }
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text("پاک‌سازی کامل داده‌ها") },
            text = { Text("تمام سرورها، منابع، کلیدهای WARP، تاریخچه، نتایج اسکن لبه و حافظه اپراتورها از این دستگاه پاک می‌شوند.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.error),
                    onClick = { onClearAllData(); showClearAllDialog = false }
                ) { Text("پاک کردن همه") }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

@Composable
private fun NavigationRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
