package com.hiddify.app.vpn

import android.os.Build
import android.util.Base64
import com.hiddify.app.model.ProxyNode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Bidirectional stream returned by [ProxyOutboundDialer.openTunnel] for relaying target TCP traffic
 * over a real upstream proxy server.
 */
interface TunnelStream : Closeable {
    val input: InputStream
    val output: OutputStream
}

/**
 * Received UDP datagram preserving the remote sender's address/port for Full-Cone NAT.
 */
data class UdpDatagram(
    val remoteHost: String?,
    val remotePort: Int,
    val payload: ByteArray,
)

/**
 * Bidirectional UDP datagram relay tunnel returned by [ProxyOutboundDialer.openUdpTunnel].
 */
interface UdpTunnel : Closeable {
    fun send(targetHost: String, targetPort: Int, payload: ByteArray)
    fun receive(): UdpDatagram?
}

sealed interface UdpProbeResult {
    data object Testing : UdpProbeResult
    data class Supported(val rttMs: Int, val fullCone: Boolean) : UdpProbeResult
    data class DnsOnly(val reason: String) : UdpProbeResult
    data class Blocked(val reason: String) : UdpProbeResult
    data object Idle : UdpProbeResult
}

private class SocketTunnelStream(
    private val socket: Socket,
    override val input: InputStream = socket.getInputStream(),
    override val output: OutputStream = socket.getOutputStream(),
) : TunnelStream {
    override fun close() {
        runCatching { socket.close() }
    }
}

sealed interface OutboundConfig {
    val serverHost: String
    val serverPort: Int
    val protocolLabel: String

    data class Vless(
        override val serverHost: String,
        override val serverPort: Int,
        val uuidBytes: ByteArray,
        val useTls: Boolean,
        val sni: String,
        val allowInsecure: Boolean,
        val transport: String, // "tcp" or "ws"
        val wsPath: String,
        val wsHost: String,
    ) : OutboundConfig {
        override val protocolLabel: String = if (transport == "ws") "VLESS+WS" else "VLESS"
    }

    data class Trojan(
        override val serverHost: String,
        override val serverPort: Int,
        val passwordHashHex: String,
        val sni: String,
        val allowInsecure: Boolean,
        val transport: String, // "tcp" or "ws"
        val wsPath: String,
        val wsHost: String,
    ) : OutboundConfig {
        override val protocolLabel: String = if (transport == "ws") "Trojan+WS" else "Trojan"
    }

    data class Shadowsocks(
        override val serverHost: String,
        override val serverPort: Int,
        val method: String, // aes-128-gcm, aes-256-gcm, chacha20-poly1305
        val password: String,
    ) : OutboundConfig {
        override val protocolLabel: String = "Shadowsocks ($method)"
    }

    data class Socks5(
        override val serverHost: String,
        override val serverPort: Int,
        val username: String?,
        val password: String?,
    ) : OutboundConfig {
        override val protocolLabel: String = "SOCKS5"
    }

    data class HttpConnect(
        override val serverHost: String,
        override val serverPort: Int,
        val useTls: Boolean,
        val username: String?,
        val password: String?,
    ) : OutboundConfig {
        override val protocolLabel: String = if (useTls) "HTTPS Proxy" else "HTTP Proxy"
    }
}

sealed interface OutboundParseResult {
    data class Supported(val config: OutboundConfig) : OutboundParseResult
    data class Unsupported(val reason: String) : OutboundParseResult
}

/**
 * Real pure-Kotlin upstream protocol dialer supporting:
 * - VLESS (TCP/WS + TLS/None)
 * - Trojan (TCP/WS + TLS)
 * - Shadowsocks AEAD (aes-128-gcm, aes-256-gcm, chacha20-poly1305)
 * - SOCKS5 (with optional username/password)
 * - HTTP / HTTPS CONNECT proxy
 *
 * Every outbound socket is protected via [protectSocket] (VpnService.protect) so upstream
 * traffic never loops back into the Android VPN TUN interface.
 */
