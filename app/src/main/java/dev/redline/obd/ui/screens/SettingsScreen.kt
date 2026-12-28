/*
 * More › Settings: units, appearance, dashboard mode, recording, phone sensors, connection options
 * and updates.
 *
 * Every row reads from and writes straight to Store.settings, so there is no Save button and nothing
 * to keep in step.
 */
package dev.redline.obd.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.data.AppSettings
import dev.redline.obd.core.data.EconomyUnit
import dev.redline.obd.core.data.PressureUnit
import dev.redline.obd.core.data.ThemeMode
import dev.redline.obd.core.obd.ObdProtocol
import dev.redline.obd.ui.components.ChoiceRow
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.RowDivider
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.Segmented
import dev.redline.obd.ui.components.ToggleRow
import dev.redline.obd.ui.components.UpdateSettings
import kotlinx.coroutines.launch

/** All settings, grouped the same way as the wiki's Settings reference. */
@Composable
fun SettingsContent(app: RedlineApp) {
    val s by app.store.settings.collectAsState()
    fun set(f: (AppSettings) -> AppSettings) = app.store.update(f)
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
            RowDivider()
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
        UpdateSettings(app)
        Spacer(Modifier.height(32.dp))
    }
}

/** GPS logging (which needs the location permission), the G-meter and how the phone is mounted. */
@Composable
private fun PhoneSensorSettings(app: RedlineApp) {
    val s by app.store.settings.collectAsState()
    var granted by remember { mutableStateOf(app.sensors.hasLocationPermission()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = app.sensors.hasLocationPermission(); app.sensors.update()
    }
    Panel(padding = false) {
        ToggleRow("Log GPS with every drive", if (granted) "Route map and GPS speed in your logs" else "Needs location permission", s.gpsLogging && granted) { v ->
            if (v && !granted) launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            app.store.update { it.copy(gpsLogging = v) }; app.sensors.update()
        }
        ToggleRow("G-meter from the accelerometer", "Acceleration and cornering forces", s.gSensor) { v -> app.store.update { it.copy(gSensor = v) }; app.sensors.update() }
        ChoiceRow("Phone mount", listOf(0, 1, 2), s.phoneMount, { listOf("Portrait", "Landscape, top left", "Landscape, top right")[it] }) { v ->
            app.store.update { it.copy(phoneMount = v) }
        }
    }
}
