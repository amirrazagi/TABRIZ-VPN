package com.mrcvpn.app.core.singbox

import com.mrcvpn.app.core.model.AppSettings
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.ServerProtocol
import com.mrcvpn.app.core.model.TransportType
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds a complete sing-box JSON configuration from the stored server list
 * and the user settings.
 *
 * Layout:
 *  - one outbound per connectable server (+ WireGuard endpoints)
 *  - a `proxy` selector group whose default is the selected server
 *    (server switching while connected uses libbox `selectOutbound`)
 *  - `direct` / `block` outbounds
 *  - a TUN inbound with the app's split-tunneling lists, MTU and IPv6 choice
 *  - DNS that resolves through the proxy (remote) with a local fallback, so
 *    DNS does not leak; private ranges go direct
 *  - Clash API enabled with an empty controller: the libbox command server
 *    requires the traffic manager object to exist even though no HTTP
 *    listener is exposed.
 *
 * The generated JSON is validated by the service with `Libbox.checkConfig`
 * before it is handed to the core.
 */
object SingBoxConfigBuilder {

    const val SELECTOR_TAG = "proxy"
    const val DIRECT_TAG = "direct"
    const val BLOCK_TAG = "block"
    const val TUN_TAG = "tun-in"

    /**
     * Deterministic sing-box tag for a server. Tags appear in core logs, so
     * they must never contain credentials or raw addresses beyond the name
     * the user already sees in the app.
     */
    fun tagFor(config: ServerConfig): String {
        val safeName = config.name
            .trim()
            .replace(Regex("[^A-Za-z0-9 _-]"), "")
            .replace(Regex("\\s+"), "-")
            .take(40)
            .trim('-', '_')
        return if (safeName.isEmpty()) "srv-${config.id}" else "srv-${config.id}-$safeName"
    }

    class BuildException(message: String) : Exception(message)

    fun build(
        allConfigs: List<ServerConfig>,
        selected: ServerConfig,
        settings: AppSettings,
        ownPackageName: String,
    ): String {
        if (!selected.isConnectable) {
            throw BuildException(
                if (!selected.protocol.isConnectableByCore) {
                    "Protocol ${selected.protocol.displayName} is not supported by the bundled core."
                } else if (!selected.network.supportedByCore) {
                    "Transport ${selected.network.wireName} is not supported by the bundled core."
                } else {
                    "Incomplete server configuration: ${selected.name}"
                }
            )
        }
        val connectable = allConfigs.filter { it.isConnectable }.distinctBy { it.dedupKey }
        require(connectable.any { it.id == selected.id || it.dedupKey == selected.dedupKey }) {
            "Selected server is not in the configuration list."
        }

        val tags = LinkedHashMap<Long, String>()
        val outbounds = JSONArray()
        val usedTags = mutableSetOf<String>()
        for (config in connectable) {
            var tag = tagFor(config)
            var suffix = 2
            while (tag in usedTags) {
                tag = "${tagFor(config)}-$suffix"
                suffix++
            }
            usedTags += tag
            tags[config.id] = tag
            outbounds.put(outboundFor(config, tag))
        }
        val selectedTag = tags[selected.id]
            ?: connectable.firstOrNull { it.dedupKey == selected.dedupKey }
                ?.let { tags[it.id] }
            ?: outbounds.optJSONObject(0)?.optString("tag")
            ?: throw BuildException("No connectable server available.")

        outbounds.put(JSONObject().put("type", "direct").put("tag", DIRECT_TAG))
        outbounds.put(JSONObject().put("type", "block").put("tag", BLOCK_TAG))
        val selectorMembers = JSONArray()
        connectable.forEach { selectorMembers.put(tags[it.id]) }
        outbounds.put(
            JSONObject()
                .put("type", "selector")
                .put("tag", SELECTOR_TAG)
                .put("outbounds", selectorMembers)
                .put("default", selectedTag)
                .put("interrupt_exist_connections", true)
        )

        val root = JSONObject()
            .put("log", JSONObject().put("level", settings.logLevel).put("timestamp", true))
            .put("dns", dnsSection(settings))
            .put("inbounds", JSONArray().put(tunInbound(settings, ownPackageName)))
            .put("outbounds", outbounds)
            .put(
                "route",
                JSONObject()
                    .put(
                        "rules", JSONArray()
                            .put(JSONObject().put("protocol", "dns").put("action", "hijack-dns"))
                            .put(JSONObject().put("ip_is_private", true).put("outbound", DIRECT_TAG))
                    )
                    .put("final", SELECTOR_TAG)
                    .put("auto_detect_interface", true)
            )
            .put(
                "experimental",
                JSONObject()
                    .put("clash_api", JSONObject().put("external_controller", ""))
                    .put(
                        "cache_file",
                        JSONObject().put("enabled", true).put("path", "cache.db")
                    )
            )
        return root.toString(2)
    }

