/*
 * Dashboard tab: the current car's gauges.
 *
 * Every vehicle has its own dashboard, and CarBar at the top (DashCars.kt) switches between them. While
 * it's the Auto layout it can't be edited: the pencil offers to customize it first, which makes an
 * editable copy for that vehicle.
 *
 * Tap the pencil to edit: tap a tile to change it, "+ Page" to add a page, tap the current page's chip
 * to rename it. Each tile also gets a bar with arrows to move it and an ✕ to remove it (with Undo).
 * Long-pressing a tile edits it without entering edit mode.
 *
 * The tile editor is in TileEditor.kt, and full-screen Dashboard mode in DashboardMode.kt.
 */
package dev.redline.obd.ui.screens

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import dev.redline.obd.RedlineApp
import dev.redline.obd.Store
import dev.redline.obd.core.data.DashPage
import dev.redline.obd.core.data.MetricCatalog
import dev.redline.obd.core.data.Tile
import dev.redline.obd.core.data.TileStyle
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.obd.Glossary
import dev.redline.obd.core.obd.Metric
import dev.redline.obd.ui.components.ConfirmDialog
import dev.redline.obd.ui.components.GaugeModel
import dev.redline.obd.ui.components.GaugeTile
import dev.redline.obd.ui.theme.LocalGauge

/**
 * Build the GaugeModel for one tile: metric, display range, current value and history in display
 * units, and the warn/alarm level. Null if the tile's metric no longer exists (e.g. a deleted
 * custom PID).
 */
