package com.hiddify.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.hiddify.app.ui.components.AddProfileBottomSheet
import com.hiddify.app.ui.components.AnimatedFloatingNavBar
import com.hiddify.app.ui.components.LanguagePickerBottomSheet
import com.hiddify.app.ui.components.NavDockItem
import com.hiddify.app.ui.components.QuickSettingsBottomSheet
import com.hiddify.app.ui.i18n.LocalAppStrings
import com.hiddify.app.ui.screens.AboutScreen
import com.hiddify.app.ui.screens.HomeScreen
import com.hiddify.app.ui.screens.LeakTestScreen
import com.hiddify.app.ui.screens.LogsScreen
import com.hiddify.app.ui.screens.PerAppVpnScreen
import com.hiddify.app.ui.screens.ProfilesScreen
import com.hiddify.app.ui.screens.ProxiesScreen
import com.hiddify.app.ui.screens.SettingsCategory
import com.hiddify.app.ui.screens.SettingsDetailScreen
import com.hiddify.app.ui.screens.SettingsScreen
import com.hiddify.app.ui.theme.HiddifyTheme
import com.hiddify.app.viewmodel.HiddifyViewModel
import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object ProfilesRoute

@Serializable
data object ProxiesRoute

@Serializable
data object SettingsRoute

@Serializable
data class SettingsDetailRoute(val categoryName: String)

@Serializable
data object LeakTestRoute

@Serializable
data object PerAppVpnRoute

@Serializable
data object LogsRoute

@Serializable
data object AboutRoute

