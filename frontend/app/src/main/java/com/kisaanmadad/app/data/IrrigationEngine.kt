package com.kisaanmadad.app.data

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** One day of NASA POWER meteorological inputs (T2M_MAX, T2M_MIN, RH2M, WS2M, ALLSKY_SFC_SW_DWN, PRECTOTCORR). */
data class WeatherDay(
    val label: String,
    val date: String,
    val dayOfYear: Int,
    val tMax: Double,
    val tMin: Double,
    val rhMean: Double,
    val windU2: Double,
    val solarRs: Double, // MJ m-2 day-1
    val precipMm: Double,
) {
    val tMean: Double get() = (tMax + tMin) / 2
}

enum class GrowthStage(val label: String, val days: String) {
    INITIAL("Initial", "0–25 d"),
    DEVELOPMENT("Development", "25–60 d"),
    MID("Mid-season", "60–110 d"),
    LATE("Late season", "110+ d"),
}

/** FAO-56 Table 12 single crop coefficients. Development stage uses the mean of Kc_ini and Kc_mid. */
enum class IrrigatedCrop(val label: String, val kcIni: Double, val kcMid: Double, val kcEnd: Double) {
    WHEAT("Wheat", 0.40, 1.15, 0.40),
    COTTON("Cotton", 0.35, 1.18, 0.60),
    RICE("Rice", 1.05, 1.20, 0.75),
    MAIZE("Maize", 0.30, 1.20, 0.50),
    SUGARCANE("Sugarcane", 0.40, 1.25, 0.75);

    fun kc(stage: GrowthStage): Double = when (stage) {
        GrowthStage.INITIAL -> kcIni
        GrowthStage.DEVELOPMENT -> (kcIni + kcMid) / 2
        GrowthStage.MID -> kcMid
        GrowthStage.LATE -> kcEnd
    }
}

enum class IrrigationMethod(val label: String, val efficiency: Double) {
    FLOOD("Basin / flood", 0.60),
    FURROW("Furrow", 0.70),
    SPRINKLER("Sprinkler", 0.80),
    DRIP("Drip", 0.90),
}

enum class Et0Method(val label: String, val equation: String) {
    PENMAN_MONTEITH("FAO-56 Penman-Monteith", "Eq. 5.2"),
    HARGREAVES("Hargreaves-Samani (fallback)", "Eq. 5.3"),
}

data class DaySchedule(
    val weather: WeatherDay,
    val et0: Double,
    val etc: Double,
    val effectiveRain: Double,
    val netMm: Double,
    val grossM3: Double,
    val hours: Double,
    val irrigate: Boolean,
)

data class IrrigationPlan(
    val method: Et0Method,
    val kc: Double,
    val days: List<DaySchedule>,
) {
    val weeklyEt0: Double get() = days.sumOf { it.et0 }
    val weeklyEtc: Double get() = days.sumOf { it.etc }
    val weeklyNetMm: Double get() = days.sumOf { it.netMm }
    val weeklyM3: Double get() = days.sumOf { it.grossM3 }
    val weeklyHours: Double get() = days.filter { it.irrigate }.sumOf { it.hours }
    val events: Int get() = days.count { it.irrigate }
}

object IrrigationEngine {

    private const val SIGMA = 4.903e-9 // Stefan-Boltzmann, MJ K-4 m-2 day-1
    private const val CUSEC_M3_PER_H = 101.94

    /** Mock NASA POWER response for the coming week around 22 Oct (DOY 295). */
    fun weekWeather(d: District): List<WeatherDay> {
        val offset = (d.rabiMeanTemp - 17.5) * 1.2
        val labels = listOf("Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed")
        val dates = listOf("22 Oct", "23 Oct", "24 Oct", "25 Oct", "26 Oct", "27 Oct", "28 Oct")
        val tMax = listOf(33.4, 32.8, 31.6, 29.9, 30.8, 32.1, 32.9)
        val tMin = listOf(18.2, 17.9, 17.1, 16.4, 16.0, 16.8, 17.5)
        val rh = listOf(52.0, 55.0, 61.0, 72.0, 64.0, 57.0, 54.0)
        val u2 = listOf(1.6, 1.9, 2.4, 2.8, 2.1, 1.7, 1.5)
        val rs = listOf(17.8, 17.2, 14.9, 11.6, 15.8, 17.4, 17.6)
        val p = listOf(0.0, 0.0, 1.2, 8.6, 2.4, 0.0, 0.0)
        return labels.indices.map {
            WeatherDay(
                labels[it], dates[it], 295 + it,
                tMax[it] + offset, tMin[it] + offset, rh[it], u2[it], rs[it], p[it],
            )
        }
    }

