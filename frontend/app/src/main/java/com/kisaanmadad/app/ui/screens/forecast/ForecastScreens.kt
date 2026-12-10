@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.kisaanmadad.app.ui.screens.forecast

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.kisaanmadad.app.data.*
import com.kisaanmadad.app.data.remote.ForecastDto
import com.kisaanmadad.app.data.remote.HistoryDto
import com.kisaanmadad.app.data.remote.KisaanApi
import com.kisaanmadad.app.data.remote.Session
import kotlinx.coroutines.launch
import com.kisaanmadad.app.data.remote.WeatherContextDto
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

// =============================================================================================
// Mandi prices (SRS 4.2.1, Use case 4.2)
// History comes from GET /prices/history (AMIS reports as published); the forecast from
// GET /forecasts covers only the next AMIS report, the horizon the model was validated on.
// =============================================================================================

private data class Period(val id: String, val label: String, val short: String)

private val Periods = listOf(
    Period("1m", "1 month", "1M"),
    Period("6m", "6 months", "6M"),
    Period("1y", "1 year", "1Y"),
)

internal val dayMonth = DateTimeFormatter.ofPattern("d MMM")
internal val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy")
internal val monthYear = DateTimeFormatter.ofPattern("MMM yy")

internal fun day(iso: String): Long = LocalDate.parse(iso).toEpochDay()
internal fun String.short(): String = runCatching { LocalDate.parse(this).format(dayMonth) }.getOrDefault(this)
internal fun String.long(): String = runCatching { LocalDate.parse(this).format(dayMonthYear) }.getOrDefault(this)
internal fun pct(level: Double) = "${(level * 100).roundToInt()}%"
@Composable
fun ForecastScreen(onOpenAlerts: () -> Unit) {
    var commodity by remember { mutableStateOf(Commodity.WHEAT) }
    var periodIdx by remember { mutableIntStateOf(1) }
    val period = Periods[periodIdx]
    var scrub by remember { mutableStateOf<Int?>(null) }
    // Distances are measured from the user's district centre (profile setting).
    val district = AppState.district
    val originLabel = "${district.name} district"

    val mandis = rememberRemote(commodity, district) { KisaanApi.mandis(commodity.apiId, district.lat, district.lon) }
    var mandiId by remember(commodity) { mutableStateOf<String?>(null) }
    val mandiList = mandis.data.orEmpty()
    // Default to the nearest mandi that can be forecast; the list arrives nearest first.
    val mandi = mandiList.firstOrNull { it.id == mandiId }
        ?: mandiList.firstOrNull { it.forecastAvailable }
        ?: mandiList.firstOrNull()
    val history = rememberRemote(commodity, mandi?.id, period.id) { mandi?.let { KisaanApi.history(commodity.apiId, it.id, period.id) } }
    val forecast = rememberRemote(commodity, mandi?.id) {
        mandi?.takeIf { it.forecastAvailable }?.let { KisaanApi.forecast(commodity.apiId, it.id) }
    }
    val longRange = rememberRemote(commodity, mandi?.id) { mandi?.let { KisaanApi.outlook(commodity.apiId, it.id) } }
    val insights = rememberRemote(commodity, mandi?.id, period.id, district) {
        mandi?.let { KisaanApi.insights(commodity.apiId, it.id, period.id, district.lat, district.lon, originLabel) }
    }
    val next = forecast.data
    val info = insights.data
    val select: (String) -> Unit = { mandiId = it; scrub = null }

    KmPage(
        "Mandi Prices",
        "Prices, outlook and advice",
        actions = {
            CircleAction(Icons.Rounded.NotificationsActive, "Price alerts", badge = true, onClick = onOpenAlerts)
        },
        showNavInset = false,
    ) {
        OfflineBanner()

        // Controls: commodity, mandi, period
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Commodity.entries.forEach { c ->
                ChoiceChip(c.label.substringBefore(" ("), c == commodity, { commodity = c; scrub = null }, accent = c.color.darken())
            }
        }
        if (mandi != null) {
            KmDropdown(
                "Mandi", mandiList, mandi, { select(it.id) },
                { m ->
                    listOfNotNull(
                        m.name,
                        m.distanceKm?.let { "${it.roundToInt()} km" },
                        if (!m.forecastAvailable) "history only" else null,
                    ).joinToString(" · ")
                },
                leading = Icons.Rounded.Storefront,
            )
        } else if (!mandis.loading && mandis.error == null) {
            InfoBanner(text = "No mandi has reported ${commodity.label.lowercase()} prices recently.", icon = Icons.Rounded.Info, color = Warning)
        }
        SegmentedControl(Periods.map { it.label }, periodIdx, { periodIdx = it; scrub = null }, accent = commodity.color.darken())

        // 1. Summary and key numbers
        if (info == null) {
            if (mandi != null || mandis.loading || mandis.error != null) {
                RemotePlaceholder(if (mandis.error != null) mandis else insights, "the summary", height = 160.dp)
            }
        } else {
            AnimatedVisibility(next?.isStale == true) {
                InfoBanner(
                    title = "Price data may be stale",
                    text = next?.let { "The latest price for ${it.mandiName} is from ${it.dataAsOf.long()} (${it.daysSinceLatest} days ago)." }.orEmpty(),
                    icon = Icons.Rounded.History, color = Danger,
                )
            }
            SummaryCard(info, commodity)
            KpiGrid(info.kpis, period.short, mandi?.forecastAvailable == true)
        }

        // 2. History with the forecast panel
        val hist = history.data
        SectionHeader("Price history")
        if (hist == null) {
            if (mandi != null) RemotePlaceholder(history, "price history", height = 260.dp)
        } else {
            HistoryCard(hist, next, commodity, period, scrub) { scrub = it }
        }

        // 3. Next market day
        SectionHeader("Next market day")
        when {
            mandi != null && !mandi.forecastAvailable -> InfoBanner(
                title = "No forecast for ${mandi.name}",
                text = "This mandi has not reported often enough lately to forecast its next price.",
                icon = Icons.Rounded.Info, color = Warning,
            )
            next == null -> if (mandi != null) RemotePlaceholder(forecast, "the forecast", height = 180.dp)
            else -> OutlookCard(next, commodity)
        }

        // 3b. Months ahead: 1, 3, 6, 12-month outlook
        SectionHeader("Months ahead")
        val outlook = longRange.data
        if (outlook == null) {
            if (mandi != null) RemotePlaceholder(longRange, "the months-ahead outlook", height = 200.dp)
        } else {
            LongRangeCard(outlook, commodity)
        }

        // 4. What it means: advice and context
        if (info != null && info.insights.isNotEmpty()) {
            SectionHeader("What this means")
            InsightList(info.insights, select)
        }

        // 5. Mandis around the user
        if (info != null && mandi != null) NearbyTable(info, mandi.id, commodity, period.short, select)
    }
}

