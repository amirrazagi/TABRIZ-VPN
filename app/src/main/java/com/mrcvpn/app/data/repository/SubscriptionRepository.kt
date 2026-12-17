package com.mrcvpn.app.data.repository

import com.mrcvpn.app.core.crypto.CryptoManager
import com.mrcvpn.app.core.model.ParsedSubscription
import com.mrcvpn.app.core.model.Subscription
import com.mrcvpn.app.core.model.SubscriptionSource
import com.mrcvpn.app.core.parser.SubscriptionBodyParser
import com.mrcvpn.app.core.util.FormatUtils
import com.mrcvpn.app.data.db.SubscriptionDao
import com.mrcvpn.app.data.db.SubscriptionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

class SubscriptionException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

class SubscriptionRepository(
    private val dao: SubscriptionDao,
    private val serverRepository: ServerRepository,
    private val crypto: CryptoManager,
    private val httpClient: OkHttpClient = defaultClient(),
) {

    val subscriptions: Flow<List<Subscription>> = dao.observeAll().map { entities ->
        entities.map { entity ->
            val count = serverRepository.countBySubscription(entity.id)
            toDomain(entity, count)
        }
    }

    suspend fun getAllOnce(): List<Subscription> = withContext(Dispatchers.IO) {
        dao.getAllOnce().map { toDomain(it, serverRepository.countBySubscription(it.id)) }
    }

    suspend fun getByIdOnce(id: Long): Subscription? = withContext(Dispatchers.IO) {
        dao.getById(id)?.let { toDomain(it, serverRepository.countBySubscription(it.id)) }
    }

    suspend fun urlOf(id: Long): String? = withContext(Dispatchers.IO) {
        dao.getById(id)?.let { crypto.decrypt(it.urlEnc) }
    }

    /**
     * Adds a subscription URL, fetches it, parses the result and imports the
     * servers. On any failure nothing is left behind in the database.
     * Returns the number of imported configurations.
     */
    suspend fun addByUrl(urlString: String, nameHint: String?): Int {
        val url = validateUrl(urlString)
        val existing = withContext(Dispatchers.IO) { dao.getAllOnce() }
        val duplicate = existing.any { crypto.decrypt(it.urlEnc) == url }
        if (duplicate) {
            throw SubscriptionException("This subscription URL was added already.")
        }
        val displayName = nameHint?.trim()?.takeIf { it.isNotEmpty() }
            ?: defaultNameFor(url)
        val entityId = withContext(Dispatchers.IO) {
            dao.insert(
                SubscriptionEntity(
                    name = displayName,
                    urlEnc = crypto.encrypt(url),
                    source = SubscriptionSource.URL.name,
                )
            )
        }
        try {
            val parsed = fetchAndParse(url, displayName)
            val inserted = replaceConfigsFor(entityId, parsed, preserveFrom = emptyList())
            updateMeta(entityId, parsed)
            return inserted
        } catch (e: Exception) {
            withContext(Dispatchers.IO) {
                serverRepository.deleteBySubscription(entityId)
                dao.deleteById(entityId)
            }
            throw e
        }
    }

    /**
     * Re-fetches a subscription and reconciles its servers: servers that
     * still exist keep their row id (and favorite/ping/last-used state),
     * removed ones are deleted, new ones are inserted.
     */
    suspend fun updateById(id: Long): Int {
        val entity = withContext(Dispatchers.IO) { dao.getById(id) }
            ?: throw SubscriptionException("Subscription not found.")
        val url = crypto.decrypt(entity.urlEnc)
            ?: throw SubscriptionException("Stored subscription URL could not be decrypted.")
        val parsed = fetchAndParse(url, entity.name)
        val oldServers = serverRepository.getBySubscription(id)
        val inserted = replaceConfigsFor(id, parsed, preserveFrom = oldServers)
        updateMeta(id, parsed)
        return inserted
    }

    suspend fun updateAllDue(intervalHours: Int, force: Boolean = false) {
        val now = System.currentTimeMillis()
        val minIntervalMs = intervalHours.coerceAtLeast(1) * 3600_000L
        for (sub in getAllOnce()) {
            if (sub.source != SubscriptionSource.URL) continue
            if (!sub.autoUpdate) continue
            val due = force || sub.lastUpdatedAt == 0L || now - sub.lastUpdatedAt >= minIntervalMs
            if (!due) continue
            runCatching { updateById(sub.id) }
                // Failures are silent here: background updates must not crash
                // the worker; the manual refresh path reports errors to the user.
        }
    }

    suspend fun rename(id: Long, newName: String) = withContext(Dispatchers.IO) {
        val entity = dao.getById(id) ?: return@withContext
        dao.update(entity.copy(name = newName.trim().ifBlank { entity.name }))
    }

    suspend fun setAutoUpdate(id: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        val entity = dao.getById(id) ?: return@withContext
        dao.update(entity.copy(autoUpdate = enabled))
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        serverRepository.deleteBySubscription(id)
        dao.deleteById(id)
    }

    /** Imports an already-decrypted backup subscription (see BackupManager). */
    suspend fun importRestored(
        name: String,
        url: String,
        configs: ParsedSubscription,
        autoUpdate: Boolean,
    ): Long = withContext(Dispatchers.IO) {
        val id = dao.insert(
            SubscriptionEntity(
                name = name,
                urlEnc = crypto.encrypt(url),
                source = SubscriptionSource.URL.name,
                autoUpdate = autoUpdate,
                lastUpdatedAt = System.currentTimeMillis(),
            )
        )
        replaceConfigsFor(id, configs, preserveFrom = emptyList())
        id
    }

    suspend fun createLocalSubscription(
        name: String,
        configs: List<com.mrcvpn.app.core.model.ServerConfig>,
    ): Long = withContext(Dispatchers.IO) {
        val id = dao.insert(
            SubscriptionEntity(
                name = name,
                urlEnc = crypto.encrypt(""),
                source = "LOCAL",
                autoUpdate = false,
                lastUpdatedAt = System.currentTimeMillis(),
            )
        )
        serverRepository.importNew(configs, subscriptionId = id)
        id
    }

    // ---------------------------------------------------------------- internals
    private suspend fun replaceConfigsFor(
        subId: Long,
        parsed: ParsedSubscription,
        preserveFrom: List<com.mrcvpn.app.core.model.ServerConfig>,
    ): Int {
        val newKeys = parsed.configs.map { it.dedupKey }.toSet()
        val removed = preserveFrom.filter { it.dedupKey !in newKeys }
        for (server in removed) {
            serverRepository.delete(server.id)
        }
        // Delete-then-insert would lose row ids; importNew only inserts new
        // keys, and existing rows keep their identity + user state. Field
        // changes (renames, password rotation) are handled by updating the
        // surviving rows in place below.
        val existingByKey = preserveFrom.associateBy { it.dedupKey }
        var updated = 0
        for (config in parsed.configs) {
            val existing = existingByKey[config.dedupKey] ?: continue
            if (existing.name == config.name &&
                existing.server == config.server &&
                existing.port == config.port
            ) {
                continue
            }
            // Rewrite the row in place (stable id) preserving user state.
            serverRepository.replaceKeepingId(existing, config)
            updated++
        }
        val inserted = serverRepository.importNew(
            configs = parsed.configs,
            subscriptionId = subId,
            preserveFrom = preserveFrom,
        )
        return inserted + updated
    }

    private suspend fun updateMeta(id: Long, parsed: ParsedSubscription) {
        withContext(Dispatchers.IO) {
            val entity = dao.getById(id) ?: return@withContext
            dao.update(
                entity.copy(
                    lastUpdatedAt = System.currentTimeMillis(),
                    uploadBytes = parsed.userInfo?.upload ?: entity.uploadBytes,
                    downloadBytes = parsed.userInfo?.download ?: entity.downloadBytes,
                    totalBytes = parsed.userInfo?.total ?: entity.totalBytes,
                    expireAt = parsed.userInfo?.expire?.let { it * 1000L } ?: entity.expireAt,
                )
            )
        }
    }

    private fun fetchAndParse(url: String, sourceName: String): ParsedSubscription =
        fetchWithRedirects(url, sourceName)

    private fun fetchWithRedirects(url: String, sourceName: String): ParsedSubscription {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "MRCVPN/1.0 (sing-box compatible)")
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")
            .build()
        val response = try {
            httpClient.newCall(request).execute()
        } catch (e: IOException) {
            throw SubscriptionException("Network error while fetching the subscription.", e)
        }
        response.use { resp ->
            if (!resp.isSuccessful) {
                throw SubscriptionException("Subscription server returned HTTP ${resp.code}.")
            }
            val userInfo = runCatching {
                FormatUtils.parseUserInfo(resp.header("subscription-userinfo"))
            }.getOrNull()
            val body = resp.body?.string()
                ?: throw SubscriptionException("Subscription response was empty.")
            if (body.length > MAX_BODY_BYTES) {
                throw SubscriptionException("Subscription response is too large.")
            }
            val parsed = SubscriptionBodyParser.parse(body, sourceName)
            if (parsed.configs.isEmpty()) {
                throw SubscriptionException(
                    "No configurations could be parsed from the subscription response."
                )
            }
            return ParsedSubscription(parsed.configs, userInfo ?: parsed.userInfo)
        }
    }

    private fun validateUrl(raw: String): String {
        val trimmed = raw.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: throw SubscriptionException("Invalid URL.")
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") {
            throw SubscriptionException("Only http/https subscription URLs are supported.")
        }
        if (uri.host.isNullOrBlank()) {
            throw SubscriptionException("Subscription URL has no host.")
        }
        return trimmed
    }

    private fun defaultNameFor(url: String): String {
        val host = runCatching { URI(url).host }.getOrNull()
        return host?.takeIf { it.isNotBlank() } ?: "Subscription"
    }

    private fun toDomain(entity: SubscriptionEntity, configCount: Int): Subscription {
        val url = crypto.decrypt(entity.urlEnc) ?: ""
        return Subscription(
            id = entity.id,
            name = entity.name,
            url = url,
            source = runCatching { SubscriptionSource.valueOf(entity.source) }
                .getOrDefault(SubscriptionSource.URL),
            lastUpdatedAt = entity.lastUpdatedAt,
            uploadBytes = entity.uploadBytes,
            downloadBytes = entity.downloadBytes,
            totalBytes = entity.totalBytes,
            expireAt = entity.expireAt,
            configCount = configCount,
            autoUpdate = entity.autoUpdate,
            createdAt = entity.createdAt,
        )
    }

    companion object {
        private const val MAX_BODY_BYTES = 10 * 1024 * 1024

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }
}
