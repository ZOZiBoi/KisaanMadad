@file:OptIn(ExperimentalMaterial3Api::class)

package com.kisaanmadad.app.ui.screens.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.kisaanmadad.app.data.*
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*

/** Revenue inputs are hoisted here so the Summary tab can compute the gross margin. */
private object RevenueState {
    var commodity by mutableStateOf(Commodity.WHEAT)
    var mandi by mutableStateOf(Mandis[1])
    var areaAcres by mutableStateOf("5000")
    var yieldPerAcre by mutableFloatStateOf(1.65f)
    var priceOverride by mutableStateOf("")
}

// =============================================================================================
// Financial planning (SRS 4.2.4, Use case 4.5)
// =============================================================================================

@Composable
fun FinanceScreen() {
    var tab by remember { mutableIntStateOf(0) }
    KmPage("Financial Planner", "Deterministic, works fully offline", showNavInset = false) {
        SegmentedControl(listOf("Summary", "Revenue", "Expenses", "Loan"), tab, { tab = it }, accent = Violet)
        when (tab) {
            0 -> SummaryTab(onGoto = { tab = it })
            1 -> RevenueTab()
            2 -> ExpensesTab()
            else -> LoanTab()
        }
    }
}

private fun livePrice(): Double = ForecastEngine.latestPrice(RevenueState.commodity, RevenueState.mandi)
private fun effectivePrice(): Double = RevenueState.priceOverride.toDoubleOrNull() ?: livePrice()
private fun yieldTonnes(): Double = (RevenueState.areaAcres.toDoubleOrNull() ?: 0.0) * RevenueState.yieldPerAcre
private fun revenueNow(): Double = FinanceEngine.revenue(yieldTonnes(), effectivePrice())

// ---------------------------------------------------------------------------------------------
// Summary — gross margin (SRS 4.2.4-4) and net profitability Np (Eq. 5.6)
// ---------------------------------------------------------------------------------------------

@Composable
private fun SummaryTab(onGoto: (Int) -> Unit) {
    val revenue = revenueNow()
    val expenses = AppState.expenses.sumOf { it.amount }
    val np = FinanceEngine.netProfit(revenue, expenses)
    val margin = if (revenue > 0) np / revenue * 100 else 0.0

    GradientCard(KmBrush.finance) {
        Eyebrow("Net profitability · Np", Color.White.copy(alpha = 0.7f))
        Text(np.pkrCompact(), color = Color.White, style = MaterialTheme.typography.headlineLarge)
        Text("${RevenueState.commodity.label} · ${yieldTonnes().grouped()} t @ Rs ${effectivePrice().grouped()}/40 kg", color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Glass("Revenue", revenue.pkrCompact(), Modifier.weight(1f))
            Glass("Expenses", expenses.pkrCompact(), Modifier.weight(1f))
            Glass("Margin", "${margin.one()}%", Modifier.weight(1f))
        }
    }

    KmCard {
        Text("Revenue vs cost structure", style = MaterialTheme.typography.titleMedium, color = Ink)
        Spacer(Modifier.height(12.dp))
        BarChart(
            values = listOf(revenue.toFloat(), expenses.toFloat(), np.coerceAtLeast(0.0).toFloat()),
            labels = listOf("Revenue", "Expenses", "Net profit"),
            colors = listOf(Leaf, Clay, Violet),
            valueLabels = listOf(revenue.pkrCompact(), expenses.pkrCompact(), np.pkrCompact()),
            modifier = Modifier.fillMaxWidth().height(170.dp),
        )
        Spacer(Modifier.height(12.dp))
        ProgressRow("Gross margin", (margin / 100).toFloat(), if (margin >= 25) Success else Warning, "${margin.one()}%")
        Spacer(Modifier.height(10.dp))
        ProgressRow("Cost-to-revenue ratio", (expenses / revenue.coerceAtLeast(1.0)).toFloat(), Clay, "${(expenses / revenue.coerceAtLeast(1.0) * 100).one()}%")
    }

    val breakEvenPrice = if (yieldTonnes() > 0) expenses / (yieldTonnes() * 25) else 0.0
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatTile("Break-even price", "Rs ${breakEvenPrice.grouped()}", Modifier.weight(1f), Icons.Rounded.Flag, WheatDeep, "per 40 kg")
        StatTile("Cost per acre", "Rs ${(expenses / (RevenueState.areaAcres.toDoubleOrNull() ?: 1.0)).grouped()}", Modifier.weight(1f), Icons.Rounded.Landscape, Teal, "${RevenueState.areaAcres} acres")
    }
    FormulaCard(
        "Net profitability (Eq. 5.6)",
        "Np = (Current Mandi Price × Y) − E_total",
        "Y is expected yield converted to 40 kg units; E_total sums all tracked expense categories including arthi commission.",
        accent = Violet,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SecondaryButton("Edit revenue", { onGoto(1) }, Modifier.weight(1f), Icons.Rounded.Edit, Violet)
        SecondaryButton("Add expense", { onGoto(2) }, Modifier.weight(1f), Icons.Rounded.Add, Violet)
    }
}

