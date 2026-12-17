package com.mrcvpn.app.core.parser

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import com.mrcvpn.app.core.model.ParsedSubscription
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.ServerProtocol
import com.mrcvpn.app.core.model.TransportType
import org.json.JSONArray
import org.json.JSONObject

/**
 * Parses a subscription response body in any of the formats real panels emit:
 *
 *  1. newline list of share links (plain)
 *  2. Base64-encoded newline list of share links (the classic format)
 *  3. sing-box JSON config (`outbounds` of typed proxy outbounds)
 *  4. Xray JSON config (`outbounds` with `protocol` + `settings` + `streamSettings`)
 *  5. Clash YAML (`proxies:` list) — a deliberately small, targeted parser
 *  6. WireGuard `[Interface]`/`[Peer]` INI document
 *  7. OpenVPN `.ovpn` document (stored; engine not bundled — see README)
 *
 * Nothing is invented: fields that a format does not carry stay unset.
 */
object SubscriptionBodyParser {

    fun parse(body: String, sourceName: String = "Subscription"): ParsedSubscription {
        val trimmed = body.trim().trim('\uFEFF')
        if (trimmed.isEmpty()) return ParsedSubscription(emptyList())

        // 1) JSON documents/arrays. Only an actual hit counts: a body that
        // merely starts with '[' (e.g. WireGuard INI "[Interface]") can make
        // org.json produce a spurious one-element array, which must not
        // short-circuit the format detection below.
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val parsed = parseJsonDocument(trimmed)
            if (!parsed.isNullOrEmpty()) return ParsedSubscription(parsed)
        }

        // 2) Clash YAML
        if (looksLikeClash(trimmed)) {
            return ParsedSubscription(parseClashYaml(trimmed))
        }

        // 3) WireGuard INI
        if (trimmed.contains("[Interface]") && trimmed.contains("[Peer]")) {
            val cfg = ShareLinkParser.parseWireGuardIni(trimmed, sourceName)
            return ParsedSubscription(listOfNotNull(cfg))
        }

        // 4) OpenVPN document
        if (looksLikeOpenVpn(trimmed)) {
            return ParsedSubscription(listOf(parseOpenVpn(trimmed, sourceName)))
        }

        // 5) Plain share-link lines
        val plain = parseLinkLines(trimmed)
        if (plain.isNotEmpty()) return ParsedSubscription(plain)

        // 5b) Share links embedded in surrounding text/HTML (some providers
        // return a small web page that embeds the links instead of raw text)
        val embedded = extractEmbeddedLinks(trimmed)
        if (embedded.isNotEmpty()) return ParsedSubscription(embedded)

        // 5c) Fully URL-encoded payload
        if (trimmed.contains("%3A", ignoreCase = true)) {
            val decoded = runCatching {
                URLDecoder.decode(trimmed, StandardCharsets.UTF_8.name())
            }.getOrNull()
            if (decoded != null && decoded != trimmed) {
                val fromEncoded = parseLinkLines(decoded)
                    .ifEmpty { extractEmbeddedLinks(decoded) }
                if (fromEncoded.isNotEmpty()) return ParsedSubscription(fromEncoded)
            }
        }

