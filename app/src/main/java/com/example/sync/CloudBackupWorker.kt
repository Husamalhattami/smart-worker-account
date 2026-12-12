package com.example.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.backup.CloudBackupManager
import com.example.backup.CloudBackupOutcome

class CloudBackupWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            when (CloudBackupManager.performCloudBackup(applicationContext, force = false)) {
                is CloudBackupOutcome.Success -> Result.success()
                is CloudBackupOutcome.RetryableError -> Result.retry()
                is CloudBackupOutcome.NotAuthenticated,
                is CloudBackupOutcome.PermanentError -> Result.success()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
