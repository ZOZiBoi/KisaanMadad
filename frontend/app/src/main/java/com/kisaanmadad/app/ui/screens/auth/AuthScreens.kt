package com.kisaanmadad.app.ui.screens.auth

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kisaanmadad.app.data.AppLanguage
import com.kisaanmadad.app.data.AppState
import com.kisaanmadad.app.data.Districts
import com.kisaanmadad.app.data.grouped
import com.kisaanmadad.app.data.remote.ApiException
import com.kisaanmadad.app.data.remote.ConsentDto
import com.kisaanmadad.app.data.remote.KisaanApi
import com.kisaanmadad.app.data.remote.PendingLogin
import com.kisaanmadad.app.data.remote.ProfileUpdate
import com.kisaanmadad.app.data.remote.Session
import com.kisaanmadad.app.ui.components.*
import com.kisaanmadad.app.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// =============================================================================================
// Splash
// =============================================================================================

@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val scale = remember { Animatable(0.6f) }
    val alpha = remember { Animatable(0f) }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        launch { scale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 180f)) }
        launch { alpha.animateTo(1f, tween(600)) }
        progress.animateTo(1f, tween(2000, easing = FastOutSlowInEasing))
        delay(150)
        onFinished()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(KmBrush.hero)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color.White.copy(alpha = 0.05f), size.width * 0.75f, Offset(size.width * 1.0f, size.height * 0.1f))
            drawCircle(Color.White.copy(alpha = 0.04f), size.width * 0.55f, Offset(0f, size.height * 0.92f))
            drawCircle(Wheat.copy(alpha = 0.10f), size.width * 0.18f, Offset(size.width * 0.15f, size.height * 0.22f))
        }
        Column(
            Modifier.align(Alignment.Center).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.scale(scale.value)) { KisaanLogo(size = 96.dp, onDark = true) }
            Spacer(Modifier.height(24.dp))
            Text("KisaanMadad", color = Color.White.copy(alpha = alpha.value), style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(8.dp))
            Text(
                "Integrated decision support for\nPunjab's agricultural policymakers",
                color = Color.White.copy(alpha = 0.75f * alpha.value),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 36.dp, start = 64.dp, end = 64.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LinearProgressIndicator(
                progress = { progress.value },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                color = Wheat,
                trackColor = Color.White.copy(alpha = 0.15f),
                drawStopIndicator = {},
            )
            Spacer(Modifier.height(14.dp))
            Text("Loading the latest prices and weather", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.bodySmall)
        }
    }
}

// =============================================================================================
// Onboarding
// =============================================================================================

private data class OnboardPage(
    val eyebrow: String,
    val title: String,
    val body: String,
    val icon: ImageVector,
    val brush: Brush,
    val accent: Color,
    val chips: List<String>,
)

