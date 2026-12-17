package com.mrcvpn.app.core.parser

import android.util.Base64
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.ServerProtocol
import com.mrcvpn.app.core.model.TransportType
import org.json.JSONObject
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Parses share links (`vless://…`, `vmess://…`, …) into [ServerConfig]s and
 * can rebuild a share link from a config (for copy / export).
 *
 * Everything here follows the de-facto URI schemes used by V2Ray/Xray/
 * sing-box subscription panels. No network access, no Android dependencies
 * beyond Base64 (a JVM-friendly shim is used in unit tests via Robolectric-
 * free `java.util.Base64` fallback — see [b64Decode]).
 */
object ShareLinkParser {

    val knownSchemes = listOf(
        "vless", "vmess", "trojan", "ss", "shadowsocks", "hysteria2", "hy2",
        "tuic", "wireguard", "wg", "socks", "socks5", "http", "https"
    )

    fun isShareLink(text: String): Boolean {
        val t = text.trim()
        return knownSchemes.any { t.startsWith("$it://", ignoreCase = true) }
    }

    /** Parses one share link. Returns null when the link is invalid/unsupported. */
    fun parseOne(rawLink: String): ServerConfig? {
        val link = rawLink.trim()
        val scheme = link.substringBefore("://", missingDelimiterValue = "")
            .lowercase()
        if (scheme.isEmpty()) return null
        return when (ServerProtocol.fromScheme(scheme)) {
            ServerProtocol.VLESS -> parseVless(link)
            ServerProtocol.VMESS -> parseVmess(link)
            ServerProtocol.TROJAN -> parseTrojan(link)
            ServerProtocol.SHADOWSOCKS -> parseShadowsocks(link)
            ServerProtocol.HYSTERIA2 -> parseHysteria2(link)
            ServerProtocol.TUIC -> parseTuic(link)
            ServerProtocol.WIREGUARD -> parseWireGuard(link)
            ServerProtocol.SOCKS5 -> parseSocks(link, tls = false)
            ServerProtocol.HTTP -> parseSocks(
                link,
                tls = link.startsWith("https://", ignoreCase = true),
                httpProxy = true
            )
            else -> null
        }
    }

    // ------------------------------------------------------------------ VLESS
    private fun parseVless(link: String): ServerConfig? {
        val (authority, query, fragment) = splitLink(link) ?: return null
        val (userInfo, hostPort) = splitAuthority(authority) ?: return null
        val host = parseHost(hostPort) ?: return null
        val port = parsePort(hostPort) ?: return null
        val security = query["security"]?.lowercase()
        val network = TransportType.fromWireName(query["type"])
        return ServerConfig(
            name = fragment?.takeIf { it.isNotBlank() } ?: "${host}:${port}",
            protocol = ServerProtocol.VLESS,
            server = host,
            port = port,
            uuid = urlDecode(userInfo),
            flow = query["flow"],
            network = network,
            wsHost = query["host"] ?: query["wsHost"],
            wsPath = query["path"] ?: query["wsPath"],
            grpcServiceName = query["serviceName"] ?: query["grpcServiceName"],
            httpHost = query["host"],
            httpPath = query["path"],
            splithttpMode = query["mode"],
            tlsEnabled = security == "tls" || security == "reality",
            sni = query["sni"] ?: query["serverName"],
            insecure = queryFlag(query, "insecure") || queryFlag(query, "allowInsecure"),
            alpn = query["alpn"],
            fingerprint = query["fp"] ?: query["fingerprint"],
            realityPublicKey = query["pbk"] ?: query["publicKey"],
            realityShortId = query["sid"] ?: query["shortId"],
            rawLink = link,
        )
    }

