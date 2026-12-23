/*
 * Dashboard tab, the tile editor, and full-screen dashboard mode.
 *
 * The active vehicle's dashboard (every vehicle has its own; [CarBar] at the top switches). While
 * it's the Auto layout it can't be edited: the pencil offers to customize it first, which makes
 * an editable copy for that vehicle.
 *
 * Pages of tiles in a grid (two columns, four in landscape). Tap the pencil to edit: tap a tile to change it, "+ Page"
 * to add a page, tap the current page's chip to rename it. In edit mode each tile also has a bar with
 * arrows to move it and an ✕ to remove it (with Undo). Long-pressing a tile edits it without
 * entering edit mode. Only the visible page is subscribed, so the car is polled only for what's
 * on screen.
 */
package dev.redline.obd.ui.screens

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.ConnState
import dev.redline.obd.core.data.DashPage
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.Tile
import dev.redline.obd.core.data.TileStyle
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.obd.Metric
import dev.redline.obd.ui.components.GaugeModel
import dev.redline.obd.ui.components.GaugeTile
import dev.redline.obd.ui.components.Segmented
import dev.redline.obd.ui.theme.DashGauge
import dev.redline.obd.ui.theme.LocalGauge
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Build the GaugeModel for one tile: metric, display range, current value and history in display
 * units, and the warn/alarm level. Null if the tile's metric no longer exists (e.g. a deleted
 * custom PID).
 */
@Composable
private fun rememberModel(app: RedlineApp, tile: Tile, values: Map<String, Double>, fmt: UnitFormatter): GaugeModel? {
    val custom by app.store.customPids.collectAsState()
    val dbc by app.store.dbc.collectAsState()
    val metric = remember(tile.key, custom, dbc) { MetricCatalog.find(tile.key, custom, dbc) } ?: return null
    return GaugeModel.build(
        metric, values[tile.key], fmt, tile.warn, tile.alarm,
        if (tile.style == TileStyle.GRAPH || tile.style == TileStyle.DIGITAL) app.obd.history(tile.key) else null,
    )
}

/** Tell ObdManager which keys [pages] show, and unsubscribe when this leaves the screen. */
@Composable
private fun SubscribePages(app: RedlineApp, owner: String, pages: List<DashPage>) {
    val keys = remember(pages) { pages.flatMap { p -> p.tiles.map { it.key } }.toSet() }
    DisposableEffect(keys) {
        app.obd.subscribe(owner, keys)
        onDispose { app.obd.unsubscribe(owner) }
    }
}

