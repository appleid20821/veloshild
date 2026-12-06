package com.hiddify.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hiddify.app.R
import com.hiddify.app.model.ChainMode
import com.hiddify.app.model.ConnectionStatus
import com.hiddify.app.model.TrafficStats
import com.hiddify.app.ui.i18n.LocalAppStrings
import com.hiddify.app.ui.theme.JetBrainsMono
import com.hiddify.app.ui.theme.LocalHiddifyColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/**
 * VeloShield Kinetic Gyro-Core Connect Orb:
 * - Counter-rotating neon gyroscopic arcs & orbital radar rings
 * - Sonar shockwave pulses during connect/verify
 * - 32 live traffic-reactive spectrum bars around the perimeter
 * - Spring bounce press physics + animated Shield-Lightning emblem
 * - Live ticking session duration pill & Kill Switch hold-to-disconnect ring
 */
@Composable
fun EclipseConnectionButton(
    status: ConnectionStatus,
    stats: TrafficStats,
    chainMode: ChainMode,
    holdToStop: Boolean,
    reduceAnimations: Boolean,
    onToggle: () -> Unit,
    onHoldHint: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalHiddifyColors.current
    val strings = LocalAppStrings.current
    val errorColor = MaterialTheme.colorScheme.error

    val targetCoreColor = when (status) {
        is ConnectionStatus.Disconnected -> semantic.idleButton
        is ConnectionStatus.Connecting, is ConnectionStatus.Waiting, is ConnectionStatus.Disconnecting ->
            semantic.connectingButton
        is ConnectionStatus.Connected -> semantic.connectedButton
        is ConnectionStatus.Failed -> semantic.failedButton
    }
    val coreColor by animateColorAsState(
        targetValue = targetCoreColor,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "orb_core_color",
    )

    val secondaryAccentTarget = when (status) {
        is ConnectionStatus.Connected -> semantic.downloadSun
        is ConnectionStatus.Connecting, is ConnectionStatus.Waiting -> semantic.idleButton
        is ConnectionStatus.Failed -> semantic.degradedButton
        else -> semantic.uploadPlasma
    }
    val secondaryAccent by animateColorAsState(
        targetValue = secondaryAccentTarget,
        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
        label = "orb_secondary_color",
    )

    val downLevel by animateFloatAsState(
        targetValue = if (status.isConnected) trafficLevel(stats.downlinkBytesPerSec) else 0f,
        animationSpec = tween(durationMillis = 550),
        label = "down_level",
    )
    val upLevel by animateFloatAsState(
        targetValue = if (status.isConnected) trafficLevel(stats.uplinkBytesPerSec) else 0f,
        animationSpec = tween(durationMillis = 550),
        label = "up_level",
    )

    var isPressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.92f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "orb_press_scale",
    )

    val isBusy = status is ConnectionStatus.Connecting ||
        status is ConnectionStatus.Waiting ||
        status is ConnectionStatus.Disconnecting

    val orbitAngle: Float
    val counterOrbit: Float
    val sonarPhase: Float
    val breathe: Float
    if (!reduceAnimations || isBusy) {
        val infiniteTransition = rememberInfiniteTransition(label = "veloshield_orb_motion")
        val a1 by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isBusy) 2200 else 7200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbit_cw",
        )
        val a2 by infiniteTransition.animateFloat(
            initialValue = 360f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isBusy) 3200 else 9600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbit_ccw",
        )
        val sonar by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isBusy) 1350 else 2800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "sonar_wave",
        )
        val br by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "core_breathe",
        )
        orbitAngle = a1
        counterOrbit = a2
        sonarPhase = sonar
        breathe = br
    } else {
        orbitAngle = 0f
        counterOrbit = 0f
        sonarPhase = 0f
        breathe = 0.5f
    }

    // Live session timer
    var elapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(status.isConnected, stats.sessionStartedMillis) {
        if (status.isConnected) {
            val startedAt = stats.sessionStartedMillis ?: System.currentTimeMillis()
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        } else {
            elapsedSec = 0L
        }
    }

    var holdProgress by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    var holdJob by remember { mutableStateOf<Job?>(null) }

    val activeHoldToStop = holdToStop && status.isRunning
    val statusLabel = when (status) {
        is ConnectionStatus.Disconnected -> strings.statusTapToConnect
        is ConnectionStatus.Connecting -> strings.statusConnecting
        is ConnectionStatus.Waiting -> strings.statusVerifying
        is ConnectionStatus.Connected -> strings.statusProtected
        is ConnectionStatus.Disconnecting -> strings.statusDisconnecting
        is ConnectionStatus.Failed -> strings.statusFailed
    }

    val hintLabel = when {
        status is ConnectionStatus.Failed -> status.message.ifBlank { strings.statusTapToRetry }
        activeHoldToStop -> strings.holdToDisconnect
        status.isConnected && chainMode != ChainMode.OFF -> strings.chainLabel(chainMode)
        else -> null
    }

    val buttonContentDescription = stringResource(R.string.cd_connect_button)
    val surfaceCoreFill = if (semantic.isDark) Color(0xFF0C1426) else Color(0xFFFFFFFF)
    val surfaceInnerGlow = if (semantic.isDark) Color(0xFF13223D) else Color(0xFFF0F8FF)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(276.dp)
                .scale(pressScale)
                .testTag("home_connection_button")
                .semantics {
                    contentDescription = "$buttonContentDescription: $statusLabel"
                    role = Role.Button
                }
                .pointerInput(activeHoldToStop, status) {
                    detectTapGestures(
                        onPress = {
                            isPressed = true
                            if (activeHoldToStop) {
                                var completed = false
                                holdJob?.cancel()
                                holdJob = scope.launch {
                                    val steps = 30
                                    for (i in 1..steps) {
                                        delay(45)
                                        holdProgress = i / steps.toFloat()
                                    }
                                    completed = true
                                    holdProgress = 0f
                                    isPressed = false
                                    onToggle()
                                }
                                tryAwaitRelease()
                                holdJob?.cancel()
                                isPressed = false
                                if (!completed) {
                                    holdProgress = 0f
                                    onHoldHint()
                                }
                            } else {
                                tryAwaitRelease()
                                isPressed = false
                            }
                        },
                        onTap = {
                            if (!activeHoldToStop) {
                                onToggle()
                            }
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.size(276.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val discRadius = 72.dp.toPx()

                // 1. Expanding Sonar Waves (Busy & Connected)
                if (!reduceAnimations && (isBusy || status.isConnected)) {
                    for (waveIdx in 0..1) {
                        val p = (sonarPhase + waveIdx * 0.5f).mod(1f)
                        val waveRadius = discRadius + p * 60.dp.toPx()
                        val alpha = (1f - p) * (if (isBusy) 0.45f else 0.25f)
                        drawCircle(
                            color = coreColor.copy(alpha = alpha),
                            radius = waveRadius,
                            center = center,
                            style = Stroke(width = (2.5f - p * 1.5f).dp.toPx()),
                        )
                    }
                }

                // 2. Ambient Halo Aura behind the orb
                val haloRadius = discRadius * (1.58f + 0.14f * breathe + 0.22f * max(downLevel, upLevel))
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            coreColor.copy(alpha = if (status.isConnected) 0.36f else 0.20f),
                            secondaryAccent.copy(alpha = if (status.isConnected) 0.14f else 0.08f),
                            Color.Transparent,
                        ),
                        center = center,
                        radius = haloRadius,
                    ),
                    radius = haloRadius,
                    center = center,
                )

                // 3. 32 Live Reactive Radial Equalizer Bars (when connected or connecting)
                if (status.isConnected || isBusy) {
                    val barCount = 32
                    val barBaseR = discRadius + 15.dp.toPx()
                    for (i in 0 until barCount) {
                        val deg = i * (360f / barCount) + orbitAngle * 0.25f
                        val rad = deg * (PI / 180.0)
                        val isUploadBar = i % 2 == 1
                        val level = if (isBusy) {
                            0.35f + 0.45f * sin(i * 0.65 + orbitAngle * 0.08).toFloat().coerceAtLeast(0f)
                        } else {
                            val live = if (isUploadBar) max(upLevel, 0.22f) else max(downLevel, 0.28f)
                            live * (0.62f + 0.38f * sin(i * 1.3 + breathe * PI * 2.0).toFloat())
                        }
                        val barLen = 5.dp.toPx() + level * 22.dp.toPx()
                        val pStart = Offset(
                            center.x + (cos(rad) * barBaseR).toFloat(),
                            center.y + (sin(rad) * barBaseR).toFloat(),
                        )
                        val pEnd = Offset(
                            center.x + (cos(rad) * (barBaseR + barLen)).toFloat(),
                            center.y + (sin(rad) * (barBaseR + barLen)).toFloat(),
                        )
                        val barColor = if (isUploadBar) secondaryAccent else coreColor
                        drawLine(
                            brush = Brush.linearGradient(
                                colors = listOf(barColor.copy(alpha = 0.85f), barColor.copy(alpha = 0.05f)),
                                start = pStart,
                                end = pEnd,
                            ),
                            start = pStart,
                            end = pEnd,
                            strokeWidth = 2.6.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }

                // 4. Outer Counter-Rotating Gyroscopic Neon Arcs
                val outerRingR = discRadius + 24.dp.toPx()
                rotate(degrees = orbitAngle, pivot = center) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.25f to coreColor.copy(alpha = 0.75f),
                            0.45f to Color.Transparent,
                            0.75f to secondaryAccent.copy(alpha = 0.55f),
                            1.0f to Color.Transparent,
                            center = center,
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(center.x - outerRingR, center.y - outerRingR),
                        size = Size(outerRingR * 2f, outerRingR * 2f),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                val midRingR = discRadius + 11.dp.toPx()
                rotate(degrees = counterOrbit, pivot = center) {
                    val arcTopLeft = Offset(center.x - midRingR, center.y - midRingR)
                    val arcSize = Size(midRingR * 2f, midRingR * 2f)
                    drawArc(
                        color = coreColor.copy(alpha = if (status.isConnected || isBusy) 0.9f else 0.42f),
                        startAngle = -35f,
                        sweepAngle = 95f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round),
                    )
                    drawArc(
                        color = secondaryAccent.copy(alpha = if (status.isConnected || isBusy) 0.75f else 0.28f),
                        startAngle = 145f,
                        sweepAngle = 80f,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
                    )
                    // Small glowing orbital satellite dot
                    val satRad = (-35.0) * (PI / 180.0)
                    val satPos = Offset(
                        center.x + (cos(satRad) * midRingR).toFloat(),
                        center.y + (sin(satRad) * midRingR).toFloat(),
                    )
                    drawCircle(color = coreColor, radius = 4.dp.toPx(), center = satPos)
                    drawCircle(color = Color.White, radius = 1.8.dp.toPx(), center = satPos)
                }

                // 5. Core Glass-Obsidian Disc with luminous bevel
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(surfaceInnerGlow, surfaceCoreFill),
                        center = center - Offset(discRadius * 0.25f, discRadius * 0.28f),
                        radius = discRadius * 1.35f,
                    ),
                    radius = discRadius,
                    center = center,
                )

                // Sweeping metallic gradient rim
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            coreColor.copy(alpha = 0.95f),
                            secondaryAccent.copy(alpha = 0.65f),
                            coreColor.copy(alpha = 0.25f),
                        ),
                        start = center - Offset(discRadius, discRadius),
                        end = center + Offset(discRadius, discRadius),
                    ),
                    radius = discRadius,
                    center = center,
                    style = Stroke(width = 2.6.dp.toPx()),
                )

                // 6. Radar scan sweep inside disc when Connecting / Waiting
                if (isBusy) {
                    rotate(degrees = orbitAngle * 1.4f, pivot = center) {
                        drawCircle(
                            brush = Brush.sweepGradient(
                                0.0f to Color.Transparent,
                                0.68f to Color.Transparent,
                                1.0f to coreColor.copy(alpha = 0.34f),
                                center = center,
                            ),
                            radius = discRadius - 2.dp.toPx(),
                            center = center,
                        )
                    }
                }

                // 7. VeloShield Animated Shield + Lightning Core Glyph
                drawVeloShieldCoreEmblem(
                    center = center,
                    sizePx = discRadius * 1.08f,
                    primaryColor = coreColor,
                    accentColor = secondaryAccent,
                    status = status,
                    breathe = breathe,
                    isDark = semantic.isDark,
                )

                // 8. Chain Hop Indicator Badge
                if (chainMode != ChainMode.OFF && status.isRunning) {
                    val hopCenter = Offset(
                        center.x - discRadius * 0.72f,
                        center.y - discRadius * 0.72f,
                    )
                    val hopRadius = 15.dp.toPx()
                    val hopStart = if (chainMode.isUnblocker) semantic.unblockerStart else semantic.extraSecurityStart
                    val hopEnd = if (chainMode.isUnblocker) semantic.unblockerEnd else semantic.extraSecurityEnd
                    drawCircle(color = surfaceCoreFill, radius = hopRadius + 2.5.dp.toPx(), center = hopCenter)
                    drawCircle(
                        brush = Brush.linearGradient(
                            colors = listOf(hopStart, hopEnd),
                            start = hopCenter - Offset(hopRadius, hopRadius),
                            end = hopCenter + Offset(hopRadius, hopRadius),
                        ),
                        radius = hopRadius,
                        center = hopCenter,
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 4.5.dp.toPx(),
                        center = hopCenter,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }

                // 9. Error Alert Badge on rim
                if (status is ConnectionStatus.Failed) {
                    val badgeCenter = Offset(
                        center.x + discRadius * 0.70f,
                        center.y + discRadius * 0.70f,
                    )
                    val badgeRadius = 14.dp.toPx()
                    drawCircle(color = surfaceCoreFill, radius = badgeRadius + 2.5.dp.toPx(), center = badgeCenter)
                    drawCircle(color = semantic.failedButton, radius = badgeRadius, center = badgeCenter)
                    drawLine(
                        color = Color.White,
                        start = badgeCenter + Offset(0f, -5.5.dp.toPx()),
                        end = badgeCenter + Offset(0f, 1.5.dp.toPx()),
                        strokeWidth = 2.6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 1.7.dp.toPx(),
                        center = badgeCenter + Offset(0f, 5.5.dp.toPx()),
                    )
                }

                // 10. Kill Switch Hold-to-Stop Progress Arc
                if (holdProgress > 0f) {
                    val ringRadius = discRadius + 6.dp.toPx()
                    drawArc(
                        color = errorColor,
                        startAngle = -90f,
                        sweepAngle = 360f * holdProgress,
                        useCenter = false,
                        topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                        size = Size(ringRadius * 2f, ringRadius * 2f),
                        style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
        }

        // Animated Status Pill + Live Timer
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                color = coreColor.copy(alpha = if (semantic.isDark) 0.16f else 0.12f),
                shape = RoundedCornerShape(999.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Canvas(modifier = Modifier.size(8.dp)) {
                        drawCircle(color = coreColor)
                    }
                    Spacer(modifier = Modifier.size(8.dp))
                    AnimatedContent(
                        targetState = statusLabel,
                        transitionSpec = {
                            (fadeIn(tween(220)) + slideInVertically { it / 3 }) togetherWith
                                (fadeOut(tween(180)) + slideOutVertically { -it / 3 })
                        },
                        label = "status_label_anim",
                    ) { text ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = coreColor,
                        )
                    }
                }
            }

            if (status.isConnected) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = formatDuration(elapsedSec),
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        if (hintLabel != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = hintLabel,
                style = MaterialTheme.typography.bodySmall,
                color = if (status is ConnectionStatus.Failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

private fun DrawScope.drawVeloShieldCoreEmblem(
    center: Offset,
    sizePx: Float,
    primaryColor: Color,
    accentColor: Color,
    status: ConnectionStatus,
    breathe: Float,
    isDark: Boolean,
) {
    val half = sizePx * 0.44f
    val pulseLift = if (status.isConnected) breathe * 2.dp.toPx() else 0f

    // Shield Hex-Crest Outline
    val shieldPath = Path().apply {
        moveTo(center.x, center.y - half - pulseLift * 0.4f)
        lineTo(center.x + half * 0.84f, center.y - half * 0.48f)
        lineTo(center.x + half * 0.84f, center.y + half * 0.14f)
        cubicTo(
            center.x + half * 0.84f,
            center.y + half * 0.66f,
            center.x + half * 0.34f,
            center.y + half * 0.94f,
            center.x,
            center.y + half * 1.06f,
        )
        cubicTo(
            center.x - half * 0.34f,
            center.y + half * 0.94f,
            center.x - half * 0.84f,
            center.y + half * 0.66f,
            center.x - half * 0.84f,
            center.y + half * 0.14f,
        )
        lineTo(center.x - half * 0.84f, center.y - half * 0.48f)
        close()
    }

    // Soft glowing shield fill
    drawPath(
        path = shieldPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                primaryColor.copy(alpha = if (status.isConnected) 0.24f else 0.12f),
                accentColor.copy(alpha = if (status.isConnected) 0.08f else 0.04f),
            ),
            startY = center.y - half,
            endY = center.y + half,
        ),
    )

    // Shield stroke
    drawPath(
        path = shieldPath,
        brush = Brush.linearGradient(
            colors = listOf(primaryColor, accentColor),
            start = Offset(center.x - half, center.y - half),
            end = Offset(center.x + half, center.y + half),
        ),
        style = Stroke(
            width = 3.2.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )

    // Inner Lightning / Power Bolt
    val boltScale = half * 0.62f
    val boltPath = Path().apply {
        moveTo(center.x + boltScale * 0.18f, center.y - boltScale * 0.88f)
        lineTo(center.x - boltScale * 0.56f, center.y + boltScale * 0.08f)
        lineTo(center.x - boltScale * 0.02f, center.y + boltScale * 0.08f)
        lineTo(center.x - boltScale * 0.22f, center.y + boltScale * 0.92f)
        lineTo(center.x + boltScale * 0.58f, center.y - boltScale * 0.12f)
        lineTo(center.x + boltScale * 0.04f, center.y - boltScale * 0.12f)
        close()
    }

    val boltAlpha = when {
        status.isConnected -> 0.92f + 0.08f * breathe
        status is ConnectionStatus.Connecting || status is ConnectionStatus.Waiting -> 0.45f + 0.55f * breathe
        else -> 0.82f
    }

    drawPath(
        path = boltPath,
        brush = Brush.linearGradient(
            colors = if (status.isConnected) {
                listOf(Color.White.copy(alpha = boltAlpha), primaryColor.copy(alpha = boltAlpha))
            } else if (isDark) {
                listOf(primaryColor.copy(alpha = boltAlpha), accentColor.copy(alpha = boltAlpha))
            } else {
                listOf(primaryColor.copy(alpha = boltAlpha), primaryColor.copy(alpha = boltAlpha))
            },
            start = Offset(center.x, center.y - boltScale),
            end = Offset(center.x, center.y + boltScale),
        ),
    )
}

private fun formatDuration(totalSeconds: Long): String {
    val h = totalSeconds / 3600L
    val m = (totalSeconds % 3600L) / 60L
    val s = totalSeconds % 60L
    return if (h > 0) String.format("%02d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

private fun trafficLevel(bytesPerSec: Long): Float {
    if (bytesPerSec <= 0L) return 0f
    val b = bytesPerSec.toDouble()
    return (ln(b + 1.0) / ln(150_000.0)).toFloat().coerceIn(0.15f, 1f)
}
