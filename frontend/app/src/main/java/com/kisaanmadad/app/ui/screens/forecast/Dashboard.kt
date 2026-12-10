package com.kisaanmadad.app.ui.screens.forecast

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kisaanmadad.app.data.Commodity
import com.kisaanmadad.app.data.grouped
import com.kisaanmadad.app.data.one
import com.kisaanmadad.app.data.remote.CompareRowDto
import com.kisaanmadad.app.data.remote.ConfidenceDto
import com.kisaanmadad.app.data.remote.ForecastDto
import com.kisaanmadad.app.data.remote.InsightDto
import com.kisaanmadad.app.data.remote.InsightKpisDto
import com.kisaanmadad.app.data.remote.InsightsDto
import com.kisaanmadad.app.data.remote.OutlookDto
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*
import kotlin.math.abs
import kotlin.math.roundToInt

// =============================================================================================
// Mandi Prices dashboard parts. Text comes from GET /insights (server-side templates over the
// price history, the forecast and mandi locations); numbers here only format what it returns.
// =============================================================================================

private fun ordinal(n: Int) = "$n" + when {
    n % 100 in 11..13 -> "th"
    n % 10 == 1 -> "st"
    n % 10 == 2 -> "nd"
    n % 10 == 3 -> "rd"
    else -> "th"
}

private fun km(d: Double) = if (d < 10) "${d.one()} km" else "${d.roundToInt()} km"

/** Two plain sentences: where the price is now, and what to expect at the next report. */
@Composable
fun SummaryCard(info: InsightsDto, commodity: Commodity) {
    KmCard(color = commodity.soft, border = commodity.color.copy(alpha = 0.35f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.AutoAwesome, commodity.color.darken(), bg = Paper, size = 30.dp, iconSize = 16.dp, shapeRadius = 9.dp)
            Spacer(Modifier.width(10.dp))
            Eyebrow("Summary · ${info.mandiName}", commodity.color.darken())
        }
        Spacer(Modifier.height(10.dp))
        Text(info.headline, style = MaterialTheme.typography.titleMedium, color = Ink)
        val outlook = info.outlook ?: info.forecastNote?.let { "No next-report forecast: $it" }
        if (outlook != null) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.Timeline, null, tint = commodity.color.darken(), modifier = Modifier.size(18.dp).padding(top = 2.dp))
                Spacer(Modifier.width(8.dp))
                Text(outlook, style = MaterialTheme.typography.bodyMedium, color = InkSoft)
            }
        }
    }
}

