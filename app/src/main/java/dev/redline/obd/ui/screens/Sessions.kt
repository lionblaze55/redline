/*
 * Logs tab and the drive viewer.
 *
 * The list shows every recorded drive with distance, duration and top speed. Opening one shows:
 * graphs of any logged sensors on a shared time axis (tap or drag to read values at a moment), the
 * GPS route coloured by a chosen sensor (low to high: blue, amber, red), a summary, CSV export
 * (wide format, display units, 4 rows per second) and replay through the live dashboard at 1x or
 * 4x.
 */
package dev.redline.obd.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import dev.redline.obd.core.data.SessionStore
import dev.redline.obd.core.data.SessionSummary
import dev.redline.obd.core.data.ThemeMode
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.obd.Metric
import dev.redline.obd.core.obd.Quantity
import dev.redline.obd.core.transport.DemoTransport
import dev.redline.obd.ui.components.ChartSeries
import dev.redline.obd.ui.components.EmptyState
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
 * Which car a drive belongs to, as (group key, name to show). In order: the car it was recorded
 * for; the simulator; a car that has since been deleted (its old name); and for drives from before
 * cars were recorded, whichever car has the drive's VIN. Otherwise it's unassigned.
 */
fun driveCar(s: SessionSummary, profiles: List<VehicleProfile>): Pair<String, String> {
    profiles.firstOrNull { it.id == s.carId }?.let { return it.id to it.name }
    if (s.carId == SessionStore.SIMULATOR || (s.carId.isEmpty() && s.vehicle == DemoTransport.VIN)) return SessionStore.SIMULATOR to "Simulator"
    if (s.carId.isNotEmpty() && s.carName.isNotBlank()) return "gone:${s.carName}" to s.carName
    if (s.vehicle.isNotBlank()) profiles.firstOrNull { it.vin == s.vehicle }?.let { return it.id to it.name }
    return "" to "No car"
}

