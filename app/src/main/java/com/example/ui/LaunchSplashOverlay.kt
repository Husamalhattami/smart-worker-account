package com.example.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SplashBgTop = Color(0xFF0A1411)
private val SplashBgCenter = Color(0xFF0E1B17)
private val SplashBgBottom = Color(0xFF09120F)
private val SplashBadgeFill = Color(0xFF12241E)
private val SplashBadgeInnerHighlight = Color(0xFF1E3E33)
private val SplashEmerald = Color(0xFF17B978)
private val SplashEmeraldBright = Color(0xFF3BF0A6)
private val SplashBarTrack = Color(0xFF1C352C)
private val SplashWatermarkColor = Color(0xFF17B978).copy(alpha = 0.11f)
private val SplashTitleColor = Color(0xFFF4FBF7)
private val SplashSubtitleEnColor = Color(0xFF1FD189)
private val SplashTaglineColor = Color(0xFF8EA39B)
private val SplashBarFractions = floatArrayOf(1.0f, 0.68f, 0.36f)
private val CinematicEase = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

/**
 * Brand launch splash animation:
 * - Matches Android 12+ system splash background #0E1B17 seamlessly (zero white/jank frame).
 * - First launch after install (`playFullIntro = true`): 5,000ms cinematic intro with PathMeasure sweep,
 *   staggered RTL ledger bars, shimmers, Arabic/English brand title, and progress filament.
 *   Main app content mounts quietly at 2,600ms so exit is completely hitch-free.
 * - Returning launches (`playFullIntro = false`): fast <=1.2s splash (~1,020ms total) with early
 *   `onReadyForContent()` at 200ms so daily app opening stays instant.
 */
internal const val SPLASH_FULL_INTRO_DURATION_MS = 5000L
internal const val SPLASH_RETURNING_DURATION_MS = 1020L

