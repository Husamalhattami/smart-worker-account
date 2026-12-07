package com.example.sync

import android.content.Context
import com.example.data.*
import com.example.BuildConfig
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import java.util.UUID

/** Local-first sync coordinator. Events are durably queued locally and can be dispatched later. */
sealed interface SyncRunResult {
    data class Success(val syncedEventsCount: Int, val pendingEventsCount: Int = 0) : SyncRunResult
    data class DeferredConfigMissing(val message: String) : SyncRunResult
    data class RetryLater(val message: String = "retry") : SyncRunResult
}

object SyncManager {

    private fun db(context: Context) = SyncDatabase.getInstance(context)

    suspend fun ensureInitializedOffline(context: Context) {
        val dao = db(context).syncDao()
        if (dao.getAccountDirect() == null) {
            val now = System.currentTimeMillis()
            val localUserId = DeviceIdentityProvider.getOrCreateLocalUserId(context)
            dao.upsertAccount(
                LocalAccountEntity(
                    localUserId = localUserId,
                    deviceId = DeviceIdentityProvider.getOrCreateDeviceId(context),
                    trialStartedAt = now,
                    accessUntil = now + 14L * 24 * 60 * 60 * 1000,
                    appVersion = BuildConfig.VERSION_NAME,
                    createdAt = now
                )
            )
            dao.insertInstallEvent(
                LocalInstallEventEntity(
                    installId = UUID.randomUUID().toString(),
                    localUserId = localUserId,
                    deviceId = DeviceIdentityProvider.getOrCreateDeviceId(context),
                    appVersion = BuildConfig.VERSION_NAME,
                    versionCode = BuildConfig.VERSION_CODE,
                    isUpgradedInstall = false,
                    installedAt = now
                )
            )
        }
    }

    fun observeAccount(context: Context): Flow<LocalAccountEntity?> = db(context).syncDao().observeAccount()
    fun observePendingCount(context: Context): Flow<Int> = db(context).syncDao().observePendingCount()

    suspend fun syncNow(context: Context): SyncRunResult {
        ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        val pending = dao.getPendingCountDirect()
        // Network dispatch is deliberately deferred until the authenticated server endpoint is configured.
        return SyncRunResult.Success(syncedEventsCount = 0, pendingEventsCount = pending)
    }

    suspend fun updateProfileIdentity(context: Context, displayName: String, contactInfo: String) {
        ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        val current = dao.getAccountDirect() ?: return
        dao.upsertAccount(current.copy(displayName = displayName.trim(), contactInfo = contactInfo.trim()))
        enqueue(context, "PROFILE", current.localUserId, "UPSERT", JSONObject().put("displayName", displayName.trim()).put("contactInfo", contactInfo.trim()).toString())
    }

    suspend fun enqueueWorkerSettings(context: Context, user: String?, value: SalarySettings) = enqueue(context, "WORKER", user, "UPSERT", value.toString())
    suspend fun enqueueTransaction(context: Context, user: String?, value: Transaction, operation: String = "UPSERT") = enqueue(context, "TRANSACTION", user, operation, value.toString())
    suspend fun enqueueLeave(context: Context, user: String?, value: LeaveRecord, operation: String = "UPSERT") = enqueue(context, "LEAVE", user, operation, value.toString())
    suspend fun enqueuePieceType(context: Context, user: String?, value: PieceType, operation: String = "UPSERT") = enqueue(context, "PIECE_TYPE", user, operation, value.toString())
    suspend fun enqueueSalaryHistory(context: Context, user: String?, value: SalaryHistory, operation: String = "UPSERT") = enqueue(context, "SALARY_HISTORY", user, operation, value.toString())
    suspend fun enqueueWorkerDeleted(context: Context, user: String?) = enqueue(context, "WORKER", user, "DELETE", "{}")

    private suspend fun enqueue(context: Context, type: String, user: String?, operation: String, payload: String) {
        ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        dao.enqueue(
            SyncQueueItemEntity(
                eventId = UUID.randomUUID().toString(),
                entityType = type,
                operation = operation,
                localEntityKey = user?.trim().orEmpty().ifBlank { "default" },
                payloadJson = payload
            )
        )
    }

    fun evaluateEffectiveLocalAccess(account: LocalAccountEntity?): String {
        if (account == null) return AccountStatus.TRIAL
        if (account.accountStatus == AccountStatus.SUSPENDED) return AccountStatus.SUSPENDED
        if (account.accountStatus == AccountStatus.ACTIVE) return AccountStatus.ACTIVE
        return if (System.currentTimeMillis() <= account.accessUntil) AccountStatus.TRIAL else AccountStatus.EXPIRED
    }

    fun remainingTrialOrAccessDays(account: LocalAccountEntity?): Long {
        if (account == null) return 0
        val remaining = account.accessUntil - System.currentTimeMillis()
        return if (remaining <= 0) 0 else (remaining + 86_399_999L) / 86_400_000L
    }
}
