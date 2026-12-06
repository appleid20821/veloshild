package com.hiddify.app.model

import kotlinx.serialization.Serializable

@Serializable
enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    BLACK("True Black"),
}

@Serializable
enum class AppLanguage(
    val code: String,
    val nativeName: String,
    val flag: String,
    val isRtl: Boolean,
) {
    SYSTEM("system", "Auto (System)", "🌐", false),
    EN("en", "English", "🇺🇸", false),
    FA("fa", "فارسی", "🇮🇷", true),
    AR("ar", "العربية", "🇸🇦", true),
    TR("tr", "Türkçe", "🇹🇷", false),
    RU("ru", "Русский", "🇷🇺", false),
    ZH("zh", "中文", "🇨🇳", false),
}

@Serializable
enum class ServiceMode(val shortLabel: String, val description: String) {
    VPN("VPN", "Routes traffic through the Android VPN tunnel"),
    PROXY("Proxy", "Runs a local SOCKS5/HTTP proxy without system VPN"),
    SYSTEM_PROXY("System Proxy", "Configures local proxy port for compatible apps"),
}

@Serializable
enum class PerAppProxyMode(val label: String, val description: String) {
    INCLUDE("Selected apps only", "Only checked apps route through VPN; the rest stay direct"),
    EXCLUDE("Bypass selected", "All apps route through VPN except checked apps"),
    OFF("Whole system", "Routes all installed apps through the VPN tunnel"),
}

enum class InstalledAppCategory(val label: String, val sortOrder: Int) {
    SOCIAL("Social & Chat", 0),
    VIDEO("Video", 1),
    BROWSERS("Browsers", 2),
    GAMES("Games", 3),
    OTHER("Other", 4),
}

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val category: InstalledAppCategory,
    val isRecommendedDefault: Boolean,
    val isSystemApp: Boolean,
)

@Serializable
enum class ChainMode(val label: String, val subtitle: String) {
    OFF("Off", "Direct through your main profile"),
    EXTRA_SECURITY_WARP("Extra Security · WARP", "Routes server traffic through Cloudflare WARP"),
    EXTRA_SECURITY_PSIPHON("Extra Security · Psiphon", "Routes server traffic through Psiphon"),
    UNBLOCKER_WARP("Unblocker · WARP", "Dials your server through WARP first"),
    UNBLOCKER_PSIPHON("Unblocker · Psiphon", "Dials your server through Psiphon first"),
    ;

    val isExtraSecurity: Boolean
        get() = this == EXTRA_SECURITY_WARP || this == EXTRA_SECURITY_PSIPHON

    val isUnblocker: Boolean
        get() = this == UNBLOCKER_WARP || this == UNBLOCKER_PSIPHON
}

@Serializable
enum class AutoSelectMode(val label: String, val description: String) {
    LOWEST("Fastest (Lowest Ping)", "Automatically chooses the server with the lowest latency"),
    BALANCE("Load Balance", "Spreads connections across the fastest healthy servers"),
    MANUAL("Manual Selection", "Stays on the proxy server you explicitly choose"),
}

@Serializable
enum class RegionPreset(val code: String, val label: String) {
    OTHER("other", "Other (Global)"),
    IR("ir", "Iran (Direct IR rules)"),
    CN("cn", "China (Direct CN rules)"),
    RU("ru", "Russia (Direct RU rules)"),
    AF("af", "Afghanistan"),
    TR("tr", "Turkey"),
}

@Serializable
enum class ProxySortMode(val label: String) {
    DEFAULT("Default"),
    DELAY("By delay"),
    NAME("Alphabetically"),
    PROTOCOL("By protocol"),
}

@Serializable
enum class ProfileSortMode(val label: String) {
    LAST_UPDATE("Last update"),
    NAME("Alphabetically"),
}

@Serializable
enum class LogLevel(val label: String) {
    DEBUG("Debug"),
    INFO("Info"),
    WARN("Warn"),
    ERROR("Error"),
}

