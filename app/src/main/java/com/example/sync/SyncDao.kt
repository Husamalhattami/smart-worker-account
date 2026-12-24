package com.example.sync

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncDao {
    // --- Local Account ---
    @Query("SELECT * FROM local_account WHERE id = 1 LIMIT 1")
    fun observeAccount(): Flow<LocalAccountEntity?>

    @Query("SELECT * FROM local_account WHERE id = 1 LIMIT 1")
    suspend fun getAccountDirect(): LocalAccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccount(account: LocalAccountEntity)

    // --- Install Events ---
    @Query("SELECT * FROM install_events_local ORDER BY installedAt ASC LIMIT 1")
    suspend fun getFirstInstallEvent(): LocalInstallEventEntity?

    @Query("SELECT * FROM install_events_local WHERE sentToServer = 0 ORDER BY installedAt ASC")
    suspend fun getPendingInstallEvents(): List<LocalInstallEventEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertInstallEvent(event: LocalInstallEventEntity)

    @Query("UPDATE install_events_local SET sentToServer = 1, sentAt = :sentAt WHERE installId = :installId")
    suspend fun markInstallEventSent(installId: String, sentAt: Long)

    // --- Sync Queue ---
    @Query("SELECT COUNT(*) FROM sync_queue WHERE status != 'SYNCED'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status != 'SYNCED'")
    suspend fun getPendingCountDirect(): Int

    // Deferred-access rows are intentionally held until the server grants write access.
    // Only PENDING / FAILED_RETRYABLE rows should cause WorkManager to retry.
    @Query("SELECT COUNT(*) FROM sync_queue WHERE status IN ('PENDING', 'FAILED_RETRYABLE')")
    suspend fun getRetryablePendingCountDirect(): Int

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status = 'SYNCED'")
    suspend fun getSyncedCountDirect(): Int

    @Query("SELECT * FROM sync_queue WHERE (status = 'PENDING' OR status = 'FAILED_RETRYABLE') AND nextRetryAt <= :nowMs ORDER BY id ASC LIMIT :limit")
    suspend fun getDispatchableBatch(nowMs: Long, limit: Int = 25): List<SyncQueueItemEntity>

    @Query("SELECT * FROM sync_queue ORDER BY id ASC")
    suspend fun getAllQueueItemsDirect(): List<SyncQueueItemEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(item: SyncQueueItemEntity): Long

    @Query("UPDATE sync_queue SET status = 'PENDING' WHERE status = 'IN_FLIGHT'")
    suspend fun resetInFlightToPending()

    @Query("UPDATE sync_queue SET status = 'IN_FLIGHT' WHERE eventId IN (:eventIds)")
    suspend fun markInFlight(eventIds: List<String>)

    @Query("UPDATE sync_queue SET status = 'SYNCED', syncedAt = :syncedAt, lastError = NULL WHERE eventId IN (:eventIds)")
    suspend fun markSynced(eventIds: List<String>, syncedAt: Long)

    @Query("UPDATE sync_queue SET status = 'FAILED_RETRYABLE', retryCount = retryCount + 1, nextRetryAt = :nextRetryAt, lastError = :error WHERE eventId IN (:eventIds)")
    suspend fun markFailedRetryable(eventIds: List<String>, nextRetryAt: Long, error: String?)

    @Query("UPDATE sync_queue SET status = 'DEFERRED_ACCESS', nextRetryAt = 0, lastError = :error WHERE eventId IN (:eventIds)")
    suspend fun markDeferredAccess(eventIds: List<String>, error: String?)

    @Query("UPDATE sync_queue SET status = 'PENDING', nextRetryAt = 0, lastError = NULL WHERE status = 'DEFERRED_ACCESS'")
    suspend fun requeueDeferredAccessItems(): Int

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status = 'DEFERRED_ACCESS'")
    suspend fun getDeferredAccessCountDirect(): Int

    @Query("DELETE FROM sync_queue WHERE status = 'SYNCED' AND syncedAt IS NOT NULL AND syncedAt < :olderThanMs")
    suspend fun pruneOldSyncedItems(olderThanMs: Long)

    @Query("DELETE FROM sync_queue")
    suspend fun clearAllSyncQueue()

    // --- Cached Subscription Plans & Payments ---
    @Query("SELECT * FROM cached_subscription_plans ORDER BY price ASC")
    fun observePlans(): Flow<List<CachedPlanEntity>>

    @Query("SELECT * FROM cached_subscription_plans ORDER BY price ASC")
    suspend fun getPlansDirect(): List<CachedPlanEntity>

    @Query("DELETE FROM cached_subscription_plans")
    suspend fun clearPlans()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlans(plans: List<CachedPlanEntity>)

    @Query("SELECT * FROM cached_payments ORDER BY createdAt DESC")
    fun observePayments(): Flow<List<CachedPaymentEntity>>

    @Query("SELECT * FROM cached_payments ORDER BY createdAt DESC")
    suspend fun getPaymentsDirect(): List<CachedPaymentEntity>

    @Query("DELETE FROM cached_payments WHERE isSyncedToServer = 1")
    suspend fun clearSyncedPayments()

    @Query("DELETE FROM cached_payments WHERE clientUuid = :clientUuid AND isSyncedToServer = 0")
    suspend fun deleteUnsyncedByClientUuid(clientUuid: String)

    @Query("DELETE FROM cached_payments WHERE clientUuid IN (:clientUuids) AND isSyncedToServer = 0")
    suspend fun deleteUnsyncedByClientUuids(clientUuids: List<String>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPayment(payment: CachedPaymentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPayments(payments: List<CachedPaymentEntity>)
}