@Composable
fun DashboardScreen(app: RedlineApp, onDriveMode: () -> Unit) {
    val pages by app.store.pages.collectAsState()
    val values by app.obd.values.collectAsState()
    val settings by app.store.settings.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    var pageIdx by rememberSaveable { mutableIntStateOf(0) }
    var editing by rememberSaveable { mutableStateOf(false) }
    // The last tile removed with ✕, so it can be put back: page id, position, tile.
    var removed by remember { mutableStateOf<Triple<String, Int, Tile>?>(null) }
    LaunchedEffect(editing) { if (!editing) removed = null }
    var editTile by remember { mutableStateOf<Pair<Int, Tile?>?>(null) } // page index, tile (null = new)
    var renamePage by remember { mutableStateOf<Int?>(null) }
    var confirmTripReset by remember { mutableStateOf(false) }
    var confirmDeletePage by remember { mutableStateOf(false) }
    var confirmLayoutReset by remember { mutableStateOf(false) }
    val isAuto by app.store.dashIsAuto.collectAsState()
    var confirmCustomize by remember { mutableStateOf(false) }
    // Switching to a car that's on Auto ends editing.
    LaunchedEffect(isAuto) { if (isAuto) editing = false }
    val page = pages.getOrNull(pageIdx) ?: pages.firstOrNull()
    if (pageIdx >= pages.size && pages.isNotEmpty()) pageIdx = 0
    // Only poll what's on the visible page; that's what makes the gauges fast.
    SubscribePages(app, "dash", listOfNotNull(page))

    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val cols = if (landscape) 4 else 2

    Column(Modifier.fillMaxSize()) {
        CarBar(app, onCustomize = { confirmCustomize = true })
        if (confirmCustomize) AlertDialog(
            onDismissRequest = { confirmCustomize = false },
            title = { Text("Customize this dashboard?") },
            text = { Text("Auto picks the gauges from the sensors your car reports, each time you connect. Customizing keeps the current layout as this car's own, so you can change it. It then stays as you leave it. You can go back to Auto from the ⋮ menu.") },
            confirmButton = { TextButton(onClick = { app.store.customizeDash(); confirmCustomize = false; editing = true }) { Text("Customize") } },
            dismissButton = { TextButton(onClick = { confirmCustomize = false }) { Text("Cancel") } },
        )
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(pages.size) { i ->
                    FilterChip(
                        selected = i == pageIdx,
                        onClick = { if (editing && i == pageIdx) renamePage = i else pageIdx = i },
                        label = { Text(pages[i].name) },
                    )
                }
                if (editing) item {
                    FilterChip(false, onClick = {
                        app.store.setPages(pages + DashPage(Store.newId(), "Page ${pages.size + 1}", emptyList()))
                        pageIdx = pages.size
                    }, label = { Text("+ Page") })
                }
            }
            // Pages that show trip figures get a reset button (with a confirmation, as it can't be undone).
            if (!editing && page?.tiles?.any { it.key.startsWith("trip.") } == true) {
                IconButton(onClick = { confirmTripReset = true }) { Icon(Icons.Filled.Refresh, "Reset trip") }
            }
            IconButton(onClick = { if (isAuto) confirmCustomize = true else editing = !editing }) {
                Icon(if (editing) Icons.Filled.Check else Icons.Filled.Edit, if (editing) "Done" else "Edit layout")
            }
        }
        if (confirmTripReset) AlertDialog(
            onDismissRequest = { confirmTripReset = false },
            title = { Text("Reset trip?") },
            text = { Text("Trip distance, fuel used, time, climb, average economy and average speed start again from zero.") },
            confirmButton = { TextButton(onClick = { app.obd.resetTrip(); confirmTripReset = false }) { Text("Reset") } },
            dismissButton = { TextButton(onClick = { confirmTripReset = false }) { Text("Cancel") } },
        )
        if (page == null) return@Column
        if (confirmDeletePage) AlertDialog(
            onDismissRequest = { confirmDeletePage = false },
            title = { Text("Delete ${page.name}?") },
            text = { Text("The page and its gauges are removed. This can't be undone.") },
            confirmButton = { TextButton(onClick = {
                app.store.setPages(pages.filter { it.id != page.id }); pageIdx = 0; confirmDeletePage = false
            }) { Text("Delete", color = LocalGauge.current.alarm) } },
            dismissButton = { TextButton(onClick = { confirmDeletePage = false }) { Text("Cancel") } },
        )
        if (confirmLayoutReset) AlertDialog(
            onDismissRequest = { confirmLayoutReset = false },
            title = { Text("Reset to Auto?") },
            text = { Text("All of this car's pages and gauges are replaced by the Auto layout, which follows the sensors the car reports. This can't be undone.") },
            confirmButton = { TextButton(onClick = {
                app.store.resetDashToAuto(); pageIdx = 0; confirmLayoutReset = false
            }) { Text("Reset", color = LocalGauge.current.alarm) } },
            dismissButton = { TextButton(onClick = { confirmLayoutReset = false }) { Text("Cancel") } },
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(cols),
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(page.tiles, key = { _, t -> t.id }, span = { _, t -> GridItemSpan(if (t.wide) minOf(2, cols) else 1) }) { i, t ->
                val model = rememberModel(app, t, values, fmt)
                Box(Modifier.aspectRatio(if (t.wide) 2.1f else 1f)) {
                    if (model != null) GaugeTile(
                        model, t.style, Modifier.fillMaxSize(),
                        onClick = { if (editing) editTile = pageIdx to t },
                        onLongClick = { if (isAuto) confirmCustomize = true else editTile = pageIdx to t },
                    )
                    if (editing) {
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Edit, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary) }
                        TileEditBar(
                            canMoveBack = i > 0, canMoveOn = i < page.tiles.size - 1,
                            onMove = { dir -> app.store.setPages(moveTile(pages, pageIdx, t.id, dir)) },
                            onRemove = {
                                removed = Triple(page.id, i, t)
                                app.store.setPages(pages.mapIndexed { pi, p -> if (pi == pageIdx) p.copy(tiles = p.tiles.filter { it.id != t.id }) else p })
                            },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                        )
                    }
                }
            }
            if (editing || page.tiles.isEmpty()) item {
                Box(
                    Modifier.aspectRatio(1f).clip(RoundedCornerShape(22.dp))
                        .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp))
                        .clickable { editTile = pageIdx to null },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Add gauge", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                // Wraps onto a second line on narrow phones, where all four edit buttons don't fit.
                FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center) {
                    if (editing) {
                        removed?.takeIf { it.first == page.id }?.let { (id, idx, t) ->
                            TextButton(onClick = {
                                val cur = app.store.pages.value
                                app.store.setPages(cur.map { p ->
                                    if (p.id == id) p.copy(tiles = p.tiles.toMutableList().apply { add(idx.coerceAtMost(size), t) }) else p
                                })
                                removed = null
                            }) { Text("Undo remove") }
                        }
                        TextButton(onClick = { renamePage = pageIdx }) { Text("Rename page") }
                        if (pages.size > 1) TextButton(onClick = { confirmDeletePage = true }) { Text("Delete page", color = LocalGauge.current.alarm) }
                        TextButton(onClick = { confirmLayoutReset = true }) { Text("Reset to Auto") }
                    } else {
                        FilledTonalButton(onClick = onDriveMode) {
                            Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Dashboard mode")
                        }
                    }
                }
            }
        }
    }

    editTile?.let { (pi, tile) ->
        TileEditor(
            app = app, initial = tile,
            onDismiss = { editTile = null },
            onSave = { nt ->
                val p = pages[pi]
                val tiles = if (tile == null) p.tiles + nt else p.tiles.map { if (it.id == nt.id) nt else it }
                app.store.setPages(pages.mapIndexed { i, x -> if (i == pi) x.copy(tiles = tiles) else x })
                editTile = null
            },
            onDelete = if (tile == null) null else ({
                val p = pages[pi]
                app.store.setPages(pages.mapIndexed { i, x -> if (i == pi) x.copy(tiles = p.tiles.filter { it.id != tile.id }) else x })
                editTile = null
            }),
            onMove = if (tile == null) null else ({ dir -> app.store.setPages(moveTile(pages, pi, tile.id, dir)) }),
        )
    }
    renamePage?.let { pi ->
        var name by remember(pi) { mutableStateOf(pages[pi].name) }
        AlertDialog(
            onDismissRequest = { renamePage = null },
            title = { Text("Page name") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    app.store.setPages(pages.mapIndexed { i, x -> if (i == pi) x.copy(name = name.ifBlank { x.name }) else x })
                    renamePage = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renamePage = null }) { Text("Cancel") } },
        )
    }
}

