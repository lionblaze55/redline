/*
 * The GPS route of a recorded drive on an OpenStreetMap map (osmdroid), coloured by a sensor
 * value. Requires the OSM attribution shown on the map; tiles are fetched from the OSM tile
 * servers under their usage policy.
 */
package dev.redline.obd.ui.components

import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay

/**
 * A drive's route on OpenStreetMap, coloured by a sensor value (low → high). Uses osmdroid
 * (Apache 2.0); tiles © OpenStreetMap contributors, shown in the map corner as their licence requires.
 */
@Composable
fun RouteMap(
    points: List<Pair<Double, Double>>,
    intensities: List<Float>?, // 0..1 per point, null = single colour
    dark: Boolean,
    colors: Triple<Color, Color, Color>,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val map = remember {
        Configuration.getInstance().userAgentValue = ctx.packageName
        Configuration.getInstance().osmdroidBasePath = ctx.cacheDir.resolve("osmdroid")
        Configuration.getInstance().osmdroidTileCache = ctx.cacheDir.resolve("osmdroid/tiles")
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            overlays.add(CopyrightOverlay(ctx))
        }
    }
    DisposableEffect(Unit) { onDispose { map.onDetach() } }
    AndroidView({ map }, modifier) { mv ->
        mv.overlayManager.tilesOverlay.setColorFilter(if (dark) TilesOverlay.INVERT_COLORS else null)
        mv.overlays.removeAll { it is Polyline }
        if (points.size < 2) return@AndroidView
        val geo = points.map { GeoPoint(it.first, it.second) }
        // Split into ~150 coloured segments
        val step = maxOf(1, geo.size / 150)
        var i = 0
        while (i < geo.size - 1) {
            val j = minOf(geo.size - 1, i + step)
            val line = Polyline(mv)
            line.setPoints(geo.subList(i, j + 1))
            val f = intensities?.getOrNull(i) ?: 0f
            val c = if (intensities == null) colors.first else lerp3(colors, f)
            line.outlinePaint.color = c.toArgb()
            line.outlinePaint.strokeWidth = 9f
            line.outlinePaint.strokeCap = Paint.Cap.ROUND
            mv.overlays.add(0, line)
            i = j
        }
        val box = BoundingBox.fromGeoPoints(geo).increaseByScale(1.25f)
        mv.addOnFirstLayoutListener { _, _, _, _, _ -> mv.zoomToBoundingBox(box, false) }
        if (mv.width > 0) mv.zoomToBoundingBox(box, false)
        mv.invalidate()
    }
}

private fun lerp3(c: Triple<Color, Color, Color>, f: Float): Color {
    val t = f.coerceIn(0f, 1f)
    return if (t < 0.5f) androidx.compose.ui.graphics.lerp(c.first, c.second, t * 2)
    else androidx.compose.ui.graphics.lerp(c.second, c.third, (t - 0.5f) * 2)
}
