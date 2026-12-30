package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EmeraldGreen
import com.example.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

enum class OperationFeedbackType {
    SUCCESS,
    FAILURE
}

data class OperationFeedbackState(
    val id: Long = System.nanoTime(),
    val type: OperationFeedbackType,
    val title: String,
    val message: String
)

/**
 * Classifies a ViewModel notice string into a crisp animated success or failure feedback card.
 * Leading redundant emojis are stripped so the animated vector badge carries the visual signal cleanly.
 */
fun classifyNoticeFeedback(rawNotice: String): OperationFeedbackState? {
    val trimmed = rawNotice.trim()
    if (trimmed.isBlank()) return null

    val isFailure = trimmed.startsWith("❌") ||
        trimmed.startsWith("⚠️") ||
        trimmed.startsWith("⛔") ||
        trimmed.startsWith("🚫") ||
        trimmed.startsWith("🔒")

    val isSuccess = trimmed.startsWith("✅") ||
        trimmed.startsWith("🎉") ||
        trimmed.startsWith("📩") ||
        trimmed.startsWith("📧") ||
        trimmed.startsWith("📦")

    if (!isFailure && !isSuccess) return null

    val cleanMessage = trimmed
        .replace(Regex("^[✅❌⚠️⛔🚫🔒🎉📩📧📦\\s]+"), "")
        .trim()
        .ifBlank { trimmed }

    return if (isSuccess) {
        OperationFeedbackState(
            type = OperationFeedbackType.SUCCESS,
            title = when {
                trimmed.startsWith("📩") || trimmed.startsWith("📧") -> "تم الإرسال بنجاح"
                trimmed.startsWith("📦") -> "تمت الأرشفة"
                else -> "تمت العملية بنجاح"
            },
            message = cleanMessage
        )
    } else {
        OperationFeedbackState(
            type = OperationFeedbackType.FAILURE,
            title = if (trimmed.startsWith("⚠️") || trimmed.startsWith("🔒")) {
                "تنبيه"
            } else {
                "تعذر إتمام العملية"
            },
            message = cleanMessage
        )
    }
}

/**
 * Non-blocking animated status overlay displayed on success (ring pulse + drawn checkmark)
 * or failure (horizontal shake + drawn X mark). Tap anywhere to dismiss early.
 */
@Composable
fun OperationStatusFeedbackOverlay(
    feedback: OperationFeedbackState?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    var displayedFeedback by remember { mutableStateOf<OperationFeedbackState?>(null) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(feedback?.id) {
        if (feedback != null) {
            displayedFeedback = feedback
            visible = true
            val displayDuration = if (feedback.type == OperationFeedbackType.SUCCESS) 1900L else 2600L
            delay(displayDuration)
            visible = false
            delay(260L)
            onDismiss()
        } else {
            visible = false
        }
    }

    val current = displayedFeedback ?: return
    val isDark = LocalIsDarkTheme.current
    val colors = LocalAppColors.current
    val isSuccess = current.type == OperationFeedbackType.SUCCESS
    val accent = if (isSuccess) EmeraldGreen else CrimsonRed

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)) + scaleIn(
            initialScale = 0.86f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        ),
        exit = fadeOut(tween(220)) + scaleOut(targetScale = 0.90f, animationSpec = tween(220)),
        modifier = modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (isDark) 0.42f else 0.28f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    visible = false
                    onDismiss()
                }
                .testTag(if (isSuccess) "operation_feedback_success" else "operation_feedback_failure"),
            contentAlignment = Alignment.Center
        ) {
            val shakeOffset = remember(current.id) { Animatable(0f) }
            val drawProgress = remember(current.id) { Animatable(0f) }
            val pulseProgress = remember(current.id) { Animatable(0f) }

            LaunchedEffect(current.id) {
                launch {
                    pulseProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing)
                    )
                }
                launch {
                    delay(120)
                    drawProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
                    )
                }
                if (!isSuccess) {
                    launch {
                        val pattern = listOf(-18f, 18f, -12f, 12f, -6f, 6f, 0f)
                        for (dx in pattern) {
                            shakeOffset.animateTo(dx, animationSpec = tween(42))
                        }
                    }
                }
            }

            val badgeScale by animateFloatAsState(
                targetValue = if (visible) 1f else 0.7f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                ),
                label = "feedback_badge_scale"
            )

            Surface(
                shape = RoundedCornerShape(26.dp),
                color = colors.surface,
                border = BorderStroke(1.2.dp, accent.copy(alpha = 0.45f)),
                shadowElevation = 14.dp,
                modifier = Modifier
                    .padding(horizontal = 28.dp)
                    .widthIn(min = 240.dp, max = 340.dp)
                    .offset { IntOffset(shakeOffset.value.roundToInt(), 0) }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        visible = false
                        onDismiss()
                    }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier.size(96.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val maxRadius = size.minDimension / 2f
                            val ringRadius = maxRadius * (0.62f + 0.36f * pulseProgress.value)
                            val ringAlpha = (1f - pulseProgress.value) * 0.40f

                            // Expanding outer halo pulse
                            drawCircle(
                                color = accent.copy(alpha = ringAlpha),
                                radius = ringRadius,
                                center = center
                            )

                            // Soft glow fill
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(accent.copy(alpha = 0.22f), accent.copy(alpha = 0.04f)),
                                    center = center,
                                    radius = maxRadius * 0.85f
                                ),
                                radius = maxRadius * 0.72f * badgeScale,
                                center = center
                            )

                            // Crisp core circle
                            val coreRadius = maxRadius * 0.56f * badgeScale
                            drawCircle(
                                color = accent,
                                radius = coreRadius,
                                center = center
                            )

                            val p = drawProgress.value
                            if (p > 0f) {
                                if (isSuccess) {
                                    // Animated checkmark stroke
                                    val checkPath = Path().apply {
                                        moveTo(center.x - coreRadius * 0.42f, center.y + coreRadius * 0.02f)
                                        lineTo(center.x - coreRadius * 0.12f, center.y + coreRadius * 0.32f)
                                        lineTo(center.x + coreRadius * 0.44f, center.y - coreRadius * 0.28f)
                                    }
                                    val measure = PathMeasure().apply { setPath(checkPath, false) }
                                    val segment = Path()
                                    measure.getSegment(0f, measure.length * p, segment, true)
                                    drawPath(
                                        path = segment,
                                        color = Color.White,
                                        style = Stroke(
                                            width = 5.5.dp.toPx(),
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        )
                                    )
                                } else {
                                    // Animated X strokes
                                    val arm = coreRadius * 0.34f
                                    val firstP = (p * 2f).coerceIn(0f, 1f)
                                    val secondP = ((p - 0.5f) * 2f).coerceIn(0f, 1f)
                                    val strokeWidth = 5.2.dp.toPx()

                                    if (firstP > 0f) {
                                        drawLine(
                                            color = Color.White,
                                            start = Offset(center.x - arm, center.y - arm),
                                            end = Offset(
                                                center.x - arm + 2f * arm * firstP,
                                                center.y - arm + 2f * arm * firstP
                                            ),
                                            strokeWidth = strokeWidth,
                                            cap = StrokeCap.Round
                                        )
                                    }
                                    if (secondP > 0f) {
                                        drawLine(
                                            color = Color.White,
                                            start = Offset(center.x + arm, center.y - arm),
                                            end = Offset(
                                                center.x + arm - 2f * arm * secondP,
                                                center.y - arm + 2f * arm * secondP
                                            ),
                                            strokeWidth = strokeWidth,
                                            cap = StrokeCap.Round
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = current.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = current.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.text,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
