package com.kisaanmadad.app.data

import androidx.compose.ui.graphics.Color

/** Commodities covered by the price-forecasting module (SRS 4.2.1). Prices in PKR per 40 kg (maund). */
enum class Commodity(
    val label: String,
    val short: String,
    val color: Color,
    val soft: Color,
) {
    WHEAT("Wheat", "WHT", Color(0xFFE5A823), Color(0xFFFFF4DA)),
    COTTON("Cotton (Phutti)", "CTN", Color(0xFF6E56CF), Color(0xFFEFEBFC)),
    RICE("Rice (Basmati)", "RCE", Color(0xFF0E9AA7), Color(0xFFDDF4F5)),
    TOMATO("Tomato", "TOM", Color(0xFFD9534F), Color(0xFFFCE8E7)),
    ONION("Onion", "ONI", Color(0xFFB0558A), Color(0xFFF7E6F0));

    /** Commodity id used by the backend API (`wheat`, `cotton`, `rice`, `tomato`, `onion`). */
    val apiId: String get() = name.lowercase()

    /** Field crops with a per-acre yield (finance planner); vegetables are price-tracking only. */
    val fieldCrop: Boolean get() = this == WHEAT || this == COTTON || this == RICE
}

/** District reference data — centroid coordinates are what the NASA POWER API is queried with. */
data class District(
    val name: String,
    val lat: Double,
    val lon: Double,
    val elevationM: Int,
) {
    /** Backend `district_id`, e.g. "rahim-yar-khan". */
    val id: String get() = name.lowercase().replace(' ', '-')
}

val Districts = listOf(
    District("Lahore", 31.52, 74.36, 217),
    District("Faisalabad", 31.42, 73.08, 184),
    District("Multan", 30.20, 71.47, 122),
    District("Bahawalpur", 29.40, 71.68, 116),
    District("Sahiwal", 30.66, 73.11, 152),
    District("Gujranwala", 32.19, 74.19, 226),
    District("Sargodha", 32.08, 72.67, 189),
    District("Okara", 30.81, 73.45, 175),
    District("Rahim Yar Khan", 28.42, 70.30, 83),
    District("Sheikhupura", 31.71, 73.99, 206),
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

/** Alert rule kinds; [api] is the backend's `kind`. */
enum class AlertKind(val api: String) { PRICE_SPIKE("rise"), PRICE_DROP("fall"), ANOMALY("anomaly") }

data class PriceAlertRule(
    val id: Long,
    val commodity: Commodity,
    val mandiId: String,
    val mandi: String,
    val kind: AlertKind,
    val thresholdPct: Int,
    val enabled: Boolean,
)

enum class NoticeType { PRICE, IRRIGATION, SYSTEM, RECOMMENDATION }

data class Notice(
    val id: Long,
    val title: String,
    val body: String,
    val time: String,
    val type: NoticeType,
    val unread: Boolean,
)

