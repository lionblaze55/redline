/*
 * Connect sheet: pick an adapter and watch the connection come up.
 *
 * Sections, top to bottom: current status (with the init step while connecting, or the error and
 * a retry button if it failed), paired Bluetooth Classic devices, a live BLE scan, Wi-Fi, and the
 * three simulators. Devices whose names look like OBD adapters (OBD, ELM, Vgate, vLinker...)
 * are listed first.
 */
package dev.redline.obd.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.transport.BleTransport
import dev.redline.obd.core.transport.ConnectTarget
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.RowDivider
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.StatusDot
import dev.redline.obd.ui.theme.LocalGauge
import kotlinx.coroutines.delay

/** A Bluetooth device in the list. [obd] is true when the name looks like an OBD adapter. */
private data class Device(val name: String, val address: String, val obd: Boolean = false)

private val ADAPTERS_FIRST = compareByDescending<Device> { it.obd }.thenBy { it.name }

/** Android 12+ needs BLUETOOTH_SCAN and BLUETOOTH_CONNECT; older versions need location for BLE scans. */
private fun btPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

/** True if every one of [perms] has been granted. */
private fun hasAll(ctx: Context, perms: Array<String>) =
    perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

/**
 * The bottom sheet opened from the status bar or any "Connect" button. It asks for the permissions
 * Bluetooth needs when it opens, and stays open after a tap so the connection can be watched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectSheet(app: RedlineApp, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val state by app.obd.state.collectAsState()
    var granted by remember { mutableStateOf(hasAll(ctx, btPermissions())) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Only Bluetooth is required here; notifications and location are optional extras.
        granted = hasAll(ctx, btPermissions())
        app.sensors.update()
    }
    LaunchedEffect(Unit) {
        val missing = usefulPermissions(app).filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) askPermission.launch(missing.toTypedArray())
    }

    val bluetooth = remember { (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter }
    val paired = remember(granted) { if (granted && bluetooth != null) pairedDevices(bluetooth) else emptyList() }
    val scan = remember(bluetooth) { BleScan(bluetooth) }
    LaunchedEffect(scan.running) { if (scan.running) scan.run() }
    DisposableEffect(Unit) { onDispose { scan.stop() } }

    fun connect(t: ConnectTarget) {
        scan.stop() // scanning and connecting at once makes both unreliable
        app.store.update { it.copy(lastTarget = t.encode()) }
        app.obd.connect(t)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
            item {
                Text("Adapter", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp))
                StatusPanel(app, state)
            }
            fun openSettings() = ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            when {
                bluetooth == null -> item { SectionLabel("Bluetooth"); Text("This device has no Bluetooth.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                !granted -> item {
                    BluetoothProblem("Redline needs Bluetooth permission to find your adapter.", "Allow Bluetooth") { askPermission.launch(btPermissions()) }
                }
                !bluetooth.isEnabled -> item { BluetoothProblem("Bluetooth is off.", "Open Bluetooth settings", ::openSettings) }
                else -> {
                    item { PairedSection(paired, onPair = ::openSettings) { connect(ConnectTarget.Classic(it.address, it.name)) } }
                    item { BleSection(scan) { connect(ConnectTarget.Ble(it.address, it.name)) } }
                }
            }
            item { SectionLabel("Wi-Fi"); WifiPanel { h, p -> connect(ConnectTarget.Wifi(h, p)) } }
            item { SimulatorSection(::connect); Spacer(Modifier.height(24.dp)) }
        }
    }
}

/**
 * Everything worth asking for when the sheet opens. It has to be one request: Android shows only one
 * at a time, so launching two back to back silently drops the second.
 */
private fun usefulPermissions(app: RedlineApp): List<String> = buildList {
    addAll(btPermissions())
    // Keeps the "Connected" notification (and so the connection) alive in the background.
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    // GPS logging is on by default; without this the route map stays empty.
    if (app.store.settings.value.gpsLogging) add(Manifest.permission.ACCESS_FINE_LOCATION)
}.distinct()

/** Bluetooth Classic devices paired in Android's settings, likely adapters first. */
@SuppressLint("MissingPermission")
private fun pairedDevices(bluetooth: BluetoothAdapter): List<Device> = runCatching {
    bluetooth.bondedDevices.map { Device(it.name ?: "Unknown", it.address, BleTransport.looksLikeObd(it.name)) }.sortedWith(ADAPTERS_FIRST)
}.getOrDefault(emptyList())

/** A Bluetooth LE scan and what it has [found]. Setting [running] starts it; it stops itself after 12 seconds. */
@SuppressLint("MissingPermission")
private class BleScan(private val bluetooth: BluetoothAdapter?) {
    val found = mutableStateListOf<Device>()
    var running by mutableStateOf(false)

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull() ?: return
            if (found.any { it.address == result.device.address }) return
            found += Device(name, result.device.address, BleTransport.looksLikeObd(name))
            found.sortWith(ADAPTERS_FIRST)
        }
    }

    suspend fun run() {
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { bluetooth?.bluetoothLeScanner?.startScan(null, settings, callback) }
        delay(12_000)
        stop()
    }

    fun stop() {
        runCatching { bluetooth?.bluetoothLeScanner?.stopScan(callback) }
        running = false
    }
}

/** Shown instead of the device lists when Bluetooth can't be used yet, with a button that fixes it. */
@Composable
private fun BluetoothProblem(text: String, action: String, onFix: () -> Unit) {
    SectionLabel("Bluetooth")
    Panel {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        Button(onClick = onFix) { Text(action) }
    }
}

