package com.kisaanmadad.app.data.remote

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists the signed-in session across app restarts. Tokens live in app-private storage;
 * move to EncryptedSharedPreferences / Keystore before release.
 */
object Session {
    private const val PREFS = "kisaanmadad_session"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        if (!::prefs.isInitialized) prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    val isInitialized: Boolean get() = ::prefs.isInitialized

    var accessToken: String?
        get() = if (isInitialized) prefs.getString("access_token", null) else null
        private set(value) = prefs.edit().putString("access_token", value).apply()

    var refreshToken: String?
        get() = if (isInitialized) prefs.getString("refresh_token", null) else null
        private set(value) = prefs.edit().putString("refresh_token", value).apply()

    var email: String?
        get() = if (isInitialized) prefs.getString("email", null) else null
        set(value) = prefs.edit().putString("email", value).apply()

    /** True once the user has completed profile setup on this device. */
    var profileComplete: Boolean
        get() = isInitialized && prefs.getBoolean("profile_complete", false)
        set(value) = prefs.edit().putBoolean("profile_complete", value).apply()

    var lastSyncMillis: Long
        get() = if (isInitialized) prefs.getLong("last_sync", 0L) else 0L
        set(value) { if (isInitialized) prefs.edit().putLong("last_sync", value).apply() }

    /** Background alert check interval in hours (Settings → Data refresh rate). */
    var alertIntervalHours: Int
        get() = if (isInitialized) prefs.getInt("alert_interval_h", 6) else 6
        set(value) = prefs.edit().putInt("alert_interval_h", value).apply()

    var notificationsEnabled: Boolean
        get() = !isInitialized || prefs.getBoolean("notifications_enabled", true)
        set(value) = prefs.edit().putBoolean("notifications_enabled", value).apply()

    /** Ids of alerts already shown as system notifications, so each is shown once. */
    var shownNotificationIds: Set<String>
        get() = if (isInitialized) prefs.getStringSet("shown_notifications", emptySet()).orEmpty() else emptySet()
        set(value) = prefs.edit().putStringSet("shown_notifications", value).apply()

    val isSignedIn: Boolean get() = refreshToken != null

    fun saveTokens(tokens: TokenResponse) {
        accessToken = tokens.accessToken
        refreshToken = tokens.refreshToken
    }

    fun clear() {
        if (isInitialized) prefs.edit().clear().apply()
    }
}

/** In-flight login between the email screen and the OTP screen. */
object PendingLogin {
    var email: String = ""
    var requestId: String = ""
    var resendAfter: Int = 45
}
