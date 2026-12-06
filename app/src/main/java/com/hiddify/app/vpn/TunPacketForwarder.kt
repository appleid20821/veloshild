package com.hiddify.app.vpn

import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.DataInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.HttpsURLConnection

/**
 * Pure-Kotlin Layer-3/Layer-4 IPv4 TUN packet forwarder (tun2proxy + proxied DNS + Full-Cone UDP).
 *
 * Enables apps that bypass Android's VpnService HTTP proxy (such as Telegram MTProto, WhatsApp
 * Noise/TCP, and online games using raw UDP) to be routed through [ProxyOutboundDialer] without
 * requiring an external native C/Go tun2socks binary:
 *
 * - TCP (protocol 6): Terminates local kernel TCP sessions over tun0 (zero-loss in-memory pipe),
 *   dials each destination through [ProxyOutboundDialer.openTunnel] on a protect()ed socket, and
 *   relays bidirectional data with RFC 793 checksums, sequence tracking, out-of-order reassembly,
 *   and receive-window flow control with zero-window recovery.
 * - UDP/53 (DNS): Routes DNS queries through the proxy tunnel via RFC 1035 DNS-over-TCP (with
 *   60s response cache and fallback) to prevent ISP DNS poisoning/blocking of game match servers,
 *   while snooping A-record replies for IP <-> domain mapping.
 * - UDP (non-53): Relays game/voice datagrams through [ProxyOutboundDialer.openUdpTunnel] using
 *   Full-Cone NAT (2-tuple local port binding with real remote sender IP/port) for Shadowsocks,
 *   SOCKS5, and Trojan, and 4-tuple streams for VLESS, with RFC 768 IPv4 UDP checksums.
 */
