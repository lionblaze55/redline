/*
 * More › Adapter console: the adapter log, and a box to send raw commands. Polling pauses while it's
 * open, so the user's commands have the adapter to themselves. The shared log is what bug reports need.
 */
package dev.redline.obd.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.LogLine
import dev.redline.obd.ui.theme.LocalGauge
import kotlinx.coroutines.launch

/** The log, the quick commands and the command box. */
@Composable
fun ConsoleContent(app: RedlineApp) {
    val log by app.obd.log.collectAsState()
    val state by app.obd.state.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var traffic by remember { mutableStateOf(app.obd.logTraffic) }
    val listState = rememberLazyListState()
    val g = LocalGauge.current
    DisposableEffect(Unit) {
        app.obd.consoleMode = true
        onDispose { app.obd.consoleMode = false }
    }
    LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.scrollToItem(log.size - 1) }
    val connected = state is ConnState.Connected

    fun send(cmd: String) {
        if (cmd.isBlank() || !connected) return
        scope.launch { runCatching { app.obd.console(cmd.trim().uppercase()) } }
        input = ""
    }

    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        Text(
            if (connected) "Live polling is paused while this screen is open." else "Not connected. Showing the connection log.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Log all adapter traffic", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(traffic, { traffic = it; app.obd.logTraffic = it })
            IconButton(onClick = {
                val text = log.joinToString("\n") { "${it.clock} ${it.kind.name.padEnd(5)} ${it.text}" }
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text); putExtra(Intent.EXTRA_SUBJECT, "Redline adapter log")
                }, "Share log"))
            }) { Icon(Icons.Filled.Share, "Share log") }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(10.dp),
            state = listState,
        ) {
            items(log.size) { i ->
                val l = log[i]
                val color = when (l.kind) {
                    LogLine.Kind.TX -> g.accent
                    LogLine.Kind.RX -> MaterialTheme.colorScheme.onSurface
                    LogLine.Kind.ERROR -> g.warn
                    LogLine.Kind.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    (if (l.kind == LogLine.Kind.TX) "> " else "") + l.text,
                    fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = color, lineHeight = 16.sp,
                )
            }
        }
        LazyRow(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf("ATI", "AT@1", "STI", "ATRV", "ATDPN", "ATDP", "0100", "0902", "03")) { c ->
                AssistChip(onClick = { send(c) }, label = { Text(c, fontFamily = FontFamily.Monospace) }, enabled = connected)
            }
        }
        Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                input, { input = it }, Modifier.weight(1f), placeholder = { Text("Command") }, singleLine = true, enabled = connected,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send(input) }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { send(input) }, enabled = connected) { Text("Send") }
        }
    }
}
