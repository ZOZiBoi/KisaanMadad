package com.kisaanmadad.app.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kisaanmadad.app.BuildConfig
import com.kisaanmadad.app.data.AlertWorker
import com.kisaanmadad.app.data.AppLanguage
import com.kisaanmadad.app.data.AppState
import com.kisaanmadad.app.data.Commodity
import com.kisaanmadad.app.data.Sync
import com.kisaanmadad.app.data.loadCropContext
import com.kisaanmadad.app.data.remote.KisaanApi
import com.kisaanmadad.app.data.remote.Session
import com.kisaanmadad.app.data.grouped
import com.kisaanmadad.app.navigation.Routes
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// =============================================================================================
// Settings & profile
// =============================================================================================

@Composable
fun SettingsScreen(onBack: () -> Unit, onNavigate: (String) -> Unit, onSignOut: () -> Unit) {
    var confirmSignOut by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    KmPage("Settings", "Profile, preferences & data", onBack = onBack) {
        // Profile
        GradientCard(KmBrush.hero, onClick = { onNavigate(Routes.EDIT_PROFILE) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(60.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                    Text(
                        AppState.name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() },
                        color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(AppState.name, color = Color.White, style = MaterialTheme.typography.titleLarge)
                    Text(AppState.designation, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
                    Text(AppState.department, color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
                }
                Icon(Icons.Rounded.Edit, "Edit", tint = Color.White)
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ProfileChip(Icons.Rounded.LocationOn, AppState.district.name, Modifier.weight(1f))
                ProfileChip(Icons.Rounded.Landscape, "${AppState.jurisdictionHa.grouped()} ha", Modifier.weight(1f))
                ProfileChip(Icons.Rounded.AlternateEmail, AppState.email.substringBefore("@").ifEmpty { "—" }, Modifier.weight(1f))
            }
        }

        SettingsGroup("Preferences") {
            SettingRow(Icons.Rounded.Translate, "Language", "${AppState.language.label} · ${AppState.language.native}", onClick = { onNavigate(Routes.LANGUAGE) })
            SettingRow(Icons.Rounded.NotificationsActive, "Price alert notifications", "From your alert rules", Wheat, trailing = {
                KmSwitch(AppState.pushEnabled) { AppState.pushEnabled = it; Session.notificationsEnabled = it }
            })
            SettingRow(Icons.Rounded.Sync, "Alert check interval", AppState.refreshInterval, Teal, onClick = {
                val next = AlertWorker.Intervals[(AlertWorker.Intervals.indexOf(Session.alertIntervalHours) + 1) % AlertWorker.Intervals.size]
                Session.alertIntervalHours = next
                AppState.refreshInterval = AlertWorker.label(next)
                AlertWorker.schedule(context)
            })
        }

        SettingsGroup("Data & connectivity") {
            SettingRow(Icons.Rounded.CloudOff, "Offline mode", "Use saved data only", Warning, trailing = { KmSwitch(AppState.offlineMode) { AppState.offlineMode = it } })
            SettingRow(Icons.Rounded.Storage, "Data sources & cache", "Last updated ${AppState.lastSync}", onClick = { onNavigate(Routes.DATA_SYNC) })
        }

        SettingsGroup("Privacy & security") {
            SettingRow(Icons.Rounded.MyLocation, "Share device location", "Weather for your exact location", trailing = { KmSwitch(AppState.shareLocation) { AppState.shareLocation = it } })
            val https = BuildConfig.API_BASE_URL.startsWith("https")
            SettingRow(Icons.Rounded.Lock, "Transport security", if (https) "Encrypted connection (HTTPS)" else "Development server (HTTP)",
                if (https) Success else Warning, trailing = { Icon(if (https) Icons.Rounded.VerifiedUser else Icons.Rounded.Info, null, tint = if (https) Success else Warning) })
            SettingRow(Icons.Rounded.PrivacyTip, "Personal data", "Only name, email & jurisdiction stored with consent", InkSoft, onClick = {})
        }

        SettingsGroup("About") {
            SettingRow(Icons.Rounded.Info, "KisaanMadad", "Version 1.0.0 · build 2026.10", InkSoft)
            SettingRow(Icons.Rounded.School, "Final Year Project", "FAST-NUCES Lahore · Supervisor Dr. Tahir Ejaz", InkSoft)
            SettingRow(Icons.Rounded.Groups, "Team", "Zoraiz Anwar · Ali Anzal · Naail Rayaan", InkSoft)
        }

        OutlinedButton(
            onClick = { confirmSignOut = true },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = DangerSoft, contentColor = Danger),
            border = null,
        ) {
            Icon(Icons.AutoMirrored.Rounded.Logout, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Sign out", style = MaterialTheme.typography.titleSmall)
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = Paper,
            icon = { Icon(Icons.AutoMirrored.Rounded.Logout, null, tint = Danger) },
            title = { Text("Sign out?") },
            text = { Text("Cached forecasts and schedules remain on this device. You'll need an emailed OTP to sign in again.") },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; onSignOut() }) { Text("Sign out", color = Danger) } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel", color = InkSoft) } },
        )
    }
}

