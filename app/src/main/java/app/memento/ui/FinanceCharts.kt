package app.memento.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Series colours of the portfolio's charts: distinct hues readable on the light and the dark theme alike
 * (each at least 3:1 against #FFF8F8 and #130D0E), the same order on every platform.
 */
val FinancePalette = listOf(
    Color(0xFF4C7BD9), Color(0xFF2E9E78), Color(0xFFE0882A), Color(0xFF9A6AD6), Color(0xFFD9506A),
    Color(0xFF2A9DB8), Color(0xFFB8932A), Color(0xFF6C8A2E), Color(0xFFC0619E), Color(0xFF7D7F8C),
)
val GainColor = Color(0xFF2E9E6A)
val LossColor = Color(0xFFD9475A)

fun financeColor(i: Int) = FinancePalette[i % FinancePalette.size]

/**
 * A donut of [values] (only positive ones are drawn). Tapping a slice selects it ([onSelect] with its index, or null
 * outside); the selected slice stands out, the others fade. [centerContent] draws inside the hole.
 */
@Composable
fun DonutChart(
    values: List<Double>,
    colors: List<Color>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    centerContent: @Composable () -> Unit = {},
) {
    val total = values.filter { it > 0 }.sum()
    val currentValues by rememberUpdatedState(values)
    val select by rememberUpdatedState(onSelect)
    Box(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.matchParentSize().pointerInput(Unit) {
                detectTapGestures { p ->
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = min(size.width, size.height) / 2f
                    val d = hypot(p.x - c.x, p.y - c.y)
                    if (d < r * 0.52f || d > r) { select(null); return@detectTapGestures }
                    // 0° at the top, clockwise, as drawn
                    var a = Math.toDegrees(atan2((p.y - c.y).toDouble(), (p.x - c.x).toDouble())) + 90
                    if (a < 0) a += 360
                    val sum = currentValues.filter { it > 0 }.sum()
                    var acc = 0.0
                    currentValues.forEachIndexed { i, v ->
                        if (v <= 0) return@forEachIndexed
                        acc += v / sum * 360
                        if (a <= acc) { select(i); return@detectTapGestures }
                    }
                    select(null)
                }
            },
        ) {
            if (total <= 0) return@Canvas
            val outer = min(size.width, size.height) / 2f
            val thick = outer * 0.30f
            val gap = if (values.count { it > 0 } > 1) 1.6f else 0f
            var start = -90f
            values.forEachIndexed { i, v ->
                if (v <= 0) return@forEachIndexed
                val sweep = (v / total * 360).toFloat()
                val on = selected == null || selected == i
                val grow = if (selected == i) outer * 0.05f else 0f
                val r = outer - thick / 2f - outer * 0.05f + grow
                drawArc(
                    colors[i % colors.size].copy(alpha = if (on) 1f else 0.28f),
                    start + gap / 2, max(0.1f, sweep - gap), useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r), size = Size(r * 2, r * 2),
                    style = Stroke(width = thick + if (selected == i) outer * 0.04f else 0f),
                )
                start += sweep
            }
        }
        centerContent()
    }
}

/** "Nice" axis steps (1, 2, 2.5, 5 × 10^n) covering [lo, hi] with about [count] ticks. */
fun niceTicks(lo: Double, hi: Double, count: Int = 4): List<Double> {
    if (!(hi > lo)) return listOf(lo)
    val raw = (hi - lo) / count
    val mag = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * mag }.first { it >= raw }
    val first = ceil(lo / step) * step
    return generateSequence(first) { it + step }.takeWhile { it <= hi + step * 1e-9 }.toList()
}

/** One line of a [LineChart]. */
data class ChartSeries(val label: String, val color: Color, val points: List<Double>, val emphasized: Boolean = false)

/**
 * The projection's chart: [x] (years from today, proportionally placed) against every series; the emphasized one (the
 * total) is thicker and filled. Touching the chart picks the nearest year ([onPick]); [picked] draws its guide.
 */