        // 6) Base64 payload that itself is links / JSON / YAML
        val decoded = ShareLinkParser.b64DecodeToString(
            trimmed.replace(Regex("\\s"), "")
        )
        if (decoded != null && decoded.length >= 8) {
            val inner = parseDecoded(decoded, sourceName)
            if (inner.isNotEmpty()) return ParsedSubscription(inner)
        }
        return ParsedSubscription(emptyList())
    }

    private fun parseDecoded(decoded: String, sourceName: String): List<ServerConfig> {
        val t = decoded.trim()
        if (t.startsWith("{") || t.startsWith("[")) {
            val parsed = parseJsonDocument(t)
            if (!parsed.isNullOrEmpty()) return parsed
        }
        if (looksLikeClash(t)) return parseClashYaml(t)
        val lines = parseLinkLines(t)
        if (lines.isNotEmpty()) return lines
        if (t.contains("[Interface]") && t.contains("[Peer]")) {
            return listOfNotNull(ShareLinkParser.parseWireGuardIni(t, sourceName))
        }
        return emptyList()
    }

    private fun parseLinkLines(text: String): List<ServerConfig> {
        val result = mutableListOf<ServerConfig>()
        for (line in text.lineSequence()) {
            val candidate = line.trim()
            if (candidate.isEmpty() || candidate.startsWith("#")) continue
            if (ShareLinkParser.isShareLink(candidate)) {
                ShareLinkParser.parseOne(candidate)?.let { result += it }
            }
        }
        return result
    }

    private val embeddedLinkRegex = Regex(
        """(?:vless|vmess|trojan|ss|ssr|hysteria2|hysteria|hy2|tuic|wireguard|wg|socks5|socks|https?)://[^\s"'<>]+"""
    )

    /** Finds share links anywhere inside a larger text/HTML document. */
    private fun extractEmbeddedLinks(text: String): List<ServerConfig> {
        val out = mutableListOf<ServerConfig>()
        val seen = mutableSetOf<String>()
        for (match in embeddedLinkRegex.findAll(text)) {
            val link = match.value.trimEnd(',', ';')
            if (link.length < 10 || !seen.add(link)) continue
            ShareLinkParser.parseOne(link)?.let { out += it }
        }
        return out
    }

    // -------------------------------------------------------------------- JSON
    private fun parseJsonDocument(text: String): List<ServerConfig>? {
        // Top-level array of outbounds or links
        if (text.startsWith("[")) {
            val array = runCatching { JSONArray(text) }.getOrNull() ?: return null
            val out = mutableListOf<ServerConfig>()
            for (i in 0 until array.length()) {
                when (val item = array.opt(i)) {
                    is JSONObject -> configFromJsonOutbound(item)?.let { out += it }
                    is String -> ShareLinkParser.parseOne(item)?.let { out += it }
                }
            }
            return out
        }
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        // Single outbound object
        if (root.has("type") && root.has("server")) {
            return listOfNotNull(configFromJsonOutbound(root))
        }
        val outbounds = root.optJSONArray("outbounds") ?: return null
        val out = mutableListOf<ServerConfig>()
        for (i in 0 until outbounds.length()) {
            val ob = outbounds.optJSONObject(i) ?: continue
            configFromJsonOutbound(ob)?.let { out += it }
        }
        return out
    }

    private fun configFromJsonOutbound(ob: JSONObject): ServerConfig? {
        // Xray style: {protocol, tag, settings:{...}, streamSettings:{...}}
        if (ob.has("protocol")) return configFromXrayOutbound(ob)
        val type = ob.optString("type").lowercase()
        val protocol = ServerProtocol.fromSingBoxType(type)
        if (protocol == ServerProtocol.UNKNOWN || protocol == ServerProtocol.OPENVPN) return null
        if (type == "selector" || type == "urltest" || type == "direct" || type == "block") return null

        // WireGuard sing-box endpoint
        if (protocol == ServerProtocol.WIREGUARD) {
            val peers = ob.optJSONArray("peers")
            val peer = peers?.optJSONObject(0)
            val server = peer?.optString("server")?.takeIf { it.isNotBlank() } ?: return null
            val addresses = ob.optJSONArray("address")
            val addrs = mutableListOf<String>()
            if (addresses != null) {
                for (i in 0 until addresses.length()) addrs += addresses.optString(i)
            }
            return ServerConfig(
                name = ob.optString("tag").ifBlank { "${server}:${peer.optInt("server_port", 51820)}" },
                protocol = protocol,
                server = server,
                port = peer?.optInt("server_port", 51820) ?: 51820,
                wgPrivateKey = ob.optString("private_key").ifBlank { null },
                wgPeerPublicKey = peer?.optString("public_key")?.ifBlank { null },
                wgPreSharedKey = peer?.optString("pre_shared_key")?.ifBlank { null },
                wgLocalAddress = addrs.firstOrNull { !it.contains(":") },
                wgLocalAddressV6 = addrs.firstOrNull { it.contains(":") },
                wgMtu = ob.optInt("mtu", 0).takeIf { it > 0 },
            )
        }

        val server = ob.optString("server").takeIf { it.isNotBlank() } ?: return null
        val port = ob.optInt("server_port", 0).takeIf { it in 1..65535 } ?: return null
        val name = ob.optString("tag").takeIf { it.isNotBlank() } ?: "${server}:$port"

        val tls = ob.optJSONObject("tls")
        val transport = ob.optJSONObject("transport")
        val networkFromTransport = transport?.optString("type")?.takeIf { it.isNotBlank() }
        val network = TransportType.fromWireName(networkFromTransport ?: ob.optString("network").ifBlank { null })

        fun transportHeaderHost(): String? {
            val headers = transport?.optJSONObject("headers") ?: return null
            for (key in headers.keys()) {
                if (key.equals("host", ignoreCase = true)) {
                    val v = headers.opt(key)
                    return when (v) {
                        is JSONArray -> v.optString(0).ifBlank { null }
                        is String -> v.ifBlank { null }
                        else -> null
                    }
                }
            }
            return null
        }

        fun tlsField(key: String): String? = tls?.optString(key)?.ifBlank { null }

        val reality = tls?.optJSONObject("reality")
        val utls = tls?.optJSONObject("utls")
        val obfs = ob.optJSONObject("obfs")
        val alpnArray = tls?.optJSONArray("alpn")
        val alpn = if (alpnArray != null && alpnArray.length() > 0) {
            (0 until alpnArray.length()).joinToString(",") { alpnArray.optString(it) }
        } else {
            null
        }

        return ServerConfig(
            name = name,
            protocol = protocol,
            server = server,
            port = port,
            uuid = ob.optString("uuid").ifBlank { null },
            password = ob.optString("password").ifBlank { null },
            username = ob.optString("username").ifBlank { null },
            method = ob.optString("method").ifBlank { null },
            security = ob.optString("security").ifBlank { null },
            alterId = ob.optInt("alter_id", 0),
            flow = ob.optString("flow").ifBlank { null },
            network = network,
            wsHost = transportHeaderHost() ?: ob.optString("host").ifBlank { null },
            wsPath = transport?.optString("path")?.ifBlank { ob.optString("path").ifBlank { null } },
            grpcServiceName = transport?.optString("service_name")?.ifBlank { null },
            httpHost = transportHeaderHost(),
            httpPath = transport?.optString("path")?.ifBlank { null },
            splithttpMode = transport?.optString("mode")?.ifBlank { null },
            tlsEnabled = tls?.optBoolean("enabled", false) ?: (protocol == ServerProtocol.TROJAN ||
                protocol == ServerProtocol.HYSTERIA2 || protocol == ServerProtocol.TUIC),
            sni = tlsField("server_name"),
            insecure = tls?.optBoolean("insecure", false) ?: false,
            alpn = alpn,
            fingerprint = utls?.optString("fingerprint")?.ifBlank { null },
            realityPublicKey = reality?.optString("public_key")?.ifBlank { null },
            realityShortId = reality?.optString("short_id")?.ifBlank { null },
            plugin = ob.optString("plugin").ifBlank { null },
            pluginOpts = ob.optString("plugin_opts").ifBlank { null },
            obfsType = obfs?.optString("type")?.ifBlank { null },
            obfsPassword = obfs?.optString("password")?.ifBlank { null },
            upMbps = ob.optInt("up_mbps", 0).takeIf { it > 0 },
            downMbps = ob.optInt("down_mbps", 0).takeIf { it > 0 },
            congestionControl = ob.optString("congestion_control").ifBlank { null },
            udpRelayMode = ob.optString("udp_relay_mode").ifBlank { null },
        )
    }

    private fun configFromXrayOutbound(ob: JSONObject): ServerConfig? {
        val protocol = when (ob.optString("protocol").lowercase()) {
            "vless" -> ServerProtocol.VLESS
            "vmess" -> ServerProtocol.VMESS
            "trojan" -> ServerProtocol.TROJAN
            "shadowsocks" -> ServerProtocol.SHADOWSOCKS
            "socks" -> ServerProtocol.SOCKS5
            "wireguard" -> ServerProtocol.WIREGUARD
            else -> return null
        }
        val settings = ob.optJSONObject("settings") ?: JSONObject()
        val stream = ob.optJSONObject("streamSettings") ?: JSONObject()

        val tag = ob.optString("tag").ifBlank { null }
        val network = TransportType.fromWireName(stream.optString("network").ifBlank { null })
        val security = stream.optString("security").lowercase()
        val tlsSettings = stream.optJSONObject("tlsSettings")
        val realitySettings = stream.optJSONObject("realitySettings")
        val wsSettings = stream.optJSONObject("wsSettings")
        val grpcSettings = stream.optJSONObject("grpcSettings")
        val httpSettings = stream.optJSONObject("httpSettings")
        val splithttpSettings = stream.optJSONObject("splithttpSettings")
            ?: stream.optJSONObject("xhttpSettings")

        fun hostFrom(headers: JSONObject?): String? {
            val h = headers?.optJSONObject("headers") ?: return null
            for (key in h.keys()) {
                if (key.equals("host", ignoreCase = true)) {
                    val v = h.opt(key)
                    if (v is JSONArray) return v.optString(0).ifBlank { null }
                    if (v is String) return v.ifBlank { null }
                }
            }
            return null
        }

        val httpHosts = httpSettings?.optJSONArray("host")
        val httpHost = if (httpHosts != null && httpHosts.length() > 0) {
            httpHosts.optString(0).ifBlank { null }
        } else {
            null
        }

        val base = ServerConfig(
            name = tag ?: "Server",
            protocol = protocol,
            server = "",
            port = 0,
            network = network,
            wsHost = hostFrom(wsSettings) ?: httpHost,
            wsPath = wsSettings?.optString("path")?.ifBlank { null }
                ?: splithttpSettings?.optString("path")?.ifBlank { null }
                ?: httpSettings?.optString("path")?.ifBlank { null },
            grpcServiceName = grpcSettings?.optString("serviceName")?.ifBlank { null },
            httpHost = httpHost,
            httpPath = httpSettings?.optString("path")?.ifBlank { null },
            splithttpMode = splithttpSettings?.optString("mode")?.ifBlank { null },
            tlsEnabled = security == "tls" || security == "reality",
            sni = tlsSettings?.optString("serverName")?.ifBlank { null }
                ?: realitySettings?.optString("serverName")?.ifBlank { null },
            insecure = tlsSettings?.optBoolean("allowInsecure", false) ?: false,
            alpn = tlsSettings?.optJSONArray("alpn")?.let { arr ->
                if (arr.length() == 0) null else (0 until arr.length()).joinToString(",") { arr.optString(it) }
            },
            fingerprint = tlsSettings?.optString("fingerprint")?.ifBlank { null }
                ?: realitySettings?.optString("fingerprint")?.ifBlank { null },
            realityPublicKey = realitySettings?.optString("publicKey")?.ifBlank { null },
            realityShortId = realitySettings?.optString("shortId")?.ifBlank { null },
        )

        return when (protocol) {
            ServerProtocol.VLESS, ServerProtocol.VMESS -> {
                val vnext = settings.optJSONArray("vnext")?.optJSONObject(0) ?: return null
                val user = vnext.optJSONArray("users")?.optJSONObject(0) ?: JSONObject()
                val server = vnext.optString("address").takeIf { it.isNotBlank() } ?: return null
                val port = vnext.optInt("port", 0).takeIf { it in 1..65535 } ?: return null
                base.copy(
                    name = tag ?: "${server}:$port",
                    server = server, port = port,
                    uuid = user.optString("id").ifBlank { null },
                    flow = user.optString("flow").ifBlank { null },
                    security = user.optString("security").ifBlank { null },
                    alterId = user.optInt("alterId", 0),
                )
            }
            ServerProtocol.TROJAN, ServerProtocol.SHADOWSOCKS -> {
                val srv = settings.optJSONArray("servers")?.optJSONObject(0) ?: return null
                val server = srv.optString("address").takeIf { it.isNotBlank() } ?: return null
                val port = srv.optInt("port", 0).takeIf { it in 1..65535 } ?: return null
                base.copy(
                    name = tag ?: "${server}:$port",
                    server = server, port = port,
                    password = srv.optString("password").ifBlank { srv.optString("email").ifBlank { null } },
                    method = srv.optString("method").ifBlank { null },
                )
            }
            ServerProtocol.SOCKS5 -> {
                val srv = settings.optJSONArray("servers")?.optJSONObject(0) ?: return null
                val user = srv.optJSONArray("users")?.optJSONObject(0)
                val server = srv.optString("address").takeIf { it.isNotBlank() } ?: return null
                val port = srv.optInt("port", 0).takeIf { it in 1..65535 } ?: return null
                base.copy(
                    name = tag ?: "${server}:$port",
                    server = server, port = port,
                    username = user?.optString("user")?.ifBlank { null },
                    password = user?.optString("pass")?.ifBlank { null },
                )
            }
            ServerProtocol.WIREGUARD -> {
                val scroll = settings.optJSONObject("secretKey")?.let { settings }
                @Suppress("UNUSED_VARIABLE") val unused = scroll
                val peers = settings.optJSONArray("peers")
                val peer = peers?.optJSONObject(0)
                val server = peer?.optString("endpoint")?.substringBeforeLast(":")
                    ?.trim('[', ']')?.takeIf { it.isNotBlank() } ?: return null
                val port = peer.optString("endpoint").substringAfterLast(":").toIntOrNull() ?: 51820
                val addresses = settings.optJSONArray("address")
                val addrs = mutableListOf<String>()
                if (addresses != null) {
                    for (i in 0 until addresses.length()) addrs += addresses.optString(i)
                }
                base.copy(
                    name = tag ?: "${server}:$port",
                    server = server, port = port,
                    wgPrivateKey = settings.optString("secretKey").ifBlank { null },
                    wgPeerPublicKey = peer?.optString("publicKey")?.ifBlank { null },
                    wgPreSharedKey = peer?.optString("preSharedKey")?.ifBlank { null },
                    wgLocalAddress = addrs.firstOrNull { !it.contains(":") },
                    wgLocalAddressV6 = addrs.firstOrNull { it.contains(":") },
                    network = TransportType.TCP,
                )
            }
            else -> null
        }
    }

    // ---------------------------------------------------------------- Clash YAML
    private fun looksLikeClash(text: String): Boolean {
        return text.lineSequence().any { line ->
            val t = line.trim()
            t == "proxies:" || t.startsWith("mixed-port:") || t.startsWith("proxy-providers:")
        } && text.contains("proxies:")
    }

    /**
     * Minimal, targeted Clash YAML parser for the `proxies:` list.
     * Supports nested maps (ws-opts, grpc-opts, reality-opts…) and inline
     * lists. Anchors/flow styles of full YAML are intentionally out of scope.
     */
    internal fun parseClashYaml(text: String): List<ServerConfig> {
        val proxies = mutableListOf<MutableMap<String, Any?>>()
        var inProxies = false
        var itemIndent = -1
        var current: MutableMap<String, Any?>? = null
        // Stack of (indent, map) for nested keys like headers: under ws-opts:
        val stack = mutableListOf<Pair<Int, MutableMap<String, Any?>>>()

        fun cleanValue(raw: String): String {
            var v = raw.trim()
            // strip trailing comment when preceded by whitespace (naive, YAML-ish)
            val hashIdx = v.indexOf(" #")
            if (hashIdx >= 0 && !v.startsWith("\"") && !v.startsWith("'")) {
                v = v.substring(0, hashIdx).trim()
            }
            if ((v.startsWith("\"") && v.endsWith("\"")) ||
                (v.startsWith("'") && v.endsWith("'"))
            ) {
                v = v.substring(1, v.length - 1)
            }
            return v
        }

        fun putAt(indent: Int, key: String, value: String) {
            val map = stack.lastOrNull { it.first < indent }?.second
                ?: current ?: return
            if (value.isEmpty()) {
                val child = mutableMapOf<String, Any?>()
                map[key] = child
                stack += (indent to child)
            } else {
                map[key] = parseScalar(value)
            }
        }

        for (rawLine in text.lines()) {
            if (rawLine.isBlank() || rawLine.trimStart().startsWith("#")) continue
            val indent = rawLine.length - rawLine.trimStart().length
            val trimmed = rawLine.trim()

            if (!inProxies) {
                if (trimmed == "proxies:") {
                    inProxies = true
                }
                continue
            }
            // End of the proxies section: a top-level key.
            if (indent == 0 && !trimmed.startsWith("-")) {
                break
            }
            if (trimmed.startsWith("-")) {
                val afterDash = trimmed.removePrefix("-").trim()
                itemIndent = indent
                current = mutableMapOf()
                proxies += current
                stack.clear()
                stack += (indent to current)
                if (afterDash.isNotEmpty()) {
                    val colon = afterDash.indexOf(':')
                    if (colon > 0) {
                        putAt(indent + 2, afterDash.substring(0, colon).trim(),
                            cleanValue(afterDash.substring(colon + 1)))
                    }
                }
                continue
            }
            if (current == null) continue
            val colon = trimmed.indexOf(':')
            if (colon <= 0) continue
            val key = trimmed.substring(0, colon).trim()
            val value = cleanValue(trimmed.substring(colon + 1))
            // Trim deeper stack entries before inserting.
            while (stack.size > 1 && stack.last().first >= indent) stack.removeAt(stack.lastIndex)
            @Suppress("UNUSED_VARIABLE") val unused = itemIndent
            putAt(indent, key, value)
        }
        return proxies.mapNotNull { configFromClashProxy(it) }
    }

    private fun parseScalar(raw: String): Any {
        val v = raw.trim()
        return when {
            v.startsWith("[") && v.endsWith("]") -> v.removeSurrounding("[", "]")
                .split(",").map { it.trim().trim('"', '\'') }.filter { it.isNotEmpty() }
            v.equals("true", true) -> true
            v.equals("false", true) -> false
            v.toIntOrNull() != null -> v.toInt()
            else -> v
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.child(key: String): Map<String, Any?>? =
        this[key] as? Map<String, Any?>

    private fun Map<String, Any?>.str(vararg keys: String): String? {
        for (k in keys) {
            val v = this[k] ?: continue
            val s = when (v) {
                is List<*> -> (v.firstOrNull() as? String)
                is Map<*, *> -> null
                else -> v.toString()
            }
            if (!s.isNullOrBlank()) return s
        }
        return null
    }

    private fun Map<String, Any?>.bool(vararg keys: String): Boolean {
        for (k in keys) {
            val v = this[k] ?: continue
            if (v is Boolean) return v
            if (v.toString().equals("true", true)) return true
        }
        return false
    }

    private fun Map<String, Any?>.int(vararg keys: String): Int? {
        for (k in keys) {
            val v = this[k] ?: continue
            if (v is Number) return v.toInt()
            v.toString().toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun configFromClashProxy(proxy: Map<String, Any?>): ServerConfig? {
        val type = proxy.str("type")?.lowercase() ?: return null
        val protocol = when (type) {
            "vless" -> ServerProtocol.VLESS
            "vmess" -> ServerProtocol.VMESS
            "trojan" -> ServerProtocol.TROJAN
            "ss", "shadowsocks" -> ServerProtocol.SHADOWSOCKS
            "hysteria2", "hy2", "hysteria" -> ServerProtocol.HYSTERIA2
            "tuic" -> ServerProtocol.TUIC
            "wireguard", "wg" -> ServerProtocol.WIREGUARD
            "socks5", "socks" -> ServerProtocol.SOCKS5
            "http", "https" -> ServerProtocol.HTTP
            else -> return null
        }
        val server = proxy.str("server") ?: return null
        val port = proxy.int("port") ?: return null
        val name = proxy.str("name") ?: "${server}:${port}"
        val network = TransportType.fromWireName(proxy.str("network"))
        val tlsEnabled = proxy.bool("tls") || protocol in listOf(
            ServerProtocol.TROJAN, ServerProtocol.HYSTERIA2, ServerProtocol.TUIC
        )
        val wsOpts = proxy.child("ws-opts")
        val grpcOpts = proxy.child("grpc-opts")
        val h2Opts = proxy.child("h2-opts")
        val httpOpts = proxy.child("http-opts")
        val realityOpts = proxy.child("reality-opts")
        val headers = wsOpts?.child("headers") ?: httpOpts?.child("headers")
        val wsHost = headers?.str("Host", "host")
        val wsPath = wsOpts?.str("path")

        val wgAddresses = mutableListOf<String>()
        listOfNotNull(proxy.str("ip"), proxy.str("ipv6")).forEach { wgAddresses += it }
        proxy["allowed-ips"]?.let { v ->
            if (v is List<*>) v.mapNotNull { it?.toString() }.forEach { wgAddresses += it }
        }

        return ServerConfig(
            name = name,
            protocol = protocol,
            server = server,
            port = port,
            uuid = proxy.str("uuid"),
            password = proxy.str("password"),
            username = proxy.str("username"),
            method = proxy.str("cipher"),
            alterId = proxy.int("alterId") ?: 0,
            flow = proxy.str("flow"),
            network = network,
            wsHost = wsHost ?: h2Opts?.let {
                (it["host"] as? List<*>)?.firstOrNull()?.toString()
            },
            wsPath = wsPath,
            grpcServiceName = grpcOpts?.str("grpc-service-name") ?: proxy.str("grpc-service-name"),
            httpHost = h2Opts?.let { (it["host"] as? List<*>)?.firstOrNull()?.toString() },
            httpPath = h2Opts?.str("path") ?: httpOpts?.str("path"),
            tlsEnabled = tlsEnabled,
            sni = proxy.str("sni", "servername") ?: wsOpts?.str("sni"),
            insecure = proxy.bool("skip-cert-verify", "insecure"),
            fingerprint = proxy.str("client-fingerprint") ?: realityOpts?.str("fingerprint"),
            realityPublicKey = realityOpts?.str("public-key"),
            realityShortId = realityOpts?.str("short-id"),
            congestionControl = proxy.str("congestion-controller") ?: proxy.str("congestion_control"),
            udpRelayMode = proxy.str("udp-relay-mode"),
            obfsPassword = proxy.str("obfs-password") ?: proxy.child("hysteria2-opts")?.str("obfs-password"),
            obfsType = proxy.str("obfs") ?: proxy.child("hysteria2-opts")?.str("obfs"),
            wgPrivateKey = proxy.str("private-key"),
            wgPeerPublicKey = proxy.str("public-key"),
            wgPreSharedKey = proxy.str("pre-shared-key"),
            wgLocalAddress = wgAddresses.firstOrNull { !it.contains(":") },
            wgLocalAddressV6 = wgAddresses.firstOrNull { it.contains(":") },
            wgMtu = proxy.int("mtu"),
        )
    }

    // ----------------------------------------------------------------- OpenVPN
    private fun looksLikeOpenVpn(text: String): Boolean {
        val lines = text.lineSequence().map { it.trim() }.toSet()
        return lines.contains("client") &&
            text.lineSequence().any { it.trim().startsWith("remote ") }
    }

    private fun parseOpenVpn(text: String, fallbackName: String): ServerConfig {
        var host = ""
        var port = 1194
        var name = fallbackName
        for (line in text.lineSequence()) {
            val t = line.trim()
            when {
                t.startsWith("remote ") -> {
                    val parts = t.removePrefix("remote ").split(Regex("\\s+"))
                    host = parts.getOrNull(0) ?: host
                    port = parts.getOrNull(1)?.toIntOrNull() ?: port
                }
                t.startsWith("#") && name == fallbackName -> {
                    // leading comment lines are nice labels, keep the first one
                }
            }
        }
        if (name.isBlank()) name = if (host.isNotBlank()) "${host}:${port}" else "OpenVPN"
        return ServerConfig(
            name = name,
            protocol = ServerProtocol.OPENVPN,
            server = host,
            port = port,
            rawLink = text.trim(),
        )
    }
}
