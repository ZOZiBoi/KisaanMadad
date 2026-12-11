package com.kisaanmadad.app.data.remote

import android.content.Context
import com.kisaanmadad.app.BuildConfig
import com.kisaanmadad.app.data.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Error surfaced to the UI. [code] is the backend error code, or NETWORK for connectivity failures. */
class ApiException(val code: String, override val message: String, val status: Int = 0) : Exception(message)

/** Thin client for the KisaanMadad FastAPI backend (frontend/BACKEND_API.md). */
object KisaanApi {
    @PublishedApi internal val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    @PublishedApi internal val jsonType = "application/json".toMediaType()
    private val baseUrl: HttpUrl = BuildConfig.API_BASE_URL.toHttpUrl()
    private val refreshLock = Mutex()
    private var cacheDir: File? = null

    /** Enables the offline cache: every successful GET is saved and served when the server is unreachable. */
    fun init(context: Context) {
        cacheDir = File(context.applicationContext.filesDir, "api-cache").apply { mkdirs() }
    }

    @PublishedApi internal val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    // ---------------- Auth ----------------

    suspend fun requestOtp(email: String): OtpRequestResponse =
        post("auth/otp/request", OtpRequestBody(email), auth = false)

    suspend fun verifyOtp(requestId: String, email: String, code: String): TokenResponse =
        post<OtpVerifyBody, TokenResponse>("auth/otp/verify", OtpVerifyBody(requestId, email, code), auth = false)
            .also { Session.saveTokens(it); Session.email = email }

    /** Demo mode: signs in to the server's demo account without an emailed code (only if the server allows it). */
    suspend fun demoSignIn(): TokenResponse =
        post<DemoBody, TokenResponse>("auth/demo", DemoBody(), auth = false)
            .also { Session.saveTokens(it); Session.email = it.policymaker?.email }

    suspend fun logout() {
        val token = Session.refreshToken
        try {
            if (token != null) execute(request("auth/logout").post(encode(RefreshBody(token))).build(), auth = false)
        } catch (_: ApiException) {
            // Signing out locally must succeed even when the server is unreachable.
        } finally {
            Session.clear()
        }
    }

    suspend fun me(): ProfileDto = get("me")

    suspend fun updateMe(update: ProfileUpdate): ProfileDto =
        send<ProfileDto>(request("me").put(encode(update)).build(), auth = true)

    // ---------------- Prices & forecasts ----------------

    /** Mandis for a commodity; with a location, nearest first and with `distanceKm`. */
    suspend fun mandis(commodity: String, lat: Double? = null, lon: Double? = null): List<MandiDto> =
        get("reference/mandis", "commodity" to commodity, *location(lat, lon))

    /** Headline, outlook, KPIs, advice and nearby mandis for the dashboard. */
    suspend fun insights(commodity: String, mandiId: String, period: String, lat: Double?, lon: Double?, originLabel: String?): InsightsDto =
        get(
            "insights", "commodity" to commodity, "mandi_id" to mandiId, "period" to period,
            *location(lat, lon), *(originLabel?.let { arrayOf("origin_label" to it) } ?: emptyArray()),
        )

    private fun location(lat: Double?, lon: Double?): Array<Pair<String, String>> =
        if (lat != null && lon != null) arrayOf("lat" to lat.toString(), "lon" to lon.toString()) else emptyArray()

    /** AMIS reports for [period] (`1m`, `6m`, `1y`) ending today, with trend and summary. */
    suspend fun history(commodity: String, mandiId: String, period: String): HistoryDto =
        get("prices/history", "commodity" to commodity, "mandi_id" to mandiId, "period" to period)

    /** Validated forecast of the next AMIS report for one mandi. */
    suspend fun forecast(commodity: String, mandiId: String): ForecastDto =
        get("forecasts", "commodity" to commodity, "mandi_id" to mandiId)

    suspend fun compare(commodity: String, period: String, lat: Double? = null, lon: Double? = null): List<CompareRowDto> =
        get("forecasts/compare", "commodity" to commodity, "period" to period, *location(lat, lon))

    suspend fun modelInsights(commodity: String): ModelInsightsDto = get("models/forecast", "commodity" to commodity)

    /** 1/3/6/12-month outlook with each horizon's backtested method and range. */
    suspend fun outlook(commodity: String, mandiId: String): OutlookDto =
        get("outlook", "commodity" to commodity, "mandi_id" to mandiId)

    /** Today and the 7-day forecast (Open-Meteo) plus the last 30 observed days (NASA POWER). */
    suspend fun weather(districtId: String, days: Int = 7): WeatherDto =
        get("weather", "district_id" to districtId, "days" to days.toString())

    /** Latest AMIS report (PKR/40kg) for a commodity at a mandi. */
    suspend fun latestPrice(commodity: String, mandiId: String): LatestPriceDto =
        get("prices/latest", "commodity" to commodity, "mandi_id" to mandiId)

    /** NASA POWER 1991-2020 season normals for a district (crop advisor inputs). */
    suspend fun districtClimate(districtId: String): DistrictClimateDto =
        get("reference/district-climate", "district_id" to districtId)

    // ---------------- Alerts & notifications ----------------

    suspend fun alertRules(): List<AlertRuleDto> = get("alerts/rules")

    suspend fun addAlertRule(rule: AlertRuleIn): AlertRuleDto = post("alerts/rules", rule)

    suspend fun setAlertRuleEnabled(id: Long, enabled: Boolean): AlertRuleDto =
        send(request("alerts/rules/$id").patch(encode(AlertRulePatch(enabled))).build(), auth = true)

