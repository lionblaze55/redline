/*
 * The sheet that adds or changes one dashboard gauge.
 */
package dev.redline.obd.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.Tile
import dev.redline.obd.core.data.TileStyle
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.ui.components.RowDivider
import dev.redline.obd.ui.components.Segmented
import dev.redline.obd.ui.theme.LocalGauge
import java.util.Locale

/**
 * Dialog for one tile: which sensor (searchable, with sensors the car doesn't report marked),
 * style (dial, bar, digital, graph), width, and warning/alarm thresholds entered in display units
 * and stored in canonical units.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TileEditor(
    app: RedlineApp,
    initial: Tile?,
    onDismiss: () -> Unit,
    onSave: (Tile) -> Unit,
    onDelete: (() -> Unit)?,
    onMove: ((Int) -> Unit)?,
) {
    val custom by app.store.customPids.collectAsState()
    val dbc by app.store.dbc.collectAsState()
    val settings by app.store.settings.collectAsState()
    val state by app.obd.state.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val supported = (state as? ConnState.Connected)?.info?.supportedPids
    var key by remember { mutableStateOf(initial?.key) }
    var style by remember { mutableStateOf(initial?.style ?: TileStyle.DIAL) }
    var wide by remember { mutableStateOf(initial?.wide ?: false) }
    val metric = key?.let { MetricCatalog.find(it, custom, dbc) }
    fun toDisplay(v: Double?) = if (v == null || metric == null) "" else String.format(Locale.US, "%.1f", fmt.convert(metric.quantity, v)).removeSuffix(".0")
    var warn by remember(metric?.key) { mutableStateOf(toDisplay(initial?.warn)) }
    var alarm by remember(metric?.key) { mutableStateOf(toDisplay(initial?.alarm)) }
    var query by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(initial == null) }

    // Thresholds are entered in display units and stored canonically.
    fun toCanonical(s: String): Double? {
        val m = metric ?: return null
        val d = s.replace(',', '.').toDoubleOrNull() ?: return null
        return fmt.toCanonical(m.quantity, d).takeUnless { it.isNaN() }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text(if (initial == null) "Add gauge" else "Edit gauge", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            if (picking || metric == null) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search sensors") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                val all = remember(custom, supported, dbc) {
                    MetricCatalog.all(custom, dbc).sortedBy { if (MetricCatalog.available(it, supported)) 0 else 1 }
                }
                val filtered = all.filter { query.isBlank() || it.name.contains(query, true) || it.short.contains(query, true) }
                LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
                    items(filtered, key = { it.key }) { m ->
                        val ok = MetricCatalog.available(m, supported)
                        Row(
                            Modifier.fillMaxWidth().clickable { key = m.key; picking = false; if (m.key.startsWith("trip.")) style = TileStyle.DIGITAL }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(m.name, color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    m.category + (if (!ok) " · not reported by this car" else ""),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(fmt.unit(m), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        RowDivider()
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { picking = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(metric.name, style = MaterialTheme.typography.titleSmall)
                        Text(metric.category, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Change", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.height(16.dp))
                Text("Style", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Segmented(TileStyle.entries, style, { it.label }) { style = it }
                Spacer(Modifier.height(12.dp))
                Segmented(listOf(false, true), wide, { if (it) "Wide" else "Square" }) { wide = it }
                Spacer(Modifier.height(16.dp))
                Text("Highlight above (${fmt.unit(metric).ifEmpty { "value" }})", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(warn, { warn = it }, Modifier.weight(1f), label = { Text("Warning") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(alarm, { alarm = it }, Modifier.weight(1f), label = { Text("Alarm") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onDelete != null) TextButton(onClick = onDelete) { Text("Remove", color = LocalGauge.current.alarm) }
                    if (onMove != null) {
                        TextButton(onClick = { onMove(-1) }) { Text("Move earlier") }
                        TextButton(onClick = { onMove(1) }) { Text("Later") }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = {
                        onSave(Tile(initial?.id ?: Store.newId(), metric.key, style, wide, toCanonical(warn), toCanonical(alarm)))
                    }) { Text("Save") }
                }
            }
        }
    }
}
