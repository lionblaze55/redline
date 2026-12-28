/*
 * The drive viewer, opened from the Logs tab: graphs of any logged sensors on a shared time axis, the GPS
 * route coloured by a chosen sensor (low to high: blue, amber, red), a summary, CSV export, and replay
 * through the live dashboard. Climb and fuel use are in DriveTerrain.kt.
 */
package dev.redline.obd.ui.screens

import android.content.Intent
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import dev.redline.obd.RedlineApp
import dev.redline.obd.appVersion
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.SessionData
import dev.redline.obd.core.data.SessionSummary
import dev.redline.obd.core.data.ThemeMode
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.obd.Metric
import dev.redline.obd.core.obd.Quantity
import dev.redline.obd.ui.components.ChartSeries
import dev.redline.obd.ui.components.ConfirmDialog
import dev.redline.obd.ui.components.LineChart
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.RouteMap
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.StatusDot
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One drive: a chart of up to five sensors, replay, the route map, a summary, and climb and fuel.
 *
 * The chart, its cursor and the route's colours all follow the same [selected] list of value keys,
 * and the first one colours the route.
 */
@Composable
fun SessionViewer(app: RedlineApp, id: String, onBack: () -> Unit, onReplay: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val settings by app.store.settings.collectAsState()
    val custom by app.store.customPids.collectAsState()
    val profiles by app.store.profiles.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val loaded by produceState<SessionData?>(null, id) { value = withContext(Dispatchers.IO) { app.obd.sessions.load(id) } }
    // "Change" under Summary moves the drive to another car; shown straight away without re-reading the log.
    var movedTo by remember(id) { mutableStateOf<VehicleProfile?>(null) }
    val drive = remember(loaded, movedTo) {
        val l = loaded; val car = movedTo
        if (l == null || car == null) l else SessionData(l.summary.copy(carId = car.id, carName = car.name), l.series)
    }
    var choosingCar by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val selected = remember { mutableStateListOf<String>() }
    LaunchedEffect(loaded) {
        val keys = loaded?.series?.keys ?: return@LaunchedEffect
        if (selected.isEmpty()) selected += listOf("01.0C", "01.0D", "calc.boost", "01.05").filter { it in keys }.take(3)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text(drive?.summary?.title ?: "Drive", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            ExportButton(app, drive, fmt)
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
        }
        if (drive == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        val metrics = drive.series.keys.mapNotNull { MetricCatalog.find(it, custom) }
            .sortedWith(compareBy<Metric> { if (it.key in selected) selected.indexOf(it.key) else 99 }.thenBy { it.name })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            SensorChips(metrics, selected)
            Spacer(Modifier.height(10.dp))
            ChartPanel(drive, selected.mapNotNull { k -> metrics.firstOrNull { it.key == k } }, fmt)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { app.obd.startReplay(drive, 1f); onReplay() }) { Text("Replay on dashboard") }
                OutlinedButton(onClick = { app.obd.startReplay(drive, 4f); onReplay() }) { Text("4× speed") }
            }
            RouteSection(drive, colourBy = selected.firstOrNull(), metrics, dark = settings.theme != ThemeMode.LIGHT)
            SummarySection(drive.summary, driveCar(drive.summary, profiles).second, fmt,
                onChangeCar = if (id == app.obd.recordingId) null else { { choosingCar = true } })
            DriveTerrainSection(app, drive, fmt)
            Spacer(Modifier.height(24.dp))
        }
    }

    if (choosingCar) CarChooser("Which car was this drive in?", profiles, onDismiss = { choosingCar = false }) { p ->
        choosingCar = false; movedTo = p
        scope.launch(Dispatchers.IO) { app.obd.sessions.setCar(id, p.id, p.name) }
    }
    if (confirmDelete) ConfirmDialog(
        "Delete this drive?", "The recording and its data will be removed from this phone.", "Delete", danger = true, onDismiss = { confirmDelete = false },
    ) { app.obd.sessions.delete(id); confirmDelete = false; onBack() }
}

