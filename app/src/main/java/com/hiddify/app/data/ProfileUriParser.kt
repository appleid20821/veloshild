package com.hiddify.app.data

import android.util.Base64
import com.hiddify.app.model.Profile
import com.hiddify.app.model.ProxyNode
import com.hiddify.app.model.SubscriptionInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.UUID

object ProfileUriParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val supportedSchemes = setOf(
        "vless", "vmess", "trojan", "ss", "ssr", "hy2", "hysteria2",
        "tuic", "wg", "wireguard", "warp", "ssh", "socks", "socks5", "http", "https"
    )

    fun isHttpUrl(input: String): Boolean {
        val trimmed = input.trim()
        return trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
    }

    /**
     * Parses raw text from clipboard, manual entry, or subscription response into ProxyNodes.
     * Supports sing-box JSON, plain multi-line URIs, and Base64-encoded V2Ray subscriptions.
     */
    fun parseProxiesFromContent(content: String): List<ProxyNode> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return emptyList()

        // 1. Try sing-box JSON format
        if (trimmed.startsWith("{")) {
            parseSingBoxJson(trimmed)?.takeIf { it.isNotEmpty() }?.let { return it }
        }

        // 2. Try plain line-by-line URIs
        val directLines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val directNodes = directLines.mapNotNull { parseSingleUri(it) }
        if (directNodes.isNotEmpty()) return directNodes

        // 3. Try Base64 decoding (standard V2Ray subscription format)
        val decoded = runCatching {
            val padded = trimmed.replace('-', '+').replace('_', '/')
            String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()

        if (!decoded.isNullOrBlank()) {
            val decodedNodes = decoded.lines().map { it.trim() }.mapNotNull { parseSingleUri(it) }
            if (decodedNodes.isNotEmpty()) return decodedNodes
        }

        return emptyList()
    }

    private fun parseSingBoxJson(rawJson: String): List<ProxyNode>? {
        return runCatching {
            val root = json.parseToJsonElement(rawJson).jsonObject
            val outbounds = root["outbounds"]?.jsonArray ?: return null
            outbounds.mapNotNull { el ->
                val obj = el.jsonObject
                val type = obj["type"]?.jsonPrimitive?.content ?: return@mapNotNull null
                if (type in setOf("direct", "block", "dns", "selector", "urltest")) return@mapNotNull null
                val tag = obj["tag"]?.jsonPrimitive?.content ?: "$type-server"
                val server = obj["server"]?.jsonPrimitive?.content ?: ""
                val port = obj["server_port"]?.jsonPrimitive?.content?.toIntOrNull() ?: 443
                val tlsObj = obj["tls"]?.jsonObject
                val insecure = tlsObj?.get("insecure")?.jsonPrimitive?.content == "true"
                val country = guessCountry(tag)
                ProxyNode(
                    tag = tag,
                    name = tag,
                    protocol = type.uppercase(),
                    serverHost = server,
                    serverPort = port,
                    countryCode = country.first,
                    countryName = country.second,
                    isInsecure = insecure,
                    rawUri = el.toString(),
                )
            }
        }.getOrNull()
    }

    fun parseSingleUri(rawLine: String): ProxyNode? {
        val line = rawLine.trim()
        val schemeIdx = line.indexOf("://")
        if (schemeIdx <= 0) return null
        val scheme = line.substring(0, schemeIdx).lowercase()
        if (scheme !in supportedSchemes) return null
        if ((scheme == "http" || scheme == "https") && !looksLikeProxyHttpUri(line)) return null

        if (scheme == "vmess") {
            return parseVmessUri(line)
        }

        return runCatching {
            val uri = URI(line)
            val host = uri.host ?: ""
            val port = if (uri.port > 0) uri.port else 443
            val fragment = uri.rawFragment?.let {
                runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
            }?.takeIf { it.isNotBlank() }
            val query = uri.rawQuery.orEmpty()
            val insecure = query.contains("allowInsecure=1", ignoreCase = true) ||
                query.contains("insecure=1", ignoreCase = true) ||
                (scheme == "vless" && query.contains("security=none", ignoreCase = true))
            val displayName = fragment ?: "${scheme.uppercase()} · ${host.ifBlank { "Node" }}"
            val country = guessCountry(displayName)
            ProxyNode(
                tag = "${scheme}_${UUID.randomUUID().toString().take(6)}",
                name = displayName,
                protocol = normalizeProtocol(scheme),
                serverHost = host,
                serverPort = port,
                countryCode = country.first,
                countryName = country.second,
                isInsecure = insecure,
                rawUri = line,
            )
        }.getOrNull()
    }

    private fun parseVmessUri(line: String): ProxyNode? {
        val payload = line.removePrefix("vmess://").trim()
        val decoded = runCatching {
            String(Base64.decode(payload, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull() ?: return null

        return runCatching {
            val obj = json.parseToJsonElement(decoded).jsonObject
            val ps = obj["ps"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            val add = obj["add"]?.jsonPrimitive?.content ?: ""
            val port = obj["port"]?.jsonPrimitive?.content?.toIntOrNull() ?: 443
            val tls = obj["tls"]?.jsonPrimitive?.content ?: ""
            val name = ps ?: "VMess · ${add.ifBlank { "Server" }}"
            val country = guessCountry(name)
            ProxyNode(
                tag = "vmess_${UUID.randomUUID().toString().take(6)}",
                name = name,
                protocol = "VMESS",
                serverHost = add,
                serverPort = port,
                countryCode = country.first,
                countryName = country.second,
                isInsecure = tls.isEmpty() || tls == "none",
                rawUri = line,
            )
        }.getOrNull()
    }

    private fun looksLikeProxyHttpUri(line: String): Boolean {
        val uri = runCatching { URI(line) }.getOrNull() ?: return false
        val hasPath = !uri.rawPath.isNullOrBlank() && uri.rawPath != "/"
        if (hasPath) return false
        return !uri.rawUserInfo.isNullOrBlank() || uri.port > 0
    }

    private fun normalizeProtocol(scheme: String): String = when (scheme.lowercase()) {
        "hy2", "hysteria2" -> "HYSTERIA2"
        "ss" -> "SHADOWSOCKS"
        "wg", "wireguard" -> "WIREGUARD"
        "socks", "socks5" -> "SOCKS5"
        else -> scheme.uppercase()
    }

    /**
     * Fetches a remote subscription URL over HTTP(S), parsing `subscription-userinfo` headers
     * and the returned proxy list.
     */
    suspend fun fetchRemoteSubscription(urlString: String, customName: String? = null): Result<Profile> =
        withContext(Dispatchers.IO) {
            runCatching {
                val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "HiddifyNext/5.9.15 (Android)")
                }
                try {
                    val code = connection.responseCode
                    if (code !in 200..299) {
                        error("Server responded with HTTP $code")
                    }
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val userInfoHeader = connection.getHeaderField("subscription-userinfo")
                    val titleHeader = connection.getHeaderField("profile-title")
                    val resolvedTitle = customName?.takeIf { it.isNotBlank() }
                        ?: decodeProfileTitle(titleHeader)
                        ?: runCatching { URI(urlString).host }.getOrNull()
                        ?: "Remote Profile"
                    val subInfo = parseSubscriptionUserInfo(userInfoHeader)
                    val parsedNodes = parseProxiesFromContent(body)
                    if (parsedNodes.isEmpty()) {
                        error("No supported proxy configurations found in subscription response")
                    }
                    Profile(
                        id = UUID.randomUUID().toString(),
                        name = resolvedTitle,
                        url = urlString,
                        isRemote = true,
                        lastUpdatedMillis = System.currentTimeMillis(),
                        subscriptionInfo = subInfo,
                        proxies = withAutoGroups(parsedNodes),
                        rawConfig = body,
                    )
                } finally {
                    connection.disconnect()
                }
            }
        }

    fun decodeProfileTitle(header: String?): String? {
        if (header.isNullOrBlank()) return null
        return if (header.startsWith("base64:", ignoreCase = true)) {
            runCatching {
                String(Base64.decode(header.substringAfter(":"), Base64.DEFAULT), Charsets.UTF_8)
            }.getOrNull()
        } else {
            header
        }
    }

    fun parseSubscriptionUserInfo(header: String?): SubscriptionInfo? {
        if (header.isNullOrBlank()) return null
        val map = header.split(";").mapNotNull { pair ->
            val parts = pair.trim().split("=")
            if (parts.size == 2) parts[0].trim().lowercase() to parts[1].trim().toLongOrNull() else null
        }.toMap()
        val total = map["total"] ?: return null
        val upload = map["upload"] ?: 0L
        val download = map["download"] ?: 0L
        val expireSec = map["expire"]
        return SubscriptionInfo(
            uploadBytes = upload,
            downloadBytes = download,
            totalBytes = total,
            expireEpochMillis = expireSec?.takeIf { it > 0L }?.times(1000L),
        )
    }

    /**
     * Real TCP handshake latency probe for a proxy node's host and port.
     */
    suspend fun measureTcpDelay(host: String, port: Int, timeoutMs: Int = 2500): Int =
        withContext(Dispatchers.IO) {
            if (host.isBlank()) return@withContext -1
            val start = System.currentTimeMillis()
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port.coerceIn(1, 65535)), timeoutMs)
                }
                (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
            }.getOrDefault(-1)
        }

    fun withAutoGroups(nodes: List<ProxyNode>): List<ProxyNode> {
        val clean = nodes.filterNot { it.isGroup }
        val groups = listOf(
            ProxyNode(
                tag = "lowest",
                name = "Fastest (Auto)",
                protocol = "URLTEST",
                countryCode = "",
                countryName = "Auto Select",
                isGroup = true,
            ),
            ProxyNode(
                tag = "balance",
                name = "Balance (Auto)",
                protocol = "LOADBALANCE",
                countryCode = "",
                countryName = "Load Balancer",
                isGroup = true,
            ),
        )
        return groups + clean
    }

    fun createBuiltInFreeWarpProfile(): Profile {
        val now = System.currentTimeMillis()
        val nodes = listOf(
            ProxyNode(
                tag = "warp_auto",
                name = "WARP Auto Endpoint",
                protocol = "WARP",
                serverHost = "engage.cloudflareclient.com",
                serverPort = 2408,
                countryCode = "DE",
                countryName = "Germany",
                organization = "Cloudflare, Inc.",
                ipAddress = "104.28.198.42",
                delayMs = 0,
                rawUri = "warp://auto#WARP%20Auto%20Endpoint",
            ),
            ProxyNode(
                tag = "warp_masque",
                name = "WARP MASQUE (HTTP/3)",
                protocol = "WARP",
                serverHost = "engage.cloudflareclient.com",
                serverPort = 443,
                countryCode = "NL",
                countryName = "Netherlands",
                organization = "Cloudflare, Inc.",
                ipAddress = "104.28.210.17",
                delayMs = 0,
                rawUri = "warp://auto?mode=masque#WARP%20MASQUE",
            ),
            ProxyNode(
                tag = "warp_noise",
                name = "WARP Noise (Anti-DPI)",
                protocol = "WIREGUARD",
                serverHost = "162.159.192.1",
                serverPort = 2408,
                countryCode = "US",
                countryName = "United States",
                organization = "Cloudflare, Inc.",
                ipAddress = "104.28.32.91",
                delayMs = 0,
                rawUri = "warp://162.159.192.1:2408?ifp=5-10#WARP%20Noise",
            ),
        )
        return Profile(
            id = "free-warp-${UUID.randomUUID().toString().take(6)}",
            name = "Hiddify Free WARP",
            url = "warp://auto",
            isRemote = false,
            lastUpdatedMillis = now,
            proxies = withAutoGroups(nodes),
            rawConfig = nodes.joinToString("\n") { it.rawUri },
        )
    }

    fun createBuiltInFreePsiphonProfile(): Profile {
        val now = System.currentTimeMillis()
        val nodes = listOf(
            ProxyNode(
                tag = "psiphon_best",
                name = "Psiphon Fastest Region",
                protocol = "PSIPHON",
                serverHost = "psiphon.ca",
                serverPort = 443,
                countryCode = "CA",
                countryName = "Canada",
                organization = "Psiphon Inc.",
                ipAddress = "198.51.100.24",
                delayMs = 0,
                rawUri = "psiphon://auto#Psiphon%20Fastest",
            ),
            ProxyNode(
                tag = "psiphon_de",
                name = "Psiphon Frankfurt",
                protocol = "PSIPHON",
                serverHost = "psiphon.ca",
                serverPort = 443,
                countryCode = "DE",
                countryName = "Germany",
                organization = "Psiphon Inc.",
                ipAddress = "198.51.100.88",
                delayMs = 0,
                rawUri = "psiphon://DE#Psiphon%20Frankfurt",
            ),
            ProxyNode(
                tag = "psiphon_nl",
                name = "Psiphon Amsterdam",
                protocol = "PSIPHON",
                serverHost = "psiphon.ca",
                serverPort = 443,
                countryCode = "NL",
                countryName = "Netherlands",
                organization = "Psiphon Inc.",
                ipAddress = "198.51.100.112",
                delayMs = 0,
                rawUri = "psiphon://NL#Psiphon%20Amsterdam",
            ),
        )
        return Profile(
            id = "free-psiphon-${UUID.randomUUID().toString().take(6)}",
            name = "Hiddify Free Psiphon",
            url = "psiphon://auto",
            isRemote = false,
            lastUpdatedMillis = now,
            proxies = withAutoGroups(nodes),
            rawConfig = nodes.joinToString("\n") { it.rawUri },
        )
    }

    private fun guessCountry(text: String): Pair<String, String> {
        val upper = text.uppercase()
        val mapping = listOf(
            listOf("GERMANY", "FRANKFURT", " DE", "DE-", "🇩🇪") to ("DE" to "Germany"),
            listOf("NETHERLANDS", "AMSTERDAM", " NL", "NL-", "🇳🇱") to ("NL" to "Netherlands"),
            listOf("UNITED STATES", "USA", "NEW YORK", " US", "US-", "🇺🇸") to ("US" to "United States"),
            listOf("UNITED KINGDOM", "LONDON", " UK", "GB-", "🇬🇧") to ("GB" to "United Kingdom"),
            listOf("FINLAND", "HELSINKI", " FI", "FI-", "🇫🇮") to ("FI" to "Finland"),
            listOf("FRANCE", "PARIS", " FR", "FR-", "🇫🇷") to ("FR" to "France"),
            listOf("SINGAPORE", " SG", "SG-", "🇸🇬") to ("SG" to "Singapore"),
            listOf("JAPAN", "TOKYO", " JP", "JP-", "🇯🇵") to ("JP" to "Japan"),
            listOf("CANADA", "TORONTO", " CA", "CA-", "🇨🇦") to ("CA" to "Canada"),
            listOf("SWEDEN", "STOCKHOLM", " SE", "SE-", "🇸🇪") to ("SE" to "Sweden"),
            listOf("TURKEY", "ISTANBUL", " TR", "TR-", "🇹🇷") to ("TR" to "Turkey"),
            listOf("SWITZERLAND", "ZURICH", " CH", "CH-", "🇨🇭") to ("CH" to "Switzerland"),
        )
        for ((keywords, pair) in mapping) {
            if (keywords.any { upper.contains(it) }) return pair
        }
        return "" to ""
    }
}