    private fun satVp(t: Double) = 0.6108 * exp(17.27 * t / (t + 237.3))

    /** Extraterrestrial radiation Ra (MJ m-2 day-1), FAO-56 Eq. 21. */
    fun extraterrestrialRadiation(latDeg: Double, doy: Int): Double {
        val phi = latDeg * PI / 180
        val dr = 1 + 0.033 * cos(2 * PI * doy / 365)
        val delta = 0.409 * sin(2 * PI * doy / 365 - 1.39)
        val ws = acos(-tan(phi) * tan(delta))
        return 24 * 60 / PI * 0.0820 * dr * (ws * sin(phi) * sin(delta) + cos(phi) * cos(delta) * sin(ws))
    }

    /** FAO-56 Penman-Monteith reference evapotranspiration, mm/day (Eq. 5.2 in report). */
    fun penmanMonteith(w: WeatherDay, d: District): Double {
        val t = w.tMean
        val p = 101.3 * ((293 - 0.0065 * d.elevationM) / 293).pow(5.26)
        val gamma = 0.000665 * p
        val delta = 4098 * satVp(t) / (t + 237.3).pow(2)
        val es = (satVp(w.tMax) + satVp(w.tMin)) / 2
        val ea = w.rhMean / 100 * es
        val ra = extraterrestrialRadiation(d.lat, w.dayOfYear)
        val rso = (0.75 + 2e-5 * d.elevationM) * ra
        val rns = 0.77 * w.solarRs
        val rnl = SIGMA * ((w.tMax + 273.16).pow(4) + (w.tMin + 273.16).pow(4)) / 2 *
            (0.34 - 0.14 * sqrt(ea)) * (1.35 * (w.solarRs / rso).coerceAtMost(1.0) - 0.35)
        val rn = rns - rnl
        val g = 0.0
        val num = 0.408 * delta * (rn - g) + gamma * (900 / (t + 273)) * w.windU2 * (es - ea)
        val den = delta + gamma * (1 + 0.34 * w.windU2)
        return max(0.0, num / den)
    }

    /** Hargreaves-Samani, mm/day (Eq. 5.3) — Ra converted to equivalent evaporation via 0.408. */
    fun hargreaves(w: WeatherDay, d: District): Double {
        val ra = extraterrestrialRadiation(d.lat, w.dayOfYear)
        return max(0.0, 0.0023 * 0.408 * ra * (w.tMean + 17.8) * sqrt(max(0.0, w.tMax - w.tMin)))
    }

    fun plan(
        district: District,
        crop: IrrigatedCrop,
        stage: GrowthStage,
        areaHa: Double,
        method: IrrigationMethod,
        dischargeCusec: Double,
        nasaAvailable: Boolean,
    ): IrrigationPlan {
        val kc = crop.kc(stage)
        val et0Method = if (nasaAvailable) Et0Method.PENMAN_MONTEITH else Et0Method.HARGREAVES
        // Readily-available-water trigger grows with rooting depth through the season
        val thresholdMm = when (stage) {
            GrowthStage.INITIAL -> 10.0
            GrowthStage.DEVELOPMENT -> 16.0
            GrowthStage.MID -> 24.0
            GrowthStage.LATE -> 20.0
        }
        var deficit = thresholdMm * 0.55
        val days = weekWeather(district).map { w ->
            val et0 = if (nasaAvailable) penmanMonteith(w, district) else hargreaves(w, district)
            val etc = kc * et0
            val pe = if (w.precipMm > 2) w.precipMm * 0.8 else 0.0
            val net = max(0.0, etc - pe)
            deficit = max(0.0, deficit + etc - pe)
            val irrigate = deficit >= thresholdMm
            val appliedMm = if (irrigate) deficit else 0.0
            if (irrigate) deficit = 0.0
            // 1 mm over 1 ha = 10 m³; gross volume accounts for application efficiency
            val gross = appliedMm * 10 * areaHa / method.efficiency
            val hours = gross / (dischargeCusec * CUSEC_M3_PER_H)
            DaySchedule(w, et0, etc, pe, net, gross, hours, irrigate)
        }
        return IrrigationPlan(et0Method, kc, days)
    }
}
