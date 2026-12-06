package com.hiddify.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hiddify.app.R
import com.hiddify.app.data.InstalledAppsRepository
import com.hiddify.app.model.InstalledAppCategory
import com.hiddify.app.model.InstalledAppInfo
import com.hiddify.app.model.PerAppProxyMode
import com.hiddify.app.ui.components.GlassCard
import com.hiddify.app.ui.i18n.AppStrings
import com.hiddify.app.ui.i18n.LocalAppStrings
import com.hiddify.app.ui.theme.JetBrainsMono
import com.hiddify.app.viewmodel.HiddifyUiState

private enum class AppListFilter {
    ALL,
    SELECTED,
    SOCIAL,
    VIDEO,
    BROWSERS,
    GAMES,
    ;

    fun localizedLabel(strings: AppStrings): String = when (this) {
        ALL -> strings.filterAll
        SELECTED -> strings.filterSelected
        SOCIAL -> strings.filterSocial
        VIDEO -> strings.filterVideo
        BROWSERS -> strings.filterBrowsers
        GAMES -> strings.filterGames
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PerAppVpnScreen(
    uiState: HiddifyUiState,
    installedAppsRepository: InstalledAppsRepository,
    onModeChange: (PerAppProxyMode) -> Unit,
    onToggleApp: (String) -> Unit,
    onSelectRecommended: () -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    onRefreshApps: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(AppListFilter.ALL) }
    val context = LocalContext.current
    val selectedSet = remember(uiState.settings.perAppSelectedPackages) {
        uiState.settings.perAppSelectedPackages.toSet()
    }
    val iconCache = remember { mutableMapOf<String, ImageBitmap>() }

    val filteredApps = remember(uiState.installedApps, searchQuery, activeFilter, selectedSet) {
        val q = searchQuery.trim().lowercase()
        uiState.installedApps
            .filter { app ->
                val matchesFilter = when (activeFilter) {
                    AppListFilter.ALL -> true
                    AppListFilter.SELECTED -> app.packageName in selectedSet
                    AppListFilter.SOCIAL -> app.category == InstalledAppCategory.SOCIAL
                    AppListFilter.VIDEO -> app.category == InstalledAppCategory.VIDEO
                    AppListFilter.BROWSERS -> app.category == InstalledAppCategory.BROWSERS
                    AppListFilter.GAMES -> app.category == InstalledAppCategory.GAMES
                }
                val matchesQuery = q.isEmpty() ||
                    app.label.lowercase().contains(q) ||
                    app.packageName.lowercase().contains(q)
                matchesFilter && matchesQuery
            }
            .sortedWith(
                compareByDescending<InstalledAppInfo> { it.packageName in selectedSet }
                    .thenByDescending { it.isRecommendedDefault }
                    .thenBy { it.label.lowercase() }
            )
    }

    val selectedInstalledCount = remember(uiState.installedApps, selectedSet) {
        uiState.installedApps.count { it.packageName in selectedSet }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = {
                    Column {
                        Text(strings.perAppTitle, style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "$selectedInstalledCount / ${uiState.installedApps.size} ${strings.perAppCheckedSummary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("per_app_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onRefreshApps,
                        modifier = Modifier.testTag("per_app_refresh_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = strings.perAppTitle,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val modes = listOf(PerAppProxyMode.INCLUDE, PerAppProxyMode.EXCLUDE, PerAppProxyMode.OFF)
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                modes.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = uiState.settings.perAppProxyMode == mode,
                        onClick = { onModeChange(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                        modifier = Modifier.testTag("per_app_mode_${mode.name.lowercase()}"),
                    ) {
                        Text(
                            text = strings.perAppModeLabel(mode),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                AssistChip(
                    onClick = onSelectRecommended,
                    label = { Text(strings.recommendedApps) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier.testTag("per_app_recommended_button"),
                )
                AssistChip(
                    onClick = onSelectAll,
                    label = { Text(strings.selectAll) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.DoneAll,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier.testTag("per_app_select_all_button"),
                )
                AssistChip(
                    onClick = {
                        val port = uiState.activeLocalProxyPort
                        val tgIntent = Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("tg://socks?server=127.0.0.1&port=$port"),
                        )
                        runCatching { context.startActivity(tgIntent) }
                    },
                    label = { Text("Telegram SOCKS5 (:${uiState.activeLocalProxyPort})") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Send,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier.testTag("per_app_telegram_socks_button"),
                )
                AssistChip(
                    onClick = onClearAll,
                    label = { Text(strings.clear) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    modifier = Modifier.testTag("per_app_clear_button"),
                )
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(strings.searchAppsHint) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Rounded.Clear, contentDescription = strings.clear)
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("per_app_search_input"),
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                AppListFilter.entries.forEach { filter ->
                    val label = if (filter == AppListFilter.SELECTED) {
                        "${filter.localizedLabel(strings)} ($selectedInstalledCount)"
                    } else {
                        filter.localizedLabel(strings)
                    }
                    FilterChip(
                        selected = activeFilter == filter,
                        onClick = { activeFilter = filter },
                        label = { Text(label) },
                        modifier = Modifier.testTag("per_app_filter_${filter.name.lowercase()}"),
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            if (uiState.isLoadingApps) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = strings.scanningApps,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (filteredApps.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                ) {
                    Text(
                        text = strings.noMatchingApps,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                val checkboxesEnabled = uiState.settings.perAppProxyMode != PerAppProxyMode.OFF
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        items = filteredApps,
                        key = { it.packageName },
                    ) { app ->
                        val isChecked = app.packageName in selectedSet
                        InstalledAppRow(
                            app = app,
                            isChecked = isChecked,
                            enabled = checkboxesEnabled,
                            installedAppsRepository = installedAppsRepository,
                            iconCache = iconCache,
                            onToggle = { onToggleApp(app.packageName) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InstalledAppRow(
    app: InstalledAppInfo,
    isChecked: Boolean,
    enabled: Boolean,
    installedAppsRepository: InstalledAppsRepository,
    iconCache: MutableMap<String, ImageBitmap>,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalAppStrings.current
    val iconBitmap by produceState<ImageBitmap?>(
        initialValue = iconCache[app.packageName],
        key1 = app.packageName,
    ) {
        if (value == null) {
            val loaded = installedAppsRepository.loadAppIconBitmap(app.packageName)?.asImageBitmap()
            if (loaded != null) {
                iconCache[app.packageName] = loaded
                value = loaded
            }
        }
    }

    GlassCard(
        onClick = if (enabled) onToggle else null,
        highlighted = isChecked && enabled,
        modifier = modifier
            .fillMaxWidth()
            .testTag("per_app_row_${app.packageName}"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                val bmp = iconBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = app.label,
                        modifier = Modifier.size(34.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (app.isRecommendedDefault) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(11.dp),
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = strings.perAppCategoryLabel(app.category),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Checkbox(
                checked = isChecked,
                onCheckedChange = { onToggle() },
                enabled = enabled,
                modifier = Modifier.testTag("per_app_checkbox_${app.packageName}"),
            )
        }
    }
}
