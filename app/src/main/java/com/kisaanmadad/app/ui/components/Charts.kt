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

/**
 * Probabilistic forecast chart: solid historical line, shaded 95% interval and dashed median.
 * Drag across the chart to inspect a day — [onScrub] receives the index into history+forecast.
 */
@Composable
fun ForecastChart(
    history: List<Float>,
    median: List<Float>,
    lower: List<Float>,
    upper: List<Float>,
    color: Color,
    modifier: Modifier = Modifier,
    selected: Int?,
    onScrub: (Int?) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(history, median) {
        reveal.snapTo(0f)
        reveal.animateTo(1f, tween(900))
    }
    val total = history.size + median.size
    val labelStyle = TextStyle(fontSize = 10.sp, color = InkMuted)

    Canvas(
        modifier
            .pointerInput(total) {
                detectDragGestures(
                    onDragEnd = { onScrub(null) },
                    onDragCancel = { onScrub(null) },
                ) { change, _ ->
                    val leftPad = 44.dp.toPx()
                    val w = size.width - leftPad
                    val idx = (((change.position.x - leftPad) / w) * (total - 1)).roundToInt().coerceIn(0, total - 1)
                    onScrub(idx)
                }
            }
            .pointerInput(total) {
                detectTapGestures { pos ->
                    val leftPad = 44.dp.toPx()
                    val w = size.width - leftPad
                    onScrub((((pos.x - leftPad) / w) * (total - 1)).roundToInt().coerceIn(0, total - 1))
                }
            }
    ) {
        val leftPad = 44.dp.toPx()
        val bottomPad = 22.dp.toPx()
        val chartW = size.width - leftPad
        val chartH = size.height - bottomPad
        val all = history + lower + upper
        val minV = all.min() * 0.985f
        val maxV = all.max() * 1.01f
        val span = maxV - minV
        fun x(i: Int) = leftPad + i * chartW / (total - 1)
        fun y(v: Float) = chartH - (v - minV) / span * chartH

        // Grid + Y labels
        for (g in 0..4) {
            val v = minV + span * g / 4
            val gy = y(v)
            drawLine(Line, Offset(leftPad, gy), Offset(size.width, gy), strokeWidth = 1f)
            val t = measurer.measure("%,d".format(v.roundToInt()), labelStyle)
            drawText(t, topLeft = Offset(0f, gy - t.size.height / 2))
        }

        val cut = (total * reveal.value).toInt().coerceAtLeast(2)

        // Interval band
        val n0 = history.size - 1
        if (cut > history.size) {
            val visible = (cut - history.size).coerceAtMost(median.size)
            val band = Path().apply {
                moveTo(x(n0), y(history.last()))
                for (i in 0 until visible) lineTo(x(history.size + i), y(upper[i]))
                for (i in visible - 1 downTo 0) lineTo(x(history.size + i), y(lower[i]))
                close()
            }
            drawPath(band, color.copy(alpha = 0.16f))
            val up = Path().apply { moveTo(x(n0), y(history.last())); for (i in 0 until visible) lineTo(x(history.size + i), y(upper[i])) }
            val lo = Path().apply { moveTo(x(n0), y(history.last())); for (i in 0 until visible) lineTo(x(history.size + i), y(lower[i])) }
            drawPath(up, color.copy(alpha = 0.45f), style = Stroke(1.dp.toPx()))
            drawPath(lo, color.copy(alpha = 0.45f), style = Stroke(1.dp.toPx()))
            val med = Path().apply { moveTo(x(n0), y(history.last())); for (i in 0 until visible) lineTo(x(history.size + i), y(median[i])) }
            drawPath(med, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
        }

        // History line + fill
        val histVisible = cut.coerceAtMost(history.size)
        val hp = Path().apply {
            moveTo(x(0), y(history[0]))
            for (i in 1 until histVisible) lineTo(x(i), y(history[i]))
        }
        val hFill = Path().apply {
            addPath(hp)
            lineTo(x(histVisible - 1), chartH)
            lineTo(x(0), chartH)
            close()
        }
        drawPath(hFill, Brush.verticalGradient(listOf(Ink.copy(alpha = 0.08f), Color.Transparent), endY = chartH))
        drawPath(hp, Ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // "Today" marker
        drawLine(InkMuted, Offset(x(n0), 0f), Offset(x(n0), chartH), strokeWidth = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        val today = measurer.measure("Today", labelStyle.copy(color = InkSoft))
        drawText(today, topLeft = Offset(x(n0) - today.size.width / 2, chartH + 4.dp.toPx()))
        val past = measurer.measure("−${history.size}d", labelStyle)
        drawText(past, topLeft = Offset(leftPad, chartH + 4.dp.toPx()))
        val fut = measurer.measure("+${median.size}d", labelStyle)
        drawText(fut, topLeft = Offset(size.width - fut.size.width, chartH + 4.dp.toPx()))
        drawCircle(Ink, 4.dp.toPx(), Offset(x(n0), y(history.last())))
        drawCircle(Color.White, 2.dp.toPx(), Offset(x(n0), y(history.last())))

        // Scrub indicator
        if (selected != null) {
            val v = if (selected < history.size) history[selected] else median[selected - history.size]
            val sx = x(selected)
            drawLine(color, Offset(sx, 0f), Offset(sx, chartH), strokeWidth = 2f)
            drawCircle(Color.White, 7.dp.toPx(), Offset(sx, y(v)))
            drawCircle(color, 5.dp.toPx(), Offset(sx, y(v)))
        }
    }
}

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
fun LegendDot(color: Color, label: String, dashed: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (dashed) {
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