    // --------------------------------------------------------------------- DNS
    private fun dnsSection(settings: AppSettings): JSONObject {
        val remoteAddress = settings.dnsServerAddress
        val servers = JSONArray()
        if (remoteAddress != null) {
            servers.put(
                JSONObject()
                    .put("tag", "remote")
                    .put("address", remoteAddress)
                    .put("detour", SELECTOR_TAG)
            )
        }
        servers.put(
            JSONObject()
                .put("tag", "local")
                .put("address", "local")
                .put("detour", DIRECT_TAG)
        )
        val rules = JSONArray()
            .put(JSONObject().put("outbound", "any").put("server", "local"))
        val dns = JSONObject()
            .put("servers", servers)
            .put("rules", rules)
            .put("final", if (remoteAddress != null) "remote" else "local")
            .put("strategy", settings.dnsStrategy)
            .put("independent_cache", true)
        return dns
    }

    // --------------------------------------------------------------------- TUN
    private fun tunInbound(settings: AppSettings, ownPackageName: String): JSONObject {
        val addresses = JSONArray().put("172.19.0.1/30")
        if (settings.enableIpv6) {
            addresses.put("fdfe:dcba:9876::1/126")
        }
        val tun = JSONObject()
            .put("type", "tun")
            .put("tag", TUN_TAG)
            .put("interface_name", "")
            .put("address", addresses)
            .put("auto_route", true)
            .put("strict_route", settings.killSwitch)
            .put("mtu", settings.mtu.coerceIn(576, 9000))
            .put("stack", "system")

        if (!settings.killSwitch) {
            when (settings.splitMode) {
                "include" -> if (settings.splitPackages.isNotEmpty()) {
                    tun.put(
                        "include_package",
                        JSONArray(settings.splitPackages.toList())
                    )
                }
                "exclude" -> if (settings.splitPackages.isNotEmpty()) {
                    tun.put(
                        "exclude_package",
                        JSONArray(settings.splitPackages.toList())
                    )
                }
            }
        }
        return tun
    }

    // --------------------------------------------------------------- Outbounds
    private fun outboundFor(config: ServerConfig, tag: String): JSONObject {
        if (config.protocol == ServerProtocol.WIREGUARD) {
            return wireGuardEndpoint(config, tag)
        }
        val type = config.protocol.singBoxType
            ?: throw BuildException("Unsupported protocol: ${config.protocol}")
        val ob = JSONObject()
            .put("type", type)
            .put("tag", tag)
            .put("server", config.server)
            .put("server_port", config.port)
            .put("domain_resolver", JSONObject().put("server", "local"))

        when (config.protocol) {
            ServerProtocol.VLESS -> {
                ob.put("uuid", config.uuid.orEmpty())
                config.flow?.takeIf { it.isNotBlank() }?.let { ob.put("flow", it) }
            }
            ServerProtocol.VMESS -> {
                ob.put("uuid", config.uuid.orEmpty())
                ob.put("security", config.security?.takeIf { it.isNotBlank() } ?: "auto")
                ob.put("alter_id", config.alterId)
            }
            ServerProtocol.TROJAN -> {
                ob.put("password", config.password.orEmpty())
            }
            ServerProtocol.SHADOWSOCKS -> {
                ob.put("method", config.method?.takeIf { it.isNotBlank() } ?: "aes-256-gcm")
                ob.put("password", config.password.orEmpty())
                config.plugin?.takeIf { it.isNotBlank() }?.let { ob.put("plugin", it) }
                config.pluginOpts?.takeIf { it.isNotBlank() }?.let { ob.put("plugin_opts", it) }
            }
            ServerProtocol.HYSTERIA2 -> {
                ob.put("password", config.password.orEmpty())
                if (!config.obfsType.isNullOrBlank() && !config.obfsPassword.isNullOrBlank()) {
                    ob.put(
                        "obfs",
                        JSONObject().put("type", config.obfsType).put("password", config.obfsPassword)
                    )
                }
                config.upMbps?.let { ob.put("up_mbps", it) }
                config.downMbps?.let { ob.put("down_mbps", it) }
            }
            ServerProtocol.TUIC -> {
                ob.put("uuid", config.uuid.orEmpty())
                ob.put("password", config.password.orEmpty())
                ob.put(
                    "congestion_control",
                    config.congestionControl?.takeIf { it.isNotBlank() } ?: "bbr"
                )
                ob.put(
                    "udp_relay_mode",
                    config.udpRelayMode?.takeIf { it.isNotBlank() } ?: "native"
                )
            }
            ServerProtocol.SOCKS5 -> {
                ob.put("version", "5")
                if (!config.username.isNullOrBlank()) ob.put("username", config.username)
                if (!config.password.isNullOrBlank()) ob.put("password", config.password)
            }
            ServerProtocol.HTTP -> {
                if (!config.username.isNullOrBlank()) ob.put("username", config.username)
                if (!config.password.isNullOrBlank()) ob.put("password", config.password)
            }
            else -> Unit
        }

        tlsObject(config)?.let { ob.put("tls", it) }
        transportObject(config)?.let { ob.put("transport", it) }
        return ob
    }

