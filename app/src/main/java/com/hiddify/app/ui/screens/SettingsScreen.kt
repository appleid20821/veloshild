package com.hiddify.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Input
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hiddify.app.R
import com.hiddify.app.model.AppLanguage
import com.hiddify.app.model.AppSettings
import com.hiddify.app.model.AppThemeMode
import com.hiddify.app.model.AutoSelectMode
import com.hiddify.app.model.ChainMode
import com.hiddify.app.model.RegionPreset
import com.hiddify.app.model.ServiceMode
import com.hiddify.app.ui.components.GlassCard
import com.hiddify.app.ui.i18n.AppStrings
import com.hiddify.app.ui.i18n.LocalAppStrings

enum class SettingsCategory {
    GENERAL,
    CHAIN,
    KILL_SWITCH,
    AUTO_SELECT,
    ROUTING,
    DNS,
    INBOUND,
    TLS_TRICKS,
    ;

    fun localizedTitle(strings: AppStrings): String = when (this) {
        GENERAL -> strings.catGeneral
        CHAIN -> strings.catChain
        KILL_SWITCH -> strings.catKillSwitch
        AUTO_SELECT -> strings.catAutoSelect
        ROUTING -> strings.catRouting
        DNS -> strings.catDns
        INBOUND -> strings.catInbound
        TLS_TRICKS -> strings.catTlsTricks
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onOpenCategory: (SettingsCategory) -> Unit,
    onOpenLanguagePicker: () -> Unit,
    onOpenPerAppVpn: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenAbout: () -> Unit,
    onExportJson: () -> String,
    onImportJson: (String) -> Unit,
    onResetSettings: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    var menuExpanded by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = { Text(strings.settingsTitle, style = MaterialTheme.typography.headlineSmall) },
                actions = {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("settings_more_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.cd_more_options),
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(strings.exportClipboard) },
                                onClick = {
                                    menuExpanded = false
                                    clipboard.setText(AnnotatedString(onExportJson()))
                                    onNotify(strings.settingsCopied)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(strings.importClipboard) },
                                onClick = {
                                    menuExpanded = false
                                    val text = clipboard.getText()?.text.orEmpty()
                                    if (text.isBlank()) onNotify(strings.clipboardEmpty)
                                    else onImportJson(text)
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(strings.resetAllOptions, color = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    menuExpanded = false
                                    onResetSettings()
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = innerPadding.calculateTopPadding() + 6.dp,
                bottom = innerPadding.calculateBottomPadding() + 92.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.Translate,
                    accent = MaterialTheme.colorScheme.primary,
                    title = strings.languageTitle,
                    subtitle = "${settings.language.flag} ${settings.language.nativeName}",
                    onClick = onOpenLanguagePicker,
                    testTag = "settings_language",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.Layers,
                    accent = MaterialTheme.colorScheme.primary,
                    title = strings.catGeneral,
                    subtitle = "${strings.themeName(settings.themeMode)} · ${settings.region.label}",
                    onClick = { onOpenCategory(SettingsCategory.GENERAL) },
                    testTag = "settings_general",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.Apps,
                    accent = MaterialTheme.colorScheme.tertiary,
                    title = strings.perAppTitle,
                    subtitle = "${strings.perAppModeLabel(settings.perAppProxyMode)} · ${settings.perAppSelectedPackages.size} ${strings.selectedCount}",
                    onClick = onOpenPerAppVpn,
                    testTag = "settings_per_app_vpn",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.Hub,
                    accent = MaterialTheme.colorScheme.secondary,
                    title = strings.catChain,
                    subtitle = strings.chainLabel(settings.chainMode),
                    onClick = { onOpenCategory(SettingsCategory.CHAIN) },
                    testTag = "settings_chain",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.Lock,
                    accent = MaterialTheme.colorScheme.error,
                    title = strings.catKillSwitch,
                    subtitle = if (settings.killSwitch) strings.activeHoldLabel else strings.offLabel,
                    onClick = { onOpenCategory(SettingsCategory.KILL_SWITCH) },
                    testTag = "settings_kill_switch",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.AutoAwesome,
                    accent = MaterialTheme.colorScheme.primary,
                    title = strings.catAutoSelect,
                    subtitle = strings.autoSelectLabel(settings.autoSelectMode),
                    onClick = { onOpenCategory(SettingsCategory.AUTO_SELECT) },
                    testTag = "settings_auto_select",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.Route,
                    accent = MaterialTheme.colorScheme.secondary,
                    title = strings.catRouting,
                    subtitle = "${settings.region.label} · ${strings.bypassLanLabel} ${if (settings.bypassLan) strings.onLabel else strings.offLabel}",
                    onClick = { onOpenCategory(SettingsCategory.ROUTING) },
                    testTag = "settings_routing",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.Dns,
                    accent = MaterialTheme.colorScheme.primary,
                    title = strings.catDns,
                    subtitle = settings.remoteDns,
                    onClick = { onOpenCategory(SettingsCategory.DNS) },
                    testTag = "settings_dns",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.Input,
                    accent = MaterialTheme.colorScheme.tertiary,
                    title = strings.catInbound,
                    subtitle = "${settings.serviceMode.shortLabel} · ${strings.mixedPortLabel} ${settings.mixedPort}",
                    onClick = { onOpenCategory(SettingsCategory.INBOUND) },
                    testTag = "settings_inbound",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.ContentCut,
                    accent = MaterialTheme.colorScheme.secondary,
                    title = strings.catTlsTricks,
                    subtitle = if (settings.enableTlsFragment) {
                        "${strings.fragmentLabel} ${settings.tlsFragmentSize} bytes"
                    } else {
                        strings.offLabel
                    },
                    onClick = { onOpenCategory(SettingsCategory.TLS_TRICKS) },
                    testTag = "settings_tls_tricks",
                )
            }
            item {
                Spacer(modifier = Modifier.height(4.dp))
                SettingsGlassTile(
                    icon = Icons.Rounded.Description,
                    accent = MaterialTheme.colorScheme.primary,
                    title = strings.logsTitle,
                    subtitle = strings.logsSubtitle,
                    onClick = onOpenLogs,
                    testTag = "settings_logs",
                )
            }
            item {
                SettingsGlassTile(
                    icon = Icons.Rounded.Info,
                    accent = MaterialTheme.colorScheme.tertiary,
                    title = strings.aboutTitle,
                    subtitle = strings.aboutSubtitle,
                    onClick = onOpenAbout,
                    testTag = "settings_about",
                )
            }
        }
    }
}

