package com.mrcvpn.app.core.model

/** Wire protocols sing-box can act as a client for (plus OpenVPN, stored only). */
enum class ServerProtocol(val displayName: String, val singBoxType: String?) {
    VLESS("VLESS", "vless"),
    VMESS("VMess", "vmess"),
    TROJAN("Trojan", "trojan"),
    SHADOWSOCKS("Shadowsocks", "shadowsocks"),
    HYSTERIA2("Hysteria2", "hysteria2"),
    TUIC("TUIC", "tuic"),
    WIREGUARD("WireGuard", "wireguard"),
    SOCKS5("SOCKS5", "socks"),
    HTTP("HTTP(S)", "http"),
    OPENVPN("OpenVPN", null),
    UNKNOWN("Unknown", null);

    val isConnectableByCore: Boolean get() = singBoxType != null

    companion object {
        fun fromSingBoxType(type: String?): ServerProtocol = entries.firstOrNull {
            it.singBoxType.equals(type, ignoreCase = true)
        } ?: UNKNOWN

        fun fromScheme(scheme: String): ServerProtocol = when (scheme.lowercase()) {
            "vless" -> VLESS
            "vmess" -> VMESS
            "trojan" -> TROJAN
            "ss", "shadowsocks" -> SHADOWSOCKS
            "hysteria2", "hy2" -> HYSTERIA2
            "tuic" -> TUIC
            "wireguard", "wg" -> WIREGUARD
            "socks", "socks5", "socks4", "socks4a" -> SOCKS5
            "http", "https" -> HTTP
            else -> UNKNOWN
        }
    }
}

/** Transport layer over a TCP-ish protocol. [wireName] is the sing-box name. */
enum class TransportType(val wireName: String) {
    TCP("tcp"), WS("ws"), GRPC("grpc"), HTTP("http"), HTTPUPGRADE("httpupgrade"),
    SPLITHTTP("splithttp"), QUIC("quic"), KCP("kcp");

    /** sing-box has no KCP transport; such configs are reported, not hidden. */
    val supportedByCore: Boolean get() = this != KCP

    companion object {
        fun fromWireName(name: String?): TransportType = when (name?.lowercase()) {
            "ws", "websocket" -> WS
            "grpc" -> GRPC
            "h2", "http" -> HTTP
            "httpupgrade" -> HTTPUPGRADE
            "splithttp", "xhttp" -> SPLITHTTP
            "quic" -> QUIC
            "kcp" -> KCP
            else -> TCP
        }
    }
}

/**
 * One proxy server configuration. Sensitive fields (credentials / keys) live
 * in this object in memory; at rest they are AES-GCM encrypted (see the
 * repository layer) and never written to logs.
 */
data class ServerConfig(
    val id: Long = 0,
    val subscriptionId: Long? = null,
    val name: String,
    val protocol: ServerProtocol,
    val server: String,
    val port: Int,
    // credentials
    val uuid: String? = null,
    val password: String? = null,
    val username: String? = null,
    val method: String? = null, // shadowsocks cipher
    val security: String? = null, // vmess security (auto/aes-128-gcm/...)
    val alterId: Int = 0,
    val flow: String? = null, // vless flow (xtls-rprx-vision...)
    // transport
    val network: TransportType = TransportType.TCP,
    val wsHost: String? = null,
    val wsPath: String? = null,
    val grpcServiceName: String? = null,
    val httpHost: String? = null,
    val httpPath: String? = null,
    val splithttpMode: String? = null,
    // tls / reality
    val tlsEnabled: Boolean = false,
    val sni: String? = null,
    val insecure: Boolean = false,
    val alpn: String? = null,
    val fingerprint: String? = null,
    val realityPublicKey: String? = null,
    val realityShortId: String? = null,
    // shadowsocks plugin (v2ray-plugin / obfs-local ...)
    val plugin: String? = null,
    val pluginOpts: String? = null,
    // hysteria2
    val obfsType: String? = null,
    val obfsPassword: String? = null,
    val upMbps: Int? = null,
    val downMbps: Int? = null,
    // tuic
    val congestionControl: String? = null,
    val udpRelayMode: String? = null,
    // wireguard
    val wgPrivateKey: String? = null,
    val wgPeerPublicKey: String? = null,
    val wgPreSharedKey: String? = null,
    val wgLocalAddress: String? = null,
    val wgLocalAddressV6: String? = null,
    val wgReserved: String? = null,
    val wgMtu: Int? = null,
    // metadata
    val countryCode: String? = null,
    val pingMs: Int? = null,
    val lastPingAt: Long = 0,
    val isFavorite: Boolean = false,
    val lastUsedAt: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val rawLink: String? = null,
) {
    val isConnectable: Boolean
        get() = protocol.isConnectableByCore &&
            network.supportedByCore &&
            server.isNotBlank() && port in 1..65535

    /** Stable identity used to de-duplicate configs across subscription updates. */
    val dedupKey: String
        get() {
            val credential = when (protocol) {
                ServerProtocol.WIREGUARD -> wgPrivateKey.orEmpty()
                ServerProtocol.SHADOWSOCKS -> "${method.orEmpty()}:${password.orEmpty()}"
                ServerProtocol.SOCKS5, ServerProtocol.HTTP ->
                    "${username.orEmpty()}:${password.orEmpty()}"
                ServerProtocol.TUIC -> "${uuid.orEmpty()}:${password.orEmpty()}"
                ServerProtocol.HYSTERIA2, ServerProtocol.TROJAN -> password.orEmpty()
                else -> uuid.orEmpty()
            }
            return "${protocol.wire.name}|${server.lowercase()}|$port|" +
                credential.hashCode().toString() + "|" + network.wireName
        }
}

