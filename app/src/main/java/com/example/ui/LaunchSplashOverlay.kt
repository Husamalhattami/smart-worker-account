package com.example.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.DarkSlateBackground
import com.example.ui.theme.DarkSlateTextPrimary
import com.example.ui.theme.DarkSlateTextSecondary
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.ui.theme.LightSlateBackground
import com.example.ui.theme.LightSlateTextPrimary
import com.example.ui.theme.LightSlateTextSecondary
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Smooth, theme-adaptive launch splash overlay featuring the transparent
 * official brand logo mark entering without any white square background.
 */
@Composable
fun LaunchSplashOverlay(
    isDark: Boolean,
    onFinished: () -> Unit
) {
    val logoScale = remember { Animatable(0.62f) }
    val logoAlpha = remember { Animatable(0f) }
    val logoOffsetY = remember { Animatable(24f) }
    val ringProgress = remember { Animatable(0f) }
    val textAlpha = remember { Animatable(0f) }
    val textOffsetY = remember { Animatable(18f) }
    val overlayAlpha = remember { Animatable(1f) }
    val overlayScale = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        launch {
            logoAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
            )
        }
        launch {
            logoScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
        launch {
            logoOffsetY.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)
            )
        }
        launch {
            delay(140)
            ringProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing)
            )
        }
        launch {
            delay(280)
            textAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
            )
        }
        launch {
            delay(280)
            textOffsetY.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing)
            )
        }

        delay(1280)

        val exitScaleJob = launch {
            overlayScale.animateTo(
                targetValue = 1.05f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
        }
        val exitAlphaJob = launch {
            overlayAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
        }
        exitScaleJob.join()
        exitAlphaJob.join()
        onFinished()
    }

    val bgColor = if (isDark) DarkSlateBackground else LightSlateBackground
    val titleColor = if (isDark) DarkSlateTextPrimary else LightSlateTextPrimary
    val subtitleColor = if (isDark) DarkSlateTextSecondary else LightSlateTextSecondary
    val primaryAura = if (isDark) EmeraldGreen.copy(alpha = 0.20f) else EmeraldGreen.copy(alpha = 0.12f)
    val secondaryAura = if (isDark) EarnedBlue.copy(alpha = 0.18f) else EarnedBlue.copy(alpha = 0.10f)
    val ringColor = if (isDark) EmeraldGreen else EarnedBlue
    val logoRes = if (isDark) R.drawable.app_logo_mark_dark else R.drawable.app_logo_mark_light

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = overlayAlpha.value
                scaleX = overlayScale.value
                scaleY = overlayScale.value
            }
            .background(bgColor)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("launch_splash_overlay"),
        contentAlignment = Alignment.Center
    ) {
        // Subtle ambient aura behind the transparent brand mark
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height * 0.45f)
            val maxRadius = size.minDimension * 0.65f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryAura, Color.Transparent),
                    center = center,
                    radius = maxRadius * 0.85f
                ),
                radius = maxRadius * 0.85f,
                center = center
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(secondaryAura, Color.Transparent),
                    center = Offset(center.x, center.y + maxRadius * 0.25f),
                    radius = maxRadius * 0.72f
                ),
                radius = maxRadius * 0.72f,
                center = Offset(center.x, center.y + maxRadius * 0.25f)
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.offset(y = (-24).dp)
        ) {
            Box(
                modifier = Modifier.size(168.dp),
                contentAlignment = Alignment.Center
            ) {
                // Expanding subtle pulse ring
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val progress = ringProgress.value
                    if (progress > 0f && progress < 1f) {
                        val ringRadius = (size.minDimension * 0.30f) + (size.minDimension * 0.20f * progress)
                        val strokeAlpha = (1f - progress) * (if (isDark) 0.42f else 0.28f)
                        drawCircle(
                            color = ringColor.copy(alpha = strokeAlpha),
                            radius = ringRadius,
                            style = Stroke(width = (3.dp * (1f - progress * 0.5f)).toPx())
                        )
                    }
                }

                // Pure transparent theme-adaptive logo mark
                Image(
                    painter = painterResource(id = logoRes),
                    contentDescription = "شعار حساب العامل الذكي",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(118.dp)
                        .graphicsLayer {
                            scaleX = logoScale.value
                            scaleY = logoScale.value
                            alpha = logoAlpha.value
                            translationY = logoOffsetY.value
                        }
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "حساب العامل الذكي",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = titleColor,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value
                    translationY = textOffsetY.value
                }
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "إدارة الرواتب والحسابات بدقة ووضوح",
                style = MaterialTheme.typography.bodyMedium,
                color = subtitleColor,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value * 0.9f
                    translationY = textOffsetY.value
                }
            )
        }
    }
}
