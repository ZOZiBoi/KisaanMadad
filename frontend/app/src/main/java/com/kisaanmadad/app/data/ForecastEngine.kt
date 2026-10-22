package com.kisaanmadad.app.data

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Front-end stand-in for the CNN-LSTM inference endpoint. Produces a deterministic history plus a
 * median forecast and a 95% band (as the MC-dropout std-dev would). Replace with the FastAPI call
 * once the backend is wired.
 */
data class ForecastSeries(
    val history: List<Float>,
    val median: List<Float>,
    val lower: List<Float>,
    val upper: List<Float>,
) {
    val current: Float get() = history.last()
    val end: Float get() = median.last()
    val changePct: Float get() = (end - current) / current * 100f
    val bandWidthPct: Float get() = (upper.last() - lower.last()) / end * 100f
}

object ForecastEngine {
    const val HISTORY_DAYS = 60

    fun forecast(c: Commodity, mandi: Mandi, horizon: Int): ForecastSeries {
        val rnd = Random(c.ordinal * 31 + mandi.name.length * 7)
        val base = c.basePrice * mandi.priceFactor

        val history = ArrayList<Float>(HISTORY_DAYS)
        var trendLevel = base * (1 - c.dailyTrend * HISTORY_DAYS)
        for (i in 0 until HISTORY_DAYS) {
            trendLevel *= (1 + c.dailyTrend)
            val seasonal = 0.022 * sin(2 * PI * i / 28.0) + 0.008 * sin(2 * PI * i / 7.0)
            val noise = (rnd.nextDouble() - 0.5) * 2 * c.volatility
            history += (trendLevel * (1 + seasonal + noise)).toFloat()
        }

        val median = ArrayList<Float>(horizon)
        val lower = ArrayList<Float>(horizon)
        val upper = ArrayList<Float>(horizon)
        var level = history.last().toDouble()
        for (h in 1..horizon) {
            level *= (1 + c.dailyTrend)
            val seasonal = 0.018 * sin(2 * PI * (HISTORY_DAYS + h) / 28.0)
            val m = level * (1 + seasonal * 0.6)
            val sd = m * c.volatility * 1.25 * sqrt(h.toDouble())
            median += m.toFloat()
            lower += (m - 1.96 * sd).toFloat()
            upper += (m + 1.96 * sd).toFloat()
        }
        return ForecastSeries(history, median, lower, upper)
    }

    /** Latest observed mandi price for a commodity (used by the revenue calculator). */
    fun latestPrice(c: Commodity, mandi: Mandi = Mandis[1]): Double =
        forecast(c, mandi, 1).current.toDouble()

    /** Model benchmark — wheat row matches Table 9.1 of the report. */
    fun benchmarks(c: Commodity): List<ModelMetric> = when (c) {
        Commodity.WHEAT -> listOf(
            ModelMetric("ARIMA", 4.12, 3.05, 12.4),
            ModelMetric("Prophet", 3.55, 2.80, 9.8),
            ModelMetric("CNN-LSTM", 1.89, 1.45, 4.2),
        )
        Commodity.COTTON -> listOf(
            ModelMetric("ARIMA", 6.84, 5.12, 14.9),
            ModelMetric("Prophet", 5.73, 4.41, 11.6),
            ModelMetric("CNN-LSTM", 3.02, 2.37, 5.6),
        )
        Commodity.RICE -> listOf(
            ModelMetric("ARIMA", 4.91, 3.66, 13.1),
            ModelMetric("Prophet", 4.08, 3.17, 10.4),
            ModelMetric("CNN-LSTM", 2.21, 1.71, 4.9),
        )
    }
}
