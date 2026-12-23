/*
 * More › CAN bus: the raw bus monitor (every frame, with changed bytes highlighted) and loading a
 * DBC file to decode signals and add them to the dashboard.
 */
package dev.redline.obd.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.Tile
import dev.redline.obd.core.data.TileStyle
import dev.redline.obd.ui.components.NavRow
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.fmt1
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric

@Composable
fun CanMonitorContent(app: RedlineApp, autoMonitor: Boolean = false) {
    val state by app.obd.state.collectAsState()
    val dbc by app.store.dbc.collectAsState()
    val sniffed by app.obd.sniffed.collectAsState()
    val ctx = LocalContext.current
    val g = LocalGauge.current
    var running by remember { mutableStateOf(autoMonitor) }
    var openId by remember { mutableStateOf<Long?>(if (autoMonitor) 0xB4L else null) }
    var message by remember { mutableStateOf<String?>(null) }
    DisposableEffect(running) {
        app.obd.sniffing = running
        onDispose { app.obd.sniffing = false }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching { ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
        if (text == null) { message = "Couldn't read that file."; return@rememberLauncherForActivityResult }
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "DBC"
        app.store.setDbc(name, text)
        message = "Loaded ${app.store.dbc.value?.messages?.size ?: 0} messages, ${app.store.dbc.value?.allSignals?.size ?: 0} signals from $name."
    }
    val connectedCan = (state as? ConnState.Connected)?.info?.protocol?.isCan == true && !app.obd.isJ1939

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text(
                "Cars broadcast far more on their CAN bus than OBD-II exposes: wheel speeds, steering angle, brake pressure, gear. Load a DBC file that describes your car (comma.ai's opendbc has hundreds, MIT-licensed) and add its signals to any dashboard.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp),
            )
            Panel(padding = false) {
                NavRow("Signal definitions (DBC)", dbc?.let { "${it.name} · ${it.messages.size} messages · ${it.allSignals.size} signals" } ?: "None loaded",
                    trailing = if (dbc == null) "Load" else "Replace") { picker.launch(arrayOf("*/*")) }
                if (dbc != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavRow("Use the simulator's demo DBC", "Matches the built-in CAN simulator") {
                        app.store.setDbc("redline-demo.dbc", ctx.assets.open("redline-demo.dbc").bufferedReader().readText())
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavRow("Remove DBC") { app.store.setDbc("", null) }
                } else {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavRow("Load the demo DBC", "Matches the built-in CAN simulator") {
                        app.store.setDbc("redline-demo.dbc", ctx.assets.open("redline-demo.dbc").bufferedReader().readText())
                    }
                }
            }
            message?.let { Text(it, Modifier.padding(4.dp, 8.dp), style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { running = !running }, enabled = connectedCan) { Text(if (running) "Stop monitoring" else "Monitor the bus") }
                Spacer(Modifier.width(12.dp))
                Text(
                    if (!connectedCan) "Needs a CAN car" else if (running) "${sniffed.size} IDs · polling paused" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Hint("Cheap ELM327 clones can't keep up with a busy bus and drop frames. OBDLink and other STN adapters work much better here.")
        }
        val rows = sniffed.values.sortedBy { it.id }
        items(rows, key = { it.id }) { r ->
            val msg = dbc?.messages?.get(r.id)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { openId = if (openId == r.id) null else r.id }
                .background(if (openId == r.id) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent).padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("%03X".format(r.id), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(80.dp))
                    Text(
                        buildAnnotatedString {
                            r.data.forEachIndexed { i, b ->
                                withStyle(SpanStyle(color = if (r.changedMask and (1 shl i) != 0) g.accent else MaterialTheme.colorScheme.onSurface)) { append("%02X ".format(b)) }
                            }
                        },
                        fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.weight(1f),
                    )
                    Text("${r.hz.toInt()} Hz", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (msg != null) Text(msg.name, style = MaterialTheme.typography.bodySmall, color = g.accent)
                if (openId == r.id && msg != null) {
                    msg.signals.forEach { sig ->
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(sig.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            Text("${sig.decode(r.data)?.let { fmt1(it) } ?: "—"} ${sig.unit}", style = Numeric, fontSize = 13.sp)
                            TextButton(onClick = {
                                val pages = app.store.pages.value
                                if (pages.isNotEmpty()) app.store.setPages(listOf(pages[0].copy(tiles = pages[0].tiles +
                                    Tile(Store.newId(), sig.key, TileStyle.DIGITAL))) + pages.drop(1))
                                message = "Added ${sig.name} to your first dashboard page."
                            }) { Text("Add", fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
