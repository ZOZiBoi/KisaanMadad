package com.kisaanmadad.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * In-memory app state used by the UI prototype. In production this is backed by the local
 * SQLite cache (offline-first) and synchronised with the FastAPI / PostgreSQL backend.
 */
object AppState {
    // Policymaker profile (Policymaker entity, Table 4.9)
    var name by mutableStateOf("Ayesha Siddiqui")
    var designation by mutableStateOf("Deputy Director, Planning")
    var department by mutableStateOf("Agriculture Department, Punjab")
    var phone by mutableStateOf("+92 300 1234567")
    var district by mutableStateOf(Districts[1])
    var jurisdictionHa by mutableStateOf(12_500.0)
    var language by mutableStateOf(AppLanguage.ENGLISH)
    var shareLocation by mutableStateOf(true)

    // Connectivity / sync (offline-first caching, Sec. 6.4.1)
    var offlineMode by mutableStateOf(false)
    var nasaPowerAvailable by mutableStateOf(true)
    var lastSync by mutableStateOf("Today, 09:42")
    var refreshInterval by mutableStateOf("Every 6 hours")

    // Notification preferences
    var pushEnabled by mutableStateOf(true)
    var irrigationReminders by mutableStateOf(true)
    var weeklyDigest by mutableStateOf(false)

    // Crop recommendation — last run is kept so the detail screen can read it
    var lastRecommendation by mutableStateOf<List<CropScore>>(emptyList())
    var lastRecommendationInput by mutableStateOf<RecommendationInput?>(null)

    val expenses = mutableStateListOf(
        Expense(1, ExpenseCategory.SEED, 1_850_000.0, "Certified wheat seed — Akbar-19", "02 Nov"),
        Expense(2, ExpenseCategory.FERTILIZER, 3_420_000.0, "DAP at sowing + Urea split", "05 Nov"),
        Expense(3, ExpenseCategory.IRRIGATION, 960_000.0, "Tubewell diesel & abiana", "12 Nov"),
        Expense(4, ExpenseCategory.LABOUR, 1_240_000.0, "Sowing & weeding crews", "15 Nov"),
        Expense(5, ExpenseCategory.PESTICIDE, 610_000.0, "Weedicide (broad-leaf)", "02 Dec"),
        Expense(6, ExpenseCategory.TRANSPORT, 480_000.0, "Farm-to-mandi haulage", "18 Apr"),
        Expense(7, ExpenseCategory.ARTHI, 395_000.0, "Commission @ 1.5%", "20 Apr"),
    )

    val alertRules = mutableStateListOf(
        PriceAlertRule(1, Commodity.COTTON, "Multan Ghalla Mandi", AlertKind.PRICE_SPIKE, 10, true),
        PriceAlertRule(2, Commodity.WHEAT, "Faisalabad Grain Market", AlertKind.PRICE_SPIKE, 10, true),
        PriceAlertRule(3, Commodity.RICE, "Gujranwala", AlertKind.ANOMALY, 0, true),
        PriceAlertRule(4, Commodity.WHEAT, "Lahore (Badami Bagh)", AlertKind.PRICE_DROP, 8, false),
    )

    val notices = mutableStateListOf(
        Notice("Cotton forecast +10.6% in 30 days", "Multan Ghalla Mandi median forecast crossed your 10% short-term threshold. Upper bound Rs 10,180 / 40 kg.", "12 min ago", NoticeType.PRICE, true),
        Notice("Irrigation window: Saturday", "Faisalabad wheat (development stage) reaches its soil-water trigger. 1.9 M m³ gross requirement across the command area.", "1 h ago", NoticeType.IRRIGATION, true),
        Notice("Anomaly detected — Rice, Gujranwala", "Today's average price deviates 2.7σ from the CNN-LSTM expected band. Possible supply shock.", "3 h ago", NoticeType.PRICE, true),
        Notice("Wheat ranked #1 for Rabi sowing", "Suitability index 91/100 for Faisalabad given current NASA POWER climatology and canal supply.", "Yesterday", NoticeType.RECOMMENDATION, false),
        Notice("Hargreaves fallback used", "NASA POWER wind/humidity feed was incomplete on 20 Oct. ET₀ estimated with Hargreaves-Samani.", "2 days ago", NoticeType.SYSTEM, false),
        Notice("Mandi data synchronised", "PAMRA & AMIS daily prices cached for offline use (1,248 records).", "2 days ago", NoticeType.SYSTEM, false),
    )
}
