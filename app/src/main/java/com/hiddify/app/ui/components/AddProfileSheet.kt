package com.hiddify.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hiddify.app.ui.i18n.LocalAppStrings
import kotlin.math.roundToInt

private enum class AddProfileTab {
    OPTIONS,
    MANUAL_SUBSCRIPTION,
    BUILD_PROXY,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddProfileBottomSheet(
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onImportClipboard: (String) -> Unit,
    onAddFreeWarp: () -> Unit,
    onAddFreePsiphon: () -> Unit,
    onAddSubscriptionUrl: (url: String, name: String?, disableAutoUpdate: Boolean, intervalHours: Int) -> Unit,
    onBuildManualProxy: (name: String, protocol: String, host: String, port: Int, credential: String, tls: Boolean) -> Unit,
) {
    val strings = LocalAppStrings.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    var activeTab by remember { mutableStateOf(AddProfileTab.OPTIONS) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
        ) {
            if (isLoading) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(strings.importingSub, style = MaterialTheme.typography.titleMedium)
                }
            } else {
                AnimatedContent(
                    targetState = activeTab,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                    label = "add_profile_tab",
                ) { tab ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        when (tab) {
                            AddProfileTab.OPTIONS -> AddOptionsContent(
                                onClipboard = {
                                    val text = clipboard.getText()?.text.orEmpty()
                                    onImportClipboard(text)
                                },
                                onManualSub = { activeTab = AddProfileTab.MANUAL_SUBSCRIPTION },
                                onBuildProxy = { activeTab = AddProfileTab.BUILD_PROXY },
                                onFreeWarp = onAddFreeWarp,
                                onFreePsiphon = onAddFreePsiphon,
                            )

                            AddProfileTab.MANUAL_SUBSCRIPTION -> ManualSubscriptionContent(
                                onBack = { activeTab = AddProfileTab.OPTIONS },
                                onOpenBuilder = { activeTab = AddProfileTab.BUILD_PROXY },
                                onSubmit = onAddSubscriptionUrl,
                            )

                            AddProfileTab.BUILD_PROXY -> ManualProxyBuilderContent(
                                onBack = { activeTab = AddProfileTab.OPTIONS },
                                onCreate = onBuildManualProxy,
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AddOptionsContent(
    onClipboard: () -> Unit,
    onManualSub: () -> Unit,
    onBuildProxy: () -> Unit,
    onFreeWarp: () -> Unit,
    onFreePsiphon: () -> Unit,
) {
    val strings = LocalAppStrings.current
    Text(
        text = strings.addProfileAction,
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.padding(bottom = 14.dp),
    )

    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        QuickActionTile(
            icon = Icons.Rounded.ContentPaste,
            label = strings.clipboardTile,
            onClick = onClipboard,
            modifier = Modifier
                .weight(1f)
                .testTag("add_from_clipboard_button"),
        )
        QuickActionTile(
            icon = Icons.Rounded.AddLink,
            label = strings.subUrlTile,
            onClick = onManualSub,
            modifier = Modifier
                .weight(1f)
                .testTag("add_manual_sub_button"),
        )
        QuickActionTile(
            icon = Icons.Rounded.Build,
            label = strings.manualTile,
            onClick = onBuildProxy,
            modifier = Modifier
                .weight(1f)
                .testTag("add_manual_proxy_button"),
        )
    }

    Spacer(modifier = Modifier.height(18.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    Spacer(modifier = Modifier.height(14.dp))

    Text(
        text = strings.freeBuiltInTitle,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
    Text(
        text = strings.freeBuiltInSub,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
    )

    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        FilledTonalButton(
            onClick = onFreeWarp,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .weight(1f)
                .height(54.dp)
                .testTag("add_free_warp_button"),
        ) {
            Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Free WARP")
        }

        FilledTonalButton(
            onClick = onFreePsiphon,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .weight(1f)
                .height(54.dp)
                .testTag("add_free_psiphon_button"),
        ) {
            Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Free Psiphon")
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassCard(
        onClick = onClick,
        modifier = modifier.height(94.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ManualSubscriptionContent(
    onBack: () -> Unit,
    onOpenBuilder: () -> Unit,
    onSubmit: (url: String, name: String?, disableAutoUpdate: Boolean, intervalHours: Int) -> Unit,
) {
    val strings = LocalAppStrings.current
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var disableAutoUpdate by remember { mutableStateOf(false) }
    var intervalHours by remember { mutableFloatStateOf(0f) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = strings.addSubscriptionTitle,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onBack) {
            Icon(Icons.Rounded.Close, contentDescription = strings.backLabel)
        }
    }

    GlassCard(
        onClick = onOpenBuilder,
        highlighted = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(14.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Tune,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.buildManualBanner,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = strings.buildManualSub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(8.dp))

    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text(strings.profileNameOptional) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subscription_name_input"),
    )

    Spacer(modifier = Modifier.height(10.dp))

    OutlinedTextField(
        value = url,
        onValueChange = { url = it },
        label = { Text(strings.subUrlLabel) },
        placeholder = { Text("https://example.com/sub/...") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subscription_url_input"),
    )

    Spacer(modifier = Modifier.height(12.dp))

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = strings.disableAutoUpdate,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = disableAutoUpdate,
            onCheckedChange = { disableAutoUpdate = it },
        )
    }

    if (!disableAutoUpdate) {
        val hours = intervalHours.roundToInt()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            Text(strings.updateInterval, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text(
                text = if (hours == 0) strings.autoLabel else "${hours}h",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = intervalHours,
            onValueChange = { intervalHours = it },
            valueRange = 0f..72f,
            steps = 71,
        )
    }

    Spacer(modifier = Modifier.height(12.dp))

    Button(
        onClick = { onSubmit(url, name.ifBlank { null }, disableAutoUpdate, intervalHours.roundToInt()) },
        enabled = url.isNotBlank(),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .testTag("submit_subscription_button"),
    ) {
        Text(strings.addSubscriptionTitle)
    }
}

@Composable
private fun ManualProxyBuilderContent(
    onBack: () -> Unit,
    onCreate: (name: String, protocol: String, host: String, port: Int, credential: String, tls: Boolean) -> Unit,
) {
    val strings = LocalAppStrings.current
    val protocols = listOf("VLESS", "TROJAN", "SHADOWSOCKS", "SOCKS5", "HTTP", "VMESS")
    var selectedProtocol by remember { mutableStateOf("VLESS") }
    var name by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var portText by remember { mutableStateOf("443") }
    var credential by remember { mutableStateOf("") }
    var enableTls by remember { mutableStateOf(true) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = strings.createProxyTitle,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onBack) {
            Icon(Icons.Rounded.Close, contentDescription = strings.backLabel)
        }
    }

    Text(
        text = strings.protocolLabel,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
    )

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        protocols.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { proto ->
                    FilterChip(
                        selected = selectedProtocol == proto,
                        onClick = {
                            selectedProtocol = proto
                            portText = when (proto) {
                                "SOCKS5" -> "1080"
                                "HTTP" -> "8080"
                                "SHADOWSOCKS" -> "8388"
                                else -> "443"
                            }
                            enableTls = proto in setOf("VLESS", "TROJAN")
                        },
                        label = { Text(proto, style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text(strings.remarksLabel) },
        placeholder = { Text("My Server") },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(modifier = Modifier.height(8.dp))

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = host,
            onValueChange = { host = it },
            label = { Text(strings.serverAddressLabel) },
            placeholder = { Text("server.example.com") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(2f),
        )
        OutlinedTextField(
            value = portText,
            onValueChange = { portText = it.filter(Char::isDigit).take(5) },
            label = { Text(strings.portLabel) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        )
    }

    Spacer(modifier = Modifier.height(8.dp))

    val credentialLabel = when (selectedProtocol) {
        "VLESS", "VMESS" -> "UUID"
        "TROJAN" -> "Password"
        "SHADOWSOCKS" -> "method:password (e.g. aes-256-gcm:pass)"
        "SOCKS5", "HTTP" -> "user:pass (optional)"
        else -> "UUID / Password"
    }

    OutlinedTextField(
        value = credential,
        onValueChange = { credential = it },
        label = { Text(credentialLabel) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    Spacer(modifier = Modifier.height(8.dp))

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(strings.enableTlsLabel, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = enableTls, onCheckedChange = { enableTls = it })
    }

    Spacer(modifier = Modifier.height(12.dp))

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = onBack,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
        ) {
            Text(strings.backLabel)
        }
        Button(
            onClick = {
                onCreate(
                    name,
                    selectedProtocol,
                    host,
                    portText.toIntOrNull() ?: 443,
                    credential,
                    enableTls,
                )
            },
            enabled = host.isNotBlank(),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .weight(1.5f)
                .height(48.dp)
                .testTag("create_manual_proxy_button"),
        ) {
            Text(strings.saveProfile, fontWeight = FontWeight.SemiBold)
        }
    }
}
