/*
 * More tab: a menu of the less frequently used screens, each opened as a sub-page.
 *   - Settings (this file): units, appearance, dashboard mode, recording, phone sensors and connection options.
 *   - Custom PIDs (this file): list, editor with a live "Test now", Torque-format CSV import and export.
 *   - Adapter console (this file): send raw commands; polling pauses while it's open. Shows and shares the log.
 *   - About (this file): version, Ko-fi, links.
 *   - Vehicles, Alerts, Performance, CAN bus monitor and Automation & sharing live in Tools.kt.
 */
package dev.redline.obd.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.LogLine
import dev.redline.obd.core.data.CustomPid
import dev.redline.obd.core.data.EconomyUnit
import dev.redline.obd.core.data.FuelType
import dev.redline.obd.core.data.PressureUnit
import dev.redline.obd.core.data.ThemeMode
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.obd.Expression
import dev.redline.obd.core.obd.ObdProtocol
import dev.redline.obd.core.obd.Pids
import dev.redline.obd.ui.components.ChoiceRow
import dev.redline.obd.ui.components.NavRow
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.Segmented
import dev.redline.obd.ui.components.ToggleRow
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric
import kotlinx.coroutines.launch
import java.util.Locale

private enum class Sub { NONE, SETTINGS, CUSTOM, PERF, CONSOLE, ABOUT, VEHICLES, ALERTS, CAN, INTEGRATIONS }

@Composable
fun MoreScreen(app: RedlineApp, initial: String? = null, perfTab: Int = 0, autoMonitor: Boolean = false) {
    var sub by rememberSaveable { mutableStateOf(Sub.entries.firstOrNull { it.name == initial } ?: Sub.NONE) }
    if (sub != Sub.NONE) BackHandler { sub = Sub.NONE }
    when (sub) {
        Sub.SETTINGS -> return SubPage("Settings", { sub = Sub.NONE }) { SettingsContent(app) }
        Sub.CUSTOM -> return SubPage("Custom PIDs", { sub = Sub.NONE }) { CustomPidsContent(app) }
        Sub.PERF -> return SubPage("Performance", { sub = Sub.NONE }) { PerformanceSuite(app, if (initial == "PERF") perfTab else 0) }
        Sub.VEHICLES -> return SubPage("Vehicles", { sub = Sub.NONE }) { VehiclesContent(app) }
        Sub.ALERTS -> return SubPage("Alerts", { sub = Sub.NONE }) { AlertsContent(app) }
        Sub.CAN -> return SubPage("CAN bus monitor", { sub = Sub.NONE }) { CanMonitorContent(app, autoMonitor = initial == "CAN" && autoMonitor) }
        Sub.INTEGRATIONS -> return SubPage("Automation & sharing", { sub = Sub.NONE }) { IntegrationsContent(app) }
        Sub.CONSOLE -> return SubPage("Adapter console", { sub = Sub.NONE }) { ConsoleContent(app) }
        Sub.ABOUT -> return SubPage("About", { sub = Sub.NONE }) { AboutContent() }
        Sub.NONE -> {}
    }
    val custom by app.store.customPids.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        val profiles by app.store.profiles.collectAsState()
        val settings by app.store.settings.collectAsState()
        val rules by app.store.alerts.collectAsState()
        val dbc by app.store.dbc.collectAsState()
        SectionLabel("Car")
        Panel(padding = false) {
            NavRow("Vehicles", "Engine size, tank, weight: used for airflow, range and dyno",
                trailing = profiles.firstOrNull { it.id == settings.activeProfile }?.name ?: profiles.first().name) { sub = Sub.VEHICLES }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NavRow("Alerts", "Sound and voice warnings", trailing = "${rules.count { it.enabled }} on") { sub = Sub.ALERTS }
        }
        SectionLabel("Tools")
        Panel(padding = false) {
            NavRow("Performance", "0–60, quarter mile, braking, dyno, G-meter") { sub = Sub.PERF }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NavRow("Custom PIDs", "Manufacturer sensors; import Torque-format CSV files", trailing = "${custom.size}") { sub = Sub.CUSTOM }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NavRow("CAN bus monitor", "Raw traffic and DBC signal decoding", trailing = dbc?.let { "${it.allSignals.size} signals" }) { sub = Sub.CAN }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NavRow("Adapter console", "Send AT and OBD commands, view the connection log") { sub = Sub.CONSOLE }
        }
        SectionLabel("Integrations")
        Panel(padding = false) {
            NavRow("Automation & sharing", "Auto-start with your car, widget, Tasker broadcast, live upload") { sub = Sub.INTEGRATIONS }
        }
        SectionLabel("App")
        Panel(padding = false) {
            NavRow("Settings", "Units, connection, dashboard mode, recording") { sub = Sub.SETTINGS }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NavRow("About Redline") { sub = Sub.ABOUT }
        }
    }
}

