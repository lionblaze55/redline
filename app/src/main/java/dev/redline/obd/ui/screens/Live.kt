/*
 * Live data tab: every sensor the car reports, as a filterable list with a sparkline of the last
 * 60 seconds and the minimum and maximum over that window. Tap a row to expand its graph; long-press
 * (or use the buttons in the expanded row) to pin it to the top, hide it, or add it to the first
 * dashboard page.
 *
 * Every visible sensor is subscribed while this tab is open, which is much slower per sensor than a
 * dashboard page showing a handful, so the screen says so. Hidden sensors are left out of that
 * subscription, so hiding the ones you never read speeds up the rest. Pins and hides are stored in
 * AppSettings (pinnedSensors, hiddenSensors) and survive reconnects and restarts.
 */
package dev.redline.obd.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.AppSettings
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.Tile
import dev.redline.obd.core.data.TileStyle
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.obd.Metric
import dev.redline.obd.ui.components.ChartSeries
import dev.redline.obd.ui.components.EmptyState
import dev.redline.obd.ui.components.LineChart
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.Sparkline
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric

@Composable
fun LiveScreen(app: RedlineApp) {
    val state by app.obd.state.collectAsState()
    val values by app.obd.values.collectAsState()
    val settings by app.store.settings.collectAsState()
    val custom by app.store.customPids.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val connected = state as? ConnState.Connected
    var query by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<String?>(null) }
    var showHidden by remember { mutableStateOf(false) }

    val metrics = remember(connected?.info, custom) {
        val sup = connected?.info?.supportedPids ?: return@remember emptyList<Metric>()
        MetricCatalog.all(custom).filter { MetricCatalog.available(it, sup) && !it.key.startsWith("trip.") }
    }
    val hidden = settings.hiddenSensors
    // Only visible sensors are polled for this tab.
    val polled = remember(metrics, hidden) { metrics.map { it.key }.filterNot { it in hidden }.toSet() }
    DisposableEffect(polled) {
        app.obd.subscribe("live", polled)
        onDispose { app.obd.unsubscribe("live") }
    }

    if (connected == null) {
        EmptyState("No live data", "Connect to an adapter to see every sensor your car reports, with history.")
        return
    }
    val g = LocalGauge.current
    val matches = metrics.filter { query.isBlank() || it.name.contains(query, true) || it.short.contains(query, true) }
    val byKey = matches.associateBy { it.key }
    val pinned = settings.pinnedSensors.mapNotNull { byKey[it] }.filterNot { it.key in hidden }
    val pinnedKeys = pinned.map { it.key }.toSet()
    val rest = matches.filterNot { it.key in hidden || it.key in pinnedKeys }
    val hiddenList = matches.filter { it.key in hidden }

    @Composable
    fun Rows(list: List<Metric>, isHidden: Boolean = false) {
        Panel(padding = false) {
            list.forEachIndexed { i, m ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                MetricRow(app, m, values[m.key], fmt, g.accent, isHidden, expanded == m.key, settings) {
                    expanded = if (expanded == m.key) null else m.key
                }
            }
        }
    }
    @Composable
    fun Header(text: String) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp))
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                placeholder = { Text("Filter ${metrics.count { it.key !in hidden }} sensors") }, singleLine = true)
            Text(
                "Polling everything at once is slower than a dashboard page. Long-press a sensor to pin it to the top or hide it; " +
                    "hidden sensors aren't polled here, so the rest update faster.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp, start = 4.dp, end = 4.dp),
            )
        }
        if (pinned.isNotEmpty()) {
            item(key = "h-pinned") { Header("Pinned") }
            item(key = "p-pinned") { Rows(pinned) }
        }
        rest.groupBy { it.category }.forEach { (cat, list) ->
            item(key = "h-$cat") { Header(cat) }
            item(key = "p-$cat") { Rows(list) }
        }
        if (hiddenList.isNotEmpty()) {
            item(key = "h-hidden") {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    TextButton(onClick = { showHidden = !showHidden }) {
                        Text((if (showHidden) "▾ " else "▸ ") + "Hidden (${hiddenList.size})")
                    }
                    Spacer(Modifier.weight(1f))
                    if (showHidden) TextButton(onClick = {
                        app.store.update { s -> s.copy(hiddenSensors = s.hiddenSensors - hiddenList.map { it.key }.toSet()) }
                    }) { Text("Show all") }
                }
            }
            if (showHidden) item(key = "p-hidden") { Rows(hiddenList, isHidden = true) }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** One sensor: name, sparkline and value; tap to expand its 60-second graph, long-press for pin/hide. */
