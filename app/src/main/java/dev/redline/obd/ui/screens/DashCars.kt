/*
 * The car side of the dashboard: the bar with the car switcher and the ⋮ menu, and the dialogs for
 * adding a car and for "Which car is this?".
 */
package dev.redline.obd.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.redline.obd.DashFile
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.DashPage
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.transport.ConnectTarget
import dev.redline.obd.ui.components.ConfirmDialog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * The bar above the dashboard pages: which car this is, and what can be done with its dashboard.
 *
 * Every vehicle has its own dashboard, so the car name is the one switcher for both. On the right,
 * the pencil changes the layout ([onEdit]; the dashboard screen decides whether that means edit
 * mode or offering to customize an Auto layout), and the ⋮ menu holds what applies to the dashboard
 * as a whole.
 */
@Composable
fun CarBar(app: RedlineApp, editing: Boolean, onEdit: () -> Unit) {
    val profiles by app.store.profiles.collectAsState()
    val settings by app.store.settings.collectAsState()
    val isAuto by app.store.dashIsAuto.collectAsState()
    val car = profiles.firstOrNull { it.id == settings.activeProfile } ?: profiles.first()

    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // The car name and Auto badge take all the width the buttons don't need, so those sit at the right edge.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f, fill = false)) { CarSwitcher(app, car, profiles) }
            if (isAuto) Text(
                "Auto",
                Modifier.padding(start = 6.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 10.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onEdit) {
            Icon(if (editing) Icons.Filled.Check else Icons.Filled.Edit, if (editing) "Done" else "Edit layout")
        }
        DashboardMenu(app, car, profiles, isAuto)
    }
}

