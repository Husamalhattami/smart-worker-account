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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SplashBgColor = Color(0xFF0E1B17)
private val SplashBrandEmerald = Color(0xFF17B978)
private val SplashBarTrack = Color(0xFF1D332B)
private val SplashWatermarkColor = Color(0xFF17B978).copy(alpha = 0.07f)
private val SplashTitleColor = Color(0xFFF3F6F8)
private val SplashSubtitleColor = Color(0xFF8C99A8)
private val SplashBarFractions = floatArrayOf(1.0f, 0.68f, 0.36f)

/**
 * Cold-start brand launch overlay (jank-free GPU-cached implementation):
 * - Single dark background #0E1B17 in BOTH light and dark mode (zero white frame).
 * - Static repeated brand-mark watermark compiled once into a single Path via drawWithCache
 *   and rasterized in an offscreen GPU layer (zero per-frame redraw/reallocation).
 * - 3 horizontal brand bars drawn line-by-line from RIGHT TO LEFT with 90ms stagger
 *   on FastOutSlowInEasing — deferred reads inside Canvas onDraw (zero recomposition).
 * - Total duration ~1.14s (strictly under 1.5s), hands off smoothly without waiting for network.
 */
@Composable
fun LaunchSplashOverlay(
    isDark: Boolean,
    onReadyForContent: () -> Unit = {},
    onFinished: () -> Unit
) {
    val bar0 = remember { Animatable(0f) }
    val bar1 = remember { Animatable(0f) }
    val bar2 = remember { Animatable(0f) }
    val titleAlpha = remember { Animatable(0f) }
    val overlayAlpha = remember { Animatable(1f) }

    LaunchedEffect(Unit) {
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

        // Only mount heavy app UI after the 3-bar animation finishes so frame rate stays locked
        onReadyForContent()
        delay(260)
        overlayAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
        )
        onFinished()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha.value }
            .background(SplashBgColor)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("launch_splash_overlay"),
        contentAlignment = Alignment.Center
    ) {
        // Static repeated subtle watermark compiled into a cached Path on GPU offscreen layer
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val stepX = 88.dp.toPx()
                    val stepY = 72.dp.toPx()
                    val markW = 28.dp.toPx()
                    val barH = 3.5.dp.toPx()
                    val gap = 4.dp.toPx()
                    val radius = CornerRadius(barH / 2f, barH / 2f)
                    val path = Path()
                    var row = 0
                    var y = -stepY / 2f
                    while (y < size.height + stepY) {
                        val xOffset = if (row % 2 == 0) 0f else stepX / 2f
                        var x = -stepX / 2f + xOffset
                        while (x < size.width + stepX) {
                            path.addRoundRect(
                                androidx.compose.ui.geometry.RoundRect(
                                    x, y, x + markW, y + barH, radius
                                )
                            )
                            val y1 = y + barH + gap
                            path.addRoundRect(
                                androidx.compose.ui.geometry.RoundRect(
                                    x + markW * 0.25f, y1, x + markW, y1 + barH, radius
                                )
                            )
                            val y2 = y1 + barH + gap
                            path.addRoundRect(
                                androidx.compose.ui.geometry.RoundRect(
                                    x + markW * 0.55f, y2, x + markW, y2 + barH, radius
                                )
                            )
                            x += stepX
                        }
                        y += stepY
                        row++
                    }
                    onDrawBehind {
                        drawPath(path = path, color = SplashWatermarkColor)
                    }
                }
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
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

                // Track silhouettes
                for (i in 0..2) {
                    drawRoundRect(
                        color = SplashBarTrack,
                        topLeft = Offset(0f, topY + i * (barH + gap)),
                        size = Size(totalW, barH),
                        cornerRadius = corner
                    )
                }

                // Active emerald bars drawing RIGHT -> LEFT (deferred reads, zero allocations)
                val p0 = bar0.value.coerceIn(0f, 1f)
                if (p0 > 0.01f) {
                    val w0 = totalW * SplashBarFractions[0] * p0
                    drawRoundRect(SplashBrandEmerald, Offset(totalW - w0, topY), Size(w0, barH), corner)
                }
                val p1 = bar1.value.coerceIn(0f, 1f)
                if (p1 > 0.01f) {
                    val w1 = totalW * SplashBarFractions[1] * p1
                    drawRoundRect(SplashBrandEmerald, Offset(totalW - w1, topY + barH + gap), Size(w1, barH), corner)
                }
                val p2 = bar2.value.coerceIn(0f, 1f)
                if (p2 > 0.01f) {
                    val w2 = totalW * SplashBarFractions[2] * p2
                    drawRoundRect(SplashBrandEmerald, Offset(totalW - w2, topY + (barH + gap) * 2f), Size(w2, barH), corner)
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "تطبيق حساب العامل الذكي",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp
                ),
                color = SplashTitleColor,
                modifier = Modifier.graphicsLayer { alpha = titleAlpha.value }
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "إدارة الرواتب والحسابات بدقة ووضوح",
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
                color = SplashSubtitleColor,
                modifier = Modifier.graphicsLayer { alpha = titleAlpha.value * 0.9f }
            )
        }
    }
}
