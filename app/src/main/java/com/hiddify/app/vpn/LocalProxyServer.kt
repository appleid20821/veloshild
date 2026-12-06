package com.hiddify.app.vpn

import android.util.Log
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Local Mixed Inbound Proxy Server (HTTP/HTTPS CONNECT + SOCKS5 on a single port).
 *
 * Used by:
 * 1. Android VpnService.Builder.setHttpProxy(127.0.0.1:port) for per-app proxying of
 *    Chrome, YouTube, YouTube Kids, Instagram, TikTok, and HTTP/HTTPS-aware apps.
 * 2. Direct SOCKS5 / HTTP proxy clients (e.g., Telegram via tg://socks?server=127.0.0.1&port=...).
 */
class LocalProxyServer(
    private val dialer: ProxyOutboundDialer,
    private val bindLan: Boolean,
    private val preferredPort: Int,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null

    val totalUplinkBytes = AtomicLong(0L)
    val totalDownlinkBytes = AtomicLong(0L)
    val activeConnections = AtomicInteger(0)

    var boundPort: Int = preferredPort
        private set

    fun start(): Int {
        if (!running.compareAndSet(false, true)) return boundPort

        val bindAddr = InetAddress.getByName(if (bindLan) "0.0.0.0" else "127.0.0.1")
        val ss = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(bindAddr, preferredPort))
            }
        }.getOrElse {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(bindAddr, 0))
            }
        }
        serverSocket = ss
        boundPort = ss.localPort
        executor = Executors.newCachedThreadPool()

        acceptThread = Thread({
            while (running.get() && !ss.isClosed) {
                try {
                    val client = ss.accept()
                    client.tcpNoDelay = true
                    client.soTimeout = 60_000
                    executor?.execute { handleClient(client) }
                } catch (_: IOException) {
                    if (running.get()) {
                        Log.w(TAG, "Accept interrupted")
                    }
                }
            }
        }, "HiddifyLocalProxy-Accept").apply {
            isDaemon = true
            start()
        }
        return boundPort
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { executor?.shutdownNow() }
        executor = null
        acceptThread = null
        activeConnections.set(0)
    }

    private fun handleClient(client: Socket) {
        activeConnections.incrementAndGet()
        try {
            client.use { sock ->
                val bufferedIn = BufferedInputStream(sock.getInputStream(), 8192)
                val clientOut = sock.getOutputStream()
                bufferedIn.mark(1)
                val firstByte = bufferedIn.read()
                if (firstByte == -1) return
                bufferedIn.reset()

                if (firstByte == 0x05) {
                    handleSocks5Client(sock, bufferedIn, clientOut)
                } else {
                    handleHttpClient(sock, bufferedIn, clientOut)
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Client session ended: ${t.message}")
        } finally {
            activeConnections.decrementAndGet()
        }
    }

    // region SOCKS5 Inbound

    private fun handleSocks5Client(client: Socket, clientIn: BufferedInputStream, clientOut: OutputStream) {
        val dataIn = DataInputStream(clientIn)
        val ver = dataIn.readUnsignedByte()
        if (ver != 0x05) return
        val nMethods = dataIn.readUnsignedByte()
        dataIn.readFully(ByteArray(nMethods))

        // Reply: no authentication required
        clientOut.write(byteArrayOf(0x05, 0x00))
        clientOut.flush()

        val reqVer = dataIn.readUnsignedByte()
        val cmd = dataIn.readUnsignedByte()
        dataIn.readUnsignedByte() // RSV
        val atyp = dataIn.readUnsignedByte()
        if (reqVer != 0x05 || cmd != 0x01) {
            // Only CONNECT is supported
            clientOut.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            clientOut.flush()
            return
        }

        val targetHost = when (atyp) {
            0x01 -> {
                val b = ByteArray(4)
                dataIn.readFully(b)
                Inet4Address.getByAddress(b).hostAddress ?: return
            }
            0x03 -> {
                val len = dataIn.readUnsignedByte()
                val b = ByteArray(len)
                dataIn.readFully(b)
                String(b, Charsets.UTF_8)
            }
            0x04 -> {
                val b = ByteArray(16)
                dataIn.readFully(b)
                Inet6Address.getByAddress(b).hostAddress ?: return
            }
            else -> return
        }
        val targetPort = dataIn.readUnsignedShort()

        val tunnel = try {
            dialer.openTunnel(targetHost, targetPort)
        } catch (t: Throwable) {
            clientOut.write(byteArrayOf(0x05, 0x05, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            clientOut.flush()
            return
        }

        tunnel.use { upstream ->
            clientOut.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            clientOut.flush()
            client.soTimeout = 0
            relayBidirectional(clientIn, clientOut, upstream.input, upstream.output)
        }
    }

    // endregion

    // region HTTP / HTTPS CONNECT Inbound

    private fun handleHttpClient(client: Socket, clientIn: BufferedInputStream, clientOut: OutputStream) {
        val requestLine = ProxyOutboundDialer.readHttpLine(clientIn) ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 3) return
        val method = parts[0].uppercase()
        val rawTarget = parts[1]
        val httpVersion = parts[2]

        val headers = mutableListOf<String>()
        while (true) {
            val line = ProxyOutboundDialer.readHttpLine(clientIn) ?: break
            if (line.isEmpty()) break
            headers.add(line)
        }

        if (method == "CONNECT") {
            val (targetHost, targetPort) = parseHostPort(rawTarget, 443)
            if (targetHost.isBlank()) {
                clientOut.write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray())
                clientOut.flush()
                return
            }
            val tunnel = try {
                dialer.openTunnel(targetHost, targetPort)
            } catch (t: Throwable) {
                clientOut.write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray())
                clientOut.flush()
                return
            }
            tunnel.use { upstream ->
                clientOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                clientOut.flush()
                client.soTimeout = 0
                relayBidirectional(clientIn, clientOut, upstream.input, upstream.output)
            }
        } else {
            // Plain HTTP proxy request (GET http://example.com/path HTTP/1.1)
            val uri = runCatching { URI(rawTarget) }.getOrNull()
            val hostHeader = headers.firstOrNull { it.startsWith("Host:", ignoreCase = true) }
                ?.substringAfter(":")?.trim().orEmpty()
            val targetHost = uri?.host?.takeIf { it.isNotBlank() }
                ?: parseHostPort(hostHeader, 80).first
            val targetPort = uri?.port?.takeIf { it > 0 }
                ?: parseHostPort(hostHeader, 80).second

            if (targetHost.isBlank()) {
                clientOut.write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray())
                clientOut.flush()
                return
            }

            val relativePath = buildString {
                val p = uri?.rawPath?.takeIf { it.isNotBlank() } ?: "/"
                append(p)
                if (!uri?.rawQuery.isNullOrBlank()) {
                    append('?').append(uri?.rawQuery)
                }
            }

            val tunnel = try {
                dialer.openTunnel(targetHost, targetPort)
            } catch (t: Throwable) {
                clientOut.write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray())
                clientOut.flush()
                return
            }

            tunnel.use { upstream ->
                val rebuilt = ByteArrayOutputStream(512)
                rebuilt.write("$method $relativePath $httpVersion\r\n".toByteArray(Charsets.ISO_8859_1))
                var hasHost = false
                for (h in headers) {
                    if (h.startsWith("Proxy-Connection:", ignoreCase = true) ||
                        h.startsWith("Proxy-Authorization:", ignoreCase = true)
                    ) continue
                    if (h.startsWith("Host:", ignoreCase = true)) hasHost = true
                    rebuilt.write("$h\r\n".toByteArray(Charsets.ISO_8859_1))
                }
                if (!hasHost) {
                    val hostLine = if (targetPort == 80) targetHost else "$targetHost:$targetPort"
                    rebuilt.write("Host: $hostLine\r\n".toByteArray(Charsets.ISO_8859_1))
                }
                rebuilt.write("\r\n".toByteArray(Charsets.ISO_8859_1))
                val initialBytes = rebuilt.toByteArray()
                upstream.output.write(initialBytes)
                upstream.output.flush()
                totalUplinkBytes.addAndGet(initialBytes.size.toLong())

                relayBidirectional(clientIn, clientOut, upstream.input, upstream.output)
            }
        }
    }

    private fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = authority.trim()
        if (trimmed.startsWith("[")) {
            val endBracket = trimmed.indexOf(']')
            if (endBracket > 0) {
                val host = trimmed.substring(1, endBracket)
                val port = trimmed.substring(endBracket + 1).removePrefix(":").toIntOrNull() ?: defaultPort
                return host to port
            }
        }
        val colonIdx = trimmed.lastIndexOf(':')
        return if (colonIdx > 0) {
            val host = trimmed.substring(0, colonIdx)
            val port = trimmed.substring(colonIdx + 1).toIntOrNull() ?: defaultPort
            host to port
        } else {
            trimmed to defaultPort
        }
    }

    // endregion

    private fun relayBidirectional(
        clientIn: InputStream,
        clientOut: OutputStream,
        upstreamIn: InputStream,
        upstreamOut: OutputStream,
    ) {
        val pool = executor ?: return
        val uploadFuture = pool.submit {
            pipeStream(clientIn, upstreamOut, totalUplinkBytes)
        }
        try {
            pipeStream(upstreamIn, clientOut, totalDownlinkBytes)
        } finally {
            uploadFuture.cancel(true)
        }
    }

    private fun pipeStream(src: InputStream, dst: OutputStream, counter: AtomicLong) {
        val buf = ByteArray(16 * 1024)
        try {
            while (running.get()) {
                val n = src.read(buf)
                if (n <= 0) break
                dst.write(buf, 0, n)
                dst.flush()
                counter.addAndGet(n.toLong())
            }
        } catch (_: Throwable) {
            // Connection closed normally or reset
        }
    }

    companion object {
        private const val TAG = "LocalProxyServer"
    }
}
