package com.hiddify.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hiddify.app.model.AppLanguage
import com.hiddify.app.model.formatBytes
import com.hiddify.app.model.formatSpeed
import com.hiddify.app.ui.i18n.LocalAppStrings
import com.hiddify.app.ui.theme.JetBrainsMono
import com.hiddify.app.ui.theme.LocalHiddifyColors
import kotlin.math.ln
import kotlin.math.max

/**
 * Translucent glassmorphic card with luminous subtle border matching Obsidian Aurora / Glacier Mist.
 */
@Composable
fun GlassCard(
    onClick: (() -> Unit)? = null,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val semantic = LocalHiddifyColors.current
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        } else {
            semantic.glassBorder
        },
        animationSpec = tween(260),
        label = "glass_border",
    )
    val bgColor = if (highlighted) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (semantic.isDark) 0.34f else 0.48f)
    } else {
        semantic.glassSurface
    }

    if (onClick != null) {
        Card(
            onClick = onClick,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, borderColor),
            colors = CardDefaults.cardColors(containerColor = bgColor),
            modifier = modifier,
        ) {
            content()
        }
    } else {
        Card(
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, borderColor),
            colors = CardDefaults.cardColors(containerColor = bgColor),
            modifier = modifier,
        ) {
            content()
        }
    }
}

/**
 * Live dual-channel real-time Canvas sparkline waveform for download & upload throughput.
 */
@Composable
fun LiveSpeedWaveformCard(
    downSpeed: Long,
    upSpeed: Long,
    totalDown: Long,
    totalUp: Long,
    localProxyPort: Int,
    activeConnections: Int,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalHiddifyColors.current
    val strings = LocalAppStrings.current
    val downHistory = remember { mutableStateListOf<Float>().apply { repeat(24) { add(0.05f) } } }
    val upHistory = remember { mutableStateListOf<Float>().apply { repeat(24) { add(0.03f) } } }

    LaunchedEffect(downSpeed, upSpeed, totalDown, totalUp) {
        val dNorm = normalizeSpeed(downSpeed)
        val uNorm = normalizeSpeed(upSpeed)
        if (downHistory.size >= 24) downHistory.removeAt(0)
        downHistory.add(dNorm)
        if (upHistory.size >= 24) upHistory.removeAt(0)
        upHistory.add(uNorm)
    }

    GlassCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SpeedStatBlock(
                    icon = Icons.Rounded.ArrowDownward,
                    label = strings.downloadLabel,
                    speedText = formatSpeed(downSpeed),
                    totalText = "${strings.totalLabel} ${formatBytes(totalDown)}",
                    tint = semantic.downloadSun,
                )
                SpeedStatBlock(
                    icon = Icons.Rounded.ArrowUpward,
                    label = strings.uploadLabel,
                    speedText = formatSpeed(upSpeed),
                    totalText = "${strings.totalLabel} ${formatBytes(totalUp)}",
                    tint = semantic.uploadPlasma,
                    alignEnd = true,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Dual-wave smooth Bezier telemetry graph
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
            ) {
                val w = size.width
                val h = size.height
                val samples = max(downHistory.size, 2)
                val stepX = w / (samples - 1).toFloat()

                // Baseline subtle grid
                drawLine(
                    color = semantic.glassBorder,
                    start = Offset(0f, h * 0.5f),
                    end = Offset(w, h * 0.5f),
                    strokeWidth = 1f,
                )

                fun drawWave(data: List<Float>, color: Color) {
                    if (data.size < 2) return
                    val linePath = Path()
                    val fillPath = Path()
                    var prevX = 0f
                    var prevY = h - (data[0].coerceIn(0.04f, 0.96f) * (h - 6.dp.toPx())) - 3.dp.toPx()
                    linePath.moveTo(prevX, prevY)
                    fillPath.moveTo(0f, h)
                    fillPath.lineTo(prevX, prevY)

                    for (i in 1 until data.size) {
                        val x = i * stepX
                        val y = h - (data[i].coerceIn(0.04f, 0.96f) * (h - 6.dp.toPx())) - 3.dp.toPx()
                        val midX = (prevX + x) / 2f
                        linePath.cubicTo(midX, prevY, midX, y, x, y)
                        fillPath.cubicTo(midX, prevY, midX, y, x, y)
                        prevX = x
                        prevY = y
                    }
                    fillPath.lineTo(w, h)
                    fillPath.close()

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(color.copy(alpha = 0.28f), Color.Transparent),
                            startY = 0f,
                            endY = h,
                        ),
                    )
                    drawPath(
                        path = linePath,
                        color = color,
                        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    // Glowing live tip dot
                    drawCircle(color = color.copy(alpha = 0.35f), radius = 6.dp.toPx(), center = Offset(prevX, prevY))
                    drawCircle(color = color, radius = 3.dp.toPx(), center = Offset(prevX, prevY))
                }

                drawWave(upHistory.toList(), semantic.uploadPlasma)
                drawWave(downHistory.toList(), semantic.downloadSun)
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "SOCKS5/HTTP 127.0.0.1:$localProxyPort",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = "$activeConnections ${strings.activeSockets}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedStatBlock(
    icon: ImageVector,
    label: String,
    speedText: String,
    totalText: String,
    tint: Color,
    alignEnd: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!alignEnd) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.14f)),
            ) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
            }
            Spacer(modifier = Modifier.width(10.dp))
        }
        Column(horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
            Text(
                text = speedText,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = totalText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (alignEnd) {
            Spacer(modifier = Modifier.width(10.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.14f)),
            ) {
                Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
            }
        }
    }
}