@Composable
private fun MetricRow(
    app: RedlineApp, m: Metric, v: Double?, fmt: UnitFormatter, accent: androidx.compose.ui.graphics.Color,
    isHidden: Boolean, isExpanded: Boolean, settings: AppSettings, onToggle: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val isPinned = m.key in settings.pinnedSensors
    val (t, h) = app.obd.history(m.key).snapshot(System.currentTimeMillis() - 60_000)
    Box {
        Column(Modifier.fillMaxWidth()
            .combinedClickable(onClick = onToggle, onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menu = true })
            .animateContentSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                        modifier = if (isHidden) Modifier.alpha(0.6f) else Modifier)
                }
                if (isHidden) {
                    Text("not polled", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    if (!isExpanded && h.size > 2) {
                        Sparkline(t, h, accent, Modifier.width(64.dp).height(22.dp))
                        Spacer(Modifier.width(12.dp))
                    }
                    Text(fmt.format(m, v), style = Numeric, fontSize = 18.sp)
                    val u = fmt.unit(m)
                    if (u.isNotEmpty()) Text(" $u", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (isExpanded) {
                if (!isHidden) {
                    Spacer(Modifier.height(10.dp))
                    val conv = FloatArray(h.size) { fmt.convert(m.quantity, h[it].toDouble()).toFloat() }
                    LineChart(listOf(ChartSeries(t, conv, accent)), Modifier.fillMaxWidth().height(140.dp), windowMs = 60_000)
                    if (conv.isNotEmpty()) Text(
                        "60 s · min ${"%.1f".format(conv.min())} · max ${"%.1f".format(conv.max())}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                Row {
                    Spacer(Modifier.weight(1f))
                    if (!isHidden) TextButton(onClick = { togglePin(app, m.key) }) { Text(if (isPinned) "Unpin" else "Pin") }
                    TextButton(onClick = { toggleHidden(app, m.key) }) { Text(if (isHidden) "Show" else "Hide") }
                    TextButton(onClick = { pinToDashboard(app, m) }) { Text("Add to dashboard") }
                }
            }
        }
        DropdownMenu(menu, { menu = false }) {
            if (!isHidden) DropdownMenuItem({ Text(if (isPinned) "Unpin" else "Pin to top") }, { menu = false; togglePin(app, m.key) })
            DropdownMenuItem({ Text(if (isHidden) "Show in list" else "Hide") }, { menu = false; toggleHidden(app, m.key) })
            DropdownMenuItem({ Text("Add to dashboard") }, { menu = false; pinToDashboard(app, m) })
        }
    }
}

private fun togglePin(app: RedlineApp, key: String) = app.store.update { s ->
    s.copy(pinnedSensors = if (key in s.pinnedSensors) s.pinnedSensors - key else s.pinnedSensors + key)
}

/** Hiding also unpins, so a sensor is never both. */
private fun toggleHidden(app: RedlineApp, key: String) = app.store.update { s ->
    if (key in s.hiddenSensors) s.copy(hiddenSensors = s.hiddenSensors - key)
    else s.copy(hiddenSensors = s.hiddenSensors + key, pinnedSensors = s.pinnedSensors - key)
}

private fun pinToDashboard(app: RedlineApp, m: Metric) {
    val pages = app.store.pages.value
    if (pages.isEmpty()) return
    val first = pages[0]
    app.store.setPages(listOf(first.copy(tiles = first.tiles + Tile(Store.newId(), m.key, TileStyle.DIGITAL))) + pages.drop(1))
}
