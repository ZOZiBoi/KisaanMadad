package com.kisaanmadad.app.ui.screens.irrigation

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.kisaanmadad.app.data.*
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*
import kotlin.math.roundToInt

// =============================================================================================
// Irrigation scheduling (SRS 4.2.3, Use case 4.4)
// =============================================================================================

@Composable
fun IrrigationScreen(onOpenWeather: () -> Unit) {
    val district = AppState.district
    var crop by remember { mutableStateOf(IrrigatedCrop.WHEAT) }
    var stage by remember { mutableStateOf(GrowthStage.DEVELOPMENT) }
    var area by remember { mutableStateOf(AppState.jurisdictionHa.toInt().toString()) }
    var method by remember { mutableStateOf(IrrigationMethod.FLOOD) }
    var discharge by remember { mutableFloatStateOf(450f) }
    var selectedDay by remember { mutableIntStateOf(0) }

    val weatherState = rememberWeather(district)
    val weekDays = remember(weatherState.data) { weatherState.data?.let { IrrigationEngine.weatherDays(it.days) }.orEmpty() }
    if (weekDays.isEmpty()) {
        KmPage("Irrigation Planner", "This week's water schedule", showNavInset = false) {
            OfflineBanner()
            KmCard { RemotePlaceholder(weatherState, "the weather forecast") }
        }
        return
    }
    val inputsOn = AppState.nasaPowerAvailable && !AppState.offlineMode
    val areaHa = area.toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0
    val plan = remember(crop, stage, areaHa, method, discharge, inputsOn, district, weekDays) {
        IrrigationEngine.plan(district, crop, stage, areaHa, method, discharge.toDouble(), weekDays, inputsOn)
    }
    val day = plan.days[selectedDay.coerceIn(0, plan.days.lastIndex)]

    KmPage("Irrigation Planner", "This week's water schedule", showNavInset = false, actions = {
        CircleAction(Icons.Rounded.Cloud, "Weather", onClick = onOpenWeather)
    }) {
        OfflineBanner()

        // ---------- Inputs ----------
        KmCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Tune, Water)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Crop & command area", style = MaterialTheme.typography.titleMedium, color = Ink)
                    Text("${district.name} district", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
            }
            Spacer(Modifier.height(14.dp))
            FieldLabel("Crop")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IrrigatedCrop.entries.forEach { c -> ChoiceChip(c.label, c == crop, { crop = c }, accent = Water) }
            }
            Spacer(Modifier.height(14.dp))
            FieldLabel("Growth stage")
            SegmentedControl(GrowthStage.entries.map { it.label.substringBefore("-").substringBefore(" ") }, stage.ordinal, { stage = GrowthStage.entries[it] }, accent = WaterDeep)
            Spacer(Modifier.height(10.dp))
            Text("${stage.label} · ${stage.days.replace(" d", " days")} after sowing", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KmTextField(area, { v -> if (v.all(Char::isDigit) && v.length <= 7) area = v }, "Command area", Modifier.weight(1f), suffix = "ha", keyboardType = KeyboardType.Number)
                KmDropdown("Method", IrrigationMethod.entries, method, { method = it }, { "${it.label} · ${(it.efficiency * 100).toInt()}%" }, Modifier.weight(1.2f))
            }
            Spacer(Modifier.height(12.dp))
            LabeledSlider("Canal / outlet discharge", "${discharge.toInt()} cusec", discharge, { discharge = it }, 25f..1000f, accent = Water, minLabel = "25", maxLabel = "1,000 cusec")
        }

        // ---------- Weekly summary ----------
        GradientCard(KmBrush.irrigation) {
            Eyebrow("Water needed · next 7 days", Color.White.copy(alpha = 0.7f))
            Text(plan.weeklyM3.m3Compact(), color = Color.White, style = MaterialTheme.typography.headlineLarge)
            Text("${plan.events} irrigation event(s) · ${plan.weeklyHours.one()} h of canal flow", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassStat("Crop uses", "${plan.weeklyEtc.one()} mm", Modifier.weight(1f))
                GlassStat("Rain helps", "${plan.days.sumOf { it.effectiveRain }.one()} mm", Modifier.weight(1f))
                GlassStat("To apply", "${plan.weeklyNetMm.one()} mm", Modifier.weight(1f))
            }
        }

        // ---------- Day picker ----------
        SectionHeader("Daily schedule")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            plan.days.forEachIndexed { i, d ->
                val sel = i == selectedDay
                Column(
                    Modifier
                        .width(58.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (sel) Water else Paper)
                        .border(1.dp, if (sel) Water else Line, RoundedCornerShape(18.dp))
                        .clickable { selectedDay = i }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(d.weather.label, style = MaterialTheme.typography.labelMedium, color = if (sel) Color.White.copy(alpha = 0.8f) else InkMuted)
                    Text(d.weather.date.substringBefore(" "), style = MaterialTheme.typography.titleLarge, color = if (sel) Color.White else Ink)
                    Spacer(Modifier.height(4.dp))
                    Icon(
                        when {
                            d.irrigate -> Icons.Rounded.WaterDrop
                            d.weather.precipMm > 2 -> Icons.Rounded.Umbrella
                            else -> Icons.Rounded.WbSunny
                        },
                        null,
                        tint = when {
                            sel -> Color.White
                            d.irrigate -> Water
                            d.weather.precipMm > 2 -> Teal
                            else -> Wheat
                        },
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        AnimatedContent(selectedDay, label = "day") { idx ->
            val d = plan.days[idx]
            KmCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${d.weather.label}, ${d.weather.date}", style = MaterialTheme.typography.titleMedium, color = Ink)
                        Text(
                            when {
                                d.irrigate -> "Irrigate: the soil is drying out"
                                d.effectiveRain > 0 -> "Rain expected: ${d.effectiveRain.one()} mm reaches the crop"
                                else -> "No irrigation needed"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (d.irrigate) Water else InkMuted
                        )
                    }
                    StatusPill(if (d.irrigate) "IRRIGATE" else "HOLD", if (d.irrigate) Water else InkSoft, icon = if (d.irrigate) Icons.Rounded.WaterDrop else Icons.Rounded.PauseCircle)
                }
                if (d.irrigate) {
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DetailBox(Icons.Rounded.Water, d.grossM3.m3Compact(), "Water", Water, Modifier.weight(1f))
                        DetailBox(Icons.Rounded.Schedule, "${d.hours.one()} h", "Flow duration", Violet, Modifier.weight(1f))
                        DetailBox(Icons.Rounded.WbTwilight, windowText(d.hours), "Window", WheatDeep, Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(14.dp))
                KmDivider()
                Spacer(Modifier.height(8.dp))
                KeyValueRow("Weather", "${d.weather.tMax.roundToInt()}° / ${d.weather.tMin.roundToInt()}°" + if (d.weather.condition.isNotEmpty()) " · ${d.weather.condition}" else "")
                KeyValueRow("Rain", "${d.weather.precipMm.one()} mm")
                KeyValueRow("Crop water use", "${d.etc.one()} mm", Water, bold = true)
            }
        }

        // ---------- Weekly ETc chart ----------
        KmCard {
            Text("Daily crop water use (mm)", style = MaterialTheme.typography.titleSmall, color = Ink)
            Spacer(Modifier.height(12.dp))
            BarChart(
                values = plan.days.map { it.etc.toFloat() },
                labels = plan.days.map { it.weather.label },
                colors = listOf(Water),
                highlight = setOf(selectedDay),
                valueLabels = plan.days.map { "%.1f".format(it.etc) },
                modifier = Modifier.fillMaxWidth().height(150.dp),
            )
        }

        // ---------- Schedule list ----------
        SectionHeader("Week at a glance")
        KmCard(padding = 0.dp) {
            plan.days.forEachIndexed { i, d ->
                Row(
                    Modifier.fillMaxWidth().clickable { selectedDay = i }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.width(64.dp)) {
                        Text(d.weather.label, style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(d.weather.date, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Uses ${"%.1f".format(d.etc)} mm", style = MaterialTheme.typography.bodyMedium, color = Ink)
                        Text("${d.weather.tMax.roundToInt()}°" + if (d.weather.condition.isNotEmpty()) " · ${d.weather.condition}" else "", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                    if (d.irrigate) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(d.grossM3.m3Compact(), style = MaterialTheme.typography.titleSmall, color = Water)
                            Text("${d.hours.one()} h", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                        }
                    } else {
                        Text(if (d.effectiveRain > 0) "Rain" else "—", style = MaterialTheme.typography.labelLarge, color = if (d.effectiveRain > 0) Teal else InkMuted)
                    }
                }
                if (i < plan.days.lastIndex) KmDivider()
            }
        }
    }
}

private fun windowText(hours: Double): String {
    val start = 6
    val end = (start + hours).toInt()
    return if (hours > 18) "${(hours / 24).one()} days" else "06:00–${(end % 24).toString().padStart(2, '0')}:00"
}

@Composable
private fun GlassStat(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.14f)).padding(12.dp)) {
        Text(label, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
        Text(value, color = Color.White, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun DetailBox(icon: ImageVector, value: String, label: String, tint: Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.08f)).padding(10.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(6.dp))
        Text(value, style = MaterialTheme.typography.titleSmall, color = Ink, maxLines = 1)
        Text(label, style = MaterialTheme.typography.bodySmall, color = InkMuted)
    }
}