    // ------------------------------------------------------------------ VMess
    private fun parseVmess(link: String): ServerConfig? {
        val base64Part = link.removePrefixScheme().substringBefore("#")
        val jsonText = b64DecodeToString(base64Part) ?: return null
        val json = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val host = json.optString("add").takeIf { it.isNotBlank() } ?: return null
        val port = json.optIntCompat("port") ?: return null
        val network = TransportType.fromWireName(json.optString("net").ifBlank { null })
        val tls = json.optString("tls").equals("tls", ignoreCase = true)
        val name = json.optString("ps").takeIf { it.isNotBlank() } ?: "${host}:${port}"
        return ServerConfig(
            name = name,
            protocol = ServerProtocol.VMESS,
            server = host,
            port = port,
            uuid = json.optString("id").takeIf { it.isNotBlank() },
            security = json.optString("scy").ifBlank { "auto" },
            alterId = json.optIntCompat("aid") ?: 0,
            network = network,
            wsHost = json.optString("host").ifBlank { null },
            wsPath = json.optString("path").ifBlank { null },
            grpcServiceName = json.optString("serviceName").ifBlank { null },
            httpHost = json.optString("host").ifBlank { null },
            httpPath = json.optString("path").ifBlank { null },
            tlsEnabled = tls,
            sni = json.optString("sni").ifBlank { json.optString("host").ifBlank { null } },
            insecure = json.optBoolean("insecure", false) ||
                json.optString("allowInsecure") == "1",
            alpn = json.optString("alpn", "").ifBlank { null },
            fingerprint = json.optString("fp", "").ifBlank { null },
            rawLink = link,
        )
    }

    // ----------------------------------------------------------------- Trojan
    private fun parseTrojan(link: String): ServerConfig? {
        val (authority, query, fragment) = splitLink(link) ?: return null
        val (userInfo, hostPort) = splitAuthority(authority) ?: return null
        val host = parseHost(hostPort) ?: return null
        val port = parsePort(hostPort) ?: return null
        val network = TransportType.fromWireName(query["type"])
        val security = query["security"]?.lowercase()
        return ServerConfig(
            name = fragment?.takeIf { it.isNotBlank() } ?: "${host}:${port}",
            protocol = ServerProtocol.TROJAN,
            server = host,
            port = port,
            password = urlDecode(userInfo),
            network = network,
            wsHost = query["host"],
            wsPath = query["path"],
            grpcServiceName = query["serviceName"],
            httpHost = query["host"],
            httpPath = query["path"],
            splithttpMode = query["mode"],
            tlsEnabled = security != "none",
            sni = query["sni"] ?: query["serverName"],
            insecure = queryFlag(query, "insecure") ||
                queryFlag(query, "allowInsecure") ||
                queryFlag(query, "skip-cert-verify"),
            alpn = query["alpn"],
            fingerprint = query["fp"] ?: query["fingerprint"],
            rawLink = link,
        )
    }

    // ------------------------------------------------------------ Shadowsocks
    private fun parseShadowsocks(link: String): ServerConfig? {
        var rest = link.removePrefixScheme()
        val (withoutFragment, fragName) = splitFragment(rest)
        rest = withoutFragment
        val query = parseQuery(rest.substringAfter("?", "").takeIf { rest.contains("?") })
        val main = rest.substringBefore("?")
        val name = fragName

        val authority: String
        var method: String? = null
        var password: String? = null

        if (!main.contains("@")) {
            // Legacy fully-encoded form: ss://base64(method:pass@host:port)
            val decoded = b64DecodeToString(main) ?: return null
            val (user, hp) = splitAuthority(decoded) ?: return null
            val cred = urlDecode(user).split(":", limit = 2)
            if (cred.size != 2) return null
            method = cred[0]; password = cred[1]
            authority = hp
        } else {
            val (userInfo, hostPort) = splitAuthority(main) ?: return null
            val decodedUser = if (userInfo.contains(":") && !looksLikeBase64(userInfo)) {
                urlDecode(userInfo)
            } else {
                b64DecodeToString(userInfo)?.takeIf { it.contains(":") }
                    ?: urlDecode(userInfo)
            }
            val cred = decodedUser.split(":", limit = 2)
            if (cred.size != 2) return null
            method = cred[0]; password = cred[1]
            authority = hostPort
        }
        val host = parseHost(authority) ?: return null
        val port = parsePort(authority) ?: return null

        var plugin: String? = null
        var pluginOpts: String? = null
        query["plugin"]?.let { raw ->
            val p = urlDecode(raw)
            plugin = p.substringBefore(";").takeIf { it.isNotBlank() }
            pluginOpts = p.substringAfter(";", "").takeIf { it.isNotBlank() }
        }
        // SIP002 also encodes the plugin in userinfo-less "?plugin=" (handled
        // above). v2ray-plugin websocket options become ws host/path so the
        // sing-box transport builder can emit them natively when possible.
        var wsHost: String? = null
        var wsPath: String? = null
        var network = TransportType.TCP
        if (pluginOpts != null && plugin == "v2ray-plugin") {
            network = TransportType.WS
            for (opt in pluginOpts.split(";")) {
                when {
                    opt.startsWith("host=") -> wsHost = opt.removePrefix("host=")
                    opt.startsWith("path=") -> wsPath = urlDecode(opt.removePrefix("path="))
                }
            }
        }
        return ServerConfig(
            name = name?.takeIf { it.isNotBlank() } ?: "${host}:${port}",
            protocol = ServerProtocol.SHADOWSOCKS,
            server = host,
            port = port,
            password = password,
            method = method?.lowercase(),
            network = network,
            wsHost = wsHost,
            wsPath = wsPath,
            plugin = if (network == TransportType.TCP) plugin else null,
            pluginOpts = if (network == TransportType.TCP) pluginOpts else null,
            rawLink = link,
        )
    }

