package com.kisaanmadad.app.data

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

data class AmortizationYear(val year: Int, val principalPaid: Double, val interestPaid: Double, val balance: Double)

data class LoanResult(
    val emi: Double,
    val totalPayment: Double,
    val totalInterest: Double,
    val schedule: List<AmortizationYear>,
)

object FinanceEngine {

    /** EMI = P · r(1+r)^n / ((1+r)^n − 1), r = monthly fractional rate (Eq. 5.5). */
    fun loan(principal: Double, annualRatePct: Double, months: Int): LoanResult {
        val r = annualRatePct / 12 / 100
        val emi = if (r == 0.0) principal / months
        else principal * r * (1 + r).pow(months) / ((1 + r).pow(months) - 1)

        val years = ArrayList<AmortizationYear>()
        var balance = principal
        var yp = 0.0
        var yi = 0.0
        for (m in 1..months) {
            val interest = balance * r
            val princ = emi - interest
            balance = (balance - princ).coerceAtLeast(0.0)
            yp += princ; yi += interest
            if (m % 12 == 0 || m == months) {
                years += AmortizationYear((m + 11) / 12, yp, yi, balance)
                yp = 0.0; yi = 0.0
            }
        }
        val total = emi * months
        return LoanResult(emi, total, total - principal, years)
    }

    /** Gross revenue from yield in tonnes and the mandi rate per 40 kg (25 maunds per tonne). */
    fun revenue(yieldTonnes: Double, pricePer40kg: Double): Double = yieldTonnes * 25 * pricePer40kg

    /** N_p = (Current Mandi Price × Y) − E_total (Eq. 5.6). */
    fun netProfit(revenue: Double, expenses: Double): Double = revenue - expenses
}

private val pkr = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 0 }
private val dec1 = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 1; minimumFractionDigits = 1 }

fun Double.pkr(): String = "Rs " + pkr.format(this)
fun Double.grouped(): String = pkr.format(this)
fun Float.grouped(): String = pkr.format(this.toDouble())
fun Double.one(): String = dec1.format(this)
fun Float.one(): String = dec1.format(this.toDouble())

/** Compact currency for KPI tiles: Rs 1.25 Cr, Rs 4.8 Lac, Rs 12.5K. */
fun Double.pkrCompact(): String {
    val a = abs(this)
    val sign = if (this < 0) "−" else ""
    return when {
        a >= 1e7 -> "${sign}Rs ${"%.2f".format(a / 1e7)} Cr"
        a >= 1e5 -> "${sign}Rs ${"%.1f".format(a / 1e5)} Lac"
        a >= 1e3 -> "${sign}Rs ${"%.1f".format(a / 1e3)}K"
        else -> "${sign}Rs ${a.toInt()}"
    }
}

fun Double.m3Compact(): String = when {
    this >= 1e6 -> "${"%.2f".format(this / 1e6)} M m³"
    this >= 1e3 -> "${"%.1f".format(this / 1e3)}K m³"
    else -> "${this.toInt()} m³"
}
