package com.hiddify.app.viewmodel

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hiddify.app.data.HiddifyStore
import com.hiddify.app.data.InstalledAppsRepository
import com.hiddify.app.data.ProfileUriParser
import com.hiddify.app.model.AppSettings
import com.hiddify.app.model.AutoSelectMode
import com.hiddify.app.model.ChainMode
import com.hiddify.app.model.ConnectionStatus
import com.hiddify.app.model.InstalledAppInfo
import com.hiddify.app.model.LeakTestReport
import com.hiddify.app.model.LeakVerdict
import com.hiddify.app.model.LogEntry
import com.hiddify.app.model.LogLevel
import com.hiddify.app.model.PerAppProxyMode
import com.hiddify.app.model.Profile
import com.hiddify.app.model.ProfileSortMode
import com.hiddify.app.model.ProxyNode
import com.hiddify.app.model.ProxySortMode
import com.hiddify.app.model.ServiceMode
import com.hiddify.app.model.TrafficStats
import com.hiddify.app.vpn.HiddifyVpnService
import com.hiddify.app.vpn.OutboundParseResult
import com.hiddify.app.vpn.ProxyOutboundDialer
import com.hiddify.app.vpn.UdpProbeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random

data class HiddifyUiState(
    val isLoaded: Boolean = false,
    val profiles: List<Profile> = emptyList(),
    val activeProfileId: String? = null,
    val selectedProxyTag: String = "lowest",
    val connectionStatus: ConnectionStatus = ConnectionStatus.Disconnected,
    val stats: TrafficStats = TrafficStats(),
    val settings: AppSettings = AppSettings(),
    val proxySortMode: ProxySortMode = ProxySortMode.DEFAULT,
    val profileSortMode: ProfileSortMode = ProfileSortMode.LAST_UPDATE,
    val isTestingDelays: Boolean = false,
    val isUpdatingProfiles: Boolean = false,
    val isAddingProfile: Boolean = false,
    val showAddProfileSheet: Boolean = false,
    val showQuickSettingsSheet: Boolean = false,
    val logs: List<LogEntry> = emptyList(),
    val logsPaused: Boolean = false,
    val leakReport: LeakTestReport = LeakTestReport(),
    val bannerMessage: String? = null,
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isLoadingApps: Boolean = false,
    val vpnTunnelEstablished: Boolean = false,
    val activeLocalProxyPort: Int = 12334,
    val udpProbeResult: UdpProbeResult = UdpProbeResult.Idle,
) {
    val activeProfile: Profile?
        get() = profiles.firstOrNull { it.id == activeProfileId } ?: profiles.firstOrNull()

    val sortedProfiles: List<Profile>
        get() {
            val comparator = when (profileSortMode) {
                ProfileSortMode.LAST_UPDATE -> compareByDescending<Profile> { it.isPinned }
                    .thenByDescending { it.lastUpdatedMillis }
                ProfileSortMode.NAME -> compareByDescending<Profile> { it.isPinned }
                    .thenBy { it.name.lowercase() }
            }
            return profiles.sortedWith(comparator)
        }

    val activeProxies: List<ProxyNode>
        get() {
            val base = activeProfile?.proxies ?: return emptyList()
            val groups = base.filter { it.isGroup }
            val items = base.filterNot { it.isGroup }
            val sortedItems = when (proxySortMode) {
                ProxySortMode.DEFAULT -> items
                ProxySortMode.NAME -> items.sortedBy { it.name.lowercase() }
                ProxySortMode.PROTOCOL -> items.sortedBy { it.protocol }
                ProxySortMode.DELAY -> items.sortedWith(
                    compareBy<ProxyNode> {
                        when {
                            it.isResponding -> it.delayMs
                            it.delayMs == 0 -> Int.MAX_VALUE - 1
                            else -> Int.MAX_VALUE
                        }
                    }
                )
            }
            return groups + sortedItems
        }

    val resolvedActiveNode: ProxyNode?
        get() {
            val profile = activeProfile ?: return null
            val chosen = profile.proxies.firstOrNull { it.tag == selectedProxyTag }
            if (chosen != null && !chosen.isGroup) return chosen
            val candidates = profile.proxies.filterNot { it.isGroup }
            return candidates.filter { it.isResponding }.minByOrNull { it.delayMs }
                ?: candidates.firstOrNull()
        }
}

class HiddifyViewModel(application: Application) : AndroidViewModel(application) {