@Composable
private fun SubPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

// ------------------------------------------------------------------ settings

@Composable
private fun SettingsContent(app: RedlineApp) {
    val s by app.store.settings.collectAsState()
    fun set(f: (dev.redline.obd.core.data.AppSettings) -> dev.redline.obd.core.data.AppSettings) = app.store.update(f)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        SectionLabel("Units")
        Panel {
            Segmented(listOf(true, false), s.imperial, { if (it) "Imperial (US)" else "Metric" }) { v -> set { it.copy(imperial = v) } }
            Spacer(Modifier.height(12.dp))
            Text("Pressure", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Segmented(PressureUnit.entries, s.pressureUnit, { it.label }) { v -> set { it.copy(pressureUnit = v) } }
            Spacer(Modifier.height(12.dp))
            Text("Fuel economy", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Segmented(EconomyUnit.entries, s.economyUnit, { it.label }) { v -> set { it.copy(economyUnit = v) } }
        }

        SectionLabel("Appearance")
        Panel { Segmented(ThemeMode.entries, s.theme, { it.name.lowercase().replaceFirstChar(Char::uppercase) }) { v -> set { it.copy(theme = v) } } }

        SectionLabel("Dashboard mode")
        Panel(padding = false) {
            ToggleRow("Open dashboard mode on connect", "Full-screen gauges as soon as the car answers", s.dashboardOnConnect) { v -> set { it.copy(dashboardOnConnect = v) } }
            ToggleRow("Connect on launch", "Reconnect to the last adapter when the app opens", s.autoConnect) { v -> set { it.copy(autoConnect = v) } }
            ToggleRow("Keep screen on while connected", null, s.keepScreenOn) { v -> set { it.copy(keepScreenOn = v) } }
            ToggleRow("HUD mirror by default", "Flip the display to reflect it in the windshield", s.hudMirror) { v -> set { it.copy(hudMirror = v) } }
        }

        SectionLabel("Phone sensors")
        PhoneSensorSettings(app)

        SectionLabel("Recording")
        Panel(padding = false) {
            ToggleRow("Record every drive", "Saved under Logs with graphs and CSV export", s.recordSessions) { v -> set { it.copy(recordSessions = v) } }
        }

        SectionLabel("Connection")
        Panel(padding = false) {
            ChoiceRow("Protocol", ObdProtocol.entries.filter { it != ObdProtocol.J1939 }, s.protocol, { if (it == ObdProtocol.AUTO) "Automatic" else it.label }) { v ->
                set { it.copy(protocol = v) }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ChoiceRow("Adaptive timing", listOf(0, 1, 2), s.adaptiveTiming, { listOf("Off (most compatible)", "Normal", "Aggressive (fastest)")[it] }) { v ->
                set { it.copy(adaptiveTiming = v) }
            }
            ToggleRow("Batch PID requests", "Ask for up to 6 sensors per request on CAN cars", s.multiPid) { v -> set { it.copy(multiPid = v) } }
            ToggleRow("Talk to the engine ECU directly", "Faster on CAN; turn off if data is missing", s.targetEngine) { v -> set { it.copy(targetEngine = v) } }
            ToggleRow("Fast responses", "Tell the adapter how many replies to expect", s.fastResponses) { v -> set { it.copy(fastResponses = v) } }
            ToggleRow("Slow adapter mode", "Doubles every timeout. Helps with cheap clones and some BLE dongles", s.slowAdapter) { v -> set { it.copy(slowAdapter = v) } }
            ToggleRow("Reconnect automatically", "If the link drops, for example while cranking the engine", s.autoReconnect) { v -> set { it.copy(autoReconnect = v) } }
            Column(Modifier.padding(16.dp)) {
                OutlinedTextField(
                    s.customInit, { v -> set { it.copy(customInit = v) } }, Modifier.fillMaxWidth(),
                    label = { Text("Extra init commands") }, placeholder = { Text("e.g. ATSP6; ATCAF1") },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                )
                Text("Separated by semicolons, sent after the standard setup. Takes effect on the next connection.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
        }

        SectionLabel("Updates")
        dev.redline.obd.ui.components.UpdateSettings(app)
        Spacer(Modifier.height(32.dp))
    }
}

// ------------------------------------------------------------------ custom PIDs

@Composable
private fun CustomPidsContent(app: RedlineApp) {
    val list by app.store.customPids.collectAsState()
    var editing by remember { mutableStateOf<CustomPid?>(null) }
    var creating by remember { mutableStateOf(false) }
    var importMsg by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val importer = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching { ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            ?: run { importMsg = "Couldn't read that file."; return@rememberLauncherForActivityResult }
        val r = dev.redline.obd.core.data.TorqueCsv.import(text) { Store.newId() }
        val existing = list.map { it.request + "|" + it.header }.toSet()
        val fresh = r.pids.filter { (it.request + "|" + it.header) !in existing }
        app.store.setCustom(list + fresh)
        importMsg = "Imported ${fresh.size} PID${if (fresh.size == 1) "" else "s"}" +
            (if (r.pids.size > fresh.size) ", ${r.pids.size - fresh.size} already present" else "") +
            (if (r.skipped.isNotEmpty()) ". Skipped ${r.skipped.size}: " + r.skipped.take(3).joinToString("; ") { "${it.first} (${it.second})" } else ".")
    }
    val exporter = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(dev.redline.obd.core.data.TorqueCsv.export(list).toByteArray()) } }
        importMsg = "Exported ${list.size} PIDs."
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text(
            "Read sensors your car's ECU exposes beyond the standard set, such as transmission temperature or boost targets. " +
                "Enter the request (e.g. 221940), the header if needed (e.g. 7E1), and an equation using A, B, C… for the reply bytes. " +
                "Equations from Torque PID lists work as-is.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp),
        )
        Panel(padding = false) {
            if (list.isEmpty()) Text("No custom PIDs yet.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            list.forEachIndexed { i, c ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NavRow(c.name, "${c.header.ifBlank { "default" }} · ${c.request} · ${c.equation}", trailing = c.unit) { editing = c }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { creating = true }) { Text("Add") }
            androidx.compose.material3.OutlinedButton(onClick = { importer.launch(arrayOf("text/*", "application/octet-stream", "*/*")) }) { Text("Import CSV") }
            if (list.isNotEmpty()) androidx.compose.material3.OutlinedButton(onClick = { exporter.launch("redline-pids.csv") }) { Text("Export") }
        }
        importMsg?.let { Text(it, Modifier.padding(4.dp, 10.dp), style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(24.dp))
    }
    if (creating || editing != null) {
        CustomPidDialog(
            app, editing,
            onDismiss = { creating = false; editing = null },
            onSave = { c ->
                app.store.setCustom(if (list.any { it.id == c.id }) list.map { if (it.id == c.id) c else it } else list + c)
                creating = false; editing = null
            },
            onDelete = editing?.let { e -> { app.store.setCustom(list.filter { it.id != e.id }); editing = null } },
        )
    }
}

@Composable
private fun CustomPidDialog(app: RedlineApp, initial: CustomPid?, onDismiss: () -> Unit, onSave: (CustomPid) -> Unit, onDelete: (() -> Unit)?) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var short by remember { mutableStateOf(initial?.short ?: "") }
    var request by remember { mutableStateOf(initial?.request ?: "") }
    var header by remember { mutableStateOf(initial?.header ?: "") }
    var eq by remember { mutableStateOf(initial?.equation ?: "A-40") }
    var min by remember { mutableStateOf(initial?.min?.toString() ?: "0") }
    var max by remember { mutableStateOf(initial?.max?.toString() ?: "100") }
    var unit by remember { mutableStateOf(initial?.unit ?: "") }
    var test by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val state by app.obd.state.collectAsState()
    val eqError = Expression.validate(eq)
    val reqOk = request.replace(" ", "").let { it.length >= 2 && it.length % 2 == 0 && it.all { c -> c.isLetterOrDigit() } }
    fun build() = CustomPid(
        initial?.id ?: Store.newId(), name.trim(), short.trim(), request.replace(" ", "").uppercase(), header.trim().uppercase(),
        eq.trim(), min.toDoubleOrNull() ?: 0.0, max.toDoubleOrNull() ?: 100.0, unit.trim(),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New custom PID" else "Edit custom PID") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(short, { short = it }, label = { Text("Short name") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(request, { request = it }, Modifier.weight(1f), label = { Text("Request") }, singleLine = true,
                        isError = request.isNotEmpty() && !reqOk, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                    OutlinedTextField(header, { header = it }, Modifier.weight(1f), label = { Text("Header") }, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                }
                OutlinedTextField(eq, { eq = it }, label = { Text("Equation") }, singleLine = true, isError = eqError != null,
                    supportingText = { if (eqError != null) Text(eqError) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(min, { min = it }, Modifier.weight(1f), label = { Text("Min") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(max, { max = it }, Modifier.weight(1f), label = { Text("Max") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(unit, { unit = it }, Modifier.weight(1f), label = { Text("Unit") }, singleLine = true)
                }
                if (state is ConnState.Connected) {
                    TextButton(enabled = reqOk && eqError == null, onClick = {
                        test = "Asking the car…"
                        scope.launch { test = runCatching { app.obd.testCustom(build()) }.getOrElse { it.message } }
                    }) { Text("Test now") }
                }
                test?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && reqOk && eqError == null, onClick = { onSave(build()) }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete", color = LocalGauge.current.alarm) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

// ------------------------------------------------------------------ console

@Composable
private fun ConsoleContent(app: RedlineApp) {
    val log by app.obd.log.collectAsState()
    val state by app.obd.state.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var traffic by remember { mutableStateOf(app.obd.logTraffic) }
    val listState = rememberLazyListState()
    val g = LocalGauge.current
    DisposableEffect(Unit) {
        app.obd.consoleMode = true
        onDispose { app.obd.consoleMode = false }
    }
    LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.scrollToItem(log.size - 1) }
    val connected = state is ConnState.Connected

    fun send(cmd: String) {
        if (cmd.isBlank() || !connected) return
        scope.launch { runCatching { app.obd.console(cmd.trim().uppercase()) } }
        input = ""
    }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        Text(
            if (connected) "Live polling is paused while this screen is open." else "Not connected. Showing the connection log.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Log all adapter traffic", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.Switch(traffic, { traffic = it; app.obd.logTraffic = it })
            IconButton(onClick = {
                val text = log.joinToString("\n") { "${it.clock} ${it.kind.name.padEnd(5)} ${it.text}" }
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text); putExtra(Intent.EXTRA_SUBJECT, "Redline adapter log")
                }, "Share log"))
            }) { Icon(Icons.Filled.Share, "Share log") }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(10.dp),
            state = listState,
        ) {
            items(log.size) { i ->
                val l = log[i]
                val color = when (l.kind) {
                    LogLine.Kind.TX -> g.accent
                    LogLine.Kind.RX -> MaterialTheme.colorScheme.onSurface
                    LogLine.Kind.ERROR -> g.warn
                    LogLine.Kind.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    (if (l.kind == LogLine.Kind.TX) "> " else "") + l.text,
                    fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = color, lineHeight = 16.sp,
                )
            }
        }
        LazyRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf("ATI", "AT@1", "STI", "ATRV", "ATDPN", "ATDP", "0100", "0902", "03")) { c ->
                AssistChip(onClick = { send(c) }, label = { Text(c, fontFamily = FontFamily.Monospace) }, enabled = connected)
            }
        }
        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input, { input = it }, Modifier.weight(1f), placeholder = { Text("Command") }, singleLine = true, enabled = connected,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send(input) }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { send(input) }, enabled = connected) { Text("Send") }
        }
    }
}

