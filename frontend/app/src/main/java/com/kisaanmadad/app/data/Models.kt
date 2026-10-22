package com.kisaanmadad.app.data

import androidx.compose.ui.graphics.Color

/** Commodities covered by the price-forecasting module (SRS 4.2.1). Prices in PKR per 40 kg (maund). */
enum class Commodity(
    val label: String,
    val short: String,
    val basePrice: Double,
    val dailyTrend: Double,
    val volatility: Double,
    val color: Color,
    val soft: Color,
) {
    WHEAT("Wheat", "WHT", 3_920.0, 0.0011, 0.0060, Color(0xFFE5A823), Color(0xFFFFF4DA)),
    COTTON("Cotton (Phutti)", "CTN", 8_640.0, 0.0034, 0.0085, Color(0xFF6E56CF), Color(0xFFEFEBFC)),
    RICE("Rice (Basmati)", "RCE", 4_760.0, -0.0007, 0.0070, Color(0xFF0E9AA7), Color(0xFFDDF4F5)),
}

data class Mandi(val name: String, val district: String, val priceFactor: Double, val distanceKm: Int)

val Mandis = listOf(
    Mandi("Lahore (Badami Bagh)", "Lahore", 1.035, 12),
    Mandi("Faisalabad Grain Market", "Faisalabad", 1.000, 8),
    Mandi("Multan Ghalla Mandi", "Multan", 0.985, 10),
    Mandi("Gujranwala", "Gujranwala", 1.020, 9),
    Mandi("Sahiwal", "Sahiwal", 0.990, 14),
    Mandi("Bahawalpur", "Bahawalpur", 0.970, 18),
    Mandi("Okara", "Okara", 0.995, 11),
    Mandi("Rahim Yar Khan", "Rahim Yar Khan", 0.965, 21),
)

/** District reference data — centroid coordinates are what the NASA POWER API is queried with. */
data class District(
    val name: String,
    val lat: Double,
    val lon: Double,
    val elevationM: Int,
    val rabiMeanTemp: Double,
    val kharifMeanTemp: Double,
    val rabiRainMm: Int,
    val kharifRainMm: Int,
    val mandiKm: Int,
)

val Districts = listOf(
    District("Lahore", 31.52, 74.36, 217, 17.8, 31.4, 140, 520, 12),
    District("Faisalabad", 31.42, 73.08, 184, 17.2, 31.9, 95, 310, 8),
    District("Multan", 30.20, 71.47, 122, 18.6, 33.4, 55, 160, 10),
    District("Bahawalpur", 29.40, 71.68, 116, 19.2, 33.9, 45, 130, 18),
    District("Sahiwal", 30.66, 73.11, 152, 18.0, 32.6, 80, 250, 14),
    District("Gujranwala", 32.19, 74.19, 226, 16.9, 30.8, 170, 610, 9),
    District("Sargodha", 32.08, 72.67, 189, 17.0, 32.1, 110, 330, 16),
    District("Okara", 30.81, 73.45, 175, 17.9, 32.3, 85, 280, 11),
    District("Rahim Yar Khan", 28.42, 70.30, 83, 19.8, 34.2, 35, 110, 21),
    District("Sheikhupura", 31.71, 73.99, 206, 17.4, 31.2, 130, 480, 15),
)

enum class AppLanguage(val label: String, val native: String, val code: String) {
    ENGLISH("English", "English", "EN"),
    URDU("Urdu", "اردو", "UR"),
}

enum class ExpenseCategory(val label: String, val color: Color) {
    SEED("Seed", Color(0xFF2E9E6A)),
    FERTILIZER("Fertilizer", Color(0xFFE5A823)),
    PESTICIDE("Pesticide", Color(0xFFD9734E)),
    IRRIGATION("Irrigation", Color(0xFF2B86D6)),
    LABOUR("Labour", Color(0xFF6E56CF)),
    TRANSPORT("Transport", Color(0xFF0E9AA7)),
    ARTHI("Arthi commission", Color(0xFF8A6D3B)),
    MACHINERY("Machinery", Color(0xFF51625A)),
}

data class Expense(
    val id: Long,
    val category: ExpenseCategory,
    val amount: Double,
    val note: String,
    val date: String,
)

enum class AlertKind { PRICE_SPIKE, ANOMALY, PRICE_DROP }

data class PriceAlertRule(
    val id: Long,
    val commodity: Commodity,
    val mandi: String,
    val kind: AlertKind,
    val thresholdPct: Int,
    val enabled: Boolean,
)

enum class NoticeType { PRICE, IRRIGATION, SYSTEM, RECOMMENDATION }

data class Notice(
    val title: String,
    val body: String,
    val time: String,
    val type: NoticeType,
    val unread: Boolean,
)

data class ModelMetric(val model: String, val rmse: Double, val mae: Double, val mape: Double)
