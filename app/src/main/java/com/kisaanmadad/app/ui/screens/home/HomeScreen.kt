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
import com.kisaanmadad.app.navigation.Routes
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*

@Composable
fun HomeScreen(onNavigate: (String) -> Unit) {
    val district = AppState.district
    val mandi = remember(district) { Mandis.firstOrNull { it.district == district.name } ?: Mandis[1] }
    val forecasts = remember(mandi) { Commodity.entries.associateWith { ForecastEngine.forecast(it, mandi, 30) } }
    val weather = remember(district) { IrrigationEngine.weekWeather(district) }
    val today = weather.first()
    val et0Today = remember(district) { IrrigationEngine.penmanMonteith(today, district) }
    val plan = remember(district, AppState.nasaPowerAvailable, AppState.offlineMode) {
        IrrigationEngine.plan(district, IrrigatedCrop.WHEAT, GrowthStage.DEVELOPMENT, AppState.jurisdictionHa, IrrigationMethod.FLOOD, 450.0, AppState.nasaPowerAvailable && !AppState.offlineMode)
    }
    val recs = remember(district) {
        RecommendationEngine.rank(RecommendationInput(district, Season.RABI, 11, 1000.0, WaterAvailability.MEDIUM, CriteriaWeights()))
    }
    val totalExpenses = AppState.expenses.sumOf { it.amount }
    val revenue = FinanceEngine.revenue(8_250.0, ForecastEngine.latestPrice(Commodity.WHEAT))
    val margin = (revenue - totalExpenses) / revenue * 100
    val unread = AppState.notices.count { it.unread }
    val nextIrrigation = plan.days.firstOrNull { it.irrigate }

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
                        if (AppState.offlineMode) "Cached" else "Live",
                        if (AppState.offlineMode) WarningSoft else Forest100,
                        Color.White.copy(alpha = 0.12f),
                        icon = if (AppState.offlineMode) Icons.Rounded.CloudOff else Icons.Rounded.CloudDone,
                    )
                }
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${today.tMax.toInt()}°", color = Color.White, fontSize = 56.sp, fontWeight = FontWeight.Bold, lineHeight = 56.sp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.padding(bottom = 8.dp)) {
                        Text("Sunny, clear skies", color = Color.White, style = MaterialTheme.typography.titleMedium)
                        Text("Low ${today.tMin.toInt()}° · ${today.date}", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Rounded.WbSunny, null, tint = Wheat, modifier = Modifier.size(54.dp).padding(bottom = 6.dp))
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.10f)).padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    HeroMetric(Icons.Rounded.Opacity, "${today.rhMean.toInt()}%", "Humidity")
                    HeroMetric(Icons.Rounded.Air, "${today.windU2} m/s", "Wind u₂")
                    HeroMetric(Icons.Rounded.LightMode, "${today.solarRs}", "Rs MJ/m²")
                    HeroMetric(Icons.Rounded.WaterDrop, "${et0Today.one()} mm", "ET₀ today")
                }
                Spacer(Modifier.height(10.dp))
                Text("Source: NASA POWER · ${district.lat}°N, ${district.lon}°E · updated ${AppState.lastSync}", color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.bodySmall)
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
                val f = forecasts.getValue(c)
                MarketCard(c, f) { onNavigate(Routes.FORECAST) }
            }
        }

        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            // ---------- Modules ----------
            SectionHeader("Decision modules")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModuleTile("Price\nForecast", "${Commodity.COTTON.label.substringBefore(" ")} ${"%+.1f".format(forecasts.getValue(Commodity.COTTON).changePct)}% · 30d", Icons.AutoMirrored.Rounded.ShowChart, KmBrush.forecast, Modifier.weight(1f)) { onNavigate(Routes.FORECAST) }
                ModuleTile("Crop\nAdvisor", "Top pick: ${recs.first().crop.name} ${recs.first().score.toInt()}", Icons.Rounded.Grass, KmBrush.crops, Modifier.weight(1f)) { onNavigate(Routes.CROPS) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModuleTile("Irrigation\nPlanner", "Next: ${nextIrrigation?.weather?.label ?: "No need"} · ${plan.weeklyEtc.one()} mm", Icons.Rounded.WaterDrop, KmBrush.irrigation, Modifier.weight(1f)) { onNavigate(Routes.IRRIGATION) }
                ModuleTile("Financial\nPlanner", "Gross margin ${margin.one()}%", Icons.Rounded.Savings, KmBrush.finance, Modifier.weight(1f)) { onNavigate(Routes.FINANCE) }
            }

            // ---------- Water plan ----------
            SectionHeader("This week's water plan", "Schedule", onAction = { onNavigate(Routes.IRRIGATION) })
            KmCard(onClick = { onNavigate(Routes.IRRIGATION) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Eyebrow("Gross requirement · wheat (development)")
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
                    LegendDot(Water.copy(alpha = 0.45f), "Daily ETc (mm)")
                }
            }

            // ---------- Recommendations ----------
            SectionHeader("Rabi suitability · ${district.name}", "Details", onAction = { onNavigate(Routes.CROPS) })
            KmCard {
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
                StatTile("Projected revenue", revenue.pkrCompact(), Modifier.weight(1f), Icons.Rounded.TrendingUp, Leaf, "Wheat @ mandi rate")
                StatTile("Tracked costs", totalExpenses.pkrCompact(), Modifier.weight(1f), Icons.Rounded.ReceiptLong, Clay, "${AppState.expenses.size} entries")
            }

            // ---------- Data provenance ----------
            KmCard(color = Forest50, border = Forest100) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Hub, null, tint = Forest600, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Data sources", style = MaterialTheme.typography.titleSmall, color = Ink, modifier = Modifier.weight(1f))
                    Text("Manage", style = MaterialTheme.typography.labelLarge, color = Forest600, modifier = Modifier.clickable { onNavigate(Routes.DATA_SYNC) })
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SourceChip("PAMRA", true)
                    SourceChip("AMIS", true)
                    SourceChip("NASA POWER", AppState.nasaPowerAvailable && !AppState.offlineMode)
                    SourceChip("FAO-56", true)
                }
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
private fun MarketCard(c: Commodity, f: ForecastSeries, onClick: () -> Unit) {
    KmCard(Modifier.width(196.dp), onClick = onClick, padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Monogram(c.short.take(1), c.color, size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(c.label.substringBefore(" ("), style = MaterialTheme.typography.titleSmall, color = Ink)
                Text("per 40 kg", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Rs ${f.current.grouped()}", style = MaterialTheme.typography.titleLarge, color = Ink)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            DeltaPill(f.changePct)
            Spacer(Modifier.width(6.dp))
            Text("30d median", style = MaterialTheme.typography.bodySmall, color = InkMuted)
        }
        Spacer(Modifier.height(10.dp))
        Sparkline(f.history.takeLast(30) + f.median, c.color, Modifier.fillMaxWidth().height(44.dp))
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

@Composable
private fun SourceChip(name: String, ok: Boolean) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(Paper).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(if (ok) Success else Warning))
        Spacer(Modifier.width(5.dp))
        Text(name, style = MaterialTheme.typography.labelSmall, color = InkSoft)
    }
}

// =============================================================================================
// Notifications centre (price alerts, irrigation reminders, system events)
// =============================================================================================

@Composable
fun NotificationsScreen(onBack: () -> Unit) {
    var filter by remember { mutableIntStateOf(0) }
    val filters = listOf("All", "Price", "Irrigation", "System")
    val items = AppState.notices.filter {
        when (filter) {
            1 -> it.type == NoticeType.PRICE
            2 -> it.type == NoticeType.IRRIGATION
            3 -> it.type == NoticeType.SYSTEM || it.type == NoticeType.RECOMMENDATION
            else -> true
        }
    }
    KmPage(
        "Notifications",
        "${AppState.notices.count { it.unread }} unread",
        onBack = onBack,
        actions = {
            TextButton(onClick = {
                val copy = AppState.notices.map { it.copy(unread = false) }
                AppState.notices.clear(); AppState.notices.addAll(copy)
            }) { Text("Mark all read", color = Forest600) }
        },
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            filters.forEachIndexed { i, f -> ChoiceChip(f, filter == i, { filter = i }) }
        }
        if (items.isEmpty()) {
            KmCard { Text("Nothing here yet.", color = InkMuted) }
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
