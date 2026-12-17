package com.mrcvpn.app.data.repository

import com.mrcvpn.app.core.model.DayTraffic
import com.mrcvpn.app.core.model.SessionRecord
import com.mrcvpn.app.data.db.SessionEntity
import com.mrcvpn.app.data.db.StatsDao
import com.mrcvpn.app.data.db.TrafficDayEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.Calendar

class StatsRepository(private val dao: StatsDao) {

    val totalUpload: Flow<Long> = dao.observeTotalUp()
    val totalDownload: Flow<Long> = dao.observeTotalDown()
    val sessionCount: Flow<Int> = dao.observeSessionCount()
    val totalDurationMs: Flow<Long> = dao.observeTotalDurationMs()

    val recentSessions: Flow<List<SessionRecord>> =
        dao.observeRecentSessions(30).map { list ->
            list.map {
                SessionRecord(it.id, it.serverId, it.serverName, it.startedAt, it.endedAt, it.upBytes, it.downBytes)
            }
        }

    /** Last [days] calendar days (oldest first), zero-filled. */
    fun lastDays(days: Int = 7): Flow<List<DayTraffic>> {
        val from = dayStart(System.currentTimeMillis() - (days - 1L) * 24 * 3600 * 1000)
        return dao.observeDaysSince(from).map { entities ->
            val byDay = entities.associateBy { it.dayStartMs }
            (0 until days).map { offset ->
                val day = dayStart(System.currentTimeMillis() - (days - 1 - offset) * 24L * 3600 * 1000)
                val e = byDay[day]
                DayTraffic(day, e?.upBytes ?: 0, e?.downBytes ?: 0)
            }
        }
    }

    suspend fun recordTrafficDelta(upBytes: Long, downBytes: Long, at: Long = System.currentTimeMillis()) {
        if (upBytes <= 0 && downBytes <= 0) return
        withContext(Dispatchers.IO) {
            val day = dayStart(at)
            val updated = dao.addToDay(day, upBytes, downBytes)
            if (updated == 0) {
                dao.insertDay(TrafficDayEntity(day, upBytes, downBytes))
            }
        }
    }

    suspend fun recordSession(record: SessionRecord) = withContext(Dispatchers.IO) {
        dao.insertSession(
            SessionEntity(
                id = record.id,
                serverId = record.serverId,
                serverName = record.serverName,
                startedAt = record.startedAt,
                endedAt = record.endedAt,
                upBytes = record.upBytes,
                downBytes = record.downBytes,
            )
        )
        Unit
    }

    suspend fun reset() = withContext(Dispatchers.IO) {
        dao.deleteSessions()
        dao.deleteDays()
    }

    companion object {
        fun dayStart(timeMs: Long): Long {
            val cal = Calendar.getInstance().apply {
                timeInMillis = timeMs
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return cal.timeInMillis
        }
    }
}