@Composable
private fun Glass(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.14f)).padding(12.dp)) {
        Text(label, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
        Text(value, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
    }
}

// ---------------------------------------------------------------------------------------------
// Revenue projection (SRS 4.2.4-2)
// ---------------------------------------------------------------------------------------------

@Composable
private fun RevenueTab() {
    val live = livePrice()
    val price = effectivePrice()
    val y = yieldTonnes()
    val revenue = FinanceEngine.revenue(y, price)
    val forecast = remember(RevenueState.commodity, RevenueState.mandi) { ForecastEngine.forecast(RevenueState.commodity, RevenueState.mandi, 30) }

    KmCard {
        Text("Crop & market", style = MaterialTheme.typography.titleMedium, color = Ink)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Commodity.entries.forEach { c ->
                ChoiceChip(c.label.substringBefore(" ("), c == RevenueState.commodity, {
                    RevenueState.commodity = c
                    RevenueState.priceOverride = ""
                    RevenueState.yieldPerAcre = when (c) { Commodity.WHEAT -> 1.65f; Commodity.COTTON -> 0.85f; Commodity.RICE -> 1.3f }
                }, accent = Violet)
            }
        }
        Spacer(Modifier.height(14.dp))
        KmDropdown("Reference mandi (PAMRA)", Mandis, RevenueState.mandi, { RevenueState.mandi = it; RevenueState.priceOverride = "" }, { it.name }, leading = Icons.Rounded.Storefront)
        Spacer(Modifier.height(14.dp))
        KmTextField(RevenueState.areaAcres, { v -> if (v.all(Char::isDigit) && v.length <= 7) RevenueState.areaAcres = v }, "Cultivated area", leading = Icons.Rounded.Landscape, suffix = "acres", keyboardType = KeyboardType.Number)
        Spacer(Modifier.height(12.dp))
        LabeledSlider("Expected yield", "${"%.2f".format(RevenueState.yieldPerAcre)} t/acre", RevenueState.yieldPerAcre, { RevenueState.yieldPerAcre = it }, 0.3f..3f, accent = Violet, minLabel = "0.3", maxLabel = "3.0 t/acre")
        Spacer(Modifier.height(6.dp))
        KmTextField(
            RevenueState.priceOverride, { v -> if (v.all { it.isDigit() || it == '.' } && v.length <= 7) RevenueState.priceOverride = v },
            "Mandi rate (leave blank for live)", placeholder = "Live: ${live.grouped()}", leading = Icons.Rounded.Sell, suffix = "Rs / 40 kg",
            keyboardType = KeyboardType.Decimal,
        )
    }

    KmCard(color = VioletSoft.copy(alpha = 0.6f), border = Violet.copy(alpha = 0.2f)) {
        Eyebrow("Projected gross revenue", Violet)
        Text(revenue.pkr(), style = MaterialTheme.typography.headlineMedium, color = Ink)
        Text("${y.grouped()} t × 25 maund/t × Rs ${price.grouped()}", style = MaterialTheme.typography.bodySmall, color = InkSoft)
    }

    SectionHeader("Price scenarios (from 30-day forecast)")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Scenario("Pessimistic", forecast.lower.last().toDouble(), y, Clay, Modifier.weight(1f))
        Scenario("Median", forecast.end.toDouble(), y, Violet, Modifier.weight(1f))
        Scenario("Optimistic", forecast.upper.last().toDouble(), y, Leaf, Modifier.weight(1f))
    }
    InfoBanner(
        text = "Scenario revenues use the CNN-LSTM 95% interval at day +30, helping planners stress-test procurement and credit decisions.",
        icon = Icons.Rounded.Insights, color = Violet,
    )
}

@Composable
private fun Scenario(label: String, price: Double, y: Double, color: Color, modifier: Modifier) {
    KmCard(modifier, padding = 12.dp) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.height(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = InkMuted)
        Text(FinanceEngine.revenue(y, price).pkrCompact(), style = MaterialTheme.typography.titleSmall, color = Ink, maxLines = 1)
        Text("Rs ${price.grouped()}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
    }
}

