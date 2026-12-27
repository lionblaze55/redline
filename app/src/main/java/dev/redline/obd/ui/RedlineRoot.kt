package dev.redline.obd.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.CarStatus
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.obd.Calculated
import dev.redline.obd.ui.components.AlertBanner
import dev.redline.obd.ui.components.StatusDot
import dev.redline.obd.ui.components.UpdatePopup
import dev.redline.obd.ui.screens.WhichCarDialog
import dev.redline.obd.ui.screens.ConnectSheet
import dev.redline.obd.ui.screens.DashboardScreen
import dev.redline.obd.ui.screens.DiagnoseScreen
import dev.redline.obd.ui.screens.DriveMode
import dev.redline.obd.ui.screens.LiveScreen
import dev.redline.obd.ui.screens.MoreScreen
import dev.redline.obd.ui.screens.SessionsScreen
import dev.redline.obd.ui.theme.LocalGauge
import java.util.Locale

/** Bottom navigation tabs, in display order. */
enum class Tab(val label: String) { DASH("Dashboard"), LIVE("Live data"), DIAG("Diagnose"), LOGS("Logs"), MORE("More") }

/**
 * Top of the Compose UI: the top bar with connection status, the five bottom-navigation tabs,
 * the connect sheet, the alert banner, and full-screen dashboard mode (which replaces everything
 * else and hides the system bars via [onImmersive]).
 *
 * The initial* parameters open the UI in a particular state. The app itself only uses the
 * defaults; ScreenshotTest uses them to render each screen without simulating taps.
 */
@Composable
fun RedlineRoot(
    app: RedlineApp, onImmersive: (Boolean) -> Unit, initialTab: Tab = Tab.DASH, initialDrive: Boolean = false,
    initialSub: String? = null, perfTab: Int = 0, autoMonitor: Boolean = false,
) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var driveMode by rememberSaveable { mutableStateOf(initialDrive) }
    var showConnect by rememberSaveable { mutableStateOf(false) }
    val state by app.obd.state.collectAsState()
    val settings by app.store.settings.collectAsState()

    // Optionally jump straight into dashboard mode when the link comes up.
    var wasConnected by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state) {
        val c = state is ConnState.Connected
        if (c && !wasConnected) {
            showConnect = false
            if (settings.dashboardOnConnect) driveMode = true
        }
        wasConnected = c
    }
    LaunchedEffect(driveMode) { onImmersive(driveMode) }
    // Look for a newer release once per launch (Settings › Updates can turn this off).
    LaunchedEffect(Unit) { if (settings.checkUpdatesOnLaunch && app.updates.enabled) app.updates.checkOnLaunch() }

    if (!driveMode) UpdatePopup(app)
    WhichCarDialog(app) // the connected car reported a VIN no saved car has
    if (driveMode) {
        BackHandler { driveMode = false }
        DriveMode(app, onExit = { driveMode = false }, onConnect = { driveMode = false; showConnect = true })
        return
    }

    Scaffold(
        topBar = { TopBar(app, state, onConnectClick = { showConnect = true }) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = {
                            Icon(
                                when (t) {
                                    Tab.DASH -> Icons.Filled.Home
                                    Tab.LIVE -> Icons.Filled.List
                                    Tab.DIAG -> Icons.Filled.Build
                                    Tab.LOGS -> Icons.Filled.DateRange
                                    Tab.MORE -> Icons.Filled.Settings
                                }, null,
                            )
                        },
                        label = { Text(t.label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primaryContainer),
                    )
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.DASH -> DashboardScreen(app, onDriveMode = { driveMode = true })
                Tab.LIVE -> LiveScreen(app)
                Tab.DIAG -> DiagnoseScreen(app, onConnect = { showConnect = true })
                Tab.LOGS -> SessionsScreen(app, onReplay = { tab = Tab.DASH })
                Tab.MORE -> MoreScreen(app, initialSub, perfTab, autoMonitor)
            }
            AlertBanner(app, Modifier.align(Alignment.TopCenter))
        }
    }

    if (showConnect) ConnectSheet(app, onDismiss = { showConnect = false })
}

/**
 * App bar: title and a status pill (grey "Connect", amber while connecting, green with the
 * adapter name and battery voltage when connected, red after a failure). Tapping it opens the
 * connect sheet.
 */
@Composable
private fun TopBar(app: RedlineApp, state: ConnState, onConnectClick: () -> Unit) {
    val g = LocalGauge.current
    val values by app.obd.values.collectAsState()
    val recording by app.obd.recording.collectAsState()
    val car by app.obd.carStatus.collectAsState()
    Row(
        Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Redline", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        val (dot, text) = when (state) {
            is ConnState.Disconnected -> g.muted to "Connect"
            is ConnState.Connecting -> g.warn to state.step
            is ConnState.Connected -> (if (car == CarStatus.ANSWERING) g.good else g.warn) to buildString {
                // Still connected to the adapter, but the car has stopped answering: say so.
                append(when (car) {
                    CarStatus.ANSWERING -> state.target.label
                    CarStatus.OFF -> "Car is off"
                    CarStatus.LOST -> "Lost the car, retrying"
                })
                values[Calculated.VOLTAGE.key]?.let { append(String.format(Locale.US, " · %.1f V", it)) }
            }
            is ConnState.Failed -> g.alarm to "Not connected"
            is ConnState.Replaying -> g.accent to "Replay · ${(state.progress * 100).toInt()}%"
        }
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onConnectClick).padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 240.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusDot(dot)
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (recording) {
                Spacer(Modifier.width(2.dp))
                StatusDot(g.alarm, 6)
            }
        }
    }
}