/** The car's name, which opens a list of the saved cars. */
@Composable
private fun CarSwitcher(app: RedlineApp, car: VehicleProfile, profiles: List<VehicleProfile>) {
    val ctx = LocalContext.current
    val state by app.obd.state.collectAsState()
    val vehicle by app.obd.vehicle.collectAsState()
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    // The connected car's VIN, if it reported one, no saved vehicle has it yet, and it isn't the simulator.
    val connectedTo = (state as? ConnState.Connected)?.target
    val newVin = vehicle?.vin?.takeIf { v ->
        v.isNotBlank() && connectedTo != null && connectedTo !is ConnectTarget.Demo && profiles.none { it.vin == v }
    }

    Row(Modifier.clip(RoundedCornerShape(50)).clickable { open = true }.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(car.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Icon(Icons.Filled.ArrowDropDown, "Choose car")
    }
    DropdownMenu(open, { open = false }) {
        profiles.forEach { p ->
            DropdownMenuItem(
                text = { Column {
                    Text(p.name)
                    if (p.spec.isNotBlank()) Text(p.spec, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } },
                leadingIcon = { if (p.id == car.id) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) else Spacer(Modifier.width(18.dp)) },
                onClick = { open = false; app.store.update { it.copy(activeProfile = p.id) } },
            )
        }
        HorizontalDivider()
        if (newVin != null) DropdownMenuItem({ Text("The connected car is ${car.name}") }, {
            open = false
            app.cars.thisIs(car.id)
            toast(ctx, "Redline will switch to ${car.name} when it sees this car")
        })
        DropdownMenuItem({ Text("Add a car…") }, { open = false; adding = true })
    }
    if (adding) AddCarDialog(app, newVin ?: "") { adding = false }
}

/**
 * The ⋮ menu: go back to Auto, copy another car's dashboard, and share, save or import one as a file
 * (format in [DashFile]). Everything that replaces a dashboard asks first.
 */
@Composable
private fun DashboardMenu(app: RedlineApp, car: VehicleProfile, profiles: List<VehicleProfile>, isAuto: Boolean) {
    val ctx = LocalContext.current
    val pages by app.store.pages.collectAsState()
    var open by remember { mutableStateOf(false) }
    var copying by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    // A dashboard read from a file, waiting for the user to confirm: its name and pages.
    var incoming by remember { mutableStateOf<Pair<String, List<DashPage>>?>(null) }

    val saveTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val ok = runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(DashFile.encode(car.name, pages).toByteArray()) } }.isSuccess
            toast(ctx, if (ok) "Dashboard saved" else "Couldn't save the file")
        }
    }
    val importFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val found = readDashboard(ctx, uri)
            if (found == null) toast(ctx, "That isn't a Redline dashboard file") else incoming = found
        }
    }

    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "Dashboard options") }
        DropdownMenu(open, { open = false }) {
            if (!isAuto) DropdownMenuItem({ Text("Reset to Auto") }, { open = false; confirmReset = true })
            if (profiles.size > 1) DropdownMenuItem({ Text("Copy from another car…") }, { open = false; copying = true })
            HorizontalDivider()
            DropdownMenuItem({ Text("Share") }, { open = false; share(ctx, car.name, pages) })
            DropdownMenuItem({ Text("Save to a file") }, { open = false; saveTo.launch(fileName(car.name)) })
            DropdownMenuItem({ Text("Import from a file") }, { open = false; importFrom.launch(arrayOf("application/json", "text/*", "application/octet-stream")) })
        }
    }

    if (confirmReset) ConfirmDialog(
        "Reset to Auto?",
        "${car.name}'s pages and gauges are replaced by the Auto layout, which follows the sensors the car reports. " +
            "Your layout is lost unless you've shared or saved it.",
        "Reset", danger = true, onDismiss = { confirmReset = false },
    ) { app.store.resetDashToAuto(); confirmReset = false }
    if (copying) AlertDialog(
        onDismissRequest = { copying = false },
        title = { Text("Copy a dashboard to ${car.name}") },
        text = {
            Column {
                Text("This replaces ${car.name}'s current dashboard.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                profiles.filter { it.id != car.id }.forEach { p ->
                    Text(p.name, Modifier.fillMaxWidth().clickable { app.store.copyDashFrom(p.id); copying = false }.padding(vertical = 14.dp),
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { copying = false }) { Text("Cancel") } },
    )
    incoming?.let { (name, newPages) ->
        ConfirmDialog(
            "Import \"$name\"?",
            "${newPages.size} page${if (newPages.size == 1) "" else "s"} with ${newPages.sumOf { it.tiles.size }} gauges. " +
                "This replaces ${car.name}'s current dashboard. Gauges for sensors this phone doesn't know (custom PIDs, CAN signals) will be empty.",
            "Import", onDismiss = { incoming = null },
        ) { app.store.setPages(newPages); incoming = null }
    }
}

private fun toast(ctx: Context, text: String) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()

/** A safe file name for [car]'s dashboard. */
private fun fileName(car: String) =
    car.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifBlank { "dashboard" }.take(50) + DashFile.EXTENSION

/** Hand the dashboard to another app (messages, mail, Drive, nearby share) as a file. */
private fun share(ctx: Context, car: String, pages: List<DashPage>) {
    runCatching {
        val f = File(ctx.cacheDir, "exports/" + fileName(car))
        f.parentFile?.mkdirs()
        f.writeText(DashFile.encode(car, pages))
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "application/json"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Share dashboard"))
    }.onFailure { toast(ctx, "Couldn't share the dashboard") }
}

/** Read a dashboard file the user picked. Anything over 1 MB isn't one. */
private fun readDashboard(ctx: Context, uri: Uri): Pair<String, List<DashPage>>? = runCatching {
    ctx.contentResolver.openInputStream(uri)!!.use { input ->
        val bytes = input.readNBytesCompat(1_000_001)
        if (bytes.size > 1_000_000) null else DashFile.decode(String(bytes))
    }
}.getOrNull()

private fun InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (out.size() < max) { val n = read(buf, 0, minOf(buf.size, max - out.size())); if (n <= 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}

/**
 * Add a car from the year/make/model list (or by hand) and select it. [vin] is the connected car's
 * VIN when this is that car, so it is recognised next time; "" otherwise.
 */
@Composable
fun AddCarDialog(app: RedlineApp, vin: String, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val settings by app.store.settings.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    fun add(p: VehicleProfile) {
        app.store.setProfiles(app.store.profiles.value + p)
        if (vin.isNotBlank()) app.cars.thisIs(p.id) else app.store.update { it.copy(activeProfile = p.id) }
        onDone()
    }
    VehiclePickerDialog(fmt, vin, onDismiss = onDone, onPicked = ::add, onManual = {
        add(VehicleProfile(Store.newId(), "New car", vin = vin))
        toast(ctx, "Added. Fill in its details under More › Vehicles")
    })
}

/**
 * Asks which saved car is connected, when Redline can't tell: the car reports a VIN no saved car
 * has, or it reports none and its sensors don't match the selected car. See [dev.redline.obd.CarLink].
 */
@Composable
fun WhichCarDialog(app: RedlineApp) {
    val ask by app.cars.asking.collectAsState()
    val profiles by app.store.profiles.collectAsState()
    val settings by app.store.settings.collectAsState()
    var adding by remember { mutableStateOf(false) }
    val a = ask ?: return
    if (adding) { AddCarDialog(app, a.vin) { adding = false }; return }
    // A car already linked to a VIN is a different physical car, so it isn't offered.
    // The one whose remembered sensors match goes first.
    val candidates = profiles.filter { it.vin.isBlank() }.sortedByDescending { it.id == a.likely }
    val selected = profiles.firstOrNull { it.id == settings.activeProfile }
    AlertDialog(
        onDismissRequest = { app.cars.notNow() },
        title = { Text("Which car is this?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    if (a.vin.isNotBlank()) "Redline hasn't seen this car before. Pick it and it will be recognised from now on, with its own dashboard and drive logs."
                    else "This car's sensors don't match ${selected?.name ?: "the selected car"}. Pick the right one so this drive is filed under it.",
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                candidates.forEach { p ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { app.cars.thisIs(p.id) }.padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.bodyLarge)
                            if (p.spec.isNotBlank()) Text(p.spec, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val note = if (p.id == a.likely) "same sensors" else if (p.id == settings.activeProfile) "selected" else null
                        if (note != null) Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { adding = true }.padding(vertical = 10.dp, horizontal = 4.dp)) {
                    Text("A car that isn't in the list…", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = { TextButton(onClick = { app.cars.notNow() }) { Text("Not now") } },
    )
}
