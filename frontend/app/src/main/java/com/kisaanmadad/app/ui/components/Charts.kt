package com.kisaanmadad.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kisaanmadad.app.ui.theme.*
import kotlin.math.roundToInt

/** Smooth sparkline with optional gradient fill. */
@Composable
fun Sparkline(values: List<Float>, color: Color, modifier: Modifier = Modifier, fill: Boolean = true, strokeWidth: Dp = 2.dp) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val min = values.min()
        val max = values.max()
        val span = (max - min).takeIf { it > 0f } ?: 1f
        val stepX = size.width / (values.size - 1)
        val pts = values.mapIndexed { i, v -> Offset(i * stepX, size.height - (v - min) / span * size.height * 0.9f - size.height * 0.05f) }
        val line = smoothPath(pts)
        if (fill) {
            val area = Path().apply {
                addPath(line)
                lineTo(pts.last().x, size.height)
                lineTo(pts.first().x, size.height)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0f))))
        }
        drawPath(line, color, style = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, radius = strokeWidth.toPx() * 1.8f, center = pts.last())
    }
}

private fun smoothPath(pts: List<Offset>): Path = Path().apply {
    moveTo(pts.first().x, pts.first().y)
    for (i in 1 until pts.size) {
        val p0 = pts[i - 1]
        val p1 = pts[i]
        val cx = (p0.x + p1.x) / 2
        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
    }
}

/** One AMIS report on the price-history chart, positioned by epoch day. */
data class ChartPoint(val day: Long, val price: Float, val flagged: Boolean = false)

/**
 * The next-report forecast shown in the chart's "Next report" panel: the expected price, the
 * calibrated interval (may be zero-wide when most reports repeat), and the range that held most
 * actual moves.
 */
data class ChartForecast(
    val median: Float,
    val lower: Float,
    val upper: Float,
    val moveLower: Float? = null,
    val moveUpper: Float? = null,
)

/**
 * Date-scaled price history with a fixed-width "Next report" panel on the right.
 *
 * Points are placed by calendar day so AMIS reporting gaps stay visible: lines break where
 * consecutive reports are more than [breakAfterDays] apart instead of being bridged. Flagged
 * reports are hollow markers, excluded from the line and the y-range (clamped to the edge if they
 * fall outside it). Selection indices run over [points], with `points.size` meaning the forecast.
 */
