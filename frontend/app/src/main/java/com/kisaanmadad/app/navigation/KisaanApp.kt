package com.kisaanmadad.app.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import android.util.Log
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import com.kisaanmadad.app.BuildConfig
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.kisaanmadad.app.data.AppState
import com.kisaanmadad.app.data.remote.KisaanApi
import com.kisaanmadad.app.data.remote.Session
import com.kisaanmadad.app.ui.screens.auth.*
import com.kisaanmadad.app.ui.screens.crops.CropDetailScreen
import com.kisaanmadad.app.ui.screens.crops.CropRecommendationScreen
import com.kisaanmadad.app.ui.screens.finance.FinanceScreen
import com.kisaanmadad.app.ui.screens.forecast.ForecastScreen
import com.kisaanmadad.app.ui.screens.forecast.PriceAlertsScreen
import com.kisaanmadad.app.ui.screens.home.HomeScreen
import com.kisaanmadad.app.ui.screens.home.NotificationsScreen
import com.kisaanmadad.app.ui.screens.irrigation.IrrigationScreen
import com.kisaanmadad.app.ui.screens.irrigation.WeatherScreen
import com.kisaanmadad.app.ui.screens.settings.DataSyncScreen
import com.kisaanmadad.app.ui.screens.settings.LanguageScreen
import com.kisaanmadad.app.ui.screens.settings.SettingsScreen
import com.kisaanmadad.app.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun KisaanApp() {
    val nav = rememberNavController()
    val scope = rememberCoroutineScope()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val showBottomBar = BottomTabs.any { it.route == route }

    // Debug trace of every navigation (logcat tag KMNav), used by the navigation tests.
    DisposableEffect(nav) {
        val listener = NavController.OnDestinationChangedListener { controller, destination, _ ->
            if (BuildConfig.DEBUG || BuildConfig.BUILD_TYPE == "demo") {
                val stack = controller.currentBackStack.value.mapNotNull { it.destination.route }
                Log.d("KMNav", "dest=${destination.route} stack=${stack.joinToString(">")}")
            }
        }
        nav.addOnDestinationChangedListener(listener)
        onDispose { nav.removeOnDestinationChangedListener(listener) }
    }

    // A rejected refresh token means the user is signed out: go back to sign-in instead of
    // leaving every screen failing with "unauthorised".
    LaunchedEffect(AppState.sessionExpired) {
        if (AppState.sessionExpired && route != Routes.LOGIN) {
            nav.navigate(Routes.LOGIN) { popUpTo(nav.graph.id) { inclusive = true } }
        }
    }

    Scaffold(
        containerColor = Backdrop,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(
                visible = showBottomBar,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
            ) {
                KmBottomBar(route) { target -> nav.navigateTab(target) }
            }
        },
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Routes.SPLASH,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = padding.calculateBottomPadding()),
            enterTransition = { fadeIn(tween(220)) },
            exitTransition = { fadeOut(tween(160)) },
            popEnterTransition = { fadeIn(tween(220)) },
            popExitTransition = { fadeOut(tween(160)) },
        ) {
            // ---------------- Onboarding & authentication ----------------
            composable(Routes.SPLASH) {
                LaunchedEffect(Unit) {
                    // Refresh the cached profile in the background; offline starts keep local state.
                    if (Session.isSignedIn) {
                        AppState.email = Session.email.orEmpty()
                        runCatching { AppState.applyProfile(KisaanApi.me()) }
                    }
                }
                SplashScreen(onFinished = {
                    val target = when {
                        !Session.isSignedIn -> Routes.ONBOARDING
                        Session.profileComplete -> Routes.HOME
                        else -> Routes.PROFILE_SETUP
                    }
                    nav.navigate(target) { popUpTo(Routes.SPLASH) { inclusive = true } }
                })
            }
            composable(Routes.ONBOARDING) {
                OnboardingScreen(onDone = { nav.navigate(Routes.LOGIN) })
            }
            composable(Routes.LOGIN) {
                LoginScreen(
                    onContinue = { nav.navigate(Routes.OTP) },
                    onDemoSignedIn = { nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } } },
                )
            }
            composable(Routes.OTP) {
                OtpScreen(
                    onBack = { nav.popBackStack() },
                    onVerified = { isNewUser ->
                        if (isNewUser) {
                            nav.navigate(Routes.PROFILE_SETUP)
                        } else {
                            nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
                        }
                    },
                )
            }
            composable(Routes.PROFILE_SETUP) {
                ProfileSetupScreen(
                    onBack = { nav.popBackStack() },
                    onDone = {
                        nav.navigate(Routes.HOME) { popUpTo(nav.graph.id) { inclusive = true } }
                    },
                )
            }

            // ---------------- Main tabs ----------------
            composable(Routes.HOME) {
                // Links to a module open it as a tab, exactly like the bottom bar.
                HomeScreen(onNavigate = { target ->
                    if (BottomTabs.any { it.route == target }) nav.navigateTab(target) else nav.navigate(target)
                })
            }
            composable(Routes.FORECAST) {
                ForecastScreen(
                    onOpenAlerts = { nav.navigate(Routes.PRICE_ALERTS) },
                )
            }
            composable(Routes.CROPS) {
                CropRecommendationScreen(onOpenCrop = { nav.navigate(Routes.cropDetail(it)) })
            }
            composable(Routes.IRRIGATION) {
                IrrigationScreen(onOpenWeather = { nav.navigate(Routes.WEATHER) })
            }
            composable(Routes.FINANCE) { FinanceScreen() }

            // ---------------- Detail screens ----------------
            composable(Routes.PRICE_ALERTS) { PriceAlertsScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.CROP_DETAIL, arguments = listOf(navArgument("name") { type = NavType.StringType })) { e ->
                CropDetailScreen(
                    name = e.arguments?.getString("name").orEmpty(),
                    onBack = { nav.popBackStack() },
                    // Close the detail page first, so the Crops tab reopens on its list (with the tab
                    // bar) rather than restoring this page, which has none.
                    onPlanIrrigation = { nav.popBackStack(); nav.navigateTab(Routes.IRRIGATION) },
                    onPlanFinance = { nav.popBackStack(); nav.navigateTab(Routes.FINANCE) },
                )
            }
            composable(Routes.WEATHER) { WeatherScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.NOTIFICATIONS) { NotificationsScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    onBack = { nav.popBackStack() },
                    onNavigate = { nav.navigate(it) },
                    onSignOut = {
                        scope.launch { KisaanApi.logout() }
                        // Back to the start of the flow (onboarding, then sign-in), as on first launch.
                        nav.navigate(Routes.ONBOARDING) { popUpTo(nav.graph.id) { inclusive = true } }
                    },
                )
            }
            composable(Routes.LANGUAGE) { LanguageScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.DATA_SYNC) { DataSyncScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.EDIT_PROFILE) {
                ProfileSetupScreen(editMode = true, onBack = { nav.popBackStack() }, onDone = { nav.popBackStack() })
            }
        }
    }
}

