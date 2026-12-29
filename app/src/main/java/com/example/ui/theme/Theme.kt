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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

internal val AppDarkColorScheme =
    darkColorScheme(
        primary = EmeraldGreen,
        onPrimary = Color(0xFF022C22),
        primaryContainer = Color(0xFF064E3B),
        onPrimaryContainer = Color(0xFFD1FAE5),
        secondary = EarnedBlue,
        onSecondary = Color(0xFF0C1E3A),
        secondaryContainer = Color(0xFF1E3A5F),
        onSecondaryContainer = Color(0xFFDBEAFE),
        tertiary = AmberOrange,
        onTertiary = Color(0xFF2B1A02),
        tertiaryContainer = Color(0xFF78350F),
        onTertiaryContainer = Color(0xFFFEF3C7),
        error = Color(0xFFF87171),
        onError = Color(0xFF450A0A),
        errorContainer = Color(0xFF7F1D1D),
        onErrorContainer = Color(0xFFFEE2E2),
        background = DarkSlateBackground,
        onBackground = DarkSlateTextPrimary,
        surface = DarkSlateSurface,
        onSurface = DarkSlateTextPrimary,
        surfaceVariant = DarkSlateSurfaceVariant,
        onSurfaceVariant = DarkSlateTextSecondary,
        surfaceContainerLowest = Color(0xFF0B1120),
        surfaceContainerLow = Color(0xFF162032),
        surfaceContainer = DarkSlateSurface,
        surfaceContainerHigh = DarkSlateSurfaceVariant,
        surfaceContainerHighest = DarkSlateSurfaceHighest,
        outline = DarkSlateOutline,
        outlineVariant = DarkSlateOutlineVariant,
        inverseSurface = LightSlateCard,
        inverseOnSurface = LightSlateTextPrimary,
        scrim = Color.Black
    )

internal val AppLightColorScheme =
    lightColorScheme(
        primary = EmeraldGreen,
        onPrimary = Color.White,
        primaryContainer = Color(0xFFD1FAE5),
        onPrimaryContainer = Color(0xFF064E3B),
        secondary = EarnedBlue,
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFDBEAFE),
        onSecondaryContainer = Color(0xFF1E3A8A),
        tertiary = AmberOrange,
        onTertiary = Color(0xFF1C1917),
        tertiaryContainer = Color(0xFFFEF3C7),
        onTertiaryContainer = Color(0xFF78350F),
        error = CrimsonRed,
        onError = Color.White,
        errorContainer = Color(0xFFFEE2E2),
        onErrorContainer = Color(0xFF7F1D1D),
        background = LightSlateBackground,
        onBackground = LightSlateTextPrimary,
        surface = LightSlateCard,
        onSurface = LightSlateTextPrimary,
        surfaceVariant = LightSlateSurfaceVariant,
        onSurfaceVariant = LightSlateTextSecondary,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color(0xFFF8FAFC),
        surfaceContainer = LightSlateBackground,
        surfaceContainerHigh = LightSlateSurfaceVariant,
        surfaceContainerHighest = Color(0xFFDCE3EC),
        outline = LightSlateOutline,
        outlineVariant = LightSlateOutlineVariant,
        inverseSurface = DarkSlateSurface,
        inverseOnSurface = DarkSlateTextPrimary,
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

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        shapes = AppShapes,
        content = content
    )
}