// ---------------------------------------------------------------------------------------------
// Expense tracker (SRS 4.2.4-3)
// ---------------------------------------------------------------------------------------------

@Composable
private fun ExpensesTab() {
    var showSheet by remember { mutableStateOf(false) }
    val total = AppState.expenses.sumOf { it.amount }
    val byCat = AppState.expenses.groupBy { it.category }.mapValues { e -> e.value.sumOf { it.amount } }.toList().sortedByDescending { it.second }

    KmCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DonutChart(
                slices = byCat.map { it.second.toFloat() to it.first.color },
                modifier = Modifier.size(150.dp),
                thickness = 20.dp,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Total", style = MaterialTheme.typography.labelSmall, color = InkMuted)
                    Text(total.pkrCompact(), style = MaterialTheme.typography.titleSmall, color = Ink, textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                byCat.take(6).forEach { (cat, amt) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(cat.color))
                        Spacer(Modifier.width(6.dp))
                        Text(cat.label, style = MaterialTheme.typography.bodySmall, color = InkSoft, modifier = Modifier.weight(1f), maxLines = 1)
                        Text("${(amt / total * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = Ink)
                    }
                }
            }
        }
    }

    PrimaryButton("Add expense", onClick = { showSheet = true }, icon = Icons.Rounded.Add, container = Violet)

    SectionHeader("Entries (${AppState.expenses.size})")
    AppState.expenses.forEach { e ->
        KmCard(padding = 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(categoryIcon(e.category), e.category.color, size = 42.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.category.label, style = MaterialTheme.typography.titleSmall, color = Ink)
                    Text("${e.note} · ${e.date}", style = MaterialTheme.typography.bodySmall, color = InkMuted, maxLines = 1)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(e.amount.pkrCompact(), style = MaterialTheme.typography.titleSmall, color = Ink)
                    Icon(
                        Icons.Rounded.DeleteOutline, "Delete", tint = InkMuted,
                        modifier = Modifier.size(20.dp).clip(CircleShape).clickable { AppState.expenses.remove(e) }
                    )
                }
            }
        }
    }

    if (showSheet) {
        AddExpenseSheet(onDismiss = { showSheet = false }) {
            AppState.expenses.add(0, it); showSheet = false
        }
    }
}

private fun categoryIcon(c: ExpenseCategory) = when (c) {
    ExpenseCategory.SEED -> Icons.Rounded.Spa
    ExpenseCategory.FERTILIZER -> Icons.Rounded.Science
    ExpenseCategory.PESTICIDE -> Icons.Rounded.BugReport
    ExpenseCategory.IRRIGATION -> Icons.Rounded.WaterDrop
    ExpenseCategory.LABOUR -> Icons.Rounded.Groups
    ExpenseCategory.TRANSPORT -> Icons.Rounded.LocalShipping
    ExpenseCategory.ARTHI -> Icons.Rounded.Handshake
    ExpenseCategory.MACHINERY -> Icons.Rounded.Agriculture
}

