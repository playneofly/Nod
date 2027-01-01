package com.nod.vpn.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.unit.sp
import com.nod.vpn.R
import com.nod.vpn.core.diagnostics.DiagnosticCause
import com.nod.vpn.core.engine.PreparationProgressState
import com.nod.vpn.core.intelligence.AUTO_COUNTRY_CODE
import com.nod.vpn.core.intelligence.CountryOption
import com.nod.vpn.core.intelligence.EndpointIntelligence
import com.nod.vpn.core.network.NetworkEnvironment
import com.nod.vpn.data.model.OperatorInfo
import com.nod.vpn.data.model.VpnPhase
import com.nod.vpn.data.model.VpnRuntimeState
import com.nod.vpn.ui.components.ConnectOrb
import com.nod.vpn.ui.components.SpeedSparkline
import com.nod.vpn.ui.components.TagChip
import com.nod.vpn.ui.theme.JetBrainsMonoFontFamily
import kotlinx.coroutines.delay

/**
 * Clean, zero-config, Geph-style Home Screen:
 * One Connect button + Country picker + Server Preparation + Real verified Exit IP & speed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vpnState: VpnRuntimeState,
    operator: OperatorInfo,
    isRefreshingLocations: Boolean,
    selectedCountryCode: String,
    countryOptions: List<CountryOption>,
    preparationProgress: PreparationProgressState = PreparationProgressState(),
    onConnectClick: () -> Unit,
    onSelectCountry: (String) -> Unit,
    onRefreshLocations: () -> Unit,
    onPrepareServers: () -> Unit = {}
) {
    val scheme = MaterialTheme.colorScheme
    var showCountrySheet by remember { mutableStateOf(false) }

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

    val normalizedCountry = selectedCountryCode.trim().uppercase().ifBlank { AUTO_COUNTRY_CODE }
    val selectedCountryMeta = remember(normalizedCountry) {
        if (normalizedCountry == AUTO_COUNTRY_CODE) null else EndpointIntelligence.countryByCode(normalizedCountry)
    }
    val selectedOption = remember(countryOptions, normalizedCountry) {
        countryOptions.firstOrNull { it.info.code == normalizedCountry }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Minimal header: Nod brand mark + operator pill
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

            Spacer(modifier = Modifier.height(34.dp))

            // Hero single Connect button
            ConnectOrb(phase = vpnState.phase, onClick = onConnectClick)

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = statusText,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = statusColor,
                textAlign = TextAlign.Center
            )

            // Network environment chip (only concise real-time signal)
            val snap = vpnState.networkSnapshot
            if (snap != null) {
                Spacer(modifier = Modifier.height(10.dp))
                val envColor = when (snap.environment) {
                    NetworkEnvironment.GLOBAL_INTERNET -> scheme.primary
                    NetworkEnvironment.IRAN_INTRANET_ONLY -> scheme.tertiary
                    NetworkEnvironment.OFFLINE,
                    NetworkEnvironment.DNS_FAILURE,
                    NetworkEnvironment.CAPTIVE_PORTAL_OR_RESTRICTED -> scheme.error
                    else -> scheme.secondary
                }
                TagChip(label = snap.environment.labelFa, accent = envColor)
            }

            Spacer(modifier = Modifier.height(26.dp))

            // Primary Country Selector card right on the Home screen
            Surface(
                onClick = { showCountrySheet = true },
                shape = RoundedCornerShape(18.dp),
                color = scheme.surface,
                border = BorderStroke(
                    width = 1.dp,
                    color = when {
                        vpnState.phase == VpnPhase.CONNECTED -> scheme.primary.copy(alpha = 0.55f)
                        normalizedCountry != AUTO_COUNTRY_CODE -> scheme.secondary.copy(alpha = 0.55f)
                        else -> scheme.outlineVariant
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .testTag("home_country_selector_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selectedCountryMeta != null) {
                        Text(text = selectedCountryMeta.flag, fontSize = 28.sp)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "موقعیت مکانی",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                        val title = when {
                            normalizedCountry == AUTO_COUNTRY_CODE -> "خودکار (سریع‌ترین کشور)"
                            selectedCountryMeta != null -> selectedCountryMeta.nameFa
                            else -> normalizedCountry
                        }
                        val sub = when {
                            isRefreshingLocations && countryOptions.isEmpty() -> "در حال دریافت کشورها…"
                            normalizedCountry == AUTO_COUNTRY_CODE && countryOptions.isNotEmpty() -> "${countryOptions.size} کشور در دسترس"
                            normalizedCountry == AUTO_COUNTRY_CODE -> "انتخاب هوشمند بهترین مسیر"
                            selectedOption != null -> if (selectedOption.connectableCount > 0) "آماده اتصال" else "در دسترس برای تلاش"
                            else -> "برای تغییر کشور بزنید"
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = "انتخاب کشور",
                        tint = scheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Manual Server Preparation trigger & live readiness summary card
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surface,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (preparationProgress.isPreparing) scheme.primary.copy(alpha = 0.55f) else scheme.outlineVariant
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = preparationProgress.progressMessageFa ?: "بررسی سلامت و آماده سازی سرورها",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (preparationProgress.isPreparing) scheme.primary else scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subText = preparationProgress.summaryCountersFa
                                ?: preparationProgress.errorSummary
                                ?: if (preparationProgress.isPreparing && preparationProgress.currentServerName.isNotBlank()) {
                                    preparationProgress.currentServerName
                                } else {
                                    "تست DNS، TCP و پروتکل بدون قطع اتصال فعلی"
                                }
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        PrepareServersPillButton(
                            isPreparing = preparationProgress.isPreparing,
                            onClick = onPrepareServers,
                            testTag = "home_prepare_servers_button"
                        )
                    }
                    if (preparationProgress.isPreparing && preparationProgress.totalCount > 0) {
                        LinearProgressIndicator(
                            progress = {
                                (preparationProgress.currentIndex.toFloat() / preparationProgress.totalCount.toFloat())
                                    .coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            color = scheme.primary,
                            trackColor = scheme.surfaceVariant
                        )
                    }
                }
            }

            // Connected state: Real verified Exit IP + Latency + Speed card
            AnimatedVisibility(
                visible = vpnState.phase == VpnPhase.CONNECTED,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(14.dp))
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("home_metrics_card"),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = scheme.surface),
                        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val verifiedExitIp = vpnState.exitIp
                            if (verifiedExitIp != null) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = scheme.primary.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.28f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.VerifiedUser,
                                                contentDescription = "آی‌پی تاییدشده",
                                                tint = scheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = "${vpnState.exitCountryFlag.orEmpty()} ${vpnState.exitCountryNameFa.orEmpty()}".trim(),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = scheme.onSurface
                                            )
                                        }
                                        Text(
                                            text = verifiedExitIp,
                                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = scheme.primary
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = "در حال تایید IP و کشور واقعی خروجی…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.Center
                                )
                            }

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
                }
            }

            // Honest error diagnosis card (no hidden failures)
            if (vpnState.phase == VpnPhase.ERROR && vpnState.diagnosticCause != DiagnosticCause.NONE) {
                Spacer(modifier = Modifier.height(14.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = scheme.errorContainer.copy(alpha = 0.55f)),
                    border = BorderStroke(1.dp, scheme.error.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = vpnState.diagnosticCause.labelFa,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = scheme.error
                        )
                        Text(
                            text = vpnState.diagnosticCause.recommendationFa,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurface
                        )
                        val diagDetail = vpnState.diagnosticDetail
                        if (!diagDetail.isNullOrBlank()) {
                            Text(
                                text = diagDetail,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showCountrySheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showCountrySheet = false },
            sheetState = sheetState,
            containerColor = scheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "انتخاب کشور",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    PrepareServersPillButton(
                        isPreparing = preparationProgress.isPreparing,
                        onClick = onPrepareServers,
                        testTag = "country_sheet_prepare_servers_button"
                    )
                    IconButton(
                        onClick = onRefreshLocations,
                        enabled = !isRefreshingLocations,
                        modifier = Modifier.testTag("country_sheet_refresh_button")
                    ) {
                        if (isRefreshingLocations) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "به‌روزرسانی کشورها",
                                tint = scheme.primary
                            )
                        }
                    }
                }

                if (preparationProgress.isPreparing || preparationProgress.finished) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = scheme.primary.copy(alpha = 0.10f),
                        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.30f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = preparationProgress.progressMessageFa ?: "آماده سازی",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.primary
                            )
                            val detailLine = preparationProgress.summaryCountersFa ?: preparationProgress.errorSummary
                            if (!detailLine.isNullOrBlank()) {
                                Text(
                                    text = detailLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                            if (preparationProgress.isPreparing && preparationProgress.totalCount > 0) {
                                LinearProgressIndicator(
                                    progress = {
                                        (preparationProgress.currentIndex.toFloat() / preparationProgress.totalCount.toFloat())
                                            .coerceIn(0f, 1f)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = scheme.primary,
                                    trackColor = scheme.surfaceVariant
                                )
                            }
                        }
                    }
                }

                CountryRowItem(
                    leadingEmoji = null,
                    title = "خودکار (سریع‌ترین کشور)",
                    subtitle = "اتصال خودکار به سریع‌ترین مسیر فعال",
                    selected = normalizedCountry == AUTO_COUNTRY_CODE,
                    testTag = "country_option_auto",
                    onClick = {
                        showCountrySheet = false
                        onSelectCountry(AUTO_COUNTRY_CODE)
                    }
                )

                HorizontalDivider(color = scheme.outlineVariant)

                if (countryOptions.isEmpty()) {
                    Text(
                        text = if (isRefreshingLocations) {
                            "در حال دریافت لیست کشورها…"
                        } else {
                            "هنوز کشوری دریافت نشده. دکمه به‌روزرسانی بالا را بزنید یا مستقیم «اتصال» را فشار دهید."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        textAlign = TextAlign.Center
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(countryOptions, key = { it.info.code }) { option ->
                            CountryRowItem(
                                leadingEmoji = option.info.flag,
                                title = option.info.nameFa,
                                subtitle = if (option.connectableCount > 0) "آماده اتصال" else "تلاش خودکار در پس‌زمینه",
                                selected = normalizedCountry == option.info.code,
                                testTag = "country_option_${option.info.code.lowercase()}",
                                onClick = {
                                    showCountrySheet = false
                                    onSelectCountry(option.info.code)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CountryRowItem(
    leadingEmoji: String?,
    title: String,
    subtitle: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) scheme.primary.copy(alpha = 0.14f) else scheme.surfaceVariant.copy(alpha = 0.65f),
        border = BorderStroke(
            1.dp,
            if (selected) scheme.primary else scheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingEmoji != null) {
                Text(text = leadingEmoji, fontSize = 26.sp)
            } else {
                Icon(
                    imageVector = Icons.Rounded.Public,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "انتخاب‌شده",
                    tint = scheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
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
private fun PrepareServersPillButton(
    isPreparing: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = !isPreparing,
        shape = RoundedCornerShape(14.dp),
        color = if (isPreparing) scheme.surfaceVariant else scheme.primary.copy(alpha = 0.14f),
        border = BorderStroke(
            width = 1.dp,
            color = if (isPreparing) scheme.outlineVariant else scheme.primary.copy(alpha = 0.55f)
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isPreparing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = scheme.primary
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = "آماده سازی سرور ها",
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = "آماده سازی سرور ها",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isPreparing) scheme.onSurfaceVariant else scheme.primary,
                maxLines = 1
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