@Composable
fun PriceHistoryChart(
    points: List<ChartPoint>,
    trend: List<ChartPoint>,
    forecast: ChartForecast?,
    fromDay: Long,
    toDay: Long,
    color: Color,
    selected: Int?,
    onScrub: (Int?) -> Unit,
    dayLabel: (Long) -> String,
    valueLabel: (Float) -> String,
    modifier: Modifier = Modifier,
    breakAfterDays: Int = 10,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.sp, color = InkMuted)
    val zoneStyle = TextStyle(fontSize = 9.sp, color = color.darkened(), fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
    val daySpan = (toDay - fromDay).coerceAtLeast(1).toFloat()
    val zoneFraction = if (forecast != null) 0.22f else 0f

    fun nearest(px: Float, leftPad: Float, rightPad: Float, width: Float): Int? {
        val chartW = width - leftPad - rightPad
        val historyRight = leftPad + chartW * (1 - zoneFraction)
        if (forecast != null && px > historyRight) return points.size
        if (points.isEmpty()) return null
        val day = fromDay + ((px - leftPad) / (historyRight - leftPad)).coerceIn(0f, 1f) * daySpan
        return points.indices.minByOrNull { kotlin.math.abs(points[it].day - day) }
    }

    Canvas(
        modifier
            .pointerInput(points, forecast) {
                val leftPad = 44.dp.toPx(); val rightPad = 4.dp.toPx()
                detectDragGestures(onDragEnd = { onScrub(null) }, onDragCancel = { onScrub(null) }) { change, _ ->
                    onScrub(nearest(change.position.x, leftPad, rightPad, size.width.toFloat()))
                }
            }
            .pointerInput(points, forecast) {
                val leftPad = 44.dp.toPx(); val rightPad = 4.dp.toPx()
                detectTapGestures { pos -> onScrub(nearest(pos.x, leftPad, rightPad, size.width.toFloat())) }
            }
    ) {
        val leftPad = 44.dp.toPx()
        val rightPad = 4.dp.toPx()
        val topPad = 16.dp.toPx()
        val bottomPad = 22.dp.toPx()
        val chartW = size.width - leftPad - rightPad
        val historyRight = leftPad + chartW * (1 - zoneFraction)
        val chartH = size.height - bottomPad

        val inRange = points.filterNot { it.flagged }.map { it.price } + trend.map { it.price } +
            listOfNotNull(forecast?.lower, forecast?.upper, forecast?.moveLower, forecast?.moveUpper)
        if (inRange.isEmpty()) return@Canvas
        var minV = inRange.min()
        var maxV = inRange.max()
        val pad = maxOf((maxV - minV) * 0.08f, maxV * 0.01f)
        minV -= pad; maxV += pad
        val span = maxV - minV
        fun x(day: Long) = leftPad + (day - fromDay) / daySpan * (historyRight - leftPad)
        fun y(v: Float) = (topPad + (chartH - topPad) * (1 - (v - minV) / span)).coerceIn(topPad, chartH)

        // Grid + Y labels
        for (g in 0..4) {
            val v = minV + span * g / 4
            val gy = y(v)
            drawLine(Line, Offset(leftPad, gy), Offset(size.width - rightPad, gy), strokeWidth = 1f)
            val t = measurer.measure("%,d".format(v.roundToInt()), labelStyle)
            drawText(t, topLeft = Offset(0f, gy - t.size.height / 2))
        }
        // X labels: window start, middle, end of the history part
        listOf(fromDay, fromDay + (toDay - fromDay) / 2, toDay).forEachIndexed { i, day ->
            val t = measurer.measure(dayLabel(day), labelStyle)
            val tx = when (i) { 0 -> x(day); 2 -> x(day) - t.size.width; else -> x(day) - t.size.width / 2 }
            drawText(t, topLeft = Offset(tx.coerceIn(0f, size.width - t.size.width), chartH + 4.dp.toPx()))
        }

        // Lines broken at reporting gaps
        fun drawSegments(series: List<ChartPoint>, lineColor: Color, width: Dp) {
            var path: Path? = null
            var last: ChartPoint? = null
            var segmentLength = 0
            fun flush() {
                val l = last
                if (path != null && segmentLength > 1) {
                    drawPath(path!!, lineColor, style = Stroke(width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                } else if (l != null && segmentLength == 1) {
                    drawCircle(lineColor, width.toPx() * 1.2f, Offset(x(l.day), y(l.price)))
                }
            }
            series.forEach { p ->
                val prev = last
                if (prev == null || p.day - prev.day > breakAfterDays) {
                    flush()
                    path = Path().apply { moveTo(x(p.day), y(p.price)) }
                    segmentLength = 1
                } else {
                    path!!.lineTo(x(p.day), y(p.price))
                    segmentLength++
                }
                last = p
            }
            flush()
        }
        drawSegments(points.filterNot { it.flagged }, Ink.copy(alpha = 0.45f), 1.5.dp)
        drawSegments(trend, color, 2.5.dp)

        // Flagged reports
        points.filter { it.flagged }.forEach { p ->
            val c = Offset(x(p.day), y(p.price))
            drawCircle(Paper, 4.5.dp.toPx(), c)
            drawCircle(Danger, 4.5.dp.toPx(), c, style = Stroke(1.8.dp.toPx()))
        }

        val lastPoint = points.lastOrNull { !it.flagged }

        // "Next report" panel
        if (forecast != null) {
            val zoneLeft = historyRight + 6.dp.toPx()
            val zoneRight = size.width - rightPad
            drawRoundRect(color.copy(alpha = 0.07f), Offset(zoneLeft, topPad - 12.dp.toPx()), Size(zoneRight - zoneLeft, chartH - topPad + 12.dp.toPx()), CornerRadius(10.dp.toPx()))
            drawLine(color.copy(alpha = 0.5f), Offset(zoneLeft, topPad - 12.dp.toPx()), Offset(zoneLeft, chartH), strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            val title = measurer.measure("NEXT REPORT", zoneStyle)
            drawText(title, topLeft = Offset((zoneLeft + zoneRight) / 2 - title.size.width / 2, topPad - 11.dp.toPx()))
            val cx = (zoneLeft + zoneRight) / 2
            val bandW = (zoneRight - zoneLeft) * 0.56f
            if (forecast.moveLower != null && forecast.moveUpper != null) {
                val top = y(forecast.moveUpper); val bottom = y(forecast.moveLower)
                drawRoundRect(color.copy(alpha = 0.30f), Offset(cx - bandW / 2, top), Size(bandW, bottom - top), CornerRadius(6.dp.toPx()))
                drawRoundRect(color.copy(alpha = 0.8f), Offset(cx - bandW / 2, top), Size(bandW, bottom - top), CornerRadius(6.dp.toPx()), style = Stroke(1.dp.toPx()))
                val small = TextStyle(fontSize = 9.sp, color = InkSoft)
                val hi = measurer.measure("%,d".format(forecast.moveUpper.roundToInt()), small)
                val lo = measurer.measure("%,d".format(forecast.moveLower.roundToInt()), small)
                drawText(hi, topLeft = Offset(cx - hi.size.width / 2, (top - hi.size.height - 1.dp.toPx()).coerceAtLeast(topPad)))
                drawText(lo, topLeft = Offset(cx - lo.size.width / 2, (bottom + 1.dp.toPx()).coerceAtMost(chartH - lo.size.height)))
            }
            if (forecast.upper - forecast.lower > 0.5f) {
                val top = y(forecast.upper); val bottom = y(forecast.lower)
                drawRoundRect(color.copy(alpha = 0.7f), Offset(cx - bandW * 0.2f, top), Size(bandW * 0.4f, bottom - top), CornerRadius(4.dp.toPx()))
            }
            val my = y(forecast.median)
            if (lastPoint != null) {
                drawLine(color, Offset(x(lastPoint.day), y(lastPoint.price)), Offset(cx, my), strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            }
            // Expected price: a ring, matching the legend.
            drawCircle(Color.White, 6.dp.toPx(), Offset(cx, my))
            drawCircle(color.darkened(0.8f), 5.dp.toPx(), Offset(cx, my), style = Stroke(2.5.dp.toPx()))
            val value = measurer.measure(valueLabel(forecast.median), TextStyle(fontSize = 10.sp, color = Ink, fontWeight = FontWeight.Bold))
            drawText(value, topLeft = Offset((zoneLeft + 2.dp.toPx()).coerceAtLeast(cx - value.size.width / 2).coerceAtMost(zoneRight - value.size.width), (chartH - value.size.height - 2.dp.toPx())))
        }

        // Latest report
        lastPoint?.let { p ->
            drawCircle(Ink, 4.dp.toPx(), Offset(x(p.day), y(p.price)))
            drawCircle(Color.White, 2.dp.toPx(), Offset(x(p.day), y(p.price)))
        }

        // Scrub indicator
        if (selected != null) {
            if (selected < points.size) {
                val p = points[selected]
                val sx = x(p.day)
                drawLine(color.copy(alpha = 0.6f), Offset(sx, topPad), Offset(sx, chartH), strokeWidth = 2f)
                drawCircle(Color.White, 7.dp.toPx(), Offset(sx, y(p.price)))
                drawCircle(color, 5.dp.toPx(), Offset(sx, y(p.price)))
            } else if (forecast != null) {
                val zoneLeft = historyRight + 6.dp.toPx()
                drawRoundRect(color, Offset(zoneLeft, topPad - 12.dp.toPx()), Size(size.width - rightPad - zoneLeft, chartH - topPad + 12.dp.toPx()), CornerRadius(10.dp.toPx()), style = Stroke(2.dp.toPx()))
            }
        }
    }
}

private fun Color.darkened(f: Float = 0.7f) = Color(red * f, green * f, blue * f, alpha)

/** Vertical bars with labels; values are normalised to the max. */
@Composable
fun BarChart(
    values: List<Float>,
    labels: List<String>,
    modifier: Modifier = Modifier,
    colors: List<Color>,
    highlight: Set<Int> = emptySet(),
    valueLabels: List<String>? = null,
) {
    val measurer = rememberTextMeasurer()
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(values) { reveal.snapTo(0f); reveal.animateTo(1f, tween(700)) }
    Canvas(modifier) {
        val bottom = 20.dp.toPx()
        val top = if (valueLabels != null) 16.dp.toPx() else 0f
        val maxV = (values.maxOrNull() ?: 1f).coerceAtLeast(0.0001f)
        val slot = size.width / values.size
        val barW = slot * 0.52f
        values.forEachIndexed { i, v ->
            val h = (size.height - bottom - top) * (v / maxV) * reveal.value
            val left = i * slot + (slot - barW) / 2
            val c = colors[i % colors.size]
            drawRoundRect(c.copy(alpha = 0.12f), Offset(left, top), Size(barW, size.height - bottom - top), CornerRadius(10f, 10f))
            drawRoundRect(
                if (highlight.isEmpty() || i in highlight) c else c.copy(alpha = 0.45f),
                Offset(left, size.height - bottom - h), Size(barW, h), CornerRadius(10f, 10f)
            )
            val t = measurer.measure(labels[i], TextStyle(fontSize = 10.sp, color = InkMuted))
            drawText(t, topLeft = Offset(left + barW / 2 - t.size.width / 2, size.height - bottom + 5.dp.toPx()))
            if (valueLabels != null) {
                val vt = measurer.measure(valueLabels[i], TextStyle(fontSize = 10.sp, color = InkSoft))
                drawText(vt, topLeft = Offset(left + barW / 2 - vt.size.width / 2, (size.height - bottom - h - vt.size.height - 2.dp.toPx()).coerceAtLeast(0f)))
            }
        }
    }
}

/** Two stacked series per bar (e.g., principal vs interest). */
@Composable
fun StackedBarChart(
    first: List<Float>,
    second: List<Float>,
    labels: List<String>,
    firstColor: Color,
    secondColor: Color,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier) {
        val bottom = 20.dp.toPx()
        val maxV = first.indices.maxOfOrNull { first[it] + second[it] }?.coerceAtLeast(1f) ?: 1f
        val slot = size.width / first.size
        val barW = (slot * 0.56f).coerceAtMost(36.dp.toPx())
        first.indices.forEach { i ->
            val chartH = size.height - bottom
            val h1 = chartH * first[i] / maxV
            val h2 = chartH * second[i] / maxV
            val left = i * slot + (slot - barW) / 2
            drawRoundRect(secondColor, Offset(left, chartH - h1 - h2), Size(barW, h2 + 8f), CornerRadius(8f, 8f))
            drawRoundRect(firstColor, Offset(left, chartH - h1), Size(barW, h1), CornerRadius(8f, 8f))
            val t = measurer.measure(labels[i], TextStyle(fontSize = 10.sp, color = InkMuted))
            drawText(t, topLeft = Offset(left + barW / 2 - t.size.width / 2, chartH + 5.dp.toPx()))
        }
    }
}

/** Donut chart with centre content slot. */
@Composable
fun DonutChart(
    slices: List<Pair<Float, Color>>,
    modifier: Modifier = Modifier,
    thickness: Dp = 22.dp,
    center: @Composable () -> Unit = {},
) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(slices.size) { reveal.animateTo(1f, tween(900)) }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val total = slices.sumOf { it.first.toDouble() }.toFloat().coerceAtLeast(0.0001f)
            val s = thickness.toPx()
            var start = -90f
            slices.forEach { (v, c) ->
                val sweep = 360f * v / total * reveal.value
                drawArc(c, start, (sweep - 1.5f).coerceAtLeast(0f), false, topLeft = Offset(s / 2, s / 2), size = Size(size.width - s, size.height - s), style = Stroke(s, cap = StrokeCap.Butt))
                start += sweep
            }
        }
        center()
    }
}

/** Small horizontal legend item. */
@Composable
fun LegendDot(color: Color, label: String, dashed: Boolean = false, hollow: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (hollow) {
            Canvas(Modifier.size(10.dp)) { drawCircle(color, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(1.8.dp.toPx())) }
        } else if (dashed) {
            Canvas(Modifier.size(width = 16.dp, height = 8.dp)) {
                drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 5f)))
            }
        } else {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        }
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = InkSoft)
    }
}