    private fun wireGuardEndpoint(config: ServerConfig, tag: String): JSONObject {
        val peers = JSONArray().put(
            JSONObject()
                .put("server", config.server)
                .put("server_port", config.port)
                .put("public_key", config.wgPeerPublicKey.orEmpty())
                .put("allowed_ips", JSONArray().put("0.0.0.0/0").put("::/0"))
                .put("domain_resolver", JSONObject().put("server", "local"))
                .apply {
                    config.wgPreSharedKey?.takeIf { it.isNotBlank() }
                        ?.let { put("pre_shared_key", it) }
                    config.wgReserved?.takeIf { it.isNotBlank() }?.let { raw ->
                        put(
                            "reserved",
                            JSONArray(raw.split(",").mapNotNull { it.trim().toIntOrNull() })
                        )
                    }
                }
        )
        val addresses = JSONArray()
        addresses.put(config.wgLocalAddress?.takeIf { it.isNotBlank() } ?: "172.16.0.2/32")
        config.wgLocalAddressV6?.takeIf { it.isNotBlank() }?.let { addresses.put(it) }
        return JSONObject()
            .put("type", "wireguard")
            .put("tag", tag)
            .put("private_key", config.wgPrivateKey.orEmpty())
            .put("peers", peers)
            .put("address", addresses)
            .put("mtu", config.wgMtu ?: 1280)
            .put("system_interface", false)
    }

    private fun tlsObject(config: ServerConfig): JSONObject? {
        val needsTls = config.tlsEnabled || config.protocol in listOf(
            ServerProtocol.TROJAN, ServerProtocol.HYSTERIA2, ServerProtocol.TUIC
        )
        val isReality = !config.realityPublicKey.isNullOrBlank()
        if (!needsTls && !isReality) return null
        val tls = JSONObject().put("enabled", true)
        val serverName = config.sni?.takeIf { it.isNotBlank() } ?: config.server
        // IP-literal servers do not need SNI, but sing-box accepts it; keep
        // the explicit name when the user/panel provided one.
        if (!config.sni.isNullOrBlank()) {
            tls.put("server_name", serverName)
        }
        if (config.insecure) tls.put("insecure", true)
        config.alpn?.takeIf { it.isNotBlank() }?.let { raw ->
            tls.put("alpn", JSONArray(raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }))
        }
        if (!config.fingerprint.isNullOrBlank() || isReality) {
            val utls = JSONObject().put("enabled", true)
            utls.put(
                "fingerprint",
                config.fingerprint?.takeIf { it.isNotBlank() } ?: "chrome"
            )
            tls.put("utls", utls)
        }
        if (isReality) {
            val reality = JSONObject().put("enabled", true)
                .put("public_key", config.realityPublicKey)
            if (!config.realityShortId.isNullOrBlank()) {
                reality.put("short_id", config.realityShortId)
            }
            tls.put("reality", reality)
        }
        return tls
    }

    private fun transportObject(config: ServerConfig): JSONObject? {
        return when (config.network) {
            TransportType.TCP -> null
            TransportType.WS -> JSONObject()
                .put("type", "ws")
                .put("path", config.wsPath?.takeIf { it.isNotBlank() } ?: "/")
                .apply {
                    val host = config.wsHost?.takeIf { it.isNotBlank() }
                    if (host != null) {
                        put("headers", JSONObject().put("Host", host))
                    }
                }
            TransportType.GRPC -> JSONObject()
                .put("type", "grpc")
                .put(
                    "service_name",
                    config.grpcServiceName?.takeIf { it.isNotBlank() } ?: "grpc"
                )
            TransportType.HTTP -> JSONObject()
                .put("type", "http")
                .put("path", config.httpPath?.takeIf { it.isNotBlank() } ?: "/")
                .apply {
                    val host = config.httpHost?.takeIf { it.isNotBlank() }
                    if (host != null) put("host", JSONArray().put(host))
                }
            TransportType.HTTPUPGRADE -> JSONObject()
                .put("type", "httpupgrade")
                .put("path", config.wsPath?.takeIf { it.isNotBlank() } ?: "/")
                .apply {
                    val host = config.wsHost?.takeIf { it.isNotBlank() }
                    if (host != null) put("host", host)
                }
            TransportType.SPLITHTTP -> JSONObject()
                .put("type", "splithttp")
                .put("path", config.wsPath?.takeIf { it.isNotBlank() } ?: "/")
                .apply {
                    val host = config.wsHost?.takeIf { it.isNotBlank() }
                    if (host != null) put("host", host)
                    config.splithttpMode?.takeIf { it.isNotBlank() }?.let { put("mode", it) }
                }
            TransportType.QUIC -> JSONObject().put("type", "quic")
            TransportType.KCP -> throw BuildException(
                "KCP transport is not supported by the bundled sing-box core."
            )
        }
    }
}
