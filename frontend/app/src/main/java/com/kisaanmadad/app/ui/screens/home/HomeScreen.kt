package com.kisaanmadad.app.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kisaanmadad.app.data.*
import com.kisaanmadad.app.data.remote.CompareRowDto
import com.kisaanmadad.app.data.remote.KisaanApi
import com.kisaanmadad.app.navigation.Routes
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun HomeScreen(onNavigate: (String) -> Unit) {
    val district = AppState.district
    // Market pulse: latest AMIS report and 6-month change at the nearest mandi with a current
    // report (straight-line from the district centre).
    val pulse = Commodity.entries.associateWith { c -> rememberRemote(c, district) { KisaanApi.compare(c.apiId, "6m", district.lat, district.lon) } }
    val weatherState = rememberWeather(district)
    val forecast = weatherState.data
    val weekDays = remember(forecast) { forecast?.let { IrrigationEngine.weatherDays(it.days) }.orEmpty() }
    val today = weekDays.firstOrNull()
    val plan = remember(district, weekDays, AppState.nasaPowerAvailable, AppState.offlineMode) {
        if (weekDays.isEmpty()) null
        else IrrigationEngine.plan(district, IrrigatedCrop.WHEAT, GrowthStage.DEVELOPMENT, AppState.jurisdictionHa, IrrigationMethod.FLOOD, 450.0, weekDays, AppState.nasaPowerAvailable && !AppState.offlineMode)
    }
    val et0Today = plan?.days?.firstOrNull()?.et0
    val cropContext = rememberRemote(district) { loadCropContext(district) }
    val recs = remember(cropContext.data) {
        cropContext.data?.let { ctx ->
            RecommendationEngine.rank(RecommendationInput(district, Season.RABI, 11, 1000.0, WaterAvailability.MEDIUM, CriteriaWeights(), ctx.rabi, ctx.nearestMandiKm))
        }.orEmpty()
    }
    // Alerts, expenses and the planner's mandi rate come from the server (cached for offline use).
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        runCatching { Sync.loadNotifications() }
        runCatching { Sync.loadExpenses() }
        // Show any alert triggered since the last background check (each is shown once).
        AlertWorker.runNow(appContext)
    }
    LaunchedEffect(district, FinancePlan.commodity, FinancePlan.mandiId) {
        if (FinancePlan.livePrice == null) runCatching { FinancePlan.loadPrice(district) }
    }
    val totalExpenses = AppState.expenses.sumOf { it.amount }
    val revenue = FinancePlan.revenue
    val margin = revenue?.takeIf { it > 0 }?.let { (it - totalExpenses) / it * 100 }
    val unread = AppState.notices.count { it.unread }
    val nextIrrigation = plan?.days?.firstOrNull { it.irrigate }

    Column(
        Modifier
            .fillMaxSize()
            .background(Backdrop)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
    ) {
        // ---------- Header ----------
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(46.dp).clip(CircleShape).background(KmBrush.hero).clickable { onNavigate(Routes.SETTINGS) },
                contentAlignment = Alignment.Center
            ) {
                Text(initials(AppState.name), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Assalam-o-Alaikum,", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                Text(AppState.name, style = MaterialTheme.typography.titleMedium, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            CircleAction(Icons.Rounded.Notifications, "Notifications", badge = unread > 0) { onNavigate(Routes.NOTIFICATIONS) }
            Spacer(Modifier.width(8.dp))
            CircleAction(Icons.Rounded.Settings, "Settings") { onNavigate(Routes.SETTINGS) }
        }

        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            OfflineBanner()

            // ---------- Hero: district weather ----------
            GradientCard(KmBrush.hero, onClick = { onNavigate(Routes.WEATHER) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusPill("${district.name} · Rabi planning", Color.White, Color.White.copy(alpha = 0.16f), icon = Icons.Rounded.LocationOn)
                    Spacer(Modifier.weight(1f))
                    StatusPill(
                        if (AppState.offlineMode || AppState.servedFromCache || forecast?.stale == true) "Cached" else "Live",
                        if (AppState.offlineMode || AppState.servedFromCache || forecast?.stale == true) WarningSoft else Forest100,
                        Color.White.copy(alpha = 0.12f),
                        icon = if (AppState.offlineMode || AppState.servedFromCache || forecast?.stale == true) Icons.Rounded.CloudOff else Icons.Rounded.CloudDone,
                    )
                }
                Spacer(Modifier.height(18.dp))
                val now = forecast?.current
                if (forecast == null || now == null || today == null) {
                    Text(
                        if (weatherState.loading) "Loading the forecast…" else "Weather unavailable · tap to retry",
                        color = Color.White, style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.clickable(enabled = !weatherState.loading) { weatherState.retry() },
                    )
                    Spacer(Modifier.height(10.dp))
                } else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("${now.tempC?.roundToInt() ?: "—"}°", color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Bold, lineHeight = 56.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.padding(bottom = 8.dp).weight(1f)) {
                            Text(now.condition ?: "—", color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Text("High ${today.tMax.roundToInt()}° · Low ${today.tMin.roundToInt()}° · ${today.date}", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(weatherIcon(now.weatherCode, now.isDay), null, tint = Wheat, modifier = Modifier.size(54.dp).padding(bottom = 6.dp))
                    }
                    Spacer(Modifier.height(18.dp))
                    val rainToday = forecast.days.firstOrNull()
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.10f)).padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        HeroMetric(Icons.Rounded.Opacity, now.rhPct?.let { "${it.roundToInt()}%" } ?: "—", "Humidity")
                        HeroMetric(Icons.Rounded.Air, now.windU2?.let { "${it.one()} m/s" } ?: "—", "Wind")
                        HeroMetric(Icons.Rounded.Umbrella, "${(rainToday?.precipMm ?: 0.0).one()} mm", rainToday?.precipProbability?.let { "Rain · ${it.roundToInt()}%" } ?: "Rain today")
                        HeroMetric(Icons.Rounded.WaterDrop, et0Today?.let { "${it.one()} mm" } ?: "—", "Crops lose")
                    }
                    Spacer(Modifier.height(10.dp))
                    forecast.recent?.let { r ->
                        Text(
                            "Last ${r.days} days: ${r.rainMm.roundToInt()} mm rain (usually ${r.rainNormalMm.roundToInt()} mm), ${abs(r.tempAnomalyC).one()}°C ${if (r.tempAnomalyC >= 0) "warmer" else "cooler"} than usual",
                            color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    if (forecast.stale) {
                        Text("Showing the last saved forecast", color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // ---------- Priority alert ----------
            AppState.notices.firstOrNull { it.unread && it.type == NoticeType.PRICE }?.let { n ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Paper)
                        .border(1.dp, Danger.copy(alpha = 0.25f), RoundedCornerShape(20.dp))
                        .clickable { onNavigate(Routes.NOTIFICATIONS) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconBadge(Icons.Rounded.NotificationsActive, Danger, size = 42.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(n.title, style = MaterialTheme.typography.titleSmall, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(n.body, style = MaterialTheme.typography.bodySmall, color = InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = InkMuted)
                }
            }

            // ---------- Market pulse ----------
            SectionHeader("Market pulse", "Forecasts", onAction = { onNavigate(Routes.FORECAST) })
        }
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Commodity.entries.forEach { c ->
                val rows = pulse.getValue(c).data
                val row = rows?.filter { it.current && it.distanceKm != null }?.minByOrNull { it.distanceKm!! }
                    ?: rows?.maxByOrNull { it.reportCount }
                MarketCard(c, row, pulse.getValue(c).error != null) { onNavigate(Routes.FORECAST) }
            }
        }

        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            // ---------- Modules ----------
            SectionHeader("Decision modules")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModuleTile("Mandi\nPrices", "Prices and outlook", Icons.AutoMirrored.Rounded.ShowChart, KmBrush.forecast, Modifier.weight(1f)) { onNavigate(Routes.FORECAST) }
                ModuleTile("Crop\nAdvisor", recs.firstOrNull()?.let { "Top pick: ${it.crop.name} ${it.score.toInt()}" } ?: "Rank crops by district", Icons.Rounded.Grass, KmBrush.crops, Modifier.weight(1f)) { onNavigate(Routes.CROPS) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModuleTile("Irrigation\nPlanner", plan?.let { "Next: ${nextIrrigation?.weather?.label ?: "No need"} · ${it.weeklyEtc.one()} mm" } ?: "Waiting for forecast", Icons.Rounded.WaterDrop, KmBrush.irrigation, Modifier.weight(1f)) { onNavigate(Routes.IRRIGATION) }
                ModuleTile("Financial\nPlanner", margin?.let { "Gross margin ${it.one()}%" } ?: "Revenue, costs, loans", Icons.Rounded.Savings, KmBrush.finance, Modifier.weight(1f)) { onNavigate(Routes.FINANCE) }
            }

            // ---------- Water plan ----------
            SectionHeader("This week's water plan", "Schedule", onAction = { onNavigate(Routes.IRRIGATION) })
            if (plan == null) KmCard { RemotePlaceholder(weatherState, "the weather forecast", height = 120.dp) }
            else             KmCard(onClick = { onNavigate(Routes.IRRIGATION) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Eyebrow("Water needed this week · wheat")
                        Text(plan.weeklyM3.m3Compact(), style = MaterialTheme.typography.headlineSmall, color = Ink)
                        Text("${AppState.jurisdictionHa.grouped()} ha command area · ${plan.method.label.substringBefore(" (")}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                    IconBadge(Icons.Rounded.Water, Water, size = 46.dp, iconSize = 24.dp)
                }
                Spacer(Modifier.height(14.dp))
                BarChart(
                    values = plan.days.map { it.etc.toFloat() },
                    labels = plan.days.map { it.weather.label },
                    colors = listOf(Water),
                    highlight = plan.days.mapIndexedNotNull { i, d -> if (d.irrigate) i else null }.toSet().ifEmpty { plan.days.indices.toSet() },
                    modifier = Modifier.fillMaxWidth().height(110.dp),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LegendDot(Water, "Irrigation day")
                    LegendDot(Water.copy(alpha = 0.45f), "Daily crop water use")
                }
            }

            // ---------- Recommendations ----------
            SectionHeader("Rabi suitability · ${district.name}", "Details", onAction = { onNavigate(Routes.CROPS) })
            if (recs.isEmpty()) RemotePlaceholder(cropContext, "crop suitability", height = 120.dp)
            else KmCard {
                recs.take(3).forEachIndexed { i, r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Monogram(r.crop.name.take(2), r.crop.color, size = 40.dp)
                        Spacer(Modifier.width(12.dp))
                        ProgressRow(r.crop.name, r.score.toFloat() / 100f, r.crop.color, "${r.score.toInt()}/100", Modifier.weight(1f))
                    }
                    if (i < 2) {
                        Spacer(Modifier.height(10.dp)); KmDivider(); Spacer(Modifier.height(10.dp))
                    }
                }
            }

            // ---------- Finance snapshot ----------
            SectionHeader("Financial snapshot", "Open", onAction = { onNavigate(Routes.FINANCE) })
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Projected revenue", revenue?.pkrCompact() ?: "—", Modifier.weight(1f), Icons.Rounded.TrendingUp, Leaf, "${FinancePlan.commodity.label.substringBefore(" (")} @ ${FinancePlan.mandiName.ifBlank { "mandi" }} rate")
                StatTile("Tracked costs", totalExpenses.pkrCompact(), Modifier.weight(1f), Icons.Rounded.ReceiptLong, Clay, "${AppState.expenses.size} entries")
            }
        }
    }
}

private fun initials(name: String) = name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }

