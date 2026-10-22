package com.kisaanmadad.app.ui.screens.crops

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kisaanmadad.app.data.*
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*
import kotlinx.coroutines.delay

private val loadingSteps = listOf(
    "Querying NASA POWER at district centroid…",
    "Matching FAO crop-calendar thresholds…",
    "Weighting mandi demand & proximity…",
    "Ranking candidates by suitability index…",
)

// =============================================================================================
// Crop recommendation (SRS 4.2.2, Use case 4.3)
// =============================================================================================

@Composable
fun CropRecommendationScreen(onOpenCrop: (String) -> Unit) {
    var district by remember { mutableStateOf(AppState.lastRecommendationInput?.district ?: AppState.district) }
    var season by remember { mutableStateOf(AppState.lastRecommendationInput?.season ?: Season.RABI) }
    var month by remember { mutableIntStateOf(AppState.lastRecommendationInput?.sowingMonth ?: 11) }
    var acres by remember { mutableStateOf((AppState.lastRecommendationInput?.landAcres ?: 1000.0).toInt().toString()) }
    var water by remember { mutableStateOf(AppState.lastRecommendationInput?.water ?: WaterAvailability.MEDIUM) }
    var weights by remember { mutableStateOf(AppState.lastRecommendationInput?.weights ?: CriteriaWeights()) }
    var showWeights by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(0) }

    fun input() = RecommendationInput(district, season, month, acres.toDoubleOrNull() ?: 0.0, water, weights)

    // Show the last (or a default) analysis immediately; "Run" recomputes with a loading sequence.
    val defaultInput = remember { input() }
    val defaultResults = remember { RecommendationEngine.rank(defaultInput) }
    LaunchedEffect(running) {
        if (running) {
            for (s in loadingSteps.indices) { step = s; delay(450) }
            val i = input()
            AppState.lastRecommendationInput = i
            AppState.lastRecommendation = RecommendationEngine.rank(i)
            running = false
        }
    }
    val results = AppState.lastRecommendation.ifEmpty { defaultResults }
    val ran: RecommendationInput? = AppState.lastRecommendationInput ?: defaultInput

    KmPage("Crop Advisor", "Multi-criteria suitability · MCDM", showNavInset = false) {
        OfflineBanner()

        // ---------- Inputs ----------
        KmCard(Modifier.animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Rounded.Tune, Leaf)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Planning parameters", style = MaterialTheme.typography.titleMedium, color = Ink)
                    Text("Land, location, season & water", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
            }
            Spacer(Modifier.height(16.dp))
            KmDropdown("District (Punjab)", Districts, district, { district = it }, { it.name }, leading = Icons.Rounded.LocationOn)
            Spacer(Modifier.height(14.dp))
            FieldLabel("Planting season")
            SegmentedControl(Season.entries.map { "${it.label} · ${it.window}" }, season.ordinal, {
                season = Season.entries[it]
                month = if (season == Season.RABI) 11 else 6
            }, accent = Leaf)
            Spacer(Modifier.height(14.dp))
            FieldLabel("Target sowing month")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MonthNames.forEachIndexed { i, m -> ChoiceChip(m, month == i + 1, { month = i + 1 }, accent = Leaf) }
            }
            Spacer(Modifier.height(14.dp))
            KmTextField(acres, { v -> if (v.all(Char::isDigit) && v.length <= 7) acres = v }, "Land under consideration", leading = Icons.Rounded.Landscape, suffix = "acres", keyboardType = KeyboardType.Number)
            Spacer(Modifier.height(14.dp))
            FieldLabel("Canal / groundwater availability")
            SegmentedControl(WaterAvailability.entries.map { it.label }, water.ordinal, { water = WaterAvailability.entries[it] }, accent = Water)
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { showWeights = !showWeights }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Balance, null, tint = Forest600, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Advanced: criteria weights", style = MaterialTheme.typography.labelLarge, color = Forest600, modifier = Modifier.weight(1f))
                Icon(if (showWeights) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Forest600)
            }
            AnimatedVisibility(showWeights) {
                val n = weights.normalized()
                Column {
                    LabeledSlider("α · Thermal suitability", "${(n.alpha * 100).toInt()}%", weights.alpha, { weights = weights.copy(alpha = it) }, 0f..1f, accent = Clay)
                    LabeledSlider("β · Precipitation / water", "${(n.beta * 100).toInt()}%", weights.beta, { weights = weights.copy(beta = it) }, 0f..1f, accent = Water)
                    LabeledSlider("γ · Market demand & proximity", "${(n.gamma * 100).toInt()}%", weights.gamma, { weights = weights.copy(gamma = it) }, 0f..1f, accent = Wheat)
                    LabeledSlider("δ · Planting-window fit", "${(n.delta * 100).toInt()}%", weights.delta, { weights = weights.copy(delta = it) }, 0f..1f, accent = Violet)
                    Text("Weights are normalised to sum to 100%.", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    TextButton(onClick = { weights = CriteriaWeights() }) { Text("Reset to tuned defaults", color = Forest600) }
                }
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton(
                if (running) loadingSteps[step] else "Run suitability analysis",
                onClick = { running = true },
                loading = running,
                icon = Icons.Rounded.AutoAwesome,
                container = Forest600,
                enabled = (acres.toDoubleOrNull() ?: 0.0) > 0,
            )
        }

        if (results.isNotEmpty() && ran != null && !running) {
            val temp = results.first().seasonTemp
            val avail = results.first().waterAvailableMm
            val rain = if (ran.season == Season.RABI) ran.district.rabiRainMm else ran.district.kharifRainMm

            // ---------- Climate snapshot ----------
            SectionHeader("Climate inputs · ${ran.district.name}")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MiniStat(Icons.Rounded.Thermostat, "${temp.one()}°C", "Season mean", Clay, Modifier.weight(1f))
                MiniStat(Icons.Rounded.Umbrella, "$rain mm", "Rainfall", Water, Modifier.weight(1f))
                MiniStat(Icons.Rounded.Water, "$avail mm", "Total water", Teal, Modifier.weight(1f))
            }
            Text(
                "NASA POWER climatology at ${ran.district.lat}°N, ${ran.district.lon}°E · canal allocation ${ran.water.canalMm} mm (${ran.water.label.lowercase()})",
                style = MaterialTheme.typography.bodySmall, color = InkMuted
            )

            // ---------- Top recommendation ----------
            val top = results.first()
            GradientCard(Brush.linearGradient(listOf(top.crop.color.copy(alpha = 0.95f), Forest800)), onClick = { onOpenCrop(top.crop.name) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        StatusPill("Top recommendation", Color.White, Color.White.copy(alpha = 0.18f), icon = Icons.Rounded.EmojiEvents)
                        Spacer(Modifier.height(10.dp))
                        Text(top.crop.name, color = Color.White, style = MaterialTheme.typography.headlineMedium)
                        Text("${top.crop.season.label} · sow ${MonthNames[top.crop.sowStart - 1]}–${MonthNames[top.crop.sowEnd - 1]} · harvest ${top.crop.harvest}", color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall)
                    }
                    ScoreRing(top.score.toFloat(), Color.White, size = 78.dp, label = "/ 100", textColor = Color.White, trackColor = Color.White.copy(alpha = 0.2f))
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CriterionChip("Thermal", top.wT, Modifier.weight(1f))
                    CriterionChip("Water", top.wP, Modifier.weight(1f))
                    CriterionChip("Market", top.wM, Modifier.weight(1f))
                    CriterionChip("Window", top.wD, Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                Text("Projected output: ${top.expectedOutputT.grouped()} t on ${ran.landAcres.grouped()} acres", color = Color.White, style = MaterialTheme.typography.labelLarge)
            }

            // ---------- Ranked list ----------
            SectionHeader("All candidates · ranked by Sc")
            results.forEachIndexed { i, r -> RankedCropCard(i + 1, r) { onOpenCrop(r.crop.name) } }

            val n = ran.weights.normalized()
            FormulaCard(
                "Suitability index (Eq. 5.1)",
                "Sc = αW_T + βW_P + γW_M + δW_D\n   = ${n.alpha.fmt()}·W_T + ${n.beta.fmt()}·W_P + ${n.gamma.fmt()}·W_M + ${n.delta.fmt()}·W_D",
                "W_T thermal fit to FAO optimal range · W_P water available vs crop need · W_M mandi demand & proximity · W_D sowing-window accuracy. Scores scaled to 0–100.",
                accent = Leaf,
            )
        }
    }
}