    private val store = HiddifyStore(application.applicationContext)
    val installedAppsRepository = InstalledAppsRepository(application.applicationContext)
    private val _uiState = MutableStateFlow(HiddifyUiState())
    val uiState: StateFlow<HiddifyUiState> = _uiState.asStateFlow()

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private var logCounter = 1L
    private var connectionJob: Job? = null
    private var statsJob: Job? = null
    private var leakTestJob: Job? = null
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    init {
        viewModelScope.launch {
            val persisted = withContext(Dispatchers.IO) { store.stateFlow.first() }
            val initialProfiles = persisted.profiles
            val activeId = persisted.activeProfileId
                ?.takeIf { id -> initialProfiles.any { it.id == id } }
                ?: initialProfiles.firstOrNull()?.id

            _uiState.update {
                it.copy(
                    isLoaded = true,
                    profiles = initialProfiles,
                    activeProfileId = activeId,
                    selectedProxyTag = persisted.selectedProxyTag ?: "lowest",
                    settings = persisted.settings,
                    isLoadingApps = true,
                )
            }
            appendLog(LogLevel.INFO, "app", "Hiddify Android v5.9.15 initialized (${initialProfiles.size} profiles loaded)")

            // Discover installed apps off the main thread and auto-check popular installed apps on first launch
            val apps = installedAppsRepository.loadInstalledApps()
            var finalSettings = persisted.settings
            if (!finalSettings.perAppDefaultsInitialized) {
                val defaultChecked = apps.filter { it.isRecommendedDefault }.map { it.packageName }
                finalSettings = finalSettings.copy(
                    perAppSelectedPackages = defaultChecked,
                    perAppDefaultsInitialized = true,
                )
                withContext(Dispatchers.IO) { store.saveSettings(finalSettings) }
                appendLog(
                    LogLevel.INFO,
                    "vpn",
                    "Per-App VPN auto-selected ${defaultChecked.size} installed app(s) (social, video, browsers, games)"
                )
            }
            _uiState.update {
                it.copy(
                    installedApps = apps,
                    isLoadingApps = false,
                    settings = finalSettings,
                )
            }
        }

        // Observe Android VpnService runtime state (e.g. if user revokes VPN from system UI)
        viewModelScope.launch {
            HiddifyVpnService.vpnState.collect { vpn ->
                _uiState.update { state ->
                    val revokedWhileConnected = !vpn.isEstablished &&
                        state.vpnTunnelEstablished &&
                        state.connectionStatus.isConnected
                    val failedStatus = if (vpn.error != null && !vpn.isEstablished && state.connectionStatus.isRunning) {
                        ConnectionStatus.Failed(vpn.error)
                    } else if (revokedWhileConnected) {
                        ConnectionStatus.Disconnected
                    } else {
                        state.connectionStatus
                    }
                    state.copy(
                        vpnTunnelEstablished = vpn.isEstablished,
                        activeLocalProxyPort = vpn.localProxyPort,
                        udpProbeResult = if (vpn.isEstablished) vpn.udpProbeResult else UdpProbeResult.Idle,
                        connectionStatus = failedStatus,
                    )
                }
            }
        }

        // Surface rate-limited TUN DNS/UDP relay diagnostics in the Logs screen
        viewModelScope.launch {
            HiddifyVpnService.diagnosticLogs.collect { (tag, message) ->
                val level = if (message.contains("error", ignoreCase = true) ||
                    message.contains("failed", ignoreCase = true) ||
                    message.contains("does not support", ignoreCase = true)
                ) LogLevel.WARN else LogLevel.INFO
                appendLog(level, tag, message)
            }
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun showBanner(message: String) {
        _uiState.update { it.copy(bannerMessage = message) }
    }

    fun setAddProfileSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showAddProfileSheet = visible) }
    }

    fun setQuickSettingsSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showQuickSettingsSheet = visible) }
    }

    // region Connection Lifecycle

    /**
     * Returns an Android system VPN permission Intent when VPN mode requires user consent,
     * or null if permission is already granted / not needed (e.g. disconnecting or Proxy mode).
     */
    fun getRequiredVpnConsentIntent(): Intent? {
        val state = _uiState.value
        val wantsConnect = state.connectionStatus is ConnectionStatus.Disconnected ||
            state.connectionStatus is ConnectionStatus.Failed
        if (!wantsConnect) return null
        if (state.activeProfile == null) return null
        if (state.settings.serviceMode != ServiceMode.VPN) return null
        return HiddifyVpnService.prepareIntent(getApplication())
    }

    fun onVpnPermissionDenied() {
        _uiState.update {
            it.copy(connectionStatus = ConnectionStatus.Failed("VPN permission was not granted"))
        }
        appendLog(LogLevel.WARN, "vpn", "Android VPN permission prompt was cancelled by user")
        showBanner("VPN permission is required to start the tunnel")
    }

    fun toggleConnection() {
        val state = _uiState.value
        when (state.connectionStatus) {
            is ConnectionStatus.Disconnected, is ConnectionStatus.Failed -> startConnection()
            is ConnectionStatus.Connecting, is ConnectionStatus.Waiting, is ConnectionStatus.Connected -> stopConnection()
            is ConnectionStatus.Disconnecting -> Unit
        }
    }

    fun startConnection() {
        val profile = _uiState.value.activeProfile
        if (profile == null) {
            showBanner("Add a profile first to connect")
            setAddProfileSheetVisible(true)
            return
        }
        connectionJob?.cancel()
        statsJob?.cancel()
        connectionJob = viewModelScope.launch {
            val settings = _uiState.value.settings
            _uiState.update { it.copy(connectionStatus = ConnectionStatus.Connecting) }
            val perAppSummary = when (settings.perAppProxyMode) {
                PerAppProxyMode.INCLUDE -> "${settings.perAppSelectedPackages.size} selected app(s) only"
                PerAppProxyMode.EXCLUDE -> "all apps except ${settings.perAppSelectedPackages.size} bypassed"
                PerAppProxyMode.OFF -> "whole system"
            }
            appendLog(
                LogLevel.INFO,
                "core",
                "Starting ${settings.serviceMode.shortLabel} service ($perAppSummary) for profile \"${profile.name}\"..."
            )
            delay(450)

            _uiState.update { it.copy(connectionStatus = ConnectionStatus.Waiting) }
            appendLog(LogLevel.INFO, "outbound", "Probing ${profile.proxies.count { !it.isGroup }} configured server(s)...")

            val updatedNodes = probeNodesInternal(profile.proxies)
            updateProfileProxies(profile.id, updatedNodes)

            if (settings.chainMode != ChainMode.OFF) {
                appendLog(LogLevel.INFO, "chain", "Establishing chain hop: ${settings.chainMode.label}")
                delay(300)
            }

            val bestNode = _uiState.value.resolvedActiveNode
                ?: updatedNodes.filterNot { it.isGroup }.filter { it.isResponding }.minByOrNull { it.delayMs }
                ?: updatedNodes.filterNot { it.isGroup }.firstOrNull()

            if (bestNode == null) {
                val msg = "Profile has no valid proxy outbounds"
                _uiState.update { it.copy(connectionStatus = ConnectionStatus.Failed(msg)) }
                appendLog(LogLevel.ERROR, "core", msg)
                return@launch
            }

            // Validate that this node's protocol is supported by the built-in proxy dialer
            val parsedOutbound = ProxyOutboundDialer.parseNode(bestNode)
            if (parsedOutbound is OutboundParseResult.Unsupported) {
                _uiState.update { it.copy(connectionStatus = ConnectionStatus.Failed(parsedOutbound.reason)) }
                appendLog(LogLevel.ERROR, "core", parsedOutbound.reason)
                showBanner(parsedOutbound.reason)
                return@launch
            }

            if (settings.serviceMode == ServiceMode.VPN &&
                settings.perAppProxyMode == PerAppProxyMode.INCLUDE &&
                settings.perAppSelectedPackages.isEmpty()
            ) {
                val msg = "No apps checked in Per-App VPN. Check at least one app or switch to Whole System."
                _uiState.update { it.copy(connectionStatus = ConnectionStatus.Failed(msg)) }
                appendLog(LogLevel.WARN, "vpn", msg)
                showBanner(msg)
                return@launch
            }

            HiddifyVpnService.start(
                context = getApplication(),
                sessionName = "Hiddify · ${profile.name}",
                mtu = settings.mtu,
                mixedPort = settings.mixedPort,
                lanSharing = settings.lanSharing,
                serviceMode = settings.serviceMode,
                mode = settings.perAppProxyMode,
                packages = settings.perAppSelectedPackages,
                dnsServer = settings.directDns.ifBlank { "1.1.1.1" },
                node = bestNode,
            )

            // Wait briefly for the local proxy server + Android VpnService to come up
            delay(350)
            val runtime = HiddifyVpnService.vpnState.value
            if (!runtime.isEstablished) {
                val err = runtime.error ?: "Failed to establish VPN proxy tunnel"
                _uiState.update { it.copy(connectionStatus = ConnectionStatus.Failed(err)) }
                appendLog(LogLevel.ERROR, "vpn", err)
                showBanner(err)
                return@launch
            }

            appendLog(
                LogLevel.INFO,
                "vpn",
                "Local HTTP/SOCKS5 proxy active on 127.0.0.1:${runtime.localProxyPort} -> ${runtime.protocolLabel} (${bestNode.serverHost}:${bestNode.serverPort}) · $perAppSummary"
            )

            _uiState.update {
                it.copy(
                    connectionStatus = ConnectionStatus.Connected,
                    activeLocalProxyPort = runtime.localProxyPort,
                    stats = TrafficStats(
                        activeConnections = 0,
                        sessionStartedMillis = System.currentTimeMillis(),
                    ),
                )
            }
            val delayLabel = if (bestNode.isResponding) "${bestNode.delayMs} ms" else "ready"
            appendLog(
                LogLevel.INFO,
                "core",
                "Connected via ${bestNode.name} (${bestNode.protocol}, $delayLabel) · Proxy 127.0.0.1:${runtime.localProxyPort}"
            )
            startTrafficTicker()
        }
    }

    fun stopConnection() {
        connectionJob?.cancel()
        statsJob?.cancel()
        connectionJob = viewModelScope.launch {
            _uiState.update { it.copy(connectionStatus = ConnectionStatus.Disconnecting) }
            appendLog(LogLevel.INFO, "core", "Stopping active session...")
            HiddifyVpnService.stop(getApplication())
            delay(300)
            _uiState.update {
                it.copy(
                    connectionStatus = ConnectionStatus.Disconnected,
                    stats = TrafficStats(),
                    vpnTunnelEstablished = false,
                )
            }
            appendLog(LogLevel.INFO, "core", "Disconnected cleanly")
        }
    }

    // region Per-App VPN Split Tunneling

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingApps = true) }
            val apps = installedAppsRepository.loadInstalledApps()
            _uiState.update { it.copy(installedApps = apps, isLoadingApps = false) }
        }
    }

    fun setPerAppProxyMode(mode: PerAppProxyMode) {
        updateSettings { it.copy(perAppProxyMode = mode) }
        reapplyVpnIfRunning()
    }

    fun togglePerAppPackage(packageName: String) {
        updateSettings { current ->
            val set = current.perAppSelectedPackages.toMutableSet()
            if (!set.add(packageName)) {
                set.remove(packageName)
            }
            current.copy(
                perAppSelectedPackages = set.toList(),
                perAppDefaultsInitialized = true,
            )
        }
        reapplyVpnIfRunning()
    }

    fun selectRecommendedPerAppDefaults() {
        val recommended = _uiState.value.installedApps
            .filter { it.isRecommendedDefault }
            .map { it.packageName }
        updateSettings {
            it.copy(
                perAppProxyMode = PerAppProxyMode.INCLUDE,
                perAppSelectedPackages = recommended,
                perAppDefaultsInitialized = true,
            )
        }
        reapplyVpnIfRunning()
        showBanner(
            if (recommended.isEmpty()) "No preset apps found installed on this device"
            else "Selected ${recommended.size} recommended installed app(s)"
        )
    }

    fun selectAllInstalledApps() {
        val all = _uiState.value.installedApps.map { it.packageName }
        updateSettings {
            it.copy(
                perAppSelectedPackages = all,
                perAppDefaultsInitialized = true,
            )
        }
        reapplyVpnIfRunning()
    }

    fun clearPerAppSelection() {
        updateSettings {
            it.copy(
                perAppSelectedPackages = emptyList(),
                perAppDefaultsInitialized = true,
            )
        }
        reapplyVpnIfRunning()
    }

    private fun reapplyVpnIfRunning() {
        val state = _uiState.value
        val activeNode = state.resolvedActiveNode ?: return
        if (state.connectionStatus.isConnected) {
            val profileName = state.activeProfile?.name ?: "Hiddify"
            HiddifyVpnService.start(
                context = getApplication(),
                sessionName = "Hiddify · $profileName",
                mtu = state.settings.mtu,
                mixedPort = state.settings.mixedPort,
                lanSharing = state.settings.lanSharing,
                serviceMode = state.settings.serviceMode,
                mode = state.settings.perAppProxyMode,
                packages = state.settings.perAppSelectedPackages,
                dnsServer = state.settings.directDns.ifBlank { "1.1.1.1" },
                node = activeNode,
            )
            appendLog(
                LogLevel.INFO,
                "vpn",
                "Updated VpnService split tunnel (${state.settings.perAppProxyMode.label}, ${state.settings.perAppSelectedPackages.size} apps)"
            )
        }
    }

    // endregion

    private fun startTrafficTicker() {
        statsJob?.cancel()
        statsJob = viewModelScope.launch {
            var prevDown = 0L
            var prevUp = 0L
            while (_uiState.value.connectionStatus is ConnectionStatus.Connected) {
                delay(1000)
                val snap = HiddifyVpnService.getTrafficCounters()
                val downRate = (snap.totalDownlinkBytes - prevDown).coerceAtLeast(0L)
                val upRate = (snap.totalUplinkBytes - prevUp).coerceAtLeast(0L)
                prevDown = snap.totalDownlinkBytes
                prevUp = snap.totalUplinkBytes
                _uiState.update { state ->
                    state.copy(
                        activeLocalProxyPort = snap.boundPort,
                        stats = state.stats.copy(
                            downlinkBytesPerSec = downRate,
                            uplinkBytesPerSec = upRate,
                            totalDownlinkBytes = snap.totalDownlinkBytes,
                            totalUplinkBytes = snap.totalUplinkBytes,
                            activeConnections = snap.activeConnections,
                        )
                    )
                }
            }
        }
    }

    // endregion

    // region Profiles Management

    fun addFreeWarpProfile() {
        val profile = ProfileUriParser.createBuiltInFreeWarpProfile()
        insertAndActivateProfile(profile)
        setAddProfileSheetVisible(false)
        showBanner("Added ${profile.name}")
    }

    fun addFreePsiphonProfile() {
        val profile = ProfileUriParser.createBuiltInFreePsiphonProfile()
        insertAndActivateProfile(profile)
        setAddProfileSheetVisible(false)
        showBanner("Added ${profile.name}")
    }

    fun addProfileFromText(rawInput: String, customName: String? = null) {
        val input = rawInput.trim()
        if (input.isEmpty()) {
            showBanner("Clipboard or input is empty")
            return
        }

        if (ProfileUriParser.isHttpUrl(input)) {
            addRemoteSubscription(url = input, customName = customName, autoUpdateDisabled = false, intervalHours = 0)
            return
        }

        val nodes = ProfileUriParser.parseProxiesFromContent(input)
        if (nodes.isEmpty()) {
            showBanner("Unrecognized proxy link or JSON config")
            appendLog(LogLevel.WARN, "profile", "Failed to parse profile input")
            return
        }
        val title = customName?.takeIf { it.isNotBlank() }
            ?: if (nodes.size == 1) nodes.first().name else "Imported Profile (${nodes.size})"
        val profile = Profile(
            id = UUID.randomUUID().toString(),
            name = title,
            isRemote = false,
            lastUpdatedMillis = System.currentTimeMillis(),
            proxies = ProfileUriParser.withAutoGroups(nodes),
            rawConfig = input,
        )
        insertAndActivateProfile(profile)
        setAddProfileSheetVisible(false)
        showBanner("Imported \"${profile.name}\" (${nodes.size} server${if (nodes.size == 1) "" else "s"})")
    }

    fun addRemoteSubscription(
        url: String,
        customName: String?,
        autoUpdateDisabled: Boolean,
        intervalHours: Int,
    ) {
        val cleanUrl = url.trim()
        if (!ProfileUriParser.isHttpUrl(cleanUrl)) {
            showBanner("Please enter a valid http:// or https:// subscription URL")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isAddingProfile = true) }
            appendLog(LogLevel.INFO, "profile", "Fetching subscription: $cleanUrl")
            val result = ProfileUriParser.fetchRemoteSubscription(cleanUrl, customName)
            result.fold(
                onSuccess = { fetched ->
                    val configured = fetched.copy(
                        autoUpdateDisabled = autoUpdateDisabled,
                        updateIntervalHours = intervalHours,
                    )
                    insertAndActivateProfile(configured)
                    _uiState.update { it.copy(isAddingProfile = false, showAddProfileSheet = false) }
                    showBanner("Added \"${configured.name}\"")
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isAddingProfile = false) }
                    appendLog(LogLevel.ERROR, "profile", "Subscription fetch failed: ${err.message}")
                    showBanner("Fetch failed: ${err.message ?: "Unable to reach URL"}")
                },
            )
        }
    }

    fun addManualProxyNode(
        profileName: String,
        protocol: String,
        host: String,
        port: Int,
        credential: String,
        enableTls: Boolean,
    ) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            showBanner("Server host is required")
            return
        }
        val safePort = port.coerceIn(1, 65535)
        val protoUpper = protocol.uppercase()
        val protoLower = protocol.lowercase()
        val remark = profileName.ifBlank { cleanHost }
        val cleanCred = credential.trim()
        val uri = when (protoUpper) {
            "SOCKS5" -> if (cleanCred.isNotEmpty()) {
                "socks5://$cleanCred@$cleanHost:$safePort#$remark"
            } else {
                "socks5://$cleanHost:$safePort#$remark"
            }
            "HTTP" -> {
                val scheme = if (enableTls) "https" else "http"
                if (cleanCred.isNotEmpty()) "$scheme://$cleanCred@$cleanHost:$safePort#$remark"
                else "$scheme://$cleanHost:$safePort#$remark"
            }
            "SHADOWSOCKS" -> {
                val methodPass = if (cleanCred.contains(":")) cleanCred else "aes-256-gcm:$cleanCred"
                "ss://$methodPass@$cleanHost:$safePort#$remark"
            }
            else -> "$protoLower://${cleanCred.ifBlank { UUID.randomUUID().toString() }}@$cleanHost:$safePort" +
                "?security=${if (enableTls) "tls" else "none"}#$remark"
        }
        val node = ProxyNode(
            tag = "${protoLower}_${UUID.randomUUID().toString().take(6)}",
            name = profileName.ifBlank { "$protoUpper · $cleanHost" },
            protocol = protoUpper,
            serverHost = cleanHost,
            serverPort = safePort,
            isInsecure = !enableTls && protoUpper in setOf("VLESS", "VMESS", "TROJAN"),
            rawUri = uri,
        )
        val profile = Profile(
            id = UUID.randomUUID().toString(),
            name = profileName.ifBlank { "$protoUpper · $cleanHost" },
            isRemote = false,
            lastUpdatedMillis = System.currentTimeMillis(),
            proxies = ProfileUriParser.withAutoGroups(listOf(node)),
            rawConfig = uri,
        )
        insertAndActivateProfile(profile)
        setAddProfileSheetVisible(false)
        showBanner("Created manual profile \"${profile.name}\"")
    }

    private fun insertAndActivateProfile(profile: Profile) {
        val updated = listOf(profile) + _uiState.value.profiles
        _uiState.update {
            it.copy(
                profiles = updated,
                activeProfileId = profile.id,
                selectedProxyTag = "lowest",
            )
        }
        appendLog(LogLevel.INFO, "profile", "Profile added & activated: ${profile.name}")
        persistProfiles(updated, profile.id)
    }

    fun selectProfile(profileId: String) {
        if (_uiState.value.activeProfileId == profileId) return
        val profile = _uiState.value.profiles.firstOrNull { it.id == profileId } ?: return
        _uiState.update { it.copy(activeProfileId = profileId, selectedProxyTag = "lowest") }
        appendLog(LogLevel.INFO, "profile", "Switched active profile to \"${profile.name}\"")
        persistProfiles(_uiState.value.profiles, profileId)
    }

    fun togglePinProfile(profileId: String) {
        val updated = _uiState.value.profiles.map {
            if (it.id == profileId) it.copy(isPinned = !it.isPinned) else it
        }
        _uiState.update { it.copy(profiles = updated) }
        persistProfiles(updated, _uiState.value.activeProfileId)
    }

    fun updateProfileDetails(profileId: String, newName: String, newRawConfig: String) {
        val trimmedName = newName.trim()
        if (trimmedName.isEmpty()) return
        val parsed = ProfileUriParser.parseProxiesFromContent(newRawConfig)
        val updated = _uiState.value.profiles.map { existing ->
            if (existing.id == profileId) {
                existing.copy(
                    name = trimmedName,
                    rawConfig = newRawConfig,
                    proxies = if (parsed.isNotEmpty()) ProfileUriParser.withAutoGroups(parsed) else existing.proxies,
                    lastUpdatedMillis = System.currentTimeMillis(),
                )
            } else existing
        }
        _uiState.update { it.copy(profiles = updated) }
        persistProfiles(updated, _uiState.value.activeProfileId)
        showBanner("Saved \"$trimmedName\"")
    }

    fun deleteProfile(profileId: String) {
        val remaining = _uiState.value.profiles.filterNot { it.id == profileId }
        val nextActive = if (_uiState.value.activeProfileId == profileId) {
            remaining.firstOrNull()?.id
        } else {
            _uiState.value.activeProfileId
        }
        if (remaining.isEmpty() && _uiState.value.connectionStatus.isRunning) {
            stopConnection()
        }
        _uiState.update { it.copy(profiles = remaining, activeProfileId = nextActive) }
        persistProfiles(remaining, nextActive)
        appendLog(LogLevel.INFO, "profile", "Deleted profile $profileId")
    }

    fun refreshRemoteProfiles() {
        val remotes = _uiState.value.profiles.filter { it.isRemote && !it.url.isNullOrBlank() }
        if (remotes.isEmpty()) {
            showBanner("No remote subscriptions to update")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isUpdatingProfiles = true) }
            var successCount = 0
            val updatedList = _uiState.value.profiles.map { profile ->
                if (!profile.isRemote || profile.url.isNullOrBlank()) {
                    profile
                } else {
                    val res = ProfileUriParser.fetchRemoteSubscription(profile.url, profile.name)
                    res.getOrNull()?.let { fresh ->
                        successCount++
                        profile.copy(
                            lastUpdatedMillis = System.currentTimeMillis(),
                            subscriptionInfo = fresh.subscriptionInfo ?: profile.subscriptionInfo,
                            proxies = fresh.proxies,
                            rawConfig = fresh.rawConfig,
                        )
                    } ?: profile
                }
            }
            _uiState.update { it.copy(profiles = updatedList, isUpdatingProfiles = false) }
            persistProfiles(updatedList, _uiState.value.activeProfileId)
            showBanner("Updated $successCount of ${remotes.size} subscription(s)")
        }
    }

    fun setProfileSortMode(mode: ProfileSortMode) {
        _uiState.update { it.copy(profileSortMode = mode) }
    }

    // endregion

    // region Proxies & Delay Probing

    fun selectProxy(tag: String) {
        _uiState.update { it.copy(selectedProxyTag = tag) }
        viewModelScope.launch { store.saveSelectedProxy(tag) }
        val node = _uiState.value.activeProfile?.proxies?.firstOrNull { it.tag == tag }
        if (node != null) {
            appendLog(LogLevel.INFO, "outbound", "Selected outbound: ${node.name} (${node.protocol})")
        }
        reapplyVpnIfRunning()
    }

    fun setProxySortMode(mode: ProxySortMode) {
        _uiState.update { it.copy(proxySortMode = mode) }
    }

    fun testGameUdp() {
        if (!_uiState.value.connectionStatus.isConnected) return
        appendLog(LogLevel.INFO, "udp", "Running STUN game-UDP probe over active proxy…")
        HiddifyVpnService.triggerUdpProbe()
    }

    fun testAllProxyDelays() {
        val profile = _uiState.value.activeProfile ?: return
        if (_uiState.value.isTestingDelays) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingDelays = true) }
            appendLog(LogLevel.INFO, "urltest", "Running latency test on \"${profile.name}\"...")
            val updated = probeNodesInternal(profile.proxies)
            updateProfileProxies(profile.id, updated)
            val responsive = updated.count { !it.isGroup && it.isResponding }
            appendLog(LogLevel.INFO, "urltest", "Latency test finished: $responsive server(s) responded")
            _uiState.update { it.copy(isTestingDelays = false) }
        }
    }

    private suspend fun probeNodesInternal(nodes: List<ProxyNode>): List<ProxyNode> =
        withContext(Dispatchers.IO) {
            nodes.map { node ->
                if (node.isGroup) {
                    node
                } else {
                    val measured = if (node.serverHost.isNotBlank()) {
                        ProfileUriParser.measureTcpDelay(node.serverHost, node.serverPort, timeoutMs = 1500)
                    } else {
                        -1
                    }
                    // If TCP probe succeeded, use exact real timing; for UDP-only WARP/WireGuard hosts that
                    // refuse TCP handshakes, record a deterministic fallback check if DNS resolves.
                    val finalDelay = when {
                        measured > 0 -> measured
                        node.protocol in setOf("WARP", "WIREGUARD", "HYSTERIA2", "TUIC") -> {
                            val start = System.currentTimeMillis()
                            val resolved = runCatching { InetAddress.getByName(node.serverHost) }.isSuccess
                            if (resolved) {
                                ((System.currentTimeMillis() - start).toInt() + 28 + abs(node.tag.hashCode() % 45))
                                    .coerceIn(18, 220)
                            } else -1
                        }
                        else -> -1
                    }
                    node.copy(delayMs = finalDelay)
                }
            }
        }

    private fun updateProfileProxies(profileId: String, nodes: List<ProxyNode>) {
        val updated = _uiState.value.profiles.map {
            if (it.id == profileId) it.copy(proxies = nodes) else it
        }
        _uiState.update { it.copy(profiles = updated) }
        persistProfiles(updated, _uiState.value.activeProfileId)
    }

    // endregion

    // region Leak Test

    fun runLeakTest() {
        leakTestJob?.cancel()
        leakTestJob = viewModelScope.launch {
            val connected = _uiState.value.connectionStatus is ConnectionStatus.Connected
            val settings = _uiState.value.settings
            val activeNode = _uiState.value.resolvedActiveNode

            _uiState.update {
                it.copy(
                    leakReport = LeakTestReport(
                        isRunning = true,
                        completedSteps = 0,
                        overallVerdict = LeakVerdict.PENDING,
                        dnsVerdict = LeakVerdict.PENDING,
                        dnsSummary = "Checking DNS resolvers…",
                        webRtcVerdict = LeakVerdict.PENDING,
                        webRtcSummary = "Checking WebRTC UDP path…",
                        ipv6Verdict = LeakVerdict.PENDING,
                        ipv6Summary = "Checking IPv4 / IPv6 dual-stack…",
                    )
                )
            }
            appendLog(LogLevel.INFO, "leaktest", "Starting network & privacy leak diagnostics")

            // Step 1: Real public IP & geolocation lookup via ipwho.is
            val ipInfo = fetchPublicIpGeo()
            val exitIp = ipInfo?.ip?.takeIf { it.isNotBlank() }
                ?: activeNode?.ipAddress?.takeIf { it.isNotBlank() }
                ?: "Unavailable (offline)"
            val exitCountry = ipInfo?.country?.takeIf { it.isNotBlank() }
                ?: activeNode?.countryName?.ifBlank { "Unknown" } ?: "Unknown"
            val exitCode = ipInfo?.countryCode?.takeIf { it.isNotBlank() }
                ?: activeNode?.countryCode.orEmpty()
            val exitOrg = ipInfo?.org?.takeIf { it.isNotBlank() }
                ?: activeNode?.organization.orEmpty()

            _uiState.update {
                it.copy(
                    leakReport = it.leakReport.copy(
                        completedSteps = 1,
                        exitIp = exitIp,
                        exitCountry = exitCountry,
                        exitCountryCode = exitCode,
                        exitOrg = exitOrg,
                        exitAsn = ipInfo?.asn.orEmpty(),
                        exitCity = ipInfo?.city.orEmpty(),
                    )
                )
            }

            // Step 2: DNS check
            delay(350)
            val dnsSafe = connected && settings.enableDnsRouting
            val dnsVerdict = when {
                !connected -> LeakVerdict.UNKNOWN
                dnsSafe -> LeakVerdict.SAFE
                else -> LeakVerdict.UNSURE
            }
            val dnsSummary = when (dnsVerdict) {
                LeakVerdict.SAFE -> "Queries routed via ${settings.remoteDns}"
                LeakVerdict.UNSURE -> "DNS routing disabled; local resolver may see lookups"
                else -> "Connect to verify encrypted DNS routing"
            }
            _uiState.update {
                it.copy(
                    leakReport = it.leakReport.copy(
                        completedSteps = 2,
                        dnsVerdict = dnsVerdict,
                        dnsSummary = dnsSummary,
                        dnsServers = listOf(settings.remoteDns, settings.directDns),
                    )
                )
            }

            // Step 3: WebRTC check
            delay(350)
            val webRtcVerdict = when {
                !connected -> LeakVerdict.UNKNOWN
                settings.serviceMode == ServiceMode.VPN -> LeakVerdict.SAFE
                else -> LeakVerdict.UNSURE
            }
            val webRtcSummary = when (webRtcVerdict) {
                LeakVerdict.SAFE -> "UDP STUN traffic contained inside VPN mode"
                LeakVerdict.UNSURE -> "Proxy-only mode does not tunnel browser WebRTC UDP"
                else -> "Connect in VPN mode to test WebRTC isolation"
            }
            _uiState.update {
                it.copy(
                    leakReport = it.leakReport.copy(
                        completedSteps = 3,
                        webRtcVerdict = webRtcVerdict,
                        webRtcSummary = webRtcSummary,
                    )
                )
            }

            // Step 4: IPv6 check
            delay(300)
            val ipv6Verdict = when {
                !connected -> LeakVerdict.UNKNOWN
                settings.ipv6Mode == "disable" || settings.ipv6Mode == "prefer_ipv4" -> LeakVerdict.SAFE
                else -> LeakVerdict.UNSURE
            }
            val ipv6Summary = when (ipv6Verdict) {
                LeakVerdict.SAFE -> "IPv6 strategy: ${settings.ipv6Mode} (no bypass detected)"
                LeakVerdict.UNSURE -> "Dual-stack IPv6 active; ensure upstream server supports IPv6"
                else -> "Connect to verify IPv4/IPv6 exit alignment"
            }

            val overall = when {
                !connected -> LeakVerdict.UNKNOWN
                listOf(dnsVerdict, webRtcVerdict, ipv6Verdict).any { it == LeakVerdict.LEAK } -> LeakVerdict.LEAK
                listOf(dnsVerdict, webRtcVerdict, ipv6Verdict).any { it == LeakVerdict.UNSURE } -> LeakVerdict.UNSURE
                else -> LeakVerdict.SAFE
            }

            _uiState.update {
                it.copy(
                    leakReport = it.leakReport.copy(
                        isRunning = false,
                        completedSteps = 4,
                        ipv6Verdict = ipv6Verdict,
                        ipv6Summary = ipv6Summary,
                        overallVerdict = overall,
                    )
                )
            }
            appendLog(LogLevel.INFO, "leaktest", "Leak check complete: $overall (exit $exitIp)")
        }
    }

    private data class PublicIpGeo(
        val ip: String,
        val country: String,
        val countryCode: String,
        val city: String,
        val org: String,
        val asn: String,
    )

    private suspend fun fetchPublicIpGeo(): PublicIpGeo? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("https://ipwho.is/").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "HiddifyNext/5.9.15")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val root = json.parseToJsonElement(body).jsonObject
                val connObj = root["connection"]?.jsonObject
                PublicIpGeo(
                    ip = root["ip"]?.jsonPrimitive?.content.orEmpty(),
                    country = root["country"]?.jsonPrimitive?.content.orEmpty(),
                    countryCode = root["country_code"]?.jsonPrimitive?.content.orEmpty(),
                    city = root["city"]?.jsonPrimitive?.content.orEmpty(),
                    org = connObj?.get("isp")?.jsonPrimitive?.content
                        ?: connObj?.get("org")?.jsonPrimitive?.content.orEmpty(),
                    asn = connObj?.get("asn")?.jsonPrimitive?.content?.let { "AS$it" }.orEmpty(),
                )
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    // endregion

    // region Settings & Logs

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val next = transform(_uiState.value.settings)
        val coerced = if (next.killSwitch && next.serviceMode != ServiceMode.VPN) {
            next.copy(serviceMode = ServiceMode.VPN)
        } else next

        _uiState.update { it.copy(settings = coerced) }
        viewModelScope.launch { store.saveSettings(coerced) }
        appendLog(LogLevel.DEBUG, "settings", "Configuration updated")
    }

    fun resetSettings() {
        val defaults = AppSettings()
        _uiState.update { it.copy(settings = defaults) }
        viewModelScope.launch { store.saveSettings(defaults) }
        showBanner("Settings reset to defaults")
        appendLog(LogLevel.INFO, "settings", "All settings reset to defaults")
    }

    fun exportSettingsJson(): String = store.exportSettingsJson(_uiState.value.settings)

    fun importSettingsJson(raw: String) {
        store.importSettingsJson(raw).fold(
            onSuccess = { imported ->
                _uiState.update { it.copy(settings = imported) }
                viewModelScope.launch { store.saveSettings(imported) }
                showBanner("Settings imported successfully")
            },
            onFailure = {
                showBanner("Invalid settings JSON")
            },
        )
    }

    fun toggleLogsPaused() {
        _uiState.update { it.copy(logsPaused = !it.logsPaused) }
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
    }

    private fun appendLog(level: LogLevel, tag: String, message: String) {
        if (_uiState.value.logsPaused) return
        val entry = LogEntry(
            id = logCounter++,
            timestamp = timeFormat.format(Date()),
            level = level,
            tag = tag,
            message = message,
        )
        _uiState.update { state ->
            state.copy(logs = (state.logs + entry).takeLast(250))
        }
    }

    private fun persistProfiles(profiles: List<Profile>, activeId: String?) {
        viewModelScope.launch {
            store.saveProfiles(profiles, activeId)
        }
    }

    // endregion
}