@Serializable
data class SubscriptionInfo(
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val expireEpochMillis: Long? = null,
) {
    val consumedBytes: Long get() = uploadBytes + downloadBytes
    val remainingBytes: Long get() = (totalBytes - consumedBytes).coerceAtLeast(0L)
    val usageRatio: Float
        get() = if (totalBytes <= 0L) 0f else (consumedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
    val isExpired: Boolean
        get() = expireEpochMillis != null && expireEpochMillis <= System.currentTimeMillis()
}

@Serializable
data class ProxyNode(
    val tag: String,
    val name: String,
    val protocol: String,
    val serverHost: String = "",
    val serverPort: Int = 443,
    val countryCode: String = "",
    val countryName: String = "",
    val organization: String = "",
    val ipAddress: String = "",
    val delayMs: Int = 0, // 0 = untested, >0 = valid ms, -1 = timeout/failed
    val uploadMbps: Double = 0.0,
    val downloadMbps: Double = 0.0,
    val isGroup: Boolean = false,
    val isResting: Boolean = false,
    val isInsecure: Boolean = false,
    val rawUri: String = "",
) {
    val isResponding: Boolean get() = delayMs in 1..65000
    val isTimeout: Boolean get() = delayMs < 0
}

@Serializable
data class Profile(
    val id: String,
    val name: String,
    val url: String? = null,
    val isRemote: Boolean = false,
    val isPinned: Boolean = false,
    val lastUpdatedMillis: Long = System.currentTimeMillis(),
    val autoUpdateDisabled: Boolean = false,
    val updateIntervalHours: Int = 0,
    val subscriptionInfo: SubscriptionInfo? = null,
    val proxies: List<ProxyNode> = emptyList(),
    val rawConfig: String = "",
)

sealed interface ConnectionStatus {
    data object Disconnected : ConnectionStatus
    data object Connecting : ConnectionStatus
    data object Waiting : ConnectionStatus
    data object Connected : ConnectionStatus
    data object Disconnecting : ConnectionStatus
    data class Failed(val message: String) : ConnectionStatus

    val isConnected: Boolean get() = this is Connected
    val isRunning: Boolean get() = this is Connecting || this is Waiting || this is Connected
}

data class TrafficStats(
    val downlinkBytesPerSec: Long = 0L,
    val uplinkBytesPerSec: Long = 0L,
    val totalDownlinkBytes: Long = 0L,
    val totalUplinkBytes: Long = 0L,
    val activeConnections: Int = 0,
    val sessionStartedMillis: Long? = null,
)

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val level: LogLevel,
    val tag: String,
    val message: String,
)

enum class LeakVerdict {
    PENDING,
    SAFE,
    UNSURE,
    LEAK,
    UNKNOWN,
}

data class LeakTestReport(
    val isRunning: Boolean = false,
    val completedSteps: Int = 0,
    val totalSteps: Int = 4,
    val overallVerdict: LeakVerdict = LeakVerdict.UNKNOWN,
    val exitIp: String = "",
    val exitCountry: String = "",
    val exitCountryCode: String = "",
    val exitOrg: String = "",
    val exitAsn: String = "",
    val exitCity: String = "",
    val dnsVerdict: LeakVerdict = LeakVerdict.PENDING,
    val dnsSummary: String = "Waiting for check…",
    val dnsServers: List<String> = emptyList(),
    val webRtcVerdict: LeakVerdict = LeakVerdict.PENDING,
    val webRtcSummary: String = "Waiting for check…",
    val ipv6Verdict: LeakVerdict = LeakVerdict.PENDING,
    val ipv6Summary: String = "Waiting for check…",
)

@Serializable
data class AppSettings(
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val dynamicColor: Boolean = false,
    val region: RegionPreset = RegionPreset.OTHER,
    val serviceMode: ServiceMode = ServiceMode.VPN,
    val lanSharing: Boolean = false,
    val chainMode: ChainMode = ChainMode.OFF,
    val killSwitch: Boolean = false,
    val killSwitchHoldToStop: Boolean = true,
    val autoSelectMode: AutoSelectMode = AutoSelectMode.LOWEST,
    val remoteDns: String = "https://1.1.1.1/dns-query",
    val directDns: String = "1.1.1.1",
    val enableDnsRouting: Boolean = true,
    val enableFakeDns: Boolean = false,
    val bypassLan: Boolean = true,
    val blockAds: Boolean = false,
    val ipv6Mode: String = "prefer_ipv4",
    val mixedPort: Int = 12334,
    val mtu: Int = 9000,
    val enableTlsFragment: Boolean = false,
    val tlsFragmentSize: String = "10-30",
    val tlsFragmentSleep: String = "2-8",
    val enableTlsMixedSniCase: Boolean = false,
    val reduceAnimations: Boolean = false,
    val signalStylePing: Boolean = false,
    val logLevel: LogLevel = LogLevel.INFO,
    val perAppProxyMode: PerAppProxyMode = PerAppProxyMode.INCLUDE,
    val perAppSelectedPackages: List<String> = emptyList(),
    val perAppDefaultsInitialized: Boolean = false,
)

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    return if (index == 0) "${value.toLong()} B" else String.format("%.1f %s", value, units[index])
}

fun formatSpeed(bytesPerSec: Long): String = "${formatBytes(bytesPerSec)}/s"

fun countryFlagEmoji(countryCode: String): String {
    val clean = countryCode.trim().uppercase()
    if (clean.length != 2 || !clean.all { it in 'A'..'Z' }) return "\uD83C\uDF10"
    val first = Character.codePointAt(clean, 0) - 0x41 + 0x1F1E6
    val second = Character.codePointAt(clean, 1) - 0x41 + 0x1F1E6
    return String(Character.toChars(first)) + String(Character.toChars(second))
}
