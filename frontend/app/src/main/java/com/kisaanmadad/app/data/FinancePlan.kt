package com.kisaanmadad.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kisaanmadad.app.data.remote.KisaanApi

/**
 * Revenue-planner inputs, shared by the Financial Planner and the Home snapshot. The mandi rate is
 * the latest AMIS report at the chosen mandi (GET /prices/latest) unless the user types a rate.
 */
object FinancePlan {
    var commodity by mutableStateOf(Commodity.WHEAT)
    var mandiId by mutableStateOf<String?>(null)
    var mandiName by mutableStateOf("")
    var areaAcres by mutableStateOf("5000")
    var yieldPerAcre by mutableFloatStateOf(1.65f)
    var priceOverride by mutableStateOf("")
    var livePrice by mutableStateOf<Double?>(null)
    var priceDate by mutableStateOf("")

    val effectivePrice: Double? get() = priceOverride.toDoubleOrNull() ?: livePrice
    // Rounded to 0.01 t so float slider steps do not leak into revenue figures.
    val yieldTonnes: Double get() = Math.round((areaAcres.toDoubleOrNull() ?: 0.0) * yieldPerAcre.toDouble() * 100) / 100.0
    val revenue: Double? get() = effectivePrice?.let { FinanceEngine.revenue(yieldTonnes, it) }

    fun selectCommodity(c: Commodity) {
        commodity = c
        mandiId = null
        livePrice = null
        priceOverride = ""
        yieldPerAcre = when (c) { Commodity.WHEAT -> 1.65f; Commodity.COTTON -> 0.85f; else -> 1.3f }
    }

    fun selectMandi(id: String, name: String) {
        mandiId = id
        mandiName = name
        livePrice = null
        priceOverride = ""
    }

    /** Loads the latest AMIS price, picking the mandi nearest [district] if none is chosen yet. */
    suspend fun loadPrice(district: District) {
        if (mandiId == null) {
            val nearest = KisaanApi.mandis(commodity.apiId, district.lat, district.lon).firstOrNull() ?: return
            mandiId = nearest.id
            mandiName = nearest.name
        }
        val latest = KisaanApi.latestPrice(commodity.apiId, mandiId!!)
        livePrice = latest.price.toDouble()
        priceDate = latest.recordDate
    }
}
