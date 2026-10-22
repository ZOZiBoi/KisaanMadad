@file:OptIn(ExperimentalMaterial3Api::class)

package com.kisaanmadad.app.ui.screens.forecast

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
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
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*
import kotlin.math.abs

// =============================================================================================
// Price forecast (SRS 4.2.1, Use case 4.2)
// =============================================================================================

@Composable
fun ForecastScreen(onOpenInsights: () -> Unit, onOpenAlerts: () -> Unit) {
    var commodity by remember { mutableStateOf(Commodity.WHEAT) }
    var mandi by remember { mutableStateOf(Mandis.firstOrNull { it.district == AppState.district.name } ?: Mandis[1]) }
    var horizonIdx by remember { mutableIntStateOf(2) }
    val horizon = listOf(7, 14, 30)[horizonIdx]
    val series = remember(commodity, mandi, horizon) { ForecastEngine.forecast(commodity, mandi, horizon) }
    var scrub by remember { mutableStateOf<Int?>(null) }
    val metric = ForecastEngine.benchmarks(commodity).last()

    KmPage(
        "Price Forecast",
        "CNN-LSTM · probabilistic 30-day outlook",
        actions = {
            CircleAction(Icons.Rounded.NotificationsActive, "Price alerts", badge = true, onClick = onOpenAlerts)
            Spacer(Modifier.width(8.dp))
            CircleAction(Icons.Rounded.Insights, "Model insights", onClick = onOpenInsights)
        },
        showNavInset = false,
    ) {
        OfflineBanner()
        AnimatedVisibility(AppState.offlineMode) {
            InfoBanner(
                title = "Price history may be stale",
                text = "Connect to refresh the cached PAMRA/AMIS series before relying on this forecast.",
                icon = Icons.Rounded.History, color = Danger,
                action = "Retry sync", onAction = { AppState.offlineMode = false },
            )
        }

        // Commodity selector
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Commodity.entries.forEach { c ->
                val sel = c == commodity
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (sel) c.soft else Paper)
                        .border(if (sel) 2.dp else 1.dp, if (sel) c.color else Line, RoundedCornerShape(18.dp))
                        .clickable { commodity = c; scrub = null }
                        .padding(12.dp),
                ) {
                    Monogram(c.short.take(1), c.color, size = 30.dp)
                    Spacer(Modifier.height(8.dp))
                    Text(c.label.substringBefore(" ("), style = MaterialTheme.typography.titleSmall, color = Ink)
                    Text(c.label.substringAfter("(", "Grain").removeSuffix(")"), style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
            }
        }

        KmDropdown("Mandi (wholesale market)", Mandis, mandi, { mandi = it; scrub = null }, { it.name }, leading = Icons.Rounded.Storefront)
        SegmentedControl(listOf("7 days", "14 days", "30 days"), horizonIdx, { horizonIdx = it; scrub = null }, accent = commodity.color.darken())

        // Main chart card
        KmCard {
            val total = series.history.size + series.median.size
            val sel = scrub
            val isFuture = sel != null && sel >= series.history.size
            val shownValue = when {
                sel == null -> series.end
                sel < series.history.size -> series.history[sel]
                else -> series.median[sel - series.history.size]
            }
            val dayOffset = if (sel == null) horizon else sel - (series.history.size - 1)
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Eyebrow(
                        when {
                            sel == null -> "Median forecast · day +$horizon"
                            dayOffset > 0 -> "Forecast · day +$dayOffset"
                            dayOffset == 0 -> "Today"
                            else -> "Observed · day $dayOffset"
                        }
                    )
                    Text("Rs ${shownValue.grouped()}", style = MaterialTheme.typography.headlineMedium, color = Ink)
                    Text("per 40 kg · ${mandi.name}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
                DeltaPill(((shownValue - series.current) / series.current) * 100f)
            }
            if (isFuture) {
                val i = sel!! - series.history.size
                Spacer(Modifier.height(6.dp))
                Text("95% interval: Rs ${series.lower[i].grouped()} – ${series.upper[i].grouped()}", style = MaterialTheme.typography.labelMedium, color = commodity.color.darken())
            }
            Spacer(Modifier.height(14.dp))
            ForecastChart(
                history = series.history,
                median = series.median,
                lower = series.lower,
                upper = series.upper,
                color = commodity.color,
                selected = scrub,
                onScrub = { scrub = it },
                modifier = Modifier.fillMaxWidth().height(230.dp),
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LegendDot(Ink, "Observed")
                LegendDot(commodity.color, "Median", dashed = true)
                LegendDot(commodity.color.copy(alpha = 0.3f), "95% interval")
            }
            Spacer(Modifier.height(6.dp))
            Text("Tip: drag across the chart to inspect any day (total ${total} points).", style = MaterialTheme.typography.bodySmall, color = InkMuted)
        }

        // Threshold alert (SRS 4.2.1-4)
        if (series.changePct >= 10f) {
            InfoBanner(
                title = "Short-term spike detected (+${series.changePct.one()}%)",
                text = "Median exceeds your 10% alert threshold for ${commodity.label}. A push notification has been queued for subscribed officers.",
                icon = Icons.Rounded.NotificationsActive, color = Danger,
                action = "Manage alerts", onAction = onOpenAlerts,
            )
        } else if (series.changePct <= -5f) {
            InfoBanner(
                title = "Downward pressure (${series.changePct.one()}%)",
                text = "Consider procurement or storage interventions to stabilise farm-gate prices.",
                icon = Icons.Rounded.TrendingDown, color = Warning,
            )
        }

        // Stats
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile("Current", "Rs ${series.current.grouped()}", Modifier.weight(1f), Icons.Rounded.Today, Ink, "Latest PAMRA close")
            StatTile("Median +${horizon}d", "Rs ${series.end.grouped()}", Modifier.weight(1f), Icons.AutoMirrored.Rounded.ShowChart, commodity.color.darken(), "%+.1f%% vs today".format(series.changePct), if (series.changePct >= 0) Success else Danger)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile("Lower bound", "Rs ${series.lower.last().grouped()}", Modifier.weight(1f), Icons.Rounded.SouthEast, Clay, "2.5th percentile")
            StatTile("Upper bound", "Rs ${series.upper.last().grouped()}", Modifier.weight(1f), Icons.Rounded.NorthEast, Leaf, "97.5th percentile")
        }

        // Risk & uncertainty
        KmCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Uncertainty & risk", style = MaterialTheme.typography.titleMedium, color = Ink, modifier = Modifier.weight(1f))
                val risk = when {
                    series.bandWidthPct > 18 -> "High" to Danger
                    series.bandWidthPct > 10 -> "Moderate" to Warning
                    else -> "Low" to Success
                }
                StatusPill("${risk.first} risk", risk.second)
            }
            Spacer(Modifier.height(14.dp))
            ProgressRow("Interval width at horizon", (series.bandWidthPct / 30f), commodity.color, "±${(series.bandWidthPct / 2).one()}%")
            Spacer(Modifier.height(12.dp))
            ProgressRow("Model accuracy (100 − MAPE)", ((100 - metric.mape) / 100).toFloat(), Leaf, "${(100 - metric.mape).one()}%")
            Spacer(Modifier.height(12.dp))
            ProgressRow("Daily volatility (σ)", (commodity.volatility * 60).toFloat(), Clay, "${(commodity.volatility * 100).one()}%")
        }

        // Weekly checkpoints table
        SectionHeader("Forecast checkpoints")
        KmCard(padding = 0.dp) {
            Row(Modifier.fillMaxWidth().background(Forest50).padding(horizontal = 16.dp, vertical = 10.dp)) {
                TableHead("Horizon", 1f); TableHead("Median", 1.1f); TableHead("95% interval", 1.6f)
            }
            listOf(7, 14, 21, 30).filter { it <= horizon }.ifEmpty { listOf(horizon) }.forEach { d ->
                val i = d - 1
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Day +$d", style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.weight(1f))
                    Text("Rs ${series.median[i].grouped()}", style = MaterialTheme.typography.titleSmall, color = Ink, modifier = Modifier.weight(1.1f))
                    Text("${series.lower[i].grouped()} – ${series.upper[i].grouped()}", style = MaterialTheme.typography.bodySmall, color = InkSoft, modifier = Modifier.weight(1.6f))
                }
                KmDivider()
            }
        }

        // Cross-mandi comparison
        SectionHeader("Across Punjab mandis")
        KmCard {
            val rows = Mandis.map { m -> m to ForecastEngine.forecast(commodity, m, 30) }.sortedByDescending { it.second.current }
            rows.forEachIndexed { idx, (m, f) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { mandi = m; scrub = null }.padding(vertical = 8.dp)) {
                    Text("${idx + 1}", style = MaterialTheme.typography.labelLarge, color = InkMuted, modifier = Modifier.width(22.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.name, style = MaterialTheme.typography.titleSmall, color = if (m == mandi) commodity.color.darken() else Ink)
                        Text("${m.district} district", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                    Sparkline(f.history.takeLast(20) + f.median, commodity.color, Modifier.width(64.dp).height(28.dp), fill = false, strokeWidth = 1.5.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(78.dp)) {
                        Text("Rs ${f.current.grouped()}", style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text("%+.1f%%".format(f.changePct), style = MaterialTheme.typography.labelMedium, color = if (f.changePct >= 0) Success else Danger)
                    }
                }
                if (idx < rows.lastIndex) KmDivider()
            }
        }

        // Model card
        GradientCard(KmBrush.hero, onClick = onOpenInsights) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Psychology, null, tint = Wheat, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("CNN-LSTM hybrid · v1.3", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text("Trained on PAMRA & AMIS daily prices, 2018–2023", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = Color.White)
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DarkMetric("MAPE", "${metric.mape}%", Modifier.weight(1f))
                DarkMetric("RMSE", "${metric.rmse}", Modifier.weight(1f))
                DarkMetric("MAE", "${metric.mae}", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun RowScope.TableHead(text: String, weight: Float) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = InkSoft, modifier = Modifier.weight(weight))
}

@Composable
private fun DarkMetric(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.10f)).padding(12.dp)) {
        Text(label, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
        Text(value, color = Color.White, style = MaterialTheme.typography.titleMedium)
    }
}