@Composable
internal fun rememberModel(app: RedlineApp, tile: Tile, values: Map<String, Double>, fmt: UnitFormatter): GaugeModel? {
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
internal fun SubscribePages(app: RedlineApp, owner: String, pages: List<DashPage>) {
    val keys = remember(pages) { pages.flatMap { p -> p.tiles.map { it.key } }.toSet() }
    DisposableEffect(keys) {
        app.obd.subscribe(owner, keys)
        onDispose { app.obd.unsubscribe(owner) }
    }
}

/**
 * The tab: the car bar, the page tabs, and the current page's gauges in a grid (two columns, four in
 * landscape).
 *
 * Every change goes straight to Store.setPages, which gives us new [pages] back. Nothing here keeps a
 * second copy of the layout.
 */
@Composable
fun DashboardScreen(app: RedlineApp, onDriveMode: () -> Unit) {
    val pages by app.store.pages.collectAsState()
    val isAuto by app.store.dashIsAuto.collectAsState()
    var pageIdx by rememberSaveable { mutableIntStateOf(0) }
    if (pageIdx >= pages.size && pages.isNotEmpty()) pageIdx = 0
    val page = pages.getOrNull(pageIdx)

    var editing by rememberSaveable { mutableStateOf(false) }
    // Switching to a car that's on Auto ends editing.
    LaunchedEffect(isAuto) { if (isAuto) editing = false }
    // The last tile removed with ✕, so it can be put back.
    var removed by remember { mutableStateOf<RemovedTile?>(null) }
    LaunchedEffect(editing) { if (!editing) removed = null }

    // Which dialog is open. At most one is at a time.
    var dialog by remember { mutableStateOf<DashDialog?>(null) }

    // Only poll what's on the visible page; that's what makes the gauges fast.
    SubscribePages(app, "dash", listOfNotNull(page))

    Column(Modifier.fillMaxSize()) {
        CarBar(app, editing, onEdit = { if (isAuto) dialog = DashDialog.Customize else editing = !editing })
        PageTabs(
            pages, pageIdx, editing,
            onSelect = { if (editing && it == pageIdx) dialog = DashDialog.RenamePage else pageIdx = it },
            onAdd = {
                app.store.setPages(pages + DashPage(Store.newId(), "Page ${pages.size + 1}", emptyList()))
                pageIdx = pages.size
            },
            onResetTrip = { dialog = DashDialog.ResetTrip },
        )
        if (page != null) TileGrid(
            app, page, editing,
            onTap = { tile, metric -> dialog = if (editing) DashDialog.EditTile(tile) else metric?.let { DashDialog.Explain(it) } },
            onLongPress = { dialog = if (isAuto) DashDialog.Customize else DashDialog.EditTile(it) },
            onAdd = { dialog = DashDialog.EditTile(null) },
            onMove = { tile, by -> app.store.setPages(pages.editTiles(pageIdx) { it.move(tile.id, by) }) },
            onRemove = { tile ->
                removed = RemovedTile(page.id, page.tiles.indexOf(tile), tile)
                app.store.setPages(pages.editTiles(pageIdx) { tiles -> tiles.filter { it.id != tile.id } })
            },
        ) {
            if (!editing) FilledTonalButton(onClick = onDriveMode) {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Dashboard mode")
            } else {
                removed?.takeIf { it.pageId == page.id }?.let { r ->
                    TextButton(onClick = {
                        app.store.setPages(pages.editTiles(pageIdx) { it.toMutableList().apply { add(r.position.coerceIn(0, size), r.tile) } })
                        removed = null
                    }) { Text("Undo remove") }
                }
                TextButton(onClick = { dialog = DashDialog.RenamePage }) { Text("Rename page") }
                if (pages.size > 1) TextButton(onClick = { dialog = DashDialog.DeletePage }) { Text("Delete page", color = LocalGauge.current.alarm) }
            }
        }
    }

    val close = { dialog = null }
    when (val d = dialog) {
        null -> {}
        is DashDialog.Explain -> ExplainDialog(d.metric, close)
        is DashDialog.EditTile -> TileEditor(
            app, d.tile, onDismiss = close,
            onSave = { new ->
                app.store.setPages(pages.editTiles(pageIdx) { tiles -> if (d.tile == null) tiles + new else tiles.map { if (it.id == new.id) new else it } })
                close()
            },
            onDelete = d.tile?.let { old -> { app.store.setPages(pages.editTiles(pageIdx) { tiles -> tiles.filter { it.id != old.id } }); close() } },
            onMove = d.tile?.let { t -> { by -> app.store.setPages(pages.editTiles(pageIdx) { it.move(t.id, by) }) } },
        )
        DashDialog.RenamePage -> RenamePageDialog(page?.name ?: "", close) { name ->
            app.store.setPages(pages.mapIndexed { i, p -> if (i == pageIdx) p.copy(name = name.ifBlank { p.name }) else p })
            close()
        }
        DashDialog.DeletePage -> ConfirmDialog(
            "Delete ${page?.name}?", "The page and its gauges are removed. This can't be undone.", "Delete", danger = true, onDismiss = close,
        ) { app.store.setPages(pages.filter { it.id != page?.id }); pageIdx = 0; close() }
        DashDialog.ResetTrip -> ConfirmDialog(
            "Reset trip?", "Trip distance, fuel used, time, climb, average economy and average speed start again from zero.", "Reset", onDismiss = close,
        ) { app.obd.resetTrip(); close() }
        DashDialog.Customize -> ConfirmDialog(
            "Customize this dashboard?",
            "Auto picks the gauges from the sensors your car reports, each time you connect. Customizing keeps the current layout as this car's own, " +
                "so you can change it. It then stays as you leave it. You can go back to Auto from the ⋮ menu.",
            "Customize", onDismiss = close,
        ) { app.store.customizeDash(); editing = true; close() }
    }
}

/** The dialogs [DashboardScreen] can show. */
private sealed interface DashDialog {
    /** What a gauge means. */
    class Explain(val metric: Metric) : DashDialog
    /** Add a gauge (null) or change one. */
    class EditTile(val tile: Tile?) : DashDialog
    data object RenamePage : DashDialog
    data object DeletePage : DashDialog
    data object ResetTrip : DashDialog
    /** Offer to turn an Auto layout into an editable one. */
    data object Customize : DashDialog
}

private class RemovedTile(val pageId: String, val position: Int, val tile: Tile)

/** These pages, with the tiles of page [index] changed by [change]. */
private fun List<DashPage>.editTiles(index: Int, change: (List<Tile>) -> List<Tile>): List<DashPage> =
    mapIndexed { i, p -> if (i == index) p.copy(tiles = change(p.tiles)) else p }

/** These tiles, with the one called [id] moved [by] places. */
private fun List<Tile>.move(id: String, by: Int): List<Tile> {
    val from = indexOfFirst { it.id == id }
    if (from < 0) return this
    return toMutableList().apply { add((from + by).coerceIn(0, lastIndex), removeAt(from)) }
}

/** One chip per page. While editing there's also "+ Page"; pages with trip figures get a reset button. */
@Composable
private fun PageTabs(pages: List<DashPage>, current: Int, editing: Boolean, onSelect: (Int) -> Unit, onAdd: () -> Unit, onResetTrip: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(pages.size) { i -> FilterChip(selected = i == current, onClick = { onSelect(i) }, label = { Text(pages[i].name) }) }
            if (editing) item { FilterChip(false, onClick = onAdd, label = { Text("+ Page") }) }
        }
        val hasTrip = pages.getOrNull(current)?.tiles?.any { it.key.startsWith("trip.") } == true
        if (!editing && hasTrip) IconButton(onClick = onResetTrip) { Icon(Icons.Filled.Refresh, "Reset trip") }
    }
}

