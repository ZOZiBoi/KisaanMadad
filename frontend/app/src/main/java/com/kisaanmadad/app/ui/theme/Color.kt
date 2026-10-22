package com.kisaanmadad.app.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Brand — deep forest greens
val Forest950 = Color(0xFF07211A)
val Forest900 = Color(0xFF0B2E22)
val Forest800 = Color(0xFF0F3D2C)
val Forest700 = Color(0xFF14523A)
val Forest600 = Color(0xFF1B6B4A)
val Forest500 = Color(0xFF22875C)
val Forest300 = Color(0xFF7CC4A0)
val Forest100 = Color(0xFFDDEFE5)
val Forest50 = Color(0xFFEFF7F2)

// Module accents
val Wheat = Color(0xFFE5A823)
val WheatDeep = Color(0xFFB97F0A)
val WheatSoft = Color(0xFFFFF4DA)

val Water = Color(0xFF2B86D6)
val WaterDeep = Color(0xFF1B5F9E)
val WaterSoft = Color(0xFFE4F1FC)

val Violet = Color(0xFF6E56CF)
val VioletSoft = Color(0xFFEFEBFC)

val Leaf = Color(0xFF2E9E6A)
val LeafSoft = Color(0xFFE2F4EA)

val Clay = Color(0xFFD9734E)
val ClaySoft = Color(0xFFFCEDE6)

val Teal = Color(0xFF0E9AA7)
val TealSoft = Color(0xFFDDF4F5)

// Semantic
val Danger = Color(0xFFE5484D)
val DangerSoft = Color(0xFFFDECEC)
val Warning = Color(0xFFE88A0C)
val WarningSoft = Color(0xFFFFF1DE)
val Success = Color(0xFF2E9E6A)
val SuccessSoft = Color(0xFFE2F4EA)

// Neutrals
val Ink = Color(0xFF0F1D17)
val InkSoft = Color(0xFF4F5F57)
val InkMuted = Color(0xFF8A9A92)
val Line = Color(0xFFE3E9E4)
val Backdrop = Color(0xFFF4F6F2)
val Paper = Color(0xFFFFFFFF)

object KmBrush {
    val hero = Brush.linearGradient(listOf(Forest600, Forest800, Forest900))
    val forecast = Brush.linearGradient(listOf(Color(0xFFF2B93B), Color(0xFFD48E0B)))
    val crops = Brush.linearGradient(listOf(Color(0xFF34B27A), Color(0xFF16714B)))
    val irrigation = Brush.linearGradient(listOf(Color(0xFF3D9BE9), Color(0xFF1B5F9E)))
    val finance = Brush.linearGradient(listOf(Color(0xFF8670E0), Color(0xFF5640B5)))
}