@Composable
private fun AddExpenseSheet(onDismiss: () -> Unit, onSave: (Expense) -> Unit) {
    var cat by remember { mutableStateOf(ExpenseCategory.FERTILIZER) }
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Paper, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Add expense", style = MaterialTheme.typography.titleLarge, color = Ink)
            FieldLabel("Category")
            Row(Modifier.horizontalScroll(rememberScrollState()).offset(y = (-8).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpenseCategory.entries.forEach { c ->
                    ChoiceChip(c.label, c == cat, { cat = c }, accent = c.color, leading = { Icon(categoryIcon(c), null, tint = if (c == cat) Color.White else c.color, modifier = Modifier.size(16.dp)) })
                }
            }
            KmTextField(amount, { v -> if (v.all(Char::isDigit) && v.length <= 10) amount = v }, "Amount", leading = Icons.Rounded.Payments, suffix = "PKR", keyboardType = KeyboardType.Number)
            KmTextField(note, { note = it }, "Description", placeholder = "e.g. Urea top-dressing", leading = Icons.Rounded.Notes)
            PrimaryButton("Save expense", onClick = {
                onSave(Expense(System.currentTimeMillis(), cat, amount.toDouble(), note.ifBlank { cat.label }, "Today"))
            }, enabled = (amount.toDoubleOrNull() ?: 0.0) > 0, icon = Icons.Rounded.Check, container = Violet)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Loan amortisation (SRS 4.2.4-1, Eq. 5.5)
// ---------------------------------------------------------------------------------------------

@Composable
private fun LoanTab() {
    var principal by remember { mutableFloatStateOf(25_000_000f) }
    var rate by remember { mutableFloatStateOf(14.5f) }
    var years by remember { mutableFloatStateOf(3f) }
    val months = (years * 12).toInt()
    val result = remember(principal, rate, months) { FinanceEngine.loan(principal.toDouble(), rate.toDouble(), months) }
    val interestShare = (result.totalInterest / result.totalPayment).toFloat()

    GradientCard(KmBrush.finance) {
        Eyebrow("Equated monthly instalment", Color.White.copy(alpha = 0.7f))
        Text(result.emi.pkr(), color = Color.White, style = MaterialTheme.typography.headlineLarge)
        Text("$months months at ${rate.one()}% p.a.", color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Glass("Principal", principal.toDouble().pkrCompact(), Modifier.weight(1f))
            Glass("Interest", result.totalInterest.pkrCompact(), Modifier.weight(1f))
            Glass("Total", result.totalPayment.pkrCompact(), Modifier.weight(1f))
        }
    }

    KmCard {
        Text("Loan parameters", style = MaterialTheme.typography.titleMedium, color = Ink)
        Spacer(Modifier.height(8.dp))
        LabeledSlider("Principal (P)", principal.toDouble().pkrCompact(), principal, { principal = (it / 100_000).toInt() * 100_000f }, 500_000f..100_000_000f, accent = Violet, minLabel = "5 Lac", maxLabel = "10 Cr")
        LabeledSlider("Annual interest rate (r)", "${rate.one()}%", rate, { rate = (it * 10).toInt() / 10f }, 0f..30f, accent = Violet, minLabel = "0%", maxLabel = "30%")
        LabeledSlider("Tenure (n)", "${years.toInt()} yr · $months mo", years, { years = it }, 1f..10f, steps = 8, accent = Violet, minLabel = "1 yr", maxLabel = "10 yr")
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("ZTBL" to 14.5f, "Kissan Package" to 0f, "Commercial" to 21f).forEach { (n, r) ->
                ChoiceChip(n, rate == r, { rate = r }, accent = Violet)
            }
        }
    }

    KmCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DonutChart(
                listOf((1 - interestShare) to Violet, interestShare to Wheat),
                Modifier.size(110.dp), thickness = 16.dp,
            ) { Text("${(interestShare * 100).toInt()}%", style = MaterialTheme.typography.titleMedium, color = Ink) }
            Spacer(Modifier.width(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LegendDot(Violet, "Principal ${(100 - interestShare * 100).toInt()}%")
                LegendDot(Wheat, "Interest ${(interestShare * 100).toInt()}%")
                Text("Share of total repayment that goes to interest.", style = MaterialTheme.typography.bodySmall, color = InkMuted)
            }
        }
    }

    SectionHeader("Amortisation by year")
    KmCard {
        StackedBarChart(
            first = result.schedule.map { it.principalPaid.toFloat() },
            second = result.schedule.map { it.interestPaid.toFloat() },
            labels = result.schedule.map { "Y${it.year}" },
            firstColor = Violet, secondColor = Wheat,
            modifier = Modifier.fillMaxWidth().height(150.dp),
        )
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            listOf("Year", "Principal", "Interest", "Balance").forEach {
                Text(it.uppercase(), style = MaterialTheme.typography.labelSmall, color = InkMuted, modifier = Modifier.weight(1f))
            }
        }
        KmDivider()
        result.schedule.forEach { y ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Text("${y.year}", style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.weight(1f))
                Text(y.principalPaid.pkrCompact(), style = MaterialTheme.typography.bodySmall, color = Ink, modifier = Modifier.weight(1f))
                Text(y.interestPaid.pkrCompact(), style = MaterialTheme.typography.bodySmall, color = WheatDeep, modifier = Modifier.weight(1f))
                Text(y.balance.pkrCompact(), style = MaterialTheme.typography.bodySmall, color = InkSoft, modifier = Modifier.weight(1f))
            }
        }
    }
    FormulaCard(
        "Equated monthly instalment (Eq. 5.5)",
        "EMI = P × r(1 + r)ⁿ / ((1 + r)ⁿ − 1)",
        "P principal · r monthly fractional rate (annual ÷ 12 ÷ 100) · n tenure in months.",
        accent = Violet,
    )
}

@Preview(showBackground = true, heightDp = 1600)
@Composable
private fun FinancePreview() = KisaanMadadTheme { FinanceScreen() }
