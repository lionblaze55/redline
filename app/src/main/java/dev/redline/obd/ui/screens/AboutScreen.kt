/*
 * More › About: version, Ko-fi, project links and licence. The addresses are in Links.kt.
 */
package dev.redline.obd.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.redline.obd.Links
import dev.redline.obd.appVersion
import dev.redline.obd.openUrl
import dev.redline.obd.ui.components.NavRow
import dev.redline.obd.ui.components.Panel
import dev.redline.obd.ui.components.RowDivider
import dev.redline.obd.ui.components.SectionLabel

/** The whole page. */
@Composable
fun AboutContent() {
    val ctx = LocalContext.current
    val version = remember { ctx.appVersion() }
    fun open(url: String) = ctx.openUrl(url)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Redline $version", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "A free, open-source OBD-II app for ELM327, STN/OBDLink and compatible adapters over Bluetooth Classic, Bluetooth LE and Wi-Fi. " +
                "Supports CAN, ISO 9141-2, KWP2000, J1850 and J1939. No ads, no accounts, no tracking.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Links.KOFI?.let { kofi ->
            Spacer(Modifier.height(20.dp))
            Panel {
                Text("Support Redline", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text("Redline is free and always will be. If it saved you a trip to the shop, a coffee helps keep it going.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { open(kofi) }) { Text("Donate on Ko-fi") }
            }
        }
        SectionLabel("Project")
        Panel(padding = false) {
            NavRow("Source code", "github.com/lionblaze55/redline") { open(Links.REPO) }
            RowDivider()
            NavRow("Report a problem", "Include the shared log from Adapter console") { open(Links.ISSUES) }
            RowDivider()
            NavRow("Releases", "Download the latest APK") { open(Links.RELEASES) }
        }
        Text(
            "Licensed under GPL-3.0. Map data © OpenStreetMap contributors. Redline ships no third-party PID lists or DBC files.",
            Modifier.padding(4.dp, 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
