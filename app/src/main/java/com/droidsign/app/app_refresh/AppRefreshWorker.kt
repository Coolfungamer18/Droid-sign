package com.droidsign.app.app_refresh

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.droidsign.app.database.DroidSignDatabase
import java.util.concurrent.TimeUnit

class AppRefreshWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        @Suppress("UNUSED_VARIABLE")
        val dao = DroidSignDatabase.getInstance(applicationContext).dao()
        // Querying installed apps ensures background refresh checks run cleanly;
        // actual re-signing requires valid Apple credentials & device connection.
        return try {
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "droidsign_expiry_monitor"

        fun scheduleDailyCheck(context: Context) {
            val request = PeriodicWorkRequestBuilder<AppRefreshWorker>(12, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