private val pages = listOf(
    OnboardPage("Mandi prices", "Track mandi prices\nwith context", "Daily prices from mandis across Punjab, where they are heading over the next days and months, and the nearest mandi with a better price.", Icons.AutoMirrored.Rounded.ShowChart, KmBrush.forecast, Wheat, listOf("1-year trends", "Months-ahead outlook", "Price alerts")),
    OnboardPage("Crop recommendation", "Plan the right crop\nfor every district", "Weighs climate, water, sowing time and mandi demand to rank the crops that suit each district.", Icons.Rounded.Grass, KmBrush.crops, Leaf, listOf("Climate", "Water", "Market demand")),
    OnboardPage("Irrigation scheduling", "Allocate water with\nconfidence", "Turns this week's weather forecast into how much water each crop needs, and when.", Icons.Rounded.WaterDrop, KmBrush.irrigation, Water, listOf("Live weather", "Weekly schedule", "Works offline")),
    OnboardPage("Financial planning", "Model revenue,\ncredit and costs", "Loan EMI calculators, revenue projections at live mandi rates and an expense tracker that computes gross margins instantly.", Icons.Rounded.Savings, KmBrush.finance, Violet, listOf("EMI", "Revenue", "Gross margin")),
)

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == pages.lastIndex

    Column(
        Modifier
            .fillMaxSize()
            .background(Backdrop)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            KisaanLogo(size = 36.dp)
            Spacer(Modifier.width(10.dp))
            Text("KisaanMadad", style = MaterialTheme.typography.titleMedium, color = Ink, modifier = Modifier.weight(1f))
            if (!last) {
                Text("Skip", style = MaterialTheme.typography.labelLarge, color = InkSoft, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onDone).padding(8.dp))
            }
        }
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { i ->
            val p = pages[i]
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center) {
                OnboardIllustration(p)
                Spacer(Modifier.height(32.dp))
                Eyebrow(p.eyebrow, color = p.accent)
                Spacer(Modifier.height(8.dp))
                Text(p.title, style = MaterialTheme.typography.headlineLarge, color = Ink)
                Spacer(Modifier.height(12.dp))
                Text(p.body, style = MaterialTheme.typography.bodyLarge, color = InkSoft)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pages.indices.forEach { i ->
                    val active = i == pager.currentPage
                    val w by animateDpAsState(if (active) 26.dp else 8.dp, label = "dot")
                    val c by animateColorAsState(if (active) pages[pager.currentPage].accent else Line, label = "dotc")
                    Box(Modifier.height(8.dp).width(w).clip(RoundedCornerShape(50)).background(c))
                }
            }
            Button(
                onClick = { if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Forest700),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 16.dp),
                modifier = Modifier.animateContentSize()
            ) {
                Text(if (last) "Get started" else "Next", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(8.dp))
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun OnboardIllustration(p: OnboardPage) {
    val float = rememberInfiniteTransition(label = "float")
    val dy by float.animateFloat(-6f, 6f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "dy")
    Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(250.dp)
                .clip(CircleShape)
                .background(p.accent.copy(alpha = 0.10f))
        )
        Box(
            Modifier
                .size(170.dp)
                .clip(RoundedCornerShape(48.dp))
                .background(p.brush),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.matchParentSize()) {
                drawCircle(Color.White.copy(alpha = 0.12f), size.width * 0.45f, Offset(size.width, 0f))
            }
            Icon(p.icon, null, tint = Color.White, modifier = Modifier.size(78.dp))
        }
        // Floating chips
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth().offset(y = dy.dp), horizontalArrangement = Arrangement.Start) {
                FloatingChip(p.chips[0], p.accent)
            }
            Row(Modifier.fillMaxWidth().offset(y = (-dy).dp), horizontalArrangement = Arrangement.End) {
                FloatingChip(p.chips[1], p.accent)
            }
            Row(Modifier.fillMaxWidth().padding(start = 28.dp).offset(y = dy.dp), horizontalArrangement = Arrangement.Start) {
                FloatingChip(p.chips[2], p.accent)
            }
        }
    }
}

@Composable
private fun FloatingChip(text: String, accent: Color) {
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Paper)
            .border(1.dp, Line, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = Ink)
    }
}

// =============================================================================================
// Email login (SRS 4.2.5-1; OTP delivered by email instead of SMS)
// =============================================================================================

private val EmailPattern = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

