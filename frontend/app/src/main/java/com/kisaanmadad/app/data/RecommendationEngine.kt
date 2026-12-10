package com.kisaanmadad.app.data

import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class Season(val label: String, val window: String) {
    RABI("Rabi", "Oct – Apr"),
    KHARIF("Kharif", "Apr – Oct"),
}

enum class WaterAvailability(val label: String, val canalMm: Int) {
    LOW("Low", 220),
    MEDIUM("Medium", 480),
    HIGH("High", 900),
}

val MonthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** Candidate crop with FAO crop-calendar thresholds. Months are 1-based. */
data class CandidateCrop(
    val name: String,
    val season: Season,
    val tOptMin: Double,
    val tOptMax: Double,
    val waterNeedMm: Int,
    val sowStart: Int,
    val sowEnd: Int,
    val harvest: String,
    val durationDays: Int,
    val demandIndex: Double,
    val yieldTPerAcre: Double,
    val color: Color,
    val note: String,
)

val CandidateCrops = listOf(
    CandidateCrop("Wheat", Season.RABI, 12.0, 25.0, 450, 11, 12, "Apr – May", 150, 0.94, 1.35, Color(0xFFE5A823),
        "Staple with assured MSP procurement; strong mandi depth across Punjab."),
    CandidateCrop("Canola", Season.RABI, 10.0, 24.0, 330, 10, 11, "Mar – Apr", 160, 0.78, 0.75, Color(0xFFC9B200),
        "Edible-oil import substitution; tolerant to limited canal supply."),
    CandidateCrop("Chickpea (Gram)", Season.RABI, 15.0, 28.0, 280, 10, 11, "Mar – Apr", 145, 0.70, 0.55, Color(0xFFB07A3E),
        "Pulse crop that fixes nitrogen; thrives on residual moisture in the Thal."),
    CandidateCrop("Potato", Season.RABI, 14.0, 22.0, 520, 10, 10, "Jan – Feb", 110, 0.72, 9.5, Color(0xFF9C6B4F),
        "High-value cash crop; cold-storage capacity is the binding constraint."),
    CandidateCrop("Rice", Season.KHARIF, 24.0, 35.0, 1200, 6, 7, "Oct – Nov", 130, 0.86, 1.30, Color(0xFF0E9AA7),
        "Basmati belt export demand; very water-intensive."),
    CandidateCrop("Cotton", Season.KHARIF, 22.0, 34.0, 750, 4, 5, "Sep – Nov", 170, 0.88, 0.85, Color(0xFF6E56CF),
        "Textile-sector feedstock; pink bollworm pressure in late sowings."),
    CandidateCrop("Maize", Season.KHARIF, 20.0, 32.0, 560, 7, 8, "Oct – Nov", 110, 0.81, 2.40, Color(0xFFEB8A1E),
        "Feed and starch demand rising; good water productivity."),
    CandidateCrop("Mung Bean", Season.KHARIF, 25.0, 35.0, 340, 6, 7, "Aug – Sep", 70, 0.66, 0.45, Color(0xFF2E9E6A),
        "Short-duration pulse; fits between wheat and the next Rabi."),
)

data class CriteriaWeights(val alpha: Float = 0.30f, val beta: Float = 0.30f, val gamma: Float = 0.25f, val delta: Float = 0.15f) {
    val sum: Float get() = alpha + beta + gamma + delta
    fun normalized(): CriteriaWeights {
        val s = if (sum <= 0f) 1f else sum
        return CriteriaWeights(alpha / s, beta / s, gamma / s, delta / s)
    }
}

/** Season normal for a district: NASA POWER 1991-2020 mean temperature and seasonal rain (GET /reference/district-climate). */
data class SeasonClimate(val meanTempC: Double, val rainMm: Int)

data class RecommendationInput(
    val district: District,
    val season: Season,
    val sowingMonth: Int,
    val landAcres: Double,
    val water: WaterAvailability,
    val weights: CriteriaWeights,
    val climate: SeasonClimate,
    /** Straight-line distance from the district centre to the nearest reporting mandi (GET /reference/mandis). */
    val mandiKm: Double,
)

data class CropScore(
    val crop: CandidateCrop,
    val wT: Double,
    val wP: Double,
    val wM: Double,
    val wD: Double,
    val score: Double, // 0..100
    val expectedOutputT: Double,
    val seasonTemp: Double,
    val waterAvailableMm: Int,
)

/** Additive MCDM: S_c = αW_T + βW_P + γW_M + δW_D (Eq. 5.1). */
object RecommendationEngine {

    fun rank(input: RecommendationInput): List<CropScore> {
        val w = input.weights.normalized()
        val temp = input.climate.meanTempC
        val rain = input.climate.rainMm
        val available = rain + input.water.canalMm

        return CandidateCrops.filter { it.season == input.season }.map { c ->
            val wT = thermal(temp, c)
            val ratio = available.toDouble() / c.waterNeedMm
            val wP = if (ratio >= 1) 1.0 - min(0.15, (ratio - 1) * 0.05) else ratio.pow(1.3)
            val proximity = 1 - min(0.35, input.mandiKm / 60.0)
            val wM = c.demandIndex * 0.7 + proximity * 0.3
            val wD = window(input.sowingMonth, c)
            val s = (w.alpha * wT + w.beta * wP + w.gamma * wM + w.delta * wD) * 100
            CropScore(c, wT, wP, wM, wD, s, c.yieldTPerAcre * input.landAcres, temp, available)
        }.sortedByDescending { it.score }
    }

    private fun thermal(t: Double, c: CandidateCrop): Double = when {
        t in c.tOptMin..c.tOptMax -> 1.0
        t < c.tOptMin -> max(0.0, 1 - (c.tOptMin - t) / 8)
        else -> max(0.0, 1 - (t - c.tOptMax) / 8)
    }

    private fun window(month: Int, c: CandidateCrop): Double {
        val inWindow = if (c.sowStart <= c.sowEnd) month in c.sowStart..c.sowEnd
        else month >= c.sowStart || month <= c.sowEnd
        if (inWindow) return 1.0
        val dist = min(circular(month, c.sowStart), circular(month, c.sowEnd))
        return when (dist) {
            1 -> 0.6
            2 -> 0.35
            else -> 0.15
        }
    }

    private fun circular(a: Int, b: Int): Int {
        val d = abs(a - b)
        return min(d, 12 - d)
    }
}
