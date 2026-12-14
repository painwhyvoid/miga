package com.github.kr328.clash.warp

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Periodically refreshes all Happ-style subscriptions every 24 hours and syncs config.yaml.
 */
class SubscriptionUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        AppLogger.init(applicationContext)
        val store = WarpPreferencesStore(applicationContext)
        val state = store.getState()
        if (state.subscriptions.isEmpty()) {
            return Result.success()
        }

        var updatedAny = false
        for (sub in state.subscriptions) {
            SubscriptionManager.fetchSubscription(
                context = applicationContext,
                rawUrl = sub.url,
                existingId = sub.id,
                existingTitle = sub.title,
            ).onSuccess { refreshed ->
                store.addOrUpdateSubscription(refreshed)
                updatedAny = true
            }.onFailure { err ->
                AppLogger.system("Автообновление подписки \"${sub.title}\" не удалось: ${err.message}")
            }
        }

        if (updatedAny) {
            runCatching {
                WarpProfileSync.syncProfile(applicationContext, store.getState())
            }.onFailure { err ->
                AppLogger.core("Ошибка синхронизации конфига после автообновления подписок: ${err.message}", err)
            }
        }

        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "miga_subscription_refresh_24h"

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<SubscriptionUpdateWorker>(24, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