// ------------------------------------------------------------------ tile editor

/**
 * Dialog for one tile: which sensor (searchable, with sensors the car doesn't report marked),
 * style (dial, bar, digital, graph), width, and warning/alarm thresholds entered in display units
 * and stored in canonical units.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TileEditor(
    app: RedlineApp,
    initial: Tile?,
    onDismiss: () -> Unit,
    onSave: (Tile) -> Unit,
    onDelete: (() -> Unit)?,
    onMove: ((Int) -> Unit)?,
) {
    val custom by app.store.customPids.collectAsState()
    val dbc by app.store.dbc.collectAsState()
    val settings by app.store.settings.collectAsState()
    val state by app.obd.state.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val supported = (state as? ConnState.Connected)?.info?.supportedPids
    var key by remember { mutableStateOf(initial?.key) }
    var style by remember { mutableStateOf(initial?.style ?: TileStyle.DIAL) }
    var wide by remember { mutableStateOf(initial?.wide ?: false) }
    val metric = key?.let { MetricCatalog.find(it, custom, dbc) }
    fun toDisplay(v: Double?) = if (v == null || metric == null) "" else String.format(Locale.US, "%.1f", fmt.convert(metric.quantity, v)).removeSuffix(".0")
    var warn by remember(metric?.key) { mutableStateOf(toDisplay(initial?.warn)) }
    var alarm by remember(metric?.key) { mutableStateOf(toDisplay(initial?.alarm)) }
    var query by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(initial == null) }

    // Thresholds are entered in display units and stored canonically.
    fun toCanonical(s: String): Double? {
        val m = metric ?: return null
        val d = s.replace(',', '.').toDoubleOrNull() ?: return null
        return fmt.toCanonical(m.quantity, d).takeUnless { it.isNaN() }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text(if (initial == null) "Add gauge" else "Edit gauge", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            if (picking || metric == null) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search sensors") }, singleLine = true)
                Spacer(Modifier.height(8.dp))
                val all = remember(custom, supported, dbc) {
                    MetricCatalog.all(custom, dbc).sortedBy { if (MetricCatalog.available(it, supported)) 0 else 1 }
                }
                val filtered = all.filter { query.isBlank() || it.name.contains(query, true) || it.short.contains(query, true) }
                LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
                    items(filtered, key = { it.key }) { m ->
                        val ok = MetricCatalog.available(m, supported)
                        Row(
                            Modifier.fillMaxWidth().clickable { key = m.key; picking = false; if (m.key.startsWith("trip.")) style = TileStyle.DIGITAL }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(m.name, color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    m.category + (if (!ok) " · not reported by this car" else ""),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(fmt.unit(m), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { picking = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(metric.name, style = MaterialTheme.typography.titleSmall)
                        Text(metric.category, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Change", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.height(16.dp))
                Text("Style", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Segmented(TileStyle.entries, style, { it.label }) { style = it }
                Spacer(Modifier.height(12.dp))
                Segmented(listOf(false, true), wide, { if (it) "Wide" else "Square" }) { wide = it }
                Spacer(Modifier.height(16.dp))
                Text("Highlight above (${fmt.unit(metric).ifEmpty { "value" }})", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(warn, { warn = it }, Modifier.weight(1f), label = { Text("Warning") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(alarm, { alarm = it }, Modifier.weight(1f), label = { Text("Alarm") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onDelete != null) TextButton(onClick = onDelete) { Text("Remove", color = LocalGauge.current.alarm) }
                    if (onMove != null) {
                        TextButton(onClick = { onMove(-1) }) { Text("Move earlier") }
                        TextButton(onClick = { onMove(1) }) { Text("Later") }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = {
                        onSave(Tile(initial?.id ?: Store.newId(), metric.key, style, wide, toCanonical(warn), toCanonical(alarm)))
                    }) { Text("Save") }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ dashboard (drive) mode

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

            dev.redline.obd.ui.components.AlertBanner(app, Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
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

/** Edit-mode controls along the bottom of a tile: move earlier, remove, move later. */
@Composable
private fun TileEditBar(
    canMoveBack: Boolean, canMoveOn: Boolean, onMove: (Int) -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier,
) {
    val bg = MaterialTheme.colorScheme.surfaceVariant
    Row(modifier.clip(RoundedCornerShape(50)).background(bg), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMove(-1) }, enabled = canMoveBack, modifier = Modifier.size(36.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Move earlier", Modifier.size(20.dp))
        }
        IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.Close, "Remove gauge", Modifier.size(18.dp), tint = LocalGauge.current.alarm)
        }
        IconButton(onClick = { onMove(1) }, enabled = canMoveOn, modifier = Modifier.size(36.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Move later", Modifier.size(20.dp))
        }
    }
}

private fun moveTile(pages: List<DashPage>, pi: Int, id: String, dir: Int): List<DashPage> {
    val p = pages[pi]
    val idx = p.tiles.indexOfFirst { it.id == id }
    if (idx < 0) return pages
    val to = (idx + dir).coerceIn(0, p.tiles.size - 1)
    val list = p.tiles.toMutableList().apply { add(to, removeAt(idx)) }
    return pages.mapIndexed { i, x -> if (i == pi) x.copy(tiles = list) else x }
}