@Composable
private fun KpiTile(label: String, value: String, caption: String?, modifier: Modifier, valueColor: Color = Ink, captionColor: Color = InkMuted) {
    KmCard(modifier, padding = 12.dp) {
        Eyebrow(label)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.titleLarge, color = valueColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (caption != null) Text(caption, style = MaterialTheme.typography.bodySmall, color = captionColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Four numbers a policymaker reads first: price, momentum, standing in Punjab, and the outlook. */
@Composable
fun KpiGrid(k: InsightKpisDto, periodShort: String, hasForecast: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        KpiTile(
            "Latest · Rs/40kg", "Rs ${k.latestPrice.grouped()}",
            listOfNotNull(k.latestDate.short(), k.distanceKm?.let { "${km(it)} away" }).joinToString(" · "),
            Modifier.weight(1f),
        )
        val change = k.changePct
        KpiTile(
            "Change · $periodShort", change?.let { "%+.1f%%".format(it) } ?: "—",
            k.changeSince?.let { "since ${it.short()}" } ?: "one report only",
            Modifier.weight(1f), valueColor = when { change == null -> InkMuted; change >= 0 -> Success; else -> Danger },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        KpiTile(
            "Punjab rank", if (k.rank != null && k.rankOf != null) "${ordinal(k.rank)} of ${k.rankOf}" else "—",
            k.vsPunjabPct?.let { "%+.1f%% vs median".format(it) } ?: "too few mandis",
            Modifier.weight(1f),
        )
        KpiTile(
            if (k.local) "Repeats · past year" else "Next market day",
            k.unchangedShare?.let { "${(it * 100).roundToInt()}% same" } ?: if (hasForecast) "—" else "No forecast",
            k.moveRangePct?.let { "moves ±${it.one()}%" + if (k.local) " here" else "" } ?: "reports too sparse",
            Modifier.weight(1f),
        )
    }
}

/** The forecast, drawn: how likely a change is, and where the price lands if it moves. */
@Composable
fun OutlookCard(next: ForecastDto, commodity: Commodity) {
    val f = next.forecast
    val m = next.movement
    val accent = commodity.color.darken()
    KmCard {
        Eyebrow("Expected next market day")
        Text("Rs ${f.median.grouped()}", style = MaterialTheme.typography.headlineMedium, color = accent)
        Text(
            if (abs(f.median - next.latest.price) < 1f && (m?.unchangedShare ?: 1.0) >= 0.5) "Most likely unchanged · per 40 kg"
            else "%+.1f%% from today · per 40 kg".format((f.median / next.latest.price - 1) * 100),
            style = MaterialTheme.typography.bodySmall, color = InkMuted,
        )

        m?.unchangedShare?.let { share ->
            Spacer(Modifier.height(14.dp))
            Eyebrow("Will the price change?")
            Spacer(Modifier.height(6.dp))
            ProbabilityBar(share.toFloat(), commodity.color)
            Spacer(Modifier.height(4.dp))
            Row {
                Text("Same price · ${(share * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = accent, modifier = Modifier.weight(1f))
                Text("Moves · ${((1 - share) * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = InkSoft)
            }
        }

        if (m != null) {
            Spacer(Modifier.height(16.dp))
            Eyebrow("If it moves, where it lands")
            Spacer(Modifier.height(6.dp))
            RangeRuler(
                latest = next.latest.price, median = f.median,
                lower = f.lower, upper = f.upper, moveLower = m.moveLower, moveUpper = m.moveUpper,
                color = commodity.color, modifier = Modifier.fillMaxWidth().height(64.dp),
            )
            Spacer(Modifier.height(6.dp))
            KeyValueRow("Likely range if it moves", "Rs ${m.moveLower.grouped()} – ${m.moveUpper.grouped()} (±${m.moveRangePct.one()}%)")
        }

        next.confidence?.let {
            Spacer(Modifier.height(14.dp))
            KmDivider()
            Spacer(Modifier.height(12.dp))
            ConfidencePanel(it)
        }
    }
    // The confidence panel already lists these as cautions; banners are only the fallback.
    if (next.confidence == null) next.warnings.filter { it.code != "STALE" }.forEach { w ->
        InfoBanner(text = w.message, icon = Icons.Rounded.WarningAmber, color = Warning)
    }
}

@Composable
private fun ProbabilityBar(share: Float, color: Color) {
    Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(Line)) {
        if (share > 0f) Box(Modifier.weight(share.coerceAtLeast(0.001f)).fillMaxHeight().background(color))
        if (share < 1f) Box(Modifier.weight((1 - share).coerceAtLeast(0.001f)).fillMaxHeight().background(color.copy(alpha = 0.22f)))
    }
}

/** Horizontal price scale: the likely-move range, the calibrated interval, and the latest price. */
@Composable
private fun RangeRuler(latest: Float, median: Float, lower: Float, upper: Float, moveLower: Float, moveUpper: Float, color: Color, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val label = TextStyle(fontSize = 10.sp, color = InkMuted)
    val bold = TextStyle(fontSize = 10.sp, color = Ink, fontWeight = FontWeight.Bold)
    Canvas(modifier) {
        val lo = minOf(moveLower, lower, latest)
        val hi = maxOf(moveUpper, upper, latest)
        val pad = (hi - lo) * 0.08f
        val min = lo - pad
        val span = (hi + pad - min).coerceAtLeast(1f)
        fun x(v: Float) = (v - min) / span * size.width
        val barY = 22.dp.toPx()
        val barH = 14.dp.toPx()
        drawRoundRect(Line, Offset(0f, barY + barH / 2 - 1.dp.toPx()), Size(size.width, 2.dp.toPx()))
        drawRoundRect(color.copy(alpha = 0.22f), Offset(x(moveLower), barY), Size(x(moveUpper) - x(moveLower), barH), CornerRadius(7.dp.toPx()))
        if (upper - lower >= 1f) {
            drawRoundRect(color.copy(alpha = 0.55f), Offset(x(lower), barY + 3.dp.toPx()), Size(x(upper) - x(lower), barH - 6.dp.toPx()), CornerRadius(4.dp.toPx()))
        }
        drawLine(Ink, Offset(x(latest), barY - 5.dp.toPx()), Offset(x(latest), barY + barH + 5.dp.toPx()), strokeWidth = 2.dp.toPx())
        drawCircle(Color.White, 6.dp.toPx(), Offset(x(median), barY + barH / 2))
        drawCircle(color, 4.5.dp.toPx(), Offset(x(median), barY + barH / 2))
        val top = measurer.measure("Latest Rs %,d".format(latest.roundToInt()), bold)
        drawText(top, topLeft = Offset((x(latest) - top.size.width / 2).coerceIn(0f, size.width - top.size.width), 0f))
        val left = measurer.measure("Rs %,d".format(moveLower.roundToInt()), label)
        val right = measurer.measure("Rs %,d".format(moveUpper.roundToInt()), label)
        val labelY = barY + barH + 6.dp.toPx()
        drawText(left, topLeft = Offset((x(moveLower) - left.size.width / 2).coerceAtLeast(0f), labelY))
        drawText(right, topLeft = Offset((x(moveUpper) - right.size.width / 2).coerceAtMost(size.width - right.size.width), labelY))
    }
}

private fun insightStyle(kind: String, tone: String): Pair<ImageVector, Color> {
    val icon = when (kind) {
        "nearest" -> Icons.Rounded.NearMe
        "nearby_gap" -> Icons.Rounded.Paid
        "position" -> Icons.Rounded.Leaderboard
        "trend" -> Icons.Rounded.Timeline
        "data" -> Icons.Rounded.WarningAmber
        "momentum" -> Icons.Rounded.History
        "season" -> Icons.Rounded.CalendarMonth
        "long_range" -> Icons.Rounded.QueryStats
        "weather" -> Icons.Rounded.Cloud
        else -> Icons.Rounded.Lightbulb
    }
    val color = when (tone) {
        "positive" -> Success
        "warning" -> Warning
        "negative" -> Danger
        else -> if (kind == "weather") Water else Forest600
    }
    return icon to color
}

/** Advice and context as short cards; those naming another mandi switch to it when tapped. */
@Composable
fun InsightList(items: List<InsightDto>, onSelectMandi: (String) -> Unit) {
    KmCard(padding = 6.dp) {
        items.forEachIndexed { i, item ->
            val (icon, color) = insightStyle(item.kind, item.tone)
            val target = item.mandiId
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .then(if (target != null) Modifier.clickable { onSelectMandi(target) } else Modifier)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                IconBadge(icon, color, size = 32.dp, iconSize = 17.dp, shapeRadius = 10.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, color = Ink)
                    Text(item.text, style = MaterialTheme.typography.bodySmall, color = InkSoft)
                }
                if (target != null) Icon(Icons.Rounded.ChevronRight, "Open ${item.title}", tint = InkMuted, modifier = Modifier.padding(top = 6.dp))
            }
            if (i < items.lastIndex) KmDivider()
        }
    }
}

/** Mandis around the user, nearest first (or by price), with each one's gap to the selected mandi. */
@Composable
fun NearbyTable(info: InsightsDto, selectedId: String, commodity: Commodity, periodShort: String, onSelect: (String) -> Unit) {
    val hasDistance = info.nearby.any { it.distanceKm != null }
    var byPrice by remember(hasDistance) { mutableStateOf(!hasDistance) }
    var expanded by remember { mutableStateOf(false) }
    val selected = info.nearby.firstOrNull { it.mandiId == selectedId }
    val nearestId = info.nearby.filter { it.current && it.distanceKm != null }.minByOrNull { it.distanceKm!! }?.mandiId
    val rows = if (byPrice) info.nearby.sortedByDescending { it.latest.price } else info.nearby
    val shown = if (expanded) rows else rows.take(6)

    SectionHeader(if (hasDistance) "Mandis near ${info.origin?.label ?: "you"}" else "Mandis across Punjab")
    if (hasDistance) {
        SegmentedControl(listOf("Nearest first", "Highest price"), if (byPrice) 1 else 0, { byPrice = it == 1 }, accent = commodity.color.darken())
    }
    KmCard(padding = 0.dp) {
        Row(Modifier.fillMaxWidth().background(Forest50).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text("MANDI", style = MaterialTheme.typography.labelSmall, color = InkSoft, modifier = Modifier.weight(1.5f))
            Text("PRICE", style = MaterialTheme.typography.labelSmall, color = InkSoft, modifier = Modifier.weight(1f))
            Text("VS SELECTED", style = MaterialTheme.typography.labelSmall, color = InkSoft, modifier = Modifier.weight(0.9f))
            Text(periodShort, style = MaterialTheme.typography.labelSmall, color = InkSoft, modifier = Modifier.weight(0.7f))
        }
        shown.forEach { row -> NearbyRow(row, selected, row.mandiId == selectedId, row.mandiId == nearestId, commodity) { onSelect(row.mandiId) } }
        if (rows.size > 6) {
            Text(
                if (expanded) "Show fewer" else "Show all ${rows.size} mandis",
                style = MaterialTheme.typography.labelLarge, color = Forest600,
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(14.dp),
            )
        }
        info.distanceNote?.takeIf { hasDistance }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun NearbyRow(row: CompareRowDto, selected: CompareRowDto?, isSelected: Boolean, isNearest: Boolean, commodity: Commodity, onClick: () -> Unit) {
    val dim = if (row.current) 1f else 0.5f
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (isSelected) commodity.soft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1.5f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(row.name, style = MaterialTheme.typography.titleSmall, color = Ink.copy(alpha = dim), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (isNearest) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.clip(CircleShape).background(Forest100).padding(horizontal = 6.dp, vertical = 1.dp)) {
                        Text("nearest", style = MaterialTheme.typography.labelSmall, color = Forest700)
                    }
                }
            }
            Text(
                listOfNotNull(row.distanceKm?.let { km(it) }, row.latest.date.short() + if (row.current) "" else " (old)").joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = InkMuted,
            )
        }
        Text("Rs ${row.latest.price.grouped()}", style = MaterialTheme.typography.titleSmall, color = Ink.copy(alpha = dim), modifier = Modifier.weight(1f))
        val gap = selected?.let { (row.latest.price / it.latest.price - 1) * 100 }
        Text(
            when {
                isSelected -> "selected"
                gap == null -> "—"
                abs(gap) < 0.05f -> "same"
                else -> "%+.1f%%".format(gap)
            },
            style = MaterialTheme.typography.labelMedium,
            color = when { isSelected -> commodity.color.darken(); gap == null || abs(gap) < 0.05f -> InkMuted; gap > 0 -> Success; else -> Danger },
            modifier = Modifier.weight(0.9f),
        )
        val change = row.periodChangePct
        Text(
            change?.let { "%+.0f%%".format(it) } ?: "—",
            style = MaterialTheme.typography.labelMedium,
            color = when { change == null -> InkMuted; change >= 0 -> Success; else -> Danger }.copy(alpha = dim),
            modifier = Modifier.weight(0.7f),
        )
    }
    KmDivider()
}

