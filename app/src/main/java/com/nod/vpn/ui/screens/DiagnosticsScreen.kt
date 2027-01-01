package com.nod.vpn.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nod.vpn.core.diagnostics.BottleneckType
import com.nod.vpn.core.diagnostics.TunnelPerformanceReport
import com.nod.vpn.core.engine.BuildCoreCapabilities
import com.nod.vpn.data.diagnostics.ReachabilityProbeItem
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.data.model.VpnRuntimeState
import com.nod.vpn.ui.components.TagChip
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily

@Composable
fun DiagnosticsScreen(
    capabilities: BuildCoreCapabilities,
    vpnState: VpnRuntimeState,
    probes: List<ReachabilityProbeItem>,
    isProbing: Boolean,
    tunnelPerformance: TunnelPerformanceReport? = null,
    isBenchmarkingPerformance: Boolean = false,
    onRunProbes: () -> Unit,
    onRunPerformanceBenchmark: () -> Unit = {},
    onCopyReport: () -> Unit,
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
                IconButton(onClick = onBack, modifier = Modifier.testTag("diagnostics_back_button")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "بازگشت")
                }
                Text("عیب‌یابی و تست دسترسی", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("وضعیت هسته‌های بومی", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    DiagRow("Xray-core (libv2ray.aar)", if (capabilities.xrayAvailable) "موجود (${capabilities.xrayVersion ?: "—"})" else "ناموجود", capabilities.xrayAvailable)
                    DiagRow("tun2socks (hev-socks5-tunnel)", if (capabilities.tun2SocksAvailable) "موجود" else "ناموجود", capabilities.tun2SocksAvailable)
                    DiagRow("Psiphon (GPL-3.0)", if (capabilities.psiphonAvailable) "موجود" else "UNSUPPORTED_BY_CORE", capabilities.psiphonAvailable)
                    DiagRow("Tor (tor-android + IPtProxy)", if (capabilities.torAvailable) "موجود" else "UNSUPPORTED_BY_CORE", capabilities.torAvailable)
                    DiagRow("تعداد تعویض مسیر در این نشست", vpnState.failoverCount.toString(), true)
                    DiagRow("مسیرهای آزمایش‌شده", vpnState.matrixTelemetry.probedThisSession.toString(), true)
                }
            }
        }

        item {
            val snap = vpnState.networkSnapshot
            Card(
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("هوش شبکه (داخلی / بین‌الملل)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (snap == null) {
                        Text(
                            text = "برای ارزیابی واقعی اینترنت داخلی، بین‌الملل و سلامت DNS، «شروع آزمایش» را بزنید.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant
                        )
                    } else {
                        DiagRow("محیط تشخیص‌داده‌شده", snap.environment.labelFa, snap.globalInternetReachable || snap.intranetReachable)
                        DiagRow("نوع شبکه", snap.transport.labelFa, snap.hasActiveInterface)
                        DiagRow("اینترنت داخلی ایران", if (snap.intranetReachable) "در دسترس (${snap.intranetLatencyMs ?: 0} ms)" else "غیرقابل‌دسترس", snap.intranetReachable)
                        DiagRow("اینترنت بین‌الملل", if (snap.globalInternetReachable) "در دسترس (${snap.globalLatencyMs ?: 0} ms)" else "غیرقابل‌دسترس", snap.globalInternetReachable)
                        DiagRow("سلامت DNS", when {
                            snap.dnsPoisonDetected -> "DNS آلوده/فیلترشده"
                            snap.dnsHealthy -> "سالم"
                            else -> "ناموفق"
                        }, snap.dnsHealthy && !snap.dnsPoisonDetected)
                    }
                    if (vpnState.diagnosticCause != com.nod.vpn.core.diagnostics.DiagnosticCause.NONE) {
                        DiagRow("آخرین علت خطا", vpnState.diagnosticCause.labelFa, false)
                        Text(
                            text = vpnState.diagnosticCause.recommendationFa,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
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
                    Text("تحلیل عملکرد و گلوگاه داخل تونل", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "اندازه‌گیری واقعی TTFB، سرعت دانلود و آپلود، اتلاف بسته و دسترسی گوگل و اینستاگرام از داخل تونل فعال.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onRunPerformanceBenchmark,
                        enabled = !isBenchmarkingPerformance && vpnState.phase == VpnPhase.CONNECTED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("diag_benchmark_button")
                    ) {
                        if (isBenchmarkingPerformance) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = scheme.onPrimary)
                        } else {
                            Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (vpnState.phase == VpnPhase.CONNECTED) "تست سرعت و عملکرد واقعی" else "ابتدا به VPN متصل شوید"
                        )
                    }
                    if (tunnelPerformance != null) {
                        DiagRow(
                            label = "گلوگاه تشخیص‌داده‌شده",
                            value = tunnelPerformance.bottleneck.labelFa,
                            ok = tunnelPerformance.bottleneck == BottleneckType.HEALTHY
                        )
                        Text(
                            text = tunnelPerformance.bottleneck.summaryFa,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                        DiagRow(
                            label = "TTFB میانه",
                            value = if (tunnelPerformance.ttfbMs > 0) "${tunnelPerformance.ttfbMs} ms" else "ناموفق",
                            ok = tunnelPerformance.ttfbMs in 1..1500
                        )
                        DiagRow(
                            label = "سرعت دانلود واقعی",
                            value = formatThroughput(tunnelPerformance.downloadBps),
                            ok = tunnelPerformance.downloadBps >= 250_000L
                        )
                        DiagRow(
                            label = "سرعت آپلود واقعی",
                            value = formatThroughput(tunnelPerformance.uploadBps),
                            ok = tunnelPerformance.uploadBps >= 80_000L
                        )
                        DiagRow(
                            label = "اتلاف بسته / نوسان",
                            value = "${tunnelPerformance.packetLossPct.toInt()}% • ${tunnelPerformance.jitterMs} ms",
                            ok = tunnelPerformance.packetLossPct < 15f
                        )
                        DiagRow(
                            label = "امتیاز پایداری",
                            value = "${tunnelPerformance.stabilityScore}/100",
                            ok = tunnelPerformance.stabilityScore >= 60
                        )
                        tunnelPerformance.destinationChecks.forEach { dest ->
                            DiagRow(
                                label = dest.name,
                                value = if (dest.reachable) "${dest.ttfbMs} ms (${dest.httpCode})" else dest.note,
                                ok = dest.reachable
                            )
                        }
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
                    Text("آزمایش‌های دسترسی شبکه", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "این آزمایش‌ها صرفاً تشخیصی هستند و به معنای برقرار بودن تونل VPN نیستند.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRunProbes,
                            enabled = !isProbing,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("diag_run_probes_button")
                        ) {
                            if (isProbing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("شروع آزمایش")
                        }
                        Button(
                            onClick = onCopyReport,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("diag_copy_report_button")
                        ) {
                            Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("کپی گزارش امن")
                        }
                    }
                }
            }
        }

        items(probes, key = { it.label }) { item ->
            Card(
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(item.label, style = MaterialTheme.typography.bodyLarge)
                    TagChip(
                        label = if (item.reachable) "${item.latencyMs} ms" else item.note,
                        accent = if (item.reachable) scheme.primary else scheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String, ok: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
            color = if (ok) scheme.primary else scheme.error
        )
    }
}

private fun formatThroughput(bytesPerSec: Long): String = when {
    bytesPerSec <= 0L -> "سنجش‌نشده"
    bytesPerSec >= 1_048_576L -> "%.2f MB/s".format(bytesPerSec / 1_048_576f)
    bytesPerSec >= 1024L -> "${bytesPerSec / 1024L} KB/s"
    else -> "$bytesPerSec B/s"
}
