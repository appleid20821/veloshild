package com.hiddify.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hiddify.app.R
import com.hiddify.app.model.PerAppProxyMode
import com.hiddify.app.model.Profile
import com.hiddify.app.model.ProxyNode
import com.hiddify.app.model.countryFlagEmoji
import com.hiddify.app.model.formatBytes
import com.hiddify.app.ui.components.AnimatedAuroraBackdrop
import com.hiddify.app.ui.components.EclipseConnectionButton
import com.hiddify.app.ui.components.GlassCard
import com.hiddify.app.ui.components.LiveSpeedWaveformCard
import com.hiddify.app.ui.i18n.LocalAppStrings
import com.hiddify.app.ui.theme.JetBrainsMono
import com.hiddify.app.ui.theme.LocalHiddifyColors
import com.hiddify.app.viewmodel.HiddifyUiState
import com.hiddify.app.vpn.UdpProbeResult
import java.util.concurrent.TimeUnit
import kotlin.math.ln

@Composable
fun HomeScreen(
    uiState: HiddifyUiState,
    onToggleConnection: () -> Unit,
    onHoldHint: () -> Unit,
    onOpenAddProfile: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenProxies: () -> Unit,
    onOpenLeakTest: () -> Unit,
    onOpenPerAppVpn: () -> Unit,
    onOpenQuickSettings: () -> Unit,
    onOpenLanguagePicker: () -> Unit,
    onTestDelay: () -> Unit,
    onTestUdp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    val semantic = LocalHiddifyColors.current

    val totalThroughput = uiState.stats.downlinkBytesPerSec + uiState.stats.uplinkBytesPerSec
    val trafficIntensity = if (totalThroughput <= 0L) 0.1f else {
        (ln(totalThroughput.toDouble() + 1.0) / ln(1_000_000.0)).toFloat().coerceIn(0.15f, 1f)
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Full-bleed live animated aurora & warp stream background
        AnimatedAuroraBackdrop(
            status = uiState.connectionStatus,
            trafficIntensity = trafficIntensity,
            reduceAnimations = uiState.settings.reduceAnimations,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // Custom VeloShield Top Header Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_hiddify_mark),
                    contentDescription = stringResource(R.string.cd_hiddify_logo),
                    modifier = Modifier.size(30.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = strings.brandName,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = strings.versionTag,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                // Quick Language Switcher Button
                GlassIconAction(
                    onClick = onOpenLanguagePicker,
                    testTag = "home_language_button",
                    contentDescription = strings.chooseLanguage,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Translate,
                        contentDescription = strings.chooseLanguage,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                GlassIconAction(
                    onClick = onOpenLeakTest,
                    testTag = "home_leak_test_button",
                    contentDescription = strings.leakTestAction,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Policy,
                        contentDescription = strings.leakTestAction,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                GlassIconAction(
                    onClick = onOpenAddProfile,
                    testTag = "profile_add_button",
                    contentDescription = strings.addProfileAction,
                    highlighted = true,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = strings.addProfileAction,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            // Main scrollable dashboard
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 600.dp)
                        .align(Alignment.TopCenter)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 72.dp),
                ) {
                    val activeProfile = uiState.activeProfile
                    if (activeProfile != null) {
                        ActiveProfileHeaderCard(
                            profile = activeProfile,
                            onClick = onOpenProfiles,
                        )
                    } else {
                        EmptyProfilePromptCard(onAddProfile = onOpenAddProfile)
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Kinetic Gyro-Core Animated Orb
                    EclipseConnectionButton(
                        status = uiState.connectionStatus,
                        stats = uiState.stats,
                        chainMode = uiState.settings.chainMode,
                        holdToStop = uiState.settings.killSwitch && uiState.settings.killSwitchHoldToStop,
                        reduceAnimations = uiState.settings.reduceAnimations,
                        onToggle = onToggleConnection,
                        onHoldHint = onHoldHint,
                    )

                    // Live Connected Telemetry + Bezier Waveform
                    AnimatedVisibility(
                        visible = uiState.connectionStatus.isConnected,
                        enter = fadeIn(tween(300)) + expandVertically(tween(340)),
                        exit = fadeOut(tween(200)) + shrinkVertically(tween(240)),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 14.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                DelayPill(
                                    node = uiState.resolvedActiveNode,
                                    isTesting = uiState.isTestingDelays,
                                    onClick = onTestDelay,
                                )
                                GameUdpStatusPill(
                                    result = uiState.udpProbeResult,
                                    onClick = onTestUdp,
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            LiveSpeedWaveformCard(
                                downSpeed = uiState.stats.downlinkBytesPerSec,
                                upSpeed = uiState.stats.uplinkBytesPerSec,
                                totalDown = uiState.stats.totalDownlinkBytes,
                                totalUp = uiState.stats.totalUplinkBytes,
                                localProxyPort = uiState.activeLocalProxyPort,
                                activeConnections = uiState.stats.activeConnections,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Active Server Card
                    val activeNode = uiState.resolvedActiveNode
                    if (activeProfile != null && activeNode != null) {
                        ActiveProxyCard(
                            node = activeNode,
                            selectedGroupLabel = when (uiState.selectedProxyTag) {
                                "lowest" -> strings.autoFastest
                                "balance" -> strings.autoBalance
                                else -> null
                            },
                            isConnected = uiState.connectionStatus.isConnected,
                            onClick = onOpenProxies,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    // Per-App Split Tunneling Card
                    PerAppVpnEntryCard(
                        mode = uiState.settings.perAppProxyMode,
                        selectedPackages = uiState.settings.perAppSelectedPackages,
                        installedApps = uiState.installedApps,
                        onClick = onOpenPerAppVpn,
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                }

                // Floating Quick Controls Trigger Pill
                Surface(
                    onClick = onOpenQuickSettings,
                    shape = RoundedCornerShape(999.dp),
                    color = if (semantic.isDark) Color(0xE614223B) else MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                        .testTag("quick_settings_pill"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = strings.quickControls,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassIconAction(
    onClick: () -> Unit,
    testTag: String,
    contentDescription: String,
    highlighted: Boolean = false,
    content: @Composable () -> Unit,
) {
    val semantic = LocalHiddifyColors.current
    Surface(
        shape = CircleShape,
        color = if (highlighted) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        } else {
            semantic.glassSurface
        },
        border = BorderStroke(
            1.dp,
            if (highlighted) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else semantic.glassBorder,
        ),
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(40.dp)
                .testTag(testTag),
        ) {
            content()
        }
    }
}

@Composable
private fun ActiveProfileHeaderCard(
    profile: Profile,
    onClick: () -> Unit,
) {
    val strings = LocalAppStrings.current
    GlassCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_active_profile_card"),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.secondary,
                                )
                            )
                        ),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val nodeCount = profile.proxies.count { !it.isGroup }
                    Text(
                        text = "${if (profile.isRemote) strings.subscriptionLabel else strings.localProfileLabel} · $nodeCount ${strings.serversCount}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = strings.profilesTitle,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            profile.subscriptionInfo?.let { sub ->
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { sub.usageRatio },
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "${formatBytes(sub.consumedBytes)} / ${formatBytes(sub.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    sub.expireEpochMillis?.let { exp ->
                        val days = TimeUnit.MILLISECONDS.toDays(exp - System.currentTimeMillis())
                        Text(
                            text = if (days <= 0) strings.expired else "$days ${strings.daysLeft}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (days <= 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyProfilePromptCard(onAddProfile: () -> Unit) {
    val strings = LocalAppStrings.current
    GlassCard(
        highlighted = true,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.noProfileTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = strings.noProfileSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            FilledTonalButton(
                onClick = onAddProfile,
                modifier = Modifier.testTag("empty_add_profile_cta"),
            ) {
                Text(strings.addAction)
            }
        }
    }
}

@Composable
private fun DelayPill(
    node: ProxyNode?,
    isTesting: Boolean,
    onClick: () -> Unit,
) {
    val semantic = LocalHiddifyColors.current
    val strings = LocalAppStrings.current
    val delayText = when {
        isTesting -> strings.testingPing
        node == null -> strings.noProxy
        node.isResponding -> "${node.delayMs} ms"
        node.isTimeout -> strings.timeout
        else -> strings.tapToTestPing
    }
    val tint = when {
        isTesting || node == null || node.delayMs == 0 -> MaterialTheme.colorScheme.primary
        node.isTimeout -> semantic.delayPoor
        node.delayMs < 200 -> semantic.delayGood
        node.delayMs < 500 -> semantic.delayFair
        else -> semantic.delayPoor
    }

    val spinAngle = if (isTesting) {
        val t = rememberInfiniteTransition(label = "ping_spin")
        val a by t.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
            label = "spin",
        )
        a
    } else 0f

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
        modifier = Modifier.testTag("home_delay_pill"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
        ) {
            Icon(
                imageVector = if (isTesting) Icons.Rounded.Sync else Icons.Rounded.Speed,
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(spinAngle),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = delayText,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                color = tint,
            )
        }
    }
}

@Composable
private fun GameUdpStatusPill(
    result: UdpProbeResult,
    onClick: () -> Unit,
) {
    val semantic = LocalHiddifyColors.current
    val strings = LocalAppStrings.current
    val isTesting = result is UdpProbeResult.Testing
    val (label, tint, icon) = when (result) {
        is UdpProbeResult.Testing -> Triple(strings.testingUdp, MaterialTheme.colorScheme.primary, Icons.Rounded.Sync)
        is UdpProbeResult.Supported -> Triple(
            "${strings.gameUdpReady} · ${result.rttMs} ms",
            semantic.delayGood,
            Icons.Rounded.SportsEsports,
        )
        is UdpProbeResult.DnsOnly, is UdpProbeResult.Blocked -> Triple(
            strings.udpDirectTcpProxy,
            semantic.delayFair,
            Icons.Rounded.SportsEsports,
        )
        is UdpProbeResult.Idle -> Triple(strings.testGameUdp, MaterialTheme.colorScheme.primary, Icons.Rounded.SportsEsports)
    }

    val spinAngle = if (isTesting) {
        val t = rememberInfiniteTransition(label = "udp_spin")
        val a by t.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
            label = "spin",
        )
        a
    } else 0f

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
        modifier = Modifier.testTag("home_udp_status_pill"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(spinAngle),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ActiveProxyCard(
    node: ProxyNode,
    selectedGroupLabel: String?,
    isConnected: Boolean,
    onClick: () -> Unit,
) {
    val semantic = LocalHiddifyColors.current
    val strings = LocalAppStrings.current

    val pulseAlpha = if (isConnected) {
        val t = rememberInfiniteTransition(label = "live_dot")
        val a by t.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
            label = "dot_alpha",
        )
        a
    } else 0f

    GlassCard(
        onClick = onClick,
        highlighted = isConnected,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_active_proxy_card"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            ) {
                if (node.countryCode.isNotBlank()) {
                    Text(text = countryFlagEmoji(node.countryCode), style = MaterialTheme.typography.headlineSmall)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Public,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isConnected) {
                        Canvas(modifier = Modifier.size(8.dp)) {
                            drawCircle(color = semantic.connectedButton.copy(alpha = pulseAlpha))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (node.isInsecure) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = strings.insecureBadge,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            text = node.protocol,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    if (selectedGroupLabel != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = selectedGroupLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (node.serverHost.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = node.serverHost,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (isConnected && node.isResponding) {
                Text(
                    text = "${node.delayMs}ms",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                    color = if (node.delayMs < 250) semantic.delayGood else semantic.delayFair,
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = strings.serversTitle,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PerAppVpnEntryCard(
    mode: PerAppProxyMode,
    selectedPackages: List<String>,
    installedApps: List<com.hiddify.app.model.InstalledAppInfo>,
    onClick: () -> Unit,
) {
    val strings = LocalAppStrings.current
    val selectedSet = selectedPackages.toSet()
    val matchedLabels = installedApps
        .filter { it.packageName in selectedSet }
        .map { it.label }

    val subtitle = when (mode) {
        PerAppProxyMode.OFF -> strings.perAppWholeSystem
        PerAppProxyMode.INCLUDE -> {
            if (matchedLabels.isEmpty()) {
                strings.perAppSelectedEmpty
            } else {
                val preview = matchedLabels.take(3).joinToString(", ")
                val extra = (matchedLabels.size - 3).coerceAtLeast(0)
                if (extra > 0) "$preview +$extra" else preview
            }
        }
        PerAppProxyMode.EXCLUDE -> {
            if (matchedLabels.isEmpty()) {
                strings.perAppBypassEmpty
            } else {
                "${strings.perAppBypassCount} ${matchedLabels.size}"
            }
        }
    }

    GlassCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_per_app_vpn_card"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Apps,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = strings.perAppTitle,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            text = when (mode) {
                                PerAppProxyMode.INCLUDE -> "${matchedLabels.size} ${strings.perAppAppsBadge}"
                                PerAppProxyMode.EXCLUDE -> "${strings.perAppBypassBadge} ${matchedLabels.size}"
                                PerAppProxyMode.OFF -> strings.perAppAllBadge
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = strings.perAppTitle,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
