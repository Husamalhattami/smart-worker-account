package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Immutable
data class BrandColors(
    val isDark: Boolean,
    val background: Color,
    val card: Color,
    val cardAlt: Color,
    val divider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val primary: Color,
    val primaryDark: Color,
    val danger: Color,
    val amber: Color,
    val navBar: Color,
    val deposit: Color,
    val spending: Color,
    val draw: Color,
    val absence: Color,
    val pending: Color
)

val NightBrandColors = BrandColors(
    isDark = true,
    background = NightBg,
    card = NightCard,
    cardAlt = NightCardAlt,
    divider = NightDivider,
    textPrimary = NightText,
    textSecondary = NightTextSecondary,
    primary = NightPrimary,
    primaryDark = NightPrimaryDark,
    danger = NightDanger,
    amber = NightAmber,
    navBar = NightNavBar,
    deposit = OpDepositNight,
    spending = OpSpendingNight,
    draw = OpDrawNight,
    absence = OpAbsenceNight,
    pending = OpPendingNight
)

val DayBrandColors = BrandColors(
    isDark = false,
    background = DayBg,
    card = DayCard,
    cardAlt = DayCardAlt,
    divider = DayDivider,
    textPrimary = DayText,
    textSecondary = DayTextSecondary,
    primary = DayPrimary,
    primaryDark = DayPrimaryDark,
    danger = DayDanger,
    amber = DayAmber,
    navBar = DayNavBar,
    deposit = OpDepositDay,
    spending = OpSpendingDay,
    draw = OpDrawDay,
    absence = OpAbsenceDay,
    pending = OpPendingDay
)

val LocalBrandColors = staticCompositionLocalOf { NightBrandColors }

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp), // Owner spec: Card corner 12
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
)

internal val AppDarkColorScheme =
    darkColorScheme(
        primary = NightPrimary,
        onPrimary = Color(0xFF042619),
        primaryContainer = Color(0xFF0F3526),
        onPrimaryContainer = Color(0xFFD1FAE5),
        secondary = OpSpendingNight,
        onSecondary = Color(0xFF07233F),
        secondaryContainer = Color(0xFF142D47),
        onSecondaryContainer = Color(0xFFDBEAFE),
        tertiary = NightAmber,
        onTertiary = Color(0xFF2B1A02),
        tertiaryContainer = Color(0xFF3A2910),
        onTertiaryContainer = Color(0xFFFEF3C7),
        error = NightDanger,
        onError = Color(0xFF3E0A0C),
        errorContainer = Color(0xFF3D1719),
        onErrorContainer = Color(0xFFFEE2E2),
        background = NightBg,
        onBackground = NightText,
        surface = NightCard,
        onSurface = NightText,
        surfaceVariant = NightCardAlt,
        onSurfaceVariant = NightTextSecondary,
        surfaceContainerLowest = NightNavBar,
        surfaceContainerLow = NightCard,
        surfaceContainer = NightCard,
        surfaceContainerHigh = NightCardAlt,
        surfaceContainerHighest = NightDivider,
        outline = NightDivider,
        outlineVariant = NightDivider,
        inverseSurface = DayCard,
        inverseOnSurface = DayText,
        scrim = Color.Black
    )

internal val AppLightColorScheme =
    lightColorScheme(
        primary = DayPrimary,
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDDF5EB),
        onPrimaryContainer = DayPrimaryDark,
        secondary = OpSpendingDay,
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE3F0FC),
        onSecondaryContainer = Color(0xFF1D4ED8),
        tertiary = DayAmber,
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFFCF1DE),
        onTertiaryContainer = Color(0xFF8A5208),
        error = DayDanger,
        onError = Color.White,
        errorContainer = Color(0xFFFCE6E7),
        onErrorContainer = Color(0xFF991B1B),
        background = DayBg,
        onBackground = DayText,
        surface = DayCard,
        onSurface = DayText,
        surfaceVariant = DayCardAlt,
        onSurfaceVariant = DayTextSecondary,
        surfaceContainerLowest = DayCard,
        surfaceContainerLow = DayBg,
        surfaceContainer = DayCardAlt,
        surfaceContainerHigh = DayCardAlt,
        surfaceContainerHighest = DayDivider,
        outline = DayDivider,
        outlineVariant = DayDivider,
        inverseSurface = NightCard,
        inverseOnSurface = NightText,
        scrim = Color.Black
    )

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val context = LocalContext.current
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            darkTheme -> AppDarkColorScheme
            else -> AppLightColorScheme
        }
    val brandColors = if (darkTheme) NightBrandColors else DayBrandColors

    CompositionLocalProvider(LocalBrandColors provides brandColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content
        )
    }
}
