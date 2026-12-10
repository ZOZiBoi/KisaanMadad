package com.kisaanmadad.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.kisaanmadad.app.data.District
import com.kisaanmadad.app.data.remote.KisaanApi
import com.kisaanmadad.app.data.remote.WeatherDto
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** District weather from GET /weather (Open-Meteo forecast + NASA POWER recent observations). */
@Composable
fun rememberWeather(district: District): RemoteState<WeatherDto> =
    rememberRemote("weather", district) { KisaanApi.weather(district.id) }

/** Icon for a WMO weather code (as Open-Meteo reports it). */
fun weatherIcon(code: Int?, isDay: Boolean = true): ImageVector = when (code) {
    null -> Icons.Rounded.Cloud
    0, 1 -> if (isDay) Icons.Rounded.WbSunny else Icons.Rounded.NightsStay
    2 -> Icons.Rounded.WbCloudy
    3 -> Icons.Rounded.Cloud
    45, 48 -> Icons.Rounded.Dehaze
    in 51..57 -> Icons.Rounded.Grain
    in 61..67, in 80..82 -> Icons.Rounded.Umbrella
    in 71..77, 85, 86 -> Icons.Rounded.AcUnit
    in 95..99 -> Icons.Rounded.Thunderstorm
    else -> Icons.Rounded.Cloud
}

/** "+1.5" / "−0.3" (one decimal, explicit sign). */
fun signed(value: Double): String = (if (value >= 0) "+" else "−") + "%.1f".format(abs(value))

/** "2026-10-18" -> "18 Oct" (falls back to the input). */
fun shortDate(iso: String): String =
    runCatching { LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) }.getOrDefault(iso)