@Composable
private fun ProfileChip(icon: ImageVector, text: String, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Eyebrow(title)
        Spacer(Modifier.height(8.dp))
        KmCard(padding = 10.dp, content = content)
    }
}

// =============================================================================================
// Language (Use case 4.7)
// =============================================================================================

@Composable
fun LanguageScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    // The choice is kept on the device at once and saved to the profile when the server is reachable.
    fun choose(l: AppLanguage) {
        AppState.language = l
        scope.launch { runCatching { Sync.saveProfile() } }
    }
    KmPage("Language", "Interface language preference", onBack = onBack) {
        AppLanguage.entries.forEach { l ->
            val sel = AppState.language == l
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (sel) Forest50 else Paper)
                    .border(if (sel) 2.dp else 1.dp, if (sel) Forest600 else Line, RoundedCornerShape(20.dp))
                    .clickable { choose(l) }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(if (sel) Forest600 else Forest50), contentAlignment = Alignment.Center) {
                    Text(l.code, color = if (sel) Color.White else Forest700, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(l.native, style = MaterialTheme.typography.titleMedium, color = Ink)
                    Text(
                        if (l == AppLanguage.ENGLISH) "Primary analytical interface · LTR" else "Secondary dashboard (beta) · RTL",
                        style = MaterialTheme.typography.bodySmall, color = InkMuted
                    )
                }
                RadioButton(selected = sel, onClick = { choose(l) }, colors = RadioButtonDefaults.colors(selectedColor = Forest600))
            }
        }

        SectionHeader("Preview")
        val urdu = AppState.language == AppLanguage.URDU
        CompositionLocalProvider(LocalLayoutDirection provides if (urdu) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            KmCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Rounded.Grain, Wheat)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (urdu) "گندم · قیمت کی پیش گوئی" else "Wheat · Price forecast", style = MaterialTheme.typography.titleMedium, color = Ink)
                        Text(if (urdu) "فیصل آباد · اگلا منڈی دن" else "Faisalabad · next market day", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    if (urdu) "اوسط پیش گوئی: ۴٬۰۸۰ روپے فی ۴۰ کلو" else "Median forecast: Rs 4,080 per 40 kg",
                    style = MaterialTheme.typography.titleSmall, color = Forest700,
                    textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth()
                )
            }
        }
        InfoBanner(
            text = "KisaanMadad is English-first for policy stakeholders. Untranslated labels fall back to English or icons so no screen is ever blank.",
            icon = Icons.Rounded.Translate, color = Forest600,
        )
    }
}

// =============================================================================================
// Data sources, sync & offline cache (Sec. 6.4.1)
// =============================================================================================

private data class Source(val name: String, val desc: String, val records: String, val updated: String, val icon: ImageVector, val color: Color)

