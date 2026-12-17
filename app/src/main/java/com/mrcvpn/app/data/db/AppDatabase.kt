package com.mrcvpn.app.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Local storage. Sensitive material (credentials, subscription URLs, raw
 * links) is stored AES-GCM encrypted in `credentialEnc` / `urlEnc` /
 * `rawLinkEnc`; only non-secret routing/display fields are plaintext
 * columns so the list screen can search and filter without decrypting.
 */
@Entity(tableName = "servers")
data class ServerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val subscriptionId: Long? = null,
    val name: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val countryCode: String? = null,
    val transport: String,
    /** Encrypted JSON blob with every credential/key field. */
    val credentialEnc: String,
    val rawLinkEnc: String? = null,
    val pingMs: Int? = null,
    val lastPingAt: Long = 0,
    val isFavorite: Boolean = false,
    val lastUsedAt: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val sortOrder: Int = 0,
)

@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Encrypted subscription URL. */
    val urlEnc: String,
    val source: String = "URL",
    val lastUpdatedAt: Long = 0,
    val uploadBytes: Long? = null,
    val downloadBytes: Long? = null,
    val totalBytes: Long? = null,
    val expireAt: Long? = null,
    val autoUpdate: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val serverId: Long? = null,
    val serverName: String,
    val startedAt: Long,
    val endedAt: Long,
    val upBytes: Long,
    val downBytes: Long,
)

@Entity(tableName = "traffic_day")
data class TrafficDayEntity(
    @PrimaryKey val dayStartMs: Long,
    val upBytes: Long = 0,
    val downBytes: Long = 0,
)

@Dao
interface ServerDao {
    @Query("SELECT * FROM servers ORDER BY sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<ServerEntity>>

    @Query("SELECT * FROM servers ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllOnce(): List<ServerEntity>

    @Query("SELECT * FROM servers WHERE id = :id")
    suspend fun getById(id: Long): ServerEntity?

    @Query("SELECT * FROM servers WHERE subscriptionId = :subId ORDER BY sortOrder ASC, id ASC")
    suspend fun getBySubscription(subId: Long): List<ServerEntity>

    @Query("SELECT * FROM servers WHERE subscriptionId IS NULL ORDER BY sortOrder ASC, id ASC")
    suspend fun getManual(): List<ServerEntity>

    @Query("SELECT COUNT(*) FROM servers WHERE subscriptionId = :subId")
    suspend fun countBySubscription(subId: Long): Int

    @Query("SELECT COUNT(*) FROM servers")
    fun observeCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ServerEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entities: List<ServerEntity>): List<Long>

    @Update
    suspend fun update(entity: ServerEntity)

    @Query("UPDATE servers SET pingMs = :pingMs, lastPingAt = :at WHERE id = :id")
    suspend fun updatePing(id: Long, pingMs: Int?, at: Long)

    @Query("UPDATE servers SET isFavorite = :favorite WHERE id = :id")
    suspend fun updateFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE servers SET lastUsedAt = :at WHERE id = :id")
    suspend fun touchLastUsed(id: Long, at: Long)

    @Query("DELETE FROM servers WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM servers WHERE subscriptionId = :subId")
    suspend fun deleteBySubscription(subId: Long)

    @Query("DELETE FROM servers WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT MAX(sortOrder) FROM servers")
    suspend fun maxSortOrder(): Int?
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions ORDER BY createdAt ASC")
    suspend fun getAllOnce(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE id = :id")
    suspend fun getById(id: Long): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: SubscriptionEntity): Long

    @Update
    suspend fun update(entity: SubscriptionEntity)

    @Query("DELETE FROM subscriptions WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface StatsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(entity: SessionEntity): Long

    @Query("SELECT COALESCE(SUM(upBytes),0) FROM sessions")
    fun observeTotalUp(): Flow<Long>

    @Query("SELECT COALESCE(SUM(downBytes),0) FROM sessions")
    fun observeTotalDown(): Flow<Long>

    @Query("SELECT COUNT(*) FROM sessions")
    fun observeSessionCount(): Flow<Int>

    @Query("SELECT COALESCE(SUM(endedAt - startedAt),0) FROM sessions")
    fun observeTotalDurationMs(): Flow<Long>

    @Query("SELECT * FROM sessions ORDER BY startedAt DESC LIMIT :limit")
    fun observeRecentSessions(limit: Int): Flow<List<SessionEntity>>

    @Query(
        "UPDATE traffic_day SET upBytes = upBytes + :up, downBytes = downBytes + :down " +
            "WHERE dayStartMs = :day"
    )
    suspend fun addToDay(day: Long, up: Long, down: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDay(entity: TrafficDayEntity)

    @Query("SELECT * FROM traffic_day WHERE dayStartMs >= :fromDay ORDER BY dayStartMs ASC")
    fun observeDaysSince(fromDay: Long): Flow<List<TrafficDayEntity>>

    @Query("SELECT * FROM traffic_day WHERE dayStartMs >= :fromDay ORDER BY dayStartMs ASC")
    suspend fun getDaysSince(fromDay: Long): List<TrafficDayEntity>

    @Query("DELETE FROM sessions")
    suspend fun deleteSessions()

    @Query("DELETE FROM traffic_day")
    suspend fun deleteDays()
}

@Database(
    entities = [
        ServerEntity::class,
        SubscriptionEntity::class,
        SessionEntity::class,
        TrafficDayEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun serverDao(): ServerDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun statsDao(): StatsDao
}