/** Bluetooth Classic adapters, which have to be paired in Android's settings first. */
@Composable
private fun PairedSection(devices: List<Device>, onPair: () -> Unit, onPick: (Device) -> Unit) {
    SectionLabel("Paired adapters")
    Panel(padding = false) {
        if (devices.isEmpty()) EmptyHint("No paired devices. Pair your adapter in Android Bluetooth settings first (PIN is usually 1234 or 0000).")
        devices.forEachIndexed { i, d -> if (i > 0) RowDivider(); DeviceRow(d) { onPick(d) } }
        RowDivider()
        TextButton(onClick = onPair, Modifier.padding(horizontal = 8.dp)) { Text("Pair a new adapter") }
    }
}

/** Bluetooth LE adapters, which are found by scanning and need no pairing. */
@Composable
private fun BleSection(scan: BleScan, onPick: (Device) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionLabel("Bluetooth LE", Modifier.weight(1f))
        if (scan.running) CircularProgressIndicator(Modifier.size(16.dp).padding(top = 12.dp), strokeWidth = 2.dp)
        else TextButton(onClick = { scan.found.clear(); scan.running = true }, Modifier.padding(top = 12.dp)) { Text("Scan") }
    }
    Panel(padding = false) {
        if (scan.found.isEmpty()) EmptyHint(
            if (scan.running) "Looking for BLE adapters…"
            else "For adapters like Vgate iCar Pro BLE, vLinker, Veepeak BLE and OBDLink CX. No pairing needed.",
        )
        scan.found.forEachIndexed { i, d -> if (i > 0) RowDivider(); DeviceRow(d) { onPick(d) } }
    }
}

/** The built-in simulated cars. */
@Composable
private fun SimulatorSection(onPick: (ConnectTarget) -> Unit) {
    SectionLabel("No adapter?")
    Panel(padding = false) {
        DeviceRow(Device("Simulator · CAN", "Modern car (2008+), turbo petrol")) { onPick(ConnectTarget.Demo(false)) }
        RowDivider()
        DeviceRow(Device("Simulator · K-line", "ISO 9141-2, like most late-90s European cars")) { onPick(ConnectTarget.Demo(true)) }
        RowDivider()
        DeviceRow(Device("Simulator · J1939", "Heavy-duty diesel truck")) { onPick(ConnectTarget.Demo(false, j1939 = true)) }
    }
}

/** Grey text in an empty list, saying what to do. */
@Composable
private fun EmptyHint(text: String) =
    Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * Connection status card: progress while connecting, adapter and protocol when connected, the reason when it failed.
 */
@Composable
private fun StatusPanel(app: RedlineApp, state: ConnState) {
    val g = LocalGauge.current
    Panel {
        when (state) {
            is ConnState.Disconnected -> Text("Not connected. Pick your adapter below.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            is ConnState.Replaying -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Replaying ${state.title}", Modifier.weight(1f))
                TextButton(onClick = { app.obd.stopReplay() }) { Text("Stop") }
            }
            is ConnState.Connecting -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(state.target.label, style = MaterialTheme.typography.titleSmall)
                    Text(state.step, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { app.obd.disconnect() }) { Text("Cancel") }
            }
            is ConnState.Connected -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(g.good)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(state.target.label, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${state.info.chipLabel} · ${state.info.protocol.label}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onClick = { app.obd.disconnect() }) { Text("Disconnect") }
                }
                val i = state.info
                Spacer(Modifier.height(10.dp))
                Text(
                    "${i.supportedPids.size} sensors · ${i.ecus.size} ECU${if (i.ecus.size == 1) "" else "s"}" +
                        (if (i.multiPid) " · batched requests" else "") +
                        (if (i.likelyClone) " · clone chip detected" else ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is ConnState.Failed -> {
                Row(verticalAlignment = Alignment.Top) {
                    StatusDot(g.alarm)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Couldn't connect to ${state.target.label}", style = MaterialTheme.typography.titleSmall)
                        Text(state.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row {
                    TextButton(onClick = { app.obd.connect(state.target) }) { Text("Try again") }
                    Text(
                        "Tip: More › Settings › Slow adapter mode helps with some clones.",
                        Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** One device to tap, marked "OBD" if its name looks like an adapter's. */
@Composable
private fun DeviceRow(d: Device, onClick: () -> Unit) {
    val g = LocalGauge.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(d.name, style = MaterialTheme.typography.bodyLarge)
            Text(d.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (d.obd) Text("OBD", style = MaterialTheme.typography.labelSmall, color = g.accent)
    }
}

/** Host and port for Wi-Fi adapters, defaulting to the common 192.168.0.10:35000. */
@Composable
private fun WifiPanel(onConnect: (String, Int) -> Unit) {
    var host by remember { mutableStateOf("192.168.0.10") }
    var port by remember { mutableStateOf("35000") }
    Panel {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(host, { host = it }, Modifier.weight(2f), label = { Text("Address") }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
            OutlinedTextField(port, { port = it.filter(Char::isDigit) }, Modifier.weight(1f), label = { Text("Port") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        Spacer(Modifier.height(10.dp))
        Button(onClick = { onConnect(host.trim(), port.toIntOrNull() ?: 35000) }) { Text("Connect over Wi-Fi") }
    }
}
