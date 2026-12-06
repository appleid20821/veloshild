package com.hiddify.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Help
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hiddify.app.R
import com.hiddify.app.model.LeakTestReport
import com.hiddify.app.model.LeakVerdict
import com.hiddify.app.model.countryFlagEmoji
import com.hiddify.app.ui.components.GlassCard
import com.hiddify.app.ui.i18n.LocalAppStrings
import com.hiddify.app.ui.theme.JetBrainsMono
import com.hiddify.app.ui.theme.LocalHiddifyColors
import com.hiddify.app.viewmodel.HiddifyUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeakTestScreen(
    uiState: HiddifyUiState,
    onBack: () -> Unit,
    onRunTest: () -> Unit,
    onToggleConnection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    val report = uiState.leakReport
    val connected = uiState.connectionStatus.isConnected

    LaunchedEffect(connected) {
        onRunTest()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = { Text(strings.leakTestTitle, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("leak_test_back")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onRunTest,
                        enabled = !report.isRunning,
                        modifier = Modifier.testTag("leak_test_refresh"),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = strings.runAgainAction)
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                LeakHeroCard(
                    report = report,
                    connected = connected,
                    onRunAgain = onRunTest,
                    onConnect = onToggleConnection,
                )
            }

            item {
                IdentityRouteCard(report = report, connected = connected)
            }

            item {
                ExpandableCheckCard(
                    icon = Icons.Rounded.Dns,
                    title = strings.dnsLeakCheck,
                    verdict = report.dnsVerdict,
                    summary = report.dnsSummary,
                    details = buildString {
                        append("Checks whether domain lookups use your configured encrypted DNS resolver instead of your ISP.")
                        if (report.dnsServers.isNotEmpty()) {
                            append("\n\nConfigured resolvers:\n")
                            append(report.dnsServers.joinToString("\n") { "• $it" })
                        }
                    },
                )
            }

            item {
                ExpandableCheckCard(
                    icon = Icons.Rounded.Videocam,
                    title = strings.webRtcLeakCheck,
                    verdict = report.webRtcVerdict,
                    summary = report.webRtcSummary,
                    details = "WebRTC uses UDP STUN requests which can expose local addresses when running in proxy-only mode. VPN mode routes UDP cleanly inside the tunnel.",
                )
            }

            item {
                ExpandableCheckCard(
                    icon = Icons.Rounded.Lan,
                    title = strings.ipv4Ipv6Check,
                    verdict = report.ipv6Verdict,
                    summary = report.ipv6Summary,
                    details = "Verifies that IPv6 traffic does not bypass an IPv4-only proxy outbound.",
                )
            }
        }
    }
}

@Composable
private fun verdictColor(verdict: LeakVerdict): Color {
    val semantic = LocalHiddifyColors.current
    return when (verdict) {
        LeakVerdict.SAFE -> semantic.connectedButton
        LeakVerdict.LEAK -> MaterialTheme.colorScheme.error
        LeakVerdict.UNSURE -> semantic.degradedButton
        LeakVerdict.PENDING -> MaterialTheme.colorScheme.primary
        LeakVerdict.UNKNOWN -> MaterialTheme.colorScheme.outline
    }
}

@Composable
private fun LeakHeroCard(
    report: LeakTestReport,
    connected: Boolean,
    onRunAgain: () -> Unit,
    onConnect: () -> Unit,
) {
    val strings = LocalAppStrings.current
    val color = verdictColor(if (connected) report.overallVerdict else LeakVerdict.UNKNOWN)
    val (title, subtitle) = when {
        report.isRunning -> strings.checkingConnection to "${strings.stepProgress} ${report.completedSteps} / ${report.totalSteps}"
        !connected -> strings.notConnected to strings.notConnectedSub
        report.overallVerdict == LeakVerdict.SAFE -> strings.noLeaksDetected to strings.noLeaksSub
        report.overallVerdict == LeakVerdict.UNSURE -> strings.reviewRecommended to strings.reviewSub
        report.overallVerdict == LeakVerdict.LEAK -> strings.potentialLeak to strings.potentialLeakSub
        else -> strings.diagnosticsReady to strings.diagnosticsReadySub
    }

    val pulseProgress = if (report.isRunning) {
        val t = rememberInfiniteTransition(label = "leak_scan_pulse")
        val p by t.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart),
            label = "scan",
        )
        p
    } else 0f

    Card(
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(color.copy(alpha = 0.18f), color.copy(alpha = 0.04f)),
                    )
                )
                .padding(horizontal = 20.dp, vertical = 22.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(84.dp),
            ) {
                if (report.isRunning) {
                    Canvas(modifier = Modifier.size(84.dp)) {
                        val r = (24.dp.toPx() + pulseProgress * 18.dp.toPx())
                        drawCircle(
                            color = color.copy(alpha = (1f - pulseProgress) * 0.65f),
                            radius = r,
                            style = Stroke(width = 2.5.dp.toPx()),
                        )
                    }
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(color.copy(alpha = 0.18f)),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = color,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(16.dp))
            if (!connected) {
                Button(onClick = onConnect, modifier = Modifier.testTag("leak_connect_button")) {
                    Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.connectAction)
                }
            } else {
                FilledTonalButton(
                    onClick = onRunAgain,
                    enabled = !report.isRunning,
                    modifier = Modifier.testTag("leak_rerun_button"),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.runAgainAction)
                }
            }
        }
    }
}

@Composable
private fun IdentityRouteCard(
    report: LeakTestReport,
    connected: Boolean,
) {
    val strings = LocalAppStrings.current
    val color = verdictColor(if (connected) report.overallVerdict else LeakVerdict.UNKNOWN)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(strings.whatWebsitesSee, style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(14.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                RouteStop(icon = Icons.Rounded.Smartphone, label = strings.routeYou, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                    thickness = 2.dp,
                    color = color.copy(alpha = 0.45f),
                )
                RouteStop(icon = Icons.Rounded.Shield, label = strings.routeProxy, tint = color)
                HorizontalDivider(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                    thickness = 2.dp,
                    color = color.copy(alpha = 0.45f),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    ) {
                        if (report.exitCountryCode.isNotBlank()) {
                            Text(countryFlagEmoji(report.exitCountryCode), style = MaterialTheme.typography.titleLarge)
                        } else {
                            Icon(Icons.Rounded.Public, contentDescription = null)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(strings.routeSites, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = strings.publicIpLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = report.exitIp.ifBlank { strings.checkingLabel },
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono),
            )
            val details = listOf(report.exitOrg, report.exitAsn, report.exitCity, report.exitCountry)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            if (details.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RouteStop(icon: ImageVector, label: String, tint: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.14f)),
        ) {
            Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ExpandableCheckCard(
    icon: ImageVector,
    title: String,
    verdict: LeakVerdict,
    summary: String,
    details: String,
) {
    var expanded by remember(verdict) { mutableStateOf(verdict == LeakVerdict.LEAK || verdict == LeakVerdict.UNSURE) }
    val color = verdictColor(verdict)

    GlassCard(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = color.copy(alpha = 0.14f),
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (verdict == LeakVerdict.LEAK || verdict == LeakVerdict.UNSURE) {
                            color
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Icon(
                    imageVector = when (verdict) {
                        LeakVerdict.SAFE -> Icons.Rounded.CheckCircle
                        LeakVerdict.LEAK -> Icons.Rounded.Error
                        else -> Icons.Rounded.Help
                    },
                    contentDescription = verdict.name,
                    tint = color,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Text(
                    text = details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}