private fun NavHostController.navigateTab(route: String) {
    if (route == Routes.HOME) {
        // Home is the root of the back stack, so going home pops everything above it (saving that
        // tab's state). Navigating to it with restoreState instead restored the tab being left,
        // which locked the user out of Home after opening a module from a Home link.
        if (!popBackStack(Routes.HOME, inclusive = false, saveState = true)) {
            navigate(Routes.HOME) { popUpTo(graph.id) { inclusive = true }; launchSingleTop = true }
        }
        return
    }
    navigate(route) {
        popUpTo(Routes.HOME) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun KmBottomBar(current: String?, onSelect: (String) -> Unit) {
    NavigationBar(
        containerColor = Paper,
        tonalElevation = 0.dp,
        modifier = Modifier
            .shadow(18.dp, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp), ambientColor = Forest900.copy(alpha = 0.25f), spotColor = Forest900.copy(alpha = 0.25f))
            .background(Paper, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)),
    ) {
        BottomTabs.forEach { tab ->
            val selected = current == tab.route
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(tab.route) },
                icon = { Icon(tab.icon, contentDescription = tab.label) },
                label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = Forest700,
                    selectedTextColor = Forest700,
                    indicatorColor = Forest100,
                    unselectedIconColor = InkMuted,
                    unselectedTextColor = InkMuted,
                ),
            )
        }
    }
}
