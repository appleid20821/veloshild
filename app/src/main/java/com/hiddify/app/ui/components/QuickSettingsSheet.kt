package com.hiddify.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.hiddify.app.model.AppSettings
import com.hiddify.app.model.ChainMode
import com.hiddify.app.model.ServiceMode
import com.hiddify.app.ui.i18n.LocalAppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickSettingsBottomSheet(
    settings: AppSettings,
    onDismiss: () -> Unit,
    onOpenPerAppVpn: () -> Unit,
    onServiceModeChange: (ServiceMode) -> Unit,
    onLanSharingChange: (Boolean) -> Unit,
    onChainModeChange: (ChainMode) -> Unit,
    onKillSwitchChange: (Boolean) -> Unit,
    onTlsFragmentChange: (Boolean) -> Unit,
) {
    val strings = LocalAppStrings.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val modes = listOf(ServiceMode.VPN, ServiceMode.PROXY, ServiceMode.SYSTEM_PROXY)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = strings.quickControls,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
            )

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                modes.forEachIndexed { index, mode ->
                    val enabled = !settings.killSwitch || mode == ServiceMode.VPN
                    SegmentedButton(
                        selected = settings.serviceMode == mode,
                        onClick = { if (enabled) onServiceModeChange(mode) },
                        enabled = enabled,
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                        modifier = Modifier.testTag("service_mode_${mode.name.lowercase()}"),
                    ) {
                        Text(mode.shortLabel, maxLines = 1)
                    }
                }
            }

            if (settings.killSwitch) {
                Text(
                    text = strings.vpnLockedHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text(strings.perAppTitle) },
                supportingContent = {
                    Text("${strings.perAppModeLabel(settings.perAppProxyMode)} · ${settings.perAppSelectedPackages.size} ${strings.selectedCount}")
                },
                leadingContent = { Icon(Icons.Rounded.Apps, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary) },
                trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null) },
                modifier = Modifier
                    .clickable(onClick = onOpenPerAppVpn)
                    .testTag("quick_per_app_vpn_row"),
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text(strings.shareOnLanTitle) },
                supportingContent = { Text("${strings.shareOnLanSub} ${settings.mixedPort}") },
                leadingContent = { Icon(Icons.Rounded.WifiTethering, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                trailingContent = {
                    Switch(
                        checked = settings.lanSharing,
                        onCheckedChange = onLanSharingChange,
                        modifier = Modifier.testTag("quick_lan_switch"),
                    )
                },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text(strings.extraSecTitle) },
                supportingContent = { Text(strings.extraSecSub) },
                leadingContent = { Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.secondary) },
                trailingContent = {
                    Switch(
                        checked = settings.chainMode.isExtraSecurity,
                        onCheckedChange = { enabled ->
                            onChainModeChange(if (enabled) ChainMode.EXTRA_SECURITY_WARP else ChainMode.OFF)
                        },
                        modifier = Modifier.testTag("quick_extra_security_switch"),
                    )
                },
            )

            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text(strings.unblockerTitle) },
                supportingContent = { Text(strings.unblockerSub) },
                leadingContent = { Icon(Icons.Rounded.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                trailingContent = {
                    Switch(
                        checked = settings.chainMode.isUnblocker,
                        onCheckedChange = { enabled ->
                            onChainModeChange(if (enabled) ChainMode.UNBLOCKER_PSIPHON else ChainMode.OFF)
                        },
                        modifier = Modifier.testTag("quick_unblocker_switch"),
                    )
                },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text(strings.tlsFragTitle) },
                supportingContent = { Text("ClientHello (${settings.tlsFragmentSize} bytes)") },
                trailingContent = {
                    Switch(
                        checked = settings.enableTlsFragment,
                        onCheckedChange = onTlsFragmentChange,
                        modifier = Modifier.testTag("quick_fragment_switch"),
                    )
                },
            )

            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text(strings.catKillSwitch) },
                supportingContent = { Text(strings.killSwitchQuickSub) },
                leadingContent = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                trailingContent = {
                    Switch(
                        checked = settings.killSwitch,
                        onCheckedChange = onKillSwitchChange,
                        modifier = Modifier.testTag("quick_kill_switch"),
                    )
                },
            )
        }
    }
}