    // --------------------------------------------------------------- Hysteria2
    private fun parseHysteria2(link: String): ServerConfig? {
        val (authority, query, fragment) = splitLink(link) ?: return null
        val (userInfo, hostPort) = splitAuthority(authority) ?: return null
        val host = parseHost(hostPort) ?: return null
        val port = parsePort(hostPort) ?: return null
        return ServerConfig(
            name = fragment?.takeIf { it.isNotBlank() } ?: "${host}:${port}",
            protocol = ServerProtocol.HYSTERIA2,
            server = host,
            port = port,
            password = urlDecode(userInfo),
            tlsEnabled = true,
            sni = query["sni"] ?: query["serverName"],
            insecure = queryFlag(query, "insecure") || queryFlag(query, "allowInsecure"),
            alpn = query["alpn"],
            obfsType = query["obfs"],
            obfsPassword = query["obfs-password"] ?: query["obfsPassword"],
            upMbps = (query["upmbps"] ?: query["up"])?.toIntOrNull(),
            downMbps = (query["downmbps"] ?: query["down"])?.toIntOrNull(),
            rawLink = link,
        )
    }

    // ------------------------------------------------------------------- TUIC
    private fun parseTuic(link: String): ServerConfig? {
        val (authority, query, fragment) = splitLink(link) ?: return null
        val (userInfo, hostPort) = splitAuthority(authority) ?: return null
        val host = parseHost(hostPort) ?: return null
        val port = parsePort(hostPort) ?: return null
        val cred = urlDecode(userInfo).split(":", limit = 2)
        val uuid = cred.getOrNull(0)
        val password = cred.getOrNull(1)
        return ServerConfig(
            name = fragment?.takeIf { it.isNotBlank() } ?: "${host}:${port}",
            protocol = ServerProtocol.TUIC,
            server = host,
            port = port,
            uuid = uuid,
            password = password,
            congestionControl = query["congestion_control"] ?: query["congestionControl"],
            udpRelayMode = query["udp_relay_mode"] ?: query["udpRelayMode"],
            tlsEnabled = true,
            sni = query["sni"],
            insecure = queryFlag(query, "insecure") || queryFlag(query, "allowInsecure"),
            alpn = query["alpn"],
            rawLink = link,
        )
    }

    // -------------------------------------------------------------- WireGuard
    private fun parseWireGuard(link: String): ServerConfig? {
        val (authority, query, fragment) = splitLink(link) ?: return null
        val (userInfo, hostPort) = splitAuthority(authority) ?: return null
        val host = parseHost(hostPort) ?: return null
        val port = parsePort(hostPort) ?: 51820
        val address = query["address"] ?: query["ip"] ?: ""
        val addresses = address.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val v4 = addresses.firstOrNull { !it.contains(":") }
        val v6 = addresses.firstOrNull { it.contains(":") }
        return ServerConfig(
            name = fragment?.takeIf { it.isNotBlank() } ?: "${host}:${port}",
            protocol = ServerProtocol.WIREGUARD,
            server = host,
            port = port,
            wgPrivateKey = urlDecode(userInfo).takeIf { it.isNotBlank() },
            wgPeerPublicKey = query["publickey"] ?: query["publicKey"] ?: query["public-key"],
            wgPreSharedKey = query["presharedkey"] ?: query["presharedKey"],
            wgLocalAddress = v4,
            wgLocalAddressV6 = v6,
            wgMtu = query["mtu"]?.toIntOrNull(),
            wgReserved = query["reserved"],
            rawLink = link,
        )
    }

