package com.kisaanmadad.app.data

import com.kisaanmadad.app.data.remote.AlertRuleDto
import com.kisaanmadad.app.data.remote.AlertRuleIn
import com.kisaanmadad.app.data.remote.ConsentDto
import com.kisaanmadad.app.data.remote.ProfileUpdate
import com.kisaanmadad.app.data.remote.ExpenseDto
import com.kisaanmadad.app.data.remote.ExpenseIn
import com.kisaanmadad.app.data.remote.KisaanApi
import com.kisaanmadad.app.data.remote.NotificationDto
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/** Loads server-backed lists into [AppState] and applies the user's changes to the server. */
object Sync {
    private val dayMonth = DateTimeFormatter.ofPattern("d MMM")

    // ---------------- Alert rules ----------------

    private fun AlertRuleDto.toModel() = PriceAlertRule(
        id = ruleId,
        commodity = Commodity.entries.firstOrNull { it.apiId == commodity } ?: Commodity.WHEAT,
        mandiId = mandiId,
        mandi = mandiName,
        kind = AlertKind.entries.firstOrNull { it.api == kind } ?: AlertKind.PRICE_SPIKE,
        thresholdPct = thresholdPct.toInt(),
        enabled = enabled,
    )

    suspend fun loadAlertRules() {
        val rules = KisaanApi.alertRules().map { it.toModel() }
        AppState.alertRules.clear(); AppState.alertRules.addAll(rules)
    }

    suspend fun addAlertRule(commodity: Commodity, mandiId: String, kind: AlertKind, thresholdPct: Int) {
        val saved = KisaanApi.addAlertRule(AlertRuleIn(commodity.apiId, mandiId, kind.api, thresholdPct.toDouble()))
        AppState.alertRules.add(saved.toModel())
        loadNotifications() // a new rule is checked against the latest reports straight away
    }

    suspend fun setAlertRuleEnabled(rule: PriceAlertRule, enabled: Boolean) {
        val saved = KisaanApi.setAlertRuleEnabled(rule.id, enabled).toModel()
        val i = AppState.alertRules.indexOfFirst { it.id == rule.id }
        if (i >= 0) AppState.alertRules[i] = saved
    }

    suspend fun deleteAlertRule(rule: PriceAlertRule) {
        KisaanApi.deleteAlertRule(rule.id)
        AppState.alertRules.removeAll { it.id == rule.id }
    }

    // ---------------- Notifications ----------------

    private fun NotificationDto.toModel() = Notice(
        id = id,
        title = title,
        body = body,
        time = runCatching { OffsetDateTime.parse(createdAt).toInstant().toEpochMilli() }.getOrNull()
            ?.let(::relativeTime) ?: reportDate,
        type = NoticeType.PRICE,
        unread = !read,
    )

    /** Fetches triggered alerts (the server evaluates the rules first) and returns them. */
    suspend fun loadNotifications(): List<NotificationDto> {
        val result = KisaanApi.notifications()
        AppState.notices.clear(); AppState.notices.addAll(result.items.map { it.toModel() })
        return result.items
    }

    suspend fun markAllRead() {
        KisaanApi.markNotificationsRead()
        val copy = AppState.notices.map { it.copy(unread = false) }
        AppState.notices.clear(); AppState.notices.addAll(copy)
    }

    // ---------------- Profile ----------------

    /** Sends the current profile (e.g. after a language change) to PUT /me; consent was given at sign-up. */
    suspend fun saveProfile() {
        val saved = KisaanApi.updateMe(
            ProfileUpdate(
                name = AppState.name,
                designation = AppState.designation,
                department = AppState.department,
                districtId = AppState.district.id,
                jurisdictionHa = AppState.jurisdictionHa,
                prefLanguage = AppState.language.code.lowercase(),
                shareLocation = AppState.shareLocation,
                consent = ConsentDto(pii = true),
            ),
        )
        AppState.applyProfile(saved)
    }

    // ---------------- Expenses ----------------

    private fun ExpenseDto.toModel() = Expense(
        id = id,
        category = ExpenseCategory.entries.firstOrNull { it.name.lowercase() == category } ?: ExpenseCategory.MACHINERY,
        amount = amountPkr,
        note = note,
        date = runCatching { LocalDate.parse(spentOn).format(dayMonth) }.getOrDefault(spentOn),
    )

    suspend fun loadExpenses() {
        val items = KisaanApi.expenses().map { it.toModel() }
        AppState.expenses.clear(); AppState.expenses.addAll(items)
    }

    suspend fun addExpense(category: ExpenseCategory, amount: Double, note: String) {
        val saved = KisaanApi.addExpense(ExpenseIn(category.name.lowercase(), amount, note))
        AppState.expenses.add(0, saved.toModel())
    }

    suspend fun deleteExpense(expense: Expense) {
        KisaanApi.deleteExpense(expense.id)
        AppState.expenses.removeAll { it.id == expense.id }
    }
}

/** District inputs for the crop advisor: NASA POWER season normals and the nearest reporting mandi. */
data class CropContext(val rabi: SeasonClimate, val kharif: SeasonClimate, val nearestMandiKm: Double) {
    fun climate(season: Season) = if (season == Season.RABI) rabi else kharif
}

suspend fun loadCropContext(district: District): CropContext {
    val normals = KisaanApi.districtClimate(district.id)
    val nearest = KisaanApi.mandis(Commodity.WHEAT.apiId, district.lat, district.lon).mapNotNull { it.distanceKm }.minOrNull() ?: 0.0
    return CropContext(
        SeasonClimate(normals.rabi.meanTempC, normals.rabi.rainMm.toInt()),
        SeasonClimate(normals.kharif.meanTempC, normals.kharif.rainMm.toInt()),
        nearest,
    )
}

/** Latest AMIS price (PKR/40kg) at the mandi nearest the district for a commodity, with the mandi name. */
suspend fun nearestMandiPrice(commodity: Commodity, district: District): Pair<String, Double>? {
    val mandi = KisaanApi.mandis(commodity.apiId, district.lat, district.lon).firstOrNull() ?: return null
    return mandi.name to KisaanApi.latestPrice(commodity.apiId, mandi.id).price.toDouble()
}
