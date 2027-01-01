package com.example.ui.theme

import androidx.compose.ui.graphics.Color

val Purple80 = Color(0xFFD0BCFF)
val PurpleGrey80 = Color(0xFFCCC2DC)
val Pink80 = Color(0xFFEFB8C8)

val Purple40 = Color(0xFF6650a4)
val PurpleGrey40 = Color(0xFF625b71)
val Pink40 = Color(0xFF7D5260)

// ============================================================
// Exact Owner Brand Palette — Night Mode
// ============================================================
val BrandSplashBg = Color(0xFF0E1B17)

val NightBg = Color(0xFF0A0F17)
val NightCard = Color(0xFF121A26)
val NightCardAlt = Color(0xFF18222F)
val NightDivider = Color(0xFF22303F)
val NightText = Color(0xFFF3F6F8)
val NightTextSecondary = Color(0xFF8C99A8)
val NightPrimary = Color(0xFF17B978)
val NightPrimaryDark = Color(0xFF0E8A5A)
val NightDanger = Color(0xFFE5484D)
val NightAmber = Color(0xFFF0A32E)
val NightNavBar = Color(0xFF0D141D)

// ============================================================
// Exact Owner Brand Palette — Day Mode
// ============================================================
val DayBg = Color(0xFFF4F7F5)
val DayCard = Color(0xFFFFFFFF)
val DayCardAlt = Color(0xFFEDF2EF)
val DayDivider = Color(0xFFE1E7E3)
val DayText = Color(0xFF0E1720)
val DayTextSecondary = Color(0xFF68757F)
val DayPrimary = Color(0xFF0E9F6E)
val DayPrimaryDark = Color(0xFF0B7C56)
val DayDanger = Color(0xFFD93A40)
val DayAmber = Color(0xFFC77A12)
val DayNavBar = Color(0xFFFFFFFF)

// ============================================================
// Operation Type Accent Colors (Night / Day)
// Used on bars, dots, and icon badges ONLY — never large fills
// ============================================================
val OpDepositNight = Color(0xFF17B978)
val OpDepositDay = Color(0xFF0E9F6E)

val OpSpendingNight = Color(0xFF4EA8FF)
val OpSpendingDay = Color(0xFF2E86DE)

val OpDrawNight = Color(0xFFA78BFA)
val OpDrawDay = Color(0xFF7C5CE0)

val OpAbsenceNight = Color(0xFFF0A32E)
val OpAbsenceDay = Color(0xFFC77A12)

val OpPendingNight = Color(0xFF8C99A8)
val OpPendingDay = Color(0xFF68757F)

// ============================================================
// Backward-compatible semantic aliases mapped to exact brand palette
// so all existing screens inherit the cohesive owner identity.
// ============================================================
val EmeraldGreen = NightPrimary
val EmeraldGreenDark = DayPrimaryDark
val EmeraldGreenDeep = DayPrimary
val ForestGreen = DayPrimaryDark

val CrimsonRed = DayDanger
val CrimsonRedDark = Color(0xFF991B1B)

val AmberOrange = NightAmber
val AmberOrangeDark = Color(0xFF92400E)
val AmberOrangeDeep = DayAmber
val WarmOrange = NightAmber

val DepositBlue = OpSpendingDay
val DepositBlueDark = Color(0xFF1D6AB8)
val RoyalBlue = OpSpendingDay

val EarnedBlue = OpSpendingNight
val EarnedBlueDark = Color(0xFF1E3A8A)

val AccentViolet = OpDrawDay
val AccentVioletSoft = OpDrawNight
val AccentPurple = OpDrawDay
val AccentTeal = DayPrimary
val AccentCyan = OpSpendingNight
val NeutralGray = OpPendingDay

val DarkSlateBackground = NightBg
val DarkSlateSurface = NightCard
val DarkSlateSurfaceVariant = NightCardAlt
val DarkSlateSurfaceHighest = NightDivider
val DarkSlateOutline = NightDivider
val DarkSlateOutlineVariant = NightDivider
val DarkSlateTextPrimary = NightText
val DarkSlateTextSecondary = NightTextSecondary
val DarkSlateTextMuted = NightTextSecondary

val LightSlateBackground = DayBg
val LightSlateSurface = DayBg
val LightSlateCard = DayCard
val LightSlateSurfaceVariant = DayCardAlt
val LightSlateOutline = DayDivider
val LightSlateOutlineVariant = DayDivider
val LightSlateTextPrimary = DayText
val LightSlateTextSecondary = DayTextSecondary
val LightSlateTextMuted = DayTextSecondary
