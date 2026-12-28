/*
 * More › Performance: 0–60 style sprints, quarter mile, braking distance, road dyno and G-meter.
 * The timing and dyno maths are in core/perf/Performance.kt; this file is only the screens.
 */
package dev.redline.obd.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.UnitFormatter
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
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.RowDivider
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.Segmented
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private enum class PerfTab(val label: String) { SPRINT("0–60"), DRAG("¼ mile"), BRAKE("Braking"), DYNO("Dyno"), G("G-meter") }

/** The page with its tabs. [initialTab] opens one directly, for screenshots. */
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

/** Small grey text explaining how to use a tool. */
@Composable
internal fun Hint(text: String) {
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
            Panel(padding = false) { runs.forEachIndexed { i, r -> if (i > 0) RowDivider(); KeyValue(r.first, String.format(Locale.US, "%.2f s", r.second)) } }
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
                        if (i > 0) RowDivider()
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