@Composable
fun LoginScreen(onContinue: () -> Unit, onDemoSignedIn: () -> Unit = {}) {
    var email by remember { mutableStateOf(PendingLogin.email) }
    var loading by remember { mutableStateOf(false) }
    var demoAvailable by remember { mutableStateOf(false) }
    var demoLoading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val trimmed = email.trim()
    val valid = EmailPattern.matches(trimmed)

    fun sendCode() {
        loading = true
        error = null
        scope.launch {
            try {
                val response = KisaanApi.requestOtp(trimmed)
                PendingLogin.email = trimmed
                PendingLogin.requestId = response.requestId
                PendingLogin.resendAfter = response.resendAfter
                onContinue()
            } catch (e: ApiException) {
                // Coming back from the OTP screen within the resend window: the last code is still valid.
                if (e.code == "OTP_RESEND_TOO_SOON" && PendingLogin.requestId.isNotEmpty() && PendingLogin.email.equals(trimmed, ignoreCase = true)) {
                    onContinue()
                } else {
                    error = e.message
                }
            } finally {
                loading = false
            }
        }
    }

    // The server decides whether demo mode is available (KISAANMADAD_DEMO_MODE).
    LaunchedEffect(Unit) {
        if (AppState.sessionExpired) {
            error = "Your session expired. Please sign in again."
            AppState.sessionExpired = false
        }
        demoAvailable = runCatching { KisaanApi.health().demoMode }.getOrDefault(false)
    }

    fun startDemo() {
        demoLoading = true
        error = null
        scope.launch {
            try {
                val tokens = KisaanApi.demoSignIn()
                tokens.policymaker?.let(AppState::applyProfile)
                AppState.email = Session.email.orEmpty()
                Session.profileComplete = true
                onDemoSignedIn()
            } catch (e: ApiException) {
                error = e.message
            } finally {
                demoLoading = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Backdrop)
            .verticalScroll(rememberScrollState())
            .imePadding()
    ) {
        AuthHeader(
            title = "Welcome back",
            subtitle = "Sign in with your official email address to access district-level intelligence.",
        )
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Spacer(Modifier.height(4.dp))
            KmTextField(
                email, { if (it.length <= 254) email = it.replace(" ", "") }, "Email address",
                placeholder = "name@agripunjab.gov.pk", leading = Icons.Rounded.AlternateEmail,
                keyboardType = KeyboardType.Email,
            )
            if (error != null) {
                InfoBanner(text = error!!, icon = Icons.Rounded.ErrorOutline, color = Danger)
            }
            InfoBanner(
                text = "We'll email a 6-digit one-time password (OTP) to verify this address. It expires in 5 minutes.",
                icon = Icons.Rounded.MarkEmailUnread,
                color = Forest600,
            )
            PrimaryButton("Send OTP", onClick = ::sendCode, enabled = valid, loading = loading, icon = Icons.Rounded.Lock)
            if (demoAvailable) {
                PrimaryButton(
                    "Continue in demo mode", onClick = ::startDemo, loading = demoLoading,
                    icon = Icons.Rounded.PlayCircle, container = WheatDeep,
                )
                Text(
                    "Demo mode signs in to a sample planner account on this server, without an email code.",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TrustBadge(Icons.Rounded.VerifiedUser, if (com.kisaanmadad.app.BuildConfig.API_BASE_URL.startsWith("https")) "TLS encrypted" else "One-time code", Modifier.weight(1f))
                TrustBadge(Icons.Rounded.PrivacyTip, "No PII without consent", Modifier.weight(1f))
            }
            Text(
                "By continuing you agree to KisaanMadad's Terms of Use and Privacy Policy. Access is intended for authorised agricultural administrators.",
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)
            )
        }
    }
}

@Composable
private fun TrustBadge(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Paper)
            .border(1.dp, Line, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = Forest600, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = InkSoft)
    }
}

@Composable
private fun AuthHeader(title: String, subtitle: String, step: String? = null, onBack: (() -> Unit)? = null) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp))
            .background(KmBrush.hero)
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(Color.White.copy(alpha = 0.06f), size.width * 0.5f, Offset(size.width * 0.95f, 0f))
            drawCircle(Wheat.copy(alpha = 0.12f), size.width * 0.12f, Offset(size.width * 0.82f, size.height * 0.78f))
        }
        Column(
            Modifier
                .statusBarsPadding()
                .padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 30.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onBack != null) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onBack),
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(12.dp))
                } else {
                    KisaanLogo(size = 44.dp, onDark = true)
                    Spacer(Modifier.width(12.dp))
                }
                Spacer(Modifier.weight(1f))
                if (step != null) StatusPill(step, Color.White, Color.White.copy(alpha = 0.16f))
            }
            Spacer(Modifier.height(28.dp))
            Text(title, style = MaterialTheme.typography.headlineLarge, color = Color.White)
            Spacer(Modifier.height(8.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.78f))
        }
    }
}