private fun Float.fmt() = "%.2f".format(this)

@Composable
private fun MiniStat(icon: androidx.compose.ui.graphics.vector.ImageVector, value: String, label: String, tint: Color, modifier: Modifier) {
    KmCard(modifier, padding = 12.dp) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(6.dp))
        Text(value, style = MaterialTheme.typography.titleSmall, color = Ink)
        Text(label, style = MaterialTheme.typography.bodySmall, color = InkMuted)
    }
}

@Composable
private fun CriterionChip(label: String, v: Double, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.14f)).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("${(v * 100).toInt()}", color = Color.White, style = MaterialTheme.typography.titleMedium)
        Text(label, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun RankedCropCard(rank: Int, r: CropScore, onClick: () -> Unit) {
    KmCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(if (rank == 1) Wheat else Forest50), contentAlignment = Alignment.Center) {
                Text("$rank", style = MaterialTheme.typography.labelLarge, color = if (rank == 1) Color.White else Forest700)
            }
            Spacer(Modifier.width(10.dp))
            Monogram(r.crop.name.take(2), r.crop.color, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.crop.name, style = MaterialTheme.typography.titleMedium, color = Ink)
                Text("Need ${r.crop.waterNeedMm} mm · ${r.crop.durationDays} days", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${r.score.toInt()}", style = MaterialTheme.typography.headlineSmall, color = scoreColor(r.score))
                Text("suitability", style = MaterialTheme.typography.labelSmall, color = InkMuted)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MicroBar("W_T", r.wT, Clay, Modifier.weight(1f))
            MicroBar("W_P", r.wP, Water, Modifier.weight(1f))
            MicroBar("W_M", r.wM, Wheat, Modifier.weight(1f))
            MicroBar("W_D", r.wD, Violet, Modifier.weight(1f))
        }
    }
}

