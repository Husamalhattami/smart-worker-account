package com.example.ui.theme

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.R

/**
 * Shared design system tokens ensuring every screen, dialog, alert dialog, card,
 * button, field, and system picker shares one cohesive visual language.
 */
object AppDesignTokens {
    // Corner radii
    val RadiusXs: Dp = 8.dp
    val RadiusSm: Dp = 10.dp
    val RadiusMd: Dp = 12.dp
    val RadiusCard: Dp = 12.dp
    val RadiusDialog: Dp = 20.dp
    val RadiusPill: Dp = 999.dp

    val ShapeXs = RoundedCornerShape(RadiusXs)
    val ShapeSm = RoundedCornerShape(RadiusSm)
    val ShapeMd = RoundedCornerShape(RadiusMd)
    val ShapeCard = RoundedCornerShape(RadiusCard)
    val ShapeDialog = RoundedCornerShape(RadiusDialog)
    val ShapePill = RoundedCornerShape(RadiusPill)

    // Spacing (8.dp grid)
    val SpaceXs: Dp = 4.dp
    val SpaceSm: Dp = 8.dp
    val SpaceMd: Dp = 12.dp
    val SpaceLg: Dp = 16.dp
    val SpaceXl: Dp = 20.dp
    val Space2xl: Dp = 24.dp

    // Responsive dialog widths & safe padding
    const val DialogWidthFraction: Float = 0.94f
    val DialogMaxWidthCompact: Dp = 460.dp
    val DialogMaxWidthRegular: Dp = 560.dp
    val DialogMaxWidthWide: Dp = 680.dp
    val DialogMaxHeightFraction: Float = 0.90f
    val ScreenMaxContentWidth: Dp = 640.dp

    // Unified control heights
    val ButtonHeight: Dp = 48.dp
    val MinTouchTarget: Dp = 48.dp

    val ResponsiveDialogProperties = DialogProperties(
        usePlatformDefaultWidth = false,
        decorFitsSystemWindows = false
    )
}

/**
 * Propagates whether the app is currently using Dark theme (manual override or system)
 * so native Android DatePickerDialog and TimePickerDialog match the app's active theme.
 */
val LocalIsDarkTheme = staticCompositionLocalOf { true }

fun themedDatePickerDialog(
    context: Context,
    isDarkTheme: Boolean,
    listener: DatePickerDialog.OnDateSetListener,
    year: Int,
    month: Int,
    dayOfMonth: Int
): DatePickerDialog {
    val themeRes = if (isDarkTheme) {
        R.style.Theme_SmartWorker_PickerDialog_Dark
    } else {
        R.style.Theme_SmartWorker_PickerDialog_Light
    }
    return DatePickerDialog(context, themeRes, listener, year, month, dayOfMonth)
}

fun themedTimePickerDialog(
    context: Context,
    isDarkTheme: Boolean,
    listener: TimePickerDialog.OnTimeSetListener,
    hourOfDay: Int,
    minute: Int,
    is24HourView: Boolean
): TimePickerDialog {
    val themeRes = if (isDarkTheme) {
        R.style.Theme_SmartWorker_PickerDialog_Dark
    } else {
        R.style.Theme_SmartWorker_PickerDialog_Light
    }
    return TimePickerDialog(context, themeRes, listener, hourOfDay, minute, is24HourView)
}

/**
 * Displays the single official "حساب العامل الذكي" transparent logo mark
 * (`app_logo_mark_dark.png` on dark themes, `app_logo_mark_light.png` on light themes)
 * uniformly across splash, onboarding, lock screen, top bar, navigation menu, and dialogs.
 */
@Composable
fun AppOfficialLogo(
    modifier: Modifier = Modifier,
    size: Dp = 72.dp,
    isCircle: Boolean = false,
    cornerRadius: Dp = 18.dp,
    showSoftGlow: Boolean = false,
    useSubtleContainer: Boolean = false,
    contentDescription: String = "شعار حساب العامل الذكي"
) {
    val isDark = LocalIsDarkTheme.current
    val logoRes = if (isDark) R.drawable.app_logo_mark_dark else R.drawable.app_logo_mark_light
    val shape = if (isCircle) CircleShape else RoundedCornerShape(cornerRadius)

    androidx.compose.foundation.layout.Box(
        modifier = modifier.size(size),
        contentAlignment = androidx.compose.ui.Alignment.Center
    ) {
        if (showSoftGlow) {
            val glowColor = if (isDark) EmeraldGreen.copy(alpha = 0.22f) else EarnedBlue.copy(alpha = 0.14f)
            androidx.compose.foundation.Canvas(modifier = Modifier.size(size * 1.45f)) {
                drawCircle(
                    brush = androidx.compose.ui.graphics.Brush.radialGradient(
                        colors = listOf(glowColor, androidx.compose.ui.graphics.Color.Transparent)
                    )
                )
            }
        }
        if (useSubtleContainer) {
            val containerColor = if (isDark) {
                androidx.compose.ui.graphics.Color.White.copy(alpha = 0.06f)
            } else {
                EarnedBlue.copy(alpha = 0.06f)
            }
            val borderColor = if (isDark) {
                EmeraldGreen.copy(alpha = 0.25f)
            } else {
                EarnedBlue.copy(alpha = 0.16f)
            }
            Surface(
                modifier = Modifier.size(size),
                shape = shape,
                color = containerColor,
                border = BorderStroke(1.dp, borderColor)
            ) {
                androidx.compose.foundation.layout.Box(
                    contentAlignment = androidx.compose.ui.Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = logoRes),
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(size * 0.72f)
                    )
                }
            }
        } else {
            Image(
                painter = painterResource(id = logoRes),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(size)
            )
        }
    }
}
