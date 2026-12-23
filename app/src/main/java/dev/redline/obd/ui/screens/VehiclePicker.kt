package dev.redline.obd.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.redline.obd.Store
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.data.VehicleDb
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.obd.Quantity
import dev.redline.obd.ui.components.Panel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** The bundled list is read once (about 38,000 lines, a fraction of a second) and kept. */
@Volatile private var loadedDb: VehicleDb? = null

/**
 * Pick a car like a parts-shop website: year, then make, then model, then engine and gearbox.
 * The result is a ready-made [VehicleProfile] (see [VehicleDb.profile] for what's exact and what's
 * estimated). [onManual] is for cars that aren't in the list (sold outside the US, or newer than
 * the bundled data). [base] is the profile being re-picked, whose id, VIN and dashboard are kept.
 */
@Composable
fun VehiclePickerDialog(
    fmt: UnitFormatter, vin: String, base: VehicleProfile? = null,
    onDismiss: () -> Unit, onPicked: (VehicleProfile) -> Unit, onManual: () -> Unit,
) {
    val ctx = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    val db by produceState(loadedDb) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching { ctx.assets.open("vehicles.bin").use { VehicleDb.load(it) } }.getOrNull()?.also { loadedDb = it }
            }
            failed = value == null
        }
    }
    var year by remember { mutableStateOf<Int?>(null) }
    var make by remember { mutableStateOf<String?>(null) }
    var model by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<VehicleDb.Entry?>(null) }
    var query by remember { mutableStateOf("") }
    fun back() {
        query = ""
        when {
            picked != null -> picked = null
            model != null -> model = null
            make != null -> make = null
            year != null -> year = null
            else -> onDismiss()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            BackHandler { back() }
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::back) {
                        if (year == null) Icon(Icons.Filled.Close, "Close") else Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(when {
                            year == null -> "What year is it?"
                            make == null -> "Who made it?"
                            model == null -> "Which model?"
                            picked == null -> "Which engine and gearbox?"
                            else -> "Add this car"
                        }, style = MaterialTheme.typography.titleMedium)
                        val crumb = listOfNotNull(year?.toString(), make, model).joinToString(" ")
                        if (crumb.isNotEmpty()) Text(crumb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val d = db
                val e = picked
                when {
                    d == null && failed -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("The list of cars couldn't be opened.", style = MaterialTheme.typography.bodyLarge)
                        Button(onClick = onManual) { Text("Enter the details myself") }
                    }
                    d == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    e != null -> Confirm(e, fmt, vin, base, onPicked)
                    else -> {
                        val y = year; val mk = make; val md = model
                        // Each step is a list of (label, detail, action).
                        val rows: List<Triple<String, String?, () -> Unit>> = when {
                            y == null -> d.years.map { Triple(it.toString(), null) { year = it; query = "" } }
                            mk == null -> d.makes(y).map { Triple(it, null) { make = it; query = "" } }
                            md == null -> d.models(y, mk).map { Triple(it, null) { model = it; query = "" } }
                            else -> d.options(y, mk, md).map { o -> Triple(o.spec, "${o.mpg} mpg combined (EPA)") { picked = o } }
                        }
                        if (rows.size > 12) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(16.dp, 4.dp),
                            placeholder = { Text("Search") }, singleLine = true)
                        val shown = rows.filter { query.isBlank() || it.first.contains(query.trim(), ignoreCase = true) }
                        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            items(shown) { (label, detail, action) ->
                                Column(Modifier.fillMaxWidth().clickable(onClick = action).padding(horizontal = 4.dp, vertical = 14.dp)) {
                                    Text(label, style = MaterialTheme.typography.bodyLarge)
                                    if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            item {
                                Text("US-market cars and light trucks, ${d.years.last()}–${d.years.first()}, from the EPA's fuel economy data.",
                                    Modifier.padding(4.dp, 14.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        TextButton(onClick = onManual, modifier = Modifier.padding(horizontal = 12.dp)) { Text("My car isn't listed") }
                    }
                }
            }
        }
    }
}

/** Last step: what was found and what was estimated, a name to edit, and the Add button. */
@Composable
private fun Confirm(e: VehicleDb.Entry, fmt: UnitFormatter, vin: String, base: VehicleProfile?, onPicked: (VehicleProfile) -> Unit) {
    val p = remember(e) { VehicleDb.profile(e, base?.id ?: Store.newId(), base?.vin?.ifBlank { vin } ?: vin) }
    var name by remember(e) { mutableStateOf(p.name) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
        Panel(padding = false) {
            KeyValue("Engine", e.spec.substringBefore(" · "))
            KeyValue("Gearbox", e.transmission)
            KeyValue("Fuel", p.fuelType.label)
            KeyValue("EPA combined", "${e.mpg} mpg")
        }
        Panel(padding = false) {
            KeyValue("Weight with driver", String.format(Locale.US, "about %.0f kg", p.weightKg))
            KeyValue("Tank", String.format(Locale.US, "about %.0f %s", fmt.convert(Quantity.VOLUME, p.tankL), fmt.unit(Quantity.VOLUME)))
            KeyValue("Drag area", String.format(Locale.US, "about %.2f m²", p.cdA))
        }
        Text("The second group is estimated from the car's size class and mpg rating, because the EPA data doesn't have it. " +
            "It only affects the dyno, expected fuel use and range. You can correct it later under Edit details.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Button(onClick = { onPicked(p.copy(name = name.ifBlank { p.name })) }, modifier = Modifier.fillMaxWidth()) {
            Text(if (base == null) "Add this car" else "Use these details")
        }
    }
}
