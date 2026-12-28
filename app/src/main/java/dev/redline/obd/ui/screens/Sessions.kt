/*
 * Logs tab: every recorded drive with its car, distance, duration and top speed, filtered by car.
 * Opening one shows it in the drive viewer (DriveViewer.kt).
 */
package dev.redline.obd.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.data.SessionStore
import dev.redline.obd.core.data.SessionSummary
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.obd.Quantity
import dev.redline.obd.core.transport.DemoTransport
import dev.redline.obd.ui.components.ConfirmDialog
import dev.redline.obd.ui.components.EmptyState
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.StatusDot
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric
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
internal fun CarChooser(title: String, profiles: List<VehicleProfile>, onDismiss: () -> Unit, onPick: (VehicleProfile) -> Unit) {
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

/**
 * The list of drives, newest first. Long-press a drive (or tap Select) to pick several, then delete
 * them or move them to another car.
 */
@Composable
fun SessionsScreen(app: RedlineApp, onReplay: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val recording by app.obd.recording.collectAsState()
    val settings by app.store.settings.collectAsState()
    val profiles by app.store.profiles.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    // Counting this up reads the list from storage again.
    var refresh by remember { mutableStateOf(0) }
    val sessions by produceState(emptyList<SessionSummary>(), refresh, recording) {
        value = withContext(Dispatchers.IO) { app.obd.sessions.list() }
    }

    var open by remember { mutableStateOf<String?>(null) }
    open?.let { id ->
        BackHandler { open = null }
        SessionViewer(app, id, onBack = { open = null; refresh++ }, onReplay = onReplay)
        return
    }

    // Which car's drives to show: a group key from driveCar, or null for all.
    var carFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val cars = remember(sessions, profiles) { sessions.associate { it.id to driveCar(it, profiles) } }
    if (carFilter != null && cars.values.none { it.first == carFilter }) carFilter = null
    val shown = sessions.filter { carFilter == null || cars[it.id]?.first == carFilter }

    // The drive being recorded can't be deleted from under the recorder, so it can't be picked.
    val live = if (recording) app.obd.recordingId else null
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    fun toggle(id: String) { if (id != live) picked = if (id in picked) picked - id else picked + id }
    fun stopSelecting() { selecting = false; picked = emptySet() }
    if (selecting) BackHandler { stopSelecting() }

    /** Do [work] on every picked drive in the background, then show the list again. */
    fun onPicked(work: (String) -> Unit) {
        val ids = picked
        stopSelecting()
        scope.launch { withContext(Dispatchers.IO) { ids.forEach(work) }; refresh++ }
    }
    var confirmDelete by remember { mutableStateOf(false) }
    var choosingCar by remember { mutableStateOf(false) }
    val one = picked.size == 1
    if (confirmDelete) ConfirmDialog(
        if (one) "Delete this drive?" else "Delete ${picked.size} drives?", "The logs are removed from this phone. This can't be undone.",
        "Delete", danger = true, onDismiss = { confirmDelete = false },
    ) { confirmDelete = false; onPicked { app.obd.sessions.delete(it) } }
    if (choosingCar) CarChooser(
        if (one) "Which car was this drive in?" else "Which car were these ${picked.size} drives in?", profiles, onDismiss = { choosingCar = false },
    ) { car -> choosingCar = false; onPicked { app.obd.sessions.setCar(it, car.id, car.name) } }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (recording) item { RecordingNotice() }
        if (!settings.recordSessions) item {
            Text("Recording is off. Turn it on in More › Settings.", Modifier.padding(4.dp, 12.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (sessions.isEmpty()) item {
            EmptyState("No drives yet", "Every connected drive is recorded automatically. You'll find them here with graphs and CSV export.")
        } else item {
            CarFilterChips(cars.values, carFilter) { carFilter = it; picked = emptySet() }
            if (selecting) SelectionBar(
                picked.size, all = shown.count { it.id != live },
                onAll = { picked = if (it) shown.map { s -> s.id }.filter { id -> id != live }.toSet() else emptySet() },
                onCar = { choosingCar = true }, onDelete = { confirmDelete = true }, onDone = ::stopSelecting,
            ) else Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionLabel("Drives") }
                TextButton(onClick = { selecting = true }) { Text("Select") }
            }
        }
        items(shown, key = { it.id }) { s ->
            DriveCard(
                s, cars[s.id], fmt, live = s.id == live, checked = if (selecting) s.id in picked else null,
                onClick = { if (selecting) toggle(s.id) else open = s.id },
                onLongClick = { selecting = true; toggle(s.id) },
            )
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

/** Shown at the top of the list while a drive is being written. */
@Composable
private fun RecordingNotice() {
    Spacer(Modifier.height(8.dp))
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(LocalGauge.current.alarm)
            Spacer(Modifier.width(10.dp))
            Text("Recording this drive", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("Saved when you disconnect", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One chip per car that has drives, to narrow the list to it. Hidden while there's only one. */
@Composable
private fun CarFilterChips(cars: Collection<Pair<String, String>>, selected: String?, onSelect: (String?) -> Unit) {
    val groups = cars.groupingBy { it }.eachCount().toList().sortedWith(compareBy({ it.first.first.isEmpty() }, { it.first.second }))
    if (groups.size < 2) return
    LazyRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item { FilterChip(selected == null, { onSelect(null) }, label = { Text("All cars") }) }
        items(groups) { (car, count) ->
            FilterChip(selected == car.first, { onSelect(if (selected == car.first) null else car.first) }, label = { Text("${car.second} · $count") })
        }
    }
}

/** What can be done with the picked drives. [all] is how many could be picked. */
@Composable
private fun SelectionBar(picked: Int, all: Int, onAll: (Boolean) -> Unit, onCar: () -> Unit, onDelete: () -> Unit, onDone: () -> Unit) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$picked selected", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = { onAll(picked != all) }) { Text(if (picked == all) "None" else "All") }
        TextButton(enabled = picked > 0, onClick = onCar) { Text("Car") }
        TextButton(enabled = picked > 0, onClick = onDelete) {
            Text("Delete", color = if (picked > 0) LocalGauge.current.alarm else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onDone) { Text("Done") }
    }
}

/** One drive in the list. [checked] is null unless drives are being picked. */
@Composable
private fun DriveCard(
    s: SessionSummary, car: Pair<String, String>?, fmt: UnitFormatter, live: Boolean, checked: Boolean?, onClick: () -> Unit, onLongClick: () -> Unit,
) {
    Panel(Modifier.padding(bottom = 10.dp).combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (checked != null) Checkbox(checked, { onClick() }, Modifier.padding(end = 4.dp), enabled = !live)
            Column(Modifier.weight(1f)) {
                // The car first: it's what tells one drive from another at a glance.
                Text(car?.second ?: "No car", style = MaterialTheme.typography.titleSmall,
                    color = if (car?.first.isNullOrEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                Text(if (live) s.title + " · recording" else s.title, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Stat("Time", UnitFormatter.duration(s.durationS.toDouble()))
                    Stat("Distance", fmt.text(Quantity.DISTANCE, s.distanceKm, 1))
                    Stat("Top speed", fmt.text(Quantity.SPEED, s.maxSpeedKmh, 0))
                    if (s.fuelL > 0.05 && s.distanceKm > 0.5) Stat("Average", fmt.text(Quantity.ECONOMY, s.fuelL / s.distanceKm * 100, 1))
                }
            }
        }
    }
}

/** A small label with its value underneath. */
@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = Numeric, fontSize = 15.sp)
    }
}
