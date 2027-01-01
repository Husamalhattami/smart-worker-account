package com.example.sync

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.util.AppErrorFormatter
import com.example.util.SecurePrefsHelper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val expiresAtMs: Long,
    val isAnonymous: Boolean = true,
    val email: String = "",
    val phone: String = ""
)

data class ResolvedOAuthSession(
    val session: SupabaseSession,
    val displayName: String = ""
)

data class ServerPlanDto(
    val id: String,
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

data class ServerPaymentDto(
    val id: String,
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
    val failureReason: String
)

data class ServerAccountStatus(
    val found: Boolean = true,
    val profileId: String = "",
    val localUserId: String = "",
    val displayName: String = "",
    val phone: String = "",
    val phoneVerified: Boolean = false,
    val phoneVerifiedAt: Long? = null,
    val requiresPhoneVerification: Boolean = false,
    val email: String = "",
    val accountStatus: String = AccountStatus.TRIAL,
    val canWrite: Boolean = true,
    val trialStartedAt: Long = 0L,
    val trialEndsAt: Long = 0L,
    val accessUntil: Long = 0L,
    val graceDays: Int = 3,
    val graceUntil: Long? = null,
    val trialOperationsLimit: Int = 20,
    val trialOperationsUsed: Int = 0,
    val adminNote: String = "",
    val supportContact: String = "",
    val adminWhatsappNumber: String = "967778383570",
    val transferInstructions: String = "",
    val activePlanName: String = "",
    val accountTier: String = AccountTier.INDIVIDUAL,
    val maxWorkers: Int = 1,
    val lastBackupAtMs: Long? = null,
    val lastBackupStatus: String = "",
    val lastBackupError: String = "",
    val isAdmin: Boolean = false,
    val plans: List<ServerPlanDto> = emptyList(),
    val recentPayments: List<ServerPaymentDto> = emptyList(),
    val serverNow: Long = System.currentTimeMillis(),
    val ackedEventIds: Set<String> = emptySet(),
    val deferredEventIds: Set<String> = emptySet(),
    val ownerAuthUserId: String = "",
    val linkedAuthUserIds: List<String> = emptyList()
)

data class AdminTrialConfigDto(
    val trialMode: String = "BOTH_FIRST_EXPIRES",
    val defaultTrialDays: Int = 5,
    val defaultOperationsLimit: Int = 20,
    val startTrigger: String = "REGISTRATION",
    val defaultGraceDays: Int = 3,
    val supportContact: String = "",
    val adminWhatsappNumber: String = "967778383570",
    val transferInstructions: String = ""
)

data class AdminDeviceDto(
    val deviceId: String = "",
    val deviceModel: String = "",
    val osVersion: String = "",
    val lastSeenAtMs: Long? = null
)

data class AdminUserDto(
    val id: String,
    val localUserId: String = "",
    val displayName: String = "",
    val phone: String = "",
    val email: String = "",
    val accountStatus: String = AccountStatus.TRIAL,
    val rawStatus: String = AccountStatus.TRIAL,
    val trialStartedAtMs: Long? = null,
    val trialEndsAtMs: Long? = null,
    val accessUntilMs: Long? = null,
    val trialOperationsUsed: Int = 0,
    val trialOperationsLimit: Int? = null,
    val graceDays: Int = 3,
    val adminNote: String = "",
    val appVersion: String = "",
    val lastSyncAtMs: Long? = null,
    val lastLoginAtMs: Long? = null,
    val createdAtMs: Long? = null,
    val accountTier: String = AccountTier.INDIVIDUAL,
    val maxWorkers: Int = 1,
    val workersCount: Int = 0,
    val lastBackupAtMs: Long? = null,
    val lastBackupStatus: String = "",
    val lastBackupError: String = "",
    val pointsBalance: Int = 0,
    val latestPlanName: String = "",
    val latestPlanPeriod: String = "",
    val devices: List<AdminDeviceDto> = emptyList()
)

data class ReopenPeriodResult(
    val ok: Boolean,
    val closureId: String = "",
    val error: String = "",
    val unlockedCount: Int = 0
)

data class PushUserNotificationResult(
    val ok: Boolean,
    val deduped: Boolean = false,
    val error: String = "",
    val retryAfterSeconds: Int = 0,
    val notificationId: String = "",
    val templateVersion: Int? = null
)

data class AdminPlanDto(
    val id: String,
    val code: String,
    val name: String,
    val description: String,
    val billingPeriod: String,
    val price: Double,
    val currency: String,
    val durationDays: Int,
    val discountPercent: Double,
    val isActive: Boolean = true,
    val sortOrder: Int = 0,
    val currencyName: String = "",
    val currencySymbol: String = "",
    val accountTier: String = AccountTier.INDIVIDUAL,
    val maxWorkers: Int = 1,
    val operationsLimit: Int? = null,
    val features: String = ""
)

data class AdminPaymentDto(
    val id: String,
    val clientUuid: String = "",
    val userId: String = "",
    val userName: String = "",
    val userEmail: String = "",
    val userPhone: String = "",
    val planId: String? = null,
    val planName: String = "",
    val billingPeriod: String = "MONTHLY",
    val amount: Double = 0.0,
    val currency: String = MoneyUtils.DEFAULT_CURRENCY_CODE,
    val status: String = PaymentStatus.PENDING_REVIEW,
    val provider: String = "MANUAL_TRANSFER",
    val transferReference: String = "",
    val userNote: String = "",
    val adminRejectionReason: String = "",
    val reviewedAtMs: Long? = null,
    val paidAtMs: Long? = null,
    val createdAtMs: Long? = null,
    val currencyName: String = "",
    val currencySymbol: String = ""
)

data class AdminActionLogDto(
    val id: String,
    val userId: String? = null,
    val userName: String = "",
    val actionType: String = "",
    val oldValueJson: String = "",
    val newValueJson: String = "",
    val reason: String = "",
    val createdAtMs: Long? = null
)

data class AdminWorkerTransactionDto(
    val clientUuid: String = "",
    val type: String = "SPENDING",
    val amount: Double = 0.0,
    val txTimestampMs: Long = 0L,
    val voiceText: String = "",
    val pieceName: String = "",
    val pieceQuantity: Double = 0.0,
    val pieceUnitPrice: Double = 0.0,
    val withSpending: Boolean = true
)

data class AdminWorkerSalaryHistoryDto(
    val clientUuid: String = "",
    val monthlySalary: Double = 0.0,
    val dailyRate: Double = 0.0,
    val effectiveStartDateMs: Long = 0L,
    val note: String = ""
)

data class AdminWorkerLeaveDto(
    val clientUuid: String = "",
    val startDateMs: Long = 0L,
    val endDateMs: Long? = null,
    val reason: String = ""
)

data class AdminWorkerPieceTypeDto(
    val clientUuid: String = "",
    val name: String = "",
    val unitPrice: Double = 0.0
)

data class AdminWorkerAccountDto(
    val id: String = "",
    val userId: String = "",
    val ownerDisplayName: String = "",
    val ownerEmail: String = "",
    val ownerPhone: String = "",
    val ownerLocalUserId: String = "",
    val localWorkerKey: String = "",
    val employeeName: String = "",
    val workMode: String = "MONTHLY",
    val monthlySalary: Double = 0.0,
    val currency: String = "ريال يمني",
    val standardSpendingAmount: Double = 0.0,
    val openingBalance: Double = 0.0,
    val isWorkPaused: Boolean = false,
    val isSuspended: Boolean = false,
    val isArchived: Boolean = false,
    val isDeleted: Boolean = false,
    val updatedAtMs: Long? = null,
    val transactionsCount: Int = 0,
    val transactions: List<AdminWorkerTransactionDto> = emptyList(),
    val salaryHistoriesCount: Int = 0,
    val salaryHistories: List<AdminWorkerSalaryHistoryDto> = emptyList(),
    val leavesCount: Int = 0,
    val leaves: List<AdminWorkerLeaveDto> = emptyList(),
    val pieceTypesCount: Int = 0,
    val pieceTypes: List<AdminWorkerPieceTypeDto> = emptyList()
)

data class AdminReferralDto(
    val id: String = "",
    val referrerProfileId: String = "",
    val referrerName: String = "",
    val referrerEmail: String = "",
    val referrerPhone: String = "",
    val invitedProfileId: String = "",
    val invitedName: String = "",
    val invitedEmail: String = "",
    val invitedPhone: String = "",
    val invitedStatus: String = AccountStatus.TRIAL,
    val invitedTier: String = AccountTier.INDIVIDUAL,
    val invitedAccessUntilMs: Long? = null,
    val invitedCreatedAtMs: Long? = null,
    val invitedPlanName: String = "",
    val inviteCode: String = "",
    val status: String = "PENDING", // PENDING, ELIGIBLE, GRANTED, REJECTED
    val rewardType: String = "DAYS", // DAYS, PLAN, POINTS, OTHER
    val rewardValue: String = "",
    val rewardDays: Int = 0,
    val rewardPlanId: String? = null,
    val rewardPlanName: String = "",
    val pointsGranted: Int = 0,
    val rewardTarget: String = "REFERRER", // REFERRER, INVITED
    val beneficiaryProfileId: String = "",
    val beneficiaryName: String = "",
    val rewardReason: String = "",
    val rewardedBy: String = "",
    val rewardedAtMs: Long? = null,
    val createdAtMs: Long? = null,
    val smsRequestId: String = "",
    val smsRequestKey: String = "",
    val smsStatus: String = "", // "", PENDING, PROCESSING, SENDING, SENT, FAILED, RETRY, REJECTED, CANCELLED
    val smsRecipientPhone: String = "",
    val smsIsAuthorized: Boolean = false,
    val smsSourceApp: String = "",
    val smsAttempts: Int = 0,
    val smsMaxRetries: Int = 3,
    val smsNextRetryAtMs: Long? = null,
    val smsLastError: String = "",
    val smsExternalMessageId: String = "",
    val smsGatewayId: String = "",
    val smsSimInfo: String = "",
    val smsSentAtMs: Long? = null
)

data class AdminRewardSmsRequestDto(
    val id: String = "",
    val requestId: String = "",
    val phone: String = "",
    val recipientName: String = "",
    val rewardType: String = "DAYS",
    val rewardValue: String = "",
    val rewardReason: String = "",
    val rewardDetailsJson: String = "{}",
    val message: String = "",
    val sourceApp: String = "SMART_WORKER_ACCOUNT",
    val isAuthorized: Boolean = false,
    val status: String = "PENDING",
    val retryCount: Int = 0,
    val maxRetries: Int = 3,
    val nextRetryAtMs: Long? = null,
    val errorMessage: String = "",
    val externalMessageId: String = "",
    val gatewayId: String = "",
    val simInfo: String = "",
    val sentAtMs: Long? = null,
    val createdAtMs: Long? = null,
    val updatedAtMs: Long? = null,
    val referralId: String = "",
    val beneficiaryProfileId: String = "",
    val requestedBy: String = ""
)

data class GrantReferralRewardRequest(
    val invitedProfileId: String,
    val rewardType: String = "DAYS",
    val rewardValue: String = "",
    val rewardDays: Int = 0,
    val rewardPlanId: String? = null,
    val rewardPoints: Int = 0,
    val rewardTarget: String = "REFERRER",
    val reason: String,
    val queueSms: Boolean = true
)

data class AdminDashboardSnapshot(
    val trialConfig: AdminTrialConfigDto = AdminTrialConfigDto(),
    val plans: List<AdminPlanDto> = emptyList(),
    val users: List<AdminUserDto> = emptyList(),
    val payments: List<AdminPaymentDto> = emptyList(),
    val adminActions: List<AdminActionLogDto> = emptyList(),
    val workerAccounts: List<AdminWorkerAccountDto> = emptyList(),
    val referrals: List<AdminReferralDto> = emptyList(),
    val rewardSmsRequests: List<AdminRewardSmsRequestDto> = emptyList(),
    val paymentsTotal: Int = 0,
    val actionsTotal: Int = 0,
    val revenueByCurrency: Map<String, Double> = emptyMap(),
    val approvedPaymentsCount: Int = payments.count { it.status == PaymentStatus.APPROVED || it.status == PaymentStatus.PAID }
)

data class CheckoutInitResult(
    val paymentId: String,
    val planId: String,
    val planName: String,
    val amount: Double,
    val currency: String,
    val status: String,
    val provider: String,
    val currencyName: String = "",
    val currencySymbol: String = ""
)

data class ManualPaymentRpcResult(
    val paymentId: String,
    val clientUuid: String,
    val status: String,
    val amount: Double,
    val currency: String,
    val currencyName: String = "",
    val currencySymbol: String = ""
)

data class RecoveredCloudData(
    val found: Boolean,
    val errorMessage: String = "",
    val workers: List<JSONObject> = emptyList(),
    val transactions: List<JSONObject> = emptyList(),
    val salaryHistories: List<JSONObject> = emptyList(),
    val spendingHistories: List<JSONObject> = emptyList(),
    val leaves: List<JSONObject> = emptyList(),
    val pieceTypes: List<JSONObject> = emptyList(),
    val currencies: List<JSONObject> = emptyList(),
    val companySettings: JSONObject? = null,
    val employeeRegistry: JSONObject? = null,
    val accountClosures: List<JSONObject> = emptyList()
)

data class GuestTrialServerDecision(
    val allowed: Boolean,
    val lockedTier: String,
    val startedAtMs: Long,
    val endsAtMs: Long,
    val operationsUsed: Int,
    val operationsLimit: Int,
    val maxWorkers: Int,
    val reason: String = ""
)

data class CloseWorkerPeriodResult(
    val closeUuid: String,
    val alreadyClosed: Boolean = false,
    val rawJson: String = "{}"
)

sealed class TransportCallResult<out T> {
    data class Success<T>(val data: T) : TransportCallResult<T>()
    data class HttpError(val code: Int, val message: String, val isRetryable: Boolean) : TransportCallResult<Nothing>()
    data class NetworkError(val message: String) : TransportCallResult<Nothing>()
    data object NotConfigured : TransportCallResult<Nothing>()
}

interface SupabaseTransport {
    fun isConfigured(): Boolean
    fun getSavedSession(context: Context): SupabaseSession?
    fun clearSession(context: Context)

    suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession>
    suspend fun signUpWithCredentials(
        context: Context,
        emailOrPhone: String,
        password: String,
        displayName: String,
        phone: String
    ): TransportCallResult<SupabaseSession>

    suspend fun signUpWithCredentialsWithReferral(
        context: Context,
        emailOrPhone: String,
        password: String,
        displayName: String,
        phone: String,
        referredByCode: String = ""
    ): TransportCallResult<SupabaseSession> = signUpWithCredentials(
        context = context,
        emailOrPhone = emailOrPhone,
        password = password,
        displayName = displayName,
        phone = phone
    )

    suspend fun signInWithCredentials(
        context: Context,
        emailOrPhone: String,
        password: String
    ): TransportCallResult<SupabaseSession>

    suspend fun sendPhoneOtp(
        context: Context,
        phoneE164: String,
        createUser: Boolean = true,
        templateKey: String = ""
    ): TransportCallResult<Boolean> = TransportCallResult.NotConfigured

    suspend fun fetchMessageTemplates(
        context: Context,
        session: SupabaseSession? = null
    ): TransportCallResult<String> = TransportCallResult.NotConfigured

    suspend fun verifyPhoneOtp(
        context: Context,
        phoneE164: String,
        otpCode: String
    ): TransportCallResult<SupabaseSession> = TransportCallResult.NotConfigured

    suspend fun completePhoneOtpUserProfile(
        context: Context,
        session: SupabaseSession,
        phoneE164: String,
        password: String,
        displayName: String,
        referredByCode: String = ""
    ): TransportCallResult<SupabaseSession> = TransportCallResult.NotConfigured

    suspend fun sendLinkPhoneOtp(
        context: Context,
        session: SupabaseSession,
        phoneE164: String
    ): TransportCallResult<Boolean> = TransportCallResult.NotConfigured

    suspend fun verifyPhoneChangeOtp(
        context: Context,
        phoneE164: String,
        otpCode: String
    ): TransportCallResult<SupabaseSession> = TransportCallResult.NotConfigured

    suspend fun linkCurrentAuthPhoneIdentity(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<ServerAccountStatus> = TransportCallResult.NotConfigured

    suspend fun createPhoneLinkChallenge(
        context: Context,
        session: SupabaseSession,
        phoneE164: String
    ): TransportCallResult<String> = TransportCallResult.NotConfigured

    suspend fun completePhoneLinkChallenge(
        context: Context,
        session: SupabaseSession,
        challengeSecret: String
    ): TransportCallResult<ServerAccountStatus> = TransportCallResult.NotConfigured

    suspend fun sendPasswordResetEmail(
        context: Context,
        email: String
    ): TransportCallResult<Boolean> = TransportCallResult.NotConfigured

    suspend fun updateUserPassword(
        context: Context,
        session: SupabaseSession,
        newPassword: String
    ): TransportCallResult<SupabaseSession> = TransportCallResult.NotConfigured

    suspend fun resolveOAuthSessionFromTokens(
        context: Context,
        accessToken: String,
        refreshToken: String,
        expiresInSeconds: Long = 3600L
    ): TransportCallResult<ResolvedOAuthSession> = TransportCallResult.NotConfigured

    suspend fun exchangeOAuthCodeForSession(
        context: Context,
        authCode: String,
        codeVerifier: String
    ): TransportCallResult<ResolvedOAuthSession> = TransportCallResult.NotConfigured

    suspend fun signInWithGoogleIdToken(
        context: Context,
        idToken: String,
        rawNonce: String
    ): TransportCallResult<ResolvedOAuthSession> = TransportCallResult.NotConfigured

    suspend fun bootstrapOfflineAccount(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        firstInstall: LocalInstallEventEntity?
    ): TransportCallResult<ServerAccountStatus>

    suspend fun processSyncBatch(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        events: List<SyncQueueItemEntity>
    ): TransportCallResult<ServerAccountStatus>

    suspend fun fetchAccountStatus(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity
    ): TransportCallResult<ServerAccountStatus>

    suspend fun fetchPublicPlansAndConfig(
        context: Context
    ): TransportCallResult<ServerAccountStatus> = TransportCallResult.NotConfigured

    suspend fun pullUserCloudData(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<RecoveredCloudData>

    suspend fun allocateEmployeeNumber(
        context: Context,
        session: SupabaseSession,
        profileId: String,
        requestedNumber: Int? = null
    ): TransportCallResult<Int> = TransportCallResult.NotConfigured

    suspend fun claimOrCheckGuestTrial(
        context: Context,
        installIdHash: String,
        accountTier: String
    ): TransportCallResult<GuestTrialServerDecision> = TransportCallResult.NotConfigured

    suspend fun linkGuestTrialInstallToProfile(
        context: Context,
        session: SupabaseSession,
        installIdHash: String,
        accountTier: String
    ): TransportCallResult<GuestTrialServerDecision> = TransportCallResult.NotConfigured

    suspend fun closeWorkerPeriod(
        context: Context,
        session: SupabaseSession,
        localUserId: String,
        deviceId: String,
        localWorkerKey: String,
        closeUuid: String,
        periodStartMs: Long,
        periodEndMs: Long,
        openingBalance: Double,
        closingBalance: Double,
        currency: String,
        workMode: String,
        snapshotJson: JSONObject
    ): TransportCallResult<CloseWorkerPeriodResult> = TransportCallResult.NotConfigured

    suspend fun reopenAccountPeriod(
        context: Context,
        session: SupabaseSession,
        closureId: String,
        reason: String
    ): TransportCallResult<ReopenPeriodResult> = TransportCallResult.NotConfigured

    suspend fun pushUserNotification(
        context: Context,
        session: SupabaseSession,
        templateKey: String,
        title: String,
        body: String,
        templateVars: Map<String, String> = emptyMap(),
        dedupeSeed: String? = null
    ): TransportCallResult<PushUserNotificationResult> = TransportCallResult.NotConfigured

    suspend fun createCheckoutPayment(
        context: Context,
        session: SupabaseSession,
        planId: String,
        provider: String
    ): TransportCallResult<CheckoutInitResult>

    suspend fun submitManualPaymentRequest(
        context: Context,
        session: SupabaseSession,
        clientUuid: String,
        planId: String?,
        planCode: String,
        billingPeriod: String,
        transferReference: String,
        userNote: String
    ): TransportCallResult<ManualPaymentRpcResult>

    suspend fun checkProfileIsAdmin(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<Boolean>

    suspend fun fetchOwnProfileFallback(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<ServerAccountStatus> = TransportCallResult.NotConfigured

    suspend fun ensureOwnProfileFallback(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity
    ): TransportCallResult<ServerAccountStatus> = TransportCallResult.NotConfigured

    suspend fun adminGetDashboardSnapshot(
        context: Context,
        session: SupabaseSession,
        paymentsLimit: Int = 50,
        paymentsOffset: Int = 0,
        actionsLimit: Int = 50,
        actionsOffset: Int = 0
    ): TransportCallResult<AdminDashboardSnapshot>

    suspend fun adminUpdateUserAccess(
        context: Context,
        session: SupabaseSession,
        userId: String,
        accountStatus: String,
        accessUntilMs: Long?,
        trialOperationsLimit: Int?,
        graceDays: Int,
        adminNote: String,
        reason: String
    ): TransportCallResult<Boolean>

    suspend fun adminManualActivateSubscription(
        context: Context,
        session: SupabaseSession,
        userId: String,
        planId: String?,
        customDays: Int?,
        reason: String
    ): TransportCallResult<Boolean>

    suspend fun adminManagePlan(
        context: Context,
        session: SupabaseSession,
        id: String?,
        code: String,
        name: String,
        description: String,
        billingPeriod: String,
        price: Double,
        currency: String,
        durationDays: Int,
        discountPercent: Double,
        isActive: Boolean,
        currencyName: String = "",
        currencySymbol: String = ""
    ): TransportCallResult<Boolean>

    suspend fun adminUpdateTrialConfig(
        context: Context,
        session: SupabaseSession,
        trialMode: String,
        defaultTrialDays: Int,
        defaultOperationsLimit: Int,
        startTrigger: String,
        defaultGraceDays: Int,
        supportContact: String,
        adminWhatsappNumber: String,
        transferInstructions: String
    ): TransportCallResult<Boolean>

    suspend fun adminReviewPayment(
        context: Context,
        session: SupabaseSession,
        paymentId: String,
        decision: String,
        customDays: Int?,
        customExpiresAtMs: Long?,
        rejectionReason: String
    ): TransportCallResult<Boolean>

    suspend fun adminSetWorkerSuspended(
        context: Context,
        session: SupabaseSession,
        workerAccountId: String,
        suspend: Boolean,
        reason: String = ""
    ): TransportCallResult<Boolean> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)

    suspend fun adminUpdateUserTier(
        context: Context,
        session: SupabaseSession,
        userId: String,
        accountTier: String,
        maxWorkers: Int,
        reason: String = ""
    ): TransportCallResult<Boolean> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)

    suspend fun adminGrantReferralReward(
        context: Context,
        session: SupabaseSession,
        request: GrantReferralRewardRequest
    ): TransportCallResult<Boolean> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)

    suspend fun adminRetryRewardSms(
        context: Context,
        session: SupabaseSession,
        smsRequestId: String,
        reason: String = "إعادة محاولة إرسال رسالة المكافأة"
    ): TransportCallResult<Boolean> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)

    suspend fun adminManagePlanExtended(
        context: Context,
        session: SupabaseSession,
        id: String?,
        code: String,
        name: String,
        description: String,
        billingPeriod: String,
        price: Double,
        currency: String,
        durationDays: Int,
        discountPercent: Double,
        isActive: Boolean,
        currencyName: String = "",
        currencySymbol: String = "",
        accountTier: String = AccountTier.INDIVIDUAL,
        maxWorkers: Int = 1,
        operationsLimit: Int? = null,
        features: String = ""
    ): TransportCallResult<Boolean> = adminManagePlan(
        context, session, id, code, name, description, billingPeriod,
        price, currency, durationDays, discountPercent, isActive, currencyName, currencySymbol
    )

    suspend fun uploadCloudBackupBytes(
        context: Context,
        session: SupabaseSession,
        objectPath: String,
        bytes: ByteArray
    ): TransportCallResult<String> = TransportCallResult.NotConfigured

    suspend fun downloadCloudBackupBytes(
        context: Context,
        session: SupabaseSession,
        objectPath: String
    ): TransportCallResult<ByteArray> = TransportCallResult.NotConfigured

    suspend fun listCloudBackupObjects(
        context: Context,
        session: SupabaseSession,
        folderPrefix: String
    ): TransportCallResult<List<String>> = TransportCallResult.NotConfigured

    suspend fun recordCloudBackupMetadata(
        context: Context,
        session: SupabaseSession,
        objectPath: String,
        status: String,
        errorMessage: String,
        sizeBytes: Long,
        backupAtMs: Long
    ): TransportCallResult<Boolean> = TransportCallResult.Success(true)
}

object SupabaseClient : SupabaseTransport {
    private const val TAG_AUTH = "SupabaseAuth"
    private const val TAG_CLOUD_RECOVERY = "CloudRecovery"
    private const val TAG_PLANS_SYNC = "PlansSync"
    private const val AUTH_PREFS = "supabase_auth_prefs"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_USER_EMAIL = "user_email"
    private const val KEY_USER_PHONE = "user_phone"
    private const val KEY_EXPIRES_AT = "expires_at"
    private const val KEY_IS_ANON = "is_anonymous"
    private const val KEY_OAUTH_PKCE_VERIFIER = "oauth_pkce_verifier"
    private const val PLACEHOLDER_KEY = "YOUR_SUPABASE_PUBLISHABLE_KEY"
    const val PHONE_ALIAS_DOMAIN = "@phone.smartworker.app"
    private const val LEGACY_PHONE_ALIAS_DOMAIN = "@smartworker.local"
    const val DEFAULT_OAUTH_REDIRECT_URI = "smartworker://auth/callback"
    const val ANONYMOUS_SIGNIN_DISABLED_CODE = "ANONYMOUS_PROVIDER_DISABLED"

    @Volatile
    private var anonymousSignInDisabled: Boolean = false

    fun isAnonymousSignInDisabledError(code: Int, message: String): Boolean {
        return message.contains("anonymous_provider_disabled", ignoreCase = true) ||
            message.contains("Anonymous sign-ins are disabled", ignoreCase = true) ||
            message.contains(ANONYMOUS_SIGNIN_DISABLED_CODE, ignoreCase = true) ||
            (code == 422 && message.contains("anonymous", ignoreCase = true))
    }

    internal fun resetAnonymousDisabledFlagForTests() {
        anonymousSignInDisabled = false
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private fun baseUrl(): String = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
    private fun publishableKey(): String = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim()

    fun buildGoogleOAuthAuthorizeUrl(redirectUri: String = DEFAULT_OAUTH_REDIRECT_URI): String {
        val base = baseUrl()
        val encodedRedirect = android.net.Uri.encode(redirectUri)
        return "$base/auth/v1/authorize?provider=google&redirect_to=$encodedRedirect&prompt=select_account"
    }

    fun buildGoogleOAuthAuthorizeUrl(
        context: Context,
        redirectUri: String = DEFAULT_OAUTH_REDIRECT_URI
    ): String {
        val verifierBytes = ByteArray(48)
        java.security.SecureRandom().nextBytes(verifierBytes)
        val codeVerifier = android.util.Base64.encodeToString(
            verifierBytes,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        val codeChallenge = android.util.Base64.encodeToString(
            digest,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        val encVerifier = SecurePrefsHelper.encryptSecret(codeVerifier)
        if (encVerifier.isBlank()) {
            Log.e(TAG_AUTH, "buildGoogleOAuthAuthorizeUrl: SecurePrefsHelper failed to encrypt PKCE verifier; clearing stored verifier")
            context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_OAUTH_PKCE_VERIFIER)
                .commit()
        } else {
            context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_OAUTH_PKCE_VERIFIER, encVerifier)
                .commit()
        }
        val base = baseUrl()
        val encodedRedirect = android.net.Uri.encode(redirectUri)
        return "$base/auth/v1/authorize?provider=google&redirect_to=$encodedRedirect" +
            "&code_challenge=$codeChallenge&code_challenge_method=s256&prompt=select_account"
    }

    internal fun consumePkceCodeVerifier(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_OAUTH_PKCE_VERIFIER, null)?.trim().orEmpty()
        prefs.edit().remove(KEY_OAUTH_PKCE_VERIFIER).apply()
        if (raw.isBlank()) return ""
        return SecurePrefsHelper.decryptSecret(raw).trim()
    }

    override fun isConfigured(): Boolean {
        val url = baseUrl()
        val key = publishableKey()
        return url.startsWith("https://") &&
            key.isNotBlank() &&
            key != PLACEHOLDER_KEY &&
            !key.contains("YOUR_SUPABASE")
    }

    internal fun decodeJwtClaims(jwt: String): JSONObject? {
        return try {
            val parts = jwt.trim().split(".")
            if (parts.size < 2) return null
            val payloadBytes = android.util.Base64.decode(
                parts[1],
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
            )
            JSONObject(String(payloadBytes, Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    override fun getSavedSession(context: Context): SupabaseSession? {
        val prefs = context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE)
        val rawToken = prefs.getString(KEY_ACCESS_TOKEN, null)?.trim()
        val rawRefresh = prefs.getString(KEY_REFRESH_TOKEN, null)?.trim()
        val token = SecurePrefsHelper.decryptSecret(rawToken).trim()
        val refresh = SecurePrefsHelper.decryptSecret(rawRefresh).trim()
        val userId = prefs.getString(KEY_USER_ID, null)?.trim()
        val email = prefs.getString(KEY_USER_EMAIL, null)?.trim().orEmpty()
        val phone = prefs.getString(KEY_USER_PHONE, null)?.trim().orEmpty()
        val exp = prefs.getLong(KEY_EXPIRES_AT, 0L)
        val isAnon = prefs.getBoolean(KEY_IS_ANON, true)
        if (!rawToken.isNullOrBlank() && token.isBlank()) {
            Log.e(TAG_AUTH, "getSavedSession: access_token present in prefs (encrypted=${SecurePrefsHelper.isEncryptedSecret(rawToken)}) but failed to decrypt")
        }
        if (!rawRefresh.isNullOrBlank() && refresh.isBlank()) {
            Log.w(TAG_AUTH, "getSavedSession: refresh_token present in prefs (encrypted=${SecurePrefsHelper.isEncryptedSecret(rawRefresh)}) but failed to decrypt")
        }
        if (token.isBlank() || userId.isNullOrBlank()) return null
        if (refresh.isBlank() && isAnon) return null
        val session = SupabaseSession(
            accessToken = token,
            refreshToken = refresh,
            userId = userId,
            expiresAtMs = exp,
            isAnonymous = isAnon,
            email = email,
            phone = phone
        )
        val needsTokenMigration = !rawToken.isNullOrBlank() && !SecurePrefsHelper.isEncryptedSecret(rawToken)
        val needsRefreshMigration = !rawRefresh.isNullOrBlank() && !SecurePrefsHelper.isEncryptedSecret(rawRefresh)
        if (needsTokenMigration || needsRefreshMigration) {
            saveSession(context, session)
        }
        return session
    }

    internal fun saveSession(context: Context, session: SupabaseSession) {
        val claims = if (session.accessToken.isNotBlank()) decodeJwtClaims(session.accessToken) else null
        val resolvedEmail = session.email.trim()
            .ifBlank { claims?.optString("email", "")?.trim().orEmpty() }
        val resolvedPhone = session.phone.trim()
            .ifBlank { claims?.optString("phone", "")?.trim().orEmpty() }
        val encAccess = SecurePrefsHelper.encryptSecret(session.accessToken)
        val encRefresh = if (session.refreshToken.isNotBlank()) SecurePrefsHelper.encryptSecret(session.refreshToken) else ""
        if (session.accessToken.isNotBlank() && encAccess.isBlank()) {
            Log.e(TAG_AUTH, "saveSession aborted: AndroidKeyStore unavailable; clearing stored session so user must re-login")
            clearSession(context)
            return
        }
        val committed = context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ACCESS_TOKEN, encAccess)
            .putString(KEY_REFRESH_TOKEN, encRefresh)
            .putString(KEY_USER_ID, session.userId)
            .putString(KEY_USER_EMAIL, resolvedEmail)
            .putString(KEY_USER_PHONE, resolvedPhone)
            .putLong(KEY_EXPIRES_AT, session.expiresAtMs)
            .putBoolean(KEY_IS_ANON, session.isAnonymous)
            .commit()
        val roundTripOk = SecurePrefsHelper.decryptSecret(encAccess).isNotBlank()
        Log.d(
            TAG_AUTH,
            "saveSession: userId=${session.userId}, isAnon=${session.isAnonymous}, hasEmail=${resolvedEmail.isNotBlank()}, hasPhone=${resolvedPhone.isNotBlank()}, encrypted=${SecurePrefsHelper.isEncryptedSecret(encAccess)}, committed=$committed, roundTripOk=$roundTripOk"
        )
    }

    override fun clearSession(context: Context) {
        context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun normalizeDigitsAndStripBidi(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                '\u200E', '\u200F', '\u202A', '\u202B', '\u202C', '\u202D', '\u202E',
                '\u2066', '\u2067', '\u2068', '\u2069', '\uFEFF', '\u061C' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    fun isSyntheticPhoneEmail(email: String?): Boolean {
        val lower = email.orEmpty().trim().lowercase()
        return lower.endsWith(PHONE_ALIAS_DOMAIN) || lower.endsWith(LEGACY_PHONE_ALIAS_DOMAIN)
    }

    fun isValidAuthContact(emailOrPhone: String): Boolean {
        val cleaned = normalizeDigitsAndStripBidi(emailOrPhone)
        return if (cleaned.contains("@")) {
            val compactEmail = cleaned.replace(" ", "")
            Regex("""^[^@\s]+@[^@\s]+\.[^@\s]+$""").matches(compactEmail)
        } else {
            val hasLetters = cleaned.any { it.isLetter() }
            val digitsCount = cleaned.replace(Regex("[^0-9]"), "").length
            !hasLetters && digitsCount in 7..15
        }
    }

    fun normalizeAuthEmail(emailOrPhone: String): Pair<String, String> {
        val cleaned = normalizeDigitsAndStripBidi(emailOrPhone)
        return if (cleaned.contains("@")) {
            cleaned.replace(" ", "").lowercase() to ""
        } else {
            val rawDigits = cleaned.replace(Regex("[^0-9+]"), "")
            val hasLeadingPlus = rawDigits.startsWith("+")
            val asciiDigits = rawDigits.replace("+", "")
            if (asciiDigits.isBlank()) {
                return "" to cleaned
            }
            val withoutDoubleZero = if (!hasLeadingPlus && asciiDigits.startsWith("00") && asciiDigits.length >= 9) {
                asciiDigits.drop(2)
            } else {
                asciiDigits
            }
            val canonicalPhone = when {
                withoutDoubleZero.length == 9 && withoutDoubleZero.startsWith("7") -> "+967$withoutDoubleZero"
                withoutDoubleZero.length == 10 && withoutDoubleZero.startsWith("07") -> "+967${withoutDoubleZero.drop(1)}"
                withoutDoubleZero.length == 12 && withoutDoubleZero.startsWith("9677") -> "+$withoutDoubleZero"
                hasLeadingPlus || (!hasLeadingPlus && asciiDigits.startsWith("00") && asciiDigits.length >= 9) -> "+$withoutDoubleZero"
                else -> asciiDigits
            }
            val safeDigits = canonicalPhone.replace("+", "")
            "user_${safeDigits}$PHONE_ALIAS_DOMAIN" to canonicalPhone
        }
    }

    internal fun buildLegacyPhoneSignInAliases(emailOrPhone: String, primaryEmail: String): List<String> {
        val cleaned = normalizeDigitsAndStripBidi(emailOrPhone)
        if (cleaned.contains("@")) return emptyList()
        val rawDigits = cleaned.replace(Regex("[^0-9+]"), "")
        val hasLeadingPlus = rawDigits.startsWith("+")
        val asciiDigits = rawDigits.replace("+", "")
        if (asciiDigits.isBlank()) return emptyList()
        val (_, canonicalPhone) = normalizeAuthEmail(emailOrPhone)
        val canonicalDigits = canonicalPhone.removePrefix("+")
        val rawWithPlusTag = if (hasLeadingPlus) "plus$asciiDigits" else asciiDigits
        val candidates = linkedSetOf(
            "user_${asciiDigits}$PHONE_ALIAS_DOMAIN",
            "user_${rawWithPlusTag}$LEGACY_PHONE_ALIAS_DOMAIN",
            "user_${asciiDigits}$LEGACY_PHONE_ALIAS_DOMAIN",
            "user_${canonicalDigits}$LEGACY_PHONE_ALIAS_DOMAIN",
            "user_plus${canonicalDigits}$LEGACY_PHONE_ALIAS_DOMAIN"
        )
        candidates.remove(primaryEmail.lowercase())
        return candidates.toList()
    }

    override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val existing = getSavedSession(context)
        val now = System.currentTimeMillis()
        if (existing != null && existing.expiresAtMs > now + 60_000L) {
            return TransportCallResult.Success(existing)
        }
        if (existing != null) {
            if (existing.refreshToken.isBlank()) {
                if (!existing.isAnonymous) {
                    return TransportCallResult.HttpError(
                        code = 401,
                        message = "REAUTH_REQUIRED: انتهت جلسة الحساب، يرجى إعادة تسجيل الدخول",
                        isRetryable = false
                    )
                }
            } else {
                val refreshed = refreshSession(context, existing.refreshToken)
                if (refreshed is TransportCallResult.Success) return refreshed
                // Authenticated non-anonymous sessions MUST NOT be silently downgraded to an anonymous session
                if (!existing.isAnonymous) {
                    return when (refreshed) {
                        is TransportCallResult.HttpError -> TransportCallResult.HttpError(
                            code = refreshed.code,
                            message = "REAUTH_REQUIRED: انتهت جلسة الحساب، يرجى إعادة تسجيل الدخول",
                            isRetryable = false
                        )
                        is TransportCallResult.NetworkError -> refreshed
                        TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
                        is TransportCallResult.Success -> refreshed
                    }
                }
            }
        }
        if (anonymousSignInDisabled) {
            return TransportCallResult.HttpError(
                code = 422,
                message = "$ANONYMOUS_SIGNIN_DISABLED_CODE: Anonymous sign-ins are disabled",
                isRetryable = false
            )
        }
        return signInAnonymously(context)
    }

    private fun parseAuthSession(bodyStr: String, defaultAnon: Boolean): SupabaseSession? {
        val obj = JSONObject(bodyStr)
        val access = obj.optString("access_token", "")
        val refresh = obj.optString("refresh_token", "")
        val expiresIn = obj.optLong("expires_in", 3600L)
        val userObj = obj.optJSONObject("user")
        val claims = if (access.isNotBlank()) decodeJwtClaims(access) else null
        val userId = userObj?.optString("id", "")?.trim()
            ?.ifBlank { claims?.optString("sub", "")?.trim() }
            .orEmpty()
        val isAnon = userObj?.optBoolean("is_anonymous", defaultAnon) ?: defaultAnon
        val email = userObj?.optString("email", "")?.trim()
            ?.ifBlank { obj.optString("email", "").trim() }
            ?.ifBlank { claims?.optString("email", "")?.trim() }
            .orEmpty()
        val phone = userObj?.optString("phone", "")?.trim()
            ?.ifBlank { obj.optString("phone", "").trim() }
            ?.ifBlank { claims?.optString("phone", "")?.trim() }
            .orEmpty()
        if (access.isBlank() || refresh.isBlank() || userId.isBlank()) return null
        return SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            userId = userId,
            expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
            isAnonymous = isAnon,
            email = email,
            phone = phone
        )
    }

    private fun signInAnonymously(context: Context): TransportCallResult<SupabaseSession> {
        return try {
            val body = JSONObject().put("data", JSONObject()).toString().toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/signup")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    if (isAnonymousSignInDisabledError(resp.code, text)) {
                        anonymousSignInDisabled = true
                        return TransportCallResult.HttpError(
                            resp.code,
                            "$ANONYMOUS_SIGNIN_DISABLED_CODE: $text",
                            isRetryable = false
                        )
                    }
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val session = parseAuthSession(text, defaultAnon = true)
                    ?: return TransportCallResult.HttpError(500, "Missing session payload", true)
                saveSession(context, session)
                TransportCallResult.Success(session)
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun sanitizeAuthBodyForLog(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return "<empty>"
        return try {
            val obj = JSONObject(trimmed)
            val parts = listOfNotNull(
                obj.optString("code", "").takeIf { it.isNotBlank() }?.let { "code=$it" },
                obj.optString("error_code", "").takeIf { it.isNotBlank() }?.let { "error_code=$it" },
                obj.optString("error", "").takeIf { it.isNotBlank() }?.let { "error=$it" },
                obj.optString("msg", "").takeIf { it.isNotBlank() }?.let { "msg=$it" },
                obj.optString("error_description", "").takeIf { it.isNotBlank() }?.let { "desc=$it" },
                obj.optString("message", "").takeIf { it.isNotBlank() }?.let { "message=$it" }
            )
            if (parts.isNotEmpty()) parts.joinToString(", ") else "json_keys=${obj.keys().asSequence().toList()}"
        } catch (_: Exception) {
            trimmed.take(180)
        }
    }

    private fun refreshSession(context: Context, refreshToken: String): TransportCallResult<SupabaseSession> {
        return try {
            val body = JSONObject().put("refresh_token", refreshToken).toString().toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/token?grant_type=refresh_token")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "refreshSession HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val session = parseAuthSession(text, defaultAnon = false)
                    ?: run {
                        Log.e(TAG_AUTH, "refreshSession failed: missing session fields in HTTP ${resp.code} response")
                        return TransportCallResult.HttpError(500, "Invalid refresh payload", true)
                    }
                saveSession(context, session)
                TransportCallResult.Success(session)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "refreshSession NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun signUpWithCredentials(
        context: Context,
        emailOrPhone: String,
        password: String,
        displayName: String,
        phone: String
    ): TransportCallResult<SupabaseSession> = signUpWithCredentialsWithReferral(
        context = context,
        emailOrPhone = emailOrPhone,
        password = password,
        displayName = displayName,
        phone = phone,
        referredByCode = ""
    )

    override suspend fun signUpWithCredentialsWithReferral(
        context: Context,
        emailOrPhone: String,
        password: String,
        displayName: String,
        phone: String,
        referredByCode: String
    ): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        if (!isValidAuthContact(emailOrPhone)) {
            return TransportCallResult.HttpError(
                code = 400,
                message = if (emailOrPhone.contains("@")) {
                    "INVALID_EMAIL_FORMAT: يرجى إدخال بريد إلكتروني صحيح"
                } else {
                    "INVALID_PHONE_FORMAT: يرجى إدخال رقم جوال صحيح (7 أرقام على الأقل)"
                },
                isRetryable = false
            )
        }
        val (resolvedEmail, extractedPhone) = normalizeAuthEmail(emailOrPhone)
        val normalizedPhoneArg = normalizeDigitsAndStripBidi(phone)
        val finalPhone = normalizedPhoneArg.ifBlank { extractedPhone }
        val normalizedRef = com.example.util.InviteReferralHelper.normalizeCode(referredByCode)
        val meta = JSONObject()
            .put("display_name", displayName.trim())
            .put("phone", finalPhone.trim())
            .apply {
                if (normalizedRef.isNotBlank()) {
                    put("referred_by_code", normalizedRef)
                }
            }

        return try {
            val existing = getSavedSession(context)
            val appPrefs = context.applicationContext.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            val recordedOwnerId = appPrefs.getString(SyncManager.KEY_CLOUD_OWNER_USER_ID, null)?.trim()
            val canUpgradeExistingAnon = existing != null &&
                existing.isAnonymous &&
                (recordedOwnerId.isNullOrBlank() || recordedOwnerId == existing.userId)
            // Only upgrade an active anonymous trial session belonging to the current fresh device owner.
            if (canUpgradeExistingAnon) {
                val upgradePayload = JSONObject()
                    .put("email", resolvedEmail)
                    .put("password", password)
                    .put("data", meta)
                    .toString()
                    .toRequestBody(jsonMediaType)
                val upgradeReq = Request.Builder()
                    .url("${baseUrl()}/auth/v1/user")
                    .addHeader("apikey", publishableKey())
                    .addHeader("Authorization", "Bearer ${existing.accessToken}")
                    .addHeader("Content-Type", "application/json")
                    .put(upgradePayload)
                    .build()
                httpClient.newCall(upgradeReq).execute().use { resp ->
                    val upgradeBody = resp.body?.string().orEmpty()
                    if (resp.isSuccessful) {
                        val signed = signInWithCredentials(context, resolvedEmail, password)
                        if (signed is TransportCallResult.Success) return signed
                        val updated = existing.copy(isAnonymous = false, email = resolvedEmail)
                        saveSession(context, updated)
                        return TransportCallResult.Success(updated)
                    } else {
                        Log.w(TAG_AUTH, "Anonymous upgrade PUT /auth/v1/user failed: status=${resp.code}, detail=${sanitizeAuthBodyForLog(upgradeBody)}")
                    }
                }
            }

            val payload = JSONObject()
                .put("email", resolvedEmail)
                .put("password", password)
                .put("data", meta)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/signup")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "signUpWithCredentials HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500)
                }
                val session = parseAuthSession(text, defaultAnon = false)
                if (session == null) {
                    val obj = try { JSONObject(text) } catch (_: Exception) { null }
                    val pendingConfirmation = obj != null &&
                        (obj.has("confirmation_sent_at") || obj.has("id") || obj.optJSONObject("user") != null)
                    Log.w(TAG_AUTH, "signUpWithCredentials HTTP ${resp.code} without session (pendingEmailConfirmation=$pendingConfirmation)")
                    return if (pendingConfirmation) {
                        TransportCallResult.HttpError(
                            200,
                            "EMAIL_CONFIRMATION_REQUIRED: يرجى تأكيد البريد الإلكتروني أولاً ثم تسجيل الدخول",
                            false
                        )
                    } else {
                        TransportCallResult.HttpError(400, "تحقق من البريد أو كلمة المرور", false)
                    }
                }
                saveSession(context, session)
                TransportCallResult.Success(session)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "signUpWithCredentials NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun signInWithCredentials(
        context: Context,
        emailOrPhone: String,
        password: String
    ): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) {
            Log.e(TAG_AUTH, "signInWithCredentials aborted: Supabase not configured")
            return TransportCallResult.NotConfigured
        }
        if (!isValidAuthContact(emailOrPhone)) {
            return TransportCallResult.HttpError(
                code = 400,
                message = if (emailOrPhone.contains("@")) {
                    "INVALID_EMAIL_FORMAT: يرجى إدخال بريد إلكتروني صحيح"
                } else {
                    "INVALID_PHONE_FORMAT: يرجى إدخال رقم جوال صحيح (7 أرقام على الأقل)"
                },
                isRetryable = false
            )
        }
        val (resolvedEmail, canonicalPhone) = normalizeAuthEmail(emailOrPhone)
        val isPhoneLogin = !emailOrPhone.contains("@")
        val isPhoneAlias = isSyntheticPhoneEmail(resolvedEmail)
        Log.d(TAG_AUTH, "signInWithCredentials start: host=${baseUrl()}, isPhoneLogin=$isPhoneLogin, isPhoneAlias=$isPhoneAlias")

        // For phone logins, try real Supabase Phone + Password auth first (OTP-verified users),
        // then fall back seamlessly to synthetic-email phone accounts and legacy aliases.
        if (isPhoneLogin && canonicalPhone.isNotBlank()) {
            val nativePhoneRes = executePhonePasswordGrantSignIn(context, canonicalPhone, password)
            if (nativePhoneRes is TransportCallResult.Success) {
                Log.d(TAG_AUTH, "signInWithCredentials matched native Supabase phone user cleanly")
                return nativePhoneRes
            }
            if (nativePhoneRes is TransportCallResult.NetworkError) {
                return nativePhoneRes
            }
        }

        val primary = executePasswordGrantSignIn(context, resolvedEmail, password)
        if (primary is TransportCallResult.HttpError && isPhoneAlias && primary.code == 400) {
            for (legacyAlias in buildLegacyPhoneSignInAliases(emailOrPhone, resolvedEmail)) {
                val retry = executePasswordGrantSignIn(context, legacyAlias, password)
                if (retry is TransportCallResult.Success) {
                    Log.i(TAG_AUTH, "signInWithCredentials matched legacy phone alias cleanly")
                    return retry
                }
            }
        }
        return primary
    }

    private fun executePhonePasswordGrantSignIn(
        context: Context,
        phoneE164: String,
        password: String
    ): TransportCallResult<SupabaseSession> {
        return try {
            val payload = JSONObject()
                .put("phone", phoneE164.trim())
                .put("password", password)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/token?grant_type=password")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.w(TAG_AUTH, "executePhonePasswordGrantSignIn HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val session = parseAuthSession(text, defaultAnon = false)
                    ?: return TransportCallResult.HttpError(401, "بيانات الدخول غير صحيحة", false)
                val normalizedSession = if (session.phone.isBlank()) session.copy(phone = phoneE164.trim()) else session
                saveSession(context, normalizedSession)
                TransportCallResult.Success(normalizedSession)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "executePhonePasswordGrantSignIn NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun sendPhoneOtp(
        context: Context,
        phoneE164: String,
        createUser: Boolean,
        templateKey: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanPhone = normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        if (cleanPhone.isBlank()) {
            return TransportCallResult.HttpError(400, "INVALID_PHONE_FORMAT: يرجى إدخال رقم هاتف صحيح", false)
        }
        val cleanTemplateKey = templateKey.trim().uppercase()
        return try {
            val payload = JSONObject()
                .put("phone", cleanPhone)
                .put("create_user", createUser)
                .put("channel", "sms")
                .apply {
                    if (createUser && cleanTemplateKey.isNotBlank()) {
                        put("data", JSONObject().put("otp_template_key", cleanTemplateKey))
                    }
                }
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/otp")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .apply {
                    if (cleanTemplateKey.isNotBlank()) {
                        addHeader("x-otp-template-key", cleanTemplateKey)
                    }
                }
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "sendPhoneOtp HttpError: status=${resp.code}, templateKey=$cleanTemplateKey, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                Log.d(TAG_AUTH, "sendPhoneOtp succeeded via Supabase SMS hook/gateway (templateKey=${cleanTemplateKey.ifBlank { "default" }})")
                TransportCallResult.Success(true)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "sendPhoneOtp NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun fetchMessageTemplates(
        context: Context,
        session: SupabaseSession?
    ): TransportCallResult<String> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val apiKey = publishableKey()
        val bearer = session?.accessToken?.takeIf { it.isNotBlank() }
            ?: apiKey.takeIf { it.startsWith("eyJ") }
        val url = "${baseUrl()}/rest/v1/message_templates?select=*&is_active=eq.true&order=template_key.asc"
        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .addHeader("apikey", apiKey)
                .addHeader("Accept", "application/json")
                .get()
            if (!bearer.isNullOrBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer $bearer")
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.w(TAG_AUTH, "fetchMessageTemplates HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                TransportCallResult.Success(text)
            }
        } catch (e: Exception) {
            Log.w(TAG_AUTH, "fetchMessageTemplates NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun verifyPhoneOtp(
        context: Context,
        phoneE164: String,
        otpCode: String
    ): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanPhone = normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val cleanOtp = normalizeDigitsAndStripBidi(otpCode).replace(Regex("[^0-9]"), "")
        if (cleanPhone.isBlank() || cleanOtp.length < 4) {
            return TransportCallResult.HttpError(400, "INVALID_OTP_FORMAT: يرجى إدخال رمز التحقق الصحيح", false)
        }
        return try {
            val payload = JSONObject()
                .put("phone", cleanPhone)
                .put("token", cleanOtp)
                .put("type", "sms")
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/verify")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "verifyPhoneOtp HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val session = parseAuthSession(text, defaultAnon = false)
                    ?: return TransportCallResult.HttpError(401, "تعذر التحقق من رمز SMS، حاول مرة أخرى", false)
                val normalized = if (session.phone.isBlank()) session.copy(phone = cleanPhone) else session
                saveSession(context, normalized)
                Log.d(TAG_AUTH, "verifyPhoneOtp succeeded: userId=${normalized.userId}")
                TransportCallResult.Success(normalized)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "verifyPhoneOtp NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun completePhoneOtpUserProfile(
        context: Context,
        session: SupabaseSession,
        phoneE164: String,
        password: String,
        displayName: String,
        referredByCode: String
    ): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanPhone = normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val normalizedRef = com.example.util.InviteReferralHelper.normalizeCode(referredByCode)
        val meta = JSONObject()
            .put("display_name", displayName.trim())
            .put("phone", cleanPhone)
            .apply {
                if (normalizedRef.isNotBlank()) {
                    put("referred_by_code", normalizedRef)
                }
            }
        return try {
            val payload = JSONObject()
                .put("password", password)
                .put("data", meta)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/user")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", "application/json")
                .put(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "completePhoneOtpUserProfile HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
            }
            // Verify password grant immediately so multi-device login with phone+password is guaranteed
            val passwordLogin = executePhonePasswordGrantSignIn(context, cleanPhone, password)
            if (passwordLogin is TransportCallResult.Success) {
                return passwordLogin
            }
            val updatedSession = session.copy(isAnonymous = false, phone = cleanPhone)
            saveSession(context, updatedSession)
            TransportCallResult.Success(updatedSession)
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "completePhoneOtpUserProfile NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun sendLinkPhoneOtp(
        context: Context,
        session: SupabaseSession,
        phoneE164: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanPhone = normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        if (!cleanPhone.matches(Regex("^\\+967(70|71|73|77|78)[0-9]{7}$"))) {
            return TransportCallResult.HttpError(
                400,
                "INVALID_YEMEN_PHONE: يُقبل فقط رقم هاتف يمني صحيح بمفتاح الدولة +967",
                false
            )
        }
        return try {
            val payload = JSONObject()
                .put("phone", cleanPhone)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/user")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", "application/json")
                .put(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.w(TAG_AUTH, "sendLinkPhoneOtp HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                Log.d(TAG_AUTH, "sendLinkPhoneOtp succeeded (phone_change OTP sent)")
                TransportCallResult.Success(true)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "sendLinkPhoneOtp NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun verifyPhoneChangeOtp(
        context: Context,
        phoneE164: String,
        otpCode: String
    ): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanPhone = normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val cleanOtp = normalizeDigitsAndStripBidi(otpCode).replace(Regex("[^0-9]"), "")
        if (cleanPhone.isBlank() || cleanOtp.length < 4) {
            return TransportCallResult.HttpError(400, "INVALID_OTP_FORMAT: يرجى إدخال رمز التحقق الصحيح", false)
        }
        return try {
            val payload = JSONObject()
                .put("phone", cleanPhone)
                .put("token", cleanOtp)
                .put("type", "phone_change")
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/verify")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "verifyPhoneChangeOtp HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val parsed = parseAuthSession(text, defaultAnon = false)
                val fallbackExisting = getSavedSession(context)?.copy(
                    phone = cleanPhone,
                    isAnonymous = false
                )
                val session = when {
                    parsed != null -> if (parsed.phone.isBlank()) parsed.copy(phone = cleanPhone) else parsed
                    fallbackExisting != null -> fallbackExisting
                    else -> return TransportCallResult.HttpError(401, "تعذر إتمام التحقق من رقم الهاتف", false)
                }
                saveSession(context, session)
                Log.d(TAG_AUTH, "verifyPhoneChangeOtp succeeded: userId=${session.userId}")
                TransportCallResult.Success(session)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "verifyPhoneChangeOtp NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun linkCurrentAuthPhoneIdentity(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<ServerAccountStatus> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        return when (val res = callRpc(session, "link_current_auth_phone_identity", JSONObject())) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseAccountStatus(res.data))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun createPhoneLinkChallenge(
        context: Context,
        session: SupabaseSession,
        phoneE164: String
    ): TransportCallResult<String> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanPhone = normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val params = JSONObject().put("p_phone", cleanPhone)
        return when (val res = callRpc(session, "create_phone_link_challenge", params)) {
            is TransportCallResult.Success -> {
                val secret = res.data.optString("challenge_secret", "").trim()
                if (secret.isBlank()) {
                    TransportCallResult.HttpError(500, "Missing challenge_secret from create_phone_link_challenge", false)
                } else {
                    TransportCallResult.Success(secret)
                }
            }
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun completePhoneLinkChallenge(
        context: Context,
        session: SupabaseSession,
        challengeSecret: String
    ): TransportCallResult<ServerAccountStatus> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val params = JSONObject().put("p_challenge_secret", challengeSecret.trim())
        return when (val res = callRpc(session, "complete_phone_link_challenge", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseAccountStatus(res.data))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun sendPasswordResetEmail(
        context: Context,
        email: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanEmail = normalizeDigitsAndStripBidi(email).replace(" ", "").lowercase()
        if (!isValidAuthContact(cleanEmail) || !cleanEmail.contains("@")) {
            return TransportCallResult.HttpError(400, "INVALID_EMAIL_FORMAT: يرجى إدخال بريد إلكتروني صحيح", false)
        }
        return try {
            val payload = JSONObject()
                .put("email", cleanEmail)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/recover")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "sendPasswordResetEmail HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                Log.d(TAG_AUTH, "sendPasswordResetEmail succeeded")
                TransportCallResult.Success(true)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "sendPasswordResetEmail NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun updateUserPassword(
        context: Context,
        session: SupabaseSession,
        newPassword: String
    ): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        if (newPassword.length < 6) {
            return TransportCallResult.HttpError(400, "weak_password: كلمة المرور يجب أن تكون 6 أحرف على الأقل", false)
        }
        return try {
            val payload = JSONObject()
                .put("password", newPassword)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/user")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", "application/json")
                .put(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "updateUserPassword HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
            }
            val updated = session.copy(isAnonymous = false)
            saveSession(context, updated)
            Log.d(TAG_AUTH, "updateUserPassword succeeded for userId=${updated.userId}")
            TransportCallResult.Success(updated)
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "updateUserPassword NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun executePasswordGrantSignIn(
        context: Context,
        loginEmail: String,
        password: String
    ): TransportCallResult<SupabaseSession> {
        return try {
            val payload = JSONObject()
                .put("email", loginEmail)
                .put("password", password)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/token?grant_type=password")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "signInWithCredentials HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val session = parseAuthSession(text, defaultAnon = false)
                if (session == null) {
                    Log.e(TAG_AUTH, "signInWithCredentials HTTP ${resp.code} missing required session fields")
                    return TransportCallResult.HttpError(401, "بيانات الدخول غير صحيحة", false)
                }
                saveSession(context, session)
                Log.d(TAG_AUTH, "signInWithCredentials success: userId=${session.userId}, isAnon=${session.isAnonymous}")
                TransportCallResult.Success(session)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "signInWithCredentials NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun resolveOAuthSessionFromTokens(
        context: Context,
        accessToken: String,
        refreshToken: String,
        expiresInSeconds: Long
    ): TransportCallResult<ResolvedOAuthSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanAccess = accessToken.trim()
        val cleanRefresh = refreshToken.trim()
        if (cleanAccess.isBlank()) {
            return TransportCallResult.HttpError(400, "رمز الوصول من Google غير موجود", false)
        }
        return try {
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/user")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer $cleanAccess")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "resolveOAuthSessionFromTokens HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(
                        resp.code,
                        text.ifBlank { "HTTP ${resp.code}" },
                        resp.code >= 500 || resp.code == 429
                    )
                }
                val userObj = JSONObject(text)
                val claims = decodeJwtClaims(cleanAccess)
                val userId = userObj.optString("id", "").trim()
                    .ifBlank { claims?.optString("sub", "")?.trim().orEmpty() }
                if (userId.isBlank()) {
                    Log.e(TAG_AUTH, "resolveOAuthSessionFromTokens failed: blank userId")
                    return TransportCallResult.HttpError(401, "تعذر التحقق من معرف المستخدم من الخادم", false)
                }
                val email = userObj.optString("email", "").trim().lowercase()
                    .ifBlank { claims?.optString("email", "")?.trim()?.lowercase().orEmpty() }
                val meta = userObj.optJSONObject("user_metadata")
                val displayName = meta?.optString("full_name", "")?.trim()
                    ?.ifBlank { meta.optString("name", "").trim() }
                    ?.ifBlank { meta.optString("display_name", "").trim() }
                    .orEmpty()
                val safeExpiresSec = expiresInSeconds.coerceAtLeast(60L)
                val session = SupabaseSession(
                    accessToken = cleanAccess,
                    refreshToken = cleanRefresh,
                    userId = userId,
                    expiresAtMs = System.currentTimeMillis() + safeExpiresSec * 1000L,
                    isAnonymous = userObj.optBoolean("is_anonymous", false),
                    email = email
                )
                saveSession(context, session)
                Log.d(TAG_AUTH, "resolveOAuthSessionFromTokens succeeded: userId=$userId")
                TransportCallResult.Success(ResolvedOAuthSession(session = session, displayName = displayName))
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "resolveOAuthSessionFromTokens NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun exchangeOAuthCodeForSession(
        context: Context,
        authCode: String,
        codeVerifier: String
    ): TransportCallResult<ResolvedOAuthSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanCode = authCode.trim()
        val cleanVerifier = codeVerifier.trim()
        if (cleanCode.isBlank() || cleanVerifier.isBlank()) {
            return TransportCallResult.HttpError(400, "رمز التفويض أو محقق PKCE غير موجود", false)
        }
        return try {
            Log.d(TAG_AUTH, "exchangeOAuthCodeForSession start (pkce)")
            val bodyJson = JSONObject()
                .put("auth_code", cleanCode)
                .put("code_verifier", cleanVerifier)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/token?grant_type=pkce")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "exchangeOAuthCodeForSession HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(
                        resp.code,
                        text.ifBlank { "HTTP ${resp.code}" },
                        resp.code >= 500 || resp.code == 429
                    )
                }
                val session = parseAuthSession(text, defaultAnon = false)
                if (session == null) {
                    Log.e(TAG_AUTH, "exchangeOAuthCodeForSession parseAuthSession returned null")
                    return TransportCallResult.HttpError(401, "تعذر إنشاء جلسة Google بعد تبادل الرمز", false)
                }
                saveSession(context, session)
                val obj = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                val meta = obj.optJSONObject("user")?.optJSONObject("user_metadata")
                val claims = decodeJwtClaims(session.accessToken)
                val claimMeta = claims?.optJSONObject("user_metadata")
                val displayName = meta?.optString("full_name", "")?.trim()
                    ?.ifBlank { meta.optString("name", "").trim() }
                    ?.ifBlank { meta.optString("display_name", "").trim() }
                    ?.ifBlank { claimMeta?.optString("full_name", "")?.trim().orEmpty() }
                    .orEmpty()
                Log.d(TAG_AUTH, "exchangeOAuthCodeForSession succeeded: userId=${session.userId}")
                TransportCallResult.Success(ResolvedOAuthSession(session = session, displayName = displayName))
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "exchangeOAuthCodeForSession NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun signInWithGoogleIdToken(
        context: Context,
        idToken: String,
        rawNonce: String
    ): TransportCallResult<ResolvedOAuthSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanToken = idToken.trim()
        if (cleanToken.isBlank()) {
            return TransportCallResult.HttpError(400, "رمز الهوية من Google غير صالح", false)
        }
        return try {
            Log.d(TAG_AUTH, "signInWithGoogleIdToken start (hasNonce=${rawNonce.isNotBlank()})")
            val bodyJson = JSONObject()
                .put("provider", "google")
                .put("id_token", cleanToken)
            if (rawNonce.isNotBlank()) {
                bodyJson.put("nonce", rawNonce)
            }
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/token?grant_type=id_token")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "signInWithGoogleIdToken HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(
                        resp.code,
                        text.ifBlank { "HTTP ${resp.code}" },
                        resp.code >= 500 || resp.code == 429
                    )
                }
                val session = parseAuthSession(text, defaultAnon = false)
                if (session == null) {
                    Log.e(TAG_AUTH, "signInWithGoogleIdToken parseAuthSession returned null")
                    return TransportCallResult.HttpError(401, "تعذر إنشاء جلسة حساب Google", false)
                }
                saveSession(context, session)
                Log.d(TAG_AUTH, "signInWithGoogleIdToken succeeded: userId=${session.userId}")
                val obj = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                val meta = obj.optJSONObject("user")?.optJSONObject("user_metadata")
                val claims = decodeJwtClaims(session.accessToken)
                val claimMeta = claims?.optJSONObject("user_metadata")
                val displayName = meta?.optString("full_name", "")?.trim()
                    ?.ifBlank { meta.optString("name", "").trim() }
                    ?.ifBlank { meta.optString("display_name", "").trim() }
                    ?.ifBlank { claimMeta?.optString("full_name", "")?.trim().orEmpty() }
                    .orEmpty()
                TransportCallResult.Success(ResolvedOAuthSession(session = session, displayName = displayName))
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "signInWithGoogleIdToken NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun rpcLogTag(fnName: String): String = when (fnName) {
        "pull_user_cloud_data" -> TAG_CLOUD_RECOVERY
        "fetch_account_status", "bootstrap_offline_account" -> TAG_PLANS_SYNC
        else -> "SupabaseClient"
    }

    private fun callRpcRaw(session: SupabaseSession, fnName: String, params: JSONObject): TransportCallResult<String> {
        val tag = rpcLogTag(fnName)
        return try {
            Log.d(tag, "RPC $fnName start")
            val body = params.toString().toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/rest/v1/rpc/$fnName")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e(tag, "RPC $fnName HTTP error: status=${resp.code}, body=$text")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                Log.d(tag, "RPC $fnName completed: HTTP ${resp.code}, bytes=${text.length}")
                TransportCallResult.Success(text)
            }
        } catch (e: Exception) {
            Log.e(tag, "RPC $fnName network failure: ${e.message}", e)
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun callRpc(session: SupabaseSession, fnName: String, params: JSONObject): TransportCallResult<JSONObject> {
        val tag = rpcLogTag(fnName)
        return when (val raw = callRpcRaw(session, fnName, params)) {
            is TransportCallResult.Success -> {
                try {
                    val text = raw.data.trim()
                    val obj = if (text.isBlank()) JSONObject() else JSONObject(text)
                    TransportCallResult.Success(obj)
                } catch (e: Exception) {
                    Log.e(tag, "RPC $fnName invalid JSON payload: ${e.message}", e)
                    TransportCallResult.HttpError(500, "Invalid JSON payload from $fnName: ${e.message}", false)
                }
            }
            is TransportCallResult.HttpError -> raw
            is TransportCallResult.NetworkError -> raw
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    private fun callAnonRpcRaw(fnName: String, params: JSONObject): TransportCallResult<String> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val apiKey = publishableKey()
        return try {
            val body = params.toString().toRequestBody(jsonMediaType)
            val builder = Request.Builder()
                .url("${baseUrl()}/rest/v1/rpc/$fnName")
                .addHeader("apikey", apiKey)
                .addHeader("Content-Type", "application/json")
                .post(body)
            if (apiKey.startsWith("eyJ")) {
                builder.addHeader("Authorization", "Bearer $apiKey")
            }
            httpClient.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    Log.e("SupabaseClient", "Anon RPC $fnName HTTP error: status=${resp.code}, body=$text")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                TransportCallResult.Success(text)
            }
        } catch (e: Exception) {
            Log.e("SupabaseClient", "Anon RPC $fnName network failure: ${e.message}", e)
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun callAnonRpc(fnName: String, params: JSONObject): TransportCallResult<JSONObject> {
        return when (val raw = callAnonRpcRaw(fnName, params)) {
            is TransportCallResult.Success -> {
                try {
                    val text = raw.data.trim()
                    val obj = if (text.isBlank()) JSONObject() else JSONObject(text)
                    TransportCallResult.Success(obj)
                } catch (e: Exception) {
                    TransportCallResult.HttpError(500, "Invalid JSON payload from $fnName: ${e.message}", false)
                }
            }
            is TransportCallResult.HttpError -> raw
            is TransportCallResult.NetworkError -> raw
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    private fun parseGuestTrialDecision(obj: JSONObject, fallbackTier: String): GuestTrialServerDecision {
        val allowed = obj.optBoolean("allowed", false)
        val tier = obj.optString("account_tier", fallbackTier).ifBlank { fallbackTier }
        val startedMs = parseIsoOrEpochMs(obj.opt("started_at")) ?: obj.optLong("started_at_ms", 0L)
        val endsMs = parseIsoOrEpochMs(obj.opt("expires_at")) ?: obj.optLong("ends_at_ms", 0L)
        return GuestTrialServerDecision(
            allowed = allowed,
            lockedTier = tier,
            startedAtMs = startedMs,
            endsAtMs = endsMs,
            operationsUsed = obj.optInt("operations_used", 0).coerceAtLeast(0),
            operationsLimit = obj.optInt("operations_limit", 20).coerceAtLeast(1),
            maxWorkers = obj.optInt("max_workers", if (tier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) 3 else 1).coerceAtLeast(1),
            reason = obj.optString("reason", "").trim()
        )
    }

    private fun isoUtc(ms: Long): String {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
        sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return sdf.format(java.util.Date(ms))
    }

    internal fun parseIsoOrEpochMs(raw: Any?): Long? {
        if (raw == null || raw == JSONObject.NULL) return null
        if (raw is Number) return raw.toLong()
        val str = raw.toString().trim()
        if (str.isBlank() || str.equals("null", ignoreCase = true)) return null
        str.toLongOrNull()?.let { return it }
        return try {
            var normalized = str.replace(" ", "T")
            normalized = normalized.replace(Regex("\\.\\d+"), "")
            normalized = when {
                normalized.endsWith("Z", ignoreCase = true) ->
                    normalized.dropLast(1) + "+0000"
                normalized.matches(Regex(".*[+-]\\d{2}:\\d{2}$")) ->
                    normalized.dropLast(3) + normalized.takeLast(2)
                normalized.matches(Regex(".*[+-]\\d{2}$")) ->
                    normalized + "00"
                else -> normalized + "+0000"
            }
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.US)
            sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
            sdf.parse(normalized)?.time
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseAccountStatus(obj: JSONObject): ServerAccountStatus {
        val acked = mutableSetOf<String>()
        val ackArr = obj.optJSONArray("acked_event_ids")
        if (ackArr != null) {
            for (i in 0 until ackArr.length()) {
                val id = ackArr.optString(i, "")
                if (id.isNotBlank()) acked.add(id)
            }
        }
        val deferred = mutableSetOf<String>()
        val defArr = obj.optJSONArray("deferred_event_ids")
        if (defArr != null) {
            for (i in 0 until defArr.length()) {
                val id = defArr.optString(i, "")
                if (id.isNotBlank()) deferred.add(id)
            }
        }

        val plansList = mutableListOf<ServerPlanDto>()
        val plansArr = obj.optJSONArray("available_plans") ?: obj.optJSONArray("plans")
        if (plansArr != null) {
            for (i in 0 until plansArr.length()) {
                val p = plansArr.optJSONObject(i) ?: continue
                val curr = MoneyUtils.normalizePlanCurrency(parseSafeString(p, "currency", MoneyUtils.DEFAULT_CURRENCY_CODE))
                val currMeta = MoneyUtils.getCurrencyMetadata(
                    curr,
                    parseSafeString(p, "currency_name", ""),
                    parseSafeString(p, "currency_symbol", "")
                )
                plansList.add(
                    ServerPlanDto(
                        id = parseSafeString(p, "id"),
                        code = parseSafeString(p, "code"),
                        name = parseSafeString(p, "name"),
                        description = parseSafeString(p, "description"),
                        billingPeriod = parseSafeString(p, "billing_period", "MONTHLY").ifBlank { "MONTHLY" },
                        price = MoneyUtils.roundMoney2(parseSafeDouble(p, "price", 0.0)),
                        currency = curr,
                        currencyName = currMeta.name,
                        currencySymbol = currMeta.symbol,
                        durationDays = parseSafeInt(p, "duration_days", 30).coerceAtLeast(1),
                        discountPercent = parseSafeDouble(p, "discount_percent", 0.0).coerceIn(0.0, 100.0),
                        accountTier = parseSafeString(p, "account_tier", AccountTier.INDIVIDUAL).ifBlank { AccountTier.INDIVIDUAL }.uppercase(),
                        maxWorkers = parseSafeInt(p, "max_workers", 1).coerceAtLeast(1),
                        operationsLimit = parseSafeNullablePositiveInt(p, "operations_limit"),
                        features = parsePlanFeatures(p.opt("features"))
                    )
                )
            }
        }
        Log.d(
            TAG_PLANS_SYNC,
            "parseAccountStatus: found=${obj.optBoolean("found", true)}, plansCount=${plansList.size}, items=${
                plansList.joinToString { "${it.code}:${it.price} ${it.currency}(${it.currencyName}/${it.currencySymbol})" }
            }"
        )

        val paymentsList = mutableListOf<ServerPaymentDto>()
        val payArr = obj.optJSONArray("recent_payments")
        if (payArr != null) {
            for (i in 0 until payArr.length()) {
                val py = payArr.optJSONObject(i) ?: continue
                val curr = MoneyUtils.normalizePlanCurrency(py.optString("currency", MoneyUtils.DEFAULT_CURRENCY_CODE))
                val currMeta = MoneyUtils.getCurrencyMetadata(
                    curr,
                    py.optString("currency_name", ""),
                    py.optString("currency_symbol", "")
                )
                paymentsList.add(
                    ServerPaymentDto(
                        id = py.optString("id"),
                        clientUuid = py.optString("client_uuid", ""),
                        planName = py.optString("plan_name", ""),
                        billingPeriod = py.optString("billing_period", "MONTHLY"),
                        amount = MoneyUtils.roundMoney2(py.optDouble("amount", 0.0)),
                        currency = curr,
                        currencyName = currMeta.name,
                        currencySymbol = currMeta.symbol,
                        status = py.optString("status", PaymentStatus.PENDING_REVIEW),
                        provider = py.optString("provider", "MANUAL_TRANSFER"),
                        transferReference = py.optString("transfer_reference", ""),
                        userNote = py.optString("user_note", ""),
                        paidAt = if (py.isNull("paid_at")) null else py.optLong("paid_at"),
                        createdAt = py.optLong("created_at", 0L),
                        failureReason = py.optString("admin_rejection_reason", py.optString("failure_reason", ""))
                    )
                )
            }
        }

        val activeSub = obj.optJSONObject("active_subscription")
        val planName = activeSub?.optString("plan_name", "") ?: ""

        val linkedUids = mutableListOf<String>()
        val linkedArr = obj.optJSONArray("linked_auth_user_ids")
        if (linkedArr != null) {
            for (i in 0 until linkedArr.length()) {
                val uid = linkedArr.optString(i, "").trim()
                if (uid.isNotBlank()) linkedUids.add(uid)
            }
        }
        val ownerAuthUid = obj.optString("owner_auth_user_id", "").trim()
        if (ownerAuthUid.isNotBlank() && !linkedUids.contains(ownerAuthUid)) {
            linkedUids.add(0, ownerAuthUid)
        }

        return ServerAccountStatus(
            found = obj.optBoolean("found", true),
            profileId = obj.optString("profile_id", ""),
            localUserId = obj.optString("local_user_id", ""),
            displayName = obj.optString("display_name", ""),
            phone = obj.optString("phone", ""),
            phoneVerified = obj.optBoolean("phone_verified", false),
            phoneVerifiedAt = parseIsoOrEpochMs(obj.opt("phone_verified_at")),
            requiresPhoneVerification = obj.optBoolean("requires_phone_verification", !obj.optBoolean("phone_verified", false)),
            email = obj.optString("email", ""),
            accountStatus = obj.optString("account_status", AccountStatus.TRIAL),
            canWrite = obj.optBoolean("can_write", true),
            trialStartedAt = obj.optLong("trial_started_at", 0L),
            trialEndsAt = obj.optLong("trial_ends_at", obj.optLong("access_until", 0L)),
            accessUntil = obj.optLong("access_until", 0L),
            graceDays = obj.optInt("grace_days", 3),
            graceUntil = if (obj.isNull("grace_until")) null else obj.optLong("grace_until"),
            trialOperationsLimit = if (obj.isNull("trial_operations_limit")) 0 else obj.optInt("trial_operations_limit", 20),
            trialOperationsUsed = obj.optInt("trial_operations_used", 0),
            adminNote = obj.optString("admin_note", ""),
            supportContact = obj.optString("support_contact", ""),
            adminWhatsappNumber = obj.optString("admin_whatsapp_number", "967778383570").ifBlank { "967778383570" },
            transferInstructions = obj.optString("transfer_instructions", ""),
            activePlanName = planName,
            accountTier = obj.optString("account_tier", AccountTier.INDIVIDUAL).ifBlank { AccountTier.INDIVIDUAL }.uppercase(),
            maxWorkers = obj.optInt("max_workers", 1).coerceAtLeast(1),
            lastBackupAtMs = parseIsoOrEpochMs(obj.opt("last_backup_at")),
            lastBackupStatus = obj.optString("last_backup_status", ""),
            lastBackupError = obj.optString("last_backup_error", ""),
            isAdmin = obj.optBoolean("is_admin", false),
            plans = plansList,
            recentPayments = paymentsList,
            serverNow = obj.optLong("server_now", System.currentTimeMillis()),
            ackedEventIds = acked,
            deferredEventIds = deferred,
            ownerAuthUserId = ownerAuthUid,
            linkedAuthUserIds = linkedUids
        )
    }

    internal fun isValidUuid(candidate: String?): Boolean {
        val trimmed = candidate.orEmpty().trim()
        if (trimmed.isBlank()) return false
        return try {
            java.util.UUID.fromString(trimmed)
            true
        } catch (_: Exception) {
            false
        }
    }

    internal fun ensureValidUuid(candidate: String?): String {
        val trimmed = candidate.orEmpty().trim()
        return try {
            java.util.UUID.fromString(trimmed).toString()
        } catch (_: Exception) {
            java.util.UUID.randomUUID().toString()
        }
    }

    internal fun parseSafeString(obj: JSONObject, key: String, default: String = ""): String {
        if (!obj.has(key) || obj.isNull(key)) return default
        val raw = obj.opt(key) ?: return default
        if (raw === JSONObject.NULL) return default
        val str = raw.toString().trim()
        return if (str.equals("null", ignoreCase = true)) default else str
    }

    internal fun parseSafeDouble(obj: JSONObject, key: String, default: Double = 0.0): Double {
        if (!obj.has(key) || obj.isNull(key)) return default
        val raw = obj.opt(key) ?: return default
        val parsed = when (raw) {
            is Number -> raw.toDouble()
            is String -> normalizeDigitsAndStripBidi(raw).replace(",", "").toDoubleOrNull()
            else -> null
        }
        return if (parsed != null && parsed.isFinite()) parsed else default
    }

    internal fun parseSafeInt(obj: JSONObject, key: String, default: Int = 0): Int {
        if (!obj.has(key) || obj.isNull(key)) return default
        val raw = obj.opt(key) ?: return default
        val parsed = when (raw) {
            is Number -> raw.toInt()
            is String -> {
                val cleaned = normalizeDigitsAndStripBidi(raw).replace(",", "")
                cleaned.toIntOrNull() ?: cleaned.toDoubleOrNull()?.takeIf { it.isFinite() }?.toInt()
            }
            else -> null
        }
        return parsed ?: default
    }

    internal fun parseSafeNullablePositiveInt(obj: JSONObject, key: String): Int? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = parseSafeInt(obj, key, 0)
        return value.takeIf { it > 0 }
    }

    internal fun parsePlanFeatureBullets(raw: String): List<String> {
        val normalized = parsePlanFeatures(raw)
        if (normalized.isBlank()) return emptyList()
        return normalized
            .split(',', '،', '\n', ';', '•')
            .map { it.trim().trim('"', '\'') }
            .filter { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            .distinct()
    }

    internal fun parsePlanFeatures(raw: Any?): String {
        if (raw == null || raw === JSONObject.NULL) return ""
        return when (raw) {
            is JSONArray -> {
                val items = mutableListOf<String>()
                for (i in 0 until raw.length()) {
                    val elem = raw.opt(i)
                    val text = parsePlanFeatures(elem).trim()
                    if (text.isNotBlank()) items.add(text)
                }
                items.joinToString(" • ")
            }
            is JSONObject -> {
                val preferredArray = raw.optJSONArray("items")
                    ?: raw.optJSONArray("features")
                    ?: raw.optJSONArray("list")
                if (preferredArray != null) {
                    return parsePlanFeatures(preferredArray)
                }
                val singleLabel = listOf("label", "title", "name", "text", "description", "value")
                    .firstNotNullOfOrNull { key ->
                        parseSafeString(raw, key, "").takeIf { it.isNotBlank() }
                    }
                if (singleLabel != null) {
                    return singleLabel
                }
                val items = mutableListOf<String>()
                val keys = raw.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val v = raw.opt(key)
                    if (v is Boolean) {
                        if (v && key.isNotBlank()) items.add(key.trim())
                    } else {
                        val txt = parsePlanFeatures(v).trim()
                        if (txt.isNotBlank()) items.add(txt)
                    }
                }
                items.joinToString(" • ")
            }
            is String -> {
                val trimmed = raw.trim()
                if (trimmed.isBlank() || trimmed.equals("null", ignoreCase = true) || trimmed == "[]" || trimmed == "{}") {
                    ""
                } else if (trimmed.startsWith("[")) {
                    try {
                        parsePlanFeatures(JSONArray(trimmed))
                    } catch (_: Exception) {
                        trimmed
                    }
                } else if (trimmed.startsWith("{")) {
                    try {
                        parsePlanFeatures(JSONObject(trimmed))
                    } catch (_: Exception) {
                        trimmed
                    }
                } else {
                    trimmed
                }
            }
            is Boolean, is Number -> raw.toString().trim()
            else -> raw.toString().trim().takeUnless { it.equals("null", ignoreCase = true) }.orEmpty()
        }
    }

    override suspend fun bootstrapOfflineAccount(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        firstInstall: LocalInstallEventEntity?
    ): TransportCallResult<ServerAccountStatus> {
        val safeLocalUserId = ensureValidUuid(account.localUserId)
        val safeInstallId = ensureValidUuid(firstInstall?.installId)
        val params = JSONObject()
            .put("p_local_user_id", safeLocalUserId)
            .put("p_device_id", device.deviceId)
            .put("p_install_id", safeInstallId)
            .put("p_installed_at", isoUtc(firstInstall?.installedAt ?: account.createdAt))
            .put("p_account_created_at", isoUtc(account.createdAt))
            .put("p_app_version", device.appVersion)
            .put("p_version_code", device.versionCode)
            .put("p_device_model", device.deviceModel)
            .put("p_os_version", device.osVersion)
            .put("p_display_name", account.displayName)
            .put("p_phone", account.phone.ifBlank { account.contactInfo })
            .put("p_email", account.email)
            .put("p_is_upgraded_install", firstInstall?.isUpgradedInstall ?: false)

        return when (val res = callRpc(session, "bootstrap_offline_account", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseAccountStatus(res.data))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun processSyncBatch(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        events: List<SyncQueueItemEntity>
    ): TransportCallResult<ServerAccountStatus> {
        val arr = JSONArray()
        events.forEach { ev ->
            val payloadObj = try {
                JSONObject(ev.payloadJson)
            } catch (_: Exception) {
                JSONObject()
            }
            arr.put(
                JSONObject()
                    .put("event_id", ev.eventId)
                    .put("entity_type", ev.entityType)
                    .put("operation", ev.operation)
                    .put("local_entity_key", ev.localEntityKey)
                    .put("created_at", ev.createdAt)
                    .put("payload", payloadObj)
            )
        }
        val params = JSONObject()
            .put("p_local_user_id", account.localUserId)
            .put("p_device_id", device.deviceId)
            .put("p_app_version", device.appVersion)
            .put("p_events", arr)

        return when (val res = callRpc(session, "process_sync_batch", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseAccountStatus(res.data))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun fetchAccountStatus(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity
    ): TransportCallResult<ServerAccountStatus> {
        val params = JSONObject()
            .put("p_local_user_id", account.localUserId)
            .put("p_device_id", account.deviceId)

        return when (val res = callRpc(session, "fetch_account_status", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseAccountStatus(res.data))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    internal fun parsePublicPlansAndConfigJson(plansJson: String, configJson: String): ServerAccountStatus {
        val trimmedPlans = plansJson.trim()
        val plansArr = when {
            trimmedPlans.isBlank() -> JSONArray()
            trimmedPlans.startsWith("[") -> JSONArray(trimmedPlans)
            else -> throw IllegalArgumentException("PLANS_PARSE_ERROR: صيغة استجابة الباقات غير صالحة (المتوقع مصفوفة JSON)")
        }
        val trimmedCfg = configJson.trim()
        val cfgArr = try {
            when {
                trimmedCfg.isBlank() -> JSONArray()
                trimmedCfg.startsWith("[") -> JSONArray(trimmedCfg)
                trimmedCfg.startsWith("{") -> JSONArray().put(JSONObject(trimmedCfg))
                else -> JSONArray()
            }
        } catch (_: Exception) {
            JSONArray()
        }
        val cfg = if (cfgArr.length() > 0) cfgArr.optJSONObject(0) ?: JSONObject() else JSONObject()
        val combined = JSONObject()
            .put("found", true)
            .put("available_plans", plansArr)
            .put("support_contact", parseSafeString(cfg, "support_contact", ""))
            .put("admin_whatsapp_number", parseSafeString(cfg, "admin_whatsapp_number", "967778383570").ifBlank { "967778383570" })
            .put("transfer_instructions", parseSafeString(cfg, "transfer_instructions", ""))
            .put("server_now", System.currentTimeMillis())
        return parseAccountStatus(combined)
    }

    override suspend fun fetchPublicPlansAndConfig(
        context: Context
    ): TransportCallResult<ServerAccountStatus> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val apiKey = publishableKey()
        fun buildPublicGetRequest(url: String): Request {
            val builder = Request.Builder()
                .url(url)
                .addHeader("apikey", apiKey)
                .get()
            if (apiKey.startsWith("eyJ")) {
                builder.addHeader("Authorization", "Bearer $apiKey")
            }
            return builder.build()
        }
        return try {
            val plansReq = buildPublicGetRequest(
                "${baseUrl()}/rest/v1/subscription_plans?select=*&is_active=eq.true&order=sort_order.asc,price.asc"
            )
            val plansText = httpClient.newCall(plansReq).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                text
            }

            val cfgReq = buildPublicGetRequest(
                "${baseUrl()}/rest/v1/trial_config?select=*&limit=1"
            )
            val cfgText = try {
                httpClient.newCall(cfgReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else "[]"
                }
            } catch (_: Exception) {
                "[]"
            }

            try {
                TransportCallResult.Success(parsePublicPlansAndConfigJson(plansText, cfgText))
            } catch (parseErr: Exception) {
                Log.e(TAG_PLANS_SYNC, "parsePublicPlansAndConfigJson failed: ${parseErr.message}")
                TransportCallResult.HttpError(
                    code = 502,
                    message = "PLANS_PARSE_ERROR: ${parseErr.message ?: "تعذر قراءة بيانات الباقات من الخادم"}",
                    isRetryable = false
                )
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun pullUserCloudData(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<RecoveredCloudData> {
        Log.d(TAG_CLOUD_RECOVERY, "pullUserCloudData start: userId=${session.userId}, isAnon=${session.isAnonymous}")
        return when (val res = callRpc(session, "pull_user_cloud_data", JSONObject())) {
            is TransportCallResult.Success -> {
                val obj = res.data
                fun jsonList(key: String): List<JSONObject> {
                    val out = mutableListOf<JSONObject>()
                    val arr = obj.optJSONArray(key) ?: return out
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { out.add(it) }
                    }
                    return out
                }
                val found = obj.optBoolean("found", false)
                val rpcErr = obj.optString("error", obj.optString("message", "")).trim()
                val workers = jsonList("workers")
                val txs = jsonList("transactions")
                val salaries = jsonList("salary_histories")
                val spendingHistories = jsonList("spending_histories")
                val leaves = jsonList("leaves")
                val pieces = jsonList("piece_types")
                val currencies = jsonList("currencies")
                val companySettings = obj.optJSONObject("company_settings")
                val employeeRegistry = obj.optJSONObject("employee_registry")
                val accountClosures = if (obj.has("period_closures")) {
                    jsonList("period_closures")
                } else {
                    jsonList("account_closures")
                }
                Log.d(
                    TAG_CLOUD_RECOVERY,
                    "pullUserCloudData parsed: found=$found, workers=${workers.size}, tx=${txs.size}, salaries=${salaries.size}, spendingHistories=${spendingHistories.size}, leaves=${leaves.size}, pieces=${pieces.size}, currencies=${currencies.size}, closures=${accountClosures.size}, hasCompany=${companySettings != null}, hasEmpReg=${employeeRegistry != null}, rpcErr=$rpcErr"
                )
                TransportCallResult.Success(
                    RecoveredCloudData(
                        found = found,
                        errorMessage = if (!found) rpcErr else "",
                        workers = workers,
                        transactions = txs,
                        salaryHistories = salaries,
                        spendingHistories = spendingHistories,
                        leaves = leaves,
                        pieceTypes = pieces,
                        currencies = currencies,
                        companySettings = companySettings,
                        employeeRegistry = employeeRegistry,
                        accountClosures = accountClosures
                    )
                )
            }
            is TransportCallResult.HttpError -> {
                Log.e(TAG_CLOUD_RECOVERY, "pullUserCloudData HttpError: code=${res.code}, msg=${res.message}")
                res
            }
            is TransportCallResult.NetworkError -> {
                Log.e(TAG_CLOUD_RECOVERY, "pullUserCloudData NetworkError: msg=${res.message}")
                res
            }
            TransportCallResult.NotConfigured -> {
                Log.e(TAG_CLOUD_RECOVERY, "pullUserCloudData NotConfigured")
                TransportCallResult.NotConfigured
            }
        }
    }

    override suspend fun allocateEmployeeNumber(
        context: Context,
        session: SupabaseSession,
        profileId: String,
        requestedNumber: Int?
    ): TransportCallResult<Int> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanProfileId = profileId.trim()
        if (cleanProfileId.isBlank()) {
            return TransportCallResult.HttpError(400, "Profile id is required for employee number allocation", false)
        }
        val params = JSONObject()
            .put("p_profile_id", cleanProfileId)
            .put("p_requested_number", if (requestedNumber != null && requestedNumber >= 101) requestedNumber else JSONObject.NULL)
        return when (val raw = callRpcRaw(session, "allocate_employee_number", params)) {
            is TransportCallResult.Success -> {
                val parsed = raw.data.trim().removeSurrounding("\"").toIntOrNull()
                if (parsed != null && parsed >= 101) {
                    TransportCallResult.Success(parsed)
                } else {
                    TransportCallResult.HttpError(502, "Invalid allocated employee number: ${raw.data}", false)
                }
            }
            is TransportCallResult.HttpError -> raw
            is TransportCallResult.NetworkError -> raw
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun reopenAccountPeriod(
        context: Context,
        session: SupabaseSession,
        closureId: String,
        reason: String
    ): TransportCallResult<ReopenPeriodResult> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanId = closureId.trim()
        val cleanReason = reason.trim()
        if (cleanId.isBlank() || cleanReason.length < 4) {
            return TransportCallResult.HttpError(400, "22023: Reason must be at least 4 characters", false)
        }
        val params = JSONObject()
            .put("p_closure_id", cleanId)
            .put("p_reason", cleanReason)
        return when (val raw = callRpcRaw(session, "reopen_account_period", params)) {
            is TransportCallResult.Success -> {
                val obj = try {
                    JSONObject(raw.data.ifBlank { "{}" })
                } catch (_: Exception) {
                    JSONObject()
                }
                val ok = obj.optBoolean("ok", !obj.has("error"))
                TransportCallResult.Success(
                    ReopenPeriodResult(
                        ok = ok,
                        closureId = obj.optString("closure_id", cleanId).trim(),
                        error = obj.optString("error", "").trim(),
                        unlockedCount = obj.optInt("unlocked_count", 0).coerceAtLeast(0)
                    )
                )
            }
            is TransportCallResult.HttpError -> raw
            is TransportCallResult.NetworkError -> raw
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun pushUserNotification(
        context: Context,
        session: SupabaseSession,
        templateKey: String,
        title: String,
        body: String,
        templateVars: Map<String, String>,
        dedupeSeed: String?
    ): TransportCallResult<PushUserNotificationResult> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanKey = templateKey.trim().uppercase(java.util.Locale.US)
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        if (cleanKey.isBlank() || cleanTitle.isBlank() || cleanBody.isBlank()) {
            return TransportCallResult.HttpError(400, "22023: Notification key, title, and body are required", false)
        }
        val varsJson = JSONObject()
        templateVars.forEach { (k, v) ->
            if (k.isNotBlank()) varsJson.put(k, v)
        }
        val cleanSeed = dedupeSeed?.trim().orEmpty()
        val params = JSONObject()
            .put("p_template_key", cleanKey)
            .put("p_title", cleanTitle)
            .put("p_body", cleanBody)
            .put("p_template_vars", varsJson)
            .put("p_dedupe_seed", if (cleanSeed.isNotBlank()) cleanSeed else JSONObject.NULL)
        return when (val raw = callRpcRaw(session, "push_user_notification", params)) {
            is TransportCallResult.Success -> {
                val obj = try {
                    JSONObject(raw.data.ifBlank { "{}" })
                } catch (_: Exception) {
                    JSONObject()
                }
                val ok = obj.optBoolean("ok", !obj.has("error"))
                val deduped = obj.optBoolean("deduped", false)
                val err = obj.optString("error", "").trim()
                val retryAfter = obj.optInt("retry_after_seconds", 0).coerceAtLeast(0)
                val notifId = obj.optString("id", obj.optString("notification_id", "")).trim()
                val version = if (obj.has("template_version") && !obj.isNull("template_version")) {
                    obj.optInt("template_version")
                } else {
                    null
                }
                TransportCallResult.Success(
                    PushUserNotificationResult(
                        ok = ok,
                        deduped = deduped,
                        error = err,
                        retryAfterSeconds = retryAfter,
                        notificationId = notifId,
                        templateVersion = version
                    )
                )
            }
            is TransportCallResult.HttpError -> raw
            is TransportCallResult.NetworkError -> raw
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun claimOrCheckGuestTrial(
        context: Context,
        installIdHash: String,
        accountTier: String
    ): TransportCallResult<GuestTrialServerDecision> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanHash = installIdHash.trim().lowercase()
        val normalizedTier = if (accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            AccountTier.ENTERPRISE
        } else {
            AccountTier.INDIVIDUAL
        }
        val params = JSONObject()
            .put("p_install_id_hash", cleanHash)
            .put("p_account_tier", normalizedTier)
        return when (val res = callAnonRpc("claim_or_check_guest_trial", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseGuestTrialDecision(res.data, normalizedTier))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun linkGuestTrialInstallToProfile(
        context: Context,
        session: SupabaseSession,
        installIdHash: String,
        accountTier: String
    ): TransportCallResult<GuestTrialServerDecision> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanHash = installIdHash.trim().lowercase()
        val normalizedTier = if (accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            AccountTier.ENTERPRISE
        } else {
            AccountTier.INDIVIDUAL
        }
        val params = JSONObject()
            .put("p_install_id_hash", cleanHash)
            .put("p_account_tier", normalizedTier)
        return when (val res = callRpc(session, "link_guest_trial_install_to_profile", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseGuestTrialDecision(res.data, normalizedTier))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun closeWorkerPeriod(
        context: Context,
        session: SupabaseSession,
        localUserId: String,
        deviceId: String,
        localWorkerKey: String,
        closeUuid: String,
        periodStartMs: Long,
        periodEndMs: Long,
        openingBalance: Double,
        closingBalance: Double,
        currency: String,
        workMode: String,
        snapshotJson: JSONObject
    ): TransportCallResult<CloseWorkerPeriodResult> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanLocalUserId = localUserId.trim()
        val cleanCloseUuid = closeUuid.trim()
        if (!isValidUuid(cleanLocalUserId)) {
            return TransportCallResult.HttpError(400, "Invalid p_local_user_id for close_worker_period", false)
        }
        if (!isValidUuid(cleanCloseUuid)) {
            return TransportCallResult.HttpError(400, "Invalid p_close_uuid for close_worker_period", false)
        }
        val params = JSONObject()
            .put("p_local_user_id", cleanLocalUserId)
            .put("p_device_id", deviceId.trim())
            .put("p_local_worker_key", localWorkerKey.trim().ifBlank { "default" })
            .put("p_close_uuid", cleanCloseUuid)
            .put("p_period_start_ms", periodStartMs)
            .put("p_period_end_ms", periodEndMs)
            .put("p_opening_balance", openingBalance)
            .put("p_closing_balance", closingBalance)
            .put("p_currency", currency.trim())
            .put("p_work_mode", workMode.trim().ifBlank { "MONTHLY" })
            .put("p_snapshot", snapshotJson)
        return when (val res = callRpc(session, "close_worker_period", params)) {
            is TransportCallResult.Success -> {
                val data = res.data
                val returnedUuid = data.optString("close_uuid", "")
                    .ifBlank { data.optString("client_uuid", "") }
                    .trim()
                    .ifBlank { cleanCloseUuid }
                val alreadyClosed = data.optBoolean("already_closed", false)
                TransportCallResult.Success(
                    CloseWorkerPeriodResult(
                        closeUuid = returnedUuid,
                        alreadyClosed = alreadyClosed,
                        rawJson = data.toString()
                    )
                )
            }
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun createCheckoutPayment(
        context: Context,
        session: SupabaseSession,
        planId: String,
        provider: String
    ): TransportCallResult<CheckoutInitResult> {
        val params = JSONObject()
            .put("p_plan_id", planId)
            .put("p_provider", provider)
        return when (val res = callRpc(session, "create_checkout_payment", params)) {
            is TransportCallResult.Success -> {
                val obj = res.data
                val curr = MoneyUtils.normalizePlanCurrency(obj.optString("currency", MoneyUtils.DEFAULT_CURRENCY_CODE))
                val currMeta = MoneyUtils.getCurrencyMetadata(
                    curr,
                    obj.optString("currency_name", ""),
                    obj.optString("currency_symbol", "")
                )
                TransportCallResult.Success(
                    CheckoutInitResult(
                        paymentId = obj.optString("payment_id"),
                        planId = obj.optString("plan_id"),
                        planName = obj.optString("plan_name"),
                        amount = MoneyUtils.roundMoney2(obj.optDouble("amount", 0.0)),
                        currency = curr,
                        status = obj.optString("status", "PENDING"),
                        provider = obj.optString("provider", provider),
                        currencyName = currMeta.name,
                        currencySymbol = currMeta.symbol
                    )
                )
            }
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun submitManualPaymentRequest(
        context: Context,
        session: SupabaseSession,
        clientUuid: String,
        planId: String?,
        planCode: String,
        billingPeriod: String,
        transferReference: String,
        userNote: String
    ): TransportCallResult<ManualPaymentRpcResult> {
        val validPlanUuid = planId?.takeIf {
            it.matches(Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"))
        }
        val params = JSONObject()
            .put("p_client_uuid", clientUuid)
            .put("p_plan_id", validPlanUuid ?: JSONObject.NULL)
            .put("p_plan_code", planCode)
            .put("p_billing_period", billingPeriod)
            .put("p_transfer_reference", transferReference)
            .put("p_user_note", userNote)
        return when (val res = callRpc(session, "submit_manual_payment_request", params)) {
            is TransportCallResult.Success -> {
                val obj = res.data
                val curr = MoneyUtils.normalizePlanCurrency(obj.optString("currency", MoneyUtils.DEFAULT_CURRENCY_CODE))
                val currMeta = MoneyUtils.getCurrencyMetadata(
                    curr,
                    obj.optString("currency_name", ""),
                    obj.optString("currency_symbol", "")
                )
                TransportCallResult.Success(
                    ManualPaymentRpcResult(
                        paymentId = obj.optString("payment_id"),
                        clientUuid = obj.optString("client_uuid", clientUuid),
                        status = obj.optString("status", PaymentStatus.PENDING_REVIEW),
                        amount = MoneyUtils.roundMoney2(obj.optDouble("amount", 0.0)),
                        currency = curr,
                        currencyName = currMeta.name,
                        currencySymbol = currMeta.symbol
                    )
                )
            }
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    data class ActivationCodeRedeemResult(
        val ok: Boolean,
        val code: String = "",
        val seatsAdded: Int = 0,
        val newMaxWorkers: Int = 0,
        val accountTier: String = "",
        val durationDays: Int = 0,
        val accessUntil: String = "",
        val errorCode: String = "",
        val messageAr: String = ""
    )

    fun mapActivationCodeError(errorCode: String): String = when (errorCode.trim().uppercase(Locale.US)) {
        "NOT_SIGNED_IN", "28000" -> "يرجى تسجيل الدخول إلى حسابك أولاً لتطبيق كود التفعيل."
        "INVALID_CODE" -> "صيغة كود التفعيل غير صحيحة. تحقق من الحروف والأرقام."
        "CODE_NOT_FOUND" -> "كود التفعيل غير موجود. تأكد من إدخاله كما صدر من الإدارة."
        "CODE_ALREADY_USED" -> "هذا الكود مستهلك مسبقاً ولا يمكن استخدامه أكثر من مرة."
        "CODE_EXPIRED" -> "انتهت صلاحية هذا الكود. يرجى طلب كود جديد من الإدارة."
        "PROFILE_NOT_FOUND" -> "تعذر العثور على ملف حسابك في الخادم. سجّل الدخول أو أعد المحاولة."
        "NOT_CONFIGURED" -> "الخدمة غير متصلة بالخادم حالياً."
        "NETWORK_ERROR" -> "تعذر الاتصال بالخادم. تحقق من الإنترنت وحاول مجدداً."
        else -> "تعذر تطبيق الكود حالياً. تحقق من صحته أو تواصل عبر باب «طلب تفعيل»."
    }

    fun parseActivationCodeRedeemResponse(json: JSONObject, fallbackCode: String): ActivationCodeRedeemResult {
        val ok = json.optBoolean("ok", false)
        return if (ok) {
            val seatsAdded = json.optInt("seats_added", 0)
            val newMax = json.optInt("new_max_workers", 0)
            val accountTier = json.optString("account_tier", "").trim().uppercase(Locale.US)
            val durationDays = json.optInt("duration_days", 0)
            val msg = buildString {
                append("تم تفعيل الكود بنجاح")
                if (seatsAdded > 0) append(" (+$seatsAdded مقاعد")
                if (durationDays > 0) {
                    if (seatsAdded > 0) append(" • ") else append(" (")
                    append("$durationDays يوماً")
                }
                if (seatsAdded > 0 || durationDays > 0) append(")")
                if (newMax > 0) append(" — الإجمالي الآن: $newMax مقاعد.")
            }
            ActivationCodeRedeemResult(
                ok = true,
                code = json.optString("code", fallbackCode),
                seatsAdded = seatsAdded,
                newMaxWorkers = newMax,
                accountTier = accountTier,
                durationDays = durationDays,
                accessUntil = json.optString("access_until", ""),
                messageAr = msg
            )
        } else {
            val err = json.optString("error", "UNKNOWN")
            ActivationCodeRedeemResult(
                ok = false,
                code = fallbackCode,
                errorCode = err,
                messageAr = mapActivationCodeError(err)
            )
        }
    }

    suspend fun redeemActivationCode(context: Context, rawCode: String): ActivationCodeRedeemResult {
        val normCode = rawCode.trim().uppercase(Locale.US)
        if (normCode.length < 4) {
            return ActivationCodeRedeemResult(
                ok = false,
                code = normCode,
                errorCode = "INVALID_CODE",
                messageAr = mapActivationCodeError("INVALID_CODE")
            )
        }
        val session = getSavedSession(context)
            ?: return ActivationCodeRedeemResult(
                ok = false,
                code = normCode,
                errorCode = "NOT_SIGNED_IN",
                messageAr = mapActivationCodeError("NOT_SIGNED_IN")
            )
        val params = JSONObject().put("p_code", normCode)
        return withContext(Dispatchers.IO) {
            when (val res = callRpc(session, "redeem_activation_code", params)) {
                is TransportCallResult.Success -> parseActivationCodeRedeemResponse(res.data, normCode)
                is TransportCallResult.HttpError -> {
                    val mappedCode = when {
                        res.code == 401 -> "NOT_SIGNED_IN"
                        res.message.contains("CODE_ALREADY_USED", ignoreCase = true) -> "CODE_ALREADY_USED"
                        res.message.contains("CODE_EXPIRED", ignoreCase = true) -> "CODE_EXPIRED"
                        res.message.contains("CODE_NOT_FOUND", ignoreCase = true) -> "CODE_NOT_FOUND"
                        else -> "HTTP_${res.code}"
                    }
                    ActivationCodeRedeemResult(
                        ok = false,
                        code = normCode,
                        errorCode = mappedCode,
                        messageAr = mapActivationCodeError(mappedCode)
                    )
                }
                is TransportCallResult.NetworkError -> ActivationCodeRedeemResult(
                    ok = false,
                    code = normCode,
                    errorCode = "NETWORK_ERROR",
                    messageAr = mapActivationCodeError("NETWORK_ERROR")
                )
                TransportCallResult.NotConfigured -> ActivationCodeRedeemResult(
                    ok = false,
                    code = normCode,
                    errorCode = "NOT_CONFIGURED",
                    messageAr = mapActivationCodeError("NOT_CONFIGURED")
                )
            }
        }
    }

    data class ActivationCodeIssueResult(
        val ok: Boolean,
        val code: String = "",
        val seatsCount: Int = 0,
        val durationDays: Int = 0,
        val expiresAt: String = "",
        val issuedBy: String = "",
        val issuedAt: String = "",
        val errorCode: String = "",
        val messageAr: String = ""
    )

    fun generateActivationCode(prefix: String = "SW"): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val random = java.security.SecureRandom()
        val suffix = buildString(8) {
            repeat(8) { append(alphabet[random.nextInt(alphabet.length)]) }
        }
        val cleanPrefix = prefix.trim().uppercase(Locale.US).ifBlank { "SW" }
        return "$cleanPrefix-$suffix"
    }

    fun mapIssueActivationCodeError(errorCode: String): String = when (errorCode.trim().uppercase(Locale.US)) {
        "NOT_SIGNED_IN", "28000" -> "يرجى تسجيل الدخول بحساب الأدمن أولاً لإصدار الأكواد."
        "FORBIDDEN", "42501" -> "هذا الإجراء متاح لحسابات الأدمن المعتمدة فقط."
        "INVALID_CODE" -> "صيغة الكود غير صحيحة (4 أحرف على الأقل)."
        "INVALID_PARAMETERS" -> "عدد المقاعد ومدة التفعيل يجب أن يكونا 1 على الأقل."
        "INVALID_EXPIRY" -> "تاريخ انتهاء صلاحية الكود يجب أن يكون في المستقبل."
        "CODE_EXISTS" -> "هذا الكود موجود مسبقاً. اختر كوداً آخر أو اضغط توليد."
        "NOT_CONFIGURED" -> "الخدمة غير متصلة بالخادم حالياً."
        "NETWORK_ERROR" -> "تعذر الاتصال بالخادم. تحقق من الإنترنت وحاول مجدداً."
        else -> "تعذر إصدار الكود حالياً. تحقق من البيانات وحاول مجدداً."
    }

    fun parseActivationCodeIssueResponse(json: JSONObject, fallbackCode: String): ActivationCodeIssueResult {
        val ok = json.optBoolean("ok", false)
        return if (ok) {
            val code = json.optString("code", fallbackCode)
            val seats = json.optInt("seats_count", 1)
            val days = json.optInt("duration_days", 0)
            val tierNote = if (seats > 1) " (يرقّي الحساب إلى ENTERPRISE)" else ""
            ActivationCodeIssueResult(
                ok = true,
                code = code,
                seatsCount = seats,
                durationDays = days,
                expiresAt = json.optString("expires_at", ""),
                issuedBy = json.optString("issued_by", ""),
                issuedAt = json.optString("issued_at", ""),
                messageAr = "تم إصدار الكود $code بنجاح: $seats مقاعد • $days يوماً$tierNote."
            )
        } else {
            val err = json.optString("error", "UNKNOWN")
            ActivationCodeIssueResult(
                ok = false,
                code = fallbackCode,
                errorCode = err,
                messageAr = mapIssueActivationCodeError(err)
            )
        }
    }

    suspend fun issueActivationCode(
        context: Context,
        rawCode: String,
        seatsCount: Int,
        durationDays: Int,
        expiresAtIso: String,
        note: String = ""
    ): ActivationCodeIssueResult {
        val normCode = rawCode.trim().uppercase(Locale.US)
        if (normCode.length < 4) {
            return ActivationCodeIssueResult(
                ok = false,
                code = normCode,
                errorCode = "INVALID_CODE",
                messageAr = mapIssueActivationCodeError("INVALID_CODE")
            )
        }
        if (seatsCount < 1 || durationDays < 1) {
            return ActivationCodeIssueResult(
                ok = false,
                code = normCode,
                errorCode = "INVALID_PARAMETERS",
                messageAr = mapIssueActivationCodeError("INVALID_PARAMETERS")
            )
        }
        if (expiresAtIso.isBlank()) {
            return ActivationCodeIssueResult(
                ok = false,
                code = normCode,
                errorCode = "INVALID_EXPIRY",
                messageAr = mapIssueActivationCodeError("INVALID_EXPIRY")
            )
        }
        val session = getSavedSession(context)
            ?: return ActivationCodeIssueResult(
                ok = false,
                code = normCode,
                errorCode = "NOT_SIGNED_IN",
                messageAr = mapIssueActivationCodeError("NOT_SIGNED_IN")
            )
        val params = JSONObject()
            .put("p_code", normCode)
            .put("p_seats_count", seatsCount)
            .put("p_duration_days", durationDays)
            .put("p_expires_at", expiresAtIso.trim())
            .put("p_note", note.trim().take(240))
        return withContext(Dispatchers.IO) {
            when (val res = callRpc(session, "issue_activation_code", params)) {
                is TransportCallResult.Success -> parseActivationCodeIssueResponse(res.data, normCode)
                is TransportCallResult.HttpError -> {
                    val mappedCode = when {
                        res.code == 401 -> "NOT_SIGNED_IN"
                        res.code == 403 || res.message.contains("42501") || res.message.contains("Forbidden", ignoreCase = true) -> "FORBIDDEN"
                        res.message.contains("CODE_EXISTS", ignoreCase = true) -> "CODE_EXISTS"
                        res.message.contains("INVALID_EXPIRY", ignoreCase = true) -> "INVALID_EXPIRY"
                        res.message.contains("INVALID_PARAMETERS", ignoreCase = true) -> "INVALID_PARAMETERS"
                        else -> "HTTP_${res.code}"
                    }
                    ActivationCodeIssueResult(
                        ok = false,
                        code = normCode,
                        errorCode = mappedCode,
                        messageAr = mapIssueActivationCodeError(mappedCode)
                    )
                }
                is TransportCallResult.NetworkError -> ActivationCodeIssueResult(
                    ok = false,
                    code = normCode,
                    errorCode = "NETWORK_ERROR",
                    messageAr = mapIssueActivationCodeError("NETWORK_ERROR")
                )
                TransportCallResult.NotConfigured -> ActivationCodeIssueResult(
                    ok = false,
                    code = normCode,
                    errorCode = "NOT_CONFIGURED",
                    messageAr = mapIssueActivationCodeError("NOT_CONFIGURED")
                )
            }
        }
    }

    data class AdminActivationCodeItemDto(
        val code: String,
        val seatsCount: Int,
        val durationDays: Int,
        val expiresAt: String,
        val redeemedAt: String = "",
        val redeemedByEmail: String = "",
        val note: String = "",
        val createdAt: String = ""
    )

    data class AdminActivationCodeListResult(
        val ok: Boolean,
        val items: List<AdminActivationCodeItemDto> = emptyList(),
        val errorCode: String = "",
        val messageAr: String = ""
    )

    fun parseAdminActivationCodeListResponse(json: JSONObject): AdminActivationCodeListResult {
        val ok = json.optBoolean("ok", false)
        if (!ok) {
            val err = json.optString("error", "UNKNOWN")
            return AdminActivationCodeListResult(
                ok = false,
                errorCode = err,
                messageAr = mapIssueActivationCodeError(err)
            )
        }
        val arr = json.optJSONArray("items") ?: JSONArray()
        val items = buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val redeemedRaw = if (obj.isNull("redeemed_at")) "" else obj.optString("redeemed_at", "").trim()
                val emailRaw = if (obj.isNull("redeemed_by_email")) "" else obj.optString("redeemed_by_email", "").trim()
                val noteRaw = if (obj.isNull("note")) "" else obj.optString("note", "").trim()
                add(
                    AdminActivationCodeItemDto(
                        code = obj.optString("code", "").trim(),
                        seatsCount = obj.optInt("seats_count", 1),
                        durationDays = obj.optInt("duration_days", 0),
                        expiresAt = if (obj.isNull("expires_at")) "" else obj.optString("expires_at", "").trim(),
                        redeemedAt = redeemedRaw,
                        redeemedByEmail = emailRaw,
                        note = noteRaw,
                        createdAt = if (obj.isNull("created_at")) "" else obj.optString("created_at", "").trim()
                    )
                )
            }
        }
        return AdminActivationCodeListResult(ok = true, items = items)
    }

    suspend fun listAdminActivationCodes(
        context: Context,
        limit: Int = 100
    ): AdminActivationCodeListResult {
        val safeLimit = limit.coerceIn(1, 500)
        val session = getSavedSession(context)
            ?: return AdminActivationCodeListResult(
                ok = false,
                errorCode = "NOT_SIGNED_IN",
                messageAr = mapIssueActivationCodeError("NOT_SIGNED_IN")
            )
        val params = JSONObject().put("p_limit", safeLimit)
        return withContext(Dispatchers.IO) {
            when (val res = callRpc(session, "admin_list_activation_codes", params)) {
                is TransportCallResult.Success -> parseAdminActivationCodeListResponse(res.data)
                is TransportCallResult.HttpError -> {
                    val mappedCode = when {
                        res.code == 401 -> "NOT_SIGNED_IN"
                        res.code == 403 || res.message.contains("42501") || res.message.contains("Forbidden", ignoreCase = true) -> "FORBIDDEN"
                        res.code == 404 -> "RPC_MISSING"
                        else -> "HTTP_${res.code}"
                    }
                    val msg = if (mappedCode == "RPC_MISSING") {
                        "قائمة الأكواد غير متاحة على الخادم بعد (admin_list_activation_codes — HTTP 404)."
                    } else {
                        mapIssueActivationCodeError(mappedCode)
                    }
                    AdminActivationCodeListResult(ok = false, errorCode = mappedCode, messageAr = msg)
                }
                is TransportCallResult.NetworkError -> AdminActivationCodeListResult(
                    ok = false,
                    errorCode = "NETWORK_ERROR",
                    messageAr = mapIssueActivationCodeError("NETWORK_ERROR")
                )
                TransportCallResult.NotConfigured -> AdminActivationCodeListResult(
                    ok = false,
                    errorCode = "NOT_CONFIGURED",
                    messageAr = mapIssueActivationCodeError("NOT_CONFIGURED")
                )
            }
        }
    }

    private fun parseProfileRowToAccountStatus(row: JSONObject, session: SupabaseSession): ServerAccountStatus {
        val rawStatus = row.optString("account_status", AccountStatus.TRIAL).ifBlank { AccountStatus.TRIAL }
        val trialStarted = parseIsoOrEpochMs(row.opt("trial_started_at")) ?: 0L
        val accessUntil = parseIsoOrEpochMs(row.opt("access_until")) ?: 0L
        val trialEnds = parseIsoOrEpochMs(row.opt("trial_ends_at")) ?: accessUntil
        val graceUntil = parseIsoOrEpochMs(row.opt("grace_until"))
        val graceDays = row.optInt("grace_days", 3)
        val opsLimit = if (row.isNull("trial_operations_limit")) 20 else row.optInt("trial_operations_limit", 20)
        val opsUsed = row.optInt("trial_operations_used", 0)
        val now = System.currentTimeMillis()
        val canWrite = when (rawStatus) {
            AccountStatus.BLOCKED, AccountStatus.SUSPENDED, AccountStatus.PENDING_PAYMENT, AccountStatus.EXPIRED -> false
            AccountStatus.ACTIVE -> accessUntil <= 0L || accessUntil >= now || (graceUntil != null && graceUntil >= now)
            AccountStatus.GRACE_PERIOD -> graceUntil == null || graceUntil >= now
            AccountStatus.TRIAL -> (trialEnds <= 0L || trialEnds >= now) && (opsLimit <= 0 || opsUsed < opsLimit)
            else -> false
        }
        val isAdmin = row.optBoolean("is_admin", false)
        val ownerAuthUid = row.optString("auth_user_id", "").trim()
        val linkedUids = listOf(ownerAuthUid, session.userId)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        return ServerAccountStatus(
            found = true,
            profileId = row.optString("id", ""),
            localUserId = row.optString("local_user_id", ""),
            displayName = row.optString("display_name", ""),
            phone = row.optString("phone", ""),
            email = row.optString("email", ""),
            accountStatus = rawStatus,
            canWrite = canWrite,
            trialStartedAt = trialStarted,
            trialEndsAt = trialEnds,
            accessUntil = accessUntil,
            graceDays = graceDays,
            graceUntil = graceUntil,
            trialOperationsLimit = opsLimit,
            trialOperationsUsed = opsUsed,
            adminNote = row.optString("admin_note", ""),
            accountTier = row.optString("account_tier", AccountTier.INDIVIDUAL).ifBlank { AccountTier.INDIVIDUAL }.uppercase(),
            maxWorkers = row.optInt("max_workers", 1).coerceAtLeast(1),
            lastBackupAtMs = parseIsoOrEpochMs(row.opt("last_backup_at")),
            lastBackupStatus = row.optString("last_backup_status", ""),
            lastBackupError = row.optString("last_backup_error", ""),
            isAdmin = isAdmin,
            serverNow = now,
            ownerAuthUserId = ownerAuthUid,
            linkedAuthUserIds = linkedUids
        )
    }

    override suspend fun fetchOwnProfileFallback(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<ServerAccountStatus> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        if (session.userId.isBlank()) {
            return TransportCallResult.HttpError(401, "Missing session userId", false)
        }
        return try {
            // Rely on RLS (is_profile_owned_by_auth_uid) instead of hardcoded auth_user_id=eq.
            // so secondary linked auth identities (e.g. phone OTP + email/Google) resolve the same canonical profile.
            val req = Request.Builder()
                .url("${baseUrl()}/rest/v1/profiles?select=*&limit=1")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty().trim()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "fetchOwnProfileFallback HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val arr = if (text.isBlank()) JSONArray() else JSONArray(text)
                if (arr.length() == 0) {
                    Log.w(TAG_AUTH, "fetchOwnProfileFallback: no profiles row returned for userId=${session.userId}")
                    return TransportCallResult.Success(ServerAccountStatus(found = false))
                }
                val row = arr.optJSONObject(0) ?: JSONObject()
                val parsed = parseProfileRowToAccountStatus(row, session)
                Log.d(TAG_AUTH, "fetchOwnProfileFallback success: profileId=${parsed.profileId}, status=${parsed.accountStatus}, isAdmin=${parsed.isAdmin}")
                TransportCallResult.Success(parsed)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "fetchOwnProfileFallback NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun ensureOwnProfileFallback(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity
    ): TransportCallResult<ServerAccountStatus> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        if (session.userId.isBlank()) {
            return TransportCallResult.HttpError(401, "Missing session userId", false)
        }
        val cleanEmail = session.email.trim().lowercase()
            .takeIf { it.isNotBlank() && !isSyntheticPhoneEmail(it) }
            .orEmpty()
            .ifBlank { account.email.trim().lowercase().takeIf { !isSyntheticPhoneEmail(it) }.orEmpty() }
        val cleanPhone = account.phone.trim()

        // 1) Try SECURITY DEFINER RPC ensure_current_profile first (handles linking & trial defaults server-side).
        val rpcParams = JSONObject()
            .put("p_display_name", account.displayName.trim())
            .put("p_phone", cleanPhone)
            .put("p_email", cleanEmail)
        val rpcRes = callRpc(session, "ensure_current_profile", rpcParams)
        if (rpcRes is TransportCallResult.Success) {
            val status = parseAccountStatus(rpcRes.data)
            if (status.found) {
                return TransportCallResult.Success(status)
            }
        } else if (rpcRes is TransportCallResult.HttpError) {
            Log.w(TAG_AUTH, "ensure_current_profile HttpError: code=${rpcRes.code}, msg=${sanitizeAuthBodyForLog(rpcRes.message)}")
        }

        // 2) Re-check fetchOwnProfileFallback in case a trigger created the row concurrently.
        val existingFetch = fetchOwnProfileFallback(context, session)
        if (existingFetch is TransportCallResult.Success && existingFetch.data.found) {
            return existingFetch
        } else if (existingFetch is TransportCallResult.HttpError) {
            Log.w(TAG_AUTH, "ensureOwnProfileFallback pre-check GET /profiles HttpError: code=${existingFetch.code}, msg=${sanitizeAuthBodyForLog(existingFetch.message)}")
        } else if (existingFetch is TransportCallResult.NetworkError) {
            Log.w(TAG_AUTH, "ensureOwnProfileFallback pre-check GET /profiles NetworkError: ${existingFetch.message}")
        }

        // 3) Dead POST /rest/v1/profiles fallback removed after column hardening.
        // Profile creation is strictly handled by SECURITY DEFINER RPC ensure_current_profile.
        return when (rpcRes) {
            is TransportCallResult.NetworkError -> {
                Log.e(TAG_AUTH, "ensureOwnProfileFallback NetworkError from ensure_current_profile: ${rpcRes.message}")
                TransportCallResult.NetworkError("تعذر الاتصال بالخادم لتجهيز ملفك الشخصي. يرجى المحاولة لاحقاً.")
            }
            is TransportCallResult.HttpError -> {
                Log.e(TAG_AUTH, "ensureOwnProfileFallback failed after ensure_current_profile HttpError: code=${rpcRes.code}, msg=${sanitizeAuthBodyForLog(rpcRes.message)}")
                TransportCallResult.HttpError(
                    rpcRes.code,
                    "تعذر تجهيز ملفك الشخصي حالياً، يرجى المحاولة مرة أخرى لاحقاً.",
                    rpcRes.code >= 500 || rpcRes.code == 429
                )
            }
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
            is TransportCallResult.Success -> {
                Log.e(TAG_AUTH, "ensureOwnProfileFallback: ensure_current_profile returned found=false")
                TransportCallResult.HttpError(
                    500,
                    "تعذر تجهيز ملفك الشخصي حالياً، يرجى المحاولة مرة أخرى لاحقاً.",
                    false
                )
            }
        }
    }

    internal fun resolveEnsureProfileFallbackError(
        rpcRes: TransportCallResult<JSONObject>,
        restStatusCode: Int,
        restBody: String
    ): TransportCallResult.HttpError {
        val cleanRestBody = restBody.trim()
        val restRetryable = restStatusCode >= 500 || restStatusCode == 429
        // Never mask the actual POST /rest/v1/profiles failure (e.g. 403/42501 or 400/PGRST204)
        // behind an earlier ensure_current_profile RPC error (e.g. 404/PGRST202).
        if (cleanRestBody.isNotBlank()) {
            return TransportCallResult.HttpError(
                restStatusCode,
                cleanRestBody,
                restRetryable
            )
        }
        val rpcNote = if (rpcRes is TransportCallResult.HttpError) {
            val detail = AppErrorFormatter.extractServerCode(rpcRes.message)
            if (detail.isNullOrBlank()) "RPC ${rpcRes.code}" else "RPC ${rpcRes.code}/$detail"
        } else {
            null
        }
        val msg = listOfNotNull("POST /profiles failed (HTTP $restStatusCode)", rpcNote).joinToString(" | ")
        return TransportCallResult.HttpError(restStatusCode, msg, restRetryable)
    }

    override suspend fun checkProfileIsAdmin(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        if (session.isAnonymous || session.userId.isBlank()) {
            return TransportCallResult.Success(false)
        }
        return try {
            // 1. Check server RPC is_current_admin() first (authoritative for both primary & linked identities)
            when (val rpc = callRpcRaw(session, "is_current_admin", JSONObject())) {
                is TransportCallResult.Success -> {
                    val confirmed = rpc.data.trim().equals("true", ignoreCase = true)
                    Log.d(TAG_AUTH, "checkProfileIsAdmin: is_current_admin=$confirmed")
                    return TransportCallResult.Success(confirmed)
                }
                is TransportCallResult.HttpError -> {
                    val missingRpc = rpc.code == 404 || rpc.message.contains("PGRST202", ignoreCase = true)
                    if (!missingRpc) {
                        Log.e(TAG_AUTH, "checkProfileIsAdmin RPC error: code=${rpc.code}, detail=${sanitizeAuthBodyForLog(rpc.message)}")
                        return rpc
                    }
                    Log.w(TAG_AUTH, "checkProfileIsAdmin: is_current_admin RPC unavailable (HTTP ${rpc.code}); falling back to RLS-protected profiles query")
                }
                is TransportCallResult.NetworkError -> {
                    Log.e(TAG_AUTH, "checkProfileIsAdmin RPC network error: ${rpc.message}")
                    return rpc
                }
                TransportCallResult.NotConfigured -> return TransportCallResult.NotConfigured
            }
            // 2. Fallback to RLS-protected public.profiles query (no hardcoded auth_user_id filter)
            val req = Request.Builder()
                .url("${baseUrl()}/rest/v1/profiles?select=is_admin&limit=1")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty().trim()
                if (!resp.isSuccessful) {
                    Log.e(TAG_AUTH, "checkProfileIsAdmin REST profiles HttpError: status=${resp.code}, detail=${sanitizeAuthBodyForLog(text)}")
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val arr = if (text.isBlank()) JSONArray() else JSONArray(text)
                val isAdmin = arr.length() > 0 && arr.optJSONObject(0)?.optBoolean("is_admin", false) == true
                TransportCallResult.Success(isAdmin)
            }
        } catch (e: Exception) {
            Log.e(TAG_AUTH, "checkProfileIsAdmin NetworkError: ${e.javaClass.simpleName}: ${e.message}")
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    internal fun parseAdminSnapshot(obj: JSONObject): AdminDashboardSnapshot {
        val tcObj = obj.optJSONObject("trial_config") ?: JSONObject()
        val trialCfg = AdminTrialConfigDto(
            trialMode = tcObj.optString("trial_mode", "BOTH_FIRST_EXPIRES"),
            defaultTrialDays = tcObj.optInt("default_trial_days", 5),
            defaultOperationsLimit = tcObj.optInt("default_operations_limit", 20),
            startTrigger = tcObj.optString("start_trigger", "REGISTRATION"),
            defaultGraceDays = tcObj.optInt("default_grace_days", 3),
            supportContact = tcObj.optString("support_contact", ""),
            adminWhatsappNumber = tcObj.optString("admin_whatsapp_number", "967778383570").ifBlank { "967778383570" },
            transferInstructions = tcObj.optString("transfer_instructions", "")
        )

        val plansList = mutableListOf<AdminPlanDto>()
        val plansArr = obj.optJSONArray("plans")
        if (plansArr != null) {
            for (i in 0 until plansArr.length()) {
                val p = plansArr.optJSONObject(i) ?: continue
                val curr = MoneyUtils.normalizePlanCurrency(p.optString("currency", MoneyUtils.DEFAULT_CURRENCY_CODE))
                val currMeta = MoneyUtils.getCurrencyMetadata(
                    curr,
                    parseSafeString(p, "currency_name", ""),
                    parseSafeString(p, "currency_symbol", "")
                )
                plansList.add(
                    AdminPlanDto(
                        id = parseSafeString(p, "id"),
                        code = parseSafeString(p, "code"),
                        name = parseSafeString(p, "name"),
                        description = parseSafeString(p, "description"),
                        billingPeriod = parseSafeString(p, "billing_period", "MONTHLY").ifBlank { "MONTHLY" },
                        price = MoneyUtils.roundMoney2(parseSafeDouble(p, "price", 0.0)),
                        currency = curr,
                        durationDays = parseSafeInt(p, "duration_days", 30).coerceAtLeast(1),
                        discountPercent = parseSafeDouble(p, "discount_percent", 0.0).coerceIn(0.0, 100.0),
                        isActive = p.optBoolean("is_active", true),
                        sortOrder = parseSafeInt(p, "sort_order", i),
                        currencyName = currMeta.name,
                        currencySymbol = currMeta.symbol,
                        accountTier = parseSafeString(p, "account_tier", AccountTier.INDIVIDUAL).ifBlank { AccountTier.INDIVIDUAL }.uppercase(),
                        maxWorkers = parseSafeInt(p, "max_workers", 1).coerceAtLeast(1),
                        operationsLimit = parseSafeNullablePositiveInt(p, "operations_limit"),
                        features = parsePlanFeatures(p.opt("features"))
                    )
                )
            }
        }

        val usersList = mutableListOf<AdminUserDto>()
        val usersArr = obj.optJSONArray("users")
        if (usersArr != null) {
            for (i in 0 until usersArr.length()) {
                val u = usersArr.optJSONObject(i) ?: continue
                val devices = mutableListOf<AdminDeviceDto>()
                val devArr = u.optJSONArray("devices")
                if (devArr != null) {
                    for (j in 0 until devArr.length()) {
                        val d = devArr.optJSONObject(j) ?: continue
                        devices.add(
                            AdminDeviceDto(
                                deviceId = d.optString("device_id", ""),
                                deviceModel = d.optString("device_model", ""),
                                osVersion = d.optString("os_version", ""),
                                lastSeenAtMs = parseIsoOrEpochMs(d.opt("last_seen_at"))
                            )
                        )
                    }
                }
                usersList.add(
                    AdminUserDto(
                        id = u.optString("id"),
                        localUserId = u.optString("local_user_id", ""),
                        displayName = u.optString("display_name", ""),
                        phone = u.optString("phone", ""),
                        email = com.example.util.InviteReferralHelper.sanitizeRealEmail(u.optString("email", "")),
                        accountStatus = u.optString("account_status", AccountStatus.TRIAL),
                        rawStatus = u.optString("raw_status", u.optString("account_status", AccountStatus.TRIAL)),
                        trialStartedAtMs = parseIsoOrEpochMs(u.opt("trial_started_at")),
                        trialEndsAtMs = parseIsoOrEpochMs(u.opt("trial_ends_at")),
                        accessUntilMs = parseIsoOrEpochMs(u.opt("access_until")),
                        trialOperationsUsed = u.optInt("trial_operations_used", 0),
                        trialOperationsLimit = if (u.isNull("trial_operations_limit")) null else u.optInt("trial_operations_limit"),
                        graceDays = u.optInt("grace_days", 3),
                        adminNote = u.optString("admin_note", ""),
                        appVersion = u.optString("app_version", ""),
                        lastSyncAtMs = parseIsoOrEpochMs(u.opt("last_sync_at")),
                        lastLoginAtMs = parseIsoOrEpochMs(u.opt("last_login_at")),
                        createdAtMs = parseIsoOrEpochMs(u.opt("created_at")),
                        accountTier = u.optString("account_tier", AccountTier.INDIVIDUAL).ifBlank { AccountTier.INDIVIDUAL }.uppercase(),
                        maxWorkers = u.optInt("max_workers", 1).coerceAtLeast(1),
                        workersCount = u.optInt("workers_count", 0),
                        lastBackupAtMs = parseIsoOrEpochMs(u.opt("last_backup_at")),
                        lastBackupStatus = u.optString("last_backup_status", ""),
                        lastBackupError = u.optString("last_backup_error", ""),
                        pointsBalance = u.optInt("points_balance", 0).coerceAtLeast(0),
                        latestPlanName = if (u.isNull("latest_plan_name")) "" else u.optString("latest_plan_name", ""),
                        latestPlanPeriod = if (u.isNull("latest_plan_period")) "" else u.optString("latest_plan_period", ""),
                        devices = devices
                    )
                )
            }
        }

        val paymentsList = mutableListOf<AdminPaymentDto>()
        val payArr = obj.optJSONArray("payments")
        if (payArr != null) {
            for (i in 0 until payArr.length()) {
                val py = payArr.optJSONObject(i) ?: continue
                val curr = MoneyUtils.normalizePlanCurrency(py.optString("currency", MoneyUtils.DEFAULT_CURRENCY_CODE))
                val currMeta = MoneyUtils.getCurrencyMetadata(
                    curr,
                    py.optString("currency_name", ""),
                    py.optString("currency_symbol", "")
                )
                paymentsList.add(
                    AdminPaymentDto(
                        id = py.optString("id"),
                        clientUuid = py.optString("client_uuid", ""),
                        userId = py.optString("user_id", ""),
                        userName = py.optString("user_name", ""),
                        userEmail = com.example.util.InviteReferralHelper.sanitizeRealEmail(py.optString("user_email", "")),
                        userPhone = py.optString("user_phone", ""),
                        planId = if (py.isNull("plan_id")) null else py.optString("plan_id").takeIf(String::isNotBlank),
                        planName = py.optString("plan_name", ""),
                        billingPeriod = py.optString("billing_period", "MONTHLY"),
                        amount = MoneyUtils.roundMoney2(py.optDouble("amount", 0.0)),
                        currency = curr,
                        status = py.optString("status", PaymentStatus.PENDING_REVIEW),
                        provider = py.optString("provider", "MANUAL_TRANSFER"),
                        transferReference = py.optString("transfer_reference", ""),
                        userNote = py.optString("user_note", ""),
                        adminRejectionReason = py.optString("admin_rejection_reason", py.optString("failure_reason", "")),
                        reviewedAtMs = parseIsoOrEpochMs(py.opt("reviewed_at")),
                        paidAtMs = parseIsoOrEpochMs(py.opt("paid_at")),
                        createdAtMs = parseIsoOrEpochMs(py.opt("created_at")),
                        currencyName = currMeta.name,
                        currencySymbol = currMeta.symbol
                    )
                )
            }
        }

        val actionsList = mutableListOf<AdminActionLogDto>()
        val actArr = obj.optJSONArray("admin_actions")
        if (actArr != null) {
            for (i in 0 until actArr.length()) {
                val a = actArr.optJSONObject(i) ?: continue
                actionsList.add(
                    AdminActionLogDto(
                        id = a.optString("id"),
                        userId = if (a.isNull("user_id")) null else a.optString("user_id").takeIf(String::isNotBlank),
                        userName = a.optString("user_name", ""),
                        actionType = a.optString("action_type", ""),
                        oldValueJson = a.optJSONObject("old_value")?.toString() ?: "",
                        newValueJson = a.optJSONObject("new_value")?.toString() ?: "",
                        reason = a.optString("reason", ""),
                        createdAtMs = parseIsoOrEpochMs(a.opt("created_at"))
                    )
                )
            }
        }

        val revByCurr = linkedMapOf<String, Double>()
        val revObj = obj.optJSONObject("revenue_by_currency")
        if (revObj != null) {
            val keys = revObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val normalized = MoneyUtils.normalizePlanCurrency(k, k)
                revByCurr[normalized] = MoneyUtils.roundMoney2((revByCurr[normalized] ?: 0.0) + revObj.optDouble(k, 0.0))
            }
        }

        val workerAccountsList = mutableListOf<AdminWorkerAccountDto>()
        val workersArr = obj.optJSONArray("worker_accounts")
        if (workersArr != null) {
            for (i in 0 until workersArr.length()) {
                val w = workersArr.optJSONObject(i) ?: continue
                val txs = mutableListOf<AdminWorkerTransactionDto>()
                val txArr = w.optJSONArray("transactions")
                if (txArr != null) {
                    for (j in 0 until txArr.length()) {
                        val t = txArr.optJSONObject(j) ?: continue
                        txs.add(
                            AdminWorkerTransactionDto(
                                clientUuid = t.optString("client_uuid", ""),
                                type = t.optString("type", "SPENDING"),
                                amount = t.optDouble("amount", 0.0),
                                txTimestampMs = t.optLong("tx_timestamp", 0L),
                                voiceText = if (t.isNull("voice_text")) "" else t.optString("voice_text", ""),
                                pieceName = if (t.isNull("piece_name")) "" else t.optString("piece_name", ""),
                                pieceQuantity = t.optDouble("piece_quantity", 0.0),
                                pieceUnitPrice = t.optDouble("piece_unit_price", 0.0),
                                withSpending = t.optBoolean("with_spending", true)
                            )
                        )
                    }
                }
                val histories = mutableListOf<AdminWorkerSalaryHistoryDto>()
                val shArr = w.optJSONArray("salary_histories")
                if (shArr != null) {
                    for (j in 0 until shArr.length()) {
                        val sh = shArr.optJSONObject(j) ?: continue
                        histories.add(
                            AdminWorkerSalaryHistoryDto(
                                clientUuid = sh.optString("client_uuid", ""),
                                monthlySalary = sh.optDouble("monthly_salary", 0.0),
                                dailyRate = sh.optDouble("daily_rate", 0.0),
                                effectiveStartDateMs = sh.optLong("effective_start_date", 0L),
                                note = if (sh.isNull("note")) "" else sh.optString("note", "")
                            )
                        )
                    }
                }
                val leaves = mutableListOf<AdminWorkerLeaveDto>()
                val lvArr = w.optJSONArray("leaves")
                if (lvArr != null) {
                    for (j in 0 until lvArr.length()) {
                        val lv = lvArr.optJSONObject(j) ?: continue
                        leaves.add(
                            AdminWorkerLeaveDto(
                                clientUuid = lv.optString("client_uuid", ""),
                                startDateMs = lv.optLong("start_date", 0L),
                                endDateMs = if (lv.isNull("end_date")) null else lv.optLong("end_date"),
                                reason = if (lv.isNull("reason")) "" else lv.optString("reason", "")
                            )
                        )
                    }
                }
                val pieceTypes = mutableListOf<AdminWorkerPieceTypeDto>()
                val ptArr = w.optJSONArray("piece_types")
                if (ptArr != null) {
                    for (j in 0 until ptArr.length()) {
                        val pt = ptArr.optJSONObject(j) ?: continue
                        pieceTypes.add(
                            AdminWorkerPieceTypeDto(
                                clientUuid = pt.optString("client_uuid", ""),
                                name = pt.optString("name", ""),
                                unitPrice = pt.optDouble("unit_price", 0.0)
                            )
                        )
                    }
                }
                val workerKey = w.optString("local_worker_key", "").ifBlank { w.optString("employee_name", "") }
                workerAccountsList.add(
                    AdminWorkerAccountDto(
                        id = w.optString("id", "${w.optString("user_id")}_$workerKey"),
                        userId = w.optString("user_id", ""),
                        ownerDisplayName = w.optString("owner_display_name", ""),
                        ownerEmail = com.example.util.InviteReferralHelper.sanitizeRealEmail(w.optString("owner_email", "")),
                        ownerPhone = w.optString("owner_phone", ""),
                        ownerLocalUserId = w.optString("owner_local_user_id", ""),
                        localWorkerKey = workerKey,
                        employeeName = w.optString("employee_name", "").ifBlank { workerKey },
                        workMode = w.optString("work_mode", "MONTHLY"),
                        monthlySalary = w.optDouble("monthly_salary", 0.0),
                        currency = w.optString("currency", "ريال يمني").ifBlank { "ريال يمني" },
                        standardSpendingAmount = w.optDouble("standard_spending_amount", 0.0),
                        openingBalance = w.optDouble("opening_balance", 0.0),
                        isWorkPaused = w.optBoolean("is_work_paused", false),
                        isSuspended = w.optBoolean("is_suspended", false),
                        isArchived = w.optBoolean("is_archived", false),
                        isDeleted = w.optBoolean("is_deleted", false),
                        updatedAtMs = parseIsoOrEpochMs(w.opt("updated_at")),
                        transactionsCount = w.optInt("transactions_count", txs.size),
                        transactions = txs,
                        salaryHistoriesCount = w.optInt("salary_histories_count", histories.size),
                        salaryHistories = histories,
                        leavesCount = w.optInt("leaves_count", leaves.size),
                        leaves = leaves,
                        pieceTypesCount = w.optInt("piece_types_count", pieceTypes.size),
                        pieceTypes = pieceTypes
                    )
                )
            }
        }

        val referralsList = mutableListOf<AdminReferralDto>()
        val refArr = obj.optJSONArray("referrals")
        if (refArr != null) {
            for (i in 0 until refArr.length()) {
                val r = refArr.optJSONObject(i) ?: continue
                referralsList.add(
                    AdminReferralDto(
                        id = r.optString("id", r.optString("invited_profile_id", "")),
                        referrerProfileId = r.optString("referrer_profile_id", ""),
                        referrerName = com.example.util.InviteReferralHelper.cleanDisplayName(r.optString("referrer_name", "")),
                        referrerEmail = com.example.util.InviteReferralHelper.sanitizeRealEmail(r.optString("referrer_email", "")),
                        referrerPhone = r.optString("referrer_phone", ""),
                        invitedProfileId = r.optString("invited_profile_id", ""),
                        invitedName = com.example.util.InviteReferralHelper.cleanDisplayName(r.optString("invited_name", "")),
                        invitedEmail = com.example.util.InviteReferralHelper.sanitizeRealEmail(r.optString("invited_email", "")),
                        invitedPhone = r.optString("invited_phone", ""),
                        invitedStatus = r.optString("invited_status", AccountStatus.TRIAL).ifBlank { AccountStatus.TRIAL }.uppercase(),
                        invitedTier = r.optString("invited_tier", AccountTier.INDIVIDUAL).ifBlank { AccountTier.INDIVIDUAL }.uppercase(),
                        invitedAccessUntilMs = parseIsoOrEpochMs(r.opt("invited_access_until")),
                        invitedCreatedAtMs = parseIsoOrEpochMs(r.opt("invited_created_at")),
                        invitedPlanName = if (r.isNull("invited_plan_name")) "" else r.optString("invited_plan_name", ""),
                        inviteCode = r.optString("invite_code", ""),
                        status = r.optString("status", "PENDING").ifBlank { "PENDING" }.uppercase(),
                        rewardType = r.optString("reward_type", "DAYS").ifBlank { "DAYS" }.uppercase(),
                        rewardValue = if (r.isNull("reward_value")) "" else r.optString("reward_value", ""),
                        rewardDays = r.optInt("reward_days", 0).coerceAtLeast(0),
                        rewardPlanId = if (r.isNull("reward_plan_id")) null else r.optString("reward_plan_id").takeIf(String::isNotBlank),
                        rewardPlanName = if (r.isNull("reward_plan_name")) "" else r.optString("reward_plan_name", ""),
                        pointsGranted = r.optInt("points_granted", 0).coerceAtLeast(0),
                        rewardTarget = r.optString("reward_target", "REFERRER").ifBlank { "REFERRER" }.uppercase(),
                        beneficiaryProfileId = if (r.isNull("beneficiary_profile_id")) "" else r.optString("beneficiary_profile_id", ""),
                        beneficiaryName = com.example.util.InviteReferralHelper.cleanDisplayName(
                            if (r.isNull("beneficiary_name")) "" else r.optString("beneficiary_name", "")
                        ),
                        rewardReason = if (r.isNull("reward_reason")) "" else r.optString("reward_reason", ""),
                        rewardedBy = if (r.isNull("rewarded_by")) "" else r.optString("rewarded_by", ""),
                        rewardedAtMs = parseIsoOrEpochMs(r.opt("rewarded_at")),
                        createdAtMs = parseIsoOrEpochMs(r.opt("created_at")),
                        smsRequestId = if (r.isNull("sms_request_id")) "" else r.optString("sms_request_id", ""),
                        smsRequestKey = if (r.isNull("sms_request_key")) "" else r.optString("sms_request_key", ""),
                        smsStatus = if (r.isNull("sms_status")) "" else r.optString("sms_status", "").uppercase(),
                        smsRecipientPhone = if (r.isNull("sms_recipient_phone")) "" else r.optString("sms_recipient_phone", ""),
                        smsIsAuthorized = r.optBoolean("sms_is_authorized", false),
                        smsSourceApp = if (r.isNull("sms_source_app")) "" else r.optString("sms_source_app", ""),
                        smsAttempts = r.optInt("sms_retry_count", r.optInt("sms_attempts", 0)).coerceAtLeast(0),
                        smsMaxRetries = r.optInt("sms_max_retries", 3).coerceAtLeast(0),
                        smsNextRetryAtMs = parseIsoOrEpochMs(r.opt("sms_next_retry_at")),
                        smsLastError = if (r.isNull("sms_last_error")) "" else r.optString("sms_last_error", ""),
                        smsExternalMessageId = if (r.isNull("sms_external_message_id")) "" else r.optString("sms_external_message_id", ""),
                        smsGatewayId = if (r.isNull("sms_gateway_id")) "" else r.optString("sms_gateway_id", ""),
                        smsSimInfo = if (r.isNull("sms_sim_info")) "" else r.optString("sms_sim_info", ""),
                        smsSentAtMs = parseIsoOrEpochMs(r.opt("sms_sent_at"))
                    )
                )
            }
        }

        val rewardSmsList = mutableListOf<AdminRewardSmsRequestDto>()
        val smsArr = obj.optJSONArray("reward_sms_requests")
        if (smsArr != null) {
            for (i in 0 until smsArr.length()) {
                val s = smsArr.optJSONObject(i) ?: continue
                rewardSmsList.add(
                    AdminRewardSmsRequestDto(
                        id = s.optString("id", ""),
                        requestId = if (s.isNull("request_id")) "" else s.optString("request_id", ""),
                        phone = s.optString("phone", s.optString("recipient_phone", "")),
                        recipientName = if (s.isNull("recipient_name")) "" else s.optString("recipient_name", ""),
                        rewardType = s.optString("reward_type", "DAYS").ifBlank { "DAYS" }.uppercase(),
                        rewardValue = s.optString("reward_value", s.optString("reward_summary", "")),
                        rewardReason = if (s.isNull("reward_reason")) "" else s.optString("reward_reason", ""),
                        rewardDetailsJson = s.optJSONObject("reward_details")?.toString() ?: "{}",
                        message = s.optString("message", s.optString("message_body", "")),
                        sourceApp = if (s.isNull("source_app")) "" else s.optString("source_app", ""),
                        isAuthorized = s.optBoolean("is_authorized", false),
                        status = s.optString("status", "PENDING").ifBlank { "PENDING" }.uppercase(),
                        retryCount = s.optInt("retry_count", s.optInt("attempts", 0)).coerceAtLeast(0),
                        maxRetries = s.optInt("max_retries", 3).coerceAtLeast(0),
                        nextRetryAtMs = parseIsoOrEpochMs(s.opt("next_retry_at")),
                        errorMessage = s.optString("error_message", s.optString("last_error", "")),
                        externalMessageId = if (s.isNull("external_message_id")) "" else s.optString("external_message_id", ""),
                        gatewayId = if (s.isNull("gateway_id")) "" else s.optString("gateway_id", ""),
                        simInfo = if (s.isNull("sim_info")) "" else s.optString("sim_info", ""),
                        sentAtMs = parseIsoOrEpochMs(s.opt("sent_at")),
                        createdAtMs = parseIsoOrEpochMs(s.opt("created_at")),
                        updatedAtMs = parseIsoOrEpochMs(s.opt("updated_at")),
                        referralId = if (s.isNull("referral_id")) "" else s.optString("referral_id", ""),
                        beneficiaryProfileId = if (s.isNull("beneficiary_profile_id")) "" else s.optString("beneficiary_profile_id", ""),
                        requestedBy = if (s.isNull("requested_by")) "" else s.optString("requested_by", "")
                    )
                )
            }
        }

        val approvedCount = if (obj.has("approved_payments_count") && !obj.isNull("approved_payments_count")) {
            obj.optInt("approved_payments_count", 0)
        } else {
            paymentsList.count { it.status == PaymentStatus.APPROVED || it.status == PaymentStatus.PAID }
        }

        return AdminDashboardSnapshot(
            trialConfig = trialCfg,
            plans = plansList,
            users = usersList,
            payments = paymentsList,
            adminActions = actionsList,
            workerAccounts = workerAccountsList,
            referrals = referralsList,
            rewardSmsRequests = rewardSmsList,
            paymentsTotal = obj.optInt("payments_total", paymentsList.size),
            actionsTotal = obj.optInt("actions_total", actionsList.size),
            revenueByCurrency = revByCurr,
            approvedPaymentsCount = approvedCount
        )
    }

    override suspend fun adminGetDashboardSnapshot(
        context: Context,
        session: SupabaseSession,
        paymentsLimit: Int,
        paymentsOffset: Int,
        actionsLimit: Int,
        actionsOffset: Int
    ): TransportCallResult<AdminDashboardSnapshot> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val params = JSONObject()
            .put("p_payments_limit", paymentsLimit)
            .put("p_payments_offset", paymentsOffset)
            .put("p_actions_limit", actionsLimit)
            .put("p_actions_offset", actionsOffset)
        return when (val res = callRpc(session, "admin_get_dashboard_snapshot", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseAdminSnapshot(res.data))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminUpdateUserAccess(
        context: Context,
        session: SupabaseSession,
        userId: String,
        accountStatus: String,
        accessUntilMs: Long?,
        trialOperationsLimit: Int?,
        graceDays: Int,
        adminNote: String,
        reason: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val params = JSONObject()
            .put("p_user_id", userId)
            .put("p_account_status", accountStatus)
            .put("p_access_until", accessUntilMs?.let { isoUtc(it) } ?: JSONObject.NULL)
            .put("p_trial_operations_limit", trialOperationsLimit ?: JSONObject.NULL)
            .put("p_grace_days", graceDays)
            .put("p_admin_note", adminNote)
            .put("p_reason", reason.ifBlank { "تحديث إداري" })
        return when (val res = callRpc(session, "admin_update_user_access", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminManualActivateSubscription(
        context: Context,
        session: SupabaseSession,
        userId: String,
        planId: String?,
        customDays: Int?,
        reason: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val validPlanUuid = planId?.takeIf {
            it.matches(Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"))
        }
        val params = JSONObject()
            .put("p_user_id", userId)
            .put("p_plan_id", validPlanUuid ?: JSONObject.NULL)
            .put("p_custom_days", customDays ?: JSONObject.NULL)
            .put("p_reason", reason.ifBlank { "تفعيل يدوي من الأدمن" })
        return when (val res = callRpc(session, "admin_manual_activate_subscription", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminManagePlan(
        context: Context,
        session: SupabaseSession,
        id: String?,
        code: String,
        name: String,
        description: String,
        billingPeriod: String,
        price: Double,
        currency: String,
        durationDays: Int,
        discountPercent: Double,
        isActive: Boolean,
        currencyName: String,
        currencySymbol: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val validId = id?.takeIf {
            it.matches(Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"))
        }
        val safeCurrency = MoneyUtils.normalizePlanCurrency(currency)
        val currMeta = MoneyUtils.getCurrencyMetadata(safeCurrency, currencyName, currencySymbol)
        val params = JSONObject()
            .put("p_id", validId ?: JSONObject.NULL)
            .put("p_code", code.trim())
            .put("p_name", name.trim())
            .put("p_description", description.trim())
            .put("p_billing_period", billingPeriod)
            .put("p_price", MoneyUtils.roundMoney2(price))
            .put("p_currency", safeCurrency)
            .put("p_duration_days", durationDays)
            .put("p_discount_percent", discountPercent)
            .put("p_is_active", isActive)
            .put("p_currency_name", currMeta.name)
            .put("p_currency_symbol", currMeta.symbol)
        return when (val res = callRpc(session, "admin_manage_plan", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminUpdateTrialConfig(
        context: Context,
        session: SupabaseSession,
        trialMode: String,
        defaultTrialDays: Int,
        defaultOperationsLimit: Int,
        startTrigger: String,
        defaultGraceDays: Int,
        supportContact: String,
        adminWhatsappNumber: String,
        transferInstructions: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val params = JSONObject()
            .put("p_trial_mode", trialMode)
            .put("p_default_trial_days", defaultTrialDays)
            .put("p_default_operations_limit", defaultOperationsLimit)
            .put("p_start_trigger", startTrigger)
            .put("p_default_grace_days", defaultGraceDays)
            .put("p_support_contact", supportContact.trim())
            .put("p_admin_whatsapp_number", adminWhatsappNumber.trim())
            .put("p_transfer_instructions", transferInstructions.trim())
        return when (val res = callRpc(session, "admin_update_trial_config", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminReviewPayment(
        context: Context,
        session: SupabaseSession,
        paymentId: String,
        decision: String,
        customDays: Int?,
        customExpiresAtMs: Long?,
        rejectionReason: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val params = JSONObject()
            .put("p_payment_id", paymentId)
            .put("p_decision", decision.uppercase())
            .put("p_custom_days", customDays ?: JSONObject.NULL)
            .put("p_custom_expires_at", customExpiresAtMs?.let { isoUtc(it) } ?: JSONObject.NULL)
            .put("p_rejection_reason", rejectionReason.trim())
        return when (val res = callRpc(session, "admin_review_payment", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminSetWorkerSuspended(
        context: Context,
        session: SupabaseSession,
        workerAccountId: String,
        suspend: Boolean,
        reason: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val params = JSONObject()
            .put("p_worker_account_id", workerAccountId)
            .put("p_suspend", suspend)
            .put("p_reason", reason.trim().ifBlank { if (suspend) "إيقاف مؤقت للعامل" else "إلغاء إيقاف العامل" })
        return when (val res = callRpc(session, "admin_set_worker_suspended", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminUpdateUserTier(
        context: Context,
        session: SupabaseSession,
        userId: String,
        accountTier: String,
        maxWorkers: Int,
        reason: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val resolvedTier = if (accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            AccountTier.ENTERPRISE
        } else {
            AccountTier.INDIVIDUAL
        }
        val resolvedLimit = if (resolvedTier == AccountTier.INDIVIDUAL) 1 else maxWorkers.coerceAtLeast(1)
        val params = JSONObject()
            .put("p_user_id", userId)
            .put("p_account_tier", resolvedTier)
            .put("p_max_workers", resolvedLimit)
            .put("p_reason", reason.trim().ifBlank { "تحديث نوع الحساب وحد العمال" })
        return when (val res = callRpc(session, "admin_update_user_tier", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminGrantReferralReward(
        context: Context,
        session: SupabaseSession,
        request: GrantReferralRewardRequest
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val safeType = request.rewardType.trim().uppercase().ifBlank { "DAYS" }
        val safeTarget = request.rewardTarget.trim().uppercase().ifBlank { "REFERRER" }
        val validPlanId = request.rewardPlanId?.takeIf {
            it.matches(Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"))
        }
        val params = JSONObject()
            .put("p_invited_profile_id", request.invitedProfileId.trim())
            .put("p_reward_type", safeType)
            .put("p_reward_value", request.rewardValue.trim())
            .put("p_reward_days", request.rewardDays.coerceIn(0, 3650))
            .put("p_reward_plan_id", if (validPlanId != null) validPlanId else JSONObject.NULL)
            .put("p_reward_points", request.rewardPoints.coerceIn(0, 1_000_000))
            .put("p_reward_target", safeTarget)
            .put("p_reason", request.reason.trim())
            .put("p_queue_sms", request.queueSms)
        return when (val res = callRpc(session, "grant_referral_reward", params)) {
            is TransportCallResult.Success -> {
                val body = res.data
                val succeeded = body.optBoolean("success", true)
                val alreadyGranted = body.optBoolean("already_granted", false)
                if (!succeeded || alreadyGranted) {
                    val serverMessage = body.optString("message", "").trim().ifBlank {
                        if (alreadyGranted) {
                            "تم منح مكافأة هذه الدعوة مسبقاً ولا يمكن تكرارها."
                        } else {
                            "تعذر منح مكافأة الدعوة."
                        }
                    }
                    TransportCallResult.HttpError(
                        code = if (alreadyGranted) 409 else 400,
                        message = serverMessage,
                        isRetryable = false
                    )
                } else {
                    TransportCallResult.Success(true)
                }
            }
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminRetryRewardSms(
        context: Context,
        session: SupabaseSession,
        smsRequestId: String,
        reason: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val params = JSONObject()
            .put("p_sms_request_id", smsRequestId.trim())
            .put("p_reason", reason.trim().ifBlank { "إعادة محاولة إرسال رسالة المكافأة" })
        return when (val res = callRpc(session, "admin_retry_reward_sms", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun adminManagePlanExtended(
        context: Context,
        session: SupabaseSession,
        id: String?,
        code: String,
        name: String,
        description: String,
        billingPeriod: String,
        price: Double,
        currency: String,
        durationDays: Int,
        discountPercent: Double,
        isActive: Boolean,
        currencyName: String,
        currencySymbol: String,
        accountTier: String,
        maxWorkers: Int,
        operationsLimit: Int?,
        features: String
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val validId = id?.takeIf {
            it.matches(Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"))
        }
        val safeCurrency = MoneyUtils.normalizePlanCurrency(currency)
        val currMeta = MoneyUtils.getCurrencyMetadata(safeCurrency, currencyName, currencySymbol)
        val resolvedTier = if (accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            AccountTier.ENTERPRISE
        } else {
            AccountTier.INDIVIDUAL
        }
        val resolvedLimit = if (resolvedTier == AccountTier.INDIVIDUAL) 1 else maxWorkers.coerceAtLeast(1)
        val params = JSONObject()
            .put("p_id", validId ?: JSONObject.NULL)
            .put("p_code", code.trim())
            .put("p_name", name.trim())
            .put("p_description", description.trim())
            .put("p_billing_period", billingPeriod)
            .put("p_price", MoneyUtils.roundMoney2(price))
            .put("p_currency", safeCurrency)
            .put("p_duration_days", durationDays)
            .put("p_discount_percent", discountPercent)
            .put("p_is_active", isActive)
            .put("p_currency_name", currMeta.name)
            .put("p_currency_symbol", currMeta.symbol)
            .put("p_account_tier", resolvedTier)
            .put("p_max_workers", resolvedLimit)
            .put("p_operations_limit", operationsLimit ?: JSONObject.NULL)
            .put("p_features", features.trim())
        return when (val res = callRpc(session, "admin_manage_plan", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun uploadCloudBackupBytes(
        context: Context,
        session: SupabaseSession,
        objectPath: String,
        bytes: ByteArray
    ): TransportCallResult<String> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanPath = objectPath.trimStart('/')
        val encodedSegments = cleanPath.split('/').joinToString("/") { android.net.Uri.encode(it) }
        return try {
            val mimeType = when {
                cleanPath.endsWith(".json.gz", ignoreCase = true) ||
                    cleanPath.endsWith(".gz", ignoreCase = true) -> "application/gzip"
                cleanPath.endsWith(".json", ignoreCase = true) -> "application/json"
                else -> "application/zip"
            }
            val backupMediaType = mimeType.toMediaType()
            val req = Request.Builder()
                .url("${baseUrl()}/storage/v1/object/worker-backups/$encodedSegments")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("x-upsert", "true")
                .addHeader("Content-Type", mimeType)
                .post(bytes.toRequestBody(backupMediaType))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return TransportCallResult.HttpError(
                        resp.code,
                        text.ifBlank { "HTTP ${resp.code}" },
                        resp.code >= 500 || resp.code == 429
                    )
                }
                TransportCallResult.Success(cleanPath)
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun downloadCloudBackupBytes(
        context: Context,
        session: SupabaseSession,
        objectPath: String
    ): TransportCallResult<ByteArray> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val cleanPath = objectPath.trimStart('/')
        val encodedSegments = cleanPath.split('/').joinToString("/") { android.net.Uri.encode(it) }
        return try {
            val req = Request.Builder()
                .url("${baseUrl()}/storage/v1/object/worker-backups/$encodedSegments")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errText = resp.body?.string().orEmpty()
                    return TransportCallResult.HttpError(
                        resp.code,
                        errText.ifBlank { "HTTP ${resp.code}" },
                        resp.code >= 500 || resp.code == 429
                    )
                }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (bytes.isEmpty()) {
                    return TransportCallResult.HttpError(404, "ملف النسخة الاحتياطية السحابي فارغ", false)
                }
                TransportCallResult.Success(bytes)
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun listCloudBackupObjects(
        context: Context,
        session: SupabaseSession,
        folderPrefix: String
    ): TransportCallResult<List<String>> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        return try {
            val payload = JSONObject()
                .put("prefix", folderPrefix.trim('/'))
                .put("limit", 20)
                .put("offset", 0)
                .put(
                    "sortBy",
                    JSONObject()
                        .put("column", "updated_at")
                        .put("order", "desc")
                )
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/storage/v1/object/list/worker-backups")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", "application/json")
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return TransportCallResult.HttpError(
                        resp.code,
                        text.ifBlank { "HTTP ${resp.code}" },
                        resp.code >= 500 || resp.code == 429
                    )
                }
                val arr = if (text.isBlank()) JSONArray() else JSONArray(text)
                val out = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val name = arr.optJSONObject(i)?.optString("name", "")?.trim().orEmpty()
                    if (name.endsWith(".json.gz", ignoreCase = true) ||
                        name.endsWith(".gz", ignoreCase = true) ||
                        name.endsWith(".json", ignoreCase = true) ||
                        name.endsWith(".zip", ignoreCase = true)
                    ) {
                        val cleanPrefix = folderPrefix.trim('/')
                        out.add(if (cleanPrefix.isBlank()) name else "$cleanPrefix/$name")
                    }
                }
                TransportCallResult.Success(out)
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun recordCloudBackupMetadata(
        context: Context,
        session: SupabaseSession,
        objectPath: String,
        status: String,
        errorMessage: String,
        sizeBytes: Long,
        backupAtMs: Long
    ): TransportCallResult<Boolean> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val params = JSONObject()
            .put("p_object_path", objectPath)
            .put("p_status", status)
            .put("p_error", errorMessage.take(300))
            .put("p_size_bytes", sizeBytes)
            .put("p_backup_at", isoUtc(backupAtMs))
        return when (val res = callRpc(session, "record_cloud_backup_metadata", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(res.data.optBoolean("success", true))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }
}
