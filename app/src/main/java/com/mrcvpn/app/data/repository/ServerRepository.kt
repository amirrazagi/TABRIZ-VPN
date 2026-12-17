package com.mrcvpn.app.data.repository

import com.mrcvpn.app.core.crypto.CryptoManager
import com.mrcvpn.app.core.model.ServerConfig
import com.mrcvpn.app.core.model.ServerProtocol
import com.mrcvpn.app.core.model.TransportType
import com.mrcvpn.app.core.parser.CountryDetector
import com.mrcvpn.app.core.parser.ShareLinkParser
import com.mrcvpn.app.data.db.ServerDao
import com.mrcvpn.app.data.db.ServerEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Codec between [ServerConfig] and its encrypted-at-rest entity form. */
object SecureConfigCodec {

    fun toEntity(config: ServerConfig, crypto: CryptoManager): ServerEntity {
        val secure = JSONObject()
        fun putStr(key: String, value: String?) {
            if (!value.isNullOrBlank()) secure.put(key, value)
        }
        putStr("uuid", config.uuid)
        putStr("password", config.password)
        putStr("username", config.username)
        putStr("method", config.method)
        putStr("security", config.security)
        secure.put("alterId", config.alterId)
        putStr("flow", config.flow)
        putStr("wsHost", config.wsHost)
        putStr("wsPath", config.wsPath)
        putStr("grpcServiceName", config.grpcServiceName)
        putStr("httpHost", config.httpHost)
        putStr("httpPath", config.httpPath)
        putStr("splithttpMode", config.splithttpMode)
        secure.put("tlsEnabled", config.tlsEnabled)
        putStr("sni", config.sni)
        secure.put("insecure", config.insecure)
        putStr("alpn", config.alpn)
        putStr("fingerprint", config.fingerprint)
        putStr("realityPublicKey", config.realityPublicKey)
        putStr("realityShortId", config.realityShortId)
        putStr("plugin", config.plugin)
        putStr("pluginOpts", config.pluginOpts)
        putStr("obfsType", config.obfsType)
        putStr("obfsPassword", config.obfsPassword)
        config.upMbps?.let { secure.put("upMbps", it) }
        config.downMbps?.let { secure.put("downMbps", it) }
        putStr("congestionControl", config.congestionControl)
        putStr("udpRelayMode", config.udpRelayMode)
        putStr("wgPrivateKey", config.wgPrivateKey)
        putStr("wgPeerPublicKey", config.wgPeerPublicKey)
        putStr("wgPreSharedKey", config.wgPreSharedKey)
        putStr("wgLocalAddress", config.wgLocalAddress)
        putStr("wgLocalAddressV6", config.wgLocalAddressV6)
        putStr("wgReserved", config.wgReserved)
        config.wgMtu?.let { secure.put("wgMtu", it) }

        return ServerEntity(
            id = config.id,
            subscriptionId = config.subscriptionId,
            name = config.name,
            protocol = config.protocol.name,
            server = config.server,
            port = config.port,
            countryCode = config.countryCode,
            transport = config.network.wireName,
            credentialEnc = crypto.encrypt(secure.toString()),
            rawLinkEnc = config.rawLink?.let { crypto.encrypt(it) },
            pingMs = config.pingMs,
            lastPingAt = config.lastPingAt,
            isFavorite = config.isFavorite,
            lastUsedAt = config.lastUsedAt,
            createdAt = config.createdAt,
        )
    }

    fun fromEntity(entity: ServerEntity, crypto: CryptoManager): ServerConfig {
        val jsonText = crypto.decrypt(entity.credentialEnc)
        val json = jsonText?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        fun str(key: String): String? = json.optString(key).ifBlank { null }
        return ServerConfig(
            id = entity.id,
            subscriptionId = entity.subscriptionId,
            name = entity.name,
            protocol = runCatching { ServerProtocol.valueOf(entity.protocol) }
                .getOrDefault(ServerProtocol.UNKNOWN),
            server = entity.server,
            port = entity.port,
            uuid = str("uuid"),
            password = str("password"),
            username = str("username"),
            method = str("method"),
            security = str("security"),
            alterId = json.optInt("alterId", 0),
            flow = str("flow"),
            network = TransportType.fromWireName(entity.transport),
            wsHost = str("wsHost"),
            wsPath = str("wsPath"),
            grpcServiceName = str("grpcServiceName"),
            httpHost = str("httpHost"),
            httpPath = str("httpPath"),
            splithttpMode = str("splithttpMode"),
            tlsEnabled = json.optBoolean("tlsEnabled", false),
            sni = str("sni"),
            insecure = json.optBoolean("insecure", false),
            alpn = str("alpn"),
            fingerprint = str("fingerprint"),
            realityPublicKey = str("realityPublicKey"),
            realityShortId = str("realityShortId"),
            plugin = str("plugin"),
            pluginOpts = str("pluginOpts"),
            obfsType = str("obfsType"),
            obfsPassword = str("obfsPassword"),
            upMbps = json.optInt("upMbps", 0).takeIf { it > 0 },
            downMbps = json.optInt("downMbps", 0).takeIf { it > 0 },
            congestionControl = str("congestionControl"),
            udpRelayMode = str("udpRelayMode"),
            wgPrivateKey = str("wgPrivateKey"),
            wgPeerPublicKey = str("wgPeerPublicKey"),
            wgPreSharedKey = str("wgPreSharedKey"),
            wgLocalAddress = str("wgLocalAddress"),
            wgLocalAddressV6 = str("wgLocalAddressV6"),
            wgReserved = str("wgReserved"),
            wgMtu = json.optInt("wgMtu", 0).takeIf { it > 0 },
            countryCode = entity.countryCode,
            pingMs = entity.pingMs,
            lastPingAt = entity.lastPingAt,
            isFavorite = entity.isFavorite,
            lastUsedAt = entity.lastUsedAt,
            createdAt = entity.createdAt,
            rawLink = entity.rawLinkEnc?.let { crypto.decrypt(it) },
        )
    }
}

