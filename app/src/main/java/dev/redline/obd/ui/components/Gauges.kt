/*
 * Gauge drawing, all done with Compose Canvas (no images), so gauges scale to any size and theme.
 *   - GaugeTile picks the style for a dashboard tile: DialGauge, BarGauge, DigitalGauge or GraphGauge.
 *   - Sparkline and LineChart draw history; LineChart supports several series and a cursor.
 *   - niceTicks/tickLabel choose round axis labels (0, 25, 50... rather than 0, 23.7, 47.4...).
 * Colours come from LocalGauge (theme/Theme.kt): accent normally, amber over the warning
 * threshold, red over the alarm threshold.
 */
package dev.redline.obd.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.redline.obd.core.data.History
import dev.redline.obd.core.data.TileStyle
import dev.redline.obd.core.data.UnitFormatter
import dev.redline.obd.core.obd.Metric
import dev.redline.obd.ui.theme.GaugeColors
import dev.redline.obd.ui.theme.LocalGauge
import dev.redline.obd.ui.theme.Numeric
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Gauge state resolved to display units, shared by all gauge styles. */
class GaugeModel(
    val metric: Metric,
    val label: String,
    val text: String,
    val unit: String,
    val value: Double?,        // display units
    val min: Double,
    val max: Double,
    val warn: Double?,         // display units
    val alarm: Double?,
    val history: Pair<LongArray, FloatArray>?, // display units
) {
    val level: Int get() {
        val v = value ?: return 0
        return when {
            alarm != null && v >= alarm -> 2
            warn != null && v >= warn -> 1
            else -> 0
        }
    }

    companion object {
        fun build(
            metric: Metric, canonical: Double?, fmt: UnitFormatter,
            warnCanonical: Double?, alarmCanonical: Double?, history: History?, windowMs: Long = 60_000,
        ): GaugeModel {
            val (lo, hi) = fmt.range(metric)
            val hist = history?.snapshot(System.currentTimeMillis() - windowMs)?.let { (t, v) ->
                t to FloatArray(v.size) { fmt.convert(metric.quantity, v[it].toDouble()).toFloat() }
            }
            return GaugeModel(
                metric = metric, label = metric.short, text = fmt.format(metric, canonical), unit = fmt.unit(metric),
                value = fmt.display(metric, canonical), min = lo, max = hi,
                warn = warnCanonical?.let { fmt.convert(metric.quantity, it) },
                alarm = alarmCanonical?.let { fmt.convert(metric.quantity, it) },
                history = hist,
            )
        }
    }
}

private fun GaugeColors.levelColor(level: Int) = when (level) { 2 -> alarm; 1 -> warn; else -> accent }