/** Writes the CSV and opens Android's share sheet. Shows a spinner meanwhile, as a long drive takes a few seconds. */
@Composable
private fun ExportButton(app: RedlineApp, drive: SessionData?, fmt: UnitFormatter) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    if (busy) { CircularProgressIndicator(Modifier.padding(12.dp).width(20.dp), strokeWidth = 2.dp); return }
    IconButton(enabled = drive != null, onClick = {
        if (drive == null) return@IconButton
        busy = true
        scope.launch {
            val file = withContext(Dispatchers.IO) { exportCsv(app, drive, fmt) }
            busy = false
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Export drive"))
        }
    }) { Icon(Icons.Filled.Share, "Export CSV") }
}

/** One chip per logged sensor. Tapping adds it to or takes it off the chart, up to five at once. */
@Composable
private fun SensorChips(metrics: List<Metric>, selected: SnapshotStateList<String>) {
    val colors = LocalGauge.current.graph
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(metrics) { m ->
            val at = selected.indexOf(m.key)
            val dot: (@Composable () -> Unit)? = if (at >= 0) { { StatusDot(colors[at % colors.size]) } } else null
            FilterChip(
                selected = at >= 0,
                onClick = { if (at >= 0) selected.remove(m.key) else if (selected.size < 5) selected += m.key },
                label = { Text(m.short) }, leadingIcon = dot,
            )
        }
    }
}