// =============================================================================================
// District weather: Open-Meteo forecast and NASA POWER recent observations
// =============================================================================================

@Composable
fun WeatherScreen(onBack: () -> Unit) {
    val district = AppState.district
    val state = rememberWeather(district)
    val w = state.data

    KmPage("Weather", "Today, this week and the last month", onBack = onBack) {
        OfflineBanner()
        if (w == null) {
            KmCard { RemotePlaceholder(state, "the weather forecast") }
            return@KmPage
        }
        val days = IrrigationEngine.weatherDays(w.days)
        GradientCard(KmBrush.irrigation) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow("${district.name} district", Color.White.copy(alpha = 0.7f))
                    Text("${w.current.tempC?.let { "%.0f".format(it) } ?: "—"}° · ${w.current.condition ?: "—"}", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                    days.firstOrNull()?.let { today ->
                        Text("High ${today.tMax.roundToInt()}° · Low ${today.tMin.roundToInt()}°", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Icon(weatherIcon(w.current.weatherCode, w.current.isDay), null, tint = Color.White, modifier = Modifier.size(42.dp))
            }
            if (days.size > 1) {
                Spacer(Modifier.height(14.dp))
                Text("Daily high, next ${days.size} days", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                Sparkline(days.map { it.tMax.toFloat() }, Color.White, Modifier.fillMaxWidth().height(60.dp))
            }
        }
        if (w.stale) {
            InfoBanner(
                title = "Showing the last saved forecast",
                text = "The forecast service did not respond; values are from the most recent successful update.",
                icon = Icons.Rounded.Warning, color = Warning,
            )
        }

        w.recent?.let { r ->
            SectionHeader("Last ${r.days} days")
            KmCard {
                KeyValueRow("Rain", "${r.rainMm.one()} mm (usually ${r.rainNormalMm.one()} mm)")
                KeyValueRow("Average temperature", "${r.tempMeanC.one()}°C (${signed(r.tempAnomalyC)}°C vs usual)")
            }
        }

        SectionHeader("${days.size}-day forecast")
        w.days.zip(days).forEach { (raw, d) ->
            KmCard(padding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(62.dp)) {
                        Text(d.label, style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(d.date, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                    Icon(weatherIcon(raw.weatherCode), null, tint = if (d.precipMm > 2) Teal else Wheat, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${d.tMax.toInt()}° / ${d.tMin.toInt()}° · ${d.condition}", style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(
                            "Rain ${d.precipMm.one()} mm" + (raw.precipProbability?.let { " · ${it.toInt()}% chance" } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = InkMuted,
                        )
                    }
                }
            }
        }
        Text(
            "Forecasts cover the district as a whole and can miss local showers.",
            style = MaterialTheme.typography.bodySmall, color = InkMuted
        )
    }
}

@Preview(showBackground = true, heightDp = 2600)
@Composable
private fun IrrigationPreview() = KisaanMadadTheme { IrrigationScreen {} }

@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun WeatherPreview() = KisaanMadadTheme { WeatherScreen {} }