// =============================================================================================
// OTP verification
// =============================================================================================

@Composable
fun OtpScreen(onBack: () -> Unit, onVerified: (isNewUser: Boolean) -> Unit) {
    var code by remember { mutableStateOf("") }
    var seconds by remember { mutableIntStateOf(PendingLogin.resendAfter) }
    var verifying by remember { mutableStateOf(false) }
    var resending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(seconds) {
        if (seconds > 0) { delay(1000); seconds-- }
    }

    fun verify() {
        verifying = true
        error = null
        scope.launch {
            try {
                val tokens = KisaanApi.verifyOtp(PendingLogin.requestId, PendingLogin.email, code)
                AppState.email = PendingLogin.email
                tokens.policymaker?.let(AppState::applyProfile)
                Session.profileComplete = !tokens.isNewUser
                onVerified(tokens.isNewUser)
            } catch (e: ApiException) {
                error = e.message
                code = ""
            } finally {
                verifying = false
            }
        }
    }

    fun resend() {
        resending = true
        error = null
        notice = null
        scope.launch {
            try {
                val response = KisaanApi.requestOtp(PendingLogin.email)
                PendingLogin.requestId = response.requestId
                seconds = response.resendAfter
                code = ""
                notice = "A new code is on its way. Earlier codes no longer work."
            } catch (e: ApiException) {
                error = e.message
            } finally {
                resending = false
            }
        }
    }

    val masked = PendingLogin.email.let { e ->
        val at = e.indexOf('@')
        if (at > 1) "${e.first()}•••${e.substring(at)}" else e
    }

    Column(Modifier.fillMaxSize().background(Backdrop).verticalScroll(rememberScrollState()).imePadding()) {
        AuthHeader("Verify your email", "Enter the 6-digit code sent to $masked", step = "Step 2 of 3", onBack = onBack)
        Column(Modifier.padding(24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(22.dp)) {
            BasicTextField(
                value = code,
                onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) code = it },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                decorationBox = {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        repeat(6) { i ->
                            val ch = code.getOrNull(i)?.toString() ?: ""
                            val focused = i == code.length
                            Box(
                                Modifier
                                    .weight(1f)
                                    .aspectRatio(0.86f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (ch.isNotEmpty()) Forest50 else Paper)
                                    .border(if (focused) 2.dp else 1.dp, if (focused) Forest600 else Line, RoundedCornerShape(14.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(ch, style = MaterialTheme.typography.headlineSmall, color = Forest800)
                            }
                        }
                    }
                }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Timer, null, tint = InkMuted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                if (seconds > 0) {
                    Text("Resend code in 0:${seconds.toString().padStart(2, '0')}", style = MaterialTheme.typography.bodyMedium, color = InkSoft)
                } else {
                    Text("Didn't get it? ", style = MaterialTheme.typography.bodyMedium, color = InkSoft)
                    Text(
                        if (resending) "Sending…" else "Resend OTP",
                        style = MaterialTheme.typography.labelLarge, color = Forest600,
                        modifier = Modifier.clickable(enabled = !resending, onClick = ::resend),
                    )
                }
            }
            if (error != null) {
                InfoBanner(text = error!!, icon = Icons.Rounded.ErrorOutline, color = Danger)
            } else if (notice != null) {
                InfoBanner(text = notice!!, icon = Icons.Rounded.MarkEmailUnread, color = Forest600)
            }
            PrimaryButton("Verify & continue", onClick = ::verify, enabled = code.length == 6, loading = verifying, icon = Icons.Rounded.VerifiedUser)
            InfoBanner(
                text = "Can't find the email? Check your spam or promotions folder. The code expires in 5 minutes.",
                icon = Icons.Rounded.Info,
                color = Water,
            )
        }
    }
}

