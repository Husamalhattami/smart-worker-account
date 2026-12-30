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
    val email: String = "",
    val phone: String = "",
    val phoneVerified: Boolean = false,
    val phoneVerifiedAt: Long? = null,
    val accountStatus: String = AccountStatus.TRIAL,
    val trialStartedAt: Long,
    val trialEndsAt: Long = 0L,
    val accessUntil: Long,
    val trialOperationsLimit: Int = 20,
    val trialOperationsUsed: Int = 0,
    val graceDays: Int = 3,
    val graceUntil: Long? = null,
    val adminNote: String = "",
    val supportContact: String = "",
    val adminWhatsappNumber: String = "967778383570",
    val transferInstructions: String = "التحويل البنكي / الحوالة: يرجى التحويل وإرسال صورة إيصال الدفع عبر واتساب لإتمام التفعيل بعد مراجعة الأدمن.",
    val activePlanName: String = "",
    val canWrite: Boolean = true,
    val serverTimeOffsetMs: Long = 0L,
    val isAuthenticatedUser: Boolean = false,
    val isAdmin: Boolean = false,
    val lastSyncAt: Long? = null,
    val lastServerVerifiedAt: Long? = null,
    val lastElapsedRealtimeMs: Long = 0L,
    val appVersion: String,
    val accountLinked: Boolean = false,
    val initialBackfillDone: Boolean = false,
    val createdAt: Long,
    val accountTier: String = AccountTier.INDIVIDUAL,
    val maxWorkers: Int = 1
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

@Entity(tableName = "cached_subscription_plans")
data class CachedPlanEntity(
    @PrimaryKey val id: String,
    val code: String,
    val name: String,
    val description: String,
    val billingPeriod: String,
    val price: Double,
    val currency: String,
    val currencyName: String = "",
    val currencySymbol: String = "",
    val durationDays: Int,
    val discountPercent: Double,
    val accountTier: String = AccountTier.INDIVIDUAL,
    val maxWorkers: Int = 1,
    val operationsLimit: Int? = null,
    val features: String = ""
)

@Entity(tableName = "cached_payments")
data class CachedPaymentEntity(
    @PrimaryKey val id: String,
    val clientUuid: String = "",
    val planName: String = "",
    val billingPeriod: String = "MONTHLY",
    val amount: Double,
    val currency: String,
    val currencyName: String = "",
    val currencySymbol: String = "",
    val status: String,
    val provider: String,
    val transferReference: String = "",
    val userNote: String = "",
    val paidAt: Long?,
    val createdAt: Long,
    val failureReason: String,
    val isSyncedToServer: Boolean = true
)

object SyncQueueStatus {
    const val PENDING = "PENDING"
    const val IN_FLIGHT = "IN_FLIGHT"
    const val SYNCED = "SYNCED"
    const val FAILED_RETRYABLE = "FAILED_RETRYABLE"
    const val DEFERRED_ACCESS = "DEFERRED_ACCESS"
}

object PaymentStatus {
    const val PENDING = "PENDING"
    const val PENDING_REVIEW = "PENDING_REVIEW"
    const val APPROVED = "APPROVED"
    const val REJECTED = "REJECTED"
    const val PAID = "PAID"
    const val FAILED = "FAILED"
}

object AccountStatus {
    const val TRIAL = "TRIAL"
    const val ACTIVE = "ACTIVE"
    const val GRACE_PERIOD = "GRACE_PERIOD"
    const val EXPIRED = "EXPIRED"
    const val SUSPENDED = "SUSPENDED"
    const val BLOCKED = "BLOCKED"
    const val PENDING_PAYMENT = "PENDING_PAYMENT"
}

object AccountTier {
    const val INDIVIDUAL = "INDIVIDUAL"
    const val ENTERPRISE = "ENTERPRISE"
}
