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

    val nasaOk = AppState.nasaPowerAvailable && !AppState.offlineMode
    val areaHa = area.toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0
    val plan = remember(crop, stage, areaHa, method, discharge, nasaOk, district) {
        IrrigationEngine.plan(district, crop, stage, areaHa, method, discharge.toDouble(), nasaOk)
    }
    val day = plan.days[selectedDay]

    KmPage("Irrigation Planner", "FAO-56 · weekly regional schedule", showNavInset = false, actions = {
        CircleAction(Icons.Rounded.Cloud, "NASA POWER data", onClick = onOpenWeather)
    }) {
        OfflineBanner()

        // ---------- ET0 method status (graceful degradation, Sec. 6.4.2) ----------
        KmCard(color = if (nasaOk) LeafSoft.copy(alpha = 0.6f) else WarningSoft, border = if (nasaOk) Leaf.copy(alpha = 0.25f) else Warning.copy(alpha = 0.3f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(if (nasaOk) Icons.Rounded.SatelliteAlt else Icons.Rounded.Thermostat, if (nasaOk) Leaf else Warning, bg = Paper)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(plan.method.label, style = MaterialTheme.typography.titleSmall, color = Ink)
                    Text(
                        if (nasaOk) "Full NASA POWER inputs: Rs, T, RH, u₂ · ${plan.method.equation}"
                        else "Wind/humidity unavailable — temperature-based estimate · ${plan.method.equation}",
                        style = MaterialTheme.typography.bodySmall, color = InkSoft
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            KmDivider()
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Text("Simulate NASA POWER outage", style = MaterialTheme.typography.bodySmall, color = InkSoft, modifier = Modifier.weight(1f))
                KmSwitch(!AppState.nasaPowerAvailable) { AppState.nasaPowerAvailable = !it }
            }
        }

        // ---------- Inputs ----------
        KmCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Tune, Water)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Crop & command area", style = MaterialTheme.typography.titleMedium, color = Ink)
                    Text("${district.name} · ${district.lat}°N ${district.lon}°E", style = MaterialTheme.typography.bodySmall, color = InkMuted)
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${stage.label} (${stage.days}) · FAO-56 crop coefficient", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.weight(1f))
                StatusPill("Kc = ${"%.2f".format(plan.kc)}", WaterDeep)
            }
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
            Eyebrow("Gross water requirement · next 7 days", Color.White.copy(alpha = 0.7f))
            Text(plan.weeklyM3.m3Compact(), color = Color.White, style = MaterialTheme.typography.headlineLarge)
            Text("${plan.events} irrigation event(s) · ${plan.weeklyHours.one()} h of canal flow", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassStat("ET₀", "${plan.weeklyEt0.one()} mm", Modifier.weight(1f))
                GlassStat("ETc", "${plan.weeklyEtc.one()} mm", Modifier.weight(1f))
                GlassStat("Net need", "${plan.weeklyNetMm.one()} mm", Modifier.weight(1f))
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
                                d.irrigate -> "Irrigate — soil-water trigger reached"
                                d.effectiveRain > 0 -> "Rain expected — ${d.effectiveRain.one()} mm effective"
                                else -> "No irrigation — soil reserve adequate"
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
                        DetailBox(Icons.Rounded.Water, d.grossM3.m3Compact(), "Gross volume", Water, Modifier.weight(1f))
                        DetailBox(Icons.Rounded.Schedule, "${d.hours.one()} h", "Flow duration", Violet, Modifier.weight(1f))
                        DetailBox(Icons.Rounded.WbTwilight, windowText(d.hours), "Window", WheatDeep, Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(14.dp))
                KmDivider()
                Spacer(Modifier.height(8.dp))
                KeyValueRow("Tmax / Tmin", "${d.weather.tMax.one()}° / ${d.weather.tMin.one()}°C")
                KeyValueRow("Relative humidity", if (nasaOk) "${d.weather.rhMean.toInt()}%" else "— (missing)", if (nasaOk) Ink else Warning)
                KeyValueRow("Wind speed u₂", if (nasaOk) "${d.weather.windU2} m/s" else "— (missing)", if (nasaOk) Ink else Warning)
                KeyValueRow("Solar radiation Rs", "${d.weather.solarRs} MJ/m²/day")
                KeyValueRow("Precipitation", "${d.weather.precipMm} mm")
                KmDivider()
                KeyValueRow("ET₀ (${if (nasaOk) "Penman-Monteith" else "Hargreaves"})", "${"%.2f".format(d.et0)} mm/day", bold = true)
                KeyValueRow("ETc = ${"%.2f".format(plan.kc)} × ET₀", "${"%.2f".format(d.etc)} mm/day", Water, bold = true)
                KeyValueRow("Net irrigation need", "${"%.2f".format(d.netMm)} mm")
            }
        }

        // ---------- Weekly ETc chart ----------
        KmCard {
            Text("Crop water demand (ETc, mm/day)", style = MaterialTheme.typography.titleSmall, color = Ink)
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
                        Text("ETc ${"%.1f".format(d.etc)} mm", style = MaterialTheme.typography.bodyMedium, color = Ink)
                        Text("ET₀ ${"%.1f".format(d.et0)} mm", style = MaterialTheme.typography.bodySmall, color = InkMuted)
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

        // ---------- Methodology ----------
        SectionHeader("Methodology")
        if (nasaOk) {
            FormulaCard(
                "FAO-56 Penman-Monteith (Eq. 5.2)",
                "ET₀ = [0.408Δ(Rn − G) + γ·900/(T+273)·u₂(es − ea)]\n      / [Δ + γ(1 + 0.34u₂)]",
                "Δ slope of vapour-pressure curve · Rn net radiation · G soil heat flux · γ psychrometric constant · u₂ wind at 2 m · (es − ea) vapour-pressure deficit.",
                accent = Water,
            )
        } else {
            FormulaCard(
                "Hargreaves-Samani fallback (Eq. 5.3)",
                "ET₀ = 0.0023 · Ra · (Tmean + 17.8) · √(Tmax − Tmin)",
                "Ra extraterrestrial radiation (as equivalent evaporation) from latitude & day of year. Used when NASA POWER wind/humidity are unavailable.",
                accent = Warning,
            )
        }
        FormulaCard(
            "Crop evapotranspiration (Eq. 5.4)",
            "ETc = Kc × ET₀   ·   V = ETc(mm) × 10 × A(ha) / η",
            "Gross volume V in m³ over area A with application efficiency η (${method.label}: ${(method.efficiency * 100).toInt()}%). Duration = V / (discharge × 101.94 m³/h per cusec).",
            accent = WaterDeep,
        )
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
// NASA POWER meteorological data viewer
// =============================================================================================

@Composable
fun WeatherScreen(onBack: () -> Unit) {
    val district = AppState.district
    val days = remember(district) { IrrigationEngine.weekWeather(district) }
    val nasaOk = AppState.nasaPowerAvailable && !AppState.offlineMode
    val ra = IrrigationEngine.extraterrestrialRadiation(district.lat, days.first().dayOfYear)

    KmPage("Climate data", "NASA POWER · daily, 0.5° grid", onBack = onBack) {
        OfflineBanner()
        GradientCard(KmBrush.irrigation) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow("${district.name} district centroid", Color.White.copy(alpha = 0.7f))
                    Text("${district.lat}°N, ${district.lon}°E", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                    Text("Elevation ${district.elevationM} m · Ra ${ra.one()} MJ/m²/day", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
                }
                Icon(Icons.Rounded.SatelliteAlt, null, tint = Color.White, modifier = Modifier.size(42.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text("Tmax trend (7 days)", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
            Sparkline(days.map { it.tMax.toFloat() }, Color.White, Modifier.fillMaxWidth().height(60.dp))
        }

        SectionHeader("Parameters")
        KmCard {
            ParamRow("T2M_MAX / T2M_MIN", "Air temperature at 2 m", true)
            ParamRow("ALLSKY_SFC_SW_DWN", "Solar radiation Rs", true)
            ParamRow("PRECTOTCORR", "Corrected precipitation", true)
            ParamRow("RH2M", "Relative humidity at 2 m", nasaOk)
            ParamRow("WS2M", "Wind speed at 2 m", nasaOk)
        }
        if (!nasaOk) {
            InfoBanner(
                title = "Partial feed",
                text = "Humidity and wind are missing, so irrigation uses the Hargreaves-Samani fallback until the full feed is restored.",
                icon = Icons.Rounded.Warning, color = Warning,
            )
        }

        SectionHeader("7-day series")
        days.forEach { d ->
            KmCard(padding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(62.dp)) {
                        Text(d.label, style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(d.date, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                    Icon(if (d.precipMm > 2) Icons.Rounded.Umbrella else if (d.solarRs < 15) Icons.Rounded.Cloud else Icons.Rounded.WbSunny, null, tint = if (d.precipMm > 2) Teal else Wheat, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${d.tMax.toInt()}° / ${d.tMin.toInt()}°", style = MaterialTheme.typography.titleMedium, color = Ink)
                        Text("Rs ${d.solarRs} · P ${d.precipMm} mm", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(if (nasaOk) "${d.rhMean.toInt()}% RH" else "RH —", style = MaterialTheme.typography.bodySmall, color = if (nasaOk) InkSoft else Warning)
                        Text(if (nasaOk) "${d.windU2} m/s" else "u₂ —", style = MaterialTheme.typography.bodySmall, color = if (nasaOk) InkSoft else Warning)
                    }
                }
            }
        }
        Text(
            "Note: NASA POWER's ~0.5° × 0.5° resolution can smooth localised micro-climates. Values are regional estimates for planning.",
            style = MaterialTheme.typography.bodySmall, color = InkMuted
        )
    }
}

@Composable
private fun ParamRow(code: String, desc: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (ok) Success else Warning, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(code, style = MaterialTheme.typography.labelLarge, color = Ink)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = InkMuted)
        }
        Text(if (ok) "Available" else "Missing", style = MaterialTheme.typography.labelMedium, color = if (ok) Success else Warning)
    }
}

@Preview(showBackground = true, heightDp = 2600)
@Composable
private fun IrrigationPreview() = KisaanMadadTheme { IrrigationScreen {} }

@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun WeatherPreview() = KisaanMadadTheme { WeatherScreen {} }