private fun normalizeSpeed(bytesPerSec: Long): Float {
    if (bytesPerSec <= 0L) return 0.06f
    return (ln(bytesPerSec.toDouble() + 1.0) / ln(2_000_000.0)).toFloat().coerceIn(0.10f, 0.95f)
}

data class NavDockItem(
    val route: Any,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

/**
 * Floating frosted pill navigation dock with spring-animated selection glow & safe navigation bar insets.
 */
@Composable
fun AnimatedFloatingNavBar(
    items: List<NavDockItem>,
    selectedIndex: Int,
    onSelect: (NavDockItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalHiddifyColors.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = if (semantic.isDark) Color(0xE80E1629) else Color(0xF5FFFFFF),
            border = BorderStroke(1.dp, semantic.glassBorder),
            shadowElevation = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                items.forEachIndexed { index, item ->
                    val isSelected = index == selectedIndex
                    val iconScale by animateFloatAsState(
                        targetValue = if (isSelected) 1.14f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium,
                        ),
                        label = "nav_scale_$index",
                    )
                    val bgColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = if (semantic.isDark) 0.20f else 0.14f)
                        } else {
                            Color.Transparent
                        },
                        animationSpec = tween(240),
                        label = "nav_bg_$index",
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        animationSpec = tween(220),
                        label = "nav_tint_$index",
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(20.dp))
                            .background(bgColor)
                            .clickable { onSelect(item) }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                            .testTag(item.testTag),
                    ) {
                        Icon(
                            imageVector = if (isSelected) item.selectedIcon else item.unselectedIcon,
                            contentDescription = item.label,
                            tint = contentColor,
                            modifier = Modifier
                                .size(22.dp)
                                .scale(iconScale),
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Instant multi-language selector sheet (English, Persian RTL, Arabic RTL, Turkish, Russian, Chinese, System).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagePickerBottomSheet(
    currentLanguage: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalAppStrings.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = strings.chooseLanguage,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppLanguage.entries.forEach { lang ->
                    val selected = lang == currentLanguage
                    GlassCard(
                        onClick = {
                            onSelect(lang)
                            onDismiss()
                        },
                        highlighted = selected,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lang_option_${lang.code}"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Text(text = lang.flag, style = MaterialTheme.typography.titleLarge)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = lang.nativeName,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
