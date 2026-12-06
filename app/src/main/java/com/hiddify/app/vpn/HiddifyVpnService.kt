package com.hiddify.app.vpn

import android.content.Context
import android.content.Intent
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.hiddify.app.model.PerAppProxyMode
import com.hiddify.app.model.ProxyNode
import com.hiddify.app.model.ServiceMode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android VpnService + Local Mixed HTTP/SOCKS5 Proxy + Pure-Kotlin IPv4 TUN TCP/DNS Forwarder.
 *
 * How selected apps are proxied automatically:
 * 1. HTTP/HTTPS-aware apps (Chrome, YouTube, YouTube Kids, Instagram, TikTok) honor
 *    VpnService.Builder.setHttpProxy(127.0.0.1:port) -> [LocalProxyServer] -> [ProxyOutboundDialer].
 * 2. Raw-TCP apps that ignore system HTTP proxy (Telegram MTProto, WhatsApp Noise/TCP) send IPv4
 *    TCP packets into the TUN interface -> [TunPacketForwarder] terminates local TCP over tun0,
 *    snoops DNS hostnames, and dials each connection through [ProxyOutboundDialer] via protect().
 * 3. DNS UDP/53 packets on TUN are forwarded via protect()ed DatagramSockets to the configured DNS.
 */
class HiddifyVpnService : VpnService() {

    private var tunInterface: ParcelFileDescriptor? = null
    private var localProxyServer: LocalProxyServer? = null
    private var tunForwarder: TunPacketForwarder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAll()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                val sessionName = intent?.getStringExtra(EXTRA_SESSION_NAME) ?: "VeloShield"
                val mtu = intent?.getIntExtra(EXTRA_MTU, 1500) ?: 1500
                val mixedPort = intent?.getIntExtra(EXTRA_MIXED_PORT, 12334) ?: 12334
                val lanSharing = intent?.getBooleanExtra(EXTRA_LAN_SHARING, false) ?: false
                val serviceModeName = intent?.getStringExtra(EXTRA_SERVICE_MODE) ?: ServiceMode.VPN.name
                val serviceMode = runCatching { ServiceMode.valueOf(serviceModeName) }.getOrDefault(ServiceMode.VPN)
                val modeName = intent?.getStringExtra(EXTRA_PER_APP_MODE) ?: PerAppProxyMode.INCLUDE.name
                val mode = runCatching { PerAppProxyMode.valueOf(modeName) }.getOrDefault(PerAppProxyMode.INCLUDE)
                val packages = intent?.getStringArrayListExtra(EXTRA_PACKAGES).orEmpty()
                val dnsServer = intent?.getStringExtra(EXTRA_DNS_SERVER)?.takeIf { it.isNotBlank() } ?: "1.1.1.1"

                val node = ProxyNode(
                    tag = "active",
                    name = sessionName,
                    protocol = intent?.getStringExtra(EXTRA_NODE_PROTOCOL).orEmpty(),
                    serverHost = intent?.getStringExtra(EXTRA_NODE_HOST).orEmpty(),
                    serverPort = intent?.getIntExtra(EXTRA_NODE_PORT, 443) ?: 443,
                    rawUri = intent?.getStringExtra(EXTRA_NODE_RAW_URI).orEmpty(),
                )

