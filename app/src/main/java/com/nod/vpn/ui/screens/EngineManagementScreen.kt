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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nod.vpn.core.engine.EngineRegistryEntry
import com.nod.vpn.core.engine.RegistryState
import com.nod.vpn.data.settings.EngineId
import com.nod.vpn.data.settings.NodSettings
import com.nod.vpn.ui.components.TagChip

@Composable
fun EngineManagementScreen(
    registry: List<EngineRegistryEntry>,
    settings: NodSettings,
    onToggleEngine: (EngineId) -> Unit,
    onMoveEngineUp: (EngineId) -> Unit,
    onBack: () -> Unit
) {
    BackHandler { onBack() }
    val scheme = MaterialTheme.colorScheme
    val ordered = settings.engineOrder.mapNotNull { id -> registry.firstOrNull { it.engineId == id } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("engines_back_button")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "بازگشت")
                }
                Text("مدیریت موتورهای شبکه", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
        }

        itemsIndexed(ordered, key = { _, e -> e.engineId.name }) { idx, entry ->
            val badgeColor = when (entry.state) {
                RegistryState.CONNECTED, RegistryState.READY -> scheme.primary
                RegistryState.CONNECTING, RegistryState.INITIALIZED, RegistryState.INSTALLED -> scheme.secondary
                RegistryState.SUPPORTED -> scheme.tertiary
                RegistryState.FAILED, RegistryState.UNSUPPORTED -> scheme.error
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = scheme.surface),
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(entry.licenseNote, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                        }
                        if (idx > 0) {
                            IconButton(onClick = { onMoveEngineUp(entry.engineId) }) {
                                Icon(Icons.Rounded.ArrowUpward, contentDescription = "افزایش اولویت", modifier = Modifier.size(18.dp))
                            }
                        }
                        Switch(
                            checked = entry.engineId in settings.enabledEngines,
                            onCheckedChange = { onToggleEngine(entry.engineId) }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TagChip(entry.state.labelFa, badgeColor)
                        TagChip(if (entry.installed) "نصب‌شده" else "غایب در بیلد", if (entry.installed) scheme.primary else scheme.error)
                    }
                    if (!entry.reason.isNullOrBlank()) {
                        Text(entry.reason, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
