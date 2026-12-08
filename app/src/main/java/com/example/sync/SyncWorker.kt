package com.example.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class SyncWorker(appContext: Context, workerParams: WorkerParameters) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        return try {
            when (val res = SyncManager.syncNow(applicationContext)) {
                is SyncRunResult.Success -> {
                    if (res.pendingEventsCount > 0) {
                        SyncScheduler.scheduleOneTimeSync(applicationContext)
                    }
                    Result.success()
                }
                is SyncRunResult.DeferredConfigMissing -> Result.success()
                is SyncRunResult.RetryLater -> Result.retry()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