@Composable
private fun SettingsGlassTile(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String,
) {
    GlassCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = 0.14f)),
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(21.dp))
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDetailScreen(
    category: SettingsCategory,
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = { Text(category.localizedTitle(strings), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_detail_back")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 32.dp,
            ),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                when (category) {
                    SettingsCategory.GENERAL -> GeneralSettingsContent(settings, onUpdate)
                    SettingsCategory.CHAIN -> ChainSettingsContent(settings, onUpdate)
                    SettingsCategory.KILL_SWITCH -> KillSwitchSettingsContent(settings, onUpdate)
                    SettingsCategory.AUTO_SELECT -> AutoSelectSettingsContent(settings, onUpdate)
                    SettingsCategory.ROUTING -> RoutingSettingsContent(settings, onUpdate)
                    SettingsCategory.DNS -> DnsSettingsContent(settings, onUpdate)
                    SettingsCategory.INBOUND -> InboundSettingsContent(settings, onUpdate)
                    SettingsCategory.TLS_TRICKS -> TlsTricksSettingsContent(settings, onUpdate)
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun TransparentListItem(
    headline: String,
    supporting: String? = null,
    trailing: @Composable () -> Unit,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(headline) },
        supportingContent = supporting?.let { { Text(it) } },
        trailingContent = trailing,
        modifier = if (onClick != null) modifier.fillMaxWidth().clickable(onClick = onClick) else modifier.fillMaxWidth(),
    )
}

@Composable
private fun GeneralSettingsContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val strings = LocalAppStrings.current
    SectionHeader(strings.themeSection)
    AppThemeMode.entries.forEach { mode ->
        TransparentListItem(
            headline = strings.themeName(mode),
            trailing = {
                RadioButton(
                    selected = settings.themeMode == mode,
                    onClick = { onUpdate { it.copy(themeMode = mode) } },
                )
            },
            onClick = { onUpdate { it.copy(themeMode = mode) } },
            modifier = Modifier.testTag("theme_${mode.name.lowercase()}"),
        )
    }
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
    SectionHeader(strings.languageSection)
    AppLanguage.entries.forEach { lang ->
        TransparentListItem(
            headline = "${lang.flag}  ${lang.nativeName}",
            trailing = {
                RadioButton(
                    selected = settings.language == lang,
                    onClick = { onUpdate { it.copy(language = lang) } },
                )
            },
            onClick = { onUpdate { it.copy(language = lang) } },
            modifier = Modifier.testTag("settings_lang_${lang.code}"),
        )
    }
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
    TransparentListItem(
        headline = strings.dynamicColorsTitle,
        supporting = strings.dynamicColorsSub,
        trailing = {
            Switch(
                checked = settings.dynamicColor,
                onCheckedChange = { enabled -> onUpdate { it.copy(dynamicColor = enabled) } },
            )
        },
    )
    TransparentListItem(
        headline = strings.reduceAnimationsTitle,
        supporting = strings.reduceAnimationsSub,
        trailing = {
            Switch(
                checked = settings.reduceAnimations,
                onCheckedChange = { enabled -> onUpdate { it.copy(reduceAnimations = enabled) } },
            )
        },
    )
}

