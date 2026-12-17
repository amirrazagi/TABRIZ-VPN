package com.mrcvpn.app.di

import android.content.Context
import androidx.room.Room
import com.mrcvpn.app.core.crypto.CryptoManager
import com.mrcvpn.app.data.backup.BackupManager
import com.mrcvpn.app.data.db.AppDatabase
import com.mrcvpn.app.data.repository.ServerRepository
import com.mrcvpn.app.data.repository.StatsRepository
import com.mrcvpn.app.data.repository.SubscriptionRepository
import com.mrcvpn.app.data.settings.SettingsRepository
import go.Seq
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import java.io.File

/**
 * Manual dependency container (no DI framework on purpose: the object graph
 * is small and explicit). Owned by [com.mrcvpn.app.MrcApplication].
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    val crypto: CryptoManager = CryptoManager()

    val database: AppDatabase = Room.databaseBuilder(
        appContext,
        AppDatabase::class.java,
        "mrc_vpn.db"
    )
        .fallbackToDestructiveMigration()
        .build()

    val serverRepository: ServerRepository = ServerRepository(
        dao = database.serverDao(),
        crypto = crypto,
    )

    val subscriptionRepository: SubscriptionRepository = SubscriptionRepository(
        dao = database.subscriptionDao(),
        serverRepository = serverRepository,
        crypto = crypto,
    )

    val settingsRepository: SettingsRepository = SettingsRepository(appContext)

    val statsRepository: StatsRepository = StatsRepository(database.statsDao())

    val backupManager: BackupManager = BackupManager(
        serverRepository = serverRepository,
        subscriptionRepository = subscriptionRepository,
    )

    @Volatile
    private var libboxReady: Boolean = false

    /**
     * One-time libbox bootstrap. Must run before any other libbox call:
     * gomobile needs an Android context (Seq.setContext) and sing-box needs
     * its base/working/temp directories. Safe to call repeatedly.
     */
    @Synchronized
    fun ensureLibboxInitialized() {
        if (libboxReady) return
        runCatching { Seq.setContext(appContext) }
        val baseDir = appContext.filesDir.apply { mkdirs() }
        val workingDir = File(baseDir, "singbox").apply { mkdirs() }
        val tempDir = appContext.cacheDir.apply { mkdirs() }
        val options = SetupOptions().apply {
            basePath = baseDir.path
            workingPath = workingDir.path
            tempPath = tempDir.path
            username = ""
            fixAndroidStack = true
        }
        Libbox.setup(options)
        libboxReady = true
    }

    fun libboxVersion(): String = runCatching {
        ensureLibboxInitialized()
        Libbox.version()
    }.getOrDefault("—")
}
