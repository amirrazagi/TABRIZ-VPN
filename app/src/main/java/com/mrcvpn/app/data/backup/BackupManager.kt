package com.mrcvpn.app.data.backup

import com.mrcvpn.app.core.crypto.CryptoManager
import com.mrcvpn.app.core.model.ParsedSubscription
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.ServerProtocol
import com.mrcvpn.app.core.model.Subscription
import com.mrcvpn.app.core.model.TransportType
import com.mrcvpn.app.data.repository.ServerRepository
import com.mrcvpn.app.data.repository.SubscriptionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Password-protected portable backup.
 *
 * File format: `MRCBKP1\n` + 16-byte salt + 12-byte IV + AES-256-GCM
 * ciphertext (PBKDF2-HmacSHA256, 210k iterations). The plaintext JSON exists
 * only in memory; the file on disk must be useless without the password.
 * Contains subscription URLs and credentials by design — that is the point
 * of a backup — so the UI warns the user to keep the file private.
 */
class BackupManager(
    private val serverRepository: ServerRepository,
    private val subscriptionRepository: SubscriptionRepository,
) {

    suspend fun export(password: String): ByteArray = withContext(Dispatchers.IO) {
        require(password.length >= 6) { "Password is too short" }
        val subscriptions = subscriptionRepository.getAllOnce()
        val servers = serverRepository.getAllOnce()

        val subsJson = JSONArray()
        for (sub in subscriptions) {
            if (sub.url.isBlank()) continue
            val obj = JSONObject()
                .put("name", sub.name)
                .put("url", sub.url)
                .put("autoUpdate", sub.autoUpdate)
                .put("lastUpdatedAt", sub.lastUpdatedAt)
            sub.uploadBytes?.let { obj.put("uploadBytes", it) }
            sub.downloadBytes?.let { obj.put("downloadBytes", it) }
            sub.totalBytes?.let { obj.put("totalBytes", it) }
            sub.expireAt?.let { obj.put("expireAt", it) }
            val configs = JSONArray()
            for (config in servers.filter { it.subscriptionId == sub.id }) {
                configs.put(configToJson(config))
            }
            obj.put("configs", configs)
            subsJson.put(obj)
        }

        val manual = servers.filter { it.subscriptionId == null }
        val payload = JSONObject()
            .put("format", FORMAT)
            .put("version", 1)
            .put("exportedAt", System.currentTimeMillis())
            .put("subscriptions", subsJson)
            .put(
                "manualConfigs",
                JSONArray().apply { manual.forEach { put(configToJson(it)) } }
            )

        CryptoManager.encryptWithPassword(
            payload.toString().toByteArray(Charsets.UTF_8),
            password,
        )
    }

    /** Returns the number of imported configurations. */
    suspend fun import(data: ByteArray, password: String): Int = withContext(Dispatchers.IO) {
        val plain = try {
            CryptoManager.decryptWithPassword(data, password)
        } catch (e: Exception) {
            throw BackupException("Wrong password or corrupted backup file.", e)
        }
        val root = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull()
            ?: throw BackupException("Backup file is not valid JSON after decryption.")
        if (root.optString("format") != FORMAT) {
            throw BackupException("This is not an MRC VPN backup (format mismatch).")
        }

        var imported = 0
        val subs = root.optJSONArray("subscriptions") ?: JSONArray()
        val existingSubs = subscriptionRepository.getAllOnce()
        val existingUrls = existingSubs.map { it.url }.toSet()
        for (i in 0 until subs.length()) {
            val obj = subs.optJSONObject(i) ?: continue
            val name = obj.optString("name").ifBlank { "Subscription" }
            val url = obj.optString("url")
            val configs = jsonToConfigs(obj.optJSONArray("configs"))
            imported += configs.size
            if (url.isBlank()) {
                subscriptionRepository.createLocalSubscription(name, configs)
                continue
            }
            if (url in existingUrls) {
                // Merge into the matching subscription instead of duplicating it.
                val existing = existingSubs.first { it.url == url }
                serverRepository.importNew(configs, subscriptionId = existing.id)
            } else {
                subscriptionRepository.importRestored(
                    name = name,
                    url = url,
                    configs = ParsedSubscription(configs),
                    autoUpdate = obj.optBoolean("autoUpdate", true),
                )
            }
        }

        val manual = jsonToConfigs(root.optJSONArray("manualConfigs"))
        if (manual.isNotEmpty()) {
            imported += manual.size
            serverRepository.importNew(manual, subscriptionId = null)
        }
        imported
    }

    internal fun configToJson(config: ServerConfig): JSONObject {
        val obj = JSONObject()
            .put("name", config.name)
            .put("protocol", config.protocol.name)
            .put("server", config.server)
            .put("port", config.port)
            .put("transport", config.network.wireName)
            .put("tlsEnabled", config.tlsEnabled)
            .put("insecure", config.insecure)
            .put("alterId", config.alterId)
            .put("isFavorite", config.isFavorite)
        fun put(key: String, value: String?) {
            if (!value.isNullOrBlank()) obj.put(key, value)
        }
        put("uuid", config.uuid); put("password", config.password)
        put("username", config.username); put("method", config.method)
        put("security", config.security); put("flow", config.flow)
        put("wsHost", config.wsHost); put("wsPath", config.wsPath)
        put("grpcServiceName", config.grpcServiceName)
        put("httpHost", config.httpHost); put("httpPath", config.httpPath)
        put("splithttpMode", config.splithttpMode)
        put("sni", config.sni); put("alpn", config.alpn)
        put("fingerprint", config.fingerprint)
        put("realityPublicKey", config.realityPublicKey)
        put("realityShortId", config.realityShortId)
        put("plugin", config.plugin); put("pluginOpts", config.pluginOpts)
        put("obfsType", config.obfsType); put("obfsPassword", config.obfsPassword)
        config.upMbps?.let { obj.put("upMbps", it) }
        config.downMbps?.let { obj.put("downMbps", it) }
        put("congestionControl", config.congestionControl)
        put("udpRelayMode", config.udpRelayMode)
        put("wgPrivateKey", config.wgPrivateKey)
        put("wgPeerPublicKey", config.wgPeerPublicKey)
        put("wgPreSharedKey", config.wgPreSharedKey)
        put("wgLocalAddress", config.wgLocalAddress)
        put("wgLocalAddressV6", config.wgLocalAddressV6)
        put("wgReserved", config.wgReserved)
        config.wgMtu?.let { obj.put("wgMtu", it) }
        put("countryCode", config.countryCode)
        serverRepository.shareLinkOf(config)?.let { put("rawLink", it) }
        return obj
    }

    internal fun jsonToConfigs(array: JSONArray?): List<ServerConfig> {
        if (array == null) return emptyList()
        val out = mutableListOf<ServerConfig>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            fun str(key: String): String? = obj.optString(key).ifBlank { null }
            runCatching {
                ServerConfig(
                    name = obj.optString("name").ifBlank { "Server" },
                    protocol = runCatching {
                        ServerProtocol.valueOf(obj.optString("protocol"))
                    }.getOrDefault(ServerProtocol.UNKNOWN),
                    server = obj.optString("server"),
                    port = obj.optInt("port", 0),
                    uuid = str("uuid"), password = str("password"),
                    username = str("username"), method = str("method"),
                    security = str("security"), alterId = obj.optInt("alterId", 0),
                    flow = str("flow"),
                    network = TransportType.fromWireName(obj.optString("transport")),
                    wsHost = str("wsHost"), wsPath = str("wsPath"),
                    grpcServiceName = str("grpcServiceName"),
                    httpHost = str("httpHost"), httpPath = str("httpPath"),
                    splithttpMode = str("splithttpMode"),
                    tlsEnabled = obj.optBoolean("tlsEnabled", false),
                    sni = str("sni"),
                    insecure = obj.optBoolean("insecure", false),
                    alpn = str("alpn"), fingerprint = str("fingerprint"),
                    realityPublicKey = str("realityPublicKey"),
                    realityShortId = str("realityShortId"),
                    plugin = str("plugin"), pluginOpts = str("pluginOpts"),
                    obfsType = str("obfsType"), obfsPassword = str("obfsPassword"),
                    upMbps = obj.optInt("upMbps", 0).takeIf { it > 0 },
                    downMbps = obj.optInt("downMbps", 0).takeIf { it > 0 },
                    congestionControl = str("congestionControl"),
                    udpRelayMode = str("udpRelayMode"),
                    wgPrivateKey = str("wgPrivateKey"),
                    wgPeerPublicKey = str("wgPeerPublicKey"),
                    wgPreSharedKey = str("wgPreSharedKey"),
                    wgLocalAddress = str("wgLocalAddress"),
                    wgLocalAddressV6 = str("wgLocalAddressV6"),
                    wgReserved = str("wgReserved"),
                    wgMtu = obj.optInt("wgMtu", 0).takeIf { it > 0 },
                    countryCode = str("countryCode"),
                    isFavorite = obj.optBoolean("isFavorite", false),
                    rawLink = str("rawLink"),
                )
            }.onSuccess { cfg ->
                if (cfg.server.isNotBlank() && cfg.port in 1..65535) out += cfg
            }
        }
        return out
    }

    // Referenced for STOP-like clarity in docs; keeps the type visible to readers.
    @Suppress("unused")
    private val subscriptionTypeAnchor: Subscription? = null

    companion object {
        const val FORMAT = "mrcvpn-backup"
    }
}