/** The gauges of one page, with [buttons] underneath. While editing, each gauge gets a bar to move or remove it. */
@Composable
private fun TileGrid(
    app: RedlineApp, page: DashPage, editing: Boolean,
    onTap: (Tile, Metric?) -> Unit, onLongPress: (Tile) -> Unit, onAdd: () -> Unit, onMove: (Tile, Int) -> Unit, onRemove: (Tile) -> Unit,
    buttons: @Composable () -> Unit,
) {
    val values by app.obd.values.collectAsState()
    val settings by app.store.settings.collectAsState()
    val fmt = remember(settings) { UnitFormatter(settings) }
    val cols = if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 4 else 2
    LazyVerticalGrid(
        columns = GridCells.Fixed(cols),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(page.tiles, key = { _, t -> t.id }, span = { _, t -> GridItemSpan(if (t.wide) minOf(2, cols) else 1) }) { i, t ->
            val model = rememberModel(app, t, values, fmt)
            Box(Modifier.aspectRatio(if (t.wide) 2.1f else 1f)) {
                if (model != null) GaugeTile(model, t.style, Modifier.fillMaxSize(), onClick = { onTap(t, model.metric) }, onLongClick = { onLongPress(t) })
                if (editing) {
                    PencilBadge(Modifier.align(Alignment.TopEnd).padding(8.dp))
                    TileEditBar(
                        canMoveBack = i > 0, canMoveOn = i < page.tiles.size - 1, onMove = { onMove(t, it) }, onRemove = { onRemove(t) },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                    )
                }
            }
        }
        if (editing || page.tiles.isEmpty()) item { AddTile(onAdd) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            // Wraps onto a second line on narrow phones, where all the edit buttons don't fit.
            FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center) { buttons() }
        }
    }
}

/** The empty "Add gauge" square at the end of a page. */
@Composable
private fun AddTile(onClick: () -> Unit) {
    Box(
        Modifier.aspectRatio(1f).clip(RoundedCornerShape(22.dp))
            .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(22.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Add gauge", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** The mark in a tile's corner that says tapping it now edits it. */
@Composable
private fun PencilBadge(modifier: Modifier) {
    Box(modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Edit, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

/** Tile labels are short, so a tap spells out the full name and what the number means. */
@Composable
private fun ExplainDialog(m: Metric, onClose: () -> Unit) {
    val text = Glossary.explain(m.key) ?: when {
        m.key.startsWith("custom.") -> "A custom PID you added under More › Custom PIDs."
        m.key.startsWith("can.") -> "A signal read from the car's CAN bus using your DBC file."
        else -> "A value reported by the car."
    }
    AlertDialog(onDismissRequest = onClose, title = { Text(m.name) }, text = { Text(text) }, confirmButton = { TextButton(onClick = onClose) { Text("Close") } })
}

/** Asks for a page's new name. */
@Composable
private fun RenamePageDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Page name") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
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
