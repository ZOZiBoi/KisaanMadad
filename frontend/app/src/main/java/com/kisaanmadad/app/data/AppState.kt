package com.kisaanmadad.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kisaanmadad.app.data.remote.ProfileDto

/**
 * App-wide UI state. Profile, alert rules, notifications and expenses are loaded from the backend
 * (see Sync); API responses are cached on the device for offline use (KisaanApi.cachedGet).
 */
object AppState {
    // Policymaker profile (Policymaker entity, Table 4.9)
    var name by mutableStateOf("Ayesha Siddiqui")
    var designation by mutableStateOf("Deputy Director, Planning")
    var department by mutableStateOf("Agriculture Department, Punjab")
    var email by mutableStateOf("")
    var district by mutableStateOf(Districts[1])
    var jurisdictionHa by mutableStateOf(12_500.0)
    var language by mutableStateOf(AppLanguage.ENGLISH)
    var shareLocation by mutableStateOf(true)

    // Connectivity / sync. offlineMode is the user's "use saved data only" choice; servedFromCache
    // is set when the last response came from the offline cache because the server was unreachable.
    var offlineMode by mutableStateOf(false)
    // Set when the refresh token is rejected; the app returns to sign-in (KisaanApp).
    var sessionExpired by mutableStateOf(false)
    var servedFromCache by mutableStateOf(false)
    var nasaPowerAvailable by mutableStateOf(true)
    var lastSyncMillis by mutableStateOf(0L)
    val lastSync: String get() = relativeTime(lastSyncMillis)

    // Background alert check interval and notifications (see AlertWorker)
    var refreshInterval by mutableStateOf("Every 6 hours")
    var pushEnabled by mutableStateOf(true)

    // Crop recommendation — last run is kept so the detail screen can read it
    var lastRecommendation by mutableStateOf<List<CropScore>>(emptyList())
    var lastRecommendationInput by mutableStateOf<RecommendationInput?>(null)

    /** Copies the server profile (GET/PUT /me) into the UI state. */
    fun applyProfile(p: ProfileDto) {
        email = p.email
        p.name?.let { name = it }
        p.designation?.let { designation = it }
        p.department?.let { department = it }
        Districts.firstOrNull { it.id == p.districtId }?.let { district = it }
        p.jurisdictionHa?.let { jurisdictionHa = it }
        language = if (p.prefLanguage == "ur") AppLanguage.URDU else AppLanguage.ENGLISH
        shareLocation = p.shareLocation
    }

    // Server-backed lists (filled by Sync); empty until the first successful load.
    val expenses = mutableStateListOf<Expense>()
    val alertRules = mutableStateListOf<PriceAlertRule>()
    val notices = mutableStateListOf<Notice>()

    /** Records a successful server response (shown as "Last synchronised"). */
    fun markSynced() {
        lastSyncMillis = System.currentTimeMillis()
        com.kisaanmadad.app.data.remote.Session.lastSyncMillis = lastSyncMillis
    }
}


/** "Just now", "12 min ago", "3 h ago", or a date; "never" before the first sync. */
fun relativeTime(millis: Long): String {
    if (millis <= 0L) return "never"
    val minutes = (System.currentTimeMillis() - millis) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        else -> java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(millis))
    }
}
