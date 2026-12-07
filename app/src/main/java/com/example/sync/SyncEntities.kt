package com.example.sync

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "local_account")
data class LocalAccountEntity(
    @PrimaryKey val id: Int = 1,
    val localUserId: String,
    val supabaseUserId: String? = null,
    val deviceId: String,
    val displayName: String = "",
    val contactInfo: String = "",
    val accountStatus: String = "TRIAL", // TRIAL, ACTIVE, EXPIRED, SUSPENDED
    val trialStartedAt: Long,
    val accessUntil: Long,
    val lastSyncAt: Long? = null,
    val lastServerVerifiedAt: Long? = null,
    val lastElapsedRealtimeMs: Long = 0L,
    val appVersion: String,
    val accountLinked: Boolean = false,
    val initialBackfillDone: Boolean = false,
    val createdAt: Long
)

@Entity(tableName = "install_events_local")
data class LocalInstallEventEntity(
    @PrimaryKey val installId: String,
    val localUserId: String,
    val deviceId: String,
    val appVersion: String,
    val versionCode: Int,
    val isUpgradedInstall: Boolean,
    val installedAt: Long,
    val sentToServer: Boolean = false,
    val sentAt: Long? = null
)

@Entity(
    tableName = "sync_queue",
    indices = [
        Index(value = ["eventId"], unique = true),
        Index(value = ["status", "nextRetryAt"]),
        Index(value = ["entityType", "localEntityKey"])
    ]
)
data class SyncQueueItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val eventId: String,
    val entityType: String, // INSTALL, PROFILE, WORKER, TRANSACTION, SALARY_HISTORY, LEAVE, PIECE_TYPE
    val operation: String, // UPSERT, DELETE
    val localEntityKey: String,
    val payloadJson: String,
    val status: String = SyncQueueStatus.PENDING,
    val retryCount: Int = 0,
    val nextRetryAt: Long = 0L,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val syncedAt: Long? = null
)

object SyncQueueStatus {
    const val PENDING = "PENDING"
    const val IN_FLIGHT = "IN_FLIGHT"
    const val SYNCED = "SYNCED"
    const val FAILED_RETRYABLE = "FAILED_RETRYABLE"
}

object AccountStatus {
    const val TRIAL = "TRIAL"
    const val ACTIVE = "ACTIVE"
    const val EXPIRED = "EXPIRED"
    const val SUSPENDED = "SUSPENDED"
}
