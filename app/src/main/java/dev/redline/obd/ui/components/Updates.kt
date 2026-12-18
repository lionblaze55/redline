package dev.redline.obd.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.redline.obd.RedlineApp
import dev.redline.obd.UpdateChecker
import dev.redline.obd.core.update.UpdateInfo

/*
 * Update UI: the popup shown when a newer release is found on launch, and the Updates section in
 * Settings. Both read app.updates.state. The popup's "Never show again" turns the updatePopup
 * setting off; from then on updates only show up in Settings until the user turns it back on there.
 */

/** The launch popup. Shows nothing unless an update was found and popups are on. */
@Composable
fun UpdatePopup(app: RedlineApp) {
    val state by app.updates.state.collectAsState()
    val settings by app.store.settings.collectAsState()
    var handled by remember { mutableStateOf(app.updates.popupHandled) }
    val info = (state as? UpdateChecker.State.Available)?.info ?: return
    if (!settings.updatePopup || handled) return
    val ctx = LocalContext.current
    fun close() { app.updates.popupHandled = true; handled = true }

    AlertDialog(
        onDismissRequest = ::close,
        title = { Text("Redline ${info.latest.version.removePrefix("v")} is available") },
        text = {
            Column {
                Text("You have ${app.updates.installed}. What's new:", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) { Changelog(info) }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { app.store.update { it.copy(updatePopup = false) }; close() }, modifier = Modifier.padding(0.dp)) {
                    Text("Never show updates again")
                }
                Text("You can still check in Settings › Updates, and turn this popup back on there.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { download(ctx, info); close() }) { Text("Download") } },
        dismissButton = { TextButton(onClick = ::close) { Text("Later") } },
    )
}

/** Settings › Updates: version, check now, the result with its changelog, and the two switches. */
@Composable
fun UpdateSettings(app: RedlineApp) {
    val state by app.updates.state.collectAsState()
    val s by app.store.settings.collectAsState()
    val ctx = LocalContext.current
    Panel(padding = false) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Installed version ${app.updates.installed}", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        when (val st = state) {
                            UpdateChecker.State.Idle -> "Not checked yet"
                            UpdateChecker.State.Checking -> "Checking…"
                            UpdateChecker.State.UpToDate -> "You're on the latest version"
                            is UpdateChecker.State.Available -> "Version ${st.info.latest.version.removePrefix("v")} is available"
                            is UpdateChecker.State.Failed -> "Couldn't check: ${st.message}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state is UpdateChecker.State.Available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state == UpdateChecker.State.Checking) CircularProgressIndicator(Modifier.padding(end = 8.dp).height(24.dp), strokeWidth = 2.dp)
                else OutlinedButton(onClick = { app.updates.check() }) { Text("Check now") }
            }
            (state as? UpdateChecker.State.Available)?.info?.let { info ->
                Spacer(Modifier.height(12.dp))
                Changelog(info)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { download(ctx, info) }) { Text("Download") }
                    TextButton(onClick = { open(ctx, info.latest.pageUrl) }) { Text("Release page") }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ToggleRow("Check for updates on launch", "Asks GitHub for the latest release when the app opens", s.checkUpdatesOnLaunch) { v ->
            app.store.update { it.copy(checkUpdatesOnLaunch = v) }
        }
        ToggleRow("Show a popup when an update is available", "Off if you chose \"Never show updates again\"", s.updatePopup) { v ->
            app.store.update { it.copy(updatePopup = v) }
            if (v) app.updates.popupHandled = false
        }
    }
}

/** The release notes of every version newer than the installed one, newest first. */
@Composable
private fun Changelog(info: UpdateInfo) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        info.changelog.forEachIndexed { i, (version, notes) ->
            if (i > 0) Spacer(Modifier.height(8.dp))
            Text("Redline ${version.removePrefix("v")}", style = MaterialTheme.typography.titleSmall)
            Text(markdown(notes.ifBlank { "No notes for this version." }), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/**
 * Just enough Markdown for release notes: "### " headings in bold, "- " bullets as "•", **bold**,
 * `code` and [links](url) shown as their text.
 */
internal fun markdown(src: String): AnnotatedString = buildAnnotatedString {
    val lines = src.lines()
    lines.forEachIndexed { i, raw ->
        val line = raw.trimEnd()
        when {
            line.startsWith("#") -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { inline(line.trimStart('#').trim()) }
            line.trimStart().startsWith("- ") || line.trimStart().startsWith("* ") -> {
                append(if (line.startsWith(" ")) "    ◦ " else "• "); inline(line.trimStart().drop(2))
            }
            else -> inline(line)
        }
        if (i < lines.lastIndex) append('\n')
    }
}

private fun AnnotatedString.Builder.inline(text: String) {
    val t = Regex("\\[([^\\]]+)]\\([^)]*\\)").replace(text) { it.groupValues[1] }.replace("`", "")
    var bold = false
    t.split("**").forEachIndexed { i, part ->
        if (i > 0) bold = !bold
        if (bold) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part) } else append(part)
    }
}

private fun download(ctx: android.content.Context, info: UpdateInfo) =
    open(ctx, info.latest.apkUrl ?: info.latest.pageUrl.ifBlank { UpdateChecker.RELEASES_PAGE })

private fun open(ctx: android.content.Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
