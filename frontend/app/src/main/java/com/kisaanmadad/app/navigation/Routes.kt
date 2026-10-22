package com.kisaanmadad.app.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Grass
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.ui.graphics.vector.ImageVector

object Routes {
    const val SPLASH = "splash"
    const val ONBOARDING = "onboarding"
    const val LOGIN = "login"
    const val OTP = "otp/{phone}"
    fun otp(phone: String) = "otp/$phone"
    const val PROFILE_SETUP = "profile_setup"

    const val HOME = "home"
    const val FORECAST = "forecast"
    const val CROPS = "crops"
    const val IRRIGATION = "irrigation"
    const val FINANCE = "finance"

    const val MODEL_INSIGHTS = "model_insights"
    const val PRICE_ALERTS = "price_alerts"
    const val CROP_DETAIL = "crop_detail/{name}"
    fun cropDetail(name: String) = "crop_detail/$name"
    const val WEATHER = "weather"
    const val NOTIFICATIONS = "notifications"
    const val SETTINGS = "settings"
    const val LANGUAGE = "language"
    const val EDIT_PROFILE = "edit_profile"
    const val DATA_SYNC = "data_sync"
}

data class BottomTab(val route: String, val label: String, val icon: ImageVector)

val BottomTabs = listOf(
    BottomTab(Routes.HOME, "Home", Icons.Rounded.Home),
    BottomTab(Routes.FORECAST, "Forecast", Icons.AutoMirrored.Rounded.ShowChart),
    BottomTab(Routes.CROPS, "Crops", Icons.Rounded.Grass),
    BottomTab(Routes.IRRIGATION, "Irrigation", Icons.Rounded.WaterDrop),
    BottomTab(Routes.FINANCE, "Finance", Icons.Rounded.Savings),
)
