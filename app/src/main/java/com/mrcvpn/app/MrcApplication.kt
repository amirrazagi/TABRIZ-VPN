package com.mrcvpn.app

import android.app.Application
import android.content.Context
import com.mrcvpn.app.core.LanguageManager
import com.mrcvpn.app.di.AppContainer
import com.mrcvpn.app.work.SubscriptionUpdateWorker
import go.Seq

class MrcApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LanguageManager.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // gomobile entry point: every libbox call needs a Context first.
        runCatching { Seq.setContext(this) }
        runCatching { SubscriptionUpdateWorker.enqueue(this) }
    }
}
