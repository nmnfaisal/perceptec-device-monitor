package com.noman.device_monitor.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object AppColors {
    val bg = Color(0xFFEDF2F5)
    val surface = Color(0xFFFFFFFF)
    val surface2 = Color(0xFFF6FAFB)
    val border = Color(0xFFE2E8EC)
    val borderStrong = Color(0xFFC9D4DA)
    val text = Color(0xFF152630)
    val text2 = Color(0xFF4C5D67)
    val text3 = Color(0xFF5E6D77)
    val primary = Color(0xFF00696E)
    val primaryWeak = Color(0xFFDCEFEF)
    val live = Color(0xFF1E8E5A)
    val liveInk = Color(0xFF13643F)
    val liveWeak = Color(0xFFE6F4EC)
    val warn = Color(0xFFB26A00)
    val warnInk = Color(0xFF7A4A00)
    val warnWeak = Color(0xFFFBEFDD)
    val crit = Color(0xFFC62828)
    val critInk = Color(0xFF8F1D1D)
    val critWeak = Color(0xFFFBE6E6)
    val critLine = Color(0xFFF2C9C9)
    val oor = Color(0xFFBE5A00)
    val oorInk = Color(0xFF8A4200)
    val oorWeak = Color(0xFFFBECDD)
    val idle = Color(0xFF85939D)
    val stale = Color(0xFF798791)
    val chipIdleBg = Color(0xFFEEF2F4)
}

object Radii {
    val tile = 14.dp
    val largeCard = 16.dp
    val pill = 999.dp
    val small = 10.dp
    val badge = 6.dp
    val statCard = 12.dp
}

fun numericStyle(
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.Normal,
    color: Color = Color.Unspecified,
) = TextStyle(
    fontSize = fontSize,
    fontWeight = fontWeight,
    fontFeatureSettings = "tnum",
    color = color,
)

fun sectionLabelStyle() = TextStyle(
    fontSize = 12.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = 0.8.sp,
    color = AppColors.text3,
)