@Composable
fun LaunchSplashOverlay(
    isDark: Boolean,
    playFullIntro: Boolean = true,
    onReadyForContent: () -> Unit = {},
    onFinished: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var exiting by remember { mutableStateOf(false) }

    val patternAlpha = remember { Animatable(0f) }
    val haloAlpha = remember { Animatable(0f) }
    val haloScale = remember { Animatable(0.65f) }
    val frameSweep = remember { Animatable(0f) }
    val badgeFillAlpha = remember { Animatable(0f) }
    val badgeScale = remember { Animatable(0.86f) }
    val badgeOffsetY = remember { Animatable(18f) }

    val bar0 = remember { Animatable(0f) }
    val bar1 = remember { Animatable(0f) }
    val bar2 = remember { Animatable(0f) }

    val shimmerProgress = remember { Animatable(-0.35f) }
    val titleProgress = remember { Animatable(0f) }
    val enTitleAlpha = remember { Animatable(0f) }
    val taglineAlpha = remember { Animatable(0f) }
    val filamentProgress = remember { Animatable(0f) }

    val overlayAlpha = remember { Animatable(1f) }
    val overlayScale = remember { Animatable(1f) }

    fun finishNow() {
        if (exiting) return
        exiting = true
        onReadyForContent()
        scope.launch {
            val exitMs = if (playFullIntro) 480 else 280
            launch {
                overlayScale.animateTo(
                    targetValue = 1.045f,
                    animationSpec = tween(durationMillis = exitMs, easing = FastOutSlowInEasing)
                )
            }
            overlayAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = exitMs, easing = FastOutSlowInEasing)
            )
            onFinished()
        }
    }

    LaunchedEffect(playFullIntro) {
        if (!playFullIntro) {
            // Fast returning-user splash: <= 1.2s total (~1,020ms), mounts main content early at 200ms
            launch { patternAlpha.animateTo(0.85f, tween(320, easing = CinematicEase)) }
            launch { haloAlpha.animateTo(0.55f, tween(340, easing = CinematicEase)) }
            launch { haloScale.animateTo(1.0f, tween(380, easing = CinematicEase)) }
            launch { badgeScale.animateTo(1.0f, tween(360, easing = CinematicEase)) }
            launch { badgeOffsetY.animateTo(0f, tween(360, easing = CinematicEase)) }
            launch { frameSweep.animateTo(1f, tween(340, easing = CinematicEase)) }
            launch { badgeFillAlpha.animateTo(1f, tween(280, easing = FastOutSlowInEasing)) }
            launch { filamentProgress.animateTo(1f, tween(700, easing = LinearEasing)) }
            launch {
                delay(70)
                bar0.animateTo(1f, tween(260, easing = CinematicEase))
            }
            launch {
                delay(140)
                bar1.animateTo(1f, tween(260, easing = CinematicEase))
            }
            launch {
                delay(210)
                bar2.animateTo(1f, tween(260, easing = CinematicEase))
            }
            launch {
                delay(180)
                titleProgress.animateTo(1f, tween(300, easing = CinematicEase))
            }
            launch {
                delay(240)
                enTitleAlpha.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
            }
            launch {
                delay(300)
                taglineAlpha.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
            }
            delay(200)
            onReadyForContent()
            delay(520)
            if (!exiting) {
                exiting = true
                launch {
                    overlayScale.animateTo(
                        targetValue = 1.035f,
                        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing)
                    )
                }
                overlayAlpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing)
                )
                onFinished()
            }
            return@LaunchedEffect
        }

        // Subtle lower-band monogram fade-in
        launch {
            delay(180)
            patternAlpha.animateTo(1f, tween(900, easing = CinematicEase))
        }
        // Ambient halo bloom
        launch {
            haloAlpha.animateTo(0.58f, tween(950, easing = CinematicEase))
        }
        launch {
            haloScale.animateTo(1.0f, tween(1100, easing = CinematicEase))
        }
        // Smooth badge scale-in
        launch {
            badgeScale.animateTo(
                targetValue = 1.08f,
                animationSpec = spring(
                    dampingRatio = 0.68f,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
        // Draw squircle icon border contour
        launch {
            delay(60)
            frameSweep.animateTo(1f, tween(780, easing = CinematicEase))
        }
        // Fill badge glass softly as contour completes
        launch {
            delay(360)
            badgeFillAlpha.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
        }
        // Continuous subtle progress filament spanning ~4.3s
        launch {
            delay(150)
            filamentProgress.animateTo(1f, tween(4250, easing = LinearEasing))
        }

        // Phase 2: 3 signature ledger bars drawing RIGHT -> LEFT with staggered elegance
        launch {
            delay(340)
            bar0.animateTo(1f, tween(540, easing = CinematicEase))
        }
        launch {
            delay(490)
            bar1.animateTo(1f, tween(540, easing = CinematicEase))
        }
        launch {
            delay(640)
            bar2.animateTo(1f, tween(540, easing = CinematicEase))
        }

        // Phase 3: First diagonal specular shimmer across badge
        launch {
            delay(1280)
            shimmerProgress.animateTo(1.35f, tween(720, easing = FastOutSlowInEasing))
        }

        // Phase 4: Badge settles into lockup position & brand text reveals smoothly
        launch {
            delay(1680)
            badgeScale.animateTo(1.0f, tween(780, easing = CinematicEase))
        }
        launch {
            delay(1680)
            badgeOffsetY.animateTo(0f, tween(780, easing = CinematicEase))
        }
        launch {
            delay(1920)
            titleProgress.animateTo(1f, tween(680, easing = CinematicEase))
        }
        launch {
            delay(2160)
            enTitleAlpha.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
        }
        launch {
            delay(2420)
            taglineAlpha.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
        }

        // Mount heavy app UI silently right as the hold beat begins (zero frame drop)
        delay(2600)
        onReadyForContent()

        // Phase 5: Gentle halo breathe + crisp second shimmer during hold beat
        val breatheJob = launch {
            haloAlpha.animateTo(0.38f, tween(850, easing = FastOutSlowInEasing))
            haloAlpha.animateTo(0.62f, tween(850, easing = FastOutSlowInEasing))
        }
        launch {
            delay(650)
            shimmerProgress.snapTo(-0.35f)
            shimmerProgress.animateTo(1.35f, tween(760, easing = FastOutSlowInEasing))
        }
        breatheJob.join()

        // Ensure total duration lands right around 5,000ms (exit takes 520ms)
        delay(180)
        if (!exiting) {
            exiting = true
            launch {
                overlayScale.animateTo(
                    targetValue = 1.045f,
                    animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)
                )
            }
            overlayAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)
            )
            onFinished()
        }
    }

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = overlayAlpha.value
                scaleX = overlayScale.value
                scaleY = overlayScale.value
            }
            .background(
                Brush.verticalGradient(
                    colors = listOf(SplashBgTop, SplashBgCenter, SplashBgBottom)
                )
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null
            ) {
                // Allow tap-to-skip once the main logo reveal is finished (or immediately on returning launch)
                if (!playFullIntro || filamentProgress.value > 0.28f) {
                    finishNow()
                }
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("launch_splash_overlay"),
        contentAlignment = Alignment.Center
    ) {
        // Lower-third subtle repeating brand monogram band with smooth upward fade (Jaib-inspired)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = patternAlpha.value
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithCache {
                    val bandTop = size.height * 0.68f
                    val stepX = 56.dp.toPx()
                    val stepY = 50.dp.toPx()
                    val markW = 20.dp.toPx()
                    val barH = 2.6.dp.toPx()
                    val gap = 3.dp.toPx()
                    val radius = CornerRadius(barH / 2f, barH / 2f)
                    val path = Path()
                    var row = 0
                    var y = bandTop
                    while (y < size.height + stepY) {
                        val xOffset = if (row % 2 == 0) 0f else stepX / 2f
                        var x = -stepX / 2f + xOffset
                        while (x < size.width + stepX) {
                            path.addRoundRect(RoundRect(x, y, x + markW, y + barH, radius))
                            val y1 = y + barH + gap
                            path.addRoundRect(RoundRect(x + markW * 0.25f, y1, x + markW, y1 + barH, radius))
                            val y2 = y1 + barH + gap
                            path.addRoundRect(RoundRect(x + markW * 0.55f, y2, x + markW, y2 + barH, radius))
                            x += stepX
                        }
                        y += stepY
                        row++
                    }
                    val fadeMask = Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.45f to Color.White.copy(alpha = 0.55f),
                        1.0f to Color.White,
                        startY = bandTop,
                        endY = size.height
                    )
                    onDrawBehind {
                        drawPath(path = path, color = SplashWatermarkColor)
                        drawRect(
                            brush = fadeMask,
                            topLeft = Offset(0f, bandTop),
                            size = Size(size.width, size.height - bandTop),
                            blendMode = BlendMode.DstIn
                        )
                    }
                }
        )

        // Soft ambient radial emerald halo behind the hero badge
        Canvas(
            modifier = Modifier
                .size(320.dp)
                .graphicsLayer {
                    alpha = haloAlpha.value
                    scaleX = haloScale.value
                    scaleY = haloScale.value
                    translationY = (-36).dp.toPx()
                }
        ) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        SplashEmerald.copy(alpha = 0.28f),
                        SplashEmerald.copy(alpha = 0.09f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = size.minDimension / 2f
                ),
                radius = size.minDimension / 2f,
                center = center
            )
        }

        // Main centered brand lockup (Icon Badge + Arabic/English Title + Tagline)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Animated Icon Badge
            Box(
                modifier = Modifier
                    .size(116.dp)
                    .graphicsLayer {
                        scaleX = badgeScale.value
                        scaleY = badgeScale.value
                        translationY = badgeOffsetY.value.dp.toPx()
                    }
                    .testTag("launch_splash_logo_bars"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val pad = 4.dp.toPx()
                            val rectSize = size.minDimension - pad * 2f
                            val corner = CornerRadius(28.dp.toPx(), 28.dp.toPx())
                            val squirclePath = Path().apply {
                                addRoundRect(
                                    RoundRect(
                                        left = pad,
                                        top = pad,
                                        right = pad + rectSize,
                                        bottom = pad + rectSize,
                                        cornerRadius = corner
                                    )
                                )
                            }
                            val pathMeasure = PathMeasure().apply { setPath(squirclePath, false) }
                            val totalLen = pathMeasure.length
                            val partialPath = Path()
                            val borderBrush = Brush.linearGradient(
                                colors = listOf(SplashEmeraldBright, SplashEmerald, Color(0xFF0E7D52)),
                                start = Offset(0f, 0f),
                                end = Offset(size.width, size.height)
                            )
                            val fillBrush = Brush.linearGradient(
                                colors = listOf(SplashBadgeInnerHighlight, SplashBadgeFill),
                                start = Offset(0f, 0f),
                                end = Offset(size.width, size.height)
                            )

                            onDrawBehind {
                                // Subtle glass badge fill
                                val fAlpha = badgeFillAlpha.value.coerceIn(0f, 1f)
                                if (fAlpha > 0.01f) {
                                    drawPath(path = squirclePath, brush = fillBrush, alpha = fAlpha)
                                }

                                // Smooth luminous contour sweep drawing
                                val sweep = frameSweep.value.coerceIn(0f, 1f)
                                if (sweep > 0.01f) {
                                    partialPath.reset()
                                    pathMeasure.getSegment(0f, totalLen * sweep, partialPath, true)
                                    drawPath(
                                        path = partialPath,
                                        brush = borderBrush,
                                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                                    )
                                }

                                // 3 signature horizontal bars drawn RIGHT -> LEFT
                                val barsW = rectSize * 0.56f
                                val barsLeft = (size.width - barsW) / 2f
                                val barH = 9.5.dp.toPx()
                                val barGap = 8.dp.toPx()
                                val barCorner = CornerRadius(barH / 2f, barH / 2f)
                                val topY = (size.height - (barH * 3f + barGap * 2f)) / 2f

                                for (i in 0..2) {
                                    drawRoundRect(
                                        color = SplashBarTrack,
                                        topLeft = Offset(barsLeft, topY + i * (barH + barGap)),
                                        size = Size(barsW, barH),
                                        cornerRadius = barCorner,
                                        alpha = fAlpha.coerceAtLeast(0.25f)
                                    )
                                }

                                val p0 = bar0.value.coerceIn(0f, 1f)
                                if (p0 > 0.01f) {
                                    val w0 = barsW * SplashBarFractions[0] * p0
                                    drawRoundRect(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(SplashEmeraldBright, SplashEmerald),
                                            startX = barsLeft + barsW - w0,
                                            endX = barsLeft + barsW
                                        ),
                                        topLeft = Offset(barsLeft + barsW - w0, topY),
                                        size = Size(w0, barH),
                                        cornerRadius = barCorner
                                    )
                                }
                                val p1 = bar1.value.coerceIn(0f, 1f)
                                if (p1 > 0.01f) {
                                    val w1 = barsW * SplashBarFractions[1] * p1
                                    drawRoundRect(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(SplashEmeraldBright, SplashEmerald),
                                            startX = barsLeft + barsW - w1,
                                            endX = barsLeft + barsW
                                        ),
                                        topLeft = Offset(barsLeft + barsW - w1, topY + barH + barGap),
                                        size = Size(w1, barH),
                                        cornerRadius = barCorner
                                    )
                                }
                                val p2 = bar2.value.coerceIn(0f, 1f)
                                if (p2 > 0.01f) {
                                    val w2 = barsW * SplashBarFractions[2] * p2
                                    drawRoundRect(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(SplashEmeraldBright, SplashEmerald),
                                            startX = barsLeft + barsW - w2,
                                            endX = barsLeft + barsW
                                        ),
                                        topLeft = Offset(barsLeft + barsW - w2, topY + (barH + barGap) * 2f),
                                        size = Size(w2, barH),
                                        cornerRadius = barCorner
                                    )
                                }

                                // Diagonal glass light shimmer clipped cleanly inside squircle
                                val sh = shimmerProgress.value
                                if (sh in -0.3f..1.3f) {
                                    val shX = size.width * sh
                                    val shW = size.width * 0.38f
                                    clipPath(squirclePath) {
                                        drawRect(
                                            brush = Brush.linearGradient(
                                                colors = listOf(
                                                    Color.Transparent,
                                                    Color.White.copy(alpha = 0.22f),
                                                    Color.Transparent
                                                ),
                                                start = Offset(shX - shW, 0f),
                                                end = Offset(shX + shW * 0.4f, size.height)
                                            ),
                                            topLeft = Offset.Zero,
                                            size = size
                                        )
                                    }
                                }
                            }
                        }
                )
            }

            Spacer(modifier = Modifier.height(26.dp))

            // Primary Arabic Brand Name (smooth rise + fade reveal)
            Text(
                text = "حساب العامل الذكي",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 26.sp,
                    lineHeight = 34.sp
                ),
                color = SplashTitleColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .graphicsLayer {
                        val t = titleProgress.value.coerceIn(0f, 1f)
                        alpha = t
                        translationY = (1f - t) * 18.dp.toPx()
                    }
                    .testTag("launch_splash_title_ar")
            )

            Spacer(modifier = Modifier.height(4.dp))

            // Crisp bilingual brand mark beneath Arabic title
            Text(
                text = "SMART WORKER ACCOUNT",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.5.sp,
                    letterSpacing = 2.6.sp
                ),
                color = SplashSubtitleEnColor.copy(alpha = 0.88f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .graphicsLayer {
                        val t = enTitleAlpha.value.coerceIn(0f, 1f)
                        alpha = t
                        translationY = (1f - t) * 10.dp.toPx()
                    }
                    .testTag("launch_splash_title_en")
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Calm Arabic tagline
            Text(
                text = "دقة حسابك ووضوحه في يدك",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = SplashTaglineColor,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .graphicsLayer {
                        val t = taglineAlpha.value.coerceIn(0f, 1f)
                        alpha = t
                        translationY = (1f - t) * 8.dp.toPx()
                    }
                    .testTag("launch_splash_tagline")
            )

            Spacer(modifier = Modifier.height(34.dp))

            // Razor-thin emerald progress filament running across the 5-second intro
            Canvas(
                modifier = Modifier
                    .size(width = 118.dp, height = 2.5.dp)
                    .graphicsLayer {
                        alpha = if (filamentProgress.value > 0.02f) 0.95f else 0f
                    }
            ) {
                val r = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(
                    color = SplashBarTrack,
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = r
                )
                val p = filamentProgress.value.coerceIn(0f, 1f)
                if (p > 0.01f) {
                    val w = size.width * p
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(SplashEmeraldBright, SplashEmerald),
                            startX = size.width - w,
                            endX = size.width
                        ),
                        topLeft = Offset(size.width - w, 0f),
                        size = Size(w, size.height),
                        cornerRadius = r
                    )
                }
            }
        }
    }
}
