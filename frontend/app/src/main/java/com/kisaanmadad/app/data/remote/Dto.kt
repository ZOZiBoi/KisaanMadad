package com.kisaanmadad.app.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Wire models for the FastAPI backend (see frontend/BACKEND_API.md). Prices are PKR per 40 kg.

@Serializable
data class ApiErrorBody(val error: ApiErrorDetail)

@Serializable
data class ApiErrorDetail(val code: String, val message: String)

// ---------------- Auth & profile ----------------

@Serializable
data class OtpRequestBody(val email: String)

@Serializable
data class OtpRequestResponse(
    @SerialName("request_id") val requestId: String,
    @SerialName("expires_in") val expiresIn: Int,
    @SerialName("resend_after") val resendAfter: Int,
)

@Serializable
data class OtpVerifyBody(
    @SerialName("request_id") val requestId: String,
    val email: String,
    val code: String,
)

@Serializable
data class TokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Int,
    @SerialName("is_new_user") val isNewUser: Boolean = false,
    val policymaker: ProfileDto? = null,
)

@Serializable
data class RefreshBody(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class ConsentDto(val pii: Boolean)

@Serializable
data class ProfileDto(
    @SerialName("policymaker_id") val id: String,
    val email: String,
    val name: String? = null,
    val designation: String? = null,
    val department: String? = null,
    @SerialName("district_id") val districtId: String? = null,
    @SerialName("jurisdiction_ha") val jurisdictionHa: Double? = null,
    @SerialName("pref_language") val prefLanguage: String = "en",
    @SerialName("share_location") val shareLocation: Boolean = false,
)

@Serializable
data class ProfileUpdate(
    val name: String,
    val designation: String,
    val department: String,
    @SerialName("district_id") val districtId: String,
    @SerialName("jurisdiction_ha") val jurisdictionHa: Double,
    @SerialName("pref_language") val prefLanguage: String,
    @SerialName("share_location") val shareLocation: Boolean,
    val consent: ConsentDto,
)

// ---------------- Prices & forecasts ----------------

@Serializable
data class MandiDto(
    @SerialName("mandi_id") val id: String,
    val name: String,
    @SerialName("forecast_available") val forecastAvailable: Boolean = false,
    @SerialName("forecast_note") val forecastNote: String? = null,
    /** Straight-line km from the user's district centre, when a location was sent. */
    @SerialName("distance_km") val distanceKm: Double? = null,
)

@Serializable
data class DatedPriceDto(val date: String, val price: Float)

@Serializable
data class HistoryPointDto(
    val date: String,
    val price: Float,
    /** True for reports the cleaner excluded; [reason] says why. */
    val flagged: Boolean = false,
    val reason: String? = null,
    /** Set when the cleaner repaired a unit or decimal slip; the AMIS value as published. */
    @SerialName("corrected_from") val correctedFrom: Float? = null,
    val correction: String? = null,
)

@Serializable
data class GapDto(val days: Int, val from: String, val to: String)

@Serializable
data class HistorySummaryDto(
    @SerialName("report_count") val reportCount: Int,
    @SerialName("window_days") val windowDays: Int,
    @SerialName("excluded_count") val excludedCount: Int,
    @SerialName("corrected_count") val correctedCount: Int,
    val latest: DatedPriceDto,
    @SerialName("days_since_latest") val daysSinceLatest: Int,
    @SerialName("longest_gap") val longestGap: GapDto? = null,
    val start: DatedPriceDto? = null,
    @SerialName("change_pct") val changePct: Float? = null,
    val high: DatedPriceDto? = null,
    val low: DatedPriceDto? = null,
    val mean: Float? = null,
)

@Serializable
data class HistoryDto(
    @SerialName("mandi_name") val mandiName: String,
    @SerialName("price_basis") val priceBasis: String,
    val from: String,
    val to: String,
    val points: List<HistoryPointDto>,
    val trend: List<DatedPriceDto>,
    @SerialName("trend_window_days") val trendWindowDays: Int,
    val summary: HistorySummaryDto? = null,
    @SerialName("data_as_of") val dataAsOf: String,
)

@Serializable
data class PeriodDto(val start: String? = null, val end: String? = null)

@Serializable
data class NextReportDto(
    val median: Float,
    val lower: Float,
    val upper: Float,
    @SerialName("confidence_level") val confidenceLevel: Double,
    @SerialName("tested_coverage") val testedCoverage: Double? = null,
    @SerialName("test_period") val testPeriod: PeriodDto? = null,
)

@Serializable
data class ForecastModelDto(
    val name: String,
    val method: String,
    val variant: String? = null,
    @SerialName("uses_weather") val usesWeather: Boolean = false,
    @SerialName("uses_other_mandis") val usesOtherMandis: Boolean = false,
    val version: String,
    @SerialName("trained_through") val trainedThrough: String? = null,
    val mae: Double? = null,
    val wape: Double? = null,
)

@Serializable
data class MovementDto(
    val level: Double,
    @SerialName("unchanged_share") val unchangedShare: Double? = null,
    @SerialName("move_range_pct") val moveRangePct: Double,
    @SerialName("move_lower") val moveLower: Float,
    @SerialName("move_upper") val moveUpper: Float,
    @SerialName("move_coverage") val moveCoverage: Double? = null,
)

@Serializable
data class WeatherContextDto(
    val belt: List<String>,
    @SerialName("window_start") val windowStart: String,
    @SerialName("window_end") val windowEnd: String,
    @SerialName("rain_mm") val rainMm: Double,
    @SerialName("rain_normal_mm") val rainNormalMm: Double,
    @SerialName("mean_temp_c") val meanTempC: Double,
    @SerialName("mean_temp_normal_c") val meanTempNormalC: Double,
    @SerialName("max_temp_c") val maxTempC: Double,
    val climatology: String,
    val source: String,
)

/** How far to trust a forecast: tested accuracy sets the level, today's conditions can lower it. */
@Serializable
data class ConfidenceDto(
    val level: String,
    val label: String,
    val score: Int? = null,
    @SerialName("typical_error_pct") val typicalErrorPct: Double? = null,
    @SerialName("hit_rate") val hitRate: Double? = null,
    val summary: String,
    val cautions: List<String> = emptyList(),
)

@Serializable
data class ForecastWarningDto(val code: String, val message: String)

@Serializable
data class ForecastDto(
    val commodity: String,
    @SerialName("mandi_id") val mandiId: String,
    @SerialName("mandi_name") val mandiName: String,
    @SerialName("typical_gap_days") val typicalGapDays: Double? = null,
    val latest: DatedPriceDto,
    val forecast: NextReportDto,
    val movement: MovementDto? = null,
    val confidence: ConfidenceDto? = null,
    @SerialName("weather_context") val weatherContext: WeatherContextDto? = null,
    @SerialName("change_pct") val changePct: Float,
    @SerialName("alert_triggered") val alertTriggered: Boolean,
    val model: ForecastModelDto,
    val warnings: List<ForecastWarningDto> = emptyList(),
    @SerialName("data_as_of") val dataAsOf: String,
    @SerialName("days_since_latest") val daysSinceLatest: Int,
    @SerialName("is_stale") val isStale: Boolean,
    val source: String,
)

@Serializable
data class CompareRowDto(
    @SerialName("mandi_id") val mandiId: String,
    val name: String,
    val latest: DatedPriceDto,
    @SerialName("period_change_pct") val periodChangePct: Float? = null,
    @SerialName("period_start") val periodStart: DatedPriceDto? = null,
    @SerialName("next_change_pct") val nextChangePct: Float? = null,
    @SerialName("report_count") val reportCount: Int,
    val sparkline: List<Float>,
    @SerialName("distance_km") val distanceKm: Double? = null,
    /** Latest report within the last 14 days, so the price is comparable today. */
    val current: Boolean = true,
    @SerialName("forecast_available") val forecastAvailable: Boolean = true,
)

@Serializable
data class BenchmarkDto(
    val model: String,
    val mae: Double? = null,
    val wape: Double? = null,
    val mape: Double? = null,
    @SerialName("interval_level") val intervalLevel: Double? = null,
    @SerialName("interval_coverage") val intervalCoverage: Double? = null,
    val observations: Int? = null,
    val selected: Boolean = false,
)

@Serializable
data class ActiveModelDto(
    val name: String,
    val version: String,
    @SerialName("trained_on") val trainedOn: String,
    @SerialName("training_start") val trainingStart: String? = null,
    @SerialName("training_end") val trainingEnd: String? = null,
    @SerialName("training_device") val trainingDevice: String? = null,
)

@Serializable
data class ValidationDto(
    @SerialName("test_start") val testStart: String? = null,
    @SerialName("test_end") val testEnd: String? = null,
)

@Serializable
data class SelectionDto(
    @SerialName("relative_mae_improvement") val relativeMaeImprovement: Double? = null,
    @SerialName("improvement_lower_95") val improvementLower95: Double? = null,
    val rule: String? = null,
    @SerialName("best_variant") val bestVariant: String? = null,
)

@Serializable
data class ModelInsightsDto(
    val commodity: String,
    @SerialName("active_model") val activeModel: ActiveModelDto,
    val validation: ValidationDto? = null,
    val selection: SelectionDto? = null,
    val benchmarks: List<BenchmarkDto>,
    val notes: List<String> = emptyList(),
)

// ---------------- Dashboard insights (GET /insights) ----------------

@Serializable
data class InsightKpisDto(
    @SerialName("latest_price") val latestPrice: Float,
    @SerialName("latest_date") val latestDate: String,
    @SerialName("change_pct") val changePct: Float? = null,
    @SerialName("change_since") val changeSince: String? = null,
    @SerialName("vs_punjab_pct") val vsPunjabPct: Float? = null,
    val rank: Int? = null,
    @SerialName("rank_of") val rankOf: Int? = null,
    @SerialName("distance_km") val distanceKm: Double? = null,
    @SerialName("unchanged_share") val unchangedShare: Double? = null,
    @SerialName("move_range_pct") val moveRangePct: Double? = null,
    /** True when the two numbers above describe this mandi's own past year rather than the crop. */
    val local: Boolean = false,
)

@Serializable
data class InsightDto(
    val kind: String,
    val tone: String,
    val title: String,
    val text: String,
    /** Set when tapping the card should switch to this mandi. */
    @SerialName("mandi_id") val mandiId: String? = null,
)

@Serializable
data class OriginDto(val label: String? = null, val lat: Double, val lon: Double)

@Serializable
data class InsightsDto(
    @SerialName("mandi_name") val mandiName: String,
    val headline: String,
    val outlook: String? = null,
    val kpis: InsightKpisDto,
    val insights: List<InsightDto> = emptyList(),
    @SerialName("forecast_note") val forecastNote: String? = null,
    val nearby: List<CompareRowDto> = emptyList(),
    val origin: OriginDto? = null,
    @SerialName("distance_note") val distanceNote: String? = null,
)

// ---------------- Long-range outlook (GET /outlook) ----------------

@Serializable
data class OutlookMetricsDto(
    @SerialName("mae_pct") val maePct: Double? = null,
    val coverage: Double? = null,
    @SerialName("width_pct") val widthPct: Double? = null,
)

@Serializable
data class OutlookTestedDto(
    val served: OutlookMetricsDto = OutlookMetricsDto(),
    val seasonal: OutlookMetricsDto = OutlookMetricsDto(),
    @SerialName("skill_vs_best_baseline") val skill: Double? = null,
    @SerialName("best_model") val bestModel: String? = null,
)

@Serializable
data class OutlookHorizonDto(
    val horizon: String,
    val days: Int,
    @SerialName("target_date") val targetDate: String,
    val method: String,
    @SerialName("method_label") val methodLabel: String,
    val median: Float,
    val lower: Float,
    val upper: Float,
    @SerialName("median_change_pct") val medianChangePct: Double,
    @SerialName("lower_change_pct") val lowerChangePct: Double,
    @SerialName("upper_change_pct") val upperChangePct: Double,
    @SerialName("seasonal_norm_change_pct") val seasonalNorm: List<Double> = emptyList(),
    val tested: OutlookTestedDto = OutlookTestedDto(),
    val confidence: ConfidenceDto? = null,
)

@Serializable
data class OutlookDto(
    @SerialName("origin_date") val originDate: String,
    @SerialName("latest_price") val latestPrice: Float,
    val horizons: List<OutlookHorizonDto>,
    val climate: Map<String, Double?> = emptyMap(),
    val backtest: String? = null,
)

// ---------------- Weather (GET /weather) ----------------

@Serializable
data class CurrentWeatherDto(
    val time: String,
    @SerialName("temp_c") val tempC: Double? = null,
    @SerialName("rh_pct") val rhPct: Double? = null,
    @SerialName("wind_u2_ms") val windU2: Double? = null,
    @SerialName("weather_code") val weatherCode: Int? = null,
    val condition: String? = null,
    @SerialName("is_day") val isDay: Boolean = true,
)

@Serializable
data class WeatherDayDto(
    val date: String,
    @SerialName("weather_code") val weatherCode: Int? = null,
    val condition: String? = null,
    @SerialName("t_max_c") val tMax: Double? = null,
    @SerialName("t_min_c") val tMin: Double? = null,
    @SerialName("precip_mm") val precipMm: Double? = null,
    @SerialName("precip_probability_pct") val precipProbability: Double? = null,
    @SerialName("rh_mean_pct") val rhMean: Double? = null,
    @SerialName("wind_u2_ms") val windU2: Double? = null,
    @SerialName("solar_rs_mj_m2") val solarRs: Double? = null,
    @SerialName("et0_mm") val et0Mm: Double? = null,
)

@Serializable
data class RecentWeatherDto(
    val source: String,
    val through: String,
    val days: Int,
    @SerialName("rain_mm") val rainMm: Double,
    @SerialName("rain_normal_mm") val rainNormalMm: Double,
    @SerialName("temp_mean_c") val tempMeanC: Double,
    @SerialName("temp_anomaly_c") val tempAnomalyC: Double,
    @SerialName("normal_period") val normalPeriod: String,
)

@Serializable
data class WeatherDto(
    @SerialName("district_id") val districtId: String,
    val lat: Double,
    val lon: Double,
    @SerialName("elevation_m") val elevationM: Double? = null,
    val current: CurrentWeatherDto,
    val days: List<WeatherDayDto>,
    val stale: Boolean = false,
    val source: String,
    @SerialName("data_as_of") val dataAsOf: String,
    val recent: RecentWeatherDto? = null,
)

// ---------------- Alerts, notifications, expenses, climate ----------------

@Serializable
data class AlertRuleDto(
    @SerialName("rule_id") val ruleId: Long,
    val commodity: String,
    @SerialName("mandi_id") val mandiId: String,
    @SerialName("mandi_name") val mandiName: String,
    val kind: String,
    @SerialName("threshold_pct") val thresholdPct: Double,
    val enabled: Boolean,
)

@Serializable
data class AlertRuleIn(
    val commodity: String,
    @SerialName("mandi_id") val mandiId: String,
    val kind: String,
    @SerialName("threshold_pct") val thresholdPct: Double,
    val enabled: Boolean = true,
)

@Serializable
data class AlertRulePatch(val enabled: Boolean? = null)

@Serializable
data class NotificationDto(
    @SerialName("notification_id") val id: Long,
    val kind: String,
    val commodity: String,
    @SerialName("mandi_id") val mandiId: String,
    val title: String,
    val body: String,
    @SerialName("report_date") val reportDate: String,
    @SerialName("created_at") val createdAt: String,
    val read: Boolean,
)

@Serializable
data class NotificationsDto(val items: List<NotificationDto>, @SerialName("unread_count") val unreadCount: Int)

@Serializable
data class ReadBody(val ids: List<Long>? = null)

@Serializable
data class ExpenseDto(
    @SerialName("expense_id") val id: Long,
    val category: String,
    @SerialName("amount_pkr") val amountPkr: Double,
    val note: String,
    @SerialName("spent_on") val spentOn: String,
)

@Serializable
data class ExpenseIn(val category: String, @SerialName("amount_pkr") val amountPkr: Double, val note: String)

@Serializable
data class LatestPriceDto(val price: Float, @SerialName("record_date") val recordDate: String)

@Serializable
data class SeasonNormalDto(@SerialName("mean_temp_c") val meanTempC: Double, @SerialName("rain_mm") val rainMm: Double)

@Serializable
data class DistrictClimateDto(val rabi: SeasonNormalDto, val kharif: SeasonNormalDto, val normal: String)

@Serializable
data class HealthDto(
    val status: String,
    @SerialName("data_as_of") val dataAsOf: String? = null,
    @SerialName("demo_mode") val demoMode: Boolean = false,
)

@Serializable
data class DemoBody(val demo: Boolean = true)