@Composable
private fun MicroBar(label: String, v: Double, color: Color, modifier: Modifier) {
    Column(modifier) {
        Row {
            Text(label, style = MaterialTheme.typography.labelSmall, color = InkMuted, modifier = Modifier.weight(1f))
            Text("${(v * 100).toInt()}", style = MaterialTheme.typography.labelSmall, color = Ink)
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f))) {
            Box(Modifier.fillMaxWidth(v.toFloat().coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(50)).background(color))
        }
    }
}

private fun scoreColor(s: Double) = when {
    s >= 80 -> Success
    s >= 60 -> WheatDeep
    else -> Danger
}

// =============================================================================================
// Crop detail — criteria breakdown, FAO crop calendar, water balance, production estimate
// =============================================================================================

@Composable
fun CropDetailScreen(name: String, onBack: () -> Unit, onPlanIrrigation: () -> Unit, onPlanFinance: () -> Unit) {
    val input = AppState.lastRecommendationInput
        ?: RecommendationInput(AppState.district, Season.RABI, 11, 1000.0, WaterAvailability.MEDIUM, CriteriaWeights())
    val all = AppState.lastRecommendation.ifEmpty { RecommendationEngine.rank(input) }
    val r = all.firstOrNull { it.crop.name == name }
        ?: RecommendationEngine.rank(input.copy(season = CandidateCrops.firstOrNull { it.name == name }?.season ?: input.season)).firstOrNull { it.crop.name == name }
        ?: all.first()
    val c = r.crop
    val rank = all.indexOf(r) + 1
    val commodity = when (c.name) {
        "Wheat" -> Commodity.WHEAT
        "Cotton" -> Commodity.COTTON
        "Rice" -> Commodity.RICE
        else -> null
    }

    KmPage(c.name, "${input.district.name} · ${c.season.label} season", onBack = onBack) {
        GradientCard(Brush.linearGradient(listOf(c.color, Forest800))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (rank > 0) StatusPill("Rank #$rank of ${all.size}", Color.White, Color.White.copy(alpha = 0.18f))
                    Spacer(Modifier.height(10.dp))
                    Text("Suitability index", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                    Text(
                        when {
                            r.score >= 80 -> "Highly suitable"
                            r.score >= 60 -> "Moderately suitable"
                            else -> "Marginal"
                        },
                        color = Color.White, style = MaterialTheme.typography.headlineSmall
                    )
                }
                ScoreRing(r.score.toFloat(), Color.White, size = 84.dp, label = "/ 100", textColor = Color.White, trackColor = Color.White.copy(alpha = 0.2f))
            }
            Spacer(Modifier.height(12.dp))
            Text(c.note, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
        }

        SectionHeader("Criteria breakdown")
        KmCard {
            CriterionRow("Thermal suitability · W_T", r.wT, Clay, "Season mean ${r.seasonTemp.one()}°C vs FAO optimum ${c.tOptMin.toInt()}–${c.tOptMax.toInt()}°C")
            Spacer(Modifier.height(14.dp))
            CriterionRow("Precipitation & water · W_P", r.wP, Water, "${r.waterAvailableMm} mm available vs ${c.waterNeedMm} mm seasonal requirement")
            Spacer(Modifier.height(14.dp))
            CriterionRow("Market demand & proximity · W_M", r.wM, Wheat, "Demand index ${(c.demandIndex * 100).toInt()} · nearest mandi ${input.district.mandiKm} km")
            Spacer(Modifier.height(14.dp))
            CriterionRow("Planting window · W_D", r.wD, Violet, "Target ${MonthNames[input.sowingMonth - 1]} vs FAO window ${MonthNames[c.sowStart - 1]}–${MonthNames[c.sowEnd - 1]}")
        }

        SectionHeader("FAO crop calendar")
        KmCard { CropCalendar(c, input.sowingMonth) }

        SectionHeader("Seasonal water balance")
        KmCard {
            val ratio = r.waterAvailableMm.toFloat() / c.waterNeedMm
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow("Coverage")
                    Text("${(ratio * 100).toInt()}%", style = MaterialTheme.typography.headlineSmall, color = if (ratio >= 1) Success else Warning)
                }
                StatusPill(if (ratio >= 1) "Water-secure" else "Deficit ${c.waterNeedMm - r.waterAvailableMm} mm", if (ratio >= 1) Success else Warning)
            }
            Spacer(Modifier.height(12.dp))
            ProgressRow("Crop requirement", 1f, Clay, "${c.waterNeedMm} mm")
            Spacer(Modifier.height(10.dp))
            ProgressRow("Rain + canal supply", ratio.coerceAtMost(1f), Water, "${r.waterAvailableMm} mm")
        }

        SectionHeader("Production outlook")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile("Expected yield", "${c.yieldTPerAcre} t/acre", Modifier.weight(1f), Icons.Rounded.Agriculture, Leaf, "Punjab average")
            StatTile("Total output", "${r.expectedOutputT.grouped()} t", Modifier.weight(1f), Icons.Rounded.Inventory2, Forest600, "${input.landAcres.grouped()} acres")
        }
        if (commodity != null) {
            val price = ForecastEngine.latestPrice(commodity)
            val rev = FinanceEngine.revenue(r.expectedOutputT, price)
            StatTile("Gross revenue at today's mandi rate", rev.pkrCompact(), Modifier.fillMaxWidth(), Icons.Rounded.Payments, Violet, "Rs ${price.grouped()} / 40 kg · ${commodity.label}")
        }

        InfoBanner(
            title = "Policy note",
            text = "Prioritise certified seed distribution and input subsidies for ${c.name.lowercase()} in ${input.district.name}; align canal rotations with the ${MonthNames[c.sowStart - 1]} sowing window.",
            icon = Icons.Rounded.Lightbulb, color = WheatDeep,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("Plan irrigation", onPlanIrrigation, Modifier.weight(1f), Icons.Rounded.WaterDrop, Water)
            SecondaryButton("Model finances", onPlanFinance, Modifier.weight(1f), Icons.Rounded.Savings, Violet)
        }
    }
}