enum class SubscriptionSource { URL, FILE, MANUAL }

/** A subscription (remote list of configs) as shown in the UI. */
data class Subscription(
    val id: Long = 0,
    val name: String,
    val url: String,
    val source: SubscriptionSource = SubscriptionSource.URL,
    val lastUpdatedAt: Long = 0,
    val uploadBytes: Long? = null,
    val downloadBytes: Long? = null,
    val totalBytes: Long? = null,
    val expireAt: Long? = null,
    val configCount: Int = 0,
    val autoUpdate: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val usedBytes: Long? get() = if (uploadBytes != null && downloadBytes != null) {
        uploadBytes + downloadBytes
    } else {
        downloadBytes ?: uploadBytes
    }

    /** Host part of the URL for display without exposing the token path. */
    val displayHost: String
        get() = runCatching {
            java.net.URI(url).host ?: url.take(40)
        }.getOrDefault(url.take(40))
}

/** Parsed result of fetching/parsing a subscription body. */
data class ParsedSubscription(
    val configs: List<ServerConfig>,
    val userInfo: SubUserInfo? = null,
)

data class SubUserInfo(
    val upload: Long? = null,
    val download: Long? = null,
    val total: Long? = null,
    val expire: Long? = null, // epoch seconds
)

/** Every user-facing setting. Persisted with DataStore. */
data class AppSettings(
    val languageTag: String = "", // "" = follow device (fa if device is fa, else en)
    val themeMode: String = "dark", // system | dark | light
    val dnsPreset: String = "cloudflare", // cloudflare|google|quad9|shecan|auto|custom
    val dnsCustom: String = "",
    val dnsStrategy: String = "prefer_ipv4", // ipv4_only|prefer_ipv4|prefer_ipv6|ipv6_only
    val enableIpv6: Boolean = true,
    val mtu: Int = 1400,
    val killSwitch: Boolean = false,
    val autoConnectOnBoot: Boolean = false,
    val disconnectOnScreenOff: Boolean = false,
    val autoReconnect: Boolean = true,
    val splitMode: String = "off", // off | exclude | include
    val splitPackages: Set<String> = emptySet(),
    val autoUpdateSubscriptions: Boolean = true,
    val updateIntervalHours: Int = 12,
    val logLevel: String = "info",
    val selectedServerId: Long? = null,
) {
    /** sing-box DNS server address for the chosen preset, null = local resolver only. */
    val dnsServerAddress: String?
        get() = when (dnsPreset) {
            "cloudflare" -> "https://1.1.1.1/dns-query"
            "google" -> "https://8.8.8.8/dns-query"
            "quad9" -> "https://9.9.9.9/dns-query"
            "shecan" -> "udp://178.22.122.100"
            "auto" -> null
            "custom" -> dnsCustom.trim().takeIf { it.isNotEmpty() }?.let {
                if (it.contains("://")) it else "udp://$it"
            }
            else -> "https://1.1.1.1/dns-query"
        }

    val effectiveSplitPackages: List<String>
        get() = if (killSwitch) emptyList() else splitPackages.toList()
}

enum class VpnStatus { DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING, ERROR }

data class SessionRecord(
    val id: Long = 0,
    val serverId: Long? = null,
    val serverName: String,
    val startedAt: Long,
    val endedAt: Long,
    val upBytes: Long,
    val downBytes: Long,
)

data class DayTraffic(val dayStartMs: Long, val upBytes: Long, val downBytes: Long)

data class IpInfo(
    val ip: String,
    val country: String? = null,
    val countryCode: String? = null,
    val city: String? = null,
    val isp: String? = null,
)
