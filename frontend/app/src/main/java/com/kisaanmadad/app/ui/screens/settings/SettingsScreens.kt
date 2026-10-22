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
import com.kisaanmadad.app.data.AppLanguage
import com.kisaanmadad.app.data.AppState
import com.kisaanmadad.app.data.grouped
import com.kisaanmadad.app.navigation.Routes
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*
import kotlinx.coroutines.delay

// =============================================================================================
// Settings & profile
// =============================================================================================

@Composable
fun SettingsScreen(onBack: () -> Unit, onNavigate: (String) -> Unit, onSignOut: () -> Unit) {
    var confirmSignOut by remember { mutableStateOf(false) }
    val intervals = listOf("Every hour", "Every 6 hours", "Daily", "Manual only")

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
                ProfileChip(Icons.Rounded.Phone, AppState.phone.takeLast(7), Modifier.weight(1f))
            }
        }

        SettingsGroup("Preferences") {
            SettingRow(Icons.Rounded.Translate, "Language", "${AppState.language.label} · ${AppState.language.native}", onClick = { onNavigate(Routes.LANGUAGE) })
            SettingRow(Icons.Rounded.NotificationsActive, "Price alert notifications", "Anomalies & ≥10% short-term moves", Wheat, trailing = { KmSwitch(AppState.pushEnabled) { AppState.pushEnabled = it } })
            SettingRow(Icons.Rounded.WaterDrop, "Irrigation reminders", "Day-before alerts for scheduled events", Water, trailing = { KmSwitch(AppState.irrigationReminders) { AppState.irrigationReminders = it } })
            SettingRow(Icons.Rounded.Summarize, "Weekly policy digest", "Monday summary across all modules", Violet, trailing = { KmSwitch(AppState.weeklyDigest) { AppState.weeklyDigest = it } })
            SettingRow(Icons.Rounded.Sync, "Data refresh rate", AppState.refreshInterval, Teal, onClick = {
                AppState.refreshInterval = intervals[(intervals.indexOf(AppState.refreshInterval) + 1) % intervals.size]
            })
        }

        SettingsGroup("Data & connectivity") {
            SettingRow(Icons.Rounded.CloudOff, "Offline mode", "Simulate no connectivity — serves cached data", Warning, trailing = { KmSwitch(AppState.offlineMode) { AppState.offlineMode = it } })
            SettingRow(Icons.Rounded.Storage, "Data sources & cache", "PAMRA · AMIS · NASA POWER · last sync ${AppState.lastSync}", onClick = { onNavigate(Routes.DATA_SYNC) })
            SettingRow(Icons.Rounded.Satellite, "NASA POWER feed", if (AppState.nasaPowerAvailable) "Healthy · Penman-Monteith active" else "Degraded · Hargreaves fallback", if (AppState.nasaPowerAvailable) Leaf else Warning, trailing = {
                StatusPill(if (AppState.nasaPowerAvailable) "OK" else "Fallback", if (AppState.nasaPowerAvailable) Success else Warning)
            })
        }

        SettingsGroup("Privacy & security") {
            SettingRow(Icons.Rounded.MyLocation, "Share device location", "Refines NASA POWER coordinates", trailing = { KmSwitch(AppState.shareLocation) { AppState.shareLocation = it } })
            SettingRow(Icons.Rounded.Lock, "Transport security", "All traffic over TLS 1.3", Success, trailing = { Icon(Icons.Rounded.VerifiedUser, null, tint = Success) })
            SettingRow(Icons.Rounded.PrivacyTip, "Personal data", "Only name, phone & jurisdiction stored with consent", InkSoft, onClick = {})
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
            text = { Text("Cached forecasts and schedules remain on this device. You'll need an OTP to sign in again.") },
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
    KmPage("Language", "Interface language preference", onBack = onBack) {
        AppLanguage.entries.forEach { l ->
            val sel = AppState.language == l
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (sel) Forest50 else Paper)
                    .border(if (sel) 2.dp else 1.dp, if (sel) Forest600 else Line, RoundedCornerShape(20.dp))
                    .clickable { AppState.language = l }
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
                RadioButton(selected = sel, onClick = { AppState.language = l }, colors = RadioButtonDefaults.colors(selectedColor = Forest600))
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
                        Text(if (urdu) "فیصل آباد غلہ منڈی · ۳۰ دن" else "Faisalabad Grain Market · 30 days", style = MaterialTheme.typography.bodySmall, color = InkMuted)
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
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(syncing) {
        if (syncing) {
            progress = 0f
            while (progress < 1f) { delay(60); progress = (progress + 0.04f).coerceAtMost(1f) }
            AppState.lastSync = "Just now"
            AppState.offlineMode = false
            syncing = false
        }
    }
    val sources = listOf(
        Source("PAMRA", "Punjab mandi daily prices", "1,248 new · 186K total", AppState.lastSync, Icons.Rounded.Storefront, Wheat),
        Source("AMIS", "Agriculture Marketing Information Service", "642 new · 94K total", AppState.lastSync, Icons.Rounded.BarChart, Clay),
        Source("NASA POWER", "Daily meteorology at district centroids", "70 grid-days", AppState.lastSync, Icons.Rounded.Satellite, Water),
        Source("FAO crop calendars", "Sowing windows & Kc coefficients", "8 crops · static", "Bundled", Icons.Rounded.CalendarMonth, Leaf),
        Source("CNN-LSTM weights", "TensorFlow Lite model for on-device inference", "4.8 MB · v1.3", "12 Oct 2026", Icons.Rounded.Memory, Violet),
    )

    KmPage("Data & sync", "Offline-first cache", onBack = onBack) {
        KmCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(if (AppState.offlineMode) Icons.Rounded.CloudOff else Icons.Rounded.CloudDone, if (AppState.offlineMode) Warning else Success, size = 46.dp, iconSize = 24.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (AppState.offlineMode) "Offline" else "Connected", style = MaterialTheme.typography.titleMedium, color = Ink)
                    Text("Last synchronised ${AppState.lastSync}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
                KmSwitch(!AppState.offlineMode) { AppState.offlineMode = !it }
            }
            Spacer(Modifier.height(14.dp))
            ProgressRow("Local cache (SQLite)", 0.284f, Forest600, "142 MB / 500 MB")
            if (syncing) {
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                    color = Water, trackColor = WaterSoft, drawStopIndicator = {},
                )
                Text("Downloading compressed JSON deltas… ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = InkMuted, modifier = Modifier.padding(top = 6.dp))
            }
        }
        PrimaryButton("Sync now", onClick = { syncing = true }, loading = syncing, icon = Icons.Rounded.Sync)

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
                    val ok = !(s.name == "NASA POWER" && (!AppState.nasaPowerAvailable || AppState.offlineMode))
                    Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (ok) Success else Warning)
                }
            }
        }
        InfoBanner(
            text = "When offline, forecasts, financial calculators and the Hargreaves irrigation fallback continue to run on cached data; stale results are flagged on each screen.",
            icon = Icons.Rounded.OfflineBolt, color = Forest600,
        )
        SecondaryButton("Clear cached data", {}, Modifier.fillMaxWidth(), Icons.Rounded.DeleteSweep, Danger)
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
