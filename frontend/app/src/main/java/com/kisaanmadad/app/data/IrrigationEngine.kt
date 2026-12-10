package com.kisaanmadad.app.data

import com.kisaanmadad.app.data.remote.WeatherDayDto
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * One forecast day of FAO-56 inputs (from GET /weather: Open-Meteo). [complete] is false when
 * humidity, wind or solar radiation is missing; Penman-Monteith then falls back to Hargreaves.
 */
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
    val condition: String = "",
    val complete: Boolean = true,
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

    /** Forecast days from the API, labelled for the schedule (e.g. "Thu", "23 Oct"). */
    fun weatherDays(days: List<WeatherDayDto>): List<WeatherDay> = days.mapNotNull { d ->
        val date = runCatching { LocalDate.parse(d.date) }.getOrNull() ?: return@mapNotNull null
        val tMax = d.tMax ?: return@mapNotNull null
        val tMin = d.tMin ?: return@mapNotNull null
        WeatherDay(
            date.format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)),
            date.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)),
            date.dayOfYear,
            tMax, tMin, d.rhMean ?: 0.0, d.windU2 ?: 0.0, d.solarRs ?: 0.0, d.precipMm ?: 0.0,
            condition = d.condition ?: "",
            complete = d.rhMean != null && d.windU2 != null && d.solarRs != null,
        )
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
        weather: List<WeatherDay>,
        fullInputs: Boolean,
    ): IrrigationPlan {
        val kc = crop.kc(stage)
        val penman = fullInputs && weather.all { it.complete }
        val et0Method = if (penman) Et0Method.PENMAN_MONTEITH else Et0Method.HARGREAVES
        // Readily-available-water trigger grows with rooting depth through the season
        val thresholdMm = when (stage) {
            GrowthStage.INITIAL -> 10.0
            GrowthStage.DEVELOPMENT -> 16.0
            GrowthStage.MID -> 24.0
            GrowthStage.LATE -> 20.0
        }
        var deficit = thresholdMm * 0.55
        val days = weather.map { w ->
            val et0 = if (penman) penmanMonteith(w, district) else hargreaves(w, district)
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