// ------------------------------------------------------------------ about

@Composable
private fun AboutContent() {
    val ctx = LocalContext.current
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "" }
    fun open(url: String) = runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Redline $version", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "A free, open-source OBD-II app for ELM327, STN/OBDLink and compatible adapters over Bluetooth Classic, Bluetooth LE and Wi-Fi. " +
                "Supports CAN, ISO 9141-2, KWP2000, J1850 and J1939. No ads, no accounts, no tracking.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        dev.redline.obd.Links.KOFI?.let { kofi ->
            Spacer(Modifier.height(20.dp))
            Panel {
                Text("Support Redline", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text("Redline is free and always will be. If it saved you a trip to the shop, a coffee helps keep it going.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { open(kofi) }) { Text("Donate on Ko-fi") }
            }
        }
        SectionLabel("Project")
        Panel(padding = false) {
            NavRow("Source code", "github.com/lionblaze55/redline") { open(dev.redline.obd.Links.REPO) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NavRow("Report a problem", "Include the shared log from Adapter console") { open(dev.redline.obd.Links.ISSUES) }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            NavRow("Releases", "Download the latest APK") { open(dev.redline.obd.Links.RELEASES) }
        }
        Text(
            "Licensed under GPL-3.0. Map data © OpenStreetMap contributors. Redline ships no third-party PID lists or DBC files.",
            Modifier.padding(4.dp, 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PhoneSensorSettings(app: RedlineApp) {
    val s by app.store.settings.collectAsState()
    var granted by remember { mutableStateOf(app.sensors.hasLocationPermission()) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) {
        granted = app.sensors.hasLocationPermission(); app.sensors.update()
    }
    Panel(padding = false) {
        ToggleRow("Log GPS with every drive", if (granted) "Route map and GPS speed in your logs" else "Needs location permission", s.gpsLogging && granted) { v ->
            if (v && !granted) launcher.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
            app.store.update { it.copy(gpsLogging = v) }; app.sensors.update()
        }
        ToggleRow("G-meter from the accelerometer", "Acceleration and cornering forces", s.gSensor) { v -> app.store.update { it.copy(gSensor = v) }; app.sensors.update() }
        ChoiceRow("Phone mount", listOf(0, 1, 2), s.phoneMount, { listOf("Portrait", "Landscape, top left", "Landscape, top right")[it] }) { v ->
            app.store.update { it.copy(phoneMount = v) }
        }
    }
}
