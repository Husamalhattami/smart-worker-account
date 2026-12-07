package com.example.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class SyncWorker(appContext: Context, workerParams: WorkerParameters) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result = try {
        SyncManager.syncNow(applicationContext)
        Result.success()
    } catch (_: Exception) {
        Result.retry()
    }
}