// =============================================================================================
// Profile setup / edit (SRS 4.2.5-2, Use case 4.6)
// =============================================================================================

@Composable
fun ProfileSetupScreen(onBack: () -> Unit, onDone: () -> Unit, editMode: Boolean = false) {
    var name by remember { mutableStateOf(if (editMode) AppState.name else "") }
    var designation by remember { mutableStateOf(if (editMode) AppState.designation else "") }
    var department by remember { mutableStateOf(AppState.department) }
    var district by remember { mutableStateOf(AppState.district) }
    var area by remember { mutableStateOf(AppState.jurisdictionHa.toInt().toString()) }
    var language by remember { mutableStateOf(AppState.language) }
    var location by remember { mutableStateOf(AppState.shareLocation) }
    var consent by remember { mutableStateOf(editMode) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun save() {
        saving = true
        error = null
        // Keep the local copy current first (offline-first, Use case 4.6), then sync to PUT /me.
        AppState.name = name.ifBlank { AppState.name }
        AppState.designation = designation.ifBlank { AppState.designation }
        AppState.department = department
        AppState.district = district
        AppState.jurisdictionHa = area.toDoubleOrNull() ?: AppState.jurisdictionHa
        AppState.language = language
        AppState.shareLocation = location
        scope.launch {
            try {
                val saved = KisaanApi.updateMe(
                    ProfileUpdate(
                        name = AppState.name,
                        designation = AppState.designation,
                        department = AppState.department,
                        districtId = AppState.district.id,
                        jurisdictionHa = AppState.jurisdictionHa,
                        prefLanguage = AppState.language.code.lowercase(),
                        shareLocation = AppState.shareLocation,
                        consent = ConsentDto(pii = consent),
                    )
                )
                AppState.applyProfile(saved)
                Session.profileComplete = true
                onDone()
            } catch (e: ApiException) {
                // An existing profile edited offline stays saved locally; a new one must reach the server.
                if (editMode && e.code == "NETWORK") onDone() else error = e.message
            } finally {
                saving = false
            }
        }
    }

    val canSubmit = consent && (name.isNotBlank() || editMode)

    Column(Modifier.fillMaxSize().background(Backdrop).imePadding()) {
      val scroll = rememberScrollState()
      var headerH by remember { mutableIntStateOf(0) }
      val statusBarPx = WindowInsets.statusBars.getTop(LocalDensity.current)
      Box(Modifier.weight(1f)) {
      Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        Box(Modifier.onSizeChanged { headerH = it.height }) {
            if (editMode) {
                Column(Modifier.statusBarsPadding()) { KmTopBar("Edit profile", "Stored locally · synced when online", onBack = onBack) }
            } else {
                AuthHeader("Set up your profile", "Tell us your jurisdiction so forecasts, weather and schedules are localised.", step = "Step 3 of 3", onBack = onBack)
            }
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            KmCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(56.dp).clip(CircleShape).background(KmBrush.hero), contentAlignment = Alignment.Center) {
                        Text(
                            name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "PM" },
                            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(name.ifBlank { "Your name" }, style = MaterialTheme.typography.titleMedium, color = if (name.isBlank()) InkMuted else Ink)
                        Text("Policymaker · ${district.name}", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                }
            }
            KmTextField(name, { name = it }, "Full name", placeholder = "e.g. Ayesha Siddiqui", leading = Icons.Rounded.Person)
            KmTextField(designation, { designation = it }, "Designation", placeholder = "e.g. Deputy Director, Planning", leading = Icons.Rounded.Badge)
            KmTextField(department, { department = it }, "Department / organisation", leading = Icons.Rounded.AccountBalance)
            KmDropdown("Primary district", Districts, district, { district = it }, { it.name }, leading = Icons.Rounded.LocationOn)
            KmTextField(
                area, { v -> if (v.all(Char::isDigit) && v.length <= 7) area = v }, "Area under jurisdiction",
                leading = Icons.Rounded.Landscape, suffix = "hectares", keyboardType = KeyboardType.Number,
                supporting = "Used to scale irrigation volumes and production estimates.",
            )

            FieldLabel("Preferred interface language")
            Row(Modifier.fillMaxWidth().offset(y = (-10).dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppLanguage.entries.forEach { l ->
                    val sel = l == language
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (sel) Forest50 else Paper)
                            .border(if (sel) 2.dp else 1.dp, if (sel) Forest600 else Line, RoundedCornerShape(16.dp))
                            .clickable { language = l }
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(l.native, style = MaterialTheme.typography.titleMedium, color = Ink, modifier = Modifier.weight(1f))
                            RadioButton(selected = sel, onClick = { language = l }, colors = RadioButtonDefaults.colors(selectedColor = Forest600), modifier = Modifier.size(20.dp))
                        }
                        Text(if (l == AppLanguage.ENGLISH) "Analytical interface (default)" else "Secondary dashboard (beta)", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    }
                }
            }

            KmCard(padding = 8.dp) {
                SettingRow(Icons.Rounded.MyLocation, "Use device location", "Uses weather for your exact location", trailing = { KmSwitch(location) { location = it } })
            }
            if (!editMode) {
                Text(
                    "Profile is cached on-device first and synchronised to the cloud in the background.",
                    style = MaterialTheme.typography.bodySmall, color = InkMuted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                )
            }
        }
      }
      // Once the header has scrolled away, keep form content from running under the status bar
      if (headerH > 0 && scroll.value > headerH - statusBarPx) {
          Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Backdrop))
      }
      }

        // Sticky action bar — always visible, explains what's missing while disabled
        Column(
            Modifier
                .fillMaxWidth()
                .background(Paper)
                .drawBehind { drawLine(Line, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 1.dp.toPx()) }
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            // Consent lives next to the button so everything needed to proceed is always on screen
            if (!editMode) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { consent = !consent }
                        .padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = consent, onCheckedChange = { consent = it }, colors = CheckboxDefaults.colors(checkedColor = Forest600))
                    Text(
                        "I consent to storing my name, email address and jurisdiction to personalise analytics. No other personal data is collected.",
                        style = MaterialTheme.typography.bodySmall, color = InkSoft,
                    )
                }
            }
            if (name.isBlank() && !editMode) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp, start = 4.dp)) {
                    Icon(Icons.Rounded.Info, null, tint = InkMuted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Enter your full name to continue.", style = MaterialTheme.typography.bodySmall, color = InkSoft)
                }
            }
            if (error != null) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp, start = 4.dp)) {
                    Icon(Icons.Rounded.ErrorOutline, null, tint = Danger, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(error!!, style = MaterialTheme.typography.bodySmall, color = Danger)
                }
            }
            PrimaryButton(
                if (editMode) "Save changes" else "Create profile",
                onClick = ::save,
                enabled = canSubmit,
                loading = saving,
                icon = Icons.Rounded.Check,
            )
        }
    }
}

// =============================================================================================
// Previews
// =============================================================================================

@Preview(showBackground = true, heightDp = 820)
@Composable
private fun SplashPreview() = KisaanMadadTheme { SplashScreen {} }

@Preview(showBackground = true, heightDp = 820)
@Composable
private fun OnboardingPreview() = KisaanMadadTheme { OnboardingScreen {} }

@Preview(showBackground = true, heightDp = 820)
@Composable
private fun LoginPreview() = KisaanMadadTheme { LoginScreen(onContinue = {}) }

@Preview(showBackground = true, heightDp = 820)
@Composable
private fun OtpPreview() = KisaanMadadTheme { OtpScreen({}, {}) }

@Preview(showBackground = true, heightDp = 1100)
@Composable
private fun ProfilePreview() = KisaanMadadTheme { ProfileSetupScreen({}, {}) }
