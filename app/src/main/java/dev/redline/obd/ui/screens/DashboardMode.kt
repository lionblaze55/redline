/*
 * Dashboard mode: the dashboard filling the whole screen, for use while driving, with the HUD mirror.
 * Always black, whatever the app's theme.
 */
package dev.redline.obd.ui.screens

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.DashPage
import dev.redline.obd.core.data.Tile
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.ui.components.AlertBanner
import dev.redline.obd.ui.components.GaugeTile
import dev.redline.obd.ui.theme.DashGauge
import dev.redline.obd.ui.theme.LocalGauge
import kotlinx.coroutines.delay

/**
 * Full-screen dashboard mode: black background, swipe between pages, tap to show the overlay
 * (page dots, HUD toggle, Exit), which hides itself again after a few seconds. HUD mirrors the
 * whole pager horizontally so it reads correctly reflected in the windshield.
 */
@Composable
fun DriveMode(app: RedlineApp, onExit: () -> Unit, onConnect: () -> Unit) {
    val pages by app.store.pages.collectAsState()
    val values by app.obd.values.collectAsState()
    val settings by app.store.settings.collectAsState()
    val state by app.obd.state.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val pager = rememberPagerState { pages.size.coerceAtLeast(1) }
    var mirror by remember { mutableStateOf(settings.hudMirror) }
    var overlay by remember { mutableStateOf(true) }
    var poke by remember { mutableIntStateOf(0) }
    LaunchedEffect(overlay, poke) { if (overlay) { delay(4_000); overlay = false } }
    SubscribePages(app, "drive", listOfNotNull(pages.getOrNull(pager.currentPage)))
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    CompositionLocalProvider(LocalGauge provides DashGauge) {
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .clickable(remember { MutableInteractionSource() }, indication = null) { overlay = !overlay; poke++ },
        ) {
            HorizontalPager(
                pager, Modifier.fillMaxSize().graphicsLayer { if (mirror) scaleX = -1f },
            ) { p ->
                val page = pages.getOrNull(p) ?: return@HorizontalPager
                DrivePage(app, page, values, fmt, landscape)
            }

            if (state !is ConnState.Connected && state !is ConnState.Replaying) {
                Box(Modifier.align(Alignment.TopCenter).padding(top = 18.dp).clip(RoundedCornerShape(50))
                    .background(Color(0xFF1A1D22)).clickable(onClick = onConnect).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(
                        when (val s = state) {
                            is ConnState.Connecting -> s.step
                            is ConnState.Failed -> "Not connected · tap to connect"
                            else -> "Not connected · tap to connect"
                        }, color = Color(0xFFFFB020), fontSize = 13.sp,
                    )
                }
            }

            AlertBanner(app, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
            AnimatedVisibility(overlay, Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize()) {
                    Row(Modifier.align(Alignment.TopEnd).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OverlayButton(if (mirror) "HUD on" else "HUD") { mirror = !mirror; poke++ }
                        OverlayButton("Exit") { onExit() }
                    }
                    Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(pages.getOrNull(pager.currentPage)?.name ?: "", color = Color(0xFF8A93A3), fontSize = 13.sp)
                        Spacer(Modifier.width(10.dp))
                        repeat(pages.size) { i ->
                            Box(Modifier.padding(3.dp).size(if (i == pager.currentPage) 8.dp else 6.dp).clip(CircleShape)
                                .background(if (i == pager.currentPage) Color(0xFFECEEF1) else Color(0xFF3A414D)))
                        }
                    }
                }
            }
        }
    }
}

/** One of the buttons that appear over the gauges after a tap. */
@Composable
private fun OverlayButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC1A1D22)).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) { Text(text, color = Color(0xFFECEEF1), fontSize = 14.sp, fontWeight = FontWeight.Medium) }
}

/**
 * One page in dashboard mode. Fills the screen with the page's tiles in equal rows; wide tiles
 * take two cells. Portrait uses two columns (one for a page of two or fewer). Landscape fits up
 * to four tiles per row and balances the rows, so six tiles become 3+3 rather than 4+2.
 */
@Composable
private fun DrivePage(app: RedlineApp, page: DashPage, values: Map<String, Double>, fmt: UnitFormatter, landscape: Boolean) {
    val n = page.tiles.sumOf { if (it.wide) 2 else 1 }
    // Balance rows: 6 tiles in landscape become 3+3, not 4+2.
    val cols = when {
        landscape -> { val rowsWanted = Math.ceil(n / 4.0).toInt().coerceAtLeast(1); Math.ceil(n / rowsWanted.toDouble()).toInt().coerceAtLeast(1) }
        else -> if (n <= 2) 1 else 2
    }
    // greedy row packing
    val rows = mutableListOf<MutableList<Tile>>()
    var used = cols
    for (t in page.tiles) {
        val w = if (t.wide) minOf(2, cols) else 1
        if (used + w > cols) { rows += mutableListOf<Tile>(); used = 0 }
        rows.last() += t; used += w
    }
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (rows.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Empty page", color = Color(0xFF8A93A3)) }
        }
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { t ->
                    val w = if (t.wide) minOf(2, cols) else 1
                    val model = rememberModel(app, t, values, fmt)
                    Box(Modifier.weight(w.toFloat()).fillMaxHeight()) {
                        if (model != null) GaugeTile(model, t.style, Modifier.fillMaxSize())
                    }
                }
                val fill = cols - row.sumOf { if (it.wide) minOf(2, cols) else 1 }
                if (fill > 0) Spacer(Modifier.weight(fill.toFloat()))
            }
        }
    }
}