/** The chart, with each sensor scaled to its own range. Tap or drag it to read the values at one moment. */
@Composable
private fun ChartPanel(drive: SessionData, metrics: List<Metric>, fmt: UnitFormatter) {
    val colors = LocalGauge.current.graph
    // Where the cursor is, from 0 (start) to 1 (end), or null before the first touch.
    var cursor by remember { mutableStateOf<Float?>(null) }
    val start = drive.series.values.minOfOrNull { it.first.firstOrNull() ?: Long.MAX_VALUE } ?: 0L
    val end = drive.series.values.maxOfOrNull { it.first.lastOrNull() ?: 0L } ?: 1L
    val lines = metrics.mapIndexedNotNull { i, m ->
        val (t, v) = drive.series[m.key] ?: return@mapIndexedNotNull null
        m to ChartSeries(t, FloatArray(v.size) { fmt.convert(m.quantity, v[it].toDouble()).toFloat() }, colors[i % colors.size], m.short)
    }
    Panel {
        LineChart(
            lines.map { it.second }, Modifier.fillMaxWidth().height(260.dp)
                .pointerInput(Unit) { detectTapGestures { cursor = (it.x / size.width).coerceIn(0f, 1f) } }
                .pointerInput(Unit) { detectDragGestures { change, _ -> cursor = (change.position.x / size.width).coerceIn(0f, 1f) } },
            normalize = true, cursorFraction = cursor,
        )
        Spacer(Modifier.height(8.dp))
        val at = cursor?.let { start + ((end - start) * it).toLong() }
        Text(
            at?.let { "at " + UnitFormatter.duration((it - start) / 1000.0) } ?: "Tap or drag the chart to inspect",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        lines.forEach { (m, line) ->
            // The value under the cursor, or the lowest and highest before the first touch.
            val number = "%.${fmt.decimals(m)}f"
            val now = at?.let { valueAt(line.t, line.v, it) }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusDot(line.color)
                Spacer(Modifier.width(8.dp))
                Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                if (line.v.isNotEmpty()) Text(
                    if (now != null) number.format(Locale.US, now) else "$number – $number".format(Locale.US, line.v.min(), line.v.max()),
                    style = Numeric, fontSize = 15.sp,
                )
                Text(" " + fmt.unit(m), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The GPS route on a map, coloured from low to high by the sensor [colourBy]. Nothing if there was no GPS. */
@Composable
private fun RouteSection(drive: SessionData, colourBy: String?, metrics: List<Metric>, dark: Boolean) {
    val g = LocalGauge.current
    val lat = drive.series["gps.lat"] ?: return
    val lon = drive.series["gps.lon"] ?: return
    if (lat.second.size < 2) return
    val points = lat.second.indices.mapNotNull { i -> lon.second.getOrNull(i)?.let { lat.second[i].toDouble() to it.toDouble() } }
    // The sensor's value at each GPS point, from 0 (its lowest on this drive) to 1 (its highest).
    val strength = drive.series[colourBy]?.takeIf { it.second.isNotEmpty() }?.let { (t, v) ->
        val low = v.min(); val span = (v.max() - low).takeIf { it > 0 } ?: 1f
        lat.first.map { at -> ((valueAt(t, v, at) ?: low) - low) / span }
    }
    SectionLabel("Route")
    Panel(padding = false) {
        RouteMap(
            points, strength, dark = dark, colors = Triple(g.accent, g.warn, g.alarm),
            modifier = Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(20.dp)),
        )
    }
    if (colourBy != null) Text(
        "Coloured by ${metrics.firstOrNull { it.key == colourBy }?.name ?: colourBy}, low to high", Modifier.padding(4.dp, 6.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The drive's totals and what it was recorded with. [onChangeCar] is null while it's still recording. */
@Composable
private fun SummarySection(s: SessionSummary, car: String, fmt: UnitFormatter, onChangeCar: (() -> Unit)?) {
    SectionLabel("Summary")
    Panel(padding = false) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { KeyValue("Car", car) }
            if (onChangeCar != null) TextButton(onClick = onChangeCar, modifier = Modifier.padding(end = 8.dp)) { Text("Change") }
        }
        KeyValue("Duration", UnitFormatter.duration(s.durationS.toDouble()))
        KeyValue("Distance", fmt.text(Quantity.DISTANCE, s.distanceKm, 1))
        KeyValue("Top speed", fmt.text(Quantity.SPEED, s.maxSpeedKmh, 0))
        if (s.fuelL > 0) KeyValue("Fuel used", fmt.text(Quantity.VOLUME, s.fuelL, 2))
        if (s.vehicle.isNotBlank()) KeyValue("VIN", s.vehicle)
        KeyValue("Adapter", s.adapter)
        KeyValue("Protocol", s.protocol)
        KeyValue("Sensors logged", "${s.keys.size}")
    }
}

/** The last reading at or before [at], found by halving the range each time. Null if there are none. */
private fun valueAt(t: LongArray, v: FloatArray, at: Long): Float? {
    if (t.isEmpty()) return null
    var lo = 0; var hi = t.size - 1
    while (lo < hi) { val mid = (lo + hi + 1) / 2; if (t[mid] <= at) lo = mid else hi = mid - 1 }
    return v[lo]
}

/** Write the drive as a spreadsheet file in the user's units; see SessionStore.exportWide. */
private fun exportCsv(app: RedlineApp, d: SessionData, fmt: UnitFormatter): File {
    val custom = app.store.customPids.value
    val cols = d.series.keys.mapNotNull { k -> MetricCatalog.find(k, custom) }.sortedBy { it.name }.map { m ->
        val u = fmt.unit(m)
        Triple(m.key, if (u.isEmpty()) m.name else "${m.name} ($u)", { x: Double -> fmt.convert(m.quantity, x) })
    }
    val out = File(app.cacheDir, "exports/redline-${d.summary.id}.csv")
    val s = d.summary
    val info = listOf(
        "Car" to driveCar(s, app.store.profiles.value).second,
        "VIN" to s.vehicle,
        "Started" to SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(s.start)),
        "Adapter" to s.adapter,
        "Protocol" to s.protocol,
        "App" to "Redline ${app.appVersion()}",
    )
    app.obd.sessions.exportWide(d, out, cols, info = info)
    return out
}
