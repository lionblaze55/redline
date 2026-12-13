/*
 * Live data tab: every sensor the car reports, as a filterable list with a sparkline of the last
 * 60 seconds and the minimum and maximum over that window. Tap a row to expand its graph; "Add to
 * dashboard" pins it to the first dashboard page.
 *
 * All supported PIDs are subscribed while this tab is open, which is much slower per sensor than a
 * dashboard page showing a handful, so the screen says so.
 */
package dev.redline.obd.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.ConnState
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

    val metrics = remember(connected?.info, custom) {
        val sup = connected?.info?.supportedPids ?: return@remember emptyList<Metric>()
        MetricCatalog.all(custom).filter { MetricCatalog.available(it, sup) && !it.key.startsWith("trip.") }
    }
    DisposableEffect(metrics) {
        app.obd.subscribe("live", metrics.map { it.key }.toSet())
        onDispose { app.obd.unsubscribe("live") }
    }

    if (connected == null) {
        EmptyState("No live data", "Connect to an adapter to see every sensor your car reports, with history.")
        return
    }
    val g = LocalGauge.current
    val shown = metrics.filter { query.isBlank() || it.name.contains(query, true) || it.short.contains(query, true) }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                placeholder = { Text("Filter ${metrics.size} sensors") }, singleLine = true)
            Text(
                "Polling everything at once is slower than a dashboard page. For the fastest updates, put the sensors you care about on a dashboard.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp, start = 4.dp, end = 4.dp),
            )
        }
        val groups = shown.groupBy { it.category }
        groups.forEach { (cat, list) ->
            item(key = "h-$cat") {
                Text(cat.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 8.dp))
            }
            item(key = "p-$cat") {
                Panel(padding = false) {
                    list.forEachIndexed { i, m ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        val v = values[m.key]
                        val (t, h) = app.obd.history(m.key).snapshot(System.currentTimeMillis() - 60_000)
                        Column(Modifier.fillMaxWidth().clickable { expanded = if (expanded == m.key) null else m.key }.animateContentSize()
                            .padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(m.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                                }
                                if (expanded != m.key && h.size > 2) {
                                    Sparkline(t, h, g.accent, Modifier.width(64.dp).height(22.dp))
                                    Spacer(Modifier.width(12.dp))
                                }
                                Text(fmt.format(m, v), style = Numeric, fontSize = 18.sp)
                                val u = fmt.unit(m)
                                if (u.isNotEmpty()) Text(" $u", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (expanded == m.key) {
                                Spacer(Modifier.height(10.dp))
                                val conv = FloatArray(h.size) { fmt.convert(m.quantity, h[it].toDouble()).toFloat() }
                                LineChart(listOf(ChartSeries(t, conv, g.accent)), Modifier.fillMaxWidth().height(140.dp), windowMs = 60_000)
                                Row {
                                    if (conv.isNotEmpty()) Text(
                                        "60 s · min ${"%.1f".format(conv.min())} · max ${"%.1f".format(conv.max())}",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f).padding(top = 14.dp),
                                    ) else Spacer(Modifier.weight(1f))
                                    TextButton(onClick = { pinToDashboard(app, m) }) { Text("Add to dashboard") }
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

private fun pinToDashboard(app: RedlineApp, m: Metric) {
    val pages = app.store.pages.value
    if (pages.isEmpty()) return
    val first = pages[0]
    app.store.setPages(listOf(first.copy(tiles = first.tiles + Tile(Store.newId(), m.key, TileStyle.DIGITAL))) + pages.drop(1))
}