@Composable
private fun HeroMetric(icon: ImageVector, value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(4.dp))
        Text(value, color = Color.White, style = MaterialTheme.typography.labelLarge)
        Text(label, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun MarketCard(c: Commodity, row: CompareRowDto?, failed: Boolean, onClick: () -> Unit) {
    KmCard(Modifier.width(196.dp), onClick = onClick, padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Monogram(c.short.take(1), c.color, size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(c.label.substringBefore(" ("), style = MaterialTheme.typography.titleSmall, color = Ink)
                Text(
                    row?.let { r -> r.name + (r.distanceKm?.let { " · ${it.toInt()} km" } ?: "") } ?: "per 40 kg",
                    style = MaterialTheme.typography.bodySmall, color = InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        if (row == null) {
            Text(if (failed) "Couldn't load" else "Loading…", style = MaterialTheme.typography.bodyMedium, color = InkMuted, modifier = Modifier.height(96.dp))
            return@KmCard
        }
        Text("Rs ${row.latest.price.grouped()}", style = MaterialTheme.typography.titleLarge, color = Ink)
        Text("per 40 kg · ${LocalDate.parse(row.latest.date).format(DateTimeFormatter.ofPattern("d MMM"))}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            row.periodChangePct?.let { DeltaPill(it) }
            Spacer(Modifier.width(6.dp))
            Text(if (row.periodChangePct != null) "6 months" else "1 report in 6M", style = MaterialTheme.typography.bodySmall, color = InkMuted)
        }
        Spacer(Modifier.height(10.dp))
        if (row.sparkline.size > 1) Sparkline(row.sparkline, c.color, Modifier.fillMaxWidth().height(44.dp))
    }
}

@Composable
private fun ModuleTile(title: String, subtitle: String, icon: ImageVector, brush: Brush, modifier: Modifier, onClick: () -> Unit) {
    GradientCard(brush, modifier.height(150.dp), onClick = onClick, padding = 16.dp) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.weight(1f))
        Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, lineHeight = 19.sp)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// =============================================================================================
// Notifications centre (price alerts, irrigation reminders, system events)
// =============================================================================================

@Composable
fun NotificationsScreen(onBack: () -> Unit) {
    var filter by remember { mutableIntStateOf(0) }
    val filters = listOf("All", "Unread")
    val scope = rememberCoroutineScope()
    val load = rememberRemote(Unit) { Sync.loadNotifications() }
    val items = AppState.notices.filter { filter == 0 || it.unread }
    KmPage(
        "Notifications",
        "${AppState.notices.count { it.unread }} unread",
        onBack = onBack,
        actions = {
            TextButton(onClick = { scope.launch { runCatching { Sync.markAllRead() } } }) { Text("Mark all read", color = Forest600) }
        },
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            filters.forEachIndexed { i, f -> ChoiceChip(f, filter == i, { filter = i }) }
        }
        if (items.isEmpty()) {
            if (load.data == null && load.error != null) RemotePlaceholder(load, "notifications", height = 120.dp)
            else KmCard { Text("No alerts yet. Add a price alert rule from Mandi Prices → Price alerts; you'll be notified when one triggers.", color = InkMuted) }
        }
        items.forEach { n ->
            val (icon, color) = when (n.type) {
                NoticeType.PRICE -> Icons.AutoMirrored.Rounded.ShowChart to Wheat
                NoticeType.IRRIGATION -> Icons.Rounded.WaterDrop to Water
                NoticeType.RECOMMENDATION -> Icons.Rounded.Grass to Leaf
                NoticeType.SYSTEM -> Icons.Rounded.Sync to InkSoft
            }
            KmCard(color = if (n.unread) Paper else Paper.copy(alpha = 0.6f)) {
                Row(verticalAlignment = Alignment.Top) {
                    IconBadge(icon, color, size = 42.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(n.title, style = MaterialTheme.typography.titleSmall, color = Ink, modifier = Modifier.weight(1f))
                            if (n.unread) Box(Modifier.size(8.dp).clip(CircleShape).background(Danger))
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(n.body, style = MaterialTheme.typography.bodySmall, color = InkSoft)
                        Spacer(Modifier.height(8.dp))
                        Text(n.time, style = MaterialTheme.typography.labelSmall, color = InkMuted)
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, heightDp = 1800)
@Composable
private fun HomePreview() = KisaanMadadTheme { HomeScreen {} }

@Preview(showBackground = true, heightDp = 900)
@Composable
private fun NotificationsPreview() = KisaanMadadTheme { NotificationsScreen {} }
