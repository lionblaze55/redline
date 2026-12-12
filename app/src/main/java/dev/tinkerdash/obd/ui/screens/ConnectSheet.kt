/*
 * Connect sheet: pick an adapter and watch the connection come up.
 *
 * Sections, top to bottom: current status (with the init step while connecting, or the error and
 * a retry button if it failed), paired Bluetooth Classic devices, a live BLE scan, Wi-Fi, and the
 * three simulators. Devices whose names look like OBD adapters (OBD, ELM, Vgate, vLinker...)
 * are listed first.
 */
package dev.tinkerdash.obd.ui.screens

import android.Manifest
import android.annotation.SuppressLint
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
import androidx.compose.material3.HorizontalDivider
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
import dev.tinkerdash.obd.TinkerdashApp
import dev.tinkerdash.obd.core.ConnState
import dev.tinkerdash.obd.core.transport.BleTransport
import dev.tinkerdash.obd.core.transport.ConnectTarget
import dev.tinkerdash.obd.ui.components.Panel
import dev.tinkerdash.obd.ui.components.SectionLabel
import dev.tinkerdash.obd.ui.components.StatusDot
import dev.tinkerdash.obd.ui.theme.LocalGauge
import kotlinx.coroutines.delay

/** A Bluetooth device in the list. [obd] is true when the name looks like an OBD adapter. */
private data class Device(val name: String, val address: String, val ble: Boolean, val obd: Boolean)

/** Android 12+ needs BLUETOOTH_SCAN and BLUETOOTH_CONNECT; older versions need location for BLE scans. */
private fun btPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

private fun hasAll(ctx: Context, perms: Array<String>) =
    perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

/** The bottom sheet opened from the top bar or any "Connect" button. */
@SuppressLint("MissingPermission")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectSheet(app: TinkerdashApp, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val state by app.obd.state.collectAsState()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var granted by remember { mutableStateOf(hasAll(ctx, btPermissions())) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Only Bluetooth is required here; notifications and location are optional extras.
        granted = hasAll(ctx, btPermissions())
        app.sensors.update()
    }
    LaunchedEffect(Unit) {
        // Ask for everything in one request: Android shows only one permission request at a time,
        // so launching two back to back silently drops the second.
        val wanted = buildList {
            addAll(btPermissions())
            // Keeps the "Connected" notification (and so the connection) alive in the background.
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            // GPS logging is on by default; without this the route map stays empty.
            if (app.store.settings.value.gpsLogging) add(Manifest.permission.ACCESS_FINE_LOCATION)
        }.distinct().filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isNotEmpty()) launcher.launch(wanted.toTypedArray())
    }

    val btAdapter = remember { (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter }
    val paired = remember(granted) {
        if (!granted || btAdapter == null) emptyList()
        else runCatching {
            btAdapter.bondedDevices.map { Device(it.name ?: "Unknown", it.address, false, BleTransport.looksLikeObd(it.name)) }
                .sortedWith(compareByDescending<Device> { it.obd }.thenBy { it.name })
        }.getOrDefault(emptyList())
    }
    val ble = remember { mutableStateListOf<Device>() }
    var scanning by remember { mutableStateOf(false) }
    val scanCb = remember {
        object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull() ?: return
                if (ble.none { it.address == result.device.address }) {
                    ble += Device(name, result.device.address, true, BleTransport.looksLikeObd(name))
                    ble.sortWith(compareByDescending<Device> { it.obd }.thenBy { it.name })
                }
            }
        }
    }
    LaunchedEffect(scanning) {
        if (scanning) {
            runCatching {
                btAdapter?.bluetoothLeScanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCb)
            }
            delay(12_000)
            runCatching { btAdapter?.bluetoothLeScanner?.stopScan(scanCb) }
            scanning = false
        }
    }
    DisposableEffect(Unit) { onDispose { runCatching { btAdapter?.bluetoothLeScanner?.stopScan(scanCb) } } }

    fun connect(t: ConnectTarget) {
        if (scanning) { runCatching { btAdapter?.bluetoothLeScanner?.stopScan(scanCb) }; scanning = false }
        app.store.update { it.copy(lastTarget = t.encode()) }
        app.obd.connect(t)
    }

    val g = LocalGauge.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
            item {
                Text("Adapter", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp))
                StatusPanel(app, state)
            }

            if (btAdapter == null) {
                item { SectionLabel("Bluetooth"); Text("This device has no Bluetooth.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else if (!granted) {
                item {
                    SectionLabel("Bluetooth")
                    Panel {
                        Text("Tinkerdash needs Bluetooth permission to find your adapter.", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { launcher.launch(btPermissions()) }) { Text("Allow Bluetooth") }
                    }
                }
            } else if (!btAdapter.isEnabled) {
                item {
                    SectionLabel("Bluetooth")
                    Panel {
                        Text("Bluetooth is off.", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("Open Bluetooth settings") }
                    }
                }
            } else {
                item { SectionLabel("Paired adapters") }
                item {
                    Panel(padding = false) {
                        if (paired.isEmpty()) {
                            Text(
                                "No paired devices. Pair your adapter in Android Bluetooth settings first (PIN is usually 1234 or 0000).",
                                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        paired.forEachIndexed { i, d ->
                            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            DeviceRow(d) { connect(ConnectTarget.Classic(d.address, d.name)) }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        TextButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }, Modifier.padding(horizontal = 8.dp)) {
                            Text("Pair a new adapter")
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("Bluetooth LE", Modifier.weight(1f))
                        if (scanning) CircularProgressIndicator(Modifier.size(16.dp).padding(top = 12.dp), strokeWidth = 2.dp)
                        else TextButton(onClick = { ble.clear(); scanning = true }, Modifier.padding(top = 12.dp)) { Text("Scan") }
                    }
                }
                item {
                    Panel(padding = false) {
                        if (ble.isEmpty()) {
                            Text(
                                if (scanning) "Looking for BLE adapters…" else "For adapters like Vgate iCar Pro BLE, vLinker, Veepeak BLE and OBDLink CX. No pairing needed.",
                                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        ble.forEachIndexed { i, d ->
                            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            DeviceRow(d) { connect(ConnectTarget.Ble(d.address, d.name)) }
                        }
                    }
                }
            }

            item { SectionLabel("Wi-Fi") }
            item { WifiPanel { h, p -> connect(ConnectTarget.Wifi(h, p)) } }

            item { SectionLabel("No adapter?") }
            item {
                Panel(padding = false) {
                    DeviceRow(Device("Simulator · CAN", "Modern car (2008+), turbo petrol", false, false)) { connect(ConnectTarget.Demo(false)) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DeviceRow(Device("Simulator · K-line", "ISO 9141-2, like most late-90s European cars", false, false)) { connect(ConnectTarget.Demo(true)) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DeviceRow(Device("Simulator · J1939", "Heavy-duty diesel truck", false, false)) { connect(ConnectTarget.Demo(false, j1939 = true)) }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * Connection status card: progress while connecting, adapter and protocol when connected, the reason when it failed.
 */
@Composable
private fun StatusPanel(app: TinkerdashApp, state: ConnState) {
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
