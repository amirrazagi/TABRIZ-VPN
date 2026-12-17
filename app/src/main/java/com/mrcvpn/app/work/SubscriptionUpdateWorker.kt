package com.mrcvpn.app.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mrcvpn.app.MrcApplication
import com.mrcvpn.app.vpn.VpnStateBus
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Hourly periodic worker that refreshes subscriptions whose individual
 * interval (from settings) has elapsed. Actual per-subscription due checks
 * live in [com.mrcvpn.app.data.repository.SubscriptionRepository.updateAllDue],
 * so changing the interval in settings takes effect without rescheduling.
 */
class SubscriptionUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? MrcApplication ?: return Result.failure()
        return try {
            val settings = app.container.settingsRepository.settings.first()
            if (settings.autoUpdateSubscriptions) {
                app.container.subscriptionRepository.updateAllDue(settings.updateIntervalHours)
                VpnStateBus.log("subs", "Background subscription refresh finished.")
            }
            Result.success()
        } catch (e: Exception) {
            VpnStateBus.log("subs", "Background subscription refresh failed: ${e.message}")
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_NAME = "mrc_subscriptions_periodic"

        fun enqueue(context: Context) {
            val request = PeriodicWorkRequestBuilder<SubscriptionUpdateWorker>(1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .addTag("mrc-subscriptions")
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
