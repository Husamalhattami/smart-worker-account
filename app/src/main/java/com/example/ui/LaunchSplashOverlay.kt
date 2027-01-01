package com.example.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Cold-start brand launch overlay strictly following the owner specification:
 * - Single dark background #0E1B17 in BOTH light and dark mode (zero white frame).
 * - Static subtle repeated brand-mark texture at ~7% opacity (no movement).
 * - 3 horizontal brand bars drawn line-by-line from RIGHT TO LEFT with 90ms stagger
 *   on FastOutSlowInEasing — no rotation, no bounce, no progress bar, no sound/vibration.
 * - Total duration ~1.30s (strictly under the 1.5s maximum), hands off immediately
 *   without waiting for network or database.
 */
@Composable
fun LaunchSplashOverlay(
    isDark: Boolean,
    onFinished: () -> Unit
) {
    val bar0 = remember { Animatable(0f) }
    val bar1 = remember { Animatable(0f) }
    val bar2 = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }
    val overlayAlpha = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
        // Staggered right-to-left line draw: 90ms between each bar
        val job0 = launch {
            bar0.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
        }
        val job1 = launch {
            delay(90)
            bar1.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
        }
        val job2 = launch {
            delay(180)
            bar2.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
        }
        val titleJob = launch {
            delay(360)
            titleAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            )
        }
        job0.join()
        job1.join()
        job2.join()
        titleJob.join()

        // Brief calm settle (~260ms) -> smooth fade-out (~240ms) -> total ~1.14s <= 1.5s
        delay(260)
        overlayAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
        )
        onFinished()
    }

    val splashBg = Color(0xFF0E1B17)
    val brandEmerald = Color(0xFF17B978)
    val barTrack = Color(0xFF1D332B)
    val watermarkColor = Color(0xFF17B978).copy(alpha = 0.07f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha.value }
            .background(splashBg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("launch_splash_overlay"),
        contentAlignment = Alignment.Center
    ) {
        // Static repeated subtle brand-mark texture (6-8% opacity, zero animation)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stepX = 88.dp.toPx()
            val stepY = 72.dp.toPx()
            val markW = 28.dp.toPx()
            val barH = 3.5.dp.toPx()
            val gap = 4.dp.toPx()
            val r = CornerRadius(barH / 2f, barH / 2f)
            var row = 0
            var y = -stepY / 2f
            while (y < size.height + stepY) {
                val xOffset = if (row % 2 == 0) 0f else stepX / 2f
                var x = -stepX / 2f + xOffset
                while (x < size.width + stepX) {
                    drawRoundRect(watermarkColor, Offset(x, y), Size(markW, barH), r)
                    drawRoundRect(watermarkColor, Offset(x + markW * 0.25f, y + barH + gap), Size(markW * 0.75f, barH), r)
                    drawRoundRect(watermarkColor, Offset(x + markW * 0.55f, y + (barH + gap) * 2f), Size(markW * 0.45f, barH), r)
                    x += stepX
                }
                y += stepY
                row++
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Brand 3-bar emblem drawn right-to-left line by line
            Canvas(
                modifier = Modifier
                    .size(width = 112.dp, height = 68.dp)
                    .testTag("launch_splash_logo_bars")
            ) {
                val totalW = size.width
                val barH = 14.dp.toPx()
                val gap = 10.dp.toPx()
                val corner = CornerRadius(barH / 2f, barH / 2f)
                val topY = (size.height - (barH * 3f + gap * 2f)) / 2f

                // Track silhouettes (always visible subtly right away)
                for (i in 0..2) {
                    drawRoundRect(
                        color = barTrack,
                        topLeft = Offset(0f, topY + i * (barH + gap)),
                        size = Size(totalW, barH),
                        cornerRadius = corner
                    )
                }

                // Active emerald segments drawing RIGHT -> LEFT
                val fractions = listOf(1.0f, 0.68f, 0.36f)
                val progress = listOf(bar0.value, bar1.value, bar2.value)
                for (i in 0..2) {
                    val p = progress[i].coerceIn(0f, 1f)
                    if (p > 0.01f) {
                        val drawW = totalW * fractions[i] * p
                        drawRoundRect(
                            color = brandEmerald,
                            topLeft = Offset(totalW - drawW, topY + i * (barH + gap)),
                            size = Size(drawW, barH),
                            cornerRadius = corner
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "تطبيق حساب العامل الذكي",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp
                ),
                color = Color(0xFFF3F6F8),
                modifier = Modifier.graphicsLayer { alpha = titleAlpha.value }
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "إدارة الرواتب والحسابات بدقة ووضوح",
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                color = Color(0xFF8C99A8),
                modifier = Modifier.graphicsLayer { alpha = titleAlpha.value * 0.9f }
            )
        }
    }
}
