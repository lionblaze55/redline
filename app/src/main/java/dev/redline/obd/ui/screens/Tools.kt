/*
 * Sub-pages of the More tab:
 *   - VehiclesContent: vehicle profiles (engine size, fuel, tank, weight, drag area, VE).
 *   - AlertsContent: alert rules with sound and voice toggles.
 *   - IntegrationsContent: auto-start with the car's Bluetooth, the home-screen widget, the Tasker broadcast and live HTTP upload.
 *   - PerformanceSuite: 0-60 style sprints, quarter mile, braking distance, road dyno and G-meter.
 *   - CanMonitorContent: raw CAN bus monitor and DBC loading.
 */
package dev.redline.obd.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.AlertRule
import dev.redline.obd.core.data.FuelType
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.obd.Calculated
import dev.redline.obd.core.obd.Pids
import dev.redline.obd.core.obd.Quantity
import dev.redline.obd.core.perf.BrakeTimer
import dev.redline.obd.core.perf.DragTimer
import dev.redline.obd.core.perf.Dyno
import dev.redline.obd.core.perf.SprintTimer
import dev.redline.obd.ui.components.ChartSeries
import dev.redline.obd.ui.components.ChoiceRow
import dev.redline.obd.ui.components.EmptyState
import dev.redline.obd.ui.components.LineChart
import dev.redline.obd.ui.components.NavRow
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.Segmented
import dev.redline.obd.ui.components.StatusDot
import dev.redline.obd.ui.components.ToggleRow
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private fun fmt1(v: Double) = String.format(Locale.US, "%.1f", v).removeSuffix(".0")

// ====================================================================== vehicles

@Composable
fun VehiclesContent(app: RedlineApp) {
    val profiles by app.store.profiles.collectAsState()
    val settings by app.store.settings.collectAsState()
    var editing by remember { mutableStateOf<VehicleProfile?>(null) }
    // Picker open: Unit-like marker for a new car, or the profile whose details are being re-picked.
    var picking by remember { mutableStateOf(false) }
    var repick by remember { mutableStateOf<VehicleProfile?>(null) }
    val fmtUnits = remember(settings) { UnitFormatter(settings) }
    val vin = app.obd.vehicle.collectAsState().value?.vin
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text(
            "Each car has its own dashboard and its own figures for the things the ECU doesn't report: engine size, tank size, weight and drag. Pick your car from the list and they're filled in for you.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp),
        )
        Panel(padding = false) {
            profiles.forEachIndexed { i, p ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().clickable { app.store.update { it.copy(activeProfile = p.id) } }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (p.id == settings.activeProfile) LocalGauge.current.good else LocalGauge.current.track)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge)
                        Text(p.spec.ifBlank { "${fmt1(p.displacementL)} L · ${p.fuelType.label} · ${p.weightKg.toInt()} kg · ${p.tankL.toInt()} L tank" },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { editing = p }) { Text("Edit") }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = { picking = true }) { Text("Add vehicle") }
        Spacer(Modifier.height(24.dp))
    }
    editing?.let { p ->
        ProfileDialog(p, isNew = profiles.none { it.id == p.id }, onDismiss = { editing = null }, onSave = { np ->
            app.store.setProfiles(if (profiles.any { it.id == np.id }) profiles.map { if (it.id == np.id) np else it } else profiles + np)
            app.store.update { it.copy(activeProfile = np.id) }
            editing = null
        }, onDelete = if (profiles.size > 1) ({ app.store.setProfiles(profiles.filter { it.id != p.id }); editing = null }) else null,
            onRepick = { repick = p; editing = null })
    }
    if (picking || repick != null) {
        val base = repick
        VehiclePickerDialog(fmtUnits, vin ?: "", base = base, onDismiss = { picking = false; repick = null }, onPicked = { np ->
            app.store.setProfiles(if (base != null) profiles.map { if (it.id == np.id) np else it } else profiles + np)
            app.store.update { it.copy(activeProfile = np.id) }
            picking = false; repick = null
        }, onManual = {
            editing = base ?: VehicleProfile(Store.newId(), "New car", vin = vin ?: "")
            picking = false; repick = null
        })
    }
}

