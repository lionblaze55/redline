/*
 * More › Vehicles: the list of cars and the dialog for editing one (engine size, fuel, tank,
 * weight, drag area, VE, turbo). Adding a car goes through the picker in VehiclePicker.kt.
 */
package dev.redline.obd.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.data.FuelType
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.Segmented
import dev.redline.obd.ui.components.StatusDot
import dev.redline.obd.ui.components.fmt1
import dev.redline.obd.ui.theme.LocalGauge
import java.util.Locale



@Composable
fun VehiclesContent(app: RedlineApp) {
    val profiles by app.store.profiles.collectAsState()
    val settings by app.store.settings.collectAsState()
    var editing by remember { mutableStateOf<VehicleProfile?>(null) }
    // Picker open: Unit-like marker for a new car, or the profile whose details are being re-picked.
    var picking by remember { mutableStateOf(false) }
    var repick by remember { mutableStateOf<VehicleProfile?>(null) }
    val fmtUnits = remember(settings) { UnitFormatter(settings) }
    val vin = app.obd.vehicle.collectAsState().value?.vin
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text(
            "Each car has its own dashboard and its own figures for the things the ECU doesn't report: engine size, tank size, weight and drag. Pick your car from the list and they're filled in for you.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp),
        )
        Panel(padding = false) {
            profiles.forEachIndexed { i, p ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().clickable { app.store.update { it.copy(activeProfile = p.id) } }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (p.id == settings.activeProfile) LocalGauge.current.good else LocalGauge.current.track)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge)
                        Text(p.spec.ifBlank { "${fmt1(p.displacementL)} L · ${p.fuelType.label} · ${p.weightKg.toInt()} kg · ${p.tankL.toInt()} L tank" },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { editing = p }) { Text("Edit") }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(onClick = { picking = true }) { Text("Add vehicle") }
        Spacer(Modifier.height(24.dp))
    }
    editing?.let { p ->
        ProfileDialog(p, isNew = profiles.none { it.id == p.id }, onDismiss = { editing = null }, onSave = { np ->
            app.store.setProfiles(if (profiles.any { it.id == np.id }) profiles.map { if (it.id == np.id) np else it } else profiles + np)
            app.store.update { it.copy(activeProfile = np.id) }
            editing = null
        }, onDelete = if (profiles.size > 1) ({ app.store.setProfiles(profiles.filter { it.id != p.id }); editing = null }) else null,
            onRepick = { repick = p; editing = null })
    }
    if (picking || repick != null) {
        val base = repick
        VehiclePickerDialog(fmtUnits, vin ?: "", base = base, onDismiss = { picking = false; repick = null }, onPicked = { np ->
            app.store.setProfiles(if (base != null) profiles.map { if (it.id == np.id) np else it } else profiles + np)
            app.store.update { it.copy(activeProfile = np.id) }
            picking = false; repick = null
        }, onManual = {
            editing = base ?: VehicleProfile(Store.newId(), "New car", vin = vin ?: "")
            picking = false; repick = null
        })
    }
}

@Composable
private fun ProfileDialog(
    p: VehicleProfile, isNew: Boolean, onDismiss: () -> Unit, onSave: (VehicleProfile) -> Unit, onDelete: (() -> Unit)?, onRepick: () -> Unit,
) {
    var name by remember { mutableStateOf(p.name) }
    var turbo by remember { mutableStateOf(p.turbo) }
    var vin by remember { mutableStateOf(p.vin) }
    var volts by remember { mutableStateOf(if (p.voltageOffset == 0.0) "" else String.format(Locale.US, "%.2f", p.voltageOffset)) }
    // Cars chosen from the list already have sensible figures, so those start folded away.
    var details by remember { mutableStateOf(p.spec.isBlank()) }
    var fuel by remember { mutableStateOf(p.fuelType) }
    var disp by remember { mutableStateOf(fmt1(p.displacementL)) }
    var ve by remember { mutableStateOf((p.volumetricEfficiency * 100).toInt().toString()) }
    var tank by remember { mutableStateOf(fmt1(p.tankL)) }
    var weight by remember { mutableStateOf(p.weightKg.toInt().toString()) }
    var cda by remember { mutableStateOf(String.format(Locale.US, "%.2f", p.cdA)) }
    var crr by remember { mutableStateOf(String.format(Locale.US, "%.3f", p.rollingResistance)) }
    var factor by remember { mutableDoubleStateOf(p.fuelModelFactor) }
    @Composable fun num(label: String, v: String, set: (String) -> Unit, m: Modifier) =
        OutlinedTextField(v, set, m, label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New vehicle" else "Edit vehicle") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                if (p.spec.isNotBlank()) Text(p.spec, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onRepick) { Text(if (p.spec.isBlank()) "Choose from the list of cars" else "Choose a different car") }
                if (!details) TextButton(onClick = { details = true }) { Text("Edit details") }
                // The VIN this car is recognised by when it's plugged in (see CarLink). Forgetting it makes
                // Redline ask "Which car is this?" the next time that car is connected.
                if (vin.isNotBlank()) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Recognised by VIN ending ${vin.takeLast(6)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { vin = "" }) { Text("Forget") }
                }
                if (details) {
                Segmented(FuelType.entries, fuel, { it.label }) { fuel = it }
                Row(Modifier.fillMaxWidth().clickable { turbo = !turbo }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Turbo or supercharged", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(turbo, { turbo = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    num("Engine (L)", disp, { disp = it }, Modifier.weight(1f))
                    num("VE %", ve, { ve = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    num("Tank (L)", tank, { tank = it }, Modifier.weight(1f))
                    num("Weight (kg)", weight, { weight = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    num("Drag Cd·A (m²)", cda, { cda = it }, Modifier.weight(1f))
                    num("Rolling resist.", crr, { crr = it }, Modifier.weight(1f))
                }
                OutlinedTextField(volts, { volts = it }, Modifier.fillMaxWidth(), label = { Text("Battery voltage correction (V)") }, singleLine = true,
                    placeholder = { Text("0") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text("Adapters often read low. Measure the battery with a multimeter and enter the reading minus what Redline shows, e.g. 13.8 − 12.8 = 1.0.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Weight should include driver and fuel. VE is only used when the car has no MAF sensor; 80–85 % suits most engines. " +
                    "Drag area and rolling resistance feed the dyno and expected fuel use: a typical saloon is about 0.65 m² and 0.012–0.015.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (details && factor != 1.0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Fuel model calibrated ×${String.format(Locale.US, "%.2f", factor)}", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { factor = 1.0 }) { Text("Reset") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(p.copy(
                    name = name.ifBlank { "My car" }, fuelType = fuel, turbo = turbo, vin = vin,
                    voltageOffset = volts.replace(',', '.').toDoubleOrNull()?.takeIf { it in -3.0..3.0 } ?: 0.0,
                    displacementL = disp.toDoubleOrNull() ?: p.displacementL,
                    volumetricEfficiency = (ve.toDoubleOrNull() ?: 85.0) / 100,
                    tankL = tank.toDoubleOrNull() ?: p.tankL, weightKg = weight.toDoubleOrNull() ?: p.weightKg,
                    cdA = cda.toDoubleOrNull() ?: p.cdA,
                    rollingResistance = crr.toDoubleOrNull()?.takeIf { it in 0.003..0.05 } ?: p.rollingResistance,
                    fuelModelFactor = factor, fuelBaseline = if (factor == 1.0) "" else p.fuelBaseline,
                ))
            }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete", color = LocalGauge.current.alarm) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