    /** Parses a wg-quick style [Interface]/[Peer] document. */
    fun parseWireGuardIni(text: String, fallbackName: String): ServerConfig? {
        var section = ""
        val iface = mutableMapOf<String, String>()
        val peer = mutableMapOf<String, String>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.trim('[', ']').lowercase()
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim().lowercase()
            val value = line.substring(eq + 1).trim()
            when (section) {
                "interface" -> iface[key] = value
                "peer" -> peer[key] = value
            }
        }
        val endpoint = peer["endpoint"] ?: return null
        val host = parseHost(endpoint) ?: return null
        val port = parsePort(endpoint) ?: 51820
        val addresses = (iface["address"] ?: "").split(",").map { it.trim() }
            .filter { it.isNotEmpty() }
        return ServerConfig(
            name = fallbackName.ifBlank { "${host}:${port}" },
            protocol = ServerProtocol.WIREGUARD,
            server = host,
            port = port,
            wgPrivateKey = iface["privatekey"],
            wgPeerPublicKey = peer["publickey"],
            wgPreSharedKey = peer["presharedkey"],
            wgLocalAddress = addresses.firstOrNull { !it.contains(":") },
            wgLocalAddressV6 = addresses.firstOrNull { it.contains(":") },
            wgMtu = iface["mtu"]?.toIntOrNull(),
            wgReserved = peer["reserved"],
        )
    }

    // ------------------------------------------------------------------- SOCKS
    private fun parseSocks(link: String, tls: Boolean, httpProxy: Boolean = false): ServerConfig? {
        val (authority, query, fragment) = splitLink(link) ?: return null
        val (userInfo, hostPort) = splitAuthority(authority) ?: return null
        val host = parseHost(hostPort) ?: return null
        val port = parsePort(hostPort) ?: return null
        val cred = if (userInfo.isNullOrEmpty()) listOf<String>()
        else urlDecode(userInfo).split(":", limit = 2)
        return ServerConfig(
            name = fragment?.takeIf { it.isNotBlank() } ?: "${host}:${port}",
            protocol = if (httpProxy) ServerProtocol.HTTP else ServerProtocol.SOCKS5,
            server = host,
            port = port,
            username = cred.getOrNull(0)?.takeIf { it.isNotBlank() },
            password = cred.getOrNull(1),
            tlsEnabled = tls,
            sni = query["sni"],
            rawLink = link,
        )
    }

    // ------------------------------------------------------------- Rebuilding
    /** Rebuilds a share link from a config (used when no original link exists). */
    fun toShareLink(config: ServerConfig): String? {
        val host = wrapHost(config.server)
        val name = if (config.name.isBlank()) "" else "#" + urlEncode(config.name)
        fun q(params: List<Pair<String, String?>>): String {
            val encoded = params.filter { !it.second.isNullOrBlank() }
                .joinToString("&") { "${it.first}=${urlEncode(it.second!!)}" }
            return if (encoded.isEmpty()) "" else "?$encoded"
        }
        return when (config.protocol) {
            ServerProtocol.VLESS -> {
                val security = when {
                    config.realityPublicKey != null -> "reality"
                    config.tlsEnabled -> "tls"
                    else -> "none"
                }
                "vless://${urlEncode(config.uuid.orEmpty())}@$host:${config.port}" + q(
                    listOf(
                        "encryption" to "none", "security" to security,
                        "type" to config.network.wireName,
                        "host" to (config.wsHost ?: config.httpHost),
                        "path" to (config.wsPath ?: config.httpPath),
                        "serviceName" to config.grpcServiceName,
                        "mode" to config.splithttpMode,
                        "flow" to config.flow, "sni" to config.sni,
                        "alpn" to config.alpn, "fp" to config.fingerprint,
                        "pbk" to config.realityPublicKey, "sid" to config.realityShortId,
                        "insecure" to if (config.insecure) "1" else null,
                    )
                ) + name
            }
            ServerProtocol.VMESS -> {
                val json = JSONObject()
                    .put("v", "2").put("ps", config.name).put("add", config.server)
                    .put("port", config.port).put("id", config.uuid.orEmpty())
                    .put("aid", config.alterId)
                    .put("scy", config.security ?: "auto")
                    .put("net", config.network.wireName)
                    .put("host", config.wsHost ?: config.httpHost ?: "")
                    .put("path", config.wsPath ?: config.httpPath ?: "")
                    .put("tls", if (config.tlsEnabled) "tls" else "")
                    .put("sni", config.sni ?: "")
                    .put("alpn", config.alpn ?: "")
                    .put("fp", config.fingerprint ?: "")
                "vmess://" + b64Encode(json.toString())
            }
            ServerProtocol.TROJAN -> {
                val security = if (config.tlsEnabled) "tls" else "none"
                "trojan://${urlEncode(config.password.orEmpty())}@$host:${config.port}" + q(
                    listOf(
                        "security" to security, "type" to config.network.wireName,
                        "host" to (config.wsHost ?: config.httpHost),
                        "path" to (config.wsPath ?: config.httpPath),
                        "serviceName" to config.grpcServiceName,
                        "sni" to config.sni, "alpn" to config.alpn,
                        "fp" to config.fingerprint,
                        "allowInsecure" to if (config.insecure) "1" else null,
                    )
                ) + name
            }
            ServerProtocol.SHADOWSOCKS -> {
                val cred = b64EncodeUrlSafe("${config.method ?: "aes-256-gcm"}:${config.password.orEmpty()}")
                val pluginRaw = listOfNotNull(
                    config.plugin,
                    config.pluginOpts?.takeIf { it.isNotBlank() }
                ).joinToString(";")
                "ss://$cred@$host:${config.port}" +
                    q(listOf("plugin" to pluginRaw.ifBlank { null })) + name
            }
            ServerProtocol.HYSTERIA2 -> {
                "hysteria2://${urlEncode(config.password.orEmpty())}@$host:${config.port}" + q(
                    listOf(
                        "sni" to config.sni, "alpn" to config.alpn,
                        "obfs" to config.obfsType, "obfs-password" to config.obfsPassword,
                        "upmbps" to config.upMbps?.toString(),
                        "downmbps" to config.downMbps?.toString(),
                        "insecure" to if (config.insecure) "1" else null,
                    )
                ) + name
            }
            ServerProtocol.TUIC -> {
                "tuic://${urlEncode(config.uuid.orEmpty())}:${urlEncode(config.password.orEmpty())}@$host:${config.port}" + q(
                    listOf(
                        "sni" to config.sni, "alpn" to config.alpn,
                        "congestion_control" to config.congestionControl,
                        "udp_relay_mode" to config.udpRelayMode,
                        "insecure" to if (config.insecure) "1" else null,
                    )
                ) + name
            }
            ServerProtocol.WIREGUARD -> {
                val address = listOfNotNull(config.wgLocalAddress, config.wgLocalAddressV6)
                    .joinToString(",")
                "wireguard://${urlEncode(config.wgPrivateKey.orEmpty())}@$host:${config.port}" + q(
                    listOf(
                        "address" to address.ifBlank { null },
                        "publickey" to config.wgPeerPublicKey,
                        "presharedkey" to config.wgPreSharedKey,
                        "mtu" to config.wgMtu?.toString(),
                        "reserved" to config.wgReserved,
                    )
                ) + name
            }
            ServerProtocol.SOCKS5, ServerProtocol.HTTP -> {
                val scheme = when (config.protocol) {
                    ServerProtocol.HTTP -> if (config.tlsEnabled) "https" else "http"
                    else -> "socks5"
                }
                val cred = if (!config.username.isNullOrBlank()) {
                    "${urlEncode(config.username)}:${urlEncode(config.password.orEmpty())}@"
                } else {
                    ""
                }
                "$scheme://$cred$host:${config.port}$name"
            }
            else -> null
        }
    }

    // -------------------------------------------------------------- internals
    private fun String.removePrefixScheme(): String = substringAfter("://")

    /** Splits link into (authority, query, name). */
    private fun splitLink(link: String): Triple<String, Map<String, String>, String?>? {
        val rest = link.removePrefixScheme()
        val (main, fragment) = splitFragment(rest)
        val noQuery = main.first.substringBefore("?")
        val query = parseQuery(main.first.substringAfter("?", "").takeIf { main.first.contains("?") })
        return Triple(noQuery, query, fragment.second?.let { urlDecode(it) })
    }

    private fun splitFragment(rest: String): Pair<String, String?> {
        val idx = rest.indexOf('#')
        return if (idx >= 0) {
            rest.substring(0, idx) to rest.substring(idx + 1)
        } else {
            rest to null
        }
    }

    private fun parseQuery(queryString: String?): Map<String, String> {
        if (queryString.isNullOrBlank()) return emptyMap()
        val result = mutableMapOf<String, String>()
        for (pair in queryString.split("&")) {
            if (pair.isBlank()) continue
            val eq = pair.indexOf('=')
            if (eq > 0) {
                result[pair.substring(0, eq)] = urlDecode(pair.substring(eq + 1))
            } else {
                result[pair] = ""
            }
        }
        return result
    }

    /** Splits `userInfo@host:port` at the LAST '@' (passwords may contain encoded @). */
    private fun splitAuthority(authority: String): Pair<String?, String>? {
        val at = authority.lastIndexOf('@')
        return if (at >= 0) {
            authority.substring(0, at) to authority.substring(at + 1)
        } else {
            null to authority
        }
    }

    private fun parseHost(hostPort: String): String? {
        val hp = hostPort.substringBefore("?").substringBefore("/")
        if (hp.startsWith("[")) {
            val end = hp.indexOf(']')
            if (end <= 0) return null
            return hp.substring(1, end)
        }
        return hp.substringBefore(":").takeIf { it.isNotBlank() }
    }

    private fun parsePort(hostPort: String): Int? {
        val hp = hostPort.substringBefore("?").substringBefore("/")
        val portPart = if (hp.startsWith("[")) {
            hp.substringAfter("]:", "").takeIf { hp.contains("]:") }
        } else {
            hp.substringAfter(":", "").takeIf { hp.contains(":") }
        }
        return portPart?.toIntOrNull()?.takeIf { it in 1..65535 }
    }

    private fun queryFlag(query: Map<String, String>, key: String): Boolean {
        val v = query[key]?.lowercase() ?: return false
        return v == "1" || v == "true" || v == "yes"
    }

    private fun JSONObject.optIntCompat(key: String): Int? {
        if (!has(key)) return null
        return optString(key).toIntOrNull() ?: optInt(key, -1).takeIf { it >= 0 }
    }

    private fun looksLikeBase64(value: String): Boolean =
        value.all { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' || it == '-' || it == '_' }

    fun urlDecode(value: String): String = runCatching {
        URLDecoder.decode(value, StandardCharsets.UTF_8.name())
    }.getOrDefault(value)

    fun urlEncode(value: String): String = try {
        java.net.URLEncoder.encode(value, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
    } catch (e: Exception) {
        value
    }

    private fun wrapHost(host: String): String =
        if (host.contains(":")) "[$host]" else host

    // Base64 with a JVM fallback so the parser stays unit-testable off-device.
    fun b64DecodeToString(value: String): String? {
        val bytes = b64Decode(value) ?: return null
        return String(bytes, StandardCharsets.UTF_8)
    }

    fun b64Decode(value: String): ByteArray? {
        val cleaned = value.trim().replace(Regex("\\s"), "")
        val padded = cleaned + "=".repeat((4 - cleaned.length % 4) % 4)
        return try {
            Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP)
        } catch (e: Exception) {
            try {
                java.util.Base64.getUrlDecoder().decode(padded)
            } catch (e2: Exception) {
                try {
                    java.util.Base64.getDecoder().decode(padded)
                } catch (e3: Exception) {
                    null
                }
            }
        }
    }

    fun b64Encode(value: String): String {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        return try {
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (e: Exception) {
            java.util.Base64.getEncoder().encodeToString(bytes)
        }
    }

    fun b64EncodeUrlSafe(value: String): String {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        val encoded = try {
            Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP)
        } catch (e: Exception) {
            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
        return encoded.trimEnd('=')
    }
}
