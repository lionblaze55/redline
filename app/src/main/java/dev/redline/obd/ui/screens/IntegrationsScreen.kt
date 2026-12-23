/*
 * More › Integrations: starting with the car's Bluetooth, the home-screen widget, the broadcast
 * for Tasker and similar apps, and live HTTP upload. The work itself is done by AutoStartReceiver,
 * LiveWidget and Integrations.
 */
package dev.redline.obd.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.obd.Calculated
import dev.redline.obd.ui.components.ChoiceRow
import dev.redline.obd.ui.components.NavRow
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.Segmented
import dev.redline.obd.ui.components.ToggleRow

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
                    runCatching { settingsLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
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

/** True if battery optimisation is off for Redline, so Android won't stop it in the background. */
private fun isUnrestricted(ctx: Context): Boolean =
    (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