@Composable
private fun ChainSettingsContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val strings = LocalAppStrings.current
    SectionHeader(strings.chainModeSection)
    ChainMode.entries.forEach { mode ->
        TransparentListItem(
            headline = strings.chainLabel(mode),
            supporting = mode.subtitle,
            trailing = {
                RadioButton(
                    selected = settings.chainMode == mode,
                    onClick = { onUpdate { it.copy(chainMode = mode) } },
                )
            },
            onClick = { onUpdate { it.copy(chainMode = mode) } },
        )
    }
}

@Composable
private fun KillSwitchSettingsContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val strings = LocalAppStrings.current
    TransparentListItem(
        headline = strings.enableKillSwitchTitle,
        supporting = strings.enableKillSwitchSub,
        trailing = {
            Switch(
                checked = settings.killSwitch,
                onCheckedChange = { enabled -> onUpdate { it.copy(killSwitch = enabled) } },
            )
        },
    )
    TransparentListItem(
        headline = strings.requireHoldTitle,
        supporting = strings.requireHoldSub,
        trailing = {
            Switch(
                checked = settings.killSwitchHoldToStop,
                onCheckedChange = { enabled -> onUpdate { it.copy(killSwitchHoldToStop = enabled) } },
            )
        },
    )
}

@Composable
private fun AutoSelectSettingsContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val strings = LocalAppStrings.current
    SectionHeader(strings.autoSelectSection)
    AutoSelectMode.entries.forEach { mode ->
        TransparentListItem(
            headline = mode.label,
            supporting = mode.description,
            trailing = {
                RadioButton(
                    selected = settings.autoSelectMode == mode,
                    onClick = { onUpdate { it.copy(autoSelectMode = mode) } },
                )
            },
            onClick = { onUpdate { it.copy(autoSelectMode = mode) } },
        )
    }
}

@Composable
private fun RoutingSettingsContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val strings = LocalAppStrings.current
    SectionHeader(strings.regionSection)
    RegionPreset.entries.forEach { preset ->
        TransparentListItem(
            headline = preset.label,
            trailing = {
                RadioButton(
                    selected = settings.region == preset,
                    onClick = { onUpdate { it.copy(region = preset) } },
                )
            },
            onClick = { onUpdate { it.copy(region = preset) } },
        )
    }
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
    TransparentListItem(
        headline = strings.bypassLanTitle,
        supporting = strings.bypassLanSub,
        trailing = {
            Switch(
                checked = settings.bypassLan,
                onCheckedChange = { enabled -> onUpdate { it.copy(bypassLan = enabled) } },
            )
        },
    )
    TransparentListItem(
        headline = strings.blockAdsTitle,
        supporting = strings.blockAdsSub,
        trailing = {
            Switch(
                checked = settings.blockAds,
                onCheckedChange = { enabled -> onUpdate { it.copy(blockAds = enabled) } },
            )
        },
    )
}