// =============================================================================================
// Long-range outlook (GET /outlook): 1, 3, 6 and 12 months with their likely ranges.
// =============================================================================================

/** Fan chart from today to 12 months: 80% ranges widening with the horizon, median path, seasonal norm. */
@Composable
private fun OutlookFan(o: OutlookDto, color: Color, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val label = TextStyle(fontSize = 10.sp, color = InkMuted)
    val bold = TextStyle(fontSize = 10.sp, color = Ink, fontWeight = FontWeight.Bold)
    Canvas(modifier) {
        val left = 44.dp.toPx(); val right = 8.dp.toPx(); val bottom = 20.dp.toPx(); val top = 8.dp.toPx()
        val w = size.width - left - right; val h = size.height - bottom - top
        val days = listOf(0) + o.horizons.map { it.days }
        val lows = listOf(o.latestPrice) + o.horizons.map { it.lower }
        val highs = listOf(o.latestPrice) + o.horizons.map { it.upper }
        val mids = listOf(o.latestPrice) + o.horizons.map { it.median }
        val norms = listOf(o.latestPrice) + o.horizons.map { hz -> o.latestPrice * (1 + (hz.seasonalNorm.getOrNull(1) ?: 0.0).toFloat() / 100f) }
        val all = lows + highs + norms
        val pad = (all.max() - all.min()) * 0.08f + 1f
        val minV = (all.min() - pad).coerceAtLeast(0f); val span = all.max() + pad - minV
        val maxDay = days.max().toFloat()
        fun x(d: Int) = left + d / maxDay * w
        fun y(v: Float) = top + h * (1 - (v - minV) / span)
        for (g in 0..3) {
            val v = minV + span * g / 3
            drawLine(Line, Offset(left, y(v)), Offset(size.width - right, y(v)), strokeWidth = 1f)
            val t = measurer.measure("%,d".format(v.roundToInt()), label)
            drawText(t, topLeft = Offset(0f, y(v) - t.size.height / 2))
        }
        val fan = androidx.compose.ui.graphics.Path().apply {
            moveTo(x(days[0]), y(highs[0]))
            for (i in 1 until days.size) lineTo(x(days[i]), y(highs[i]))
            for (i in days.indices.reversed()) lineTo(x(days[i]), y(lows[i]))
            close()
        }
        drawPath(fan, color.copy(alpha = 0.18f))
        for (i in 1 until days.size) {
            drawLine(color.copy(alpha = 0.5f), Offset(x(days[i]), y(lows[i])), Offset(x(days[i]), y(highs[i])), strokeWidth = 2.dp.toPx())
        }
        for (i in 1 until days.size) {
            drawLine(InkMuted, Offset(x(days[i - 1]), y(norms[i - 1])), Offset(x(days[i]), y(norms[i])), strokeWidth = 1.5.dp.toPx(),
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
            drawLine(color, Offset(x(days[i - 1]), y(mids[i - 1])), Offset(x(days[i]), y(mids[i])), strokeWidth = 2.5.dp.toPx())
        }
        days.indices.forEach { i ->
            drawCircle(Color.White, 5.dp.toPx(), Offset(x(days[i]), y(mids[i])))
            drawCircle(if (i == 0) Ink else color, 3.5.dp.toPx(), Offset(x(days[i]), y(mids[i])))
        }
        var lastRight = Float.NEGATIVE_INFINITY
        listOf("Now").plus(o.horizons.map { it.horizon.replace("m", " mo") }).forEachIndexed { i, text ->
            val t = measurer.measure(text, if (i == 0) bold else label)
            val lx = (x(days[i]) - t.size.width / 2).coerceIn(left - 10.dp.toPx(), size.width - t.size.width)
            // Skip a label that would touch the previous one (1 mo sits close to Now).
            if (lx < lastRight + 4.dp.toPx()) return@forEachIndexed
            drawText(t, topLeft = Offset(lx, size.height - t.size.height))
            lastRight = lx + t.size.width
        }
    }
}

@Composable
fun LongRangeCard(o: OutlookDto, commodity: Commodity) {
    val accent = commodity.color.darken()
    KmCard {
        Eyebrow("From ${o.originDate.short()} · Rs per 40 kg")
        Spacer(Modifier.height(8.dp))
        OutlookFan(o, commodity.color, Modifier.fillMaxWidth().height(190.dp))
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LegendDot(commodity.color, "Expected")
            LegendDot(commodity.color.copy(alpha = 0.3f), "Likely range")
            LegendDot(InkMuted, "Typical year", dashed = true)
        }
        Spacer(Modifier.height(10.dp))
        o.horizons.forEach { hz ->
            KmDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(0.9f)) {
                    Text(hz.horizon.replace("m", " month").let { if (it.startsWith("1 ")) it else it + "s" }, style = MaterialTheme.typography.titleSmall, color = Ink)
                    Text(hz.targetDate.short(), style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
                Column(Modifier.weight(1.3f), horizontalAlignment = Alignment.End) {
                    Text("Rs ${hz.median.grouped()}  " + "%+.0f%%".format(hz.medianChangePct), style = MaterialTheme.typography.titleSmall, color = accent)
                    Text("Rs ${hz.lower.grouped()} – ${hz.upper.grouped()}", style = MaterialTheme.typography.bodySmall, color = InkSoft)
                    hz.confidence?.let {
                        Spacer(Modifier.height(4.dp))
                        ConfidenceChip(it)
                    }
                }
            }
        }
        KmDivider()
        Spacer(Modifier.height(8.dp))
        Text(
            "8 in 10 outcomes should land inside the shaded range. The further ahead, the wider it gets.",
            style = MaterialTheme.typography.bodySmall, color = InkMuted,
        )
        val rated = o.horizons.mapNotNull { hz -> hz.confidence?.let { hz to it } }
        if (rated.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            val parts = rated.mapNotNull { (hz, c) -> c.typicalErrorPct?.let { "${it.roundToInt()}% at ${hz.horizon.removeSuffix("m")} mo" } }
            if (parts.isNotEmpty()) Text(
                "On average, past forecasts were off by " +
                    (if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()) + ".",
                style = MaterialTheme.typography.bodySmall, color = InkMuted,
            )
            rated.flatMap { it.second.cautions }.distinct().forEach { caution ->
                Spacer(Modifier.height(4.dp))
                CautionLine(caution)
            }
        }
    }
}