@Composable
private fun CriterionRow(title: String, v: Double, color: Color, explain: String) {
    ProgressRow(title, v.toFloat(), color, "${(v * 100).toInt()} / 100")
    Spacer(Modifier.height(4.dp))
    Text(explain, style = MaterialTheme.typography.bodySmall, color = InkMuted)
}

/** 12-month strip highlighting sowing window, growing period and harvest. */
@Composable
private fun CropCalendar(c: CandidateCrop, target: Int) {
    val growMonths = (c.durationDays / 30.0).toInt().coerceAtLeast(2)
    fun monthState(m: Int): Int { // 0 none, 1 sow, 2 grow, 3 harvest
        val inSow = if (c.sowStart <= c.sowEnd) m in c.sowStart..c.sowEnd else m >= c.sowStart || m <= c.sowEnd
        if (inSow) return 1
        val sinceSow = ((m - c.sowStart) + 12) % 12
        return when {
            sinceSow in 1 until growMonths -> 2
            sinceSow == growMonths -> 3
            else -> 0
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        (1..12).forEach { m ->
            val st = monthState(m)
            val color = when (st) {
                1 -> c.color
                2 -> c.color.copy(alpha = 0.35f)
                3 -> Wheat
                else -> Line
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(color)
                        .then(if (m == target) Modifier.border(2.dp, Ink, RoundedCornerShape(6.dp)) else Modifier)
                )
                Spacer(Modifier.height(4.dp))
                Text(MonthNames[m - 1].take(1), fontSize = 10.sp, color = if (m == target) Ink else InkMuted, textAlign = TextAlign.Center)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LegendDot(c.color, "Sowing")
        LegendDot(c.color.copy(alpha = 0.35f), "Growing")
        LegendDot(Wheat, "Harvest")
        LegendDot(Ink, "Target")
    }
}

@Preview(showBackground = true, heightDp = 2400)
@Composable
private fun CropsPreview() = KisaanMadadTheme { CropRecommendationScreen {} }

@Preview(showBackground = true, heightDp = 1900)
@Composable
private fun CropDetailPreview() = KisaanMadadTheme { CropDetailScreen("Wheat", {}, {}, {}) }