@Composable
fun HiddifyApp(
    initialImportUri: String? = null,
    viewModel: HiddifyViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    var showLanguagePicker by remember { mutableStateOf(false) }

    LaunchedEffect(initialImportUri) {
        if (!initialImportUri.isNullOrBlank()) {
            viewModel.addProfileFromText(initialImportUri)
        }
    }

    LaunchedEffect(uiState.bannerMessage) {
        val msg = uiState.bannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearBanner()
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val showTopLevelChrome = currentDestination == null ||
        currentDestination.hasRoute<HomeRoute>() ||
        currentDestination.hasRoute<ProfilesRoute>() ||
        currentDestination.hasRoute<ProxiesRoute>() ||
        currentDestination.hasRoute<SettingsRoute>()

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.startConnection()
        } else {
            viewModel.onVpnPermissionDenied()
        }
    }

    val onRequestToggleConnection: () -> Unit = {
        val consentIntent = viewModel.getRequiredVpnConsentIntent()
        if (consentIntent != null) {
            vpnPermissionLauncher.launch(consentIntent)
        } else {
            viewModel.toggleConnection()
        }
    }

    fun navigateTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    HiddifyTheme(
        themeMode = uiState.settings.themeMode,
        language = uiState.settings.language,
        dynamicColor = uiState.settings.dynamicColor,
    ) {
        val strings = LocalAppStrings.current
        val density = LocalDensity.current
        var useNavigationRail by remember { mutableStateOf(false) }

        val dockItems = remember(strings) {
            listOf(
                NavDockItem(
                    route = HomeRoute,
                    label = strings.navHome,
                    selectedIcon = Icons.Rounded.Bolt,
                    unselectedIcon = Icons.Outlined.Bolt,
                    testTag = "nav_home",
                ),
                NavDockItem(
                    route = ProfilesRoute,
                    label = strings.navProfiles,
                    selectedIcon = Icons.Rounded.Layers,
                    unselectedIcon = Icons.Outlined.Layers,
                    testTag = "nav_profiles",
                ),
                NavDockItem(
                    route = ProxiesRoute,
                    label = strings.navServers,
                    selectedIcon = Icons.Rounded.Public,
                    unselectedIcon = Icons.Outlined.Public,
                    testTag = "nav_proxies",
                ),
                NavDockItem(
                    route = SettingsRoute,
                    label = strings.navSettings,
                    selectedIcon = Icons.Rounded.Tune,
                    unselectedIcon = Icons.Outlined.Tune,
                    testTag = "nav_settings",
                ),
            )
        }

        val selectedDockIndex = dockItems.indexOfFirst { item ->
            currentDestination?.hasRoute(item.route::class) == true
        }.let { if (it < 0) 0 else it }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    val isExpanded = with(density) { size.width.toDp() >= 600.dp }
                    if (isExpanded != useNavigationRail) {
                        useNavigationRail = isExpanded
                    }
                },
        ) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (showTopLevelChrome && !useNavigationRail) {
                        AnimatedFloatingNavBar(
                            items = dockItems,
                            selectedIndex = selectedDockIndex,
                            onSelect = { item -> navigateTopLevel(item.route) },
                        )
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            top = if (showTopLevelChrome && currentDestination?.hasRoute<HomeRoute>() != false) 0.dp else 0.dp,
                            bottom = innerPadding.calculateBottomPadding(),
                        ),
                ) {
                    if (showTopLevelChrome && useNavigationRail) {
                        NavigationRail(containerColor = Color.Transparent) {
                            dockItems.forEachIndexed { idx, dest ->
                                val selected = idx == selectedDockIndex
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTopLevel(dest.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = dest.label,
                                        )
                                    },
                                    label = { Text(dest.label) },
                                    modifier = Modifier.testTag(dest.testTag),
                                )
                            }
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = HomeRoute,
                        enterTransition = { fadeIn(tween(240)) },
                        exitTransition = { fadeOut(tween(180)) },
                        popEnterTransition = {
                            fadeIn(tween(240)) + slideIntoContainer(
                                AnimatedContentTransitionScope.SlideDirection.End,
                                animationSpec = tween(260),
                                initialOffset = { it / 8 },
                            )
                        },
                        popExitTransition = { fadeOut(tween(180)) },
                        modifier = Modifier.weight(1f),
                    ) {
                        composable<HomeRoute> {
                            HomeScreen(
                                uiState = uiState,
                                onToggleConnection = onRequestToggleConnection,
                                onHoldHint = { viewModel.showBanner(strings.holdToDisconnectBanner) },
                                onOpenAddProfile = { viewModel.setAddProfileSheetVisible(true) },
                                onOpenProfiles = { navigateTopLevel(ProfilesRoute) },
                                onOpenProxies = { navigateTopLevel(ProxiesRoute) },
                                onOpenLeakTest = { navController.navigate(LeakTestRoute) },
                                onOpenPerAppVpn = { navController.navigate(PerAppVpnRoute) },
                                onOpenQuickSettings = { viewModel.setQuickSettingsSheetVisible(true) },
                                onOpenLanguagePicker = { showLanguagePicker = true },
                                onTestDelay = viewModel::testAllProxyDelays,
                                onTestUdp = viewModel::testGameUdp,
                            )
                        }

                        composable<ProfilesRoute> {
                            ProfilesScreen(
                                uiState = uiState,
                                onSelectProfile = viewModel::selectProfile,
                                onAddProfile = { viewModel.setAddProfileSheetVisible(true) },
                                onRefreshSubscriptions = viewModel::refreshRemoteProfiles,
                                onSortChange = viewModel::setProfileSortMode,
                                onTogglePin = viewModel::togglePinProfile,
                                onUpdateProfile = viewModel::updateProfileDetails,
                                onDeleteProfile = viewModel::deleteProfile,
                                onNotify = viewModel::showBanner,
                            )
                        }

                        composable<ProxiesRoute> {
                            ProxiesScreen(
                                uiState = uiState,
                                onSelectProxy = viewModel::selectProxy,
                                onTestAllDelays = viewModel::testAllProxyDelays,
                                onSortChange = viewModel::setProxySortMode,
                                onToggleSignalStyle = {
                                    viewModel.updateSettings { it.copy(signalStylePing = !it.signalStylePing) }
                                },
                            )
                        }

                        composable<SettingsRoute> {
                            SettingsScreen(
                                settings = uiState.settings,
                                onOpenCategory = { cat ->
                                    navController.navigate(SettingsDetailRoute(cat.name))
                                },
                                onOpenLanguagePicker = { showLanguagePicker = true },
                                onOpenPerAppVpn = { navController.navigate(PerAppVpnRoute) },
                                onOpenLogs = { navController.navigate(LogsRoute) },
                                onOpenAbout = { navController.navigate(AboutRoute) },
                                onExportJson = viewModel::exportSettingsJson,
                                onImportJson = viewModel::importSettingsJson,
                                onResetSettings = viewModel::resetSettings,
                                onNotify = viewModel::showBanner,
                            )
                        }

                        composable<SettingsDetailRoute> { backStackEntry ->
                            val args = backStackEntry.toRoute<SettingsDetailRoute>()
                            val category = runCatching { SettingsCategory.valueOf(args.categoryName) }
                                .getOrDefault(SettingsCategory.GENERAL)
                            SettingsDetailScreen(
                                category = category,
                                settings = uiState.settings,
                                onUpdate = viewModel::updateSettings,
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable<LeakTestRoute> {
                            LeakTestScreen(
                                uiState = uiState,
                                onBack = { navController.popBackStack() },
                                onRunTest = viewModel::runLeakTest,
                                onToggleConnection = onRequestToggleConnection,
                            )
                        }

                        composable<PerAppVpnRoute> {
                            PerAppVpnScreen(
                                uiState = uiState,
                                installedAppsRepository = viewModel.installedAppsRepository,
                                onModeChange = viewModel::setPerAppProxyMode,
                                onToggleApp = viewModel::togglePerAppPackage,
                                onSelectRecommended = viewModel::selectRecommendedPerAppDefaults,
                                onSelectAll = viewModel::selectAllInstalledApps,
                                onClearAll = viewModel::clearPerAppSelection,
                                onRefreshApps = viewModel::refreshInstalledApps,
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable<LogsRoute> {
                            LogsScreen(
                                logs = uiState.logs,
                                paused = uiState.logsPaused,
                                onTogglePaused = viewModel::toggleLogsPaused,
                                onClear = viewModel::clearLogs,
                                onNotify = viewModel::showBanner,
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable<AboutRoute> {
                            AboutScreen(
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }
                }
            }

            if (uiState.showAddProfileSheet) {
                AddProfileBottomSheet(
                    isLoading = uiState.isAddingProfile,
                    onDismiss = { viewModel.setAddProfileSheetVisible(false) },
                    onImportClipboard = { text -> viewModel.addProfileFromText(text) },
                    onAddFreeWarp = viewModel::addFreeWarpProfile,
                    onAddFreePsiphon = viewModel::addFreePsiphonProfile,
                    onAddSubscriptionUrl = viewModel::addRemoteSubscription,
                    onBuildManualProxy = viewModel::addManualProxyNode,
                )
            }

            if (uiState.showQuickSettingsSheet) {
                QuickSettingsBottomSheet(
                    settings = uiState.settings,
                    onDismiss = { viewModel.setQuickSettingsSheetVisible(false) },
                    onOpenPerAppVpn = {
                        viewModel.setQuickSettingsSheetVisible(false)
                        navController.navigate(PerAppVpnRoute)
                    },
                    onServiceModeChange = { mode -> viewModel.updateSettings { it.copy(serviceMode = mode) } },
                    onLanSharingChange = { enabled -> viewModel.updateSettings { it.copy(lanSharing = enabled) } },
                    onChainModeChange = { mode -> viewModel.updateSettings { it.copy(chainMode = mode) } },
                    onKillSwitchChange = { enabled -> viewModel.updateSettings { it.copy(killSwitch = enabled) } },
                    onTlsFragmentChange = { enabled -> viewModel.updateSettings { it.copy(enableTlsFragment = enabled) } },
                )
            }

            if (showLanguagePicker) {
                LanguagePickerBottomSheet(
                    currentLanguage = uiState.settings.language,
                    onSelect = { chosen ->
                        viewModel.updateSettings { it.copy(language = chosen) }
                    },
                    onDismiss = { showLanguagePicker = false },
                )
            }
        }
    }
}