@Composable
private fun DnsSettingsContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val strings = LocalAppStrings.current
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        OutlinedTextField(
            value = settings.remoteDns,
            onValueChange = { value -> onUpdate { it.copy(remoteDns = value) } },
            label = { Text(strings.remoteDnsLabel) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = settings.directDns,
            onValueChange = { value -> onUpdate { it.copy(directDns = value) } },
            label = { Text(strings.directDnsLabel) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    TransparentListItem(
        headline = strings.enableDnsRoutingTitle,
        supporting = strings.enableDnsRoutingSub,
        trailing = {
            Switch(
                checked = settings.enableDnsRouting,
                onCheckedChange = { enabled -> onUpdate { it.copy(enableDnsRouting = enabled) } },
            )
        },
    )
    TransparentListItem(
        headline = strings.enableFakeDnsTitle,
        supporting = strings.enableFakeDnsSub,
        trailing = {
            Switch(
                checked = settings.enableFakeDns,
                onCheckedChange = { enabled -> onUpdate { it.copy(enableFakeDns = enabled) } },
            )
        },
    )
}

@Composable
private fun InboundSettingsContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val strings = LocalAppStrings.current
    SectionHeader(strings.serviceModeSection)
    ServiceMode.entries.forEach { mode ->
        TransparentListItem(
            headline = mode.shortLabel,
            supporting = mode.description,
            trailing = {
                RadioButton(
                    selected = settings.serviceMode == mode,
                    onClick = { onUpdate { it.copy(serviceMode = mode) } },
                )
            },
            onClick = { onUpdate { it.copy(serviceMode = mode) } },
        )
    }
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
    ) {
        OutlinedTextField(
            value = settings.mixedPort.toString(),
            onValueChange = { raw ->
                raw.filter(Char::isDigit).toIntOrNull()?.let { port ->
                    onUpdate { it.copy(mixedPort = port.coerceIn(1024, 65535)) }
                }
            },
            label = { Text(strings.mixedPortLabel) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            value = settings.mtu.toString(),
            onValueChange = { raw ->
                raw.filter(Char::isDigit).toIntOrNull()?.let { mtu ->
                    onUpdate { it.copy(mtu = mtu.coerceIn(1280, 16384)) }
                }
            },
            label = { Text(strings.tunMtuLabel) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        )
    }
    TransparentListItem(
        headline = strings.allowLanTitle,
        supporting = "${strings.allowLanSub}:${settings.mixedPort}",
        trailing = {
            Switch(
                checked = settings.lanSharing,
                onCheckedChange = { enabled -> onUpdate { it.copy(lanSharing = enabled) } },
            )
        },
    )
}

@Composable
private fun TlsTricksSettingsContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
) {
    val strings = LocalAppStrings.current
    TransparentListItem(
        headline = strings.enableTlsFragmentTitle,
        supporting = strings.enableTlsFragmentSub,
        trailing = {
            Switch(
                checked = settings.enableTlsFragment,
                onCheckedChange = { enabled -> onUpdate { it.copy(enableTlsFragment = enabled) } },
            )
        },
    )
    TransparentListItem(
        headline = strings.mixedSniTitle,
        supporting = strings.mixedSniSub,
        trailing = {
            Switch(
                checked = settings.enableTlsMixedSniCase,
                onCheckedChange = { enabled -> onUpdate { it.copy(enableTlsMixedSniCase = enabled) } },
            )
        },
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        OutlinedTextField(
            value = settings.tlsFragmentSize,
            onValueChange = { value -> onUpdate { it.copy(tlsFragmentSize = value) } },
            label = { Text(strings.fragmentSizeLabel) },
            placeholder = { Text("10-30") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = settings.tlsFragmentSleep,
            onValueChange = { value -> onUpdate { it.copy(tlsFragmentSleep = value) } },
            label = { Text(strings.fragmentSleepLabel) },
            placeholder = { Text("2-8") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
}
