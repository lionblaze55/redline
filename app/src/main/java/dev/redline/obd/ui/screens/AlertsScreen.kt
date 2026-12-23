/*
 * More › Alerts: the list of alert rules, the sound and voice toggles, and the rule editor.
 * The rules are checked in ObdManager.checkAlerts and announced by AlertPlayer.
 */
package dev.redline.obd.ui.screens

import dev.redline.obd.ui.components.fmt1
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.data.AlertRule
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.Segmented
import dev.redline.obd.ui.components.ToggleRow
import dev.redline.obd.ui.theme.LocalGauge

@Composable
fun AlertsContent(app: RedlineApp) {
    val rules by app.store.alerts.collectAsState()
    val settings by app.store.settings.collectAsState()
    val custom by app.store.customPids.collectAsState()
    val dbc by app.store.dbc.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    var editing by remember { mutableStateOf<AlertRule?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Panel(padding = false) {
            ToggleRow("Sound", "A short tone when an alert fires", settings.alertSounds) { v -> app.store.update { it.copy(alertSounds = v) } }
            ToggleRow("Voice", "Speaks the alert, e.g. \"Coolant temperature high, 232 degrees\"", settings.alertVoice) { v -> app.store.update { it.copy(alertVoice = v) } }
        }
        SectionLabel("Rules")
        Panel(padding = false) {
            if (rules.isEmpty()) Text("No alerts.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            rules.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val m = MetricCatalog.find(r.key, custom, dbc)
                Row(Modifier.fillMaxWidth().clickable { editing = r }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m?.name ?: r.key, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            (if (r.above != (m != null && fmt.inverted(m.quantity))) "Above " else "Below ") +
                                (m?.let { fmt.withUnit(it, r.threshold) } ?: r.threshold.toString()),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(r.enabled, { on -> app.store.setAlerts(rules.map { if (it.id == r.id) it.copy(enabled = on) else it }) })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = { editing = AlertRule(Store.newId(), "01.05", true, 105.0) }) { Text("Add alert") }
        Spacer(Modifier.height(24.dp))
    }
    editing?.let { r ->
        AlertDialogEditor(app, r, onDismiss = { editing = null }, onSave = { nr ->
            app.store.setAlerts(if (rules.any { it.id == nr.id }) rules.map { if (it.id == nr.id) nr else it } else rules + nr)
            editing = null
        }, onDelete = { app.store.setAlerts(rules.filter { it.id != r.id }); editing = null })
    }
}

@Composable
private fun AlertDialogEditor(app: RedlineApp, r: AlertRule, onDismiss: () -> Unit, onSave: (AlertRule) -> Unit, onDelete: () -> Unit) {
    val settings by app.store.settings.collectAsState()
    val custom by app.store.customPids.collectAsState()
    val dbc by app.store.dbc.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    var key by remember { mutableStateOf(r.key) }
    val m = MetricCatalog.find(key, custom, dbc)
    // The rule is stored in canonical units; "above" is shown as the user sees it (flipped for mpg).
    var above by remember(key) { mutableStateOf(if (m != null && fmt.inverted(m.quantity)) !r.above else r.above) }
    var value by remember(key) { mutableStateOf(m?.let { fmt1(fmt.convert(it.quantity, r.threshold)) } ?: r.threshold.toString()) }
    var pick by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Alert") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box {
                    OutlinedButton(onClick = { pick = true }, Modifier.fillMaxWidth()) { Text(m?.name ?: key) }
                    DropdownMenu(pick, { pick = false }) {
                        MetricCatalog.all(custom, dbc).filter { !it.key.startsWith("trip.") }.forEach { mm ->
                            DropdownMenuItem(text = { Text(mm.name) }, onClick = { key = mm.key; pick = false })
                        }
                    }
                }
                Segmented(listOf(true, false), above, { if (it) "Above" else "Below" }) { above = it }
                OutlinedTextField(value, { value = it }, label = { Text("Threshold (${m?.let { fmt.unit(it) } ?: ""})") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val d = value.replace(',', '.').toDoubleOrNull() ?: return@TextButton
                val canon = m?.let { fmt.toCanonical(it.quantity, d) } ?: d
                if (canon.isNaN()) return@TextButton
                val storedAbove = if (m != null && fmt.inverted(m.quantity)) !above else above
                onSave(r.copy(key = key, above = storedAbove, threshold = canon))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text("Delete", color = LocalGauge.current.alarm) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