@Composable
private fun ProfileDialog(
    p: VehicleProfile, isNew: Boolean, onDismiss: () -> Unit, onSave: (VehicleProfile) -> Unit, onDelete: (() -> Unit)?, onRepick: () -> Unit,
) {
    var name by remember { mutableStateOf(p.name) }
    var turbo by remember { mutableStateOf(p.turbo) }
    // Cars chosen from the list already have sensible figures, so those start folded away.
    var details by remember { mutableStateOf(p.spec.isBlank()) }
    var fuel by remember { mutableStateOf(p.fuelType) }
    var disp by remember { mutableStateOf(fmt1(p.displacementL)) }
    var ve by remember { mutableStateOf((p.volumetricEfficiency * 100).toInt().toString()) }
    var tank by remember { mutableStateOf(fmt1(p.tankL)) }
    var weight by remember { mutableStateOf(p.weightKg.toInt().toString()) }
    var cda by remember { mutableStateOf(String.format(Locale.US, "%.2f", p.cdA)) }
    var crr by remember { mutableStateOf(String.format(Locale.US, "%.3f", p.rollingResistance)) }
    var factor by remember { mutableDoubleStateOf(p.fuelModelFactor) }
    @Composable fun num(label: String, v: String, set: (String) -> Unit, m: Modifier) =
        OutlinedTextField(v, set, m, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New vehicle" else "Edit vehicle") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                if (p.spec.isNotBlank()) Text(p.spec, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onRepick) { Text(if (p.spec.isBlank()) "Choose from the list of cars" else "Choose a different car") }
                if (!details) TextButton(onClick = { details = true }) { Text("Edit details") }
                if (details) {
                Segmented(FuelType.entries, fuel, { it.label }) { fuel = it }
                Row(Modifier.fillMaxWidth().clickable { turbo = !turbo }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Turbo or supercharged", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    androidx.compose.material3.Switch(turbo, { turbo = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    num("Engine (L)", disp, { disp = it }, Modifier.weight(1f))
                    num("VE %", ve, { ve = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    num("Tank (L)", tank, { tank = it }, Modifier.weight(1f))
                    num("Weight (kg)", weight, { weight = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    num("Drag Cd·A (m²)", cda, { cda = it }, Modifier.weight(1f))
                    num("Rolling resist.", crr, { crr = it }, Modifier.weight(1f))
                }
                Text("Weight should include driver and fuel. VE is only used when the car has no MAF sensor; 80–85 % suits most engines. " +
                    "Drag area and rolling resistance feed the dyno and expected fuel use: a typical saloon is about 0.65 m² and 0.012–0.015.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (details && factor != 1.0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Fuel model calibrated ×${String.format(Locale.US, "%.2f", factor)}", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { factor = 1.0 }) { Text("Reset") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(p.copy(
                    name = name.ifBlank { "My car" }, fuelType = fuel, turbo = turbo,
                    displacementL = disp.toDoubleOrNull() ?: p.displacementL,
                    volumetricEfficiency = (ve.toDoubleOrNull() ?: 85.0) / 100,
                    tankL = tank.toDoubleOrNull() ?: p.tankL, weightKg = weight.toDoubleOrNull() ?: p.weightKg,
                    cdA = cda.toDoubleOrNull() ?: p.cdA,
                    rollingResistance = crr.toDoubleOrNull()?.takeIf { it in 0.003..0.05 } ?: p.rollingResistance,
                    fuelModelFactor = factor, fuelBaseline = if (factor == 1.0) "" else p.fuelBaseline,
                ))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete", color = LocalGauge.current.alarm) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

// ====================================================================== alerts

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

// ====================================================================== integrations

@SuppressLint("MissingPermission")
@Composable
fun IntegrationsContent(app: RedlineApp) {
    val s by app.store.settings.collectAsState()
    val ctx = LocalContext.current
    val custom by app.store.customPids.collectAsState()
    val paired = remember {
        val ok = Build.VERSION.SDK_INT < 31 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (!ok) emptyList() else runCatching {
            (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter.bondedDevices.map { (it.name ?: it.address) to it.address }
        }.getOrDefault(emptyList())
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SectionLabel("Auto-start")
        Panel(padding = false) {
            ChoiceRow(
                "Start when this Bluetooth device connects",
                listOf("" to "") + paired,
                s.autoStartDeviceName to s.autoStartDevice,
                { it.first.ifBlank { "Off" } },
            ) { (name, addr) ->
                if (addr.isEmpty()) app.store.update { it.copy(autoStartDevice = "", autoStartDeviceName = "") }
                else app.store.update { it.copy(autoStartDevice = addr, autoStartDeviceName = name) }
            }
            ToggleRow("Stop and save the log when it disconnects", null, s.autoStopOnDisconnect) { v -> app.store.update { it.copy(autoStopOnDisconnect = v) } }
            ToggleRow("Open dashboard mode on connect", null, s.dashboardOnConnect) { v -> app.store.update { it.copy(dashboardOnConnect = v) } }
            if (s.autoStartDevice.isNotEmpty()) {
                // Android 12+ only lets a background app start its foreground service (which keeps the
                // connection alive) if battery optimisation is off for it. Without that, auto-start
                // connects but Android may stop it shortly after.
                var unrestricted by remember { mutableStateOf(isUnrestricted(ctx)) }
                val settingsLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult(),
                ) { unrestricted = isUnrestricted(ctx) }
                if (!unrestricted) NavRow(
                    "Let Redline run in the background",
                    "Needed for auto-start to work reliably. Choose Redline and set it to Unrestricted or Don't optimise.",
                ) {
                    runCatching { settingsLauncher.launch(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }
                if (s.lastTarget == null) Text(
                    "Connect to your OBD adapter once first, so Redline knows which one to use.",
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                "Pick your car's stereo or hands-free. When it connects, Redline connects to your OBD adapter (the last one you used).",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionLabel("Home screen widget")
        Panel(padding = false) {
            val all = MetricCatalog.all(custom).filter { !it.key.startsWith("trip.") || it.key == Calculated.TRIP_DISTANCE.key }
            for (i in 0..2) {
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val cur = s.widgetKeys.getOrNull(i)
                ChoiceRow("Value ${i + 1}", all.map { it.key }, cur ?: "", { k -> all.firstOrNull { it.key == k }?.short ?: "—" }) { k ->
                    val l = s.widgetKeys.toMutableList(); while (l.size <= i) l += ""; l[i] = k
                    app.store.update { it.copy(widgetKeys = l) }
                }
            }
            Text("Long-press your home screen › Widgets › Redline to add it.", Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        SectionLabel("Broadcast to other apps")
        Panel(padding = false) {
            ToggleRow("Broadcast live values", "For Tasker and other automation apps", s.broadcastValues) { v -> app.store.update { it.copy(broadcastValues = v) } }
            Text(
                buildAnnotatedString {
                    append("Once a second Redline sends the intent ")
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append("dev.redline.obd.LIVE_DATA") }
                    append(" with one extra per value, keyed like ")
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append("01.0C") }
                    append(" (rpm) or ")
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append("calc.boost") }
                    append(", in metric units.")
                },
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionLabel("Live upload")
        Panel {
            OutlinedTextField(s.uploadUrl, { v -> app.store.update { it.copy(uploadUrl = v.trim()) } }, Modifier.fillMaxWidth(),
                label = { Text("Server URL") }, placeholder = { Text("https://example.com/redline") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Spacer(Modifier.height(10.dp))
            Segmented(listOf(1, 5, 15, 60), s.uploadIntervalS, { "${it}s" }) { v -> app.store.update { it.copy(uploadIntervalS = v) } }
            Text(
                "While connected, Redline POSTs JSON to this address: {\"time\", \"vehicle\", \"vin\", \"values\": {…}}. Use your own server; nothing is sent anywhere else.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp),
            )
        }
        Spacer(Modifier.height(32.dp))
    }
}

// ====================================================================== performance suite

private enum class PerfTab(val label: String) { SPRINT("0–60"), DRAG("¼ mile"), BRAKE("Braking"), DYNO("Dyno"), G("G-meter") }

@Composable
fun PerformanceSuite(app: RedlineApp, initialTab: Int = 0) {
    var tab by remember { mutableStateOf(PerfTab.entries[initialTab.coerceIn(0, PerfTab.entries.size - 1)]) }
    val settings by app.store.settings.collectAsState()
    val state by app.obd.state.collectAsState()
    DisposableEffect(Unit) {
        app.obd.subscribe("perf", setOf("01.0D", "01.0C", Calculated.G_LONG.key, Calculated.G_LAT.key))
        app.sensors.acquire("perf")
        onDispose { app.obd.unsubscribe("perf"); app.sensors.release("perf") }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Segmented(PerfTab.entries, tab, { it.label }, Modifier.padding(vertical = 8.dp)) { tab = it }
        if (state !is ConnState.Connected && tab != PerfTab.G) {
            EmptyState("Not connected", "Timers use the car's speed sensor. Connect to an adapter first.")
            return@Column
        }
        when (tab) {
            PerfTab.SPRINT -> SprintTab(app, settings.imperial)
            PerfTab.DRAG -> DragTab(app)
            PerfTab.BRAKE -> BrakeTab(app, settings.imperial)
            PerfTab.DYNO -> DynoTab(app)
            PerfTab.G -> GMeterTab(app)
        }
    }
}

@Composable
private fun BigTime(v: Double, done: Boolean) {
    val g = LocalGauge.current
    Text(String.format(Locale.US, "%.2f", v), style = Numeric, fontSize = 84.sp, color = if (done) g.good else MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun SprintTab(app: RedlineApp, imperial: Boolean) {
    val values by app.obd.values.collectAsState()
    val settings by app.store.settings.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val targets = if (imperial) listOf("0–30 mph" to 48.28, "0–60 mph" to 96.56, "0–100 mph" to 160.93)
    else listOf("0–50 km/h" to 50.0, "0–100 km/h" to 100.0, "0–160 km/h" to 160.0)
    var target by remember(imperial) { mutableStateOf(targets[1]) }
    val timer = remember(target) { SprintTimer(target.second) }
    val runs = remember { mutableStateListOf<Pair<String, Double>>() }
    var tick by remember { mutableIntStateOf(0) }
    val speed = values["01.0D"]
    LaunchedEffect(speed) {
        val v = speed ?: return@LaunchedEffect
        val before = timer.phase
        timer.feed(System.currentTimeMillis(), v)
        if (before == DragTimer.Phase.RUNNING && timer.phase == DragTimer.Phase.DONE) runs.add(0, target.first to timer.elapsed)
        tick++
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Segmented(targets, target, { it.first }) { target = it }
        Spacer(Modifier.height(20.dp))
        key(tick) { BigTime(timer.elapsed, timer.phase == DragTimer.Phase.DONE) }
        Text(fmt.withUnit(Pids.byPid[0x0D]!!.metric(), speed), style = Numeric, fontSize = 24.sp)
        Hint(when (timer.phase) {
            DragTimer.Phase.WAITING_FOR_STOP -> "Come to a complete stop."
            DragTimer.Phase.READY -> "Ready. The timer starts when the car moves."
            DragTimer.Phase.RUNNING -> "Go!"
            DragTimer.Phase.DONE -> "Done. Stop again for another run."
        })
        if (runs.isNotEmpty()) {
            SectionLabel("Runs", Modifier.fillMaxWidth())
            Panel(padding = false) { runs.forEachIndexed { i, r -> if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant); KeyValue(r.first, String.format(Locale.US, "%.2f s", r.second)) } }
        }
        Hint("Accuracy depends on how often the car reports speed (usually 5–20 times a second); start and finish are interpolated. Only test where it's legal and safe.")
    }
}

@Composable
private fun key(k: Int, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

@Composable
private fun DragTab(app: RedlineApp) {
    val values by app.obd.values.collectAsState()
    val settings by app.store.settings.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val timer = remember { DragTimer() }
    var tick by remember { mutableIntStateOf(0) }
    val speed = values["01.0D"]
    LaunchedEffect(speed) { speed?.let { timer.feed(System.currentTimeMillis(), it); tick++ } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(12.dp))
        key(tick) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val done = timer.phase == DragTimer.Phase.DONE
                BigTime(if (done) timer.splits.lastOrNull()?.seconds ?: timer.elapsed else timer.elapsed, done)
                Text(String.format(Locale.US, "%.0f %s", fmt.convert(Quantity.DISTANCE, timer.distanceM / 1000) * (if (settings.imperial) 5280 else 1000), if (settings.imperial) "ft" else "m"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Panel(padding = false) {
                    DragTimer.DEFAULT_SPLITS.forEachIndexed { i, (label, _) ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        val sp = timer.splits.firstOrNull { it.label == label }
                        KeyValue(label, sp?.let { String.format(Locale.US, "%.2f s @ %s", it.seconds, fmt.withUnit(Pids.byPid[0x0D]!!.metric(), it.trapKmh)) } ?: "—")
                    }
                }
                Hint(when (timer.phase) {
                    DragTimer.Phase.WAITING_FOR_STOP -> "Stop at the line."
                    DragTimer.Phase.READY -> "Staged. The timer starts on the first movement."
                    DragTimer.Phase.RUNNING -> "Running…"
                    DragTimer.Phase.DONE -> "Quarter mile complete."
                })
            }
        }
    }
}

@Composable
private fun BrakeTab(app: RedlineApp, imperial: Boolean) {
    val values by app.obd.values.collectAsState()
    val from = if (imperial) "60–0 mph" to 96.56 else "100–0 km/h" to 100.0
    val timer = remember(from) { BrakeTimer(from.second) }
    var tick by remember { mutableIntStateOf(0) }
    val speed = values["01.0D"]
    LaunchedEffect(speed) { speed?.let { timer.feed(System.currentTimeMillis(), it); tick++ } }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(12.dp))
        Text(from.first, style = MaterialTheme.typography.titleMedium)
        key(tick) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val dist = if (imperial) timer.distanceM * 3.28084 else timer.distanceM
                Text(String.format(Locale.US, "%.1f %s", dist, if (imperial) "ft" else "m"), style = Numeric, fontSize = 72.sp,
                    color = if (timer.phase == BrakeTimer.Phase.DONE) LocalGauge.current.good else MaterialTheme.colorScheme.onSurface)
                Text(String.format(Locale.US, "%.2f s", timer.seconds), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Hint(when (timer.phase) {
                    BrakeTimer.Phase.ARMING -> "Get above ${from.first.substringBefore('–')} ${if (imperial) "mph" else "km/h"}, then brake hard."
                    BrakeTimer.Phase.ARMED -> "Armed. Measuring starts as you pass ${from.first.substringBefore('–')}."
                    BrakeTimer.Phase.BRAKING -> "Braking…"
                    BrakeTimer.Phase.DONE -> "Stopped. Speed up again for another run."
                })
            }
        }
    }
}

@Composable
private fun DynoTab(app: RedlineApp) {
    val values by app.obd.values.collectAsState()
    val settings by app.store.settings.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val g = LocalGauge.current
    var running by remember { mutableStateOf(false) }
    val samples = remember { mutableStateListOf<Dyno.Sample>() }
    var result by remember { mutableStateOf<Dyno.Result?>(null) }
    val speed = values["01.0D"]; val rpm = values["01.0C"]
    LaunchedEffect(speed, rpm) {
        // Grade is whatever the phone last measured; a pull is short, so it rarely changes much.
        if (running && speed != null && rpm != null) samples += Dyno.Sample(System.currentTimeMillis(), speed, rpm, values[Calculated.GRADE.key] ?: 0.0)
    }
    val profile = app.store.activeProfile()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Hint("Pick a gear (3rd is typical), slow to about 2,000 rpm, press Start, then floor it to near redline and press Stop. Uses ${profile.name}: ${profile.weightKg.toInt()} kg, Cd·A ${profile.cdA}. Slopes are corrected for using the road grade, so a flat road isn't required.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (!running) { samples.clear(); result = null; running = true }
                else { running = false; result = Dyno.compute(samples.toList(), profile) }
            }) { Text(if (running) "Stop" else "Start") }
            if (running) Text("Recording ${samples.size} samples", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        result?.let { r ->
            Spacer(Modifier.height(12.dp))
            Panel {
                Row {
                    Column(Modifier.weight(1f)) {
                        Text("Peak power", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fmt.withUnit(Calculated.POWER, r.peakKw), style = Numeric, fontSize = 28.sp, color = g.accent)
                        Text("@ ${r.peakKwRpm.toInt()} rpm", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Peak torque", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fmt.withUnit(Calculated.TORQUE_EST, r.peakNm), style = Numeric, fontSize = 28.sp, color = g.warn)
                        Text("@ ${r.peakNmRpm.toInt()} rpm", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(12.dp))
                val t = LongArray(r.points.size) { r.points[it].rpm.toLong() }
                LineChart(
                    listOf(
                        ChartSeries(t, FloatArray(r.points.size) { fmt.convert(Quantity.POWER, r.points[it].kw).toFloat() }, g.accent),
                        ChartSeries(t, FloatArray(r.points.size) { fmt.convert(Quantity.TORQUE, r.points[it].nm).toFloat() }, g.warn),
                    ),
                    Modifier.fillMaxWidth().height(200.dp), normalize = true,
                )
                Text("${r.points.first().rpm.toInt()}–${r.points.last().rpm.toInt()} rpm · power (blue) and torque (amber) at the wheels, estimated",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (kotlin.math.abs(r.avgGradePct) >= 0.5) Text(
                    "Corrected for a ${"%.1f".format(kotlin.math.abs(r.avgGradePct))}% ${if (r.avgGradePct > 0) "uphill" else "downhill"} slope",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (result == null && !running && samples.isNotEmpty()) Hint("Not enough data in that pull. Try a longer run in a single gear.")
        Hint("This is a road dyno: it's best for before/after comparisons on the same road, in the same gear and conditions.")
    }
}

@Composable
private fun GMeterTab(app: RedlineApp) {
    val values by app.obd.values.collectAsState()
    val settings by app.store.settings.collectAsState()
    val g = LocalGauge.current
    val long = values[Calculated.G_LONG.key] ?: 0.0
    val lat = values[Calculated.G_LAT.key] ?: 0.0
    val trail = remember { mutableStateListOf<Offset>() }
    var peak by remember { mutableStateOf(0.0) }
    LaunchedEffect(long, lat) {
        trail += Offset(lat.toFloat(), long.toFloat()); if (trail.size > 120) trail.removeAt(0)
        peak = max(peak, sqrt(long * long + lat * lat))
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth(0.85f).aspectRatio(1f).padding(8.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2, size.height / 2)
                val r = min(size.width, size.height) / 2
                val scale = r / 1.2f
                for (ring in listOf(0.25f, 0.5f, 0.75f, 1.0f)) drawCircle(g.track, ring * scale, c, style = Stroke(if (ring == 1f) 2.5f else 1.2f))
                drawLine(g.track, Offset(c.x - r, c.y), Offset(c.x + r, c.y)); drawLine(g.track, Offset(c.x, c.y - r), Offset(c.x, c.y + r))
                val p = Path()
                trail.forEachIndexed { i, o ->
                    val pt = Offset(c.x + o.x * scale, c.y - o.y * scale)
                    if (i == 0) p.moveTo(pt.x, pt.y) else p.lineTo(pt.x, pt.y)
                }
                drawPath(p, g.accent.copy(alpha = 0.45f), style = Stroke(3f))
                drawCircle(g.accent, 14f, Offset(c.x + lat.toFloat() * scale, c.y - long.toFloat() * scale))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(String.format(Locale.US, "%.2f", long), style = Numeric, fontSize = 30.sp); Text("accel / brake", style = MaterialTheme.typography.labelSmall, color = g.muted) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(String.format(Locale.US, "%.2f", lat), style = Numeric, fontSize = 30.sp); Text("lateral", style = MaterialTheme.typography.labelSmall, color = g.muted) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(String.format(Locale.US, "%.2f", peak), style = Numeric, fontSize = 30.sp); Text("peak g", style = MaterialTheme.typography.labelSmall, color = g.muted) }
        }
        Spacer(Modifier.height(8.dp))
        Row {
            TextButton(onClick = { app.sensors.calibrate(); peak = 0.0; trail.clear() }) { Text("Zero (car stopped, level)") }
        }
        ChoiceRow("Phone mount", listOf(0, 1, 2), settings.phoneMount, { listOf("Portrait", "Landscape, top left", "Landscape, top right")[it] }) { v ->
            app.store.update { it.copy(phoneMount = v) }
        }
        Hint("Mount the phone firmly, screen facing you. Works without an adapter.")
    }
}

// ====================================================================== CAN bus monitor

@Composable
fun CanMonitorContent(app: RedlineApp, autoMonitor: Boolean = false) {
    val state by app.obd.state.collectAsState()
    val dbc by app.store.dbc.collectAsState()
    val sniffed by app.obd.sniffed.collectAsState()
    val ctx = LocalContext.current
    val g = LocalGauge.current
    var running by remember { mutableStateOf(autoMonitor) }
    var openId by remember { mutableStateOf<Long?>(if (autoMonitor) 0xB4L else null) }
    var message by remember { mutableStateOf<String?>(null) }
    DisposableEffect(running) {
        app.obd.sniffing = running
        onDispose { app.obd.sniffing = false }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching { ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
        if (text == null) { message = "Couldn't read that file."; return@rememberLauncherForActivityResult }
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "DBC"
        app.store.setDbc(name, text)
        message = "Loaded ${app.store.dbc.value?.messages?.size ?: 0} messages, ${app.store.dbc.value?.allSignals?.size ?: 0} signals from $name."
    }
    val connectedCan = (state as? ConnState.Connected)?.info?.protocol?.isCan == true && !app.obd.isJ1939

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text(
                "Cars broadcast far more on their CAN bus than OBD-II exposes: wheel speeds, steering angle, brake pressure, gear. Load a DBC file that describes your car (comma.ai's opendbc has hundreds, MIT-licensed) and add its signals to any dashboard.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp),
            )
            Panel(padding = false) {
                NavRow("Signal definitions (DBC)", dbc?.let { "${it.name} · ${it.messages.size} messages · ${it.allSignals.size} signals" } ?: "None loaded",
                    trailing = if (dbc == null) "Load" else "Replace") { picker.launch(arrayOf("*/*")) }
                if (dbc != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavRow("Use the simulator's demo DBC", "Matches the built-in CAN simulator") {
                        app.store.setDbc("redline-demo.dbc", ctx.assets.open("redline-demo.dbc").bufferedReader().readText())
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavRow("Remove DBC") { app.store.setDbc("", null) }
                } else {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavRow("Load the demo DBC", "Matches the built-in CAN simulator") {
                        app.store.setDbc("redline-demo.dbc", ctx.assets.open("redline-demo.dbc").bufferedReader().readText())
                    }
                }
            }
            message?.let { Text(it, Modifier.padding(4.dp, 8.dp), style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { running = !running }, enabled = connectedCan) { Text(if (running) "Stop monitoring" else "Monitor the bus") }
                Spacer(Modifier.width(12.dp))
                Text(
                    if (!connectedCan) "Needs a CAN car" else if (running) "${sniffed.size} IDs · polling paused" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Hint("Cheap ELM327 clones can't keep up with a busy bus and drop frames. OBDLink and other STN adapters work much better here.")
        }
        val rows = sniffed.values.sortedBy { it.id }
        items(rows, key = { it.id }) { r ->
            val msg = dbc?.messages?.get(r.id)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { openId = if (openId == r.id) null else r.id }
                .background(if (openId == r.id) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent).padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("%03X".format(r.id), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(80.dp))
                    Text(
                        buildAnnotatedString {
                            r.data.forEachIndexed { i, b ->
                                withStyle(SpanStyle(color = if (r.changedMask and (1 shl i) != 0) g.accent else MaterialTheme.colorScheme.onSurface)) { append("%02X ".format(b)) }
                            }
                        },
                        fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.weight(1f),
                    )
                    Text("${r.hz.toInt()} Hz", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (msg != null) Text(msg.name, style = MaterialTheme.typography.bodySmall, color = g.accent)
                if (openId == r.id && msg != null) {
                    msg.signals.forEach { sig ->
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(sig.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            Text("${sig.decode(r.data)?.let { fmt1(it) } ?: "—"} ${sig.unit}", style = Numeric, fontSize = 13.sp)
                            TextButton(onClick = {
                                val pages = app.store.pages.value
                                if (pages.isNotEmpty()) app.store.setPages(listOf(pages[0].copy(tiles = pages[0].tiles +
                                    dev.redline.obd.core.data.Tile(Store.newId(), sig.key, dev.redline.obd.core.data.TileStyle.DIGITAL))) + pages.drop(1))
                                message = "Added ${sig.name} to your first dashboard page."
                            }) { Text("Add", fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** True if battery optimisation is off for Redline (always true before Android 6, which didn't have it). */
private fun isUnrestricted(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < 23 ||
        (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