@Composable
private fun HistoryCard(
    hist: HistoryDto,
    next: ForecastDto?,
    commodity: Commodity,
    period: Period,
    scrub: Int?,
    onScrub: (Int?) -> Unit,
) {
    val points = remember(hist) { hist.points.map { ChartPoint(day(it.date), it.price, it.flagged) } }
    val trend = remember(hist) { hist.trend.map { ChartPoint(day(it.date), it.price) } }
    val chartForecast = remember(next) {
        next?.let { ChartForecast(it.forecast.median, it.forecast.lower, it.forecast.upper, it.movement?.moveLower, it.movement?.moveUpper) }
    }
    val summary = hist.summary
    val formatter = if (period.id == "1y") monthYear else dayMonth

    KmCard {
        val sel = scrub
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                when {
                    sel != null && sel < points.size -> {
                        val p = hist.points[sel]
                        Eyebrow(if (p.flagged) "Excluded · ${p.date.long()}" else p.date.long(), if (p.flagged) Danger else InkMuted)
                        Text("Rs ${p.price.grouped()}", style = MaterialTheme.typography.headlineSmall, color = if (p.flagged) Danger else Ink)
                        Text(
                            when {
                                p.flagged -> "Entry error · not used"
                                p.correctedFrom != null -> "Corrected from Rs ${p.correctedFrom.grouped()} (entry error)"
                                else -> "per 40 kg · ${hist.mandiName}"
                            },
                            style = MaterialTheme.typography.bodySmall, color = InkMuted,
                        )
                    }
                    sel != null && next != null -> {
                        Eyebrow("Next market day", commodity.color.darken())
                        Text("Rs ${next.forecast.median.grouped()}", style = MaterialTheme.typography.headlineSmall, color = commodity.color.darken())
                        Text(
                            next.movement?.let { "If it moves: Rs ${it.moveLower.grouped()} – ${it.moveUpper.grouped()}" } ?: "per 40 kg",
                            style = MaterialTheme.typography.bodySmall, color = InkMuted,
                        )
                    }
                    else -> {
                        Eyebrow("Tap the chart to read any report")
                        Text(
                            "${hist.from.short()} – ${hist.to.short()}",
                            style = MaterialTheme.typography.titleSmall, color = Ink,
                        )
                        Text("Rs per 40 kg · ${hist.mandiName}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                }
            }
            if (sel == null) summary?.changePct?.let { DeltaPill(it) }
        }
        Spacer(Modifier.height(10.dp))
        if (points.isEmpty()) {
            Text("${hist.mandiName} reported no ${commodity.label.lowercase()} prices between ${hist.from.long()} and ${hist.to.long()}.", style = MaterialTheme.typography.bodyMedium, color = InkSoft)
        } else {
            PriceHistoryChart(
                points = points,
                trend = trend,
                forecast = chartForecast,
                fromDay = day(hist.from),
                toDay = day(hist.to),
                color = commodity.color,
                selected = scrub,
                onScrub = onScrub,
                dayLabel = { LocalDate.ofEpochDay(it).format(formatter) },
                valueLabel = { "Rs %,d".format(it.roundToInt()) },
                modifier = Modifier.fillMaxWidth().height(240.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            LegendDot(Ink.copy(alpha = 0.45f), "Daily price")
            LegendDot(commodity.color, "${hist.trendWindowDays}-day average")
            if (chartForecast != null) {
                LegendDot(commodity.color.darken(), "Expected next", hollow = true)
                LegendDot(commodity.color.copy(alpha = 0.45f), "Likely range if it moves")
            }
            if ((summary?.excludedCount ?: 0) > 0) LegendDot(Danger, "Entry error", hollow = true)
        }
    }
}

/** Slightly darker variant of an accent for text on light backgrounds. */
fun Color.darken(f: Float = 0.78f) = Color(red * f, green * f, blue * f, alpha)

@Composable
fun PriceAlertsScreen(onBack: () -> Unit) {
    var showSheet by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val rules = rememberRemote(Unit) { Sync.loadAlertRules() }
    val triggered = rememberRemote(Unit) { Sync.loadNotifications() }
    fun act(block: suspend () -> Unit) {
        scope.launch { error = runCatching { block() }.exceptionOrNull()?.message }
    }

    KmPage("Price alerts", "Notifications for your mandis", onBack = onBack) {
        OfflineBanner()
        KmCard(padding = 8.dp) {
            SettingRow(
                Icons.Rounded.NotificationsActive, "Alert notifications",
                if (AppState.pushEnabled) "Checked ${AlertWorker.label(Session.alertIntervalHours).lowercase()}" else "Off",
                trailing = {
                    KmSwitch(AppState.pushEnabled) {
                        AppState.pushEnabled = it
                        Session.notificationsEnabled = it
                    }
                },
            )
        }
        error?.let { InfoBanner(text = it, icon = Icons.Rounded.CloudOff, color = Danger) }
        SectionHeader("Active rules (${AppState.alertRules.count { it.enabled }})")
        if (AppState.alertRules.isEmpty()) {
            if (rules.error != null) RemotePlaceholder(rules, "alert rules", height = 80.dp)
            else KmCard { Text("No rules yet. Add one to be told when a mandi price rises, falls, or looks unusual.", color = InkMuted) }
        }
        AppState.alertRules.forEach { r ->
            val (label, icon, color) = when (r.kind) {
                AlertKind.PRICE_SPIKE -> Triple("Rise ≥ ${r.thresholdPct}% within 30 days", Icons.Rounded.NorthEast, Success)
                AlertKind.PRICE_DROP -> Triple("Fall ≥ ${r.thresholdPct}% within 30 days", Icons.Rounded.SouthEast, Danger)
                AlertKind.ANOMALY -> Triple("Price outside the expected range", Icons.Rounded.CrisisAlert, Warning)
            }
            KmCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Monogram(r.commodity.short.take(1), r.commodity.color, size = 42.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.commodity.label, style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(r.mandi, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                    KmSwitch(r.enabled) { on -> act { Sync.setAlertRuleEnabled(r, on) } }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(label, color, icon = icon)
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Rounded.DeleteOutline, "Delete", tint = InkMuted, modifier = Modifier.clip(CircleShape).clickable { act { Sync.deleteAlertRule(r) } }.padding(4.dp))
                }
            }
        }
        SecondaryButton("Add alert rule", { showSheet = true }, Modifier.fillMaxWidth(), Icons.Rounded.Add)

        SectionHeader("Recently triggered")
        if (AppState.notices.isEmpty()) {
            if (triggered.error != null) RemotePlaceholder(triggered, "alerts", height = 80.dp)
            else KmCard { Text("Nothing has triggered yet. Rules are checked against every new AMIS report.", color = InkMuted) }
        }
        AppState.notices.forEach { n ->
            KmCard {
                Row(verticalAlignment = Alignment.Top) {
                    IconBadge(Icons.Rounded.Bolt, Wheat, size = 36.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(n.title, style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(n.body, style = MaterialTheme.typography.bodySmall, color = InkSoft)
                        Text(n.time, style = MaterialTheme.typography.labelSmall, color = InkMuted, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
    }

    if (showSheet) {
        AddAlertSheet(onDismiss = { showSheet = false }) { commodity, mandiId, kind, threshold ->
            showSheet = false
            act {
                Sync.addAlertRule(commodity, mandiId, kind, threshold)
                AlertWorker.runNow(context)
            }
        }
    }
}

@Composable
private fun AddAlertSheet(onDismiss: () -> Unit, onSave: (Commodity, String, AlertKind, Int) -> Unit) {
    var commodity by remember { mutableStateOf(Commodity.WHEAT) }
    var mandiId by remember(commodity) { mutableStateOf<String?>(null) }
    var kind by remember { mutableStateOf(AlertKind.PRICE_SPIKE) }
    var threshold by remember { mutableFloatStateOf(10f) }
    val district = AppState.district
    val mandis = rememberRemote(commodity, district) { KisaanApi.mandis(commodity.apiId, district.lat, district.lon) }
    val list = mandis.data.orEmpty()
    val mandi = list.firstOrNull { it.id == mandiId } ?: list.firstOrNull()
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Paper, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("New price alert", style = MaterialTheme.typography.titleLarge, color = Ink)
            FieldLabel("Commodity")
            Row(Modifier.offset(y = (-10).dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Commodity.entries.forEach { c -> ChoiceChip(c.label.substringBefore(" ("), c == commodity, { commodity = c }, accent = c.color.darken()) }
            }
            if (mandi != null) {
                KmDropdown("Mandi", list, mandi, { mandiId = it.id },
                    { m -> listOfNotNull(m.name, m.distanceKm?.let { "${it.roundToInt()} km" }).joinToString(" · ") }, leading = Icons.Rounded.Storefront)
            } else {
                RemotePlaceholder(mandis, "mandis", height = 56.dp)
            }
            FieldLabel("Trigger")
            SegmentedControl(listOf("Rise", "Fall", "Unusual"), listOf(AlertKind.PRICE_SPIKE, AlertKind.PRICE_DROP, AlertKind.ANOMALY).indexOf(kind),
                { kind = listOf(AlertKind.PRICE_SPIKE, AlertKind.PRICE_DROP, AlertKind.ANOMALY)[it] }, modifier = Modifier.offset(y = (-10).dp))
            if (kind != AlertKind.ANOMALY) {
                LabeledSlider("Threshold", "${threshold.toInt()}%", threshold, { threshold = it }, 3f..25f, minLabel = "3%", maxLabel = "25%")
            } else {
                Text("Fires when a new report falls outside the range forecast for it (8 in 10 reports land inside).", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
            PrimaryButton("Save alert", onClick = { mandi?.let { onSave(commodity, it.id, kind, threshold.toInt()) } },
                enabled = mandi != null, icon = Icons.Rounded.Check)
        }
    }
}

@Preview(showBackground = true, heightDp = 2200)
@Composable
private fun ForecastPreview() = KisaanMadadTheme { ForecastScreen {} }


@Preview(showBackground = true, heightDp = 1400)
@Composable
private fun AlertsPreview() = KisaanMadadTheme { PriceAlertsScreen {} }
