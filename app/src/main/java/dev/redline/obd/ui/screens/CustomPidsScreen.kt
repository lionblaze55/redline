/*
 * More › Custom PIDs: sensors beyond the standard set, which the user adds by hand or imports from a
 * Torque-format CSV file. The equations are evaluated by core/obd/Expression.
 */
package dev.redline.obd.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.CustomPid
import dev.redline.obd.core.data.TorqueCsv
import dev.redline.obd.core.obd.Expression
import dev.redline.obd.ui.components.NavRow
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.RowDivider
import dev.redline.obd.ui.theme.LocalGauge
import kotlinx.coroutines.launch

/** The list of custom PIDs, with import and export. */
@Composable
fun CustomPidsContent(app: RedlineApp) {
    val list by app.store.customPids.collectAsState()
    var editing by remember { mutableStateOf<CustomPid?>(null) }
    var creating by remember { mutableStateOf(false) }
    var importMsg by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching { ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            ?: run { importMsg = "Couldn't read that file."; return@rememberLauncherForActivityResult }
        val r = TorqueCsv.import(text) { Store.newId() }
        val existing = list.map { it.request + "|" + it.header }.toSet()
        val fresh = r.pids.filter { (it.request + "|" + it.header) !in existing }
        app.store.setCustom(list + fresh)
        importMsg = "Imported ${fresh.size} PID${if (fresh.size == 1) "" else "s"}" +
            (if (r.pids.size > fresh.size) ", ${r.pids.size - fresh.size} already present" else "") +
            (if (r.skipped.isNotEmpty()) ". Skipped ${r.skipped.size}: " + r.skipped.take(3).joinToString("; ") { "${it.first} (${it.second})" } else ".")
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(TorqueCsv.export(list).toByteArray()) } }
        importMsg = "Exported ${list.size} PIDs."
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Text(
            "Read sensors your car's ECU exposes beyond the standard set, such as transmission temperature or boost targets. " +
                "Enter the request (e.g. 221940), the header if needed (e.g. 7E1), and an equation using A, B, C… for the reply bytes. " +
                "Equations from Torque PID lists work as-is.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp),
        )
        Panel(padding = false) {
            if (list.isEmpty()) Text("No custom PIDs yet.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            list.forEachIndexed { i, c ->
                if (i > 0) RowDivider()
                NavRow(c.name, "${c.header.ifBlank { "default" }} · ${c.request} · ${c.equation}", trailing = c.unit) { editing = c }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { creating = true }) { Text("Add") }
            OutlinedButton(onClick = { importer.launch(arrayOf("text/*", "application/octet-stream", "*/*")) }) { Text("Import CSV") }
            if (list.isNotEmpty()) OutlinedButton(onClick = { exporter.launch("redline-pids.csv") }) { Text("Export") }
        }
        importMsg?.let { Text(it, Modifier.padding(4.dp, 10.dp), style = MaterialTheme.typography.bodySmall) }
        Spacer(Modifier.height(24.dp))
    }
    if (creating || editing != null) {
        CustomPidDialog(
            app, editing,
            onDismiss = { creating = false; editing = null },
            onSave = { c ->
                app.store.setCustom(if (list.any { it.id == c.id }) list.map { if (it.id == c.id) c else it } else list + c)
                creating = false; editing = null
            },
            onDelete = editing?.let { e -> { app.store.setCustom(list.filter { it.id != e.id }); editing = null } },
        )
    }
}

/**
 * The editor. Save stays disabled until the request and the equation are valid. "Test now" appears
 * while connected and shows the raw bytes next to the result.
 */
@Composable
private fun CustomPidDialog(app: RedlineApp, initial: CustomPid?, onDismiss: () -> Unit, onSave: (CustomPid) -> Unit, onDelete: (() -> Unit)?) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var short by remember { mutableStateOf(initial?.short ?: "") }
    var request by remember { mutableStateOf(initial?.request ?: "") }
    var header by remember { mutableStateOf(initial?.header ?: "") }
    var eq by remember { mutableStateOf(initial?.equation ?: "A-40") }
    var min by remember { mutableStateOf(initial?.min?.toString() ?: "0") }
    var max by remember { mutableStateOf(initial?.max?.toString() ?: "100") }
    var unit by remember { mutableStateOf(initial?.unit ?: "") }
    var test by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val state by app.obd.state.collectAsState()
    val eqError = Expression.validate(eq)
    val reqOk = request.replace(" ", "").let { it.length >= 2 && it.length % 2 == 0 && it.all { c -> c.isLetterOrDigit() } }
    fun build() = CustomPid(
        initial?.id ?: Store.newId(), name.trim(), short.trim(), request.replace(" ", "").uppercase(), header.trim().uppercase(),
        eq.trim(), min.toDoubleOrNull() ?: 0.0, max.toDoubleOrNull() ?: 100.0, unit.trim(),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New custom PID" else "Edit custom PID") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(short, { short = it }, label = { Text("Short name") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(request, { request = it }, Modifier.weight(1f), label = { Text("Request") }, singleLine = true,
                        isError = request.isNotEmpty() && !reqOk, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                    OutlinedTextField(header, { header = it }, Modifier.weight(1f), label = { Text("Header") }, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                }
                OutlinedTextField(eq, { eq = it }, label = { Text("Equation") }, singleLine = true, isError = eqError != null,
                    supportingText = { if (eqError != null) Text(eqError) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(min, { min = it }, Modifier.weight(1f), label = { Text("Min") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(max, { max = it }, Modifier.weight(1f), label = { Text("Max") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(unit, { unit = it }, Modifier.weight(1f), label = { Text("Unit") }, singleLine = true)
                }
                if (state is ConnState.Connected) {
                    TextButton(enabled = reqOk && eqError == null, onClick = {
                        test = "Asking the car…"
                        scope.launch { test = runCatching { app.obd.testCustom(build()) }.getOrElse { it.message } }
                    }) { Text("Test now") }
                }
                test?.let { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && reqOk && eqError == null, onClick = { onSave(build()) }) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete", color = LocalGauge.current.alarm) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
