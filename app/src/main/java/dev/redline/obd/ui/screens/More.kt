/*
 * More tab: a menu of the less frequently used screens, each opened as a sub-page.
 *
 * Every page has a file of its own: SettingsScreen, CustomPidsScreen, ConsoleScreen, AboutScreen,
 * Vehicles, AlertsScreen, PerformanceSuite, CanMonitor and IntegrationsScreen. To add one, see "Add a
 * screen under More" in the wiki's Code recipes.
 */
package dev.redline.obd.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.redline.obd.RedlineApp
import dev.redline.obd.ui.components.NavRow
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.RowDivider
import dev.redline.obd.ui.components.SectionLabel

/** The pages under More. The name is also what MainActivity's screenshot extras use to open one directly. */
private enum class Sub { NONE, SETTINGS, CUSTOM, PERF, CONSOLE, ABOUT, VEHICLES, ALERTS, CAN, INTEGRATIONS }

/** The menu, or the page that was opened from it. [initial], [perfTab] and [autoMonitor] open one directly, for screenshots. */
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
            RowDivider()
            NavRow("Alerts", "Sound and voice warnings", trailing = "${rules.count { it.enabled }} on") { sub = Sub.ALERTS }
        }
        SectionLabel("Tools")
        Panel(padding = false) {
            NavRow("Performance", "0–60, quarter mile, braking, dyno, G-meter") { sub = Sub.PERF }
            RowDivider()
            NavRow("Custom PIDs", "Manufacturer sensors; import Torque-format CSV files", trailing = "${custom.size}") { sub = Sub.CUSTOM }
            RowDivider()
            NavRow("CAN bus monitor", "Raw traffic and DBC signal decoding", trailing = dbc?.let { "${it.allSignals.size} signals" }) { sub = Sub.CAN }
            RowDivider()
            NavRow("Adapter console", "Send AT and OBD commands, view the connection log") { sub = Sub.CONSOLE }
        }
        SectionLabel("Integrations")
        Panel(padding = false) {
            NavRow("Automation & sharing", "Auto-start with your car, widget, Tasker broadcast, live upload") { sub = Sub.INTEGRATIONS }
        }
        SectionLabel("App")
        Panel(padding = false) {
            NavRow("Settings", "Units, connection, dashboard mode, recording") { sub = Sub.SETTINGS }
            RowDivider()
            NavRow("About Redline") { sub = Sub.ABOUT }
        }
    }
}

/** The frame every page under More sits in: a back arrow and a title. */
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
