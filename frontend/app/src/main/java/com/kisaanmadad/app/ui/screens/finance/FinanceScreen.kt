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
import com.kisaanmadad.app.data.remote.KisaanApi
import kotlinx.coroutines.launch
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*


// =============================================================================================
// Financial planning (SRS 4.2.4, Use case 4.5)
// =============================================================================================

@Composable
fun FinanceScreen() {
    var tab by remember { mutableIntStateOf(0) }
    val district = AppState.district
    // Latest AMIS rate for the chosen mandi, and the saved expense entries.
    val price = rememberRemote(FinancePlan.commodity, FinancePlan.mandiId, district) {
        if (FinancePlan.livePrice == null) FinancePlan.loadPrice(district)
        FinancePlan.livePrice
    }
    val expenses = rememberRemote(Unit) { Sync.loadExpenses() }
    KmPage("Financial Planner", "Revenue, costs and loans at live mandi rates", showNavInset = false) {
        OfflineBanner()
        SegmentedControl(listOf("Summary", "Revenue", "Expenses", "Loan"), tab, { tab = it }, accent = Violet)
        when (tab) {
            0 -> if (FinancePlan.effectivePrice == null) RemotePlaceholder(price, "the mandi rate") else SummaryTab(onGoto = { tab = it })
            1 -> RevenueTab()
            2 -> ExpensesTab(expenses)
            else -> LoanTab()
        }
    }
}

private fun effectivePrice(): Double = FinancePlan.effectivePrice ?: 0.0
private fun yieldTonnes(): Double = FinancePlan.yieldTonnes
private fun revenueNow(): Double = FinancePlan.revenue ?: 0.0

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
        Text("${FinancePlan.commodity.label} · ${yieldTonnes().grouped()} t @ Rs ${effectivePrice().grouped()}/40 kg", color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall)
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
        StatTile("Cost per acre", "Rs ${(expenses / (FinancePlan.areaAcres.toDoubleOrNull() ?: 1.0)).grouped()}", Modifier.weight(1f), Icons.Rounded.Landscape, Teal, "${FinancePlan.areaAcres} acres")
    }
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
    val district = AppState.district
    val live = FinancePlan.livePrice
    val price = effectivePrice()
    val y = yieldTonnes()
    val revenue = FinanceEngine.revenue(y, price)
    val mandis = rememberRemote(FinancePlan.commodity, district) { KisaanApi.mandis(FinancePlan.commodity.apiId, district.lat, district.lon) }
    // Price scenarios from the 3-month outlook for this mandi (expected price and its 80% range).
    val outlook = rememberRemote(FinancePlan.commodity, FinancePlan.mandiId) {
        FinancePlan.mandiId?.let { KisaanApi.outlook(FinancePlan.commodity.apiId, it) }
    }

    KmCard {
        Text("Crop & market", style = MaterialTheme.typography.titleMedium, color = Ink)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Commodity.entries.filter { it.fieldCrop }.forEach { c ->
                ChoiceChip(c.label.substringBefore(" ("), c == FinancePlan.commodity, { FinancePlan.selectCommodity(c) }, accent = Violet)
            }
        }
        Spacer(Modifier.height(14.dp))
        val list = mandis.data.orEmpty()
        val selected = list.firstOrNull { it.id == FinancePlan.mandiId } ?: list.firstOrNull()
        if (selected != null) {
            KmDropdown("Reference mandi (AMIS)", list, selected, { FinancePlan.selectMandi(it.id, it.name) },
                { m -> listOfNotNull(m.name, m.distanceKm?.let { "${it.toInt()} km" }).joinToString(" · ") }, leading = Icons.Rounded.Storefront)
        } else {
            RemotePlaceholder(mandis, "mandis", height = 56.dp)
        }
        Spacer(Modifier.height(14.dp))
        KmTextField(FinancePlan.areaAcres, { v -> if (v.all(Char::isDigit) && v.length <= 7) FinancePlan.areaAcres = v }, "Cultivated area", leading = Icons.Rounded.Landscape, suffix = "acres", keyboardType = KeyboardType.Number)
        Spacer(Modifier.height(12.dp))
        LabeledSlider("Expected yield", "${"%.2f".format(FinancePlan.yieldPerAcre)} t/acre", FinancePlan.yieldPerAcre, { FinancePlan.yieldPerAcre = it }, 0.3f..3f, accent = Violet, minLabel = "0.3", maxLabel = "3.0 t/acre")
        Spacer(Modifier.height(6.dp))
        KmTextField(
            FinancePlan.priceOverride, { v -> if (v.all { it.isDigit() || it == '.' } && v.length <= 7) FinancePlan.priceOverride = v },
            "Mandi rate (leave blank for latest AMIS)", placeholder = live?.let { "AMIS ${FinancePlan.priceDate}: ${it.grouped()}" } ?: "Loading…", leading = Icons.Rounded.Sell, suffix = "Rs / 40 kg",
            keyboardType = KeyboardType.Decimal,
        )
    }

    KmCard(color = VioletSoft.copy(alpha = 0.6f), border = Violet.copy(alpha = 0.2f)) {
        Eyebrow("Projected gross revenue", Violet)
        Text(revenue.pkr(), style = MaterialTheme.typography.headlineMedium, color = Ink)
        Text("${y.grouped()} t × 25 maund/t × Rs ${price.grouped()}", style = MaterialTheme.typography.bodySmall, color = InkSoft)
    }

    SectionHeader("Price scenarios in 3 months")
    val threeMonths = outlook.data?.horizons?.firstOrNull { it.horizon == "3m" }
    if (threeMonths == null) {
        RemotePlaceholder(outlook, "the price outlook", height = 90.dp)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Scenario("Low", threeMonths.lower.toDouble(), y, Clay, Modifier.weight(1f))
            Scenario("Expected", threeMonths.median.toDouble(), y, Violet, Modifier.weight(1f))
            Scenario("High", threeMonths.upper.toDouble(), y, Leaf, Modifier.weight(1f))
        }
        InfoBanner(
            text = "Expected price at ${FinancePlan.mandiName} around ${threeMonths.targetDate}, with the range 8 in 10 outcomes fall inside" +
                (threeMonths.confidence?.let { " (${it.label.lowercase()})" } ?: "") + ". Use it to stress-test procurement and credit decisions.",
            icon = Icons.Rounded.Insights, color = Violet,
        )
    }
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
private fun ExpensesTab(load: RemoteState<Unit>) {
    var showSheet by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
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

    error?.let { InfoBanner(text = it, icon = Icons.Rounded.CloudOff, color = Danger) }
    SectionHeader("Entries (${AppState.expenses.size})")
    if (AppState.expenses.isEmpty()) {
        if (load.error != null) RemotePlaceholder(load, "expenses", height = 80.dp)
        else KmCard { Text("No expenses yet. Add seed, fertilizer, labour and other costs to track the gross margin.", color = InkMuted) }
    }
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
                        modifier = Modifier.size(20.dp).clip(CircleShape).clickable {
                            scope.launch { error = runCatching { Sync.deleteExpense(e) }.exceptionOrNull()?.message }
                        }
                    )
                }
            }
        }
    }

    if (showSheet) {
        AddExpenseSheet(onDismiss = { showSheet = false }) { e ->
            showSheet = false
            scope.launch { error = runCatching { Sync.addExpense(e.category, e.amount, e.note) }.exceptionOrNull()?.message }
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
}

@Preview(showBackground = true, heightDp = 1600)
@Composable
private fun FinancePreview() = KisaanMadadTheme { FinanceScreen() }