class TunPacketForwarder(
    private val tunFd: ParcelFileDescriptor,
    private val dialer: ProxyOutboundDialer,
    private val dnsServer: String,
    private val protectDatagram: (DatagramSocket) -> Boolean,
    private val totalUplinkBytes: AtomicLong,
    private val totalDownlinkBytes: AtomicLong,
    private val activeConnections: AtomicInteger,
    private val localProxyPort: Int = 0,
    private val onLog: ((tag: String, message: String) -> Unit)? = null,
) {
    private val running = AtomicBoolean(false)
    private var readerThread: Thread? = null
    private var executor: ExecutorService? = null
    private val writeLock = Any()
    private var tunOut: FileOutputStream? = null

    private val sessions = ConcurrentHashMap<SessionKey, TcpSession>()
    private val udpSessions = ConcurrentHashMap<SessionKey, UdpSession>()
    private val ipToDomain = ConcurrentHashMap<String, String>()
    private val domainToIp = ConcurrentHashMap<String, ByteArray>()
    private val dnsCache = ConcurrentHashMap<String, CachedDnsEntry>()
    private val nextIsn = AtomicInteger((System.nanoTime() and 0x3FFFFFFFL).toInt() or 0x100000)
    @Volatile private var lastUdpReapMillis = 0L

    private val loggedProxiedDns = AtomicBoolean(false)
    private val loggedDnsFallback = AtomicBoolean(false)
    private val loggedFirstUdpOpen = AtomicBoolean(false)
    private val loggedFirstUdpReply = AtomicBoolean(false)
    private val loggedUdpErrors = AtomicInteger(0)

    /**
     * When true (set automatically if the active proxy server blocks non-53 game UDP, such as
     * Cloudflare Workers), non-DNS UDP uses a Full-Cone protect()ed DatagramSocket so online game
     * matches connect smoothly while all TCP and DNS remain routed through the proxy tunnel.
     */
    @Volatile
    private var directUdpFallback: Boolean = false

    fun enableDirectUdpFallback() {
        if (directUdpFallback) return
        directUdpFallback = true
        // Close any failed/stuck proxied UDP sessions so games immediately bind Full-Cone direct UDP
        for ((key, session) in udpSessions) {
            if (!session.useDirectUdp) {
                udpSessions.remove(key)?.closeQuietly()
            }
        }
        loggedFirstUdpOpen.set(false)
        loggedFirstUdpReply.set(false)
        onLog?.invoke("udp", "Switched game UDP to Full-Cone Direct relay (TCP & DNS stay proxied)")
    }

    fun disableDirectUdpFallback() {
        directUdpFallback = false
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        executor = Executors.newCachedThreadPool()
        val fd = tunFd.fileDescriptor
        val tunIn = FileInputStream(fd)
        val out = FileOutputStream(fd)
        tunOut = out

        val upstreamDnsAddr = runCatching { InetAddress.getByName(dnsServer) }
            .getOrElse { InetAddress.getByName("1.1.1.1") }

        readerThread = Thread({
            val packetBuf = ByteArray(32767)
            while (running.get()) {
                val len = try {
                    tunIn.read(packetBuf)
                } catch (_: Throwable) {
                    break
                }
                if (len < 20) continue
                val version = (packetBuf[0].toInt() ushr 4) and 0x0F
                if (version != 4) continue
                val ihl = (packetBuf[0].toInt() and 0x0F) * 4
                if (ihl < 20 || len < ihl) continue
                val ipTotalLen = readUint16(packetBuf, 2).coerceAtMost(len)
                if (ipTotalLen < ihl) continue

                when (packetBuf[9].toInt() and 0xFF) {
                    PROTO_TCP -> {
                        if (ipTotalLen >= ihl + 20) {
                            handleTcpPacket(packetBuf, ihl, ipTotalLen)
                        }
                    }
                    PROTO_UDP -> {
                        if (ipTotalLen >= ihl + 8) {
                            handleUdpPacket(packetBuf, ihl, ipTotalLen, upstreamDnsAddr)
                        }
                    }
                }
            }
        }, "HiddifyTunForwarder").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        if (!running.compareAndSet(false, false)) return
        for (session in sessions.values) {
            session.closeQuietly()
        }
        sessions.clear()
        for (udp in udpSessions.values) {
            udp.closeQuietly()
        }
        udpSessions.clear()
        dnsCache.clear()
        runCatching { executor?.shutdownNow() }
        executor = null
        readerThread = null
        tunOut = null
    }

    // region TCP Handling

    private fun handleTcpPacket(pkt: ByteArray, ihl: Int, totalLen: Int) {
        val srcIpInt = readInt32(pkt, 12)
        val dstIpInt = readInt32(pkt, 16)
        val srcPort = readUint16(pkt, ihl)
        val dstPort = readUint16(pkt, ihl + 2)
        val seq = readInt32(pkt, ihl + 4)
        val ack = readInt32(pkt, ihl + 8)
        val dataOffset = ((pkt[ihl + 12].toInt() ushr 4) and 0x0F) * 4
        if (dataOffset < 20 || ihl + dataOffset > totalLen) return

        val flags = pkt[ihl + 13].toInt() and 0xFF
        val window = readUint16(pkt, ihl + 14)
        val payloadOffset = ihl + dataOffset
        val payloadLen = totalLen - payloadOffset

        val isSyn = (flags and FLAG_SYN) != 0
        val isAck = (flags and FLAG_ACK) != 0
        val isFin = (flags and FLAG_FIN) != 0
        val isRst = (flags and FLAG_RST) != 0

        val key = SessionKey(srcIpInt, srcPort, dstIpInt, dstPort)

        if (isRst) {
            sessions.remove(key)?.closeQuietly()
            return
        }

        if (isSyn && !isAck) {
            val existing = sessions[key]
            if (existing != null) {
                // Retransmitted SYN: if already established, resend SYN+ACK; if connecting, ignore
                existing.onDuplicateSyn()
                return
            }

            val dstIpStr = ipv4ToString(dstIpInt)
            // Use snooped domain for HTTP/HTTPS SNI routing; keep exact IPv4 for raw game TCP ports
            // so load-balanced matchmaking IPs are never re-resolved to a different server.
            val targetHost = if (dstPort in WEB_TCP_PORTS) {
                ipToDomain[dstIpStr] ?: dstIpStr
            } else {
                dstIpStr
            }
            val initialServerSeq = nextIsn.addAndGet(64000)

            val session = TcpSession(
                key = key,
                srcIp = pkt.copyOfRange(12, 16),
                dstIp = pkt.copyOfRange(16, 20),
                srcPort = srcPort,
                dstPort = dstPort,
                targetHost = targetHost,
                initialClientSeq = seq,
                initialServerSeq = initialServerSeq,
                initialClientWindow = window,
            )
            sessions[key] = session
            executor?.execute { session.connectUpstream() }
            return
        }

        val session = sessions[key]
        if (session == null) {
            // Unknown session: reply RST so kernel cleans up stale socket immediately
            if (!isRst) {
                val rstSeq = if (isAck) ack else 0
                val rstAck = seq + payloadLen + if (isFin) 1 else 0
                sendTcpControl(
                    srcIp = pkt.copyOfRange(16, 20),
                    dstIp = pkt.copyOfRange(12, 16),
                    srcPort = dstPort,
                    dstPort = srcPort,
                    seq = rstSeq,
                    ack = rstAck,
                    flags = FLAG_RST or FLAG_ACK,
                    window = 0,
                )
            }
            return
        }

        val payload = if (payloadLen > 0) pkt.copyOfRange(payloadOffset, payloadOffset + payloadLen) else EMPTY_BYTES
        session.onClientSegment(
            pktSeq = seq,
            pktAck = ack,
            isAck = isAck,
            isFin = isFin,
            clientWindow = window,
            payload = payload,
        )
    }

    private inner class TcpSession(
        val key: SessionKey,
        val srcIp: ByteArray, // client IP (172.19.0.1)
        val dstIp: ByteArray, // remote server IP
        val srcPort: Int,     // client ephemeral port
        val dstPort: Int,     // remote server port
        val targetHost: String,
        initialClientSeq: Int,
        initialServerSeq: Int,
        initialClientWindow: Int,
    ) {
        private val stateLock = Object()
        @Volatile private var closed = false
        @Volatile private var established = false
        @Volatile private var tunnel: TunnelStream? = null

        private var expectedClientSeq: Int = initialClientSeq + 1
        private var serverSeq: Int = initialServerSeq
        private var clientAck: Int = initialServerSeq
        private var clientWindow: Int = initialClientWindow.coerceAtLeast(4096)
        private var clientFinReceived = false
        private var serverFinSent = false

        // Out-of-order reassembly buffer (keyed by signed offset relative to expectedClientSeq)
        private val oooBuffer = TreeMap<Int, ByteArray>()

        // Queue of payloads written from client -> upstream so TUN reader thread never blocks on socket I/O
        private val pendingUpstreamWrites = ArrayDeque<ByteArray>()
        private var upstreamWriteScheduled = false
        private var zeroWindowAdvertised = false

        fun connectUpstream() {
            activeConnections.incrementAndGet()
            try {
                val stream = dialer.openTunnel(targetHost, dstPort, connectTimeoutMs = 10_000)
                if (closed || !running.get()) {
                    stream.close()
                    return
                }
                tunnel = stream
                synchronized(stateLock) {
                    established = true
                    // Send SYN+ACK with MSS=1400 (no WSCALE => unscaled 16-bit window per RFC 7323)
                    sendTcpPacketLocked(
                        seq = serverSeq,
                        ack = expectedClientSeq,
                        flags = FLAG_SYN or FLAG_ACK,
                        window = LOCAL_RECV_WINDOW,
                        payload = EMPTY_BYTES,
                        payloadLen = 0,
                        includeMssOption = true,
                    )
                    serverSeq += 1
                    clientAck = serverSeq
                }
                runDownstreamLoop(stream)
            } catch (t: Throwable) {
                Log.d(TAG, "TCP dial $targetHost:$dstPort failed: ${t.message}")
                sendRstAndClose()
            } finally {
                activeConnections.decrementAndGet()
                sessions.remove(key)
                closeQuietly()
            }
        }

        fun onDuplicateSyn() {
            synchronized(stateLock) {
                if (!established || closed) return
                sendTcpPacketLocked(
                    seq = serverSeq - 1,
                    ack = expectedClientSeq,
                    flags = FLAG_SYN or FLAG_ACK,
                    window = LOCAL_RECV_WINDOW,
                    payload = EMPTY_BYTES,
                    payloadLen = 0,
                    includeMssOption = true,
                )
            }
        }

        fun onClientSegment(
            pktSeq: Int,
            pktAck: Int,
            isAck: Boolean,
            isFin: Boolean,
            clientWindow: Int,
            payload: ByteArray,
        ) {
            var needsUpstreamDrain = false
            synchronized(stateLock) {
                if (closed || !established) return

                if (isAck) {
                    if (seqDiff(pktAck, clientAck) > 0 && seqDiff(pktAck, serverSeq) <= 0) {
                        clientAck = pktAck
                    }
                    this.clientWindow = clientWindow
                    stateLock.notifyAll()
                }

                var advanced = false
                if (payload.isNotEmpty()) {
                    val diff = seqDiff(pktSeq, expectedClientSeq)
                    when {
                        diff == 0 -> {
                            enqueueUpstreamLocked(payload)
                            expectedClientSeq += payload.size
                            advanced = true
                        }
                        diff < 0 -> {
                            val overlap = -diff
                            if (overlap < payload.size) {
                                val fresh = payload.copyOfRange(overlap, payload.size)
                                enqueueUpstreamLocked(fresh)
                                expectedClientSeq += fresh.size
                                advanced = true
                            }
                        }
                        else -> {
                            if (oooBuffer.size < 32) {
                                oooBuffer[pktSeq] = payload
                            }
                        }
                    }

                    // Drain any contiguous buffered out-of-order segments
                    while (oooBuffer.isNotEmpty()) {
                        val iter = oooBuffer.entries.iterator()
                        var drainedAny = false
                        while (iter.hasNext()) {
                            val (segSeq, segBytes) = iter.next()
                            val d = seqDiff(segSeq, expectedClientSeq)
                            if (d == 0) {
                                iter.remove()
                                enqueueUpstreamLocked(segBytes)
                                expectedClientSeq += segBytes.size
                                advanced = true
                                drainedAny = true
                            } else if (d < 0) {
                                iter.remove()
                                val overlap = -d
                                if (overlap < segBytes.size) {
                                    val fresh = segBytes.copyOfRange(overlap, segBytes.size)
                                    enqueueUpstreamLocked(fresh)
                                    expectedClientSeq += fresh.size
                                    advanced = true
                                    drainedAny = true
                                }
                            }
                        }
                        if (!drainedAny) break
                    }
                }

                if (isFin) {
                    val finSeq = pktSeq + payload.size
                    if (seqDiff(finSeq, expectedClientSeq) == 0 && !clientFinReceived) {
                        clientFinReceived = true
                        expectedClientSeq += 1
                        advanced = true
                    }
                }

                if (advanced || payload.isNotEmpty() || isFin) {
                    val advWin = if (pendingUpstreamWrites.size > 64) {
                        zeroWindowAdvertised = true
                        0
                    } else {
                        zeroWindowAdvertised = false
                        LOCAL_RECV_WINDOW
                    }
                    sendTcpPacketLocked(
                        seq = serverSeq,
                        ack = expectedClientSeq,
                        flags = FLAG_ACK,
                        window = advWin,
                        payload = EMPTY_BYTES,
                        payloadLen = 0,
                    )
                }

                if (pendingUpstreamWrites.isNotEmpty() && !upstreamWriteScheduled) {
                    upstreamWriteScheduled = true
                    needsUpstreamDrain = true
                }

                if (clientFinReceived && serverFinSent) {
                    closeQuietly()
                }
            }

            if (needsUpstreamDrain) {
                executor?.execute { drainUpstreamWrites() }
            }
        }

        private fun enqueueUpstreamLocked(data: ByteArray) {
            pendingUpstreamWrites.addLast(data)
        }

        private fun drainUpstreamWrites() {
            val stream = tunnel ?: return
            try {
                while (!closed && running.get()) {
                    val chunk: ByteArray? = synchronized(stateLock) {
                        val next = if (pendingUpstreamWrites.isEmpty()) {
                            upstreamWriteScheduled = false
                            null
                        } else {
                            pendingUpstreamWrites.removeFirst()
                        }
                        if (zeroWindowAdvertised && pendingUpstreamWrites.size <= 16 && !closed && established) {
                            zeroWindowAdvertised = false
                            sendTcpPacketLocked(
                                seq = serverSeq,
                                ack = expectedClientSeq,
                                flags = FLAG_ACK,
                                window = LOCAL_RECV_WINDOW,
                                payload = EMPTY_BYTES,
                                payloadLen = 0,
                            )
                        }
                        next
                    }
                    if (chunk == null) break
                    stream.output.write(chunk)
                    stream.output.flush()
                    totalUplinkBytes.addAndGet(chunk.size.toLong())
                }
                if (clientFinReceived && !closed) {
                    // Preserve TCP half-close: flush client's final bytes upstream, but let
                    // runDownstreamLoop keep reading until the remote server closes its side.
                    runCatching { stream.output.flush() }
                }
            } catch (_: Throwable) {
                sendRstAndClose()
            }
        }

        private fun runDownstreamLoop(stream: TunnelStream) {
            val readBuf = ByteArray(MAX_SEGMENT_PAYLOAD)
            while (!closed && running.get()) {
                val n = try {
                    stream.input.read(readBuf)
                } catch (_: Throwable) {
                    -1
                }
                if (n <= 0) {
                    sendFinFromServer()
                    break
                }

                // Respect client's advertised TCP receive window so we never overflow kernel buffers
                var offset = 0
                while (offset < n && !closed && running.get()) {
                    var toSend = 0
                    synchronized(stateLock) {
                        val waitStart = System.currentTimeMillis()
                        while (!closed && running.get()) {
                            val inFlight = seqDiff(serverSeq, clientAck).coerceAtLeast(0)
                            val effectiveWin = clientWindow.coerceAtLeast(0)
                            val avail = effectiveWin - inFlight
                            if (avail > 0) {
                                toSend = (n - offset).coerceAtMost(avail).coerceAtMost(MAX_SEGMENT_PAYLOAD)
                                break
                            }
                            if (System.currentTimeMillis() - waitStart > 15_000L) {
                                // Peer stopped ACKing for 15s -> abort stale session
                                closed = true
                                break
                            }
                            runCatching { stateLock.wait(50) }
                        }
                        if (toSend > 0 && !closed) {
                            val slice = if (offset == 0 && toSend == n) {
                                readBuf
                            } else {
                                readBuf.copyOfRange(offset, offset + toSend)
                            }
                            sendTcpPacketLocked(
                                seq = serverSeq,
                                ack = expectedClientSeq,
                                flags = FLAG_PSH or FLAG_ACK,
                                window = LOCAL_RECV_WINDOW,
                                payload = slice,
                                payloadLen = toSend,
                            )
                            serverSeq += toSend
                            totalDownlinkBytes.addAndGet(toSend.toLong())
                        }
                    }
                    if (toSend <= 0) break
                    offset += toSend
                }
            }
        }

        private fun sendFinFromServer() {
            synchronized(stateLock) {
                if (closed || serverFinSent || !established) return
                serverFinSent = true
                sendTcpPacketLocked(
                    seq = serverSeq,
                    ack = expectedClientSeq,
                    flags = FLAG_FIN or FLAG_ACK,
                    window = LOCAL_RECV_WINDOW,
                    payload = EMPTY_BYTES,
                    payloadLen = 0,
                )
                serverSeq += 1
            }
        }

        private fun sendRstAndClose() {
            synchronized(stateLock) {
                if (!closed) {
                    sendTcpPacketLocked(
                        seq = serverSeq,
                        ack = expectedClientSeq,
                        flags = FLAG_RST or FLAG_ACK,
                        window = 0,
                        payload = EMPTY_BYTES,
                        payloadLen = 0,
                    )
                }
            }
            closeQuietly()
        }

        private fun sendTcpPacketLocked(
            seq: Int,
            ack: Int,
            flags: Int,
            window: Int,
            payload: ByteArray,
            payloadLen: Int,
            includeMssOption: Boolean = false,
        ) {
            val packet = buildIpv4TcpPacket(
                srcIp = dstIp,
                dstIp = srcIp,
                srcPort = dstPort,
                dstPort = srcPort,
                seq = seq,
                ack = ack,
                flags = flags,
                window = window,
                payload = payload,
                payloadLen = payloadLen,
                mssOption = if (includeMssOption) MAX_SEGMENT_PAYLOAD else null,
            )
            writeToTun(packet)
        }

        fun closeQuietly() {
            synchronized(stateLock) {
                if (closed) return
                closed = true
                pendingUpstreamWrites.clear()
                oooBuffer.clear()
                stateLock.notifyAll()
            }
            runCatching { tunnel?.close() }
            tunnel = null
        }
    }

    private fun sendTcpControl(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        seq: Int,
        ack: Int,
        flags: Int,
        window: Int,
    ) {
        val packet = buildIpv4TcpPacket(
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = srcPort,
            dstPort = dstPort,
            seq = seq,
            ack = ack,
            flags = flags,
            window = window,
            payload = EMPTY_BYTES,
            payloadLen = 0,
            mssOption = null,
        )
        writeToTun(packet)
    }

    // endregion

    // region UDP Handling (Proxied DNS + Full-Cone Game/Voice UDP Proxy Relay)

    private fun handleUdpPacket(pkt: ByteArray, ihl: Int, totalLen: Int, dnsHost: InetAddress) {
        val srcPort = readUint16(pkt, ihl)
        val dstPort = readUint16(pkt, ihl + 2)
        val udpLen = readUint16(pkt, ihl + 4)
        val payloadLen = (udpLen - 8).coerceAtMost(totalLen - ihl - 8)
        if (payloadLen <= 0) return

        val srcIp = pkt.copyOfRange(12, 16)
        val dstIp = pkt.copyOfRange(16, 20)
        val udpPayload = pkt.copyOfRange(ihl + 8, ihl + 8 + payloadLen)

        if (dstPort == 53) {
            forwardDnsUdp(srcIp, dstIp, srcPort, dstPort, udpPayload, dnsHost)
            return
        }

        val useDirectUdp = directUdpFallback || !dialer.supportsUdp

        val srcIpInt = readInt32(pkt, 12)
        val dstIpInt = readInt32(pkt, 16)
        val fullCone = useDirectUdp || dialer.supportsFullConeUdp
        // Full-Cone NAT binds one tunnel per local (srcIp, srcPort) so match servers replying from
        // different remote IPs/ports reach the game socket seamlessly.
        val key = if (fullCone) {
            SessionKey(srcIpInt, srcPort, 0, 0)
        } else {
            SessionKey(srcIpInt, srcPort, dstIpInt, dstPort)
        }

        val now = System.currentTimeMillis()
        if (now - lastUdpReapMillis > 15_000L) {
            lastUdpReapMillis = now
            reapIdleUdpSessions(now)
        }

        val dstIpStr = ipv4ToString(dstIpInt)
        // Always route UDP to the exact destination IPv4 so game match-server handshakes never get
        // re-resolved to a different IP on the remote proxy server.
        val datagram = PendingUdpDatagram(
            targetHost = dstIpStr,
            dstIp = dstIp,
            dstPort = dstPort,
            payload = udpPayload,
        )

        val existing = udpSessions[key]
        if (existing != null) {
            existing.enqueueOutbound(datagram)
            return
        }

        if (udpSessions.size >= MAX_UDP_SESSIONS) {
            reapIdleUdpSessions(now)
            if (udpSessions.size >= MAX_UDP_SESSIONS) return
        }

        val newSession = UdpSession(
            key = key,
            srcIp = srcIp,
            srcPort = srcPort,
            initialDstIp = dstIp,
            initialDstPort = dstPort,
            initialTargetHost = dstIpStr,
            fullCone = fullCone,
            useDirectUdp = useDirectUdp,
        )
        val prev = udpSessions.putIfAbsent(key, newSession)
        if (prev != null) {
            prev.enqueueOutbound(datagram)
        } else {
            newSession.enqueueOutbound(datagram)
            executor?.execute { newSession.start() }
        }
    }

    private fun reapIdleUdpSessions(now: Long) {
        for ((key, session) in udpSessions) {
            if (now - session.lastActiveMillis > UDP_IDLE_TIMEOUT_MS) {
                udpSessions.remove(key)?.closeQuietly()
            }
        }
    }

    private data class PendingUdpDatagram(
        val targetHost: String,
        val dstIp: ByteArray,
        val dstPort: Int,
        val payload: ByteArray,
    )

    private data class CachedDnsEntry(
        val response: ByteArray,
        val expiresAtMillis: Long,
    )

    private inner class UdpSession(
        val key: SessionKey,
        val srcIp: ByteArray,
        val srcPort: Int,
        initialDstIp: ByteArray,
        initialDstPort: Int,
        val initialTargetHost: String,
        val fullCone: Boolean,
        val useDirectUdp: Boolean,
    ) {
        private val lock = Object()
        @Volatile var lastActiveMillis: Long = System.currentTimeMillis()
            private set
        @Volatile private var closed = false
        @Volatile private var tunnel: UdpTunnel? = null
        @Volatile private var lastDstIp: ByteArray = initialDstIp
        @Volatile private var lastDstPort: Int = initialDstPort
        private val pendingQueue = ArrayDeque<PendingUdpDatagram>()
        private var drainScheduled = false

        fun enqueueOutbound(item: PendingUdpDatagram) {
            lastActiveMillis = System.currentTimeMillis()
            var shouldDrain = false
            synchronized(lock) {
                if (closed) return
                if (pendingQueue.size >= 64) {
                    // Drop oldest stale game datagram under backpressure rather than bloating latency
                    pendingQueue.removeFirst()
                }
                pendingQueue.addLast(item)
                if (tunnel != null && !drainScheduled) {
                    drainScheduled = true
                    shouldDrain = true
                }
            }
            if (shouldDrain) {
                executor?.execute { drainOutbound() }
            }
        }

        fun start() {
            activeConnections.incrementAndGet()
            try {
                val udpTunnel = if (useDirectUdp) {
                    openDirectProtectedUdpTunnel()
                } else {
                    dialer.openUdpTunnel(initialTargetHost, lastDstPort, connectTimeoutMs = 8_000)
                }
                if (closed || !running.get()) {
                    udpTunnel.close()
                    return
                }
                if (loggedFirstUdpOpen.compareAndSet(false, true)) {
                    val natMode = if (useDirectUdp) "Direct Full-Cone NAT" else if (fullCone) "Proxy Full-Cone NAT" else "Proxy 4-tuple"
                    onLog?.invoke("udp", "UDP relay ($natMode) active -> $initialTargetHost:$lastDstPort")
                }
                var shouldDrain = false
                synchronized(lock) {
                    tunnel = udpTunnel
                    if (pendingQueue.isNotEmpty() && !drainScheduled) {
                        drainScheduled = true
                        shouldDrain = true
                    }
                }
                if (shouldDrain) {
                    executor?.execute { drainOutbound() }
                }

                // Receive UDP replies preserving real remote sender IP/port for Full-Cone NAT
                while (!closed && running.get()) {
                    val reply = udpTunnel.receive() ?: break
                    if (reply.payload.isEmpty()) continue
                    lastActiveMillis = System.currentTimeMillis()
                    totalDownlinkBytes.addAndGet(reply.payload.size.toLong())

                    val replySrcIp = resolveReplySourceIp(reply.remoteHost, lastDstIp)
                    val replySrcPort = if (reply.remotePort in 1..65535) reply.remotePort else lastDstPort
                    if (loggedFirstUdpReply.compareAndSet(false, true)) {
                        val srcStr = "${replySrcIp[0].toInt() and 0xFF}.${replySrcIp[1].toInt() and 0xFF}." +
                            "${replySrcIp[2].toInt() and 0xFF}.${replySrcIp[3].toInt() and 0xFF}"
                        onLog?.invoke("udp", "UDP reply received from $srcStr:$replySrcPort (${reply.payload.size} B)")
                    }
                    val replyPkt = buildIpv4UdpPacket(
                        srcIp = replySrcIp,
                        dstIp = srcIp,
                        srcPort = replySrcPort,
                        dstPort = srcPort,
                        payload = reply.payload,
                        payloadLen = reply.payload.size,
                    )
                    writeToTun(replyPkt)
                }
            } catch (t: Throwable) {
                Log.d(TAG, "UDP relay $initialTargetHost:$lastDstPort ended: ${t.message}")
                if (!closed && running.get() && loggedUdpErrors.incrementAndGet() <= 3) {
                    onLog?.invoke(
                        "udp",
                        "UDP relay error ($initialTargetHost:$lastDstPort): ${t.message ?: t.javaClass.simpleName}"
                    )
                }
            } finally {
                activeConnections.decrementAndGet()
                udpSessions.remove(key)
                closeQuietly()
            }
        }

        private fun drainOutbound() {
            val udpTunnel = tunnel ?: return
            try {
                while (!closed && running.get()) {
                    val item: PendingUdpDatagram? = synchronized(lock) {
                        if (pendingQueue.isEmpty()) {
                            drainScheduled = false
                            null
                        } else {
                            pendingQueue.removeFirst()
                        }
                    }
                    if (item == null) break
                    lastDstIp = item.dstIp
                    lastDstPort = item.dstPort
                    udpTunnel.send(item.targetHost, item.dstPort, item.payload)
                    totalUplinkBytes.addAndGet(item.payload.size.toLong())
                }
            } catch (t: Throwable) {
                if (!closed && running.get() && loggedUdpErrors.incrementAndGet() <= 3) {
                    onLog?.invoke("udp", "UDP send error: ${t.message ?: t.javaClass.simpleName}")
                }
                closeQuietly()
            }
        }

        fun closeQuietly() {
            synchronized(lock) {
                if (closed) return
                closed = true
                pendingQueue.clear()
            }
            runCatching { tunnel?.close() }
            tunnel = null
        }
    }

    private fun openDirectProtectedUdpTunnel(): UdpTunnel {
        val udpSocket = DatagramSocket()
        protectDatagram(udpSocket)
        udpSocket.soTimeout = 0
        return object : UdpTunnel {
            private val recvBuf = ByteArray(65535)

            override fun send(targetHost: String, targetPort: Int, payload: ByteArray) {
                val addr = parseIpv4Literal(targetHost)?.let { InetAddress.getByAddress(it) }
                    ?: InetAddress.getByName(targetHost)
                udpSocket.send(DatagramPacket(payload, payload.size, addr, targetPort))
            }

            override fun receive(): UdpDatagram? {
                while (!udpSocket.isClosed) {
                    val pkt = DatagramPacket(recvBuf, recvBuf.size)
                    try {
                        udpSocket.receive(pkt)
                    } catch (_: Throwable) {
                        return null
                    }
                    val host = pkt.address?.hostAddress
                    val data = recvBuf.copyOf(pkt.length)
                    return UdpDatagram(remoteHost = host, remotePort = pkt.port, payload = data)
                }
                return null
            }

            override fun close() {
                runCatching { udpSocket.close() }
            }
        }
    }

    private fun resolveReplySourceIp(remoteHost: String?, fallback: ByteArray): ByteArray {
        if (remoteHost.isNullOrBlank()) return fallback
        parseIpv4Literal(remoteHost)?.let { return it }
        domainToIp[remoteHost.lowercase()]?.let { return it }
        return fallback
    }

    private fun forwardDnsUdp(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        dnsPayload: ByteArray,
        dnsHost: InetAddress,
    ) {
        if (dnsPayload.size < 12) return

        // Suppress IPv6 AAAA (QTYPE=28) queries with an instant empty NOERROR answer so games and
        // apps never attempt IPv6 connections that bypass or stall on our IPv4 TUN stack.
        val emptyAaaa = buildEmptyNoErrorForAaaa(dnsPayload, dnsPayload.size)
        if (emptyAaaa != null) {
            writeToTun(
                buildIpv4UdpPacket(
                    srcIp = dstIp,
                    dstIp = srcIp,
                    srcPort = dstPort,
                    dstPort = srcPort,
                    payload = emptyAaaa,
                    payloadLen = emptyAaaa.size,
                )
            )
            return
        }

        // Fast-path: serve fresh cached DNS response with rewritten Transaction ID
        val cacheKey = extractDnsQuestionKey(dnsPayload, dnsPayload.size)
        if (cacheKey != null) {
            val cached = dnsCache[cacheKey]
            if (cached != null && System.currentTimeMillis() < cached.expiresAtMillis) {
                val resp = cached.response.copyOf()
                resp[0] = dnsPayload[0]
                resp[1] = dnsPayload[1]
                writeToTun(
                    buildIpv4UdpPacket(
                        srcIp = dstIp,
                        dstIp = srcIp,
                        srcPort = dstPort,
                        dstPort = srcPort,
                        payload = resp,
                        payloadLen = resp.size,
                    )
                )
                return
            }
        }

        executor?.execute {
            try {
                // 1. Primary: DNS-over-HTTPS (RFC 8484) on port 443 through the local proxy server.
                // Works even on proxies that block port 53, reuses Keep-Alive TLS connections,
                // and completely prevents ISP DNS poisoning of game match servers.
                var respBytes: ByteArray? = if (localProxyPort > 0) {
                    queryDnsOverProxyDoh(dnsPayload, "https://1.1.1.1/dns-query")
                        ?: queryDnsOverProxyDoh(dnsPayload, "https://dns.google/dns-query")
                } else {
                    null
                }
                if (respBytes != null && loggedProxiedDns.compareAndSet(false, true)) {
                    onLog?.invoke("dns", "Proxied DNS-over-HTTPS (DoH/443) active")
                }

                // 2. Secondary: DNS-over-TCP through the proxy tunnel with strict read timeout
                if (respBytes == null) {
                    val primaryDns = selectRemoteDnsTarget(dnsServer)
                    val secondaryDns = if (primaryDns == "1.1.1.1") "8.8.8.8" else "1.1.1.1"
                    respBytes = queryDnsOverProxyTcp(dnsPayload, primaryDns)
                        ?: queryDnsOverProxyTcp(dnsPayload, secondaryDns)
                    if (respBytes != null && loggedProxiedDns.compareAndSet(false, true)) {
                        onLog?.invoke("dns", "Proxied DNS-over-TCP active via $primaryDns:53")
                    }
                }

                // 3. Last-resort fallback: direct protected UDP
                if (respBytes == null) {
                    if (loggedDnsFallback.compareAndSet(false, true)) {
                        onLog?.invoke("dns", "Proxied DNS failed; falling back to direct UDP DNS ($dnsServer)")
                    }
                    respBytes = queryDnsDirectUdp(dnsPayload, dnsHost)
                }

                if (respBytes == null || respBytes.size < 12) return@execute

                // Snoop DNS A records so subsequent HTTP/HTTPS TCP flows carry real domains
                extractDnsARecords(respBytes, respBytes.size).forEach { (ip, domain) ->
                    if (ipToDomain.size > 4096) {
                        ipToDomain.clear()
                        domainToIp.clear()
                    }
                    ipToDomain[ip] = domain
                    parseIpv4Literal(ip)?.let { ipBytes ->
                        domainToIp[domain.lowercase()] = ipBytes
                    }
                }

                // Cache positive responses (RCODE == 0 && ANCOUNT > 0) for 60 seconds
                val rcode = respBytes[3].toInt() and 0x0F
                val anCount = readUint16(respBytes, 6)
                if (cacheKey != null && rcode == 0 && anCount > 0) {
                    if (dnsCache.size > MAX_DNS_CACHE_ENTRIES) dnsCache.clear()
                    dnsCache[cacheKey] = CachedDnsEntry(
                        response = respBytes,
                        expiresAtMillis = System.currentTimeMillis() + DNS_CACHE_TTL_MS,
                    )
                }

                val reply = buildIpv4UdpPacket(
                    srcIp = dstIp,
                    dstIp = srcIp,
                    srcPort = dstPort,
                    dstPort = srcPort,
                    payload = respBytes,
                    payloadLen = respBytes.size,
                )
                writeToTun(reply)
            } catch (_: Throwable) {
                // DNS query timed out or tunnel closed
            }
        }
    }

    private fun queryDnsOverProxyDoh(dnsPayload: ByteArray, dohUrl: String): ByteArray? {
        return runCatching {
            val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", localProxyPort))
            val conn = (URL(dohUrl).openConnection(proxy) as HttpsURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/dns-message")
                setRequestProperty("Accept", "application/dns-message")
            }
            try {
                conn.outputStream.use { it.write(dnsPayload) }
                if (conn.responseCode != 200) return@runCatching null
                val body = conn.inputStream.use { it.readBytes() }
                if (body.size in 12..4096) body else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun queryDnsOverProxyTcp(dnsPayload: ByteArray, resolverIp: String): ByteArray? {
        return runCatching {
            val stream = dialer.openTunnel(
                targetHost = resolverIp,
                targetPort = 53,
                connectTimeoutMs = 3_500,
                readTimeoutMs = 3_500,
            )
            stream.use { tunnel ->
                val len = dnsPayload.size
                val framed = ByteArray(2 + len)
                framed[0] = ((len ushr 8) and 0xFF).toByte()
                framed[1] = (len and 0xFF).toByte()
                System.arraycopy(dnsPayload, 0, framed, 2, len)
                tunnel.output.write(framed)
                tunnel.output.flush()
                totalUplinkBytes.addAndGet(framed.size.toLong())

                val dataIn = DataInputStream(tunnel.input)
                val respLen = dataIn.readUnsignedShort()
                if (respLen < 12 || respLen > 4096) return@use null
                val resp = ByteArray(respLen)
                dataIn.readFully(resp)
                totalDownlinkBytes.addAndGet(respLen.toLong())
                resp
            }
        }.getOrNull()
    }

    private fun queryDnsDirectUdp(dnsPayload: ByteArray, dnsHost: InetAddress): ByteArray? {
        return runCatching {
            DatagramSocket().use { udp ->
                protectDatagram(udp)
                udp.soTimeout = 4000
                udp.send(DatagramPacket(dnsPayload, dnsPayload.size, dnsHost, 53))

                val respBuf = ByteArray(4096)
                val resp = DatagramPacket(respBuf, respBuf.size)
                udp.receive(resp)
                respBuf.copyOf(resp.length)
            }
        }.getOrNull()
    }

    private fun selectRemoteDnsTarget(configured: String): String {
        val trimmed = configured.trim()
        val ip = parseIpv4Literal(trimmed) ?: return "1.1.1.1"
        val b0 = ip[0].toInt() and 0xFF
        val b1 = ip[1].toInt() and 0xFF
        val isPrivateOrLoopback = b0 == 10 ||
            b0 == 127 ||
            (b0 == 172 && b1 in 16..31) ||
            (b0 == 192 && b1 == 168) ||
            (b0 == 169 && b1 == 254)
        return if (isPrivateOrLoopback) "1.1.1.1" else trimmed
    }

    // endregion

    private fun writeToTun(packet: ByteArray) {
        synchronized(writeLock) {
            if (!running.get()) return
            runCatching { tunOut?.write(packet) }
        }
    }

    private data class SessionKey(
        val srcIp: Int,
        val srcPort: Int,
        val dstIp: Int,
        val dstPort: Int,
    )

    companion object {
        private const val TAG = "TunPacketForwarder"
        private const val PROTO_TCP = 6
        private const val PROTO_UDP = 17

        internal const val FLAG_FIN = 0x01
        internal const val FLAG_SYN = 0x02
        internal const val FLAG_RST = 0x04
        internal const val FLAG_PSH = 0x08
        internal const val FLAG_ACK = 0x10

        private const val LOCAL_RECV_WINDOW = 65535
        private const val MAX_SEGMENT_PAYLOAD = 1300
        private const val MAX_UDP_SESSIONS = 256
        private const val UDP_IDLE_TIMEOUT_MS = 60_000L
        private const val DNS_CACHE_TTL_MS = 60_000L
        private const val MAX_DNS_CACHE_ENTRIES = 512
        private val WEB_TCP_PORTS = setOf(80, 443, 8080, 8443)
        private val EMPTY_BYTES = ByteArray(0)

        internal fun seqDiff(a: Int, b: Int): Int = a - b

        internal fun readUint16(buf: ByteArray, off: Int): Int =
            ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)

        internal fun readInt32(buf: ByteArray, off: Int): Int =
            ((buf[off].toInt() and 0xFF) shl 24) or
                ((buf[off + 1].toInt() and 0xFF) shl 16) or
                ((buf[off + 2].toInt() and 0xFF) shl 8) or
                (buf[off + 3].toInt() and 0xFF)

        internal fun ipv4ToString(ip: Int): String =
            "${(ip ushr 24) and 0xFF}.${(ip ushr 16) and 0xFF}.${(ip ushr 8) and 0xFF}.${ip and 0xFF}"

        internal fun buildIpv4TcpPacket(
            srcIp: ByteArray,
            dstIp: ByteArray,
            srcPort: Int,
            dstPort: Int,
            seq: Int,
            ack: Int,
            flags: Int,
            window: Int,
            payload: ByteArray,
            payloadLen: Int,
            mssOption: Int? = null,
        ): ByteArray {
            val tcpHeaderLen = if (mssOption != null) 24 else 20
            val totalLen = 20 + tcpHeaderLen + payloadLen
            val pkt = ByteArray(totalLen)

            // IPv4 Header (20 bytes)
            pkt[0] = 0x45.toByte()
            pkt[1] = 0x00
            pkt[2] = ((totalLen ushr 8) and 0xFF).toByte()
            pkt[3] = (totalLen and 0xFF).toByte()
            pkt[4] = 0x00
            pkt[5] = 0x00
            pkt[6] = 0x40.toByte() // DF
            pkt[7] = 0x00
            pkt[8] = 64.toByte()  // TTL
            pkt[9] = PROTO_TCP.toByte()
            pkt[10] = 0x00
            pkt[11] = 0x00
            System.arraycopy(srcIp, 0, pkt, 12, 4)
            System.arraycopy(dstIp, 0, pkt, 16, 4)

            val ipChecksum = ipv4HeaderChecksum(pkt, 20)
            pkt[10] = ((ipChecksum ushr 8) and 0xFF).toByte()
            pkt[11] = (ipChecksum and 0xFF).toByte()

            // TCP Header
            val t = 20
            pkt[t] = ((srcPort ushr 8) and 0xFF).toByte()
            pkt[t + 1] = (srcPort and 0xFF).toByte()
            pkt[t + 2] = ((dstPort ushr 8) and 0xFF).toByte()
            pkt[t + 3] = (dstPort and 0xFF).toByte()
            writeInt32(pkt, t + 4, seq)
            writeInt32(pkt, t + 8, ack)
            pkt[t + 12] = (((tcpHeaderLen / 4) shl 4) and 0xF0).toByte()
            pkt[t + 13] = (flags and 0xFF).toByte()
            pkt[t + 14] = ((window ushr 8) and 0xFF).toByte()
            pkt[t + 15] = (window and 0xFF).toByte()
            pkt[t + 16] = 0x00
            pkt[t + 17] = 0x00
            pkt[t + 18] = 0x00
            pkt[t + 19] = 0x00

            if (mssOption != null) {
                pkt[t + 20] = 0x02 // Kind: MSS
                pkt[t + 21] = 0x04 // Length: 4
                pkt[t + 22] = ((mssOption ushr 8) and 0xFF).toByte()
                pkt[t + 23] = (mssOption and 0xFF).toByte()
            }

            if (payloadLen > 0) {
                System.arraycopy(payload, 0, pkt, t + tcpHeaderLen, payloadLen)
            }

            val tcpChecksum = tcpSegmentChecksum(srcIp, dstIp, pkt, t, tcpHeaderLen + payloadLen)
            pkt[t + 16] = ((tcpChecksum ushr 8) and 0xFF).toByte()
            pkt[t + 17] = (tcpChecksum and 0xFF).toByte()

            return pkt
        }

        internal fun buildIpv4UdpPacket(
            srcIp: ByteArray,
            dstIp: ByteArray,
            srcPort: Int,
            dstPort: Int,
            payload: ByteArray,
            payloadLen: Int,
        ): ByteArray {
            val totalLen = 20 + 8 + payloadLen
            val pkt = ByteArray(totalLen)
            pkt[0] = 0x45.toByte()
            pkt[1] = 0x00
            pkt[2] = ((totalLen ushr 8) and 0xFF).toByte()
            pkt[3] = (totalLen and 0xFF).toByte()
            pkt[6] = 0x40.toByte()
            pkt[8] = 64.toByte()
            pkt[9] = PROTO_UDP.toByte()
            System.arraycopy(srcIp, 0, pkt, 12, 4)
            System.arraycopy(dstIp, 0, pkt, 16, 4)

            val ipChecksum = ipv4HeaderChecksum(pkt, 20)
            pkt[10] = ((ipChecksum ushr 8) and 0xFF).toByte()
            pkt[11] = (ipChecksum and 0xFF).toByte()

            val udpLen = 8 + payloadLen
            pkt[20] = ((srcPort ushr 8) and 0xFF).toByte()
            pkt[21] = (srcPort and 0xFF).toByte()
            pkt[22] = ((dstPort ushr 8) and 0xFF).toByte()
            pkt[23] = (dstPort and 0xFF).toByte()
            pkt[24] = ((udpLen ushr 8) and 0xFF).toByte()
            pkt[25] = (udpLen and 0xFF).toByte()
            pkt[26] = 0x00
            pkt[27] = 0x00

            System.arraycopy(payload, 0, pkt, 28, payloadLen)

            val rawChecksum = udpSegmentChecksum(srcIp, dstIp, pkt, 20, udpLen)
            // RFC 768: if computed UDP checksum is 0x0000, transmit 0xFFFF instead
            val udpChecksum = if (rawChecksum == 0) 0xFFFF else rawChecksum
            pkt[26] = ((udpChecksum ushr 8) and 0xFF).toByte()
            pkt[27] = (udpChecksum and 0xFF).toByte()
            return pkt
        }

        internal fun ipv4HeaderChecksum(header: ByteArray, length: Int): Int {
            var sum = 0
            var i = 0
            while (i < length) {
                sum += ((header[i].toInt() and 0xFF) shl 8) or (header[i + 1].toInt() and 0xFF)
                i += 2
            }
            while ((sum ushr 16) != 0) {
                sum = (sum and 0xFFFF) + (sum ushr 16)
            }
            return sum.inv() and 0xFFFF
        }

        internal fun tcpSegmentChecksum(
            srcIp: ByteArray,
            dstIp: ByteArray,
            buf: ByteArray,
            tcpOffset: Int,
            tcpLength: Int,
        ): Int {
            var sum = 0
            // Pseudo-header: srcIp (4) + dstIp (4) + zero+proto (2) + tcpLength (2)
            sum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
            sum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
            sum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
            sum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
            sum += PROTO_TCP
            sum += tcpLength

            var i = tcpOffset
            val end = tcpOffset + tcpLength
            while (i + 1 < end) {
                sum += ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
                i += 2
            }
            if (i < end) {
                sum += (buf[i].toInt() and 0xFF) shl 8
            }
            while ((sum ushr 16) != 0) {
                sum = (sum and 0xFFFF) + (sum ushr 16)
            }
            return sum.inv() and 0xFFFF
        }

        internal fun udpSegmentChecksum(
            srcIp: ByteArray,
            dstIp: ByteArray,
            buf: ByteArray,
            udpOffset: Int,
            udpLength: Int,
        ): Int {
            var sum = 0
            // Pseudo-header: srcIp (4) + dstIp (4) + zero+proto(17) (2) + udpLength (2)
            sum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
            sum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
            sum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
            sum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
            sum += PROTO_UDP
            sum += udpLength

            var i = udpOffset
            val end = udpOffset + udpLength
            while (i + 1 < end) {
                sum += ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
                i += 2
            }
            if (i < end) {
                sum += (buf[i].toInt() and 0xFF) shl 8
            }
            while ((sum ushr 16) != 0) {
                sum = (sum and 0xFFFF) + (sum ushr 16)
            }
            return sum.inv() and 0xFFFF
        }

        internal fun parseIpv4Literal(host: String): ByteArray? {
            val parts = host.split('.')
            if (parts.size != 4) return null
            val out = ByteArray(4)
            for (i in 0 until 4) {
                val v = parts[i].toIntOrNull() ?: return null
                if (v !in 0..255) return null
                out[i] = v.toByte()
            }
            return out
        }

        internal fun extractDnsQuestionKey(dns: ByteArray, length: Int): String? {
            if (length < 12) return null
            val qdCount = readUint16(dns, 4)
            if (qdCount != 1) return null
            val (name, nextPos) = readDnsName(dns, 12, length) ?: return null
            if (nextPos + 4 > length || name.isBlank()) return null
            val qtype = readUint16(dns, nextPos)
            return "${name.lowercase()}:$qtype"
        }

        /**
         * If [dns] is a standard single-question IPv6 AAAA (QTYPE=28) query, returns a valid
         * RFC 1035 NOERROR response with 0 answers so Android immediately selects IPv4.
         */
        internal fun buildEmptyNoErrorForAaaa(dns: ByteArray, length: Int): ByteArray? {
            if (length < 12) return null
            val isQuery = (dns[2].toInt() and 0x80) == 0
            if (!isQuery) return null
            val qdCount = readUint16(dns, 4)
            if (qdCount != 1) return null
            val (_, nextPos) = readDnsName(dns, 12, length) ?: return null
            if (nextPos + 4 > length) return null
            val qtype = readUint16(dns, nextPos)
            if (qtype != 28) return null // 28 = AAAA (IPv6)

            val questionEnd = nextPos + 4
            val resp = dns.copyOfRange(0, questionEnd)
            val rdBit = dns[2].toInt() and 0x01
            resp[2] = (0x80 or rdBit).toByte() // QR=1, OPCODE=0, AA=0, TC=0, RD=copied
            resp[3] = 0x80.toByte()            // RA=1, RCODE=0 (NOERROR)
            resp[4] = 0x00; resp[5] = 0x01     // QDCOUNT=1
            resp[6] = 0x00; resp[7] = 0x00     // ANCOUNT=0
            resp[8] = 0x00; resp[9] = 0x00     // NSCOUNT=0
            resp[10] = 0x00; resp[11] = 0x00   // ARCOUNT=0
            return resp
        }

        private fun writeInt32(buf: ByteArray, off: Int, value: Int) {
            buf[off] = ((value ushr 24) and 0xFF).toByte()
            buf[off + 1] = ((value ushr 16) and 0xFF).toByte()
            buf[off + 2] = ((value ushr 8) and 0xFF).toByte()
            buf[off + 3] = (value and 0xFF).toByte()
        }

        /**
         * Parses DNS response A records (type=1, class=1, rdlen=4) and maps each returned IPv4
         * back to the queried domain name.
         */
        internal fun extractDnsARecords(dns: ByteArray, length: Int): List<Pair<String, String>> {
            if (length < 12) return emptyList()
            val qdCount = readUint16(dns, 4)
            val anCount = readUint16(dns, 6)
            if (qdCount == 0 || anCount == 0) return emptyList()

            var pos = 12
            var queryDomain: String? = null
            for (q in 0 until qdCount) {
                val (name, nextPos) = readDnsName(dns, pos, length) ?: return emptyList()
                if (q == 0) queryDomain = name
                pos = nextPos + 4 // QTYPE + QCLASS
                if (pos > length) return emptyList()
            }
            val domain = queryDomain?.takeIf { it.isNotBlank() } ?: return emptyList()

            val results = mutableListOf<Pair<String, String>>()
            for (a in 0 until anCount) {
                val (_, nextPos) = readDnsName(dns, pos, length) ?: break
                pos = nextPos
                if (pos + 10 > length) break
                val type = readUint16(dns, pos)
                val clazz = readUint16(dns, pos + 2)
                val rdLen = readUint16(dns, pos + 8)
                pos += 10
                if (pos + rdLen > length) break
                if (type == 1 && clazz == 1 && rdLen == 4) {
                    val ip = "${dns[pos].toInt() and 0xFF}.${dns[pos + 1].toInt() and 0xFF}." +
                        "${dns[pos + 2].toInt() and 0xFF}.${dns[pos + 3].toInt() and 0xFF}"
                    results.add(ip to domain)
                }
                pos += rdLen
            }
            return results
        }

        private fun readDnsName(buf: ByteArray, startPos: Int, length: Int): Pair<String, Int>? {
            val sb = StringBuilder()
            var pos = startPos
            var jumped = false
            var endPos = startPos
            var jumps = 0

            while (pos < length) {
                val b = buf[pos].toInt() and 0xFF
                if (b == 0) {
                    if (!jumped) endPos = pos + 1
                    return sb.toString() to endPos
                }
                if ((b and 0xC0) == 0xC0) {
                    if (pos + 1 >= length) return null
                    if (!jumped) {
                        endPos = pos + 2
                        jumped = true
                    }
                    val ptr = ((b and 0x3F) shl 8) or (buf[pos + 1].toInt() and 0xFF)
                    if (ptr >= length || ++jumps > 16) return null
                    pos = ptr
                } else {
                    pos++
                    if (pos + b > length) return null
                    if (sb.isNotEmpty()) sb.append('.')
                    sb.append(String(buf, pos, b, Charsets.US_ASCII))
                    pos += b
                }
            }
            return null
        }
    }
}
