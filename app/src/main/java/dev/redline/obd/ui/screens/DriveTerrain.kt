package dev.redline.obd.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.data.SessionData
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.data.VehicleProfile
import dev.redline.obd.core.obd.Quantity
import dev.redline.obd.core.perf.AltitudeDestepper
import dev.redline.obd.core.perf.DriveAnalysis
import dev.redline.obd.ui.components.ChartSeries
import dev.redline.obd.ui.components.LineChart
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

/**
 * The drive viewer's "Terrain and fuel" section: elevation profile, climb and descent, steepest
 * grades, and the fuel the drive should have taken (from the physics model in core/perf/Terrain.kt)
 * next to what the car actually burned. From here the user can calibrate the model to their car by
 * marking an ordinary drive as the baseline.
 */
@Composable
fun DriveTerrainSection(app: RedlineApp, d: SessionData, fmt: UnitFormatter) {
    val profiles by app.store.profiles.collectAsState()
    val settings by app.store.settings.collectAsState()
    // The profile whose VIN matches the drive, otherwise the one currently selected.
    val profile = profiles.firstOrNull { it.vin.isNotBlank() && it.vin == d.summary.vehicle }
        ?: profiles.firstOrNull { it.id == settings.activeProfile } ?: profiles.first()
    val a by produceState<DriveAnalysis?>(null, d, profile) {
        value = withContext(Dispatchers.Default) { runCatching { DriveAnalysis.of(d, profile) }.getOrNull() }
    }
    val r = a ?: return
    val g = LocalGauge.current
    val hasAlt = !r.climbM.isNaN()
    val hasFuel = !r.expectedFuelL.isNaN()
    if (!hasAlt && !hasFuel) return

    SectionLabel("Terrain and fuel")
    Panel {
        if (hasAlt) {
            ElevationChart(d, r.altitudeSource == "barometer", fmt)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                Figure("Climb", "↑ " + alt(fmt, r.climbM), Modifier.weight(1f))
                Figure("Descent", "↓ " + alt(fmt, r.descentM), Modifier.weight(1f))
                Figure("Steepest", "%.0f%% / −%.0f%%".format(Locale.US, r.steepestClimbPct, r.steepestDescentPct), Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Note(if (r.altitudeSource == "barometer") "Altitude from the phone's barometer."
                else "Altitude from GPS, which wanders by a few metres, so small rises are ignored. Phones with a barometer give finer results.")
        } else {
            Note("No altitude was logged on this drive. Turn on GPS logging in Settings (or use a phone with a barometer) to see climbs and grades.")
        }

        if (hasFuel) {
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth()) {
                Figure("Expected fuel", vol(fmt, r.expectedFuelL), Modifier.weight(1f))
                Figure("Actual fuel", if (r.actualFuelL.isNaN()) "—" else vol(fmt, r.actualFuelL), Modifier.weight(1f))
                if (r.distanceKm > 0.5) Figure("Expected avg", econ(fmt, r.expectedFuelL / r.distanceKm * 100), Modifier.weight(1f))
            }
            val dev = r.deviation
            if (!dev.isNaN()) {
                Spacer(Modifier.height(10.dp))
                val (text, colour) = when {
                    abs(dev) < 0.08 -> "About what this route should take." to g.good
                    dev > 0 -> "Used ${pct(dev)} more fuel than expected for this route and driving." to (if (dev > 0.2) g.alarm else g.warn)
                    else -> "Used ${pct(-dev)} less fuel than expected." to g.good
                }
                Text(text, style = MaterialTheme.typography.bodyMedium, color = colour)
            } else {
                Note(if (r.fuelPartial) "Fuel readings only cover part of this drive, so there's no fair comparison. Drives recorded with 0.4.3 or newer read fuel the whole way."
                    else "The car didn't report fuel use on this drive (it needs a MAF, MAP or fuel-rate sensor), so there's nothing to compare against.")
            }
            r.energy?.takeIf { it.totalJ > 0 }?.let { e ->
                Spacer(Modifier.height(14.dp))
                Text("Where the energy went", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                // Shares of the engine's output, so idle/accessories are scaled up through the drivetrain the same way.
                val parts = listOf(
                    "Speeding up" to e.accelerationJ, "Air resistance" to e.aeroJ, "Tyres" to e.rollingJ,
                    "Climbing" to e.climbJ, "Idle and accessories" to e.accessoriesJ * 0.85,
                )
                val total = parts.sumOf { it.second }
                parts.forEachIndexed { i, (label, j) -> ShareBar(label, j / total, g.graph[i % g.graph.size]) }
            }
            Spacer(Modifier.height(12.dp))
            Calibration(app, profile, r, d)
        }
    }
}

/** Baseline calibration: fit the model's overall level to this car using an ordinary drive. */
@Composable
private fun Calibration(app: RedlineApp, profile: VehicleProfile, r: DriveAnalysis, d: SessionData) {
    val canBaseline = !r.actualFuelL.isNaN() && r.expectedUncalibratedL > 0.05 && r.distanceKm >= 3
    fun save(p: VehicleProfile) = app.store.setProfiles(app.store.profiles.value.map { if (it.id == p.id) p else it })
    if (profile.fuelModelFactor == 1.0) {
        Note("Expected fuel is worked out from ${profile.name}'s weight (${profile.weightKg.toInt()} kg), drag and fuel type, using typical engine efficiency. " +
            "After an ordinary drive of a few kilometres or more, use it as the baseline and later drives are compared with your car's own normal.")
    } else if (profile.fuelBaseline.startsWith(dev.redline.obd.core.data.VehicleDb.EPA_BASELINE)) {
        Note("Expected fuel starts from ${profile.name}'s ${profile.fuelBaseline.replace(",", " of")}. " +
            "After an ordinary drive of a few kilometres or more, use it as the baseline to match your own car.")
    } else {
        Note("Calibrated to ${profile.name} from the drive on ${profile.fuelBaseline} (×${"%.2f".format(Locale.US, profile.fuelModelFactor)}).")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (canBaseline) FilledTonalButton(onClick = {
            val factor = (r.actualFuelL / r.expectedUncalibratedL).coerceIn(0.4, 2.5)
            save(profile.copy(fuelModelFactor = factor, fuelBaseline = d.summary.title))
        }) { Text("Use as baseline") }
        if (profile.fuelModelFactor != 1.0) TextButton(onClick = { save(profile.copy(fuelModelFactor = 1.0, fuelBaseline = "")) }) { Text("Reset") }
    }
}

@Composable
private fun ElevationChart(d: SessionData, baro: Boolean, fmt: UnitFormatter) {
    val g = LocalGauge.current
    val anchored = (if (baro) d.series[DriveAnalysis.BARO_ALT] else null) ?: d.series[DriveAnalysis.GPS_ALT] ?: return
    // With the unanchored reading available, draw its shape at the height the anchored one settled on.
    val raw = if (baro) d.series[DriveAnalysis.BARO_RAW]?.takeIf { it.second.isNotEmpty() } else null
    val s = raw ?: anchored
    val shift = if (raw != null) (anchored.second.last() - raw.second.last()).toDouble() else 0.0
    val destep = AltitudeDestepper()
    val v = FloatArray(s.second.size) {
        val a = s.second[it].toDouble() + shift
        fmt.convert(Quantity.ALTITUDE, if (baro && raw == null) destep.add(a) else a).toFloat()
    }
    Text("Elevation", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(4.dp))
    LineChart(listOf(ChartSeries(s.first, v, g.accent, "Elevation")), Modifier.fillMaxWidth().height(120.dp))
    Text("%.0f – %.0f %s".format(Locale.US, v.min(), v.max(), fmt.unit(Quantity.ALTITUDE)),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Figure(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = Numeric, fontSize = 17.sp)
    }
}

@Composable
private fun ShareBar(label: String, share: Double, colour: Color) {
    val g = LocalGauge.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(140.dp), style = MaterialTheme.typography.bodySmall)
        Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(g.track)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(share.toFloat().coerceIn(0f, 1f)).background(colour))
        }
        Text(pct(share), Modifier.width(44.dp).padding(start = 8.dp), style = Numeric, fontSize = 12.sp)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun pct(x: Double) = "%.0f%%".format(Locale.US, x * 100)
private fun alt(fmt: UnitFormatter, m: Double) = "%.0f %s".format(Locale.US, fmt.convert(Quantity.ALTITUDE, m), fmt.unit(Quantity.ALTITUDE))
private fun vol(fmt: UnitFormatter, l: Double) = "%.2f %s".format(Locale.US, fmt.convert(Quantity.VOLUME, l), fmt.unit(Quantity.VOLUME))
private fun econ(fmt: UnitFormatter, l100: Double) = "%.1f %s".format(Locale.US, fmt.convert(Quantity.ECONOMY, l100), fmt.unit(Quantity.ECONOMY))
