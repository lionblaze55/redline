/*
 * Extra sections of the Diagnose tab:
 *   - ModulesSection: the all-module scan (UDS/KWP2000 over 11-bit CAN) with per-module code lists and clearing.
 *   - TestResultsSection: Mode 06 on-board test results on CAN cars, Mode 05 O2 sensor tests on older cars, each test shown with its limits and pass/fail.
 *   - EmissionsInfoSection: Mode 09 calibration verification numbers and in-use performance ratios.
 * Each reads on demand (a button) because these requests pause live polling for a few seconds.
 */
package dev.redline.obd.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.obd.DtcKind
import dev.redline.obd.core.obd.ObdProtocol
import dev.redline.obd.core.obd.ObdSession
import dev.redline.obd.core.obd.TestResult
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.SectionLabel
import dev.redline.obd.ui.components.StatusDot
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric
import kotlinx.coroutines.launch
import java.util.Locale

/** ABS, airbag, body, transmission... via UDS/KWP on CAN. */
@Composable
fun ModulesSection(app: RedlineApp, protocol: ObdProtocol, autoScan: Boolean = false) {
    val g = LocalGauge.current
    val scope = rememberCoroutineScope()
    var modules by remember { mutableStateOf<List<ObdSession.Module>?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var found by remember { mutableStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<ObdSession.Module?>(null) }
    if (!(protocol.isCan && protocol.canIdBits == 11)) return
    fun scan() {
        progress = 0f; error = null
        scope.launch {
            modules = runCatching { app.obd.scanModules { d, t, f -> progress = d.toFloat() / t; found = f } }
                .onFailure { error = it.message }.getOrNull()
            progress = null
        }
    }
    androidx.compose.runtime.LaunchedEffect(autoScan) { if (autoScan && modules == null && progress == null) scan() }
    SectionLabel("All modules")
    Panel(padding = false) {
        val list = modules
        if (list == null) {
            Column(Modifier.padding(16.dp)) {
                Text("Read codes from every control unit, not just the engine: ABS, airbag, body, transmission, instruments.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                val p = progress
                if (p != null) {
                    LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth())
                    Text("Probing addresses · $found module${if (found == 1) "" else "s"} found", Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else TextButton(onClick = { scan() }) { Text("Scan all modules (about a minute)") }
                error?.let { Text(it, color = g.alarm, style = MaterialTheme.typography.bodySmall) }
            }
        } else {
            if (list.isEmpty()) Text("No modules answered.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            list.forEachIndexed { i, m ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(if (m.dtcs.any { it.kind == DtcKind.STORED }) g.warn else g.good)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.name ?: "Module %03X".format(m.requestId), style = MaterialTheme.typography.titleSmall)
                            Text("%03X → %03X · %s · %d code%s".format(m.requestId, m.responseId, m.service, m.dtcs.size, if (m.dtcs.size == 1) "" else "s"),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (m.dtcs.isNotEmpty()) TextButton(onClick = { confirm = m }) { Text("Clear", color = g.alarm) }
                    }
                    m.dtcs.forEach { d ->
                        Row(Modifier.padding(start = 18.dp, top = 8.dp)) {
                            Text(d.code, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.width(92.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d.description, style = MaterialTheme.typography.bodySmall)
                                Text(d.kind.label, style = MaterialTheme.typography.labelSmall, color = if (d.kind == DtcKind.STORED) g.warn else g.muted)
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            TextButton(onClick = { modules = null }, Modifier.padding(horizontal = 8.dp)) { Text("Scan again") }
        }
    }
    Text("Descriptions for manufacturer codes are generic; the code and failure type are what to look up for your make.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp))

    confirm?.let { m ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Clear codes in ${m.name ?: "module %03X".format(m.requestId)}?") },
            text = { Text("Some modules (notably airbag and ABS) may need repairs first or a manufacturer tool to clear. Ignition on, engine off.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    scope.launch {
                        val ok = runCatching { app.obd.clearModule(m) }.getOrDefault(false)
                        if (!ok) error = "The module didn't confirm clearing."
                        modules = modules?.map { if (it.requestId == m.requestId && ok) it.copy(dtcs = emptyList()) else it }
                    }
                }) { Text("Clear", color = g.alarm) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

/** Mode 06 on CAN cars, Mode 05 on older ones. */
@Composable
fun TestResultsSection(app: RedlineApp, protocol: ObdProtocol, autoRead: Boolean = false) {
    val g = LocalGauge.current
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<TestResult>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    if (protocol == ObdProtocol.J1939) return
    fun read() {
        busy = "Reading…"
        scope.launch {
            results = runCatching { if (protocol.isCan) app.obd.readMode06 { busy = it } else app.obd.readMode05 { busy = it } }.getOrDefault(emptyList())
            busy = null
        }
    }
    androidx.compose.runtime.LaunchedEffect(autoRead) { if (autoRead && results == null && busy == null) read() }
    SectionLabel("Self-test results")
    Panel(padding = false) {
        val r = results
        if (r == null) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    if (protocol.isCan) "The raw numbers behind readiness: misfire counts per cylinder, catalyst and O2 sensor tests, each with its pass limits (Mode 06)."
                    else "Oxygen sensor switching tests with their pass limits (Mode 05).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                if (busy != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(busy ?: "", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else TextButton(onClick = { read() }) { Text("Read test results") }
            }
        } else if (r.isEmpty()) {
            Text("This car didn't report any test results.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val failed = r.count { !it.passed }
            Text(
                if (failed == 0) "All ${r.size} tests within limits" else "$failed of ${r.size} tests outside limits",
                Modifier.padding(16.dp, 14.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleSmall, color = if (failed == 0) g.good else g.warn,
            )
            r.groupBy { it.group }.forEach { (group, tests) ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(group, style = MaterialTheme.typography.labelLarge)
                    tests.forEach { t -> TestRow(t) }
                }
            }
        }
    }
}

@Composable
private fun TestRow(t: TestResult) {
    val g = LocalGauge.current
    fun f(v: Double) = if (v == Math.rint(v) && kotlin.math.abs(v) < 1e6) v.toLong().toString() else String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(t.name, style = MaterialTheme.typography.bodySmall)
            val lim = listOfNotNull(t.min?.let { "min ${f(it)}" }, t.max?.let { if (it >= 65535) null else "max ${f(it)}" })
            if (lim.isNotEmpty()) Text(lim.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = g.muted)
        }
        Text("${f(t.value)} ${t.unit}".trim(), style = Numeric, fontSize = 14.sp, color = if (t.passed) MaterialTheme.colorScheme.onSurface else g.warn)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.clip(RoundedCornerShape(6.dp)).background((if (t.passed) g.good else g.warn).copy(alpha = 0.15f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
            Text(if (t.passed) "Pass" else "Fail", fontSize = 11.sp, color = if (t.passed) g.good else g.warn)
        }
    }
}

/** CVN and in-use performance ratios (Mode 09). */
@Composable
fun EmissionsInfoSection(app: RedlineApp, protocol: ObdProtocol) {
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<ObdSession.EmissionsInfo?>(null) }
    var loading by remember { mutableStateOf(false) }
    if (protocol == ObdProtocol.J1939) return
    SectionLabel("Emissions details")
    Panel(padding = false) {
        val i = info
        if (i == null) {
            TextButton(onClick = {
                loading = true
                scope.launch { info = runCatching { app.obd.readEmissionsInfo() }.getOrNull() ?: ObdSession.EmissionsInfo(emptyList(), emptyMap(), emptyList()); loading = false }
            }, Modifier.padding(8.dp), enabled = !loading) { Text(if (loading) "Reading…" else "Read calibration checksums and monitor ratios") }
        } else {
            if (i.cvns.isEmpty() && i.ipt.isEmpty()) Text("Not reported by this car.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (i.cvns.isNotEmpty()) KeyValue("Calibration checksum", i.cvns.joinToString(", "))
            i.iptGeneral.forEach { (k, v) -> HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant); KeyValue(k, v.toString()) }
            i.ipt.filter { it.conditions > 0 }.forEach { p ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                KeyValue(p.name + " ratio", String.format(Locale.US, "%.2f  (%d / %d)", p.ratio, p.completed, p.conditions))
            }
        }
    }
    Text("Monitor ratios show how often each emissions test actually runs in your driving (regulations expect roughly 0.1 or more).",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp))
}
