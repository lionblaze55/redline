/*
 * Diagnose tab: check engine light status, trouble codes (stored, pending, permanent) with
 * plain-English descriptions, clearing codes, emissions readiness monitors, freeze frame, and
 * vehicle and adapter information (VIN, calibration IDs, protocol, control units, clone
 * detection).
 *
 * The all-module scan, Mode 06/05 test results and Mode 09 emissions details are sections defined
 * in DiagnoseExtras.kt. On J1939 trucks the screen shows DM1 active faults instead and hides the
 * OBD-II-only sections.
 */
package dev.redline.obd.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.obd.Dtc
import dev.redline.obd.core.obd.DtcKind
import dev.redline.obd.core.obd.FreezeFrame
import dev.redline.obd.core.obd.Pids
import dev.redline.obd.core.obd.Readiness
import dev.redline.obd.ui.components.EmptyState
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.StatusDot
import dev.redline.obd.ui.theme.LocalGauge
import kotlinx.coroutines.launch

@Composable
fun DiagnoseScreen(app: RedlineApp, onConnect: () -> Unit) {
    val state by app.obd.state.collectAsState()
    val vehicle by app.obd.vehicle.collectAsState()
    val settings by app.store.settings.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val connected = state as? ConnState.Connected
    val scope = rememberCoroutineScope()
    val g = LocalGauge.current

    var codes by remember { mutableStateOf<List<Dtc>?>(null) }
    var readiness by remember { mutableStateOf<Readiness?>(null) }
    var freeze by remember { mutableStateOf<FreezeFrame?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    fun scan() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try {
                readiness = app.obd.readReadiness()
                codes = app.obd.readDtcs()
            } catch (e: Exception) {
                error = e.message
            }
            busy = false
        }
    }

    LaunchedEffect(connected?.info) { if (connected != null) scan() else { codes = null; readiness = null; freeze = null } }

    if (connected == null) {
        EmptyState("Not connected", "Connect to read and clear trouble codes, check emissions readiness and see vehicle info.") {
            Button(onClick = onConnect) { Text("Connect") }
        }
        return
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        // ---- status
        Spacer(Modifier.height(8.dp))
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val j1939 = connected.info.protocol == dev.redline.obd.core.obd.ObdProtocol.J1939
                val mil = readiness?.milOn == true || (j1939 && !codes.isNullOrEmpty())
                StatusDot(if (mil) g.warn else g.good, 10)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            j1939 -> if (codes.isNullOrEmpty()) "No active faults" else "Active faults (J1939 DM1)"
                            readiness == null && busy -> "Checking…"
                            mil -> "Check engine light is on"
                            readiness != null -> "Check engine light is off"
                            else -> "Status unavailable"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val c = codes
                    Text(
                        when {
                            c == null -> "Scanning all control units"
                            c.isEmpty() -> "No trouble codes stored"
                            else -> "${c.size} code${if (c.size == 1) "" else "s"} found"
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else TextButton(onClick = ::scan) { Text("Rescan") }
            }
            error?.let { Text(it, color = g.alarm, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
        }

        // ---- codes
        val list = codes
        if (!list.isNullOrEmpty()) {
            SectionLabel("Trouble codes")
            Panel(padding = false) {
                list.forEachIndexed { i, d ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                        Text(d.code, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
                            modifier = Modifier.width(78.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.description, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Chip(d.kind.label, if (d.kind == DtcKind.STORED) g.warn else g.muted)
                                if (d.system.isNotEmpty()) Chip(d.system, g.muted)
                                if (d.ecu != "?") Chip("ECU ${d.ecu}", g.muted)
                            }
                        }
                    }
                }
            }
            if (connected.info.protocol != dev.redline.obd.core.obd.ObdProtocol.J1939) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { confirmClear = true }, Modifier.fillMaxWidth()) { Text("Clear codes", color = g.alarm) }
            }
        }

        // ---- readiness
        readiness?.let { r ->
            SectionLabel("Emissions readiness")
            Panel(padding = false) {
                val mons = r.monitors.filter { it.supported }
                if (mons.isEmpty()) Text("No monitors reported.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                mons.forEachIndexed { i, m ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        StatusDot(if (m.complete) g.good else g.warn)
                        Spacer(Modifier.width(8.dp))
                        Text(if (m.complete) "Ready" else "Not ready", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(70.dp))
                    }
                }
            }
            Text(
                "Monitors show \"Not ready\" after codes are cleared or the battery is disconnected, until the car completes its self-tests over a few drives.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp),
            )
        }

        // ---- freeze frame
        if (connected.info.protocol != dev.redline.obd.core.obd.ObdProtocol.J1939) {
        SectionLabel("Freeze frame")
        Panel(padding = freeze == null) {
            val f = freeze
            if (f == null) {
                Text("Sensor snapshot the ECU stored when the check engine light came on.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    scope.launch {
                        busy = true
                        freeze = runCatching { app.obd.readFreezeFrame() }.getOrNull() ?: FreezeFrame(null, emptyMap())
                        busy = false
                    }
                }) { Text("Read freeze frame") }
            } else if (f.values.isEmpty()) {
                Text("No freeze frame stored.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                f.dtc?.let { KeyValue("Triggered by", "$it · ${Dtc.describe(it)}") }
                f.values.forEach { (pid, data) ->
                    val def = Pids.byPid[pid] ?: return@forEach
                    val m = def.metric()
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    KeyValue(def.name, fmt.withUnit(m, runCatching { def.decode(data) }.getOrNull()))
                }
            }
        }

        }

        ModulesSection(app, connected.info.protocol)
        TestResultsSection(app, connected.info.protocol)
        EmissionsInfoSection(app, connected.info.protocol)

        // ---- vehicle
        SectionLabel("Vehicle & adapter")
        Panel(padding = false) {
            val i = connected.info
            KeyValue("VIN", vehicle?.vin ?: "Not reported")
            vehicle?.ecuNames?.forEach { (ecu, name) -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant); KeyValue("ECU $ecu", name) }
            vehicle?.calibrationIds?.takeIf { it.isNotEmpty() }?.let {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant); KeyValue("Calibration", it.joinToString(", "))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            KeyValue("Protocol", i.protocol.label)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            KeyValue("Control units", i.ecus.joinToString(", ").ifEmpty { "—" })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            KeyValue("Adapter", i.chipLabel + (i.description?.let { " · $it" } ?: ""))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            KeyValue("Link", connected.transport)
            if (i.likelyClone) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    "This looks like a clone ELM327. It works, but it's slower and may not support every feature. Redline adapts automatically.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear trouble codes?") },
            text = {
                Text(
                    "This turns off the check engine light and erases stored codes, freeze frame data and emissions readiness on every control unit. " +
                        "The car will need to complete its self-tests again before an inspection. Have the ignition on and the engine off.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch {
                        busy = true
                        val ok = runCatching { app.obd.clearDtcs() }.getOrDefault(false)
                        if (!ok) error = "The ECU didn't confirm. Some cars only clear with the engine off."
                        busy = false
                        freeze = null
                        scan()
                    }
                }) { Text("Clear codes", color = g.alarm) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Chip(text: String, color: androidx.compose.ui.graphics.Color) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 2.dp)) {
        Text(text, fontSize = 11.sp, color = color, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun KeyValue(key: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(key, Modifier.weight(0.42f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(0.58f), style = MaterialTheme.typography.bodyMedium)
    }
}