@Composable
fun DataSyncScreen(onBack: () -> Unit) {
    var syncing by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var cacheBytes by remember { mutableLongStateOf(KisaanApi.cacheSizeBytes()) }
    val health = rememberRemote(syncing) { KisaanApi.health() }
    val district = AppState.district
    // "Sync now" re-downloads what the app shows offline and refreshes alerts and expenses.
    val steps: List<Pair<String, suspend () -> Unit>> = listOf(
        "Alerts" to { Sync.loadAlertRules(); Sync.loadNotifications() },
        "Expenses" to { Sync.loadExpenses() },
        "Weather" to { KisaanApi.weather(district.id) },
        "Mandi prices" to { Commodity.entries.forEach { KisaanApi.compare(it.apiId, "6m", district.lat, district.lon) } },
        "Crop inputs" to { loadCropContext(district) },
    )
    LaunchedEffect(syncing) {
        if (syncing) {
            error = null
            for ((i, s) in steps.withIndex()) {
                step = i
                runCatching { s.second() }.exceptionOrNull()?.let { error = it.message }
            }
            cacheBytes = KisaanApi.cacheSizeBytes()
            syncing = false
        }
    }
    val offline = AppState.offlineMode || AppState.servedFromCache
    val dataAsOf = health.data?.dataAsOf
    val sources = listOf(
        Source("Mandi prices", "AMIS Punjab · wheat, cotton, rice, tomato, onion", "Daily since 2010", dataAsOf?.let { "latest report $it" } ?: AppState.lastSync, Icons.Rounded.Storefront, Wheat),
        Source("Weather", "Open-Meteo forecast · NASA POWER history", "7-day forecast, 30-day record", AppState.lastSync, Icons.Rounded.Cloud, Water),
        Source("Crop calendars", "Sowing windows and crop water needs", "8 crops", "Built in", Icons.Rounded.CalendarMonth, Leaf),
    )

    KmPage("Data & sync", "Saved for offline use", onBack = onBack) {
        KmCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(if (offline) Icons.Rounded.CloudOff else Icons.Rounded.CloudDone, if (offline) Warning else Success, size = 46.dp, iconSize = 24.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (AppState.offlineMode) "Offline mode" else if (AppState.servedFromCache) "Server unreachable" else "Connected", style = MaterialTheme.typography.titleMedium, color = Ink)
                    Text("Last synchronised ${AppState.lastSync}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
                KmSwitch(!AppState.offlineMode) { AppState.offlineMode = !it }
            }
            Spacer(Modifier.height(14.dp))
            KeyValueRow("Saved data", "%.1f MB".format(cacheBytes / 1_048_576.0))
            if (syncing) {
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { (step + 1f) / steps.size },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                    color = Water, trackColor = WaterSoft, drawStopIndicator = {},
                )
                Text("Updating ${steps[step].first.lowercase()}…", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(top = 6.dp))
            }
        }
        error?.let { InfoBanner(text = it, icon = Icons.Rounded.CloudOff, color = Danger) }
        PrimaryButton("Sync now", onClick = { syncing = true }, loading = syncing, enabled = !AppState.offlineMode, icon = Icons.Rounded.Sync)

        SectionHeader("Sources")
        sources.forEach { s ->
            KmCard(padding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(s.icon, s.color, size = 42.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.titleSmall, color = Ink)
                        Text(s.desc, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                        Text("${s.records} · ${s.updated}", style = MaterialTheme.typography.labelSmall, color = InkSoft, modifier = Modifier.padding(top = 4.dp))
                    }
                    Icon(if (offline) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle, null, tint = if (offline) Warning else Success)
                }
            }
        }
        InfoBanner(
            text = "Every screen you open is saved on this device. When the server can't be reached, the app shows the saved copy and says so.",
            icon = Icons.Rounded.OfflineBolt, color = Forest600,
        )
        SecondaryButton("Clear saved data", { KisaanApi.clearCache(); cacheBytes = 0L }, Modifier.fillMaxWidth(), Icons.Rounded.DeleteSweep, Danger)
    }
}

@Preview(showBackground = true, heightDp = 1700)
@Composable
private fun SettingsPreview() = KisaanMadadTheme { SettingsScreen({}, {}, {}) }

@Preview(showBackground = true, heightDp = 900)
@Composable
private fun LanguagePreview() = KisaanMadadTheme { LanguageScreen {} }

@Preview(showBackground = true, heightDp = 1300)
@Composable
private fun DataSyncPreview() = KisaanMadadTheme { DataSyncScreen {} }
