package com.hiddify.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import com.hiddify.app.model.ConnectionStatus
import com.hiddify.app.ui.theme.LocalHiddifyColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private data class StarParticle(
    val xFrac: Float,
    val yFrac: Float,
    val speed: Float,
    val radius: Float,
    val phase: Float,
    val accentGroup: Int,
)

/**
 * Full-bleed live animated cosmic aurora + kinetic warp stream backdrop.
 * Shifts smoothly in color and particle speed based on VPN connection state.
 */
@Composable
fun AnimatedAuroraBackdrop(
    status: ConnectionStatus,
    trafficIntensity: Float,
    reduceAnimations: Boolean,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalHiddifyColors.current
    val bgColor = MaterialTheme.colorScheme.background

    val primaryGlowTarget = when (status) {
        is ConnectionStatus.Connected -> semantic.auroraConnected
        is ConnectionStatus.Connecting, is ConnectionStatus.Waiting -> semantic.auroraSecondary
        is ConnectionStatus.Failed -> semantic.failedButton
        else -> semantic.auroraPrimary
    }
    val secondaryGlowTarget = when (status) {
        is ConnectionStatus.Connected -> semantic.auroraPrimary
        is ConnectionStatus.Connecting, is ConnectionStatus.Waiting -> semantic.auroraPrimary
        is ConnectionStatus.Failed -> semantic.degradedButton
        else -> semantic.auroraSecondary
    }

    val primaryGlow by animateColorAsState(
        targetValue = primaryGlowTarget,
        animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing),
        label = "aurora_primary",
    )
    val secondaryGlow by animateColorAsState(
        targetValue = secondaryGlowTarget,
        animationSpec = tween(durationMillis = 800, easing = FastOutSlowInEasing),
        label = "aurora_secondary",
    )

    val particles = remember {
        List(34) { idx ->
            val seed = (idx * 73 + 19) % 97
            val seed2 = (idx * 41 + 11) % 89
            StarParticle(
                xFrac = (seed / 97f) * 0.94f + 0.03f,
                yFrac = (seed2 / 89f),
                speed = 0.35f + (idx % 5) * 0.16f,
                radius = 1.4f + (idx % 3) * 0.9f,
                phase = (idx * 0.61f) % (2f * PI.toFloat()),
                accentGroup = idx % 2,
            )
        }
    }

    val transition = rememberInfiniteTransition(label = "aurora_bg")
    val driftPhase by if (reduceAnimations) {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.25f) }
    } else {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 14000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "aurora_drift",
        )
    }

    val streamPhase by if (reduceAnimations) {
        remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    } else {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 5600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "warp_stream",
        )
    }

    val breathe by if (reduceAnimations) {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.5f) }
    } else {
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 4200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "aurora_breathe",
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val baseAlpha = if (semantic.isDark) 0.24f else 0.14f

            // 1. Top-left drifting aurora nebula
            val orb1Center = Offset(
                x = w * (0.22f + 0.14f * cos(driftPhase)),
                y = h * (0.18f + 0.08f * sin(driftPhase * 0.8f)),
            )
            val orb1Radius = w * (0.72f + 0.08f * breathe)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = baseAlpha * (0.9f + 0.25f * breathe)),
                        primaryGlow.copy(alpha = baseAlpha * 0.28f),
                        Color.Transparent,
                    ),
                    center = orb1Center,
                    radius = orb1Radius,
                ),
                radius = orb1Radius,
                center = orb1Center,
            )

            // 2. Mid-right counter-drifting plasma nebula
            val orb2Center = Offset(
                x = w * (0.82f + 0.12f * sin(driftPhase + 1.2f)),
                y = h * (0.44f + 0.10f * cos(driftPhase * 0.9f)),
            )
            val orb2Radius = w * (0.68f + 0.07f * (1f - breathe))
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        secondaryGlow.copy(alpha = baseAlpha * 0.85f),
                        secondaryGlow.copy(alpha = baseAlpha * 0.22f),
                        Color.Transparent,
                    ),
                    center = orb2Center,
                    radius = orb2Radius,
                ),
                radius = orb2Radius,
                center = orb2Center,
            )

            // 3. Lower subtle horizon glow
            val orb3Center = Offset(
                x = w * (0.48f + 0.10f * cos(driftPhase * 0.7f + 2.4f)),
                y = h * 0.86f,
            )
            val orb3Radius = w * 0.65f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = baseAlpha * 0.45f),
                        Color.Transparent,
                    ),
                    center = orb3Center,
                    radius = orb3Radius,
                ),
                radius = orb3Radius,
                center = orb3Center,
            )

            // 4. Subtle precision dot-matrix grid for high-tech depth
            val gridStep = 36f * density
            val dotColor = if (semantic.isDark) Color.White.copy(alpha = 0.045f) else Color.Black.copy(alpha = 0.035f)
            var gx = gridStep * 0.5f
            while (gx < w) {
                var gy = gridStep * 0.5f
                while (gy < h * 0.68f) {
                    drawCircle(color = dotColor, radius = 1.2f * density, center = Offset(gx, gy))
                    gy += gridStep
                }
                gx += gridStep
            }

            // 5. Kinetic particles / warp streaks
            if (!reduceAnimations) {
                val isConnected = status.isConnected
                val isConnecting = status is ConnectionStatus.Connecting || status is ConnectionStatus.Waiting
                val streakMult = when {
                    isConnected -> 14f + 26f * trafficIntensity
                    isConnecting -> 12f
                    else -> 3f
                }

                particles.forEach { p ->
                    val yProgress = (p.yFrac - streamPhase * p.speed * (if (isConnected) 2f else 1f)).mod(1f)
                    val xWobble = sin(driftPhase + p.phase) * (if (isConnecting) 16f else 6f) * density
                    val px = (p.xFrac * w + xWobble).coerceIn(0f, w)
                    val py = yProgress * h
                    val particleColor = if (p.accentGroup == 0) primaryGlow else secondaryGlow
                    val alpha = (0.18f + 0.32f * (0.5f + 0.5f * sin(driftPhase * 2f + p.phase))) *
                        (if (semantic.isDark) 1f else 0.7f)

                    if (isConnected || isConnecting) {
                        val tailLen = streakMult * p.speed * density
                        drawLine(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    particleColor.copy(alpha = alpha),
                                    Color.Transparent,
                                ),
                                startY = py,
                                endY = py + tailLen,
                            ),
                            start = Offset(px, py),
                            end = Offset(px, py + tailLen),
                            strokeWidth = p.radius * density * 0.85f,
                            cap = StrokeCap.Round,
                        )
                    }
                    drawCircle(
                        color = particleColor.copy(alpha = alpha * 1.15f),
                        radius = p.radius * density,
                        center = Offset(px, py),
                    )
                }
            }
        }
    }
}