@Composable
fun LineChart(
    x: List<Double>,
    series: List<ChartSeries>,
    picked: Int?,
    onPick: (Int?) -> Unit,
    xLabel: (Double) -> String,
    yLabel: (Double) -> String,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val currentX by rememberUpdatedState(x)
    val pickNow by rememberUpdatedState(onPick)
    val axisStyle = TextStyle(fontSize = 11.sp, color = axisColor)
    val leftPad = 52.dp
    Canvas(
        modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val left = leftPad.toPx()
                fun pick(px: Float) {
                    val xs = currentX
                    if (xs.isEmpty()) return
                    val w = size.width - left - 8.dp.toPx()
                    val v = (px - left) / w * xs.last()
                    pickNow(xs.indices.minBy { abs(xs[it] - v) })
                }
                pick(down.position.x)
                trackHorizontal(down.id, viewConfiguration.touchSlop) { pick(it) }
            }
        },
    ) {
        if (x.isEmpty() || series.isEmpty()) return@Canvas
        val all = series.flatMap { it.points }
        val lo = min(0.0, all.min()); val hi = max(all.max(), lo + 1)
        val ticks = niceTicks(lo, hi)
        val yLo = min(lo, ticks.first()); val yHi = max(hi, ticks.last())
        val left = leftPad.toPx(); val right = size.width - 8.dp.toPx()
        val top = 8.dp.toPx(); val bottom = size.height - 22.dp.toPx()
        fun px(v: Double) = (left + (v / x.last()) * (right - left)).toFloat()
        fun py(v: Double) = (bottom - (v - yLo) / (yHi - yLo) * (bottom - top)).toFloat()
        for (t in ticks) {
            drawLine(grid, Offset(left, py(t)), Offset(right, py(t)), strokeWidth = 1f)
            label(measurer, yLabel(t), Offset(left - 6.dp.toPx(), py(t)), axisStyle, alignEnd = true)
        }
        // On a narrow screen (the folded cover) the first years crowd: only today, +5, +10 and +20 then.
        val roomy = x.size < 2 || px(x[1]) - px(x[0]) >= 28.dp.toPx()
        for (v in x) if (roomy || v % 5.0 == 0.0) label(measurer, xLabel(v), Offset(px(v), bottom + 4.dp.toPx()), axisStyle, center = true)
        for (s in series.sortedBy { it.emphasized }) {
            val path = Path()
            s.points.forEachIndexed { i, v -> if (i == 0) path.moveTo(px(x[i]), py(v)) else path.lineTo(px(x[i]), py(v)) }
            if (s.emphasized) {
                val fill = Path().apply { addPath(path); lineTo(px(x.last()), bottom); lineTo(px(x.first()), bottom); close() }
                drawPath(fill, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.22f), s.color.copy(alpha = 0f)), top, bottom))
            }
            drawPath(path, s.color, style = Stroke(width = (if (s.emphasized) 3.dp else 1.6.dp).toPx(), cap = StrokeCap.Round))
        }
        if (picked != null && picked in x.indices) {
            val gx = px(x[picked])
            drawLine(axisColor, Offset(gx, top), Offset(gx, bottom), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            for (s in series) drawCircle(s.color, radius = (if (s.emphasized) 5.dp else 3.5.dp).toPx(), center = Offset(gx, py(s.points[picked])))
        }
    }
}

/**
 * After [awaitFirstDown]: follows a horizontal drag, giving each x to [onMove] and consuming the moves so the page does
 * not scroll; a mostly vertical drag is left to the page.
 */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.trackHorizontal(
    id: androidx.compose.ui.input.pointer.PointerId,
    slop: Float,
    onMove: (Float) -> Unit,
) {
    var dx = 0f; var dy = 0f
    var dragging = false
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == id } ?: return
        if (!change.pressed) return
        val d = change.positionChange()
        if (!dragging) {
            dx += d.x; dy += d.y
            if (abs(dy) > slop && abs(dy) > abs(dx)) return
            if (abs(dx) > slop) dragging = true
        }
        if (dragging) {
            change.consume()
            onMove(change.position.x)
        }
    }
}

private fun DrawScope.label(m: TextMeasurer, text: String, at: Offset, style: TextStyle, alignEnd: Boolean = false, center: Boolean = false) {
    val r = m.measure(text, style)
    val x = when {
        alignEnd -> at.x - r.size.width
        center -> (at.x - r.size.width / 2f).coerceIn(0f, size.width - r.size.width)
        else -> at.x
    }
    val y = if (center) at.y else at.y - r.size.height / 2f
    drawText(r, topLeft = Offset(x, y))
}

/**
 * The stock-market history: [values] evenly spaced (trading slots), the window [lo]..[hi] shown, coloured by its
 * trend. One finger scrubs ([onPick] with the index, kept after release), two fingers zoom and pan the window
 * ([onWindow]); a vertical drag scrolls the page.
 */