/** Slightly darker variant of an accent for text on light backgrounds. */
fun Color.darken(f: Float = 0.78f) = Color(red * f, green * f, blue * f, alpha)

// =============================================================================================
// Model insights — benchmark vs Prophet / ARIMA and pipeline explainer
// =============================================================================================

@Composable
fun ModelInsightsScreen(onBack: () -> Unit) {
    var commodity by remember { mutableStateOf(Commodity.WHEAT) }
    var metricIdx by remember { mutableIntStateOf(2) }
    val rows = ForecastEngine.benchmarks(commodity)
    val values = rows.map {
        when (metricIdx) { 0 -> it.rmse; 1 -> it.mae; else -> it.mape }.toFloat()
    }
    val best = rows.last()
    val arima = rows.first()

    KmPage("Model insights", "Benchmarking & methodology", onBack = onBack) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Commodity.entries.forEach { c -> ChoiceChip(c.label.substringBefore(" ("), c == commodity, { commodity = c }, accent = c.color.darken()) }
        }
        GradientCard(KmBrush.hero) {
            Eyebrow("Error reduction vs ARIMA", Color.White.copy(alpha = 0.65f))
            Text("−${((1 - best.mape / arima.mape) * 100).one()}% MAPE", color = Color.White, style = MaterialTheme.typography.headlineMedium)
            Text("CNN-LSTM ${best.mape}% vs ARIMA ${arima.mape}% on held-out ${commodity.label.lowercase()} prices", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
        }
        KmCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Model comparison", style = MaterialTheme.typography.titleMedium, color = Ink, modifier = Modifier.weight(1f))
                StatusPill("Lower is better", InkSoft)
            }
            Spacer(Modifier.height(12.dp))
            SegmentedControl(listOf("RMSE", "MAE", "MAPE %"), metricIdx, { metricIdx = it })
            Spacer(Modifier.height(16.dp))
            BarChart(
                values = values,
                labels = rows.map { it.model },
                colors = listOf(Clay, Water, Leaf),
                valueLabels = values.map { it.toString() },
                modifier = Modifier.fillMaxWidth().height(180.dp),
            )
        }
        KmCard(padding = 0.dp) {
            Row(Modifier.fillMaxWidth().background(Forest50).padding(horizontal = 16.dp, vertical = 10.dp)) {
                listOf("Model" to 1.4f, "RMSE" to 1f, "MAE" to 1f, "MAPE" to 1f).forEach { (t, w) ->
                    Text(t.uppercase(), style = MaterialTheme.typography.labelSmall, color = InkSoft, modifier = Modifier.weight(w))
                }
            }
            rows.forEach { r ->
                val isBest = r == best
                Row(Modifier.fillMaxWidth().background(if (isBest) LeafSoft.copy(alpha = 0.5f) else Color.Transparent).padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(r.model + if (isBest) " ★" else "", style = MaterialTheme.typography.titleSmall, color = Ink, modifier = Modifier.weight(1.4f))
                    Text("${r.rmse}", style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.weight(1f), fontWeight = if (isBest) FontWeight.Bold else FontWeight.Normal)
                    Text("${r.mae}", style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.weight(1f), fontWeight = if (isBest) FontWeight.Bold else FontWeight.Normal)
                    Text("${r.mape}%", style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.weight(1f), fontWeight = if (isBest) FontWeight.Bold else FontWeight.Normal)
                }
                KmDivider()
            }
        }

        SectionHeader("Inference pipeline")
        KmCard {
            val steps = listOf(
                Triple(Icons.Rounded.Dataset, "PAMRA & AMIS daily prices", "2018–2023 wholesale series per mandi"),
                Triple(Icons.Rounded.AutoFixHigh, "Linear interpolation", "Fills non-sequential gaps without breaking continuity"),
                Triple(Icons.Rounded.Tune, "Min-Max normalisation", "Scales values to [0, 1] for stable gradient descent"),
                Triple(Icons.Rounded.GridView, "1D-CNN layers", "Extract short-term shocks and local patterns"),
                Triple(Icons.Rounded.Memory, "LSTM layers", "Learn long-range temporal dependencies"),
                Triple(Icons.Rounded.Hub, "Dense output (30 steps)", "Point forecast for each future day"),
                Triple(Icons.Rounded.BlurOn, "Monte-Carlo dropout", "σ per step → upper / lower 95% bounds"),
            )
            steps.forEachIndexed { i, (icon, title, sub) ->
                Row {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        IconBadge(icon, if (i in 3..4) Forest600 else Water, size = 36.dp, iconSize = 18.dp)
                        if (i < steps.lastIndex) Box(Modifier.width(2.dp).height(22.dp).background(Line))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.padding(top = 2.dp)) {
                        Text(title, style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile("Training window", "6 years", Modifier.weight(1f), Icons.Rounded.DateRange, Water, "Daily resolution")
            StatTile("Hardware", "Tesla T4", Modifier.weight(1f), Icons.Rounded.Memory, Violet, "Cloud GPU")
        }
        InfoBanner(
            text = "Forecasts are decision aids. Exogenous shocks (policy changes, floods) can push prices outside the interval — review alongside market intelligence.",
            icon = Icons.Rounded.Info, color = Water,
        )
    }
}

// =============================================================================================
// Price alert rules (SRS 4.2.1-4: anomaly / 10% short-term increase push notifications)
// =============================================================================================

@Composable
fun PriceAlertsScreen(onBack: () -> Unit) {
    var showSheet by remember { mutableStateOf(false) }
    KmPage("Price alerts", "Push notifications for your markets", onBack = onBack) {
        KmCard(padding = 8.dp) {
            SettingRow(Icons.Rounded.NotificationsActive, "Push notifications", if (AppState.pushEnabled) "Enabled on this device" else "Disabled", trailing = { KmSwitch(AppState.pushEnabled) { AppState.pushEnabled = it } })
        }
        SectionHeader("Active rules (${AppState.alertRules.count { it.enabled }})")
        AppState.alertRules.forEachIndexed { i, r ->
            val (label, icon, color) = when (r.kind) {
                AlertKind.PRICE_SPIKE -> Triple("Rise ≥ ${r.thresholdPct}% within 30 days", Icons.Rounded.NorthEast, Success)
                AlertKind.PRICE_DROP -> Triple("Fall ≥ ${r.thresholdPct}% within 30 days", Icons.Rounded.SouthEast, Danger)
                AlertKind.ANOMALY -> Triple("Anomaly outside 95% band", Icons.Rounded.CrisisAlert, Warning)
            }
            KmCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Monogram(r.commodity.short.take(1), r.commodity.color, size = 42.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.commodity.label, style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(r.mandi, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                    KmSwitch(r.enabled) { AppState.alertRules[i] = r.copy(enabled = it) }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusPill(label, color, icon = icon)
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Rounded.DeleteOutline, "Delete", tint = InkMuted, modifier = Modifier.clip(CircleShape).clickable { AppState.alertRules.removeAt(i) }.padding(4.dp))
                }
            }
        }
        SecondaryButton("Add alert rule", { showSheet = true }, Modifier.fillMaxWidth(), Icons.Rounded.Add)

        SectionHeader("Recently triggered")
        AppState.notices.filter { it.type == NoticeType.PRICE }.forEach { n ->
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
        AddAlertSheet(onDismiss = { showSheet = false }) { rule ->
            AppState.alertRules.add(rule); showSheet = false
        }
    }
}

@Composable
private fun AddAlertSheet(onDismiss: () -> Unit, onSave: (PriceAlertRule) -> Unit) {
    var commodity by remember { mutableStateOf(Commodity.WHEAT) }
    var mandi by remember { mutableStateOf(Mandis[1]) }
    var kind by remember { mutableStateOf(AlertKind.PRICE_SPIKE) }
    var threshold by remember { mutableFloatStateOf(10f) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Paper, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("New price alert", style = MaterialTheme.typography.titleLarge, color = Ink)
            FieldLabel("Commodity")
            Row(Modifier.offset(y = (-10).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Commodity.entries.forEach { c -> ChoiceChip(c.label.substringBefore(" ("), c == commodity, { commodity = c }, accent = c.color.darken()) }
            }
            KmDropdown("Mandi", Mandis, mandi, { mandi = it }, { it.name }, leading = Icons.Rounded.Storefront)
            FieldLabel("Trigger")
            SegmentedControl(listOf("Rise", "Fall", "Anomaly"), kind.ordinal, { kind = AlertKind.entries[it] }, modifier = Modifier.offset(y = (-10).dp))
            if (kind != AlertKind.ANOMALY) {
                LabeledSlider("Threshold", "${threshold.toInt()}%", threshold, { threshold = it }, 3f..25f, minLabel = "3%", maxLabel = "25%")
            } else {
                Text("Fires when the observed price falls outside the model's 95% interval.", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
            PrimaryButton("Save alert", onClick = {
                onSave(PriceAlertRule(System.currentTimeMillis(), commodity, mandi.name, kind, threshold.toInt(), true))
            }, icon = Icons.Rounded.Check)
        }
    }
}

@Preview(showBackground = true, heightDp = 2200)
@Composable
private fun ForecastPreview() = KisaanMadadTheme { ForecastScreen({}, {}) }

@Preview(showBackground = true, heightDp = 1600)
@Composable
private fun InsightsPreview() = KisaanMadadTheme { ModelInsightsScreen {} }

@Preview(showBackground = true, heightDp = 1400)
@Composable
private fun AlertsPreview() = KisaanMadadTheme { PriceAlertsScreen {} }