/** A list of the user's cars to pick one from, for moving drives to a car. */
@Composable
private fun CarChooser(title: String, profiles: List<VehicleProfile>, onDismiss: () -> Unit, onPick: (VehicleProfile) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                profiles.forEach { p ->
                    Text(p.name, Modifier.fillMaxWidth().clickable { onPick(p) }.padding(vertical = 14.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun SessionsScreen(app: RedlineApp, onReplay: () -> Unit = {}) {
    var open by remember { mutableStateOf<String?>(null) }
    val recording by app.obd.recording.collectAsState()
    var refresh by remember { mutableStateOf(0) }
    val sessions by produceState(emptyList<SessionSummary>(), refresh, recording) {
        value = withContext(Dispatchers.IO) { app.obd.sessions.list() }
    }
    val settings by app.store.settings.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val g = LocalGauge.current
    val scope = rememberCoroutineScope()
    // Bulk selection: long-press a drive (or tap Select) to start, then tap drives to add or remove them.
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var confirmBulk by remember { mutableStateOf(false) }
    var assignBulk by remember { mutableStateOf(false) }
    val profiles by app.store.profiles.collectAsState()
    // Which car's drives to show: a group key from driveCar, or null for all.
    var carFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val cars = remember(sessions, profiles) { sessions.associate { it.id to driveCar(it, profiles) } }
    val groups = remember(cars) { cars.values.groupingBy { it }.eachCount().toList().sortedWith(compareBy({ it.first.first.isEmpty() }, { it.first.second })) }
    if (carFilter != null && groups.none { it.first.first == carFilter }) carFilter = null
    val shown = sessions.filter { carFilter == null || cars[it.id]?.first == carFilter }
    // The drive being recorded can't be deleted from under the recorder.
    val live = if (recording) app.obd.recordingId else null
    fun stopSelecting() { selecting = false; picked = emptySet() }

    open?.let { id ->
        BackHandler { open = null }
        SessionViewer(app, id, onBack = { open = null; refresh++ }, onReplay = onReplay)
        return
    }

    if (selecting) BackHandler { stopSelecting() }
    if (confirmBulk) AlertDialog(
        onDismissRequest = { confirmBulk = false },
        title = { Text(if (picked.size == 1) "Delete this drive?" else "Delete ${picked.size} drives?") },
        text = { Text("The logs are removed from this phone. This can't be undone.") },
        confirmButton = { TextButton(onClick = {
            val ids = picked
            confirmBulk = false; stopSelecting()
            scope.launch { withContext(Dispatchers.IO) { ids.forEach { app.obd.sessions.delete(it) } }; refresh++ }
        }) { Text("Delete", color = g.alarm) } },
        dismissButton = { TextButton(onClick = { confirmBulk = false }) { Text("Cancel") } },
    )

    if (assignBulk) CarChooser(if (picked.size == 1) "Which car was this drive in?" else "Which car were these ${picked.size} drives in?", profiles,
        onDismiss = { assignBulk = false }) { p ->
        val ids = picked
        assignBulk = false; stopSelecting()
        scope.launch { withContext(Dispatchers.IO) { ids.forEach { app.obd.sessions.setCar(it, p.id, p.name) } }; refresh++ }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            if (recording) {
                Spacer(Modifier.height(8.dp))
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(g.alarm)
                        Spacer(Modifier.width(10.dp))
                        Text("Recording this drive", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text("Saved when you disconnect", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (!settings.recordSessions) {
                Text("Recording is off. Turn it on in More › Settings.", Modifier.padding(4.dp, 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (sessions.isEmpty()) item {
            EmptyState("No drives yet", "Every connected drive is recorded automatically. You'll find them here with graphs and CSV export.")
        } else item {
            // One chip per car that has drives, so the list can be narrowed to a single car.
            if (groups.size > 1) LazyRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { FilterChip(carFilter == null, { carFilter = null; picked = emptySet() }, label = { Text("All cars") }) }
                items(groups) { (car, count) ->
                    FilterChip(carFilter == car.first, { carFilter = if (carFilter == car.first) null else car.first; picked = emptySet() },
                        label = { Text("${car.second} · $count") })
                }
            }
            val deletable = shown.map { it.id }.filter { it != live }
            if (!selecting) Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionLabel("Drives") }
                TextButton(onClick = { selecting = true }) { Text("Select") }
            } else Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${picked.size} selected", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { picked = if (picked.size == deletable.size) emptySet() else deletable.toSet() }) {
                    Text(if (picked.size == deletable.size) "None" else "All")
                }
                TextButton(enabled = picked.isNotEmpty(), onClick = { assignBulk = true }) { Text("Car") }
                TextButton(enabled = picked.isNotEmpty(), onClick = { confirmBulk = true }) {
                    Text("Delete", color = if (picked.isNotEmpty()) g.alarm else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { stopSelecting() }) { Text("Done") }
            }
        }
        items(shown, key = { it.id }) { s ->
            val isLive = s.id == live
            fun toggle() { if (!isLive) picked = if (s.id in picked) picked - s.id else picked + s.id }
            Panel(Modifier.padding(bottom = 10.dp).combinedClickable(
                onClick = { if (selecting) toggle() else open = s.id },
                onLongClick = { selecting = true; toggle() },
            )) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                if (selecting) Checkbox(s.id in picked, { toggle() }, Modifier.padding(end = 4.dp), enabled = !isLive)
                Column(Modifier.weight(1f)) {
                // The car first: it's what tells one drive from another at a glance.
                val car = cars[s.id]
                Text(car?.second ?: "No car", style = MaterialTheme.typography.titleSmall,
                    color = if (car?.first.isNullOrEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                Text(if (isLive) s.title + " · recording" else s.title, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Stat("Time", UnitFormatter.duration(s.durationS.toDouble()))
                    Stat("Distance", String.format(Locale.US, "%.1f %s", fmt.convert(Quantity.DISTANCE, s.distanceKm), fmt.unit(Quantity.DISTANCE)))
                    Stat("Top speed", String.format(Locale.US, "%.0f %s", fmt.convert(Quantity.SPEED, s.maxSpeedKmh), fmt.unit(Quantity.SPEED)))
                    if (s.fuelL > 0.05 && s.distanceKm > 0.5) {
                        Stat("Average", String.format(Locale.US, "%.1f %s", fmt.convert(Quantity.ECONOMY, s.fuelL / s.distanceKm * 100), fmt.unit(Quantity.ECONOMY)))
                    }
                }
                }
              }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = Numeric, fontSize = 15.sp)
    }
}

@Composable
fun SessionViewer(app: RedlineApp, id: String, onBack: () -> Unit, onReplay: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by app.store.settings.collectAsState()
    val custom by app.store.customPids.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val g = LocalGauge.current
    val loaded by produceState<SessionData?>(null, id) { value = withContext(Dispatchers.IO) { app.obd.sessions.load(id) } }
    val profiles by app.store.profiles.collectAsState()
    // "Change" under Summary moves the drive to another car; shown straight away without re-reading the log.
    var movedTo by remember(id) { mutableStateOf<VehicleProfile?>(null) }
    var choosingCar by remember { mutableStateOf(false) }
    val data = remember(loaded, movedTo) {
        val l = loaded; val m = movedTo
        if (l == null || m == null) l else SessionData(l.summary.copy(carId = m.id, carName = m.name), l.series)
    }
    if (choosingCar) CarChooser("Which car was this drive in?", profiles, onDismiss = { choosingCar = false }) { p ->
        choosingCar = false; movedTo = p
        scope.launch(Dispatchers.IO) { app.obd.sessions.setCar(id, p.id, p.name) }
    }
    val selected = remember { mutableStateListOf<String>() }
    var cursor by remember { mutableStateOf<Float?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    val d = data
    LaunchedEffect(loaded) {
        if (d != null && selected.isEmpty()) {
            listOf("01.0C", "01.0D", "calc.boost", "01.05").filter { d.series.containsKey(it) }.take(3).forEach { selected += it }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text(d?.summary?.title ?: "Drive", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (exporting) CircularProgressIndicator(Modifier.padding(12.dp).width(20.dp), strokeWidth = 2.dp)
            else IconButton(enabled = d != null, onClick = {
                val sd = d ?: return@IconButton
                exporting = true
                scope.launch {
                    val f = withContext(Dispatchers.IO) { exportCsv(app, sd, fmt) }
                    exporting = false
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/csv"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Export drive"))
                }
            }) { Icon(Icons.Filled.Share, "Export CSV") }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete") }
        }
        if (d == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        val metrics: List<Metric> = d.series.keys.mapNotNull { MetricCatalog.find(it, custom) }
            .sortedWith(compareBy<Metric> { if (it.key in selected) selected.indexOf(it.key) else 99 }.thenBy { it.name })
        val colors = g.graph
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(metrics) { m ->
                    val idx = selected.indexOf(m.key)
                    val icon: (@Composable () -> Unit)? = if (idx >= 0) { { StatusDot(colors[idx % colors.size]) } } else null
                    FilterChip(
                        selected = idx >= 0,
                        onClick = { if (idx >= 0) selected.remove(m.key) else if (selected.size < 5) selected += m.key },
                        label = { Text(m.short) },
                        leadingIcon = icon,
                        colors = FilterChipDefaults.filterChipColors(),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            val start = d.series.values.minOfOrNull { it.first.firstOrNull() ?: Long.MAX_VALUE } ?: 0L
            val end = d.series.values.maxOfOrNull { it.first.lastOrNull() ?: 0L } ?: 1L
            val picked = selected.mapIndexedNotNull { i, k ->
                val m = metrics.firstOrNull { it.key == k } ?: return@mapIndexedNotNull null
                val (t, v) = d.series[k] ?: return@mapIndexedNotNull null
                m to ChartSeries(t, FloatArray(v.size) { fmt.convert(m.quantity, v[it].toDouble()).toFloat() }, colors[i % colors.size], m.short)
            }
            val series = picked.map { it.second }
            Panel {
                LineChart(
                    series, Modifier.fillMaxWidth().height(260.dp)
                        .pointerInput(Unit) {
                            detectTapGestures { o -> cursor = (o.x / size.width).coerceIn(0f, 1f) }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures(onDragEnd = {}) { change, _ -> cursor = (change.position.x / size.width).coerceIn(0f, 1f) }
                        },
                    normalize = true, cursorFraction = cursor,
                )
                Spacer(Modifier.height(8.dp))
                val tAt = cursor?.let { start + ((end - start) * it).toLong() }
                Text(
                    tAt?.let { "at " + UnitFormatter.duration((it - start) / 1000.0) } ?: "Tap or drag the chart to inspect",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                picked.forEach { (m, s) ->
                    val cur = tAt?.let { valueAt(s.t, s.v, it) }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(s.color)
                        Spacer(Modifier.width(8.dp))
                        Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        if (s.v.isNotEmpty()) Text(
                            if (cur != null) "%.${fmt.decimals(m)}f".format(Locale.US, cur)
                            else "%.${fmt.decimals(m)}f – %.${fmt.decimals(m)}f".format(Locale.US, s.v.min(), s.v.max()),
                            style = Numeric, fontSize = 15.sp,
                        )
                        Text(" " + fmt.unit(m), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { app.obd.startReplay(d, 1f); onReplay() }) { Text("Replay on dashboard") }
                OutlinedButton(onClick = { app.obd.startReplay(d, 4f); onReplay() }) { Text("4× speed") }
            }
            val lat = d.series["gps.lat"]; val lon = d.series["gps.lon"]
            if (lat != null && lon != null && lat.second.size > 1) {
                SectionLabel("Route")
                val colorKey = selected.firstOrNull()
                val pts = lat.second.indices.mapNotNull { i -> lon.second.getOrNull(i)?.let { lat.second[i].toDouble() to it.toDouble() } }
                val intens = colorKey?.let { k ->
                    val (st, sv) = d.series[k] ?: return@let null
                    if (sv.isEmpty()) return@let null
                    val lo = sv.min(); val hi = sv.max(); val span = (hi - lo).takeIf { it > 0 } ?: 1f
                    lat.first.map { t -> ((valueAt(st, sv, t) ?: lo) - lo) / span }
                }
                Panel(padding = false) {
                    RouteMap(
                        pts, intens, dark = settings.theme != ThemeMode.LIGHT,
                        colors = Triple(g.accent, g.warn, g.alarm),
                        modifier = Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(20.dp)),
                    )
                }
                colorKey?.let { k -> Text("Coloured by ${metrics.firstOrNull { it.key == k }?.name ?: k}, low to high", Modifier.padding(4.dp, 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            SectionLabel("Summary")
            Panel(padding = false) {
                val s = d.summary
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { KeyValue("Car", driveCar(s, profiles).second) }
                    if (s.id != app.obd.recordingId) TextButton(onClick = { choosingCar = true }, modifier = Modifier.padding(end = 8.dp)) { Text("Change") }
                }
                KeyValue("Duration", UnitFormatter.duration(s.durationS.toDouble()))
                KeyValue("Distance", String.format(Locale.US, "%.1f %s", fmt.convert(Quantity.DISTANCE, s.distanceKm), fmt.unit(Quantity.DISTANCE)))
                KeyValue("Top speed", String.format(Locale.US, "%.0f %s", fmt.convert(Quantity.SPEED, s.maxSpeedKmh), fmt.unit(Quantity.SPEED)))
                if (s.fuelL > 0) KeyValue("Fuel used", String.format(Locale.US, "%.2f %s", fmt.convert(Quantity.VOLUME, s.fuelL), fmt.unit(Quantity.VOLUME)))
                if (s.vehicle.isNotBlank()) KeyValue("VIN", s.vehicle)
                KeyValue("Adapter", s.adapter)
                KeyValue("Protocol", s.protocol)
                KeyValue("Sensors logged", "${s.keys.size}")
            }
            DriveTerrainSection(app, d, fmt)
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this drive?") },
        text = { Text("The recording and its data will be removed from this phone.") },
        confirmButton = { TextButton(onClick = { app.obd.sessions.delete(id); confirmDelete = false; onBack() }) { Text("Delete", color = g.alarm) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

private fun valueAt(t: LongArray, v: FloatArray, at: Long): Float? {
    if (t.isEmpty()) return null
    var lo = 0; var hi = t.size - 1
    while (lo < hi) { val mid = (lo + hi + 1) / 2; if (t[mid] <= at) lo = mid else hi = mid - 1 }
    return v[lo]
}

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