/** One dashboard tile: the card, with the gauge for its [style] inside. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GaugeTile(
    model: GaugeModel,
    style: TileStyle,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val c = LocalGauge.current
    val border = when (model.level) { 2 -> c.alarm.copy(alpha = 0.55f); 1 -> c.warn.copy(alpha = 0.4f); else -> c.tileBorder }
    Box(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(c.tile)
            .border(1.dp, border, RoundedCornerShape(22.dp))
            .then(
                if (onClick != null || onLongClick != null) Modifier.combinedClickable(onClick = { onClick?.invoke() }, onLongClick = onLongClick)
                else Modifier,
            )
            .padding(12.dp),
    ) {
        when (style) {
            TileStyle.DIAL -> DialGauge(model, Modifier.fillMaxSize())
            TileStyle.BAR -> BarGauge(model, Modifier.fillMaxSize())
            TileStyle.DIGITAL -> DigitalGauge(model, Modifier.fillMaxSize())
            TileStyle.GRAPH -> GraphGauge(model, Modifier.fillMaxSize())
        }
    }
}

// ------------------------------------------------------------------ dial

private const val START = 135f
private const val SWEEP = 270f

/** A round gauge with a needle. The coloured parts of the ring show where the warning and alarm start. */
@Composable
fun DialGauge(m: GaugeModel, modifier: Modifier = Modifier) {
    val c = LocalGauge.current
    val frac = m.value?.let { ((it - m.min) / (m.max - m.min)).toFloat().coerceIn(0f, 1f) } ?: 0f
    val anim by animateFloatAsState(frac, tween(180), label = "dial")
    val measurer = rememberTextMeasurer()
    val ticks = remember(m.min, m.max) { niceTicks(m.min, m.max, 5) }
    val col = c.levelColor(m.level)

    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val side = min(maxWidth.value, maxHeight.value)
        Canvas(Modifier.fillMaxSize()) {
            val d = min(size.width, size.height)
            val stroke = d * 0.055f
            val labels = d > 140
            // Labels sit outside the arc so they never collide with the readout.
            val inset = stroke / 2 + d * (if (labels) 0.11f else 0.04f)
            val topLeft = Offset((size.width - d) / 2 + inset, (size.height - d) / 2 + inset)
            val arcSize = Size(d - inset * 2, d - inset * 2)
            val center = Offset(size.width / 2, size.height / 2)
            val radius = arcSize.width / 2

            drawArc(c.track, START, SWEEP, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            // Threshold zones as a thin band just inside the arc
            listOfNotNull(m.warn?.let { it to c.warn }, m.alarm?.let { it to c.alarm }).forEach { (th, zc) ->
                val f = ((th - m.min) / (m.max - m.min)).toFloat().coerceIn(0f, 1f)
                val r = radius - stroke * 0.95f
                drawArc(
                    zc.copy(alpha = 0.75f), START + SWEEP * f, SWEEP * (1 - f), false,
                    Offset(center.x - r, center.y - r), Size(r * 2, r * 2), style = Stroke(stroke * 0.22f),
                )
            }
            if (m.value != null) {
                drawArc(
                    Brush.sweepGradient(listOf(col.copy(alpha = 0.55f), col), center),
                    START, SWEEP * anim, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
                )
                val a = Math.toRadians((START + SWEEP * anim).toDouble())
                drawCircle(Color.White, stroke * 0.32f, Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat()))
            }
            val labelStyle = TextStyle(color = c.muted, fontSize = (d.toDp().value / 24f).coerceIn(9f, 14f).sp, fontFeatureSettings = "tnum")
            for (t in ticks) {
                val f = ((t - m.min) / (m.max - m.min)).toFloat()
                if (f < -0.001f || f > 1.001f) continue
                val a = Math.toRadians((START + SWEEP * f).toDouble())
                val r1 = radius - stroke * 1.35f
                val r2 = radius - stroke * 1.9f
                drawLine(
                    c.tick, Offset(center.x + r1 * cos(a).toFloat(), center.y + r1 * sin(a).toFloat()),
                    Offset(center.x + r2 * cos(a).toFloat(), center.y + r2 * sin(a).toFloat()), strokeWidth = 2f, cap = StrokeCap.Round,
                )
                if (!labels) continue
                val layout = measurer.measure(tickLabel(t, m.max - m.min), labelStyle)
                val lr = radius + stroke * 0.7f + maxOf(layout.size.width, layout.size.height) * 0.55f
                drawText(
                    layout,
                    topLeft = Offset(
                        center.x + lr * cos(a).toFloat() - layout.size.width / 2f,
                        center.y + lr * sin(a).toFloat() - layout.size.height / 2f,
                    ),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                m.text, style = Numeric, fontSize = (side * 0.18f).coerceIn(16f, 72f).sp,
                color = if (m.level > 0) col else c.text, maxLines = 1,
            )
            if (m.unit.isNotEmpty()) Text(m.unit, fontSize = (side * 0.075f).coerceIn(10f, 20f).sp, color = c.muted, maxLines = 1)
        }
        Text(
            m.label.uppercase(Locale.getDefault()), Modifier.align(Alignment.BottomCenter).padding(bottom = (side * 0.04f).dp),
            fontSize = (side * 0.065f).coerceIn(9f, 16f).sp, color = c.muted, fontWeight = FontWeight.Medium,
            letterSpacing = 1.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}


// ------------------------------------------------------------------ bar

/** A number over a horizontal bar. */
@Composable
fun BarGauge(m: GaugeModel, modifier: Modifier = Modifier) {
    val c = LocalGauge.current
    val frac = m.value?.let { ((it - m.min) / (m.max - m.min)).toFloat().coerceIn(0f, 1f) } ?: 0f
    val anim by animateFloatAsState(frac, tween(180), label = "bar")
    val col = c.levelColor(m.level)
    BoxWithConstraints(modifier) {
        val h = maxHeight.value
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            TileLabel(m.label)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(m.text, style = Numeric, fontSize = (h * 0.3f).coerceIn(18f, 64f).sp, color = if (m.level > 0) col else c.text, maxLines = 1)
                if (m.unit.isNotEmpty()) Text(" ${m.unit}", fontSize = (h * 0.11f).coerceIn(11f, 20f).sp, color = c.muted, modifier = Modifier.padding(bottom = (h * 0.04f).dp))
            }
            Column {
                Canvas(Modifier.fillMaxWidth().height((h * 0.09f).coerceIn(6f, 16f).dp)) {
                    val r = size.height / 2
                    drawRoundRect(c.track, cornerRadius = CornerRadius(r, r))
                    listOfNotNull(m.warn?.let { it to c.warn }, m.alarm?.let { it to c.alarm }).forEach { (th, zc) ->
                        val x = size.width * ((th - m.min) / (m.max - m.min)).toFloat().coerceIn(0f, 1f)
                        drawLine(zc, Offset(x, -2f), Offset(x, size.height + 2f), strokeWidth = 3f)
                    }
                    if (m.value != null) drawRoundRect(
                        col, size = Size(max(size.height, size.width * anim), size.height),
                        cornerRadius = CornerRadius(r, r),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(tickLabel(m.min, m.max - m.min), fontSize = 10.sp, color = c.muted, style = Numeric)
                    Text(tickLabel(m.max, m.max - m.min), fontSize = 10.sp, color = c.muted, style = Numeric)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ digital

/** A large number with a small graph of the last minute. */
@Composable
fun DigitalGauge(m: GaugeModel, modifier: Modifier = Modifier) {
    val c = LocalGauge.current
    val col = c.levelColor(m.level)
    BoxWithConstraints(modifier) {
        val h = maxHeight.value
        val w = maxWidth.value
        m.history?.let { (t, v) ->
            val varies = v.size > 2 && (v.max() - v.min()) > (m.max - m.min) * 0.01
            if (varies) Sparkline(t, v, c.accent.copy(alpha = 0.22f), Modifier.align(Alignment.BottomCenter).fillMaxWidth().height((h * 0.42f).dp), fill = true)
        }
        Column(Modifier.fillMaxSize()) {
            TileLabel(m.label)
            Spacer(Modifier.weight(1f))
            Text(
                m.text, style = Numeric, fontSize = min(h * 0.36f, w * 0.26f).coerceIn(18f, 88f).sp,
                color = if (m.level > 0) col else c.text, maxLines = 1,
            )
            if (m.unit.isNotEmpty()) Text(m.unit, fontSize = (h * 0.1f).coerceIn(11f, 20f).sp, color = c.muted, maxLines = 1)
            Spacer(Modifier.weight(0.6f))
        }
    }
}

// ------------------------------------------------------------------ graph

/** A graph of the last minute with the current number. */
@Composable
fun GraphGauge(m: GaugeModel, modifier: Modifier = Modifier) {
    val c = LocalGauge.current
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            TileLabel(m.label, Modifier.weight(1f))
            Text(m.text, style = Numeric, fontSize = 22.sp, color = if (m.level > 0) c.levelColor(m.level) else c.text)
            if (m.unit.isNotEmpty()) Text(" ${m.unit}", fontSize = 12.sp, color = c.muted, modifier = Modifier.padding(bottom = 3.dp))
        }
        Spacer(Modifier.height(6.dp))
        val (t, v) = m.history ?: (LongArray(0) to FloatArray(0))
        LineChart(
            series = listOf(ChartSeries(t, v, c.accent)),
            modifier = Modifier.fillMaxWidth().weight(1f),
            windowMs = 60_000,
            fixedMin = null, fixedMax = null,
            thresholds = listOfNotNull(m.warn?.let { it.toFloat() to c.warn }, m.alarm?.let { it.toFloat() to c.alarm }),
        )
    }
}

/** A tile's name. Up to two lines, so it can be plain words and not an abbreviation. */
@Composable
fun TileLabel(text: String, modifier: Modifier = Modifier) {
    val c = LocalGauge.current
    Text(
        text.uppercase(Locale.getDefault()), modifier, fontSize = 11.sp, color = c.muted,
        fontWeight = FontWeight.Medium, letterSpacing = 1.sp, lineHeight = 13.sp,
        // Two lines, so a label can be written out in words ("Intake air temp") instead of abbreviated.
        maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

// ------------------------------------------------------------------ charts

/** One line on a chart: times in ms, values in display units, colour and name. */
class ChartSeries(val t: LongArray, val v: FloatArray, val color: Color, val label: String = "")

/** A small line graph without axes, scaled to its own lowest and highest value. */
@Composable
fun Sparkline(t: LongArray, v: FloatArray, color: Color, modifier: Modifier = Modifier, fill: Boolean = false) {
    Canvas(modifier) {
        if (v.size < 2) return@Canvas
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for (x in v) { lo = min(lo, x); hi = max(hi, x) }
        if (hi - lo < 1e-6f) { hi += 1f; lo -= 1f }
        val t0 = t.first(); val span = max(1L, t.last() - t0).toFloat()
        val p = Path()
        for (i in v.indices) {
            val x = (t[i] - t0) / span * size.width
            val y = size.height - (v[i] - lo) / (hi - lo) * size.height * 0.9f - size.height * 0.05f
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        if (fill) {
            val f = Path().apply { addPath(p); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
            drawPath(f, Brush.verticalGradient(listOf(color, Color.Transparent)))
        } else drawPath(p, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * Multi-series line chart. Each series is scaled to its own range when [normalize] is true
 * (the session viewer), or shares an auto range otherwise.
 */
@Composable
fun LineChart(
    series: List<ChartSeries>,
    modifier: Modifier = Modifier,
    windowMs: Long? = null,
    fixedMin: Float? = null,
    fixedMax: Float? = null,
    normalize: Boolean = false,
    cursorFraction: Float? = null,
    thresholds: List<Pair<Float, Color>> = emptyList(),
) {
    val c = LocalGauge.current
    val measurer = rememberTextMeasurer()
    Canvas(modifier) {
        val grid = c.track
        for (i in 0..3) {
            val y = size.height * i / 3f
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        val all = series.filter { it.v.isNotEmpty() }
        if (all.isEmpty()) return@Canvas
        val tEnd = all.maxOf { it.t.last() }
        val tStart = if (windowMs != null) tEnd - windowMs else all.minOf { it.t.first() }
        val span = max(1L, tEnd - tStart).toFloat()

        fun range(s: List<ChartSeries>): Pair<Float, Float> {
            var lo = fixedMin ?: Float.MAX_VALUE; var hi = fixedMax ?: -Float.MAX_VALUE
            if (fixedMin == null || fixedMax == null) for (x in s) for (y in x.v) { if (fixedMin == null) lo = min(lo, y); if (fixedMax == null) hi = max(hi, y) }
            if (hi - lo < 1e-6f) { hi += 1f; lo -= 1f }
            val pad = (hi - lo) * 0.08f
            return (if (fixedMin == null) lo - pad else lo) to (if (fixedMax == null) hi + pad else hi)
        }
        val shared = range(all)
        for (th in thresholds) {
            val (lo, hi) = shared
            if (th.first in lo..hi) {
                val y = size.height - (th.first - lo) / (hi - lo) * size.height
                drawLine(th.second.copy(alpha = 0.6f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            }
        }
        for (s in all) {
            val (lo, hi) = if (normalize) range(listOf(s)) else shared
            val p = Path()
            var started = false
            // Decimate to ~2 points per pixel for long sessions
            val step = max(1, s.v.size / (size.width.toInt() * 2).coerceAtLeast(1))
            var i = 0
            while (i < s.v.size) {
                val x = (s.t[i] - tStart) / span * size.width
                if (x >= -2f) {
                    val y = size.height - (s.v[i] - lo) / (hi - lo) * size.height
                    if (!started) { p.moveTo(x, y); started = true } else p.lineTo(x, y)
                }
                i += step
            }
            drawPath(p, s.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (!normalize && size.height > 80) {
            val (lo, hi) = shared
            val st = TextStyle(color = c.muted, fontSize = 10.sp, fontFeatureSettings = "tnum")
            drawText(measurer.measure(tickLabel(hi.toDouble(), (hi - lo).toDouble()), st), topLeft = Offset(4f, 2f))
            val l = measurer.measure(tickLabel(lo.toDouble(), (hi - lo).toDouble()), st)
            drawText(l, topLeft = Offset(4f, size.height - l.size.height - 2f))
        }
        cursorFraction?.let { f ->
            val x = f * size.width
            drawLine(c.text.copy(alpha = 0.6f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5f)
        }
    }
}

// ------------------------------------------------------------------ helpers

/** About [target] round numbers between [lo] and [hi], for axis marks. */
fun niceTicks(lo: Double, hi: Double, target: Int): List<Double> {
    val span = hi - lo
    if (span <= 0) return listOf(lo)
    val raw = span / target
    val mag = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * mag }.first { it >= raw }
    val start = kotlin.math.ceil(lo / step) * step
    val out = mutableListOf<Double>()
    var v = start
    while (v <= hi + step * 1e-6) { out += v; v += step }
    return out
}

/** [v] as short as it can be on an axis covering [span]: "3k", "2.5", "80". */
fun tickLabel(v: Double, span: Double): String = when {
    abs(v) >= 1000 && span >= 2000 -> String.format(Locale.US, "%.0fk", v / 1000).let { if (v % 1000 != 0.0) String.format(Locale.US, "%.1fk", v / 1000) else it }
    span < 5 -> String.format(Locale.US, "%.1f", v)
    else -> String.format(Locale.US, "%.0f", v)
}