    suspend fun deleteAlertRule(id: Long) {
        execute(request("alerts/rules/$id").delete().build(), auth = true)
    }

    /** Triggered alerts, newest first; the server evaluates the rules against the latest reports first. */
    suspend fun notifications(): NotificationsDto = get("notifications")

    suspend fun markNotificationsRead(ids: List<Long>? = null) {
        execute(request("notifications/read").post(encode(ReadBody(ids))).build(), auth = true)
    }

    // ---------------- Expense tracker ----------------

    suspend fun expenses(): List<ExpenseDto> = get("finance/expenses")

    suspend fun addExpense(expense: ExpenseIn): ExpenseDto = post("finance/expenses", expense)

    suspend fun deleteExpense(id: Long) {
        execute(request("finance/expenses/$id").delete().build(), auth = true)
    }

    /** Service status and the date of the newest AMIS report it serves. */
    suspend fun health(): HealthDto = get("health")

    /** Bytes used by the offline cache. */
    fun cacheSizeBytes(): Long = cacheDir?.listFiles()?.sumOf { it.length() } ?: 0L

    fun clearCache() {
        cacheDir?.listFiles()?.forEach { it.delete() }
    }

    // ---------------- Plumbing ----------------

    private fun url(path: String, query: Array<out Pair<String, String>> = emptyArray()): HttpUrl =
        baseUrl.newBuilder().addPathSegments(path).apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    @PublishedApi internal fun request(path: String, vararg query: Pair<String, String>) = Request.Builder().url(url(path, query))

    @PublishedApi internal inline fun <reified T> encode(body: T) = json.encodeToString(body).toRequestBody(jsonType)

    private suspend inline fun <reified T> get(path: String, vararg query: Pair<String, String>): T {
        val req = request(path, *query).get().build()
        val body = cachedGet(req)
        return try {
            json.decodeFromString<T>(body)
        } catch (e: Exception) {
            throw ApiException("BAD_RESPONSE", "Unexpected response from server")
        }
    }

    /**
     * GET with the offline cache: a successful response is saved under its URL; when the server
     * can't be reached (or the user chose offline mode) the saved copy is returned instead.
     */
    @PublishedApi internal suspend fun cachedGet(request: Request): String {
        val file = cacheDir?.let { File(it, sha1(request.url.toString())) }
        if (AppState.offlineMode) {
            return file?.takeIf { it.isFile }?.readText()?.also { AppState.servedFromCache = true }
                ?: throw ApiException("OFFLINE", "Not saved for offline use yet. Turn off offline mode to load it.")
        }
        return try {
            execute(request, auth = true).also { body ->
                withContext(Dispatchers.IO) { file?.writeText(body) }
                AppState.servedFromCache = false
                AppState.markSynced()
            }
        } catch (e: ApiException) {
            if (e.code != "NETWORK") throw e
            file?.takeIf { it.isFile }?.readText()?.also { AppState.servedFromCache = true } ?: throw e
        }
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private suspend inline fun <reified B, reified T> post(path: String, body: B, auth: Boolean = true): T =
        send(request(path).post(encode(body)).build(), auth)

    @PublishedApi internal suspend inline fun <reified T> send(request: Request, auth: Boolean = false): T {
        val body = execute(request, auth)
        return try {
            json.decodeFromString<T>(body)
        } catch (e: Exception) {
            throw ApiException("BAD_RESPONSE", "Unexpected response from server")
        }
    }

    /** Sends [request], attaching the bearer token and retrying once after a refresh on 401. */
    @PublishedApi internal suspend fun execute(request: Request, auth: Boolean): String = withContext(Dispatchers.IO) {
        val first = call(request, if (auth) Session.accessToken else null)
        if (first.first == 401 && auth && Session.refreshToken != null) {
            val token = refreshTokens(staleAccess = Session.accessToken)
            val retry = call(request, token)
            return@withContext unwrap(retry)
        }
        unwrap(first)
    }

    private fun call(request: Request, token: String?): Pair<Int, String> {
        val authed = if (token != null) request.newBuilder().header("Authorization", "Bearer $token").build() else request
        return try {
            http.newCall(authed).execute().use { it.code to (it.body?.string().orEmpty()) }
        } catch (e: IOException) {
            throw ApiException("NETWORK", "Can't reach the KisaanMadad server. Check your connection.")
        }
    }

    private fun unwrap(response: Pair<Int, String>): String {
        val (status, body) = response
        if (status in 200..299) return body
        val detail = runCatching { json.decodeFromString<ApiErrorBody>(body).error }.getOrNull()
        throw ApiException(detail?.code ?: "HTTP_$status", detail?.message ?: "Server error ($status)", status)
    }

    /** Rotates the token pair; concurrent 401s share a single refresh. */
    private suspend fun refreshTokens(staleAccess: String?): String = refreshLock.withLock {
        Session.accessToken?.takeIf { it != staleAccess }?.let { return@withLock it }
        val refresh = Session.refreshToken ?: throw ApiException("UNAUTHORIZED", "Please sign in again", 401)
        val response = call(request("auth/refresh").post(encode(RefreshBody(refresh))).build(), null)
        if (response.first == 401) {
            Session.clear()
            AppState.sessionExpired = true
            throw ApiException("SESSION_EXPIRED", "Your session expired. Please sign in again.", 401)
        }
        val tokens = json.decodeFromString<TokenResponse>(unwrap(response))
        Session.saveTokens(tokens)
        tokens.accessToken
    }
}