                startTunnelAndProxy(
                    sessionName = sessionName,
                    mtu = mtu.coerceIn(1280, 1500),
                    mixedPort = mixedPort.coerceIn(1024, 65535),
                    lanSharing = lanSharing,
                    serviceMode = serviceMode,
                    mode = mode,
                    packages = packages,
                    dnsServer = dnsServer,
                    node = node,
                )
            }
        }
        return START_STICKY
    }

    private fun startTunnelAndProxy(
        sessionName: String,
        mtu: Int,
        mixedPort: Int,
        lanSharing: Boolean,
        serviceMode: ServiceMode,
        mode: PerAppProxyMode,
        packages: List<String>,
        dnsServer: String,
        node: ProxyNode,
    ) {
        stopAll()

        val parsed = ProxyOutboundDialer.parseNode(node)
        if (parsed is OutboundParseResult.Unsupported) {
            _vpnState.value = VpnServiceRuntimeState(
                isEstablished = false,
                error = parsed.reason,
            )
            stopSelf()
            return
        }
        val outboundConfig = (parsed as OutboundParseResult.Supported).config

        try {
            val dialer = ProxyOutboundDialer(
                config = outboundConfig,
                protectSocket = { socket ->
                    if (serviceMode == ServiceMode.VPN) protect(socket) else true
                },
                protectDatagram = { udp ->
                    if (serviceMode == ServiceMode.VPN) protect(udp) else true
                },
            )
            val proxy = LocalProxyServer(
                dialer = dialer,
                bindLan = lanSharing,
                preferredPort = mixedPort,
            )
            val boundPort = proxy.start()
            localProxyServer = proxy
            activeProxyServerRef = proxy
            activeDialerRef = dialer

            if (serviceMode != ServiceMode.VPN) {
                _vpnState.value = VpnServiceRuntimeState(
                    isEstablished = true,
                    serviceMode = serviceMode,
                    mode = mode,
                    appliedAppCount = 0,
                    localProxyPort = boundPort,
                    protocolLabel = outboundConfig.protocolLabel,
                    udpProbeResult = UdpProbeResult.Testing,
                )
                runUdpProbeAsync(dialer)
                return
            }

            // Cap TUN MTU at 1360 so encapsulated Shadowsocks/SOCKS5/TLS UDP game packets
            // fit inside a single physical LTE/PPPoE frame without silent fragmentation drops.
            val effectiveMtu = mtu.coerceIn(1280, 1360)
            val builder = Builder()
                .setSession(sessionName)
                .setMtu(effectiveMtu)
                .addAddress("172.19.0.1", 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer(dnsServer)

            // Capture IPv6 default route so dual-stack carrier IPv6 never bypasses the VPN
            runCatching {
                builder.addAddress("fdfe:dcba:9876::1", 126)
                builder.addRoute("::", 0)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
                builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", boundPort))
            }

            var appliedCount = 0
            when (mode) {
                PerAppProxyMode.INCLUDE -> {
                    for (pkg in packages) {
                        if (pkg == packageName) continue
                        runCatching {
                            builder.addAllowedApplication(pkg)
                            appliedCount++
                        }
                    }
                    if (appliedCount == 0) {
                        stopAll()
                        _vpnState.value = VpnServiceRuntimeState(
                            isEstablished = false,
                            error = "Select at least one installed app in Per-App VPN or switch to Whole System mode.",
                        )
                        stopSelf()
                        return
                    }
                }
                PerAppProxyMode.EXCLUDE -> {
                    runCatching { builder.addDisallowedApplication(packageName) }
                    for (pkg in packages) {
                        if (pkg == packageName) continue
                        runCatching {
                            builder.addDisallowedApplication(pkg)
                            appliedCount++
                        }
                    }
                }
                PerAppProxyMode.OFF -> {
                    runCatching { builder.addDisallowedApplication(packageName) }
                }
            }

            val pfd = builder.establish()
            if (pfd != null) {
                tunInterface = pfd
                val forwarder = TunPacketForwarder(
                    tunFd = pfd,
                    dialer = dialer,
                    dnsServer = dnsServer,
                    protectDatagram = { udp -> protect(udp) },
                    totalUplinkBytes = proxy.totalUplinkBytes,
                    totalDownlinkBytes = proxy.totalDownlinkBytes,
                    activeConnections = proxy.activeConnections,
                    localProxyPort = boundPort,
                    onLog = { tag, msg -> _diagnosticLogs.tryEmit(tag to msg) },
                )
                forwarder.start()
                tunForwarder = forwarder
                activeForwarderRef = forwarder

                _vpnState.value = VpnServiceRuntimeState(
                    isEstablished = true,
                    serviceMode = serviceMode,
                    mode = mode,
                    appliedAppCount = appliedCount,
                    tunFd = pfd.fd,
                    localProxyPort = boundPort,
                    protocolLabel = outboundConfig.protocolLabel,
                    udpProbeResult = UdpProbeResult.Testing,
                )
                runUdpProbeAsync(dialer)
            } else {
                stopAll()
                _vpnState.value = VpnServiceRuntimeState(
                    isEstablished = false,
                    error = "VPN permission not granted or revoked by Android system",
                )
                stopSelf()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start VPN/proxy service", t)
            stopAll()
            _vpnState.value = VpnServiceRuntimeState(
                isEstablished = false,
                error = t.message ?: "Unable to start VPN proxy tunnel",
            )
            stopSelf()
        }
    }

    private fun stopAll() {
        runCatching { tunForwarder?.stop() }
        tunForwarder = null
        activeForwarderRef = null
        runCatching { tunInterface?.close() }
        tunInterface = null
        runCatching { localProxyServer?.stop() }
        localProxyServer = null
        activeProxyServerRef = null
        activeDialerRef = null
        _vpnState.value = VpnServiceRuntimeState(isEstablished = false)
    }

    override fun onRevoke() {
        stopAll()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "HiddifyVpnService"
        const val ACTION_START = "com.hiddify.app.vpn.START"
        const val ACTION_STOP = "com.hiddify.app.vpn.STOP"
        const val EXTRA_SESSION_NAME = "session_name"
        const val EXTRA_MTU = "mtu"
        const val EXTRA_MIXED_PORT = "mixed_port"
        const val EXTRA_LAN_SHARING = "lan_sharing"
        const val EXTRA_SERVICE_MODE = "service_mode"
        const val EXTRA_PER_APP_MODE = "per_app_mode"
        const val EXTRA_PACKAGES = "packages"
        const val EXTRA_DNS_SERVER = "dns_server"
        const val EXTRA_NODE_PROTOCOL = "node_protocol"
        const val EXTRA_NODE_HOST = "node_host"
        const val EXTRA_NODE_PORT = "node_port"
        const val EXTRA_NODE_RAW_URI = "node_raw_uri"

        private val _vpnState = MutableStateFlow(VpnServiceRuntimeState())
        val vpnState: StateFlow<VpnServiceRuntimeState> = _vpnState.asStateFlow()

        private val _diagnosticLogs = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 32)
        val diagnosticLogs: SharedFlow<Pair<String, String>> = _diagnosticLogs.asSharedFlow()

        @Volatile
        private var activeProxyServerRef: LocalProxyServer? = null

        @Volatile
        private var activeDialerRef: ProxyOutboundDialer? = null

        @Volatile
        private var activeForwarderRef: TunPacketForwarder? = null

        fun triggerUdpProbe() {
            val dialer = activeDialerRef ?: return
            if (!_vpnState.value.isEstablished) return
            _vpnState.value = _vpnState.value.copy(udpProbeResult = UdpProbeResult.Testing)
            runUdpProbeAsync(dialer)
        }

        private fun runUdpProbeAsync(dialer: ProxyOutboundDialer) {
            Thread({
                val result = runCatching { dialer.probeUdpRelay(timeoutMs = 3_500) }
                    .getOrElse { UdpProbeResult.Blocked(it.message ?: "UDP test failed") }
                if (activeDialerRef === dialer && _vpnState.value.isEstablished) {
                    _vpnState.value = _vpnState.value.copy(udpProbeResult = result)
                    when (result) {
                        is UdpProbeResult.Supported -> {
                            activeForwarderRef?.disableDirectUdpFallback()
                            val nat = if (result.fullCone) "Full-Cone" else "4-tuple"
                            _diagnosticLogs.tryEmit(
                                "udp" to "Game UDP test PASSED (${result.rttMs} ms · $nat NAT) — match servers reachable via proxy"
                            )
                        }
                        is UdpProbeResult.DnsOnly -> {
                            activeForwarderRef?.enableDirectUdpFallback()
                            _diagnosticLogs.tryEmit(
                                "udp" to "Proxy allows DNS UDP/53 only; enabled Direct Full-Cone UDP for games (TCP & DNS stay proxied)"
                            )
                        }
                        is UdpProbeResult.Blocked -> {
                            activeForwarderRef?.enableDirectUdpFallback()
                            _diagnosticLogs.tryEmit(
                                "udp" to "Proxy blocks game UDP (${result.reason}); enabled Direct Full-Cone UDP for games"
                            )
                        }
                        else -> Unit
                    }
                }
            }, "HiddifyUdpProbe").apply {
                isDaemon = true
                start()
            }
        }

        fun getTrafficCounters(): TrafficCounterSnapshot {
            val srv = activeProxyServerRef ?: return TrafficCounterSnapshot()
            return TrafficCounterSnapshot(
                totalDownlinkBytes = srv.totalDownlinkBytes.get(),
                totalUplinkBytes = srv.totalUplinkBytes.get(),
                activeConnections = srv.activeConnections.get(),
                boundPort = srv.boundPort,
            )
        }

        fun prepareIntent(context: Context): Intent? = VpnService.prepare(context)

        fun start(
            context: Context,
            sessionName: String,
            mtu: Int,
            mixedPort: Int,
            lanSharing: Boolean,
            serviceMode: ServiceMode,
            mode: PerAppProxyMode,
            packages: List<String>,
            dnsServer: String,
            node: ProxyNode,
        ) {
            val intent = Intent(context, HiddifyVpnService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SESSION_NAME, sessionName)
                putExtra(EXTRA_MTU, mtu)
                putExtra(EXTRA_MIXED_PORT, mixedPort)
                putExtra(EXTRA_LAN_SHARING, lanSharing)
                putExtra(EXTRA_SERVICE_MODE, serviceMode.name)
                putExtra(EXTRA_PER_APP_MODE, mode.name)
                putStringArrayListExtra(EXTRA_PACKAGES, ArrayList(packages))
                putExtra(EXTRA_DNS_SERVER, dnsServer)
                putExtra(EXTRA_NODE_PROTOCOL, node.protocol)
                putExtra(EXTRA_NODE_HOST, node.serverHost)
                putExtra(EXTRA_NODE_PORT, node.serverPort)
                putExtra(EXTRA_NODE_RAW_URI, node.rawUri)
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, HiddifyVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}

data class TrafficCounterSnapshot(
    val totalDownlinkBytes: Long = 0L,
    val totalUplinkBytes: Long = 0L,
    val activeConnections: Int = 0,
    val boundPort: Int = 12334,
)

data class VpnServiceRuntimeState(
    val isEstablished: Boolean = false,
    val serviceMode: ServiceMode = ServiceMode.VPN,
    val mode: PerAppProxyMode = PerAppProxyMode.INCLUDE,
    val appliedAppCount: Int = 0,
    val tunFd: Int = -1,
    val localProxyPort: Int = 12334,
    val protocolLabel: String = "",
    val udpProbeResult: UdpProbeResult = UdpProbeResult.Idle,
    val error: String? = null,
)