class ProxyOutboundDialer(
    private val config: OutboundConfig,
    private val protectSocket: (Socket) -> Boolean,
    private val protectDatagram: (DatagramSocket) -> Boolean = { true },
) {
    val supportsUdp: Boolean
        get() = config !is OutboundConfig.HttpConnect

    /**
     * Shadowsocks, SOCKS5, and Trojan UDP Associate support Full-Cone (multi-destination) NAT
     * over a single client source port, which online games require for matchmaking handoffs.
     */
    val supportsFullConeUdp: Boolean
        get() = config is OutboundConfig.Shadowsocks ||
            config is OutboundConfig.Socks5 ||
            config is OutboundConfig.Trojan

    fun openTunnel(
        targetHost: String,
        targetPort: Int,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 0,
    ): TunnelStream {
        return when (config) {
            is OutboundConfig.Vless -> dialVless(config, targetHost, targetPort, connectTimeoutMs, readTimeoutMs)
            is OutboundConfig.Trojan -> dialTrojan(config, targetHost, targetPort, connectTimeoutMs, readTimeoutMs)
            is OutboundConfig.Shadowsocks -> dialShadowsocks(config, targetHost, targetPort, connectTimeoutMs, readTimeoutMs)
            is OutboundConfig.Socks5 -> dialSocks5(config, targetHost, targetPort, connectTimeoutMs, readTimeoutMs)
            is OutboundConfig.HttpConnect -> dialHttpConnect(config, targetHost, targetPort, connectTimeoutMs, readTimeoutMs)
        }
    }

    fun openUdpTunnel(
        targetHost: String,
        targetPort: Int,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 0,
    ): UdpTunnel {
        return when (config) {
            is OutboundConfig.Vless -> dialVlessUdp(config, targetHost, targetPort, connectTimeoutMs, readTimeoutMs)
            is OutboundConfig.Trojan -> dialTrojanUdp(config, targetHost, targetPort, connectTimeoutMs, readTimeoutMs)
            is OutboundConfig.Shadowsocks -> dialShadowsocksUdp(config, readTimeoutMs)
            is OutboundConfig.Socks5 -> dialSocks5Udp(config, connectTimeoutMs, readTimeoutMs)
            is OutboundConfig.HttpConnect -> throw IOException("HTTP proxy does not support UDP relay")
        }
    }

    /**
     * Tests real non-53 game UDP forwarding through the active proxy using an RFC 5389 STUN
     * Binding Request to Google STUN (port 19302), distinguishing true game UDP support from
     * DNS-only UDP (e.g., Cloudflare Workers) or TCP-only proxies.
     */
    fun probeUdpRelay(timeoutMs: Int = 3_500): UdpProbeResult {
        if (!supportsUdp) {
            return UdpProbeResult.Blocked("${config.protocolLabel} does not support UDP")
        }
        val stunTargets = listOf(
            "74.125.250.129" to 19302,
            "142.250.21.127" to 19302,
        )
        var lastErr: String? = null
        for ((host, port) in stunTargets) {
            val res = runCatching {
                val (req, txnId) = buildStunBindingRequest()
                val start = System.currentTimeMillis()
                openUdpTunnel(host, port, connectTimeoutMs = timeoutMs, readTimeoutMs = timeoutMs).use { udp ->
                    udp.send(host, port, req)
                    val reply = udp.receive()
                        ?: throw IOException("No UDP reply from $host:$port")
                    if (!isValidStunBindingResponse(reply.payload, txnId)) {
                        throw IOException("Unexpected UDP payload (${reply.payload.size} B)")
                    }
                    val rtt = (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
                    UdpProbeResult.Supported(rttMs = rtt, fullCone = supportsFullConeUdp)
                }
            }
            if (res.isSuccess) return res.getOrThrow()
            lastErr = res.exceptionOrNull()?.message
        }

        // Check if DNS UDP/53 works while arbitrary game UDP ports are blocked (typical of CF Workers)
        val dnsOnly = runCatching {
            val dnsQuery = buildSimpleDnsQuery("one.one.one.one")
            openUdpTunnel("1.1.1.1", 53, connectTimeoutMs = 2_500, readTimeoutMs = 2_500).use { udp ->
                udp.send("1.1.1.1", 53, dnsQuery)
                val reply = udp.receive()
                reply != null && reply.payload.size >= 12
            }
        }.getOrDefault(false)

        return if (dnsOnly) {
            UdpProbeResult.DnsOnly("Proxy allows DNS UDP/53 only; game UDP ports are blocked by server")
        } else {
            UdpProbeResult.Blocked(lastErr ?: "Server did not reply to UDP test (UDP disabled on server)")
        }
    }

    private fun openProtectedSocket(host: String, port: Int, timeoutMs: Int, readTimeoutMs: Int = 0): Socket {
        val socket = Socket()
        protectSocket(socket)
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.connect(InetSocketAddress(host, port), timeoutMs)
        socket.soTimeout = readTimeoutMs
        return socket
    }

    private fun wrapTls(raw: Socket, sni: String, allowInsecure: Boolean): SSLSocket {
        val factory = if (allowInsecure) {
            val ctx = SSLContext.getInstance("TLS")
            val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            })
            ctx.init(null, trustAll, SecureRandom())
            ctx.socketFactory
        } else {
            SSLContext.getDefault().socketFactory
        }
        val sslSocket = factory.createSocket(raw, sni, raw.port, true) as SSLSocket
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && sni.isNotBlank() && !isIpLiteral(sni)) {
            val params = sslSocket.sslParameters
            params.serverNames = listOf(SNIHostName(sni))
            sslSocket.sslParameters = params
        }
        sslSocket.startHandshake()
        return sslSocket
    }

    // region VLESS (TCP / WebSocket + TLS / Plain)

    private fun dialVless(
        cfg: OutboundConfig.Vless,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int,
        readTimeoutMs: Int,
    ): TunnelStream {
        val raw = openProtectedSocket(cfg.serverHost, cfg.serverPort, timeoutMs, readTimeoutMs)
        val transportSocket: Socket = try {
            if (cfg.useTls) wrapTls(raw, cfg.sni.ifBlank { cfg.serverHost }, cfg.allowInsecure) else raw
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }

        val baseStream: TunnelStream = try {
            if (cfg.transport == "ws") {
                upgradeWebSocket(
                    socket = transportSocket,
                    hostHeader = cfg.wsHost.ifBlank { cfg.sni.ifBlank { cfg.serverHost } },
                    path = cfg.wsPath.ifBlank { "/" },
                )
            } else {
                SocketTunnelStream(transportSocket)
            }
        } catch (t: Throwable) {
            runCatching { transportSocket.close() }
            throw t
        }

        // Build VLESS v0 TCP request header and coalesce it with the first client payload write
        // so Cloudflare Workers / edgetunnel always receive non-empty rawClientData for proxyIP retries.
        val header = ByteArrayOutputStream(64)
        header.write(0x00) // version 0
        header.write(cfg.uuidBytes) // 16-byte UUID
        header.write(0x00) // addons length = 0
        header.write(0x01) // command = TCP
        header.write((targetPort ushr 8) and 0xFF)
        header.write(targetPort and 0xFF)
        writeVlessAddress(header, targetHost)

        val coalescedOut = HeaderCoalescingOutputStream(baseStream.output, header.toByteArray())
        val vlessInput = VlessResponseStrippingInputStream(baseStream.input)
        return object : TunnelStream {
            override val input: InputStream = vlessInput
            override val output: OutputStream = coalescedOut
            override fun close() = baseStream.close()
        }
    }

    private fun dialVlessUdp(
        cfg: OutboundConfig.Vless,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int,
        readTimeoutMs: Int,
    ): UdpTunnel {
        val raw = openProtectedSocket(cfg.serverHost, cfg.serverPort, timeoutMs, readTimeoutMs)
        val transportSocket: Socket = try {
            if (cfg.useTls) wrapTls(raw, cfg.sni.ifBlank { cfg.serverHost }, cfg.allowInsecure) else raw
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }

        val baseStream: TunnelStream = try {
            if (cfg.transport == "ws") {
                upgradeWebSocket(
                    socket = transportSocket,
                    hostHeader = cfg.wsHost.ifBlank { cfg.sni.ifBlank { cfg.serverHost } },
                    path = cfg.wsPath.ifBlank { "/" },
                )
            } else {
                SocketTunnelStream(transportSocket)
            }
        } catch (t: Throwable) {
            runCatching { transportSocket.close() }
            throw t
        }

        val headerBuf = ByteArrayOutputStream(64)
        headerBuf.write(0x00) // version 0
        headerBuf.write(cfg.uuidBytes)
        headerBuf.write(0x00) // addons len
        headerBuf.write(0x02) // command = UDP
        headerBuf.write((targetPort ushr 8) and 0xFF)
        headerBuf.write(targetPort and 0xFF)
        writeVlessAddress(headerBuf, targetHost)
        val pendingHeader = headerBuf.toByteArray()

        val dataIn = DataInputStream(VlessResponseStrippingInputStream(baseStream.input))
        val out = baseStream.output
        return object : UdpTunnel {
            private var headerSent = false

            @Synchronized
            override fun send(targetHost: String, targetPort: Int, payload: ByteArray) {
                val frame = encodeVlessUdpFrame(payload)
                if (!headerSent) {
                    headerSent = true
                    // Coalesce VLESS UDP header + first datagram into a single write/WS frame
                    val combined = ByteArray(pendingHeader.size + frame.size)
                    System.arraycopy(pendingHeader, 0, combined, 0, pendingHeader.size)
                    System.arraycopy(frame, 0, combined, pendingHeader.size, frame.size)
                    out.write(combined)
                } else {
                    out.write(frame)
                }
                out.flush()
            }

            override fun receive(): UdpDatagram? {
                return try {
                    val len = dataIn.readUnsignedShort()
                    val buf = ByteArray(len)
                    dataIn.readFully(buf)
                    UdpDatagram(remoteHost = targetHost, remotePort = targetPort, payload = buf)
                } catch (_: Throwable) {
                    null
                }
            }

            override fun close() = baseStream.close()
        }
    }

    private fun writeVlessAddress(out: ByteArrayOutputStream, host: String) {
        val ipv4 = parseIpv4(host)
        if (ipv4 != null) {
            out.write(0x01)
            out.write(ipv4)
            return
        }
        val ipv6 = parseIpv6(host)
        if (ipv6 != null) {
            out.write(0x03)
            out.write(ipv6)
            return
        }
        val domainBytes = host.toByteArray(Charsets.UTF_8)
        out.write(0x02) // VLESS uses 0x02 for domain (unlike SOCKS5 which uses 0x03)
        out.write(domainBytes.size and 0xFF)
        out.write(domainBytes)
    }

    private class VlessResponseStrippingInputStream(private val upstream: InputStream) : InputStream() {
        private var headerStripped = false

        private fun ensureHeaderStripped() {
            if (headerStripped) return
            headerStripped = true
            val ver = upstream.read()
            if (ver == -1) throw EOFException("VLESS server closed connection before response header")
            val addonsLen = upstream.read()
            if (addonsLen == -1) throw EOFException("Incomplete VLESS response header")
            var remaining = addonsLen
            while (remaining > 0) {
                val skipped = upstream.skip(remaining.toLong())
                if (skipped <= 0) {
                    if (upstream.read() == -1) break
                    remaining--
                } else {
                    remaining -= skipped.toInt()
                }
            }
        }

        override fun read(): Int {
            ensureHeaderStripped()
            return upstream.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            ensureHeaderStripped()
            return upstream.read(b, off, len)
        }

        override fun close() = upstream.close()
    }

    // endregion

    // region Trojan (TCP / WebSocket + TLS)

    private fun dialTrojan(
        cfg: OutboundConfig.Trojan,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int,
        readTimeoutMs: Int,
    ): TunnelStream {
        val raw = openProtectedSocket(cfg.serverHost, cfg.serverPort, timeoutMs, readTimeoutMs)
        val ssl = try {
            wrapTls(raw, cfg.sni.ifBlank { cfg.serverHost }, cfg.allowInsecure)
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }

        val baseStream: TunnelStream = try {
            if (cfg.transport == "ws") {
                upgradeWebSocket(
                    socket = ssl,
                    hostHeader = cfg.wsHost.ifBlank { cfg.sni.ifBlank { cfg.serverHost } },
                    path = cfg.wsPath.ifBlank { "/" },
                )
            } else {
                SocketTunnelStream(ssl)
            }
        } catch (t: Throwable) {
            runCatching { ssl.close() }
            throw t
        }

        val header = ByteArrayOutputStream(128)
        header.write(cfg.passwordHashHex.toByteArray(Charsets.US_ASCII))
        header.write('\r'.code)
        header.write('\n'.code)
        header.write(0x01) // CMD = CONNECT
        writeSocks5Address(header, targetHost, targetPort)
        header.write('\r'.code)
        header.write('\n'.code)

        val coalescedOut = HeaderCoalescingOutputStream(baseStream.output, header.toByteArray())
        return object : TunnelStream {
            override val input: InputStream = baseStream.input
            override val output: OutputStream = coalescedOut
            override fun close() = baseStream.close()
        }
    }

    private fun dialTrojanUdp(
        cfg: OutboundConfig.Trojan,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int,
        readTimeoutMs: Int,
    ): UdpTunnel {
        val raw = openProtectedSocket(cfg.serverHost, cfg.serverPort, timeoutMs, readTimeoutMs)
        val ssl = try {
            wrapTls(raw, cfg.sni.ifBlank { cfg.serverHost }, cfg.allowInsecure)
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }

        val baseStream: TunnelStream = try {
            if (cfg.transport == "ws") {
                upgradeWebSocket(
                    socket = ssl,
                    hostHeader = cfg.wsHost.ifBlank { cfg.sni.ifBlank { cfg.serverHost } },
                    path = cfg.wsPath.ifBlank { "/" },
                )
            } else {
                SocketTunnelStream(ssl)
            }
        } catch (t: Throwable) {
            runCatching { ssl.close() }
            throw t
        }

        val headerBuf = ByteArrayOutputStream(128)
        headerBuf.write(cfg.passwordHashHex.toByteArray(Charsets.US_ASCII))
        headerBuf.write('\r'.code)
        headerBuf.write('\n'.code)
        headerBuf.write(0x03) // CMD = UDP ASSOCIATE
        writeSocks5Address(headerBuf, targetHost, targetPort)
        headerBuf.write('\r'.code)
        headerBuf.write('\n'.code)
        val pendingHeader = headerBuf.toByteArray()

        val dataIn = DataInputStream(baseStream.input)
        val out = baseStream.output
        return object : UdpTunnel {
            private var headerSent = false

            @Synchronized
            override fun send(targetHost: String, targetPort: Int, payload: ByteArray) {
                val pkt = encodeTrojanUdpPacket(targetHost, targetPort, payload)
                if (!headerSent) {
                    headerSent = true
                    val combined = ByteArray(pendingHeader.size + pkt.size)
                    System.arraycopy(pendingHeader, 0, combined, 0, pendingHeader.size)
                    System.arraycopy(pkt, 0, combined, pendingHeader.size, pkt.size)
                    out.write(combined)
                } else {
                    out.write(pkt)
                }
                out.flush()
            }

            override fun receive(): UdpDatagram? {
                return try {
                    decodeTrojanUdpPacketWithSource(dataIn)
                } catch (_: Throwable) {
                    null
                }
            }

            override fun close() = baseStream.close()
        }
    }

    // endregion

    // region Shadowsocks AEAD

    private fun dialShadowsocks(
        cfg: OutboundConfig.Shadowsocks,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int,
        readTimeoutMs: Int,
    ): TunnelStream {
        val keySize = when (cfg.method) {
            "aes-128-gcm" -> 16
            "aes-256-gcm", "chacha20-poly1305" -> 32
            else -> throw IOException("Unsupported Shadowsocks cipher: ${cfg.method}")
        }
        val masterKey = evpBytesToKey(cfg.password.toByteArray(Charsets.UTF_8), keySize)
        val socket = openProtectedSocket(cfg.serverHost, cfg.serverPort, timeoutMs, readTimeoutMs)
        val out = ShadowsocksAeadOutputStream(socket.getOutputStream(), cfg.method, masterKey, keySize)
        val inp = ShadowsocksAeadInputStream(socket.getInputStream(), cfg.method, masterKey, keySize)

        // Write SOCKS5 target address as first encrypted payload
        val addrBuf = ByteArrayOutputStream(64)
        writeSocks5Address(addrBuf, targetHost, targetPort)
        try {
            out.write(addrBuf.toByteArray())
            out.flush()
        } catch (t: Throwable) {
            runCatching { socket.close() }
            throw t
        }

        return SocketTunnelStream(socket, inp, out)
    }

    private fun dialShadowsocksUdp(cfg: OutboundConfig.Shadowsocks, readTimeoutMs: Int): UdpTunnel {
        val keySize = when (cfg.method) {
            "aes-128-gcm" -> 16
            "aes-256-gcm", "chacha20-poly1305" -> 32
            else -> throw IOException("Unsupported Shadowsocks cipher: ${cfg.method}")
        }
        val masterKey = evpBytesToKey(cfg.password.toByteArray(Charsets.UTF_8), keySize)
        val serverAddr = InetAddress.getByName(cfg.serverHost)
        val udpSocket = DatagramSocket()
        protectDatagram(udpSocket)
        udpSocket.soTimeout = readTimeoutMs

        return object : UdpTunnel {
            private val recvBuf = ByteArray(65535)

            override fun send(targetHost: String, targetPort: Int, payload: ByteArray) {
                val encrypted = encodeShadowsocksAeadUdpPacket(
                    method = cfg.method,
                    masterKey = masterKey,
                    keySize = keySize,
                    targetHost = targetHost,
                    targetPort = targetPort,
                    payload = payload,
                )
                udpSocket.send(DatagramPacket(encrypted, encrypted.size, serverAddr, cfg.serverPort))
            }

            override fun receive(): UdpDatagram? {
                while (!udpSocket.isClosed) {
                    val pkt = DatagramPacket(recvBuf, recvBuf.size)
                    try {
                        udpSocket.receive(pkt)
                    } catch (_: Throwable) {
                        return null
                    }
                    val decoded = runCatching {
                        decodeShadowsocksAeadUdpPacketWithSource(
                            method = cfg.method,
                            masterKey = masterKey,
                            keySize = keySize,
                            packet = recvBuf,
                            length = pkt.length,
                        )
                    }.getOrNull()
                    if (decoded != null) return decoded
                }
                return null
            }

            override fun close() {
                runCatching { udpSocket.close() }
            }
        }
    }

    private class ShadowsocksAeadOutputStream(
        private val rawOut: OutputStream,
        private val method: String,
        private val masterKey: ByteArray,
        private val keySize: Int,
    ) : OutputStream() {
        private var saltSent = false
        private lateinit var subKey: ByteArray
        private val nonce = ByteArray(12)

        private fun initIfNeeded() {
            if (saltSent) return
            saltSent = true
            val salt = ByteArray(keySize).also { SecureRandom().nextBytes(it) }
            subKey = hkdfSha1(masterKey, salt, "ss-subkey".toByteArray(Charsets.US_ASCII), keySize)
            rawOut.write(salt)
        }

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            initIfNeeded()
            var offset = off
            var remaining = len
            while (remaining > 0) {
                val chunkLen = remaining.coerceAtMost(0x3FFF)
                val lenBytes = byteArrayOf(((chunkLen ushr 8) and 0xFF).toByte(), (chunkLen and 0xFF).toByte())
                val encLen = aeadEncrypt(method, subKey, nonce, lenBytes, 0, 2)
                incrementLittleEndianNonce(nonce)
                val encPayload = aeadEncrypt(method, subKey, nonce, b, offset, chunkLen)
                incrementLittleEndianNonce(nonce)
                rawOut.write(encLen)
                rawOut.write(encPayload)
                offset += chunkLen
                remaining -= chunkLen
            }
        }

        override fun flush() = rawOut.flush()
        override fun close() = rawOut.close()
    }

    private class ShadowsocksAeadInputStream(
        private val rawIn: InputStream,
        private val method: String,
        private val masterKey: ByteArray,
        private val keySize: Int,
    ) : InputStream() {
        private val dataIn = DataInputStream(rawIn)
        private var saltRead = false
        private lateinit var subKey: ByteArray
        private val nonce = ByteArray(12)
        private var currentChunk: ByteArray = ByteArray(0)
        private var chunkPos = 0

        private fun readNextChunk(): Boolean {
            if (!saltRead) {
                saltRead = true
                val salt = ByteArray(keySize)
                try {
                    dataIn.readFully(salt)
                } catch (_: EOFException) {
                    return false
                }
                subKey = hkdfSha1(masterKey, salt, "ss-subkey".toByteArray(Charsets.US_ASCII), keySize)
            }
            val encLen = ByteArray(2 + 16)
            try {
                dataIn.readFully(encLen)
            } catch (_: EOFException) {
                return false
            }
            val lenPlain = aeadDecrypt(method, subKey, nonce, encLen)
            incrementLittleEndianNonce(nonce)
            val payloadLen = ((lenPlain[0].toInt() and 0xFF) shl 8) or (lenPlain[1].toInt() and 0xFF)
            if (payloadLen <= 0 || payloadLen > 0x3FFF) return false

            val encPayload = ByteArray(payloadLen + 16)
            dataIn.readFully(encPayload)
            currentChunk = aeadDecrypt(method, subKey, nonce, encPayload)
            incrementLittleEndianNonce(nonce)
            chunkPos = 0
            return true
        }

        override fun read(): Int {
            while (chunkPos >= currentChunk.size) {
                if (!readNextChunk()) return -1
            }
            return currentChunk[chunkPos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (chunkPos >= currentChunk.size) {
                if (!readNextChunk()) return -1
            }
            val available = currentChunk.size - chunkPos
            val toCopy = len.coerceAtMost(available)
            System.arraycopy(currentChunk, chunkPos, b, off, toCopy)
            chunkPos += toCopy
            return toCopy
        }

        override fun close() = rawIn.close()
    }

    // endregion

    // region SOCKS5 Client

    private fun dialSocks5(
        cfg: OutboundConfig.Socks5,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int,
        readTimeoutMs: Int,
    ): TunnelStream {
        val socket = openProtectedSocket(cfg.serverHost, cfg.serverPort, timeoutMs, readTimeoutMs)
        try {
            val out = socket.getOutputStream()
            val inp = DataInputStream(BufferedInputStream(socket.getInputStream()))

            val hasAuth = !cfg.username.isNullOrEmpty()
            if (hasAuth) {
                out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
            } else {
                out.write(byteArrayOf(0x05, 0x01, 0x00))
            }
            out.flush()

            val ver = inp.readUnsignedByte()
            val method = inp.readUnsignedByte()
            if (ver != 0x05) throw IOException("Invalid SOCKS5 server version: $ver")

            if (method == 0x02) {
                val uBytes = (cfg.username ?: "").toByteArray(Charsets.UTF_8)
                val pBytes = (cfg.password ?: "").toByteArray(Charsets.UTF_8)
                val authBuf = ByteArrayOutputStream(3 + uBytes.size + pBytes.size)
                authBuf.write(0x01)
                authBuf.write(uBytes.size)
                authBuf.write(uBytes)
                authBuf.write(pBytes.size)
                authBuf.write(pBytes)
                out.write(authBuf.toByteArray())
                out.flush()
                inp.readUnsignedByte() // auth version
                val status = inp.readUnsignedByte()
                if (status != 0x00) throw IOException("SOCKS5 authentication rejected ($status)")
            } else if (method != 0x00) {
                throw IOException("Unsupported SOCKS5 auth method: $method")
            }

            // CONNECT request
            val req = ByteArrayOutputStream(64)
            req.write(0x05) // VER
            req.write(0x01) // CMD CONNECT
            req.write(0x00) // RSV
            writeSocks5Address(req, targetHost, targetPort)
            out.write(req.toByteArray())
            out.flush()

            val respVer = inp.readUnsignedByte()
            val rep = inp.readUnsignedByte()
            inp.readUnsignedByte() // RSV
            val atyp = inp.readUnsignedByte()
            if (respVer != 0x05 || rep != 0x00) {
                throw IOException("SOCKS5 CONNECT failed with code $rep")
            }
            when (atyp) {
                0x01 -> inp.readFully(ByteArray(4 + 2))
                0x03 -> {
                    val dLen = inp.readUnsignedByte()
                    inp.readFully(ByteArray(dLen + 2))
                }
                0x04 -> inp.readFully(ByteArray(16 + 2))
            }
            return SocketTunnelStream(socket, inp, out)
        } catch (t: Throwable) {
            runCatching { socket.close() }
            throw t
        }
    }

    private fun dialSocks5Udp(cfg: OutboundConfig.Socks5, timeoutMs: Int, readTimeoutMs: Int): UdpTunnel {
        val controlSocket = openProtectedSocket(cfg.serverHost, cfg.serverPort, timeoutMs, 0)
        try {
            val out = controlSocket.getOutputStream()
            val inp = DataInputStream(BufferedInputStream(controlSocket.getInputStream()))

            val hasAuth = !cfg.username.isNullOrEmpty()
            if (hasAuth) {
                out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
            } else {
                out.write(byteArrayOf(0x05, 0x01, 0x00))
            }
            out.flush()

            val ver = inp.readUnsignedByte()
            val method = inp.readUnsignedByte()
            if (ver != 0x05) throw IOException("Invalid SOCKS5 server version: $ver")

            if (method == 0x02) {
                val uBytes = (cfg.username ?: "").toByteArray(Charsets.UTF_8)
                val pBytes = (cfg.password ?: "").toByteArray(Charsets.UTF_8)
                val authBuf = ByteArrayOutputStream(3 + uBytes.size + pBytes.size)
                authBuf.write(0x01)
                authBuf.write(uBytes.size)
                authBuf.write(uBytes)
                authBuf.write(pBytes.size)
                authBuf.write(pBytes)
                out.write(authBuf.toByteArray())
                out.flush()
                inp.readUnsignedByte()
                val status = inp.readUnsignedByte()
                if (status != 0x00) throw IOException("SOCKS5 auth rejected ($status)")
            } else if (method != 0x00) {
                throw IOException("Unsupported SOCKS5 auth method: $method")
            }

            // UDP ASSOCIATE request (0.0.0.0:0)
            out.write(byteArrayOf(0x05, 0x03, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            out.flush()

            val respVer = inp.readUnsignedByte()
            val rep = inp.readUnsignedByte()
            inp.readUnsignedByte() // RSV
            val atyp = inp.readUnsignedByte()
            if (respVer != 0x05 || rep != 0x00) {
                throw IOException("SOCKS5 UDP ASSOCIATE failed ($rep)")
            }

            val bndHost = when (atyp) {
                0x01 -> {
                    val b = ByteArray(4)
                    inp.readFully(b)
                    InetAddress.getByAddress(b).hostAddress ?: cfg.serverHost
                }
                0x03 -> {
                    val dLen = inp.readUnsignedByte()
                    val b = ByteArray(dLen)
                    inp.readFully(b)
                    String(b, Charsets.UTF_8)
                }
                0x04 -> {
                    val b = ByteArray(16)
                    inp.readFully(b)
                    InetAddress.getByAddress(b).hostAddress ?: cfg.serverHost
                }
                else -> cfg.serverHost
            }
            val bndPort = inp.readUnsignedShort()
            val relayHost = if (bndHost == "0.0.0.0" || bndHost == "::") cfg.serverHost else bndHost
            val relayAddr = InetAddress.getByName(relayHost)
            val relayPort = if (bndPort > 0) bndPort else cfg.serverPort

            val udpSocket = DatagramSocket()
            protectDatagram(udpSocket)
            udpSocket.soTimeout = readTimeoutMs

            return object : UdpTunnel {
                private val recvBuf = ByteArray(65535)

                override fun send(targetHost: String, targetPort: Int, payload: ByteArray) {
                    val wrapped = encodeSocks5UdpDatagram(targetHost, targetPort, payload)
                    udpSocket.send(DatagramPacket(wrapped, wrapped.size, relayAddr, relayPort))
                }

                override fun receive(): UdpDatagram? {
                    while (!udpSocket.isClosed) {
                        val pkt = DatagramPacket(recvBuf, recvBuf.size)
                        try {
                            udpSocket.receive(pkt)
                        } catch (_: Throwable) {
                            return null
                        }
                        val decoded = runCatching {
                            decodeSocks5UdpDatagramWithSource(recvBuf, pkt.length)
                        }.getOrNull()
                        if (decoded != null) return decoded
                    }
                    return null
                }

                override fun close() {
                    runCatching { udpSocket.close() }
                    runCatching { controlSocket.close() }
                }
            }
        } catch (t: Throwable) {
            runCatching { controlSocket.close() }
            throw t
        }
    }

    // endregion

    // region HTTP/HTTPS CONNECT Client

    private fun dialHttpConnect(
        cfg: OutboundConfig.HttpConnect,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int,
        readTimeoutMs: Int,
    ): TunnelStream {
        val raw = openProtectedSocket(cfg.serverHost, cfg.serverPort, timeoutMs, readTimeoutMs)
        val socket: Socket = try {
            if (cfg.useTls) wrapTls(raw, cfg.serverHost, allowInsecure = false) else raw
        } catch (t: Throwable) {
            runCatching { raw.close() }
            throw t
        }

        try {
            val out = socket.getOutputStream()
            val inp = BufferedInputStream(socket.getInputStream())
            val sb = StringBuilder()
            sb.append("CONNECT $targetHost:$targetPort HTTP/1.1\r\n")
            sb.append("Host: $targetHost:$targetPort\r\n")
            sb.append("Proxy-Connection: Keep-Alive\r\n")
            if (!cfg.username.isNullOrEmpty()) {
                val creds = "${cfg.username}:${cfg.password.orEmpty()}".toByteArray(Charsets.UTF_8)
                val encoded = Base64.encodeToString(creds, Base64.NO_WRAP)
                sb.append("Proxy-Authorization: Basic $encoded\r\n")
            }
            sb.append("\r\n")
            out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            out.flush()

            val statusLine = readHttpLine(inp) ?: throw EOFException("HTTP proxy closed connection")
            if (!statusLine.contains(" 200")) {
                throw IOException("HTTP proxy rejected CONNECT: $statusLine")
            }
            while (true) {
                val line = readHttpLine(inp) ?: break
                if (line.isEmpty()) break
            }
            return SocketTunnelStream(socket, inp, out)
        } catch (t: Throwable) {
            runCatching { socket.close() }
            throw t
        }
    }

    // endregion

    // region RFC 6455 WebSocket Transport

    private fun upgradeWebSocket(socket: Socket, hostHeader: String, path: String): TunnelStream {
        val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val req = buildString {
            append("GET $cleanPath HTTP/1.1\r\n")
            append("Host: $hostHeader\r\n")
            append("User-Agent: Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: $wsKey\r\n")
            append("Sec-WebSocket-Version: 13\r\n")
            append("\r\n")
        }
        val out = socket.getOutputStream()
        val inp = BufferedInputStream(socket.getInputStream())
        out.write(req.toByteArray(Charsets.ISO_8859_1))
        out.flush()

        val statusLine = readHttpLine(inp) ?: throw EOFException("WebSocket upgrade closed")
        if (!statusLine.contains(" 101")) {
            throw IOException("WebSocket upgrade failed: $statusLine")
        }
        while (true) {
            val line = readHttpLine(inp) ?: break
            if (line.isEmpty()) break
        }
        val wsOut = WebSocketFrameOutputStream(out)
        val wsIn = WebSocketFrameInputStream(inp, wsOut)
        return SocketTunnelStream(socket, wsIn, wsOut)
    }

    private class WebSocketFrameOutputStream(private val rawOut: OutputStream) : OutputStream() {
        private val rng = SecureRandom()

        @Synchronized
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        @Synchronized
        override fun write(b: ByteArray, off: Int, len: Int) {
            writeFrame(0x82, b, off, len)
        }

        @Synchronized
        fun writePong(payload: ByteArray) {
            writeFrame(0x8A, payload, 0, payload.size)
            rawOut.flush()
        }

        private fun writeFrame(firstByte: Int, b: ByteArray, off: Int, len: Int) {
            val header = ByteArrayOutputStream(14)
            header.write(firstByte)
            when {
                len < 126 -> header.write(0x80 or len)
                len <= 65535 -> {
                    header.write(0x80 or 126)
                    header.write((len ushr 8) and 0xFF)
                    header.write(len and 0xFF)
                }
                else -> {
                    header.write(0x80 or 127)
                    val l = len.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        header.write(((l ushr shift) and 0xFF).toInt())
                    }
                }
            }
            val mask = ByteArray(4).also { rng.nextBytes(it) }
            header.write(mask)
            val masked = ByteArray(len)
            for (i in 0 until len) {
                masked[i] = (b[off + i].toInt() xor mask[i and 3].toInt()).toByte()
            }
            rawOut.write(header.toByteArray())
            rawOut.write(masked)
        }

        override fun flush() = rawOut.flush()
        override fun close() = rawOut.close()
    }

    private class WebSocketFrameInputStream(
        private val rawIn: InputStream,
        private val wsOut: WebSocketFrameOutputStream,
    ) : InputStream() {
        private val dataIn = DataInputStream(rawIn)
        private var buffer = ByteArray(0)
        private var pos = 0

        private fun readNextFrame(): Boolean {
            while (true) {
                val b0 = rawIn.read()
                if (b0 == -1) return false
                val b1 = rawIn.read()
                if (b1 == -1) return false

                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    len = dataIn.readUnsignedShort().toLong()
                } else if (len == 127L) {
                    len = dataIn.readLong()
                }
                if (len < 0 || len > 16 * 1024 * 1024) return false

                val mask = if (masked) ByteArray(4).also { dataIn.readFully(it) } else null
                val payload = ByteArray(len.toInt())
                dataIn.readFully(payload)
                if (mask != null) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                    }
                }

                when (opcode) {
                    0x08 -> return false // Close
                    0x09 -> runCatching { wsOut.writePong(payload) } // Ping -> Pong
                    0x0A -> continue // Pong
                    else -> {
                        if (payload.isNotEmpty()) {
                            buffer = payload
                            pos = 0
                            return true
                        }
                    }
                }
            }
        }

        override fun read(): Int {
            while (pos >= buffer.size) {
                if (!readNextFrame()) return -1
            }
            return buffer[pos++].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (pos >= buffer.size) {
                if (!readNextFrame()) return -1
            }
            val avail = buffer.size - pos
            val n = len.coerceAtMost(avail)
            System.arraycopy(buffer, pos, b, off, n)
            pos += n
            return n
        }

        override fun close() = rawIn.close()
    }

    // endregion

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parseNode(node: ProxyNode): OutboundParseResult {
            val raw = node.rawUri.trim()
            if (raw.startsWith("{")) {
                return parseSingBoxOutboundJson(raw)
            }
            val proto = node.protocol.uppercase()
            val scheme = raw.substringBefore("://", "").lowercase()

            return when {
                scheme == "vless" || proto == "VLESS" -> parseVlessUri(raw, node)
                scheme == "trojan" || proto == "TROJAN" -> parseTrojanUri(raw, node)
                scheme == "ss" || proto == "SHADOWSOCKS" -> parseShadowsocksUri(raw, node)
                scheme == "socks" || scheme == "socks5" || proto == "SOCKS" || proto == "SOCKS5" ->
                    parseSocks5Uri(raw, node)
                scheme == "http" || scheme == "https" || proto == "HTTP" || proto == "HTTPS" ->
                    parseHttpUri(raw, node, scheme == "https" || proto == "HTTPS")
                proto in setOf("WARP", "WIREGUARD", "PSIPHON", "HYSTERIA2", "TUIC", "VMESS") ->
                    OutboundParseResult.Unsupported(
                        "$proto requires the native Go sing-box/hiddify-core engine. " +
                            "Use a VLESS (TLS/WS), Trojan, Shadowsocks, SOCKS5, or HTTP proxy config."
                    )
                else -> OutboundParseResult.Unsupported("Unsupported protocol: $proto")
            }
        }

        private fun parseVlessUri(raw: String, node: ProxyNode): OutboundParseResult {
            val uri = runCatching { URI(raw) }.getOrNull()
                ?: return OutboundParseResult.Unsupported("Invalid VLESS URI")
            val host = uri.host?.takeIf { it.isNotBlank() } ?: node.serverHost
            val port = if (uri.port > 0) uri.port else node.serverPort
            val uuidStr = uri.rawUserInfo?.substringBefore(":")?.trim().orEmpty()
            val uuidBytes = parseUuidBytes(uuidStr)
                ?: return OutboundParseResult.Unsupported("Invalid VLESS UUID")

            val params = parseQueryParams(uri.rawQuery)
            val security = params["security"]?.lowercase() ?: if (port == 443) "tls" else "none"
            if (security == "reality") {
                return OutboundParseResult.Unsupported(
                    "VLESS+REALITY requires the native sing-box core. Use VLESS+TLS, VLESS+WS, Trojan, Shadowsocks, or SOCKS5."
                )
            }
            val transport = params["type"]?.lowercase() ?: "tcp"
            if (transport != "tcp" && transport != "ws") {
                return OutboundParseResult.Unsupported(
                    "VLESS transport '$transport' is not supported without native core (TCP and WebSocket are supported)."
                )
            }
            val sni = params["sni"]?.takeIf { it.isNotBlank() }
                ?: params["host"]?.takeIf { it.isNotBlank() }
                ?: host
            val wsPath = params["path"]?.takeIf { it.isNotBlank() } ?: "/"
            val wsHost = params["host"]?.takeIf { it.isNotBlank() } ?: sni
            val allowInsecure = params["allowinsecure"] == "1" || params["insecure"] == "1" ||
                params["allowinsecure"] == "true"

            return OutboundParseResult.Supported(
                OutboundConfig.Vless(
                    serverHost = host,
                    serverPort = port,
                    uuidBytes = uuidBytes,
                    useTls = security == "tls",
                    sni = sni,
                    allowInsecure = allowInsecure,
                    transport = transport,
                    wsPath = wsPath,
                    wsHost = wsHost,
                )
            )
        }

        private fun parseTrojanUri(raw: String, node: ProxyNode): OutboundParseResult {
            val uri = runCatching { URI(raw) }.getOrNull()
                ?: return OutboundParseResult.Unsupported("Invalid Trojan URI")
            val host = uri.host?.takeIf { it.isNotBlank() } ?: node.serverHost
            val port = if (uri.port > 0) uri.port else node.serverPort
            val password = uri.rawUserInfo?.let { urlDecode(it) }.orEmpty()
            if (password.isBlank()) return OutboundParseResult.Unsupported("Trojan password is missing")

            val params = parseQueryParams(uri.rawQuery)
            val transport = params["type"]?.lowercase() ?: "tcp"
            if (transport != "tcp" && transport != "ws") {
                return OutboundParseResult.Unsupported("Trojan transport '$transport' is not supported")
            }
            val sni = params["sni"]?.takeIf { it.isNotBlank() }
                ?: params["peer"]?.takeIf { it.isNotBlank() }
                ?: host
            val wsPath = params["path"]?.takeIf { it.isNotBlank() } ?: "/"
            val wsHost = params["host"]?.takeIf { it.isNotBlank() } ?: sni
            val allowInsecure = params["allowinsecure"] == "1" || params["insecure"] == "1" ||
                params["allowinsecure"] == "true"

            return OutboundParseResult.Supported(
                OutboundConfig.Trojan(
                    serverHost = host,
                    serverPort = port,
                    passwordHashHex = sha224Hex(password),
                    sni = sni,
                    allowInsecure = allowInsecure,
                    transport = transport,
                    wsPath = wsPath,
                    wsHost = wsHost,
                )
            )
        }

        private fun parseShadowsocksUri(raw: String, node: ProxyNode): OutboundParseResult {
            val withoutScheme = raw.removePrefix("ss://").substringBefore("#").substringBefore("?")
            val method: String
            val password: String
            val host: String
            val port: Int

            if (withoutScheme.contains("@")) {
                val userPart = withoutScheme.substringBefore("@")
                val hostPart = withoutScheme.substringAfter("@")
                val decodedUser = if (userPart.contains(":")) {
                    urlDecode(userPart)
                } else {
                    decodeBase64UrlSafe(userPart) ?: userPart
                }
                method = decodedUser.substringBefore(":").lowercase()
                password = decodedUser.substringAfter(":", "")
                val uri = runCatching { URI("ss://$hostPart") }.getOrNull()
                host = uri?.host ?: node.serverHost
                port = uri?.port?.takeIf { it > 0 } ?: node.serverPort
            } else {
                val decoded = decodeBase64UrlSafe(withoutScheme)
                    ?: return OutboundParseResult.Unsupported("Invalid Shadowsocks URI")
                val creds = decoded.substringBeforeLast("@")
                val hostPort = decoded.substringAfterLast("@")
                method = creds.substringBefore(":").lowercase()
                password = creds.substringAfter(":", "")
                val uri = runCatching { URI("ss://$hostPort") }.getOrNull()
                host = uri?.host ?: node.serverHost
                port = uri?.port?.takeIf { it > 0 } ?: node.serverPort
            }

            if (method !in setOf("aes-128-gcm", "aes-256-gcm", "chacha20-poly1305")) {
                return OutboundParseResult.Unsupported(
                    "Shadowsocks cipher '$method' is not supported (use aes-128-gcm, aes-256-gcm, or chacha20-poly1305)."
                )
            }
            if (method == "chacha20-poly1305" && Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                return OutboundParseResult.Unsupported("chacha20-poly1305 requires Android 9+")
            }
            return OutboundParseResult.Supported(
                OutboundConfig.Shadowsocks(host, port, method, password)
            )
        }

        private fun parseSocks5Uri(raw: String, node: ProxyNode): OutboundParseResult {
            val uri = runCatching { URI(raw) }.getOrNull()
            val host = uri?.host?.takeIf { it.isNotBlank() } ?: node.serverHost
            val port = uri?.port?.takeIf { it > 0 } ?: node.serverPort
            if (host.isBlank()) return OutboundParseResult.Unsupported("SOCKS5 server host is missing")
            val userInfo = uri?.rawUserInfo?.let {
                if (it.contains(":")) urlDecode(it) else decodeBase64UrlSafe(it) ?: urlDecode(it)
            }
            val username = userInfo?.substringBefore(":")?.takeIf { it.isNotBlank() }
            val password = userInfo?.substringAfter(":", "")?.takeIf { it.isNotBlank() }
            return OutboundParseResult.Supported(OutboundConfig.Socks5(host, port, username, password))
        }

        private fun parseHttpUri(raw: String, node: ProxyNode, useTls: Boolean): OutboundParseResult {
            val uri = runCatching { URI(raw) }.getOrNull()
            val host = uri?.host?.takeIf { it.isNotBlank() } ?: node.serverHost
            val port = uri?.port?.takeIf { it > 0 } ?: node.serverPort
            if (host.isBlank()) return OutboundParseResult.Unsupported("HTTP proxy host is missing")
            val userInfo = uri?.rawUserInfo?.let { urlDecode(it) }
            val username = userInfo?.substringBefore(":")?.takeIf { it.isNotBlank() }
            val password = userInfo?.substringAfter(":", "")?.takeIf { it.isNotBlank() }
            return OutboundParseResult.Supported(OutboundConfig.HttpConnect(host, port, useTls, username, password))
        }

        private fun parseSingBoxOutboundJson(rawJson: String): OutboundParseResult {
            return runCatching {
                val obj = json.parseToJsonElement(rawJson).jsonObject
                val type = obj["type"]?.jsonPrimitive?.content?.lowercase().orEmpty()
                val host = obj["server"]?.jsonPrimitive?.content.orEmpty()
                val port = obj["server_port"]?.jsonPrimitive?.content?.toIntOrNull() ?: 443
                val tlsObj = obj["tls"]?.jsonObject
                val tlsEnabled = tlsObj?.get("enabled")?.jsonPrimitive?.content == "true"
                val sni = tlsObj?.get("server_name")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: host
                val insecure = tlsObj?.get("insecure")?.jsonPrimitive?.content == "true"
                val transportObj = obj["transport"]?.jsonObject
                val transport = transportObj?.get("type")?.jsonPrimitive?.content?.lowercase() ?: "tcp"
                val wsPath = transportObj?.get("path")?.jsonPrimitive?.content ?: "/"

                when (type) {
                    "vless" -> {
                        if (tlsObj?.get("reality") != null) {
                            return OutboundParseResult.Unsupported("VLESS+REALITY requires native sing-box core.")
                        }
                        val uuid = parseUuidBytes(obj["uuid"]?.jsonPrimitive?.content.orEmpty())
                            ?: return OutboundParseResult.Unsupported("Invalid VLESS UUID in JSON")
                        OutboundParseResult.Supported(
                            OutboundConfig.Vless(host, port, uuid, tlsEnabled, sni, insecure, transport, wsPath, sni)
                        )
                    }
                    "trojan" -> {
                        val pwd = obj["password"]?.jsonPrimitive?.content.orEmpty()
                        OutboundParseResult.Supported(
                            OutboundConfig.Trojan(host, port, sha224Hex(pwd), sni, insecure, transport, wsPath, sni)
                        )
                    }
                    "shadowsocks" -> {
                        val method = obj["method"]?.jsonPrimitive?.content?.lowercase().orEmpty()
                        val pwd = obj["password"]?.jsonPrimitive?.content.orEmpty()
                        OutboundParseResult.Supported(OutboundConfig.Shadowsocks(host, port, method, pwd))
                    }
                    "socks" -> OutboundParseResult.Supported(
                        OutboundConfig.Socks5(
                            host, port,
                            obj["username"]?.jsonPrimitive?.content,
                            obj["password"]?.jsonPrimitive?.content,
                        )
                    )
                    "http" -> OutboundParseResult.Supported(
                        OutboundConfig.HttpConnect(
                            host, port, tlsEnabled,
                            obj["username"]?.jsonPrimitive?.content,
                            obj["password"]?.jsonPrimitive?.content,
                        )
                    )
                    else -> OutboundParseResult.Unsupported("sing-box outbound '$type' requires native core.")
                }
            }.getOrElse { OutboundParseResult.Unsupported("Failed to parse JSON outbound: ${it.message}") }
        }

        private fun parseQueryParams(rawQuery: String?): Map<String, String> {
            if (rawQuery.isNullOrBlank()) return emptyMap()
            return rawQuery.split("&").mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else part.substring(0, idx).lowercase() to urlDecode(part.substring(idx + 1))
            }.toMap()
        }

        private fun urlDecode(s: String): String =
            runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

        private fun decodeBase64UrlSafe(input: String): String? = runCatching {
            val norm = input.replace('-', '+').replace('_', '/')
            val pad = (4 - norm.length % 4) % 4
            String(Base64.decode(norm + "=".repeat(pad), Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()

        private fun parseUuidBytes(uuid: String): ByteArray? {
            val hex = uuid.replace("-", "").trim()
            if (hex.length != 32) return null
            val out = ByteArray(16)
            for (i in 0 until 16) {
                val hi = Character.digit(hex[i * 2], 16)
                val lo = Character.digit(hex[i * 2 + 1], 16)
                if (hi < 0 || lo < 0) return null
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }

        private fun sha224Hex(text: String): String {
            val digest = MessageDigest.getInstance("SHA-224").digest(text.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun writeSocks5Address(out: ByteArrayOutputStream, host: String, port: Int) {
            val ipv4 = parseIpv4(host)
            if (ipv4 != null) {
                out.write(0x01)
                out.write(ipv4)
            } else {
                val ipv6 = parseIpv6(host)
                if (ipv6 != null) {
                    out.write(0x04)
                    out.write(ipv6)
                } else {
                    val domain = host.toByteArray(Charsets.UTF_8)
                    out.write(0x03)
                    out.write(domain.size and 0xFF)
                    out.write(domain)
                }
            }
            out.write((port ushr 8) and 0xFF)
            out.write(port and 0xFF)
        }

        private fun parseIpv4(host: String): ByteArray? {
            val parts = host.split('.')
            if (parts.size != 4) return null
            val bytes = ByteArray(4)
            for (i in 0..3) {
                val v = parts[i].toIntOrNull() ?: return null
                if (v !in 0..255) return null
                bytes[i] = v.toByte()
            }
            return bytes
        }

        private fun parseIpv6(host: String): ByteArray? {
            if (!host.contains(':')) return null
            return runCatching {
                val addr = InetAddress.getByName(host.trim('[', ']'))
                if (addr is Inet6Address) addr.address else null
            }.getOrNull()
        }

        private fun isIpLiteral(host: String): Boolean = parseIpv4(host) != null || host.contains(':')

        private fun evpBytesToKey(password: ByteArray, keyLen: Int): ByteArray {
            val md5 = MessageDigest.getInstance("MD5")
            val result = ByteArrayOutputStream(keyLen + 16)
            var prev = ByteArray(0)
            while (result.size() < keyLen) {
                md5.reset()
                if (prev.isNotEmpty()) md5.update(prev)
                md5.update(password)
                prev = md5.digest()
                result.write(prev)
            }
            return result.toByteArray().copyOf(keyLen)
        }

        private fun hkdfSha1(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
            val mac = Mac.getInstance("HmacSHA1")
            mac.init(SecretKeySpec(salt, "HmacSHA1"))
            val prk = mac.doFinal(ikm)
            val okm = ByteArrayOutputStream(length + 20)
            var t = ByteArray(0)
            var counter = 1
            while (okm.size() < length) {
                mac.init(SecretKeySpec(prk, "HmacSHA1"))
                mac.update(t)
                mac.update(info)
                mac.update(counter.toByte())
                t = mac.doFinal()
                okm.write(t)
                counter++
            }
            return okm.toByteArray().copyOf(length)
        }

        private fun aeadEncrypt(
            method: String,
            key: ByteArray,
            nonce: ByteArray,
            input: ByteArray,
            off: Int,
            len: Int,
        ): ByteArray {
            val cipher = createAeadCipher(method, Cipher.ENCRYPT_MODE, key, nonce)
            return cipher.doFinal(input, off, len)
        }

        private fun aeadDecrypt(method: String, key: ByteArray, nonce: ByteArray, input: ByteArray): ByteArray {
            val cipher = createAeadCipher(method, Cipher.DECRYPT_MODE, key, nonce)
            return cipher.doFinal(input)
        }

        private fun createAeadCipher(method: String, mode: Int, key: ByteArray, nonce: ByteArray): Cipher {
            return if (method == "chacha20-poly1305") {
                val cipher = Cipher.getInstance("ChaCha20-Poly1305")
                cipher.init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
                cipher
            } else {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
                cipher
            }
        }

        private fun incrementLittleEndianNonce(nonce: ByteArray) {
            for (i in nonce.indices) {
                val v = (nonce[i].toInt() and 0xFF) + 1
                nonce[i] = (v and 0xFF).toByte()
                if (v <= 0xFF) break
            }
        }

        internal fun encodeVlessUdpFrame(payload: ByteArray): ByteArray {
            val out = ByteArray(2 + payload.size)
            out[0] = ((payload.size ushr 8) and 0xFF).toByte()
            out[1] = (payload.size and 0xFF).toByte()
            System.arraycopy(payload, 0, out, 2, payload.size)
            return out
        }

        internal fun encodeTrojanUdpPacket(targetHost: String, targetPort: Int, payload: ByteArray): ByteArray {
            val buf = ByteArrayOutputStream(64 + payload.size)
            writeSocks5Address(buf, targetHost, targetPort)
            buf.write((payload.size ushr 8) and 0xFF)
            buf.write(payload.size and 0xFF)
            buf.write('\r'.code)
            buf.write('\n'.code)
            buf.write(payload)
            return buf.toByteArray()
        }

        internal fun decodeTrojanUdpPacket(dataIn: DataInputStream): ByteArray =
            decodeTrojanUdpPacketWithSource(dataIn).payload

        internal fun decodeTrojanUdpPacketWithSource(dataIn: DataInputStream): UdpDatagram {
            val (host, port) = readSocks5AddressFromStream(dataIn)
            val len = dataIn.readUnsignedShort()
            dataIn.readUnsignedByte() // \r
            dataIn.readUnsignedByte() // \n
            val payload = ByteArray(len)
            dataIn.readFully(payload)
            return UdpDatagram(remoteHost = host, remotePort = port, payload = payload)
        }

        internal fun encodeShadowsocksAeadUdpPacket(
            method: String,
            masterKey: ByteArray,
            keySize: Int,
            targetHost: String,
            targetPort: Int,
            payload: ByteArray,
        ): ByteArray {
            val plainBuf = ByteArrayOutputStream(64 + payload.size)
            writeSocks5Address(plainBuf, targetHost, targetPort)
            plainBuf.write(payload)
            val plaintext = plainBuf.toByteArray()

            val salt = ByteArray(keySize).also { SecureRandom().nextBytes(it) }
            val subKey = hkdfSha1(masterKey, salt, "ss-subkey".toByteArray(Charsets.US_ASCII), keySize)
            val zeroNonce = ByteArray(12)
            val ciphertext = aeadEncrypt(method, subKey, zeroNonce, plaintext, 0, plaintext.size)

            val result = ByteArray(salt.size + ciphertext.size)
            System.arraycopy(salt, 0, result, 0, salt.size)
            System.arraycopy(ciphertext, 0, result, salt.size, ciphertext.size)
            return result
        }

        internal fun decodeShadowsocksAeadUdpPacket(
            method: String,
            masterKey: ByteArray,
            keySize: Int,
            packet: ByteArray,
            length: Int,
        ): ByteArray? = decodeShadowsocksAeadUdpPacketWithSource(method, masterKey, keySize, packet, length)?.payload

        internal fun decodeShadowsocksAeadUdpPacketWithSource(
            method: String,
            masterKey: ByteArray,
            keySize: Int,
            packet: ByteArray,
            length: Int,
        ): UdpDatagram? {
            if (length <= keySize + 16) return null
            val salt = packet.copyOfRange(0, keySize)
            val ciphertext = packet.copyOfRange(keySize, length)
            val subKey = hkdfSha1(masterKey, salt, "ss-subkey".toByteArray(Charsets.US_ASCII), keySize)
            val zeroNonce = ByteArray(12)
            val plaintext = aeadDecrypt(method, subKey, zeroNonce, ciphertext)
            val parsed = parseSocks5Address(plaintext, 0) ?: return null
            if (parsed.third > plaintext.size) return null
            return UdpDatagram(
                remoteHost = parsed.first,
                remotePort = parsed.second,
                payload = plaintext.copyOfRange(parsed.third, plaintext.size),
            )
        }

        internal fun encodeSocks5UdpDatagram(targetHost: String, targetPort: Int, payload: ByteArray): ByteArray {
            val buf = ByteArrayOutputStream(32 + payload.size)
            buf.write(0x00) // RSV
            buf.write(0x00) // RSV
            buf.write(0x00) // FRAG = 0
            writeSocks5Address(buf, targetHost, targetPort)
            buf.write(payload)
            return buf.toByteArray()
        }

        internal fun decodeSocks5UdpDatagram(packet: ByteArray, length: Int): ByteArray? =
            decodeSocks5UdpDatagramWithSource(packet, length)?.payload

        internal fun decodeSocks5UdpDatagramWithSource(packet: ByteArray, length: Int): UdpDatagram? {
            if (length < 10) return null
            if (packet[2].toInt() != 0) return null // fragmented SOCKS5 UDP not supported
            val parsed = parseSocks5Address(packet, 3) ?: return null
            val payloadStart = 3 + parsed.third
            if (payloadStart > length) return null
            return UdpDatagram(
                remoteHost = parsed.first,
                remotePort = parsed.second,
                payload = packet.copyOfRange(payloadStart, length),
            )
        }

        private fun readSocks5AddressFromStream(dataIn: DataInputStream): Pair<String, Int> {
            val host = when (val atyp = dataIn.readUnsignedByte()) {
                0x01 -> {
                    val b = ByteArray(4)
                    dataIn.readFully(b)
                    "${b[0].toInt() and 0xFF}.${b[1].toInt() and 0xFF}.${b[2].toInt() and 0xFF}.${b[3].toInt() and 0xFF}"
                }
                0x03 -> {
                    val dLen = dataIn.readUnsignedByte()
                    val b = ByteArray(dLen)
                    dataIn.readFully(b)
                    String(b, Charsets.UTF_8)
                }
                0x04 -> {
                    val b = ByteArray(16)
                    dataIn.readFully(b)
                    runCatching { InetAddress.getByAddress(b).hostAddress }.getOrNull().orEmpty()
                }
                else -> throw IOException("Invalid SOCKS5 UDP atyp: $atyp")
            }
            val port = dataIn.readUnsignedShort()
            return host to port
        }

        private fun parseSocks5Address(buf: ByteArray, offset: Int): Triple<String, Int, Int>? {
            if (offset >= buf.size) return null
            return when (buf[offset].toInt() and 0xFF) {
                0x01 -> {
                    if (offset + 7 > buf.size) return null
                    val ip = "${buf[offset + 1].toInt() and 0xFF}.${buf[offset + 2].toInt() and 0xFF}." +
                        "${buf[offset + 3].toInt() and 0xFF}.${buf[offset + 4].toInt() and 0xFF}"
                    val port = ((buf[offset + 5].toInt() and 0xFF) shl 8) or (buf[offset + 6].toInt() and 0xFF)
                    Triple(ip, port, 7)
                }
                0x03 -> {
                    if (offset + 2 > buf.size) return null
                    val dLen = buf[offset + 1].toInt() and 0xFF
                    if (offset + 2 + dLen + 2 > buf.size) return null
                    val domain = String(buf, offset + 2, dLen, Charsets.UTF_8)
                    val pOff = offset + 2 + dLen
                    val port = ((buf[pOff].toInt() and 0xFF) shl 8) or (buf[pOff + 1].toInt() and 0xFF)
                    Triple(domain, port, 2 + dLen + 2)
                }
                0x04 -> {
                    if (offset + 19 > buf.size) return null
                    val ipBytes = buf.copyOfRange(offset + 1, offset + 17)
                    val ip = runCatching { InetAddress.getByAddress(ipBytes).hostAddress }.getOrNull().orEmpty()
                    val port = ((buf[offset + 17].toInt() and 0xFF) shl 8) or (buf[offset + 18].toInt() and 0xFF)
                    Triple(ip, port, 19)
                }
                else -> null
            }
        }

        internal fun deriveShadowsocksMasterKey(password: String, keySize: Int): ByteArray =
            evpBytesToKey(password.toByteArray(Charsets.UTF_8), keySize)

        /**
         * Builds a 20-byte RFC 5389 STUN Binding Request with a random 12-byte transaction ID.
         */
        internal fun buildStunBindingRequest(): Pair<ByteArray, ByteArray> {
            val txnId = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val req = ByteArray(20)
            req[0] = 0x00 // Binding Request (0x0001)
            req[1] = 0x01
            req[2] = 0x00 // Length = 0
            req[3] = 0x00
            req[4] = 0x21 // Magic Cookie 0x2112A442
            req[5] = 0x12
            req[6] = 0xA4.toByte()
            req[7] = 0x42
            System.arraycopy(txnId, 0, req, 8, 12)
            return req to txnId
        }

        internal fun isValidStunBindingResponse(payload: ByteArray, expectedTxnId: ByteArray): Boolean {
            if (payload.size < 20 || expectedTxnId.size != 12) return false
            // 0x0101 = Binding Success Response, Magic Cookie = 0x2112A442
            if (payload[0] != 0x01.toByte() || payload[1] != 0x01.toByte()) return false
            if (payload[4] != 0x21.toByte() || payload[5] != 0x12.toByte() ||
                payload[6] != 0xA4.toByte() || payload[7] != 0x42.toByte()
            ) return false
            for (i in 0 until 12) {
                if (payload[8 + i] != expectedTxnId[i]) return false
            }
            return true
        }

        internal fun buildSimpleDnsQuery(domain: String): ByteArray {
            val buf = ByteArrayOutputStream(64)
            buf.write(0x42); buf.write(0x24) // ID
            buf.write(0x01); buf.write(0x00) // Standard query, RD=1
            buf.write(0x00); buf.write(0x01) // QDCOUNT=1
            buf.write(0x00); buf.write(0x00) // ANCOUNT=0
            buf.write(0x00); buf.write(0x00) // NSCOUNT=0
            buf.write(0x00); buf.write(0x00) // ARCOUNT=0
            for (label in domain.split('.')) {
                val bytes = label.toByteArray(Charsets.US_ASCII)
                buf.write(bytes.size)
                buf.write(bytes)
            }
            buf.write(0x00)
            buf.write(0x00); buf.write(0x01) // QTYPE=A
            buf.write(0x00); buf.write(0x01) // QCLASS=IN
            return buf.toByteArray()
        }

        internal fun readHttpLine(input: InputStream): String? {
            val buf = ByteArrayOutputStream(128)
            var prev = -1
            while (true) {
                val b = input.read()
                if (b == -1) {
                    return if (buf.size() == 0) null else buf.toString("ISO-8859-1").trimEnd('\r')
                }
                if (b == '\n'.code) {
                    val bytes = buf.toByteArray()
                    val end = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                    return String(bytes, 0, end, Charsets.ISO_8859_1)
                }
                buf.write(b)
                prev = b
            }
        }
    }
}

/**
 * Prepends [header] to the first payload write so the protocol header and initial client payload
 * (e.g., TLS ClientHello or game handshake) are transmitted together in a single write/WS frame.
 */
internal class HeaderCoalescingOutputStream(
    private val downstream: OutputStream,
    private val header: ByteArray,
) : OutputStream() {
    private var headerSent = false

    @Synchronized
    override fun write(b: Int) {
        write(byteArrayOf(b.toByte()), 0, 1)
    }

    @Synchronized
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len <= 0) return
        if (!headerSent) {
            headerSent = true
            val combined = ByteArray(header.size + len)
            System.arraycopy(header, 0, combined, 0, header.size)
            System.arraycopy(b, off, combined, header.size, len)
            downstream.write(combined, 0, combined.size)
        } else {
            downstream.write(b, off, len)
        }
    }

    @Synchronized
    override fun flush() {
        downstream.flush()
    }

    @Synchronized
    override fun close() {
        downstream.close()
    }
}