class ServerRepository(
    private val dao: ServerDao,
    private val crypto: CryptoManager,
) {
    val servers: Flow<List<ServerConfig>> = dao.observeAll().map { entities ->
        entities.map { SecureConfigCodec.fromEntity(it, crypto) }
    }

    suspend fun getAllOnce(): List<ServerConfig> = withContext(Dispatchers.IO) {
        dao.getAllOnce().map { SecureConfigCodec.fromEntity(it, crypto) }
    }

    suspend fun getByIdOnce(id: Long): ServerConfig? = withContext(Dispatchers.IO) {
        dao.getById(id)?.let { SecureConfigCodec.fromEntity(it, crypto) }
    }

    suspend fun getBySubscription(subId: Long): List<ServerConfig> =
        withContext(Dispatchers.IO) {
            dao.getBySubscription(subId).map { SecureConfigCodec.fromEntity(it, crypto) }
        }

    /**
     * Share-link text for copy/export: the original link when we have it,
     * otherwise a rebuilt one. Decryption happens here so callers never
     * touch ciphertext.
     */
    fun shareLinkOf(config: ServerConfig): String? =
        config.rawLink ?: ShareLinkParser.toShareLink(config)

    suspend fun addManual(config: ServerConfig): Long = withContext(Dispatchers.IO) {
        val withCountry = config.copy(
            countryCode = config.countryCode ?: CountryDetector.detectFromName(config.name)
        )
        val nextOrder = (dao.maxSortOrder() ?: 0) + 1
        val entity = SecureConfigCodec.toEntity(withCountry, crypto)
            .copy(sortOrder = nextOrder)
        dao.insert(entity)
    }

    /**
     * Inserts configs whose dedup key is not already present.
     * Returns the number of actually-inserted configs.
     */
    suspend fun importNew(
        configs: List<ServerConfig>,
        subscriptionId: Long?,
        preserveFrom: List<ServerConfig> = emptyList(),
    ): Int = withContext(Dispatchers.IO) {
        val existing = getAllOnce()
        val known = existing.map { it.dedupKey }.toMutableSet()
        val preserveByKey = preserveFrom.associateBy { it.dedupKey }
        var baseOrder = dao.maxSortOrder() ?: 0
        var inserted = 0
        for (config in configs) {
            if (!known.add(config.dedupKey)) continue
            val preserved = preserveByKey[config.dedupKey]
            val merged = config.copy(
                subscriptionId = subscriptionId,
                countryCode = config.countryCode
                    ?: CountryDetector.detectFromName(config.name)
                    ?: preserved?.countryCode,
                pingMs = preserved?.pingMs,
                lastPingAt = preserved?.lastPingAt ?: 0,
                isFavorite = preserved?.isFavorite ?: false,
                lastUsedAt = preserved?.lastUsedAt ?: 0,
            )
            baseOrder++
            dao.insert(
                SecureConfigCodec.toEntity(merged, crypto).copy(sortOrder = baseOrder)
            )
            inserted++
        }
        inserted
    }

    /**
     * Rewrites a row in place (same id) with fresh fields from a refreshed
     * subscription, preserving user state (favorite / ping / last used).
     */
    suspend fun replaceKeepingId(
        existing: ServerConfig,
        fresh: ServerConfig,
    ) = withContext(Dispatchers.IO) {
        val merged = fresh.copy(
            id = existing.id,
            subscriptionId = existing.subscriptionId,
            countryCode = fresh.countryCode
                ?: CountryDetector.detectFromName(fresh.name)
                ?: existing.countryCode,
            pingMs = existing.pingMs,
            lastPingAt = existing.lastPingAt,
            isFavorite = existing.isFavorite,
            lastUsedAt = existing.lastUsedAt,
            createdAt = existing.createdAt,
        )
        dao.update(SecureConfigCodec.toEntity(merged, crypto))
    }

    suspend fun updatePingBatch(pings: Map<Long, Int>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        for ((id, ping) in pings) {
            dao.updatePing(id, ping, now)
        }
    }

    suspend fun updatePing(id: Long, pingMs: Int?) = withContext(Dispatchers.IO) {
        dao.updatePing(id, pingMs, System.currentTimeMillis())
    }

    suspend fun setFavorite(id: Long, favorite: Boolean) = withContext(Dispatchers.IO) {
        dao.updateFavorite(id, favorite)
    }

    suspend fun touchLastUsed(id: Long) = withContext(Dispatchers.IO) {
        dao.touchLastUsed(id, System.currentTimeMillis())
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) { dao.deleteById(id) }

    suspend fun deleteBySubscription(subId: Long) = withContext(Dispatchers.IO) {
        dao.deleteBySubscription(subId)
    }

    suspend fun countBySubscription(subId: Long): Int = withContext(Dispatchers.IO) {
        dao.countBySubscription(subId)
    }
}
