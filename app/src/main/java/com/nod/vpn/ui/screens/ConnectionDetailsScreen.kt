package com.nod.vpn.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nod.vpn.data.model.OperatorInfo
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.data.model.VpnRuntimeState
import com.nod.vpn.ui.components.SpeedSparkline
import com.nod.vpn.ui.components.TagChip
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily

@Composable
fun ConnectionDetailsScreen(
    vpnState: VpnRuntimeState,
    operator: OperatorInfo,
    onBack: () -> Unit
) {
    BackHandler { onBack() }
    val scheme = MaterialTheme.colorScheme

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("conn_details_back_button")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "بازگشت")
                }
                Text("جزئیات اتصال", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(
                    1.dp,
                    if (vpnState.phase == VpnPhase.CONNECTED) scheme.primary.copy(alpha = 0.45f) else scheme.outlineVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("وضعیت فعلی", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        TagChip(
                            label = when (vpnState.phase) {
                                VpnPhase.CONNECTED -> "متصل (HTTP 204)"
                                VpnPhase.UNSTABLE -> "اتصال ناپایدار"
                                VpnPhase.CONNECTING -> "در حال راستی‌آزمایی"
                                VpnPhase.TESTING -> "در حال جستجو"
                                VpnPhase.SWITCHING -> "تعویض مسیر"
                                VpnPhase.ERROR -> "خطا"
                                VpnPhase.DISCONNECTED -> "قطع"
                            },
                            accent = when (vpnState.phase) {
                                VpnPhase.CONNECTED -> scheme.primary
                                VpnPhase.UNSTABLE -> scheme.tertiary
                                VpnPhase.ERROR -> scheme.error
                                VpnPhase.DISCONNECTED -> scheme.onSurfaceVariant
                                else -> scheme.secondary
                            }
                        )
                    }
                    DetailRow("شبکه / اپراتور", operator.displayName)
                    vpnState.networkSnapshot?.let { snap ->
                        DetailRow("وضعیت محیط شبکه", snap.environment.labelFa)
                        DetailRow("نوع ارتباط", snap.transport.labelFa)
                        DetailRow("اینترنت داخلی ایران", if (snap.intranetReachable) "در دسترس (${snap.intranetLatencyMs ?: 0} ms)" else "غیرقابل‌دسترس")
                        DetailRow("اینترنت بین‌الملل", if (snap.globalInternetReachable) "در دسترس (${snap.globalLatencyMs ?: 0} ms)" else "غیرقابل‌دسترس")
                        DetailRow("سلامت DNS", if (snap.dnsPoisonDetected) "آلوده / فیلترشده" else if (snap.dnsHealthy) "سالم" else "ناموفق")
                    }
                    DetailRow("موتور فعال", vpnState.activeEngineId ?: "—")
                    DetailRow("مسیر / سرور", vpnState.activeServerName ?: "—")
                    DetailRow("برچسب مسیر", vpnState.activePathTag ?: "—")
                    DetailRow("پروتکل", vpnState.activeProtocol?.label ?: "—")
                    DetailRow("تاخیر (پینگ)", vpnState.activeDelayMs?.let { "$it ms" } ?: "—")
                    DetailRow("نسخه هسته Xray", vpnState.coreVersion ?: "—")
                    DetailRow("تعداد تعویض خودکار", vpnState.failoverCount.toString())
                    if (vpnState.diagnosticCause != com.nod.vpn.core.diagnostics.DiagnosticCause.NONE) {
                        DetailRow("علت تشخیص‌داده‌شده", vpnState.diagnosticCause.labelFa)
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("نمودار ترافیک زنده", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        DetailMini("دریافت", formatBytesPerSec(vpnState.rxBytesPerSec))
                        DetailMini("ارسال", formatBytesPerSec(vpnState.txBytesPerSec))
                        DetailMini("بررسی‌شده", vpnState.matrixTelemetry.probedThisSession.toString())
                    }
                    SpeedSparkline(samples = vpnState.speedHistory, lineColor = scheme.primary)
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily), color = scheme.onSurface)
    }
}

@Composable
private fun DetailMini(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily), color = MaterialTheme.colorScheme.primary)
    }
}

private fun formatBytesPerSec(bytesPerSec: Long): String = when {
    bytesPerSec >= 1_048_576L -> "%.1f MB/s".format(bytesPerSec / 1_048_576f)
    bytesPerSec >= 1024L -> "${bytesPerSec / 1024L} KB/s"
    else -> "$bytesPerSec B/s"
}