// =============================================================================================
// Confidence: tested accuracy sets the level; today's conditions (old data, unconfirmed jumps,
// sparse reporting) can lower it. The server explains both in plain sentences.
// =============================================================================================

private fun confidenceColor(level: String) = when (level) {
    "high" -> Success
    "medium" -> Warning
    else -> Danger
}

private fun confidenceBars(level: String) = when (level) {
    "high" -> 3
    "medium" -> 2
    else -> 1
}

/** Three signal bars, filled to the confidence level. */
@Composable
private fun ConfidenceBars(level: String, height: androidx.compose.ui.unit.Dp = 14.dp) {
    val color = confidenceColor(level)
    val filled = confidenceBars(level)
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        (1..3).forEach { i ->
            Box(
                Modifier
                    .width(height / 3.5f)
                    .height(height * i / 3f)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(if (i <= filled) color else Line),
            )
        }
    }
}

/** Compact badge for a months-ahead row. */
@Composable
fun ConfidenceChip(c: ConfidenceDto) {
    val color = confidenceColor(c.level)
    Row(
        Modifier.clip(CircleShape).background(color.copy(alpha = 0.10f)).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ConfidenceBars(c.level, 10.dp)
        Spacer(Modifier.width(5.dp))
        Text(c.label.removeSuffix(" confidence"), style = MaterialTheme.typography.labelSmall, color = color.darken())
    }
}

@Composable
private fun CautionLine(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Rounded.WarningAmber, null, tint = Warning, modifier = Modifier.size(14.dp).padding(top = 2.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = InkSoft)
    }
}

/** Full confidence block for the next-market-day forecast. */
@Composable
fun ConfidencePanel(c: ConfidenceDto) {
    val color = confidenceColor(c.level)
    Row(verticalAlignment = Alignment.CenterVertically) {
        ConfidenceBars(c.level, 18.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Eyebrow("How sure is this?")
            Text(c.label, style = MaterialTheme.typography.titleMedium, color = color.darken())
        }
        c.score?.let { score ->
            Column(horizontalAlignment = Alignment.End) {
                Text("$score%", style = MaterialTheme.typography.titleMedium, color = Ink)
                Text("tested accuracy", style = MaterialTheme.typography.labelSmall, color = InkMuted)
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Text(c.summary, style = MaterialTheme.typography.bodySmall, color = InkSoft)
    c.cautions.forEach {
        Spacer(Modifier.height(4.dp))
        CautionLine(it)
    }
}