@Composable
fun HistoryChart(
    values: List<Double>,
    lo: Int,
    hi: Int,
    color: Color,
    picked: Int?,
    onPick: (Int?) -> Unit,
    onWindow: (Int, Int) -> Unit,
    yLabel: ((Double) -> String)?,
    xLabel: (Int) -> String,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val axisStyle = TextStyle(fontSize = 11.sp, color = axisColor)
    val window by rememberUpdatedState(lo to hi)
    val pickNow by rememberUpdatedState(onPick)
    val windowNow by rememberUpdatedState(onWindow)
    val n = values.size
    val rightPad = if (yLabel != null) 56.dp else 8.dp
    val slop = LocalViewConfiguration.current.touchSlop
    Canvas(
        modifier.pointerInput(n, rightPad) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val right = rightPad.toPx()
                fun indexAt(px: Float): Int {
                    val (a, b) = window
                    val f = ((px / (size.width - right)).coerceIn(0f, 1f))
                    return (a + f * (b - a)).roundToInt().coerceIn(a, b)
                }
                pickNow(indexAt(down.position.x))
                var dx = 0f; var dy = 0f
                var mode = 0 // 0 undecided, 1 scrub, 2 zoom
                var fa = window.first.toFloat(); var fb = window.second.toFloat()
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        mode = 2
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        val c = event.calculateCentroid()
                        val w = size.width - right
                        val span = fb - fa
                        val anchor = fa + (c.x / w).coerceIn(0f, 1f) * span
                        val newSpan = (span / zoom).coerceIn(min(4f, (n - 1).toFloat()), (n - 1).toFloat())
                        var na = anchor - (anchor - fa) * newSpan / span - pan.x / w * newSpan
                        na = na.coerceIn(0f, (n - 1) - newSpan)
                        fa = na; fb = na + newSpan
                        windowNow(fa.roundToInt(), fb.roundToInt())
                        pickNow(null)
                        event.changes.forEach { it.consume() }
                        continue
                    }
                    val change = pressed.first()
                    val d = change.positionChange()
                    if (mode == 0) {
                        dx += d.x; dy += d.y
                        if (abs(dy) > slop && abs(dy) > abs(dx)) break
                        if (abs(dx) > slop) mode = 1
                    }
                    if (mode == 1) {
                        change.consume()
                        pickNow(indexAt(change.position.x))
                    }
                }
            }
        },
    ) {
        if (n < 2 || hi <= lo) return@Canvas
        val shown = values.subList(lo, hi + 1)
        var yMin = shown.min(); var yMax = shown.max()
        val padY = max((yMax - yMin) * 0.08, max(abs(yMax) * 0.002, 1.0))
        yMin -= padY; yMax += padY
        val right = size.width - rightPad.toPx()
        val top = 6.dp.toPx(); val bottom = size.height - 22.dp.toPx()
        fun px(i: Int) = (i - lo).toFloat() / (hi - lo) * right
        fun py(v: Double) = (bottom - (v - yMin) / (yMax - yMin) * (bottom - top)).toFloat()
        if (yLabel != null) {
            for (t in niceTicks(yMin, yMax, 4)) {
                drawLine(grid, Offset(0f, py(t)), Offset(right, py(t)), strokeWidth = 1f)
                label(measurer, yLabel(t), Offset(right + 6.dp.toPx(), py(t)), axisStyle)
            }
        }
        val labels = 4
        for (k in 0..labels) {
            val i = lo + ((hi - lo) * k / labels.toFloat()).roundToInt()
            label(measurer, xLabel(i), Offset(px(i), bottom + 4.dp.toPx()), axisStyle, center = true)
        }
        val path = Path()
        for (i in lo..hi) if (i == lo) path.moveTo(px(i), py(values[i])) else path.lineTo(px(i), py(values[i]))
        val fill = Path().apply { addPath(path); lineTo(px(hi), bottom); lineTo(px(lo), bottom); close() }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.30f), color.copy(alpha = 0f)), top, bottom))
        drawPath(path, color, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round))
        if (picked != null && picked in lo..hi) {
            val gx = px(picked)
            drawLine(axisColor, Offset(gx, top), Offset(gx, bottom), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            drawCircle(color, radius = 5.dp.toPx(), center = Offset(gx, py(values[picked])))
            drawCircle(Color.White, radius = 2.dp.toPx(), center = Offset(gx, py(values[picked])))
        }
    }
}

/** A legend row's colour dot and label, as the donut and line charts use. */
@Composable
fun LegendDot(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) { drawCircle(color, radius = size.minDimension / 2f) }
}
