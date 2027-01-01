package com.example.sync

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.example.BuildConfig
import com.example.data.*
import com.example.util.AccountClosure
import com.example.util.AccountClosureGuard
import com.example.util.AppErrorFormatter
import com.example.util.CompanySettings
import com.example.util.CompanySettingsStore
import com.example.util.EmployeeRegistryManager
import com.example.util.GoogleSignInHelper
import com.example.util.GuestTrialManager
import com.example.util.GuestTrialState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import kotlin.math.min

sealed interface SyncRunResult {
    data class Success(val syncedEventsCount: Int, val pendingEventsCount: Int = 0) : SyncRunResult
    data class DeferredConfigMissing(val message: String) : SyncRunResult
    data class RetryLater(val message: String = "retry") : SyncRunResult
}

sealed interface AuthActionResult {
    data class Success(
        val account: LocalAccountEntity,
        val recoveredWorkersCount: Int = 0,
        val recoveredOperationsCount: Int = 0,
        val recoveredWorkers: List<String> = emptyList(),
        val cloudSyncWarning: String? = null
    ) : AuthActionResult
    data class Error(val message: String) : AuthActionResult
}

data class CloudRecoverySummary(
    val workersCount: Int,
    val operationsCount: Int,
    val transactionsCount: Int,
    val salaryHistoriesCount: Int,
    val leavesCount: Int,
    val pieceTypesCount: Int,
    val currenciesCount: Int,
    val recoveredWorkers: List<String>,
    val activeWorker: String?,
    val spendingHistoriesCount: Int = 0
)

sealed interface CloudRecoveryOutcome {
    data class Success(val summary: CloudRecoverySummary) : CloudRecoveryOutcome
    data class Error(val message: String, val isNotAuthenticated: Boolean = false) : CloudRecoveryOutcome
}

sealed interface PlansRefreshOutcome {
    data class Success(val account: LocalAccountEntity, val plansCount: Int) : PlansRefreshOutcome
    data class Error(val message: String, val account: LocalAccountEntity? = null) : PlansRefreshOutcome
}

sealed interface AdminActionResult<out T> {
    data class Success<T>(val data: T) : AdminActionResult<T>
    data class Error(
        val message: String,
        val isOffline: Boolean = false,
        val isForbidden: Boolean = false
    ) : AdminActionResult<Nothing>
}

data class ManualPaymentSubmission(
    val payment: CachedPaymentEntity,
    val whatsAppUrl: String,
    val queuedOffline: Boolean
)

object SyncManager {
    private const val TAG = "SyncManager"
    private const val TAG_AUTH = "SyncAuth"
    private const val TAG_CLOUD_RECOVERY = "CloudRecovery"
    private const val TAG_PLANS_SYNC = "PlansSync"
    private const val TAG_ROOM_DB = "RoomDatabase"
    const val DEFAULT_TRIAL_DAYS = 5L
    const val DEFAULT_TRIAL_OPS_LIMIT = 20
    const val DEFAULT_GRACE_DAYS = 3
    const val DEFAULT_ADMIN_WHATSAPP = "967778383570"
    const val TRIAL_EXPIRED_MESSAGE =
        "انتهت الفترة التجريبية المجانية.\nللاستمرار في استخدام جميع وظائف التطبيق، يرجى الاشتراك وتفعيل حسابك."
    const val DEFAULT_TRANSFER_INSTRUCTIONS =
        "التحويل البنكي / الحوالة: يرجى التحويل وإرسال صورة إيصال الدفع عبر واتساب لإتمام التفعيل بعد مراجعة الأدمن."
    private const val ONE_DAY_MS = 86_400_000L
    private const val PREF_TIME_GUARD = "sync_time_guard_prefs"
    private const val KEY_LAST_MONOTONIC_WALL_MS = "last_monotonic_wall_ms"
    private const val KEY_LAST_MONOTONIC_ELAPSED_MS = "last_monotonic_elapsed_ms"
    const val KEY_CLOUD_LINKED_WORKER = "cloud_linked_worker_key"
    const val KEY_PENDING_REFERRAL_CODE = "pending_referred_by_code"
    const val KEY_CLOUD_OWNER_USER_ID = "cloud_owner_user_id"
    const val KEY_CLOUD_OWNER_EMAIL = "cloud_owner_email"
    const val KEY_CLOUD_OWNED_WORKERS = "cloud_owned_workers"
    const val KEY_CANONICAL_PROFILE_ID = "cloud_canonical_profile_id"
    const val KEY_CLOUD_BACKUP_OWNER_UID = "cloud_backup_owner_uid"
    const val KEY_KNOWN_PROFILE_AUTH_UIDS = "cloud_known_profile_auth_uids"

    enum class PhoneLinkMode {
        PHONE_CHANGE,
        RELINK_EXISTING_PHONE
    }

    private data class PendingPhoneLinkState(
        val phoneE164: String,
        val mode: PhoneLinkMode,
        val challengeSecret: String? = null,
        val previousSession: SupabaseSession
    )

    @Volatile
    private var pendingPhoneLinkState: PendingPhoneLinkState? = null

    private val initMutex = Mutex()
    private val syncMutex = Mutex()
    private val recoveryMutex = Mutex()

    @Volatile
    private var transport: SupabaseTransport = SupabaseClient

    @Volatile
    private var wallClockProvider: () -> Long = { System.currentTimeMillis() }

    @Volatile
    private var elapsedRealtimeProvider: () -> Long = { SystemClock.elapsedRealtime() }

    @Volatile
    private var connectivityProvider: ((Context) -> Boolean)? = null

    internal fun setTestHooks(
        testTransport: SupabaseTransport? = null,
        wallClock: (() -> Long)? = null,
        elapsedClock: (() -> Long)? = null,
        isOnline: ((Context) -> Boolean)? = null
    ) {
        if (testTransport != null) transport = testTransport
        if (wallClock != null) wallClockProvider = wallClock
        if (elapsedClock != null) elapsedRealtimeProvider = elapsedClock
        if (isOnline != null) connectivityProvider = isOnline
    }

    internal fun resetTestHooks() {
        transport = SupabaseClient
        wallClockProvider = { System.currentTimeMillis() }
        elapsedRealtimeProvider = { SystemClock.elapsedRealtime() }
        connectivityProvider = null
    }

    @Suppress("DEPRECATION")
    fun isInternetAvailable(context: Context): Boolean {
        connectivityProvider?.let { return it(context) }
        return try {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val active = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(active) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            } else {
                cm.activeNetworkInfo?.isConnected == true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun db(context: Context) = SyncDatabase.getInstance(context)

    fun observeAccount(context: Context): Flow<LocalAccountEntity?> = db(context).syncDao().observeAccount()
    fun observePendingCount(context: Context): Flow<Int> = db(context).syncDao().observePendingCount()
    fun observePlans(context: Context): Flow<List<CachedPlanEntity>> = db(context).syncDao().observePlans()
    fun observePayments(context: Context): Flow<List<CachedPaymentEntity>> = db(context).syncDao().observePayments()

    suspend fun getAccountDirect(context: Context): LocalAccountEntity? = db(context).syncDao().getAccountDirect()

    private suspend fun upsertSealedAccount(
        context: Context,
        dao: SyncDao,
        account: LocalAccountEntity
    ) {
        dao.upsertAccount(account)
        LicenseSecurityManager.sealLicense(context, account)
    }

    /**
     * Computes a tamper-resistant timestamp:
     * Combines last verified server time, Keystore HMAC-sealed monotonic wall/elapsed floor,
     * and standard monotonic elapsed delta, preventing users from bypassing expiration
     * by rewinding the Android system clock offline.
     */
    fun currentVerifiedUtcMs(context: Context, account: LocalAccountEntity?): Long {
        val rawWallNow = wallClockProvider()
        val elapsedNow = elapsedRealtimeProvider()
        val prefs = context.applicationContext.getSharedPreferences(PREF_TIME_GUARD, Context.MODE_PRIVATE)
        val savedWall = prefs.getLong(KEY_LAST_MONOTONIC_WALL_MS, 0L)
        val savedElapsed = prefs.getLong(KEY_LAST_MONOTONIC_ELAPSED_MS, 0L)
        val guardDeviceId = account?.deviceId?.takeIf { it.isNotBlank() }
            ?: DeviceIdentityProvider.getOrCreateDeviceId(context)

        var bestNow = rawWallNow
        if (savedWall > 0L && elapsedNow >= savedElapsed) {
            val monotonicAdvanced = savedWall + (elapsedNow - savedElapsed)
            if (monotonicAdvanced > bestNow) {
                bestNow = monotonicAdvanced
            }
        }
        val (sealedWall, _) = LicenseSecurityManager.recordMonotonicClockAnchor(
            context = context,
            deviceId = guardDeviceId,
            wallMs = bestNow,
            elapsedMs = elapsedNow
        )
        if (sealedWall > bestNow) {
            bestNow = sealedWall
        }
        if (account != null) {
            val serverAnchor = account.lastServerVerifiedAt
            if (serverAnchor != null && account.lastElapsedRealtimeMs > 0L && elapsedNow >= account.lastElapsedRealtimeMs) {
                val serverMonotonic = serverAnchor + (elapsedNow - account.lastElapsedRealtimeMs)
                if (serverMonotonic > bestNow) bestNow = serverMonotonic
            }
            val wallWithOffset = rawWallNow + account.serverTimeOffsetMs
            if (wallWithOffset > bestNow) bestNow = wallWithOffset
            if (bestNow < account.createdAt) bestNow = account.createdAt
        }

        if (bestNow > savedWall || elapsedNow < savedElapsed) {
            prefs.edit()
                .putLong(KEY_LAST_MONOTONIC_WALL_MS, bestNow)
                .putLong(KEY_LAST_MONOTONIC_ELAPSED_MS, elapsedNow)
                .apply()
            LicenseSecurityManager.recordMonotonicClockAnchor(
                context = context,
                deviceId = guardDeviceId,
                wallMs = bestNow,
                elapsedMs = elapsedNow
            )
        }
        return bestNow
    }

    fun getAccountSecurityReport(context: Context, account: LocalAccountEntity?): AppIntegrityReport {
        val guardDeviceId = account?.deviceId?.takeIf { it.isNotBlank() }
            ?: DeviceIdentityProvider.getOrCreateDeviceId(context)
        val clockRewind = LicenseSecurityManager.isClockRewindDetected(
            context = context,
            deviceId = guardDeviceId,
            rawWallNow = wallClockProvider(),
            elapsedNow = elapsedRealtimeProvider()
        )
        val tampered = LicenseSecurityManager.isLicenseTampered(context, account)
        return AppIntegrityHelper.evaluate(
            context = context,
            isClockRewindDetected = clockRewind,
            isLicenseTampered = tampered
        )
    }

    suspend fun ensureInitializedOffline(context: Context): LocalAccountEntity = initMutex.withLock {
        val dao = db(context).syncDao()
        val existing = dao.getAccountDirect()
        val now = currentVerifiedUtcMs(context, existing)
        val elapsedNow = elapsedRealtimeProvider()
        val meta = DeviceIdentityProvider.getDeviceMetadata(context)

        val account = if (existing == null) {
            val localUserId = DeviceIdentityProvider.getOrCreateLocalUserId(context)
            val trialEnd = now + DEFAULT_TRIAL_DAYS * ONE_DAY_MS
            val graceEnd = trialEnd + DEFAULT_GRACE_DAYS * ONE_DAY_MS
            val created = LocalAccountEntity(
                localUserId = localUserId,
                deviceId = meta.deviceId,
                accountStatus = AccountStatus.TRIAL,
                trialStartedAt = now,
                trialEndsAt = trialEnd,
                accessUntil = trialEnd,
                trialOperationsLimit = DEFAULT_TRIAL_OPS_LIMIT,
                trialOperationsUsed = 0,
                graceDays = DEFAULT_GRACE_DAYS,
                graceUntil = graceEnd,
                canWrite = true,
                lastElapsedRealtimeMs = elapsedNow,
                appVersion = meta.appVersion,
                createdAt = now
            )
            upsertSealedAccount(context, dao, created)
            dao.insertInstallEvent(
                LocalInstallEventEntity(
                    installId = UUID.randomUUID().toString(),
                    localUserId = localUserId,
                    deviceId = meta.deviceId,
                    appVersion = meta.appVersion,
                    versionCode = meta.versionCode,
                    isUpgradedInstall = false,
                    installedAt = now
                )
            )
            created
        } else {
            // Track app upgrade install events idempotently without ever resetting trial dates
            val lastVersion = dao.getFirstInstallEvent()?.appVersion
            if (lastVersion != null && existing.appVersion != meta.appVersion) {
                dao.insertInstallEvent(
                    LocalInstallEventEntity(
                        installId = UUID.randomUUID().toString(),
                        localUserId = existing.localUserId,
                        deviceId = meta.deviceId,
                        appVersion = meta.appVersion,
                        versionCode = meta.versionCode,
                        isUpgradedInstall = true,
                        installedAt = now
                    )
                )
                val updated = existing.copy(appVersion = meta.appVersion)
                upsertSealedAccount(context, dao, updated)
                updated
            } else {
                existing
            }
        }

        if (!account.initialBackfillDone) {
            backfillExistingWorkersToQueue(context, dao, account)
        }
        account
    }

    private suspend fun isDefaultSqliteDbUntouchedOrEmpty(context: Context): Boolean {
        val defaultDbFile = context.getDatabasePath(AppDatabase.getDatabaseNameForUser(null))
        if (!defaultDbFile.exists()) return true
        return try {
            val workerDb = AppDatabase.getDatabaseForUser(context, null)
            val hasTx = workerDb.transactionDao().getAllTransactionsIncludingDeletedDirect().any { !it.isDeleted }
            val hasLeave = workerDb.leaveDao().getAllLeavesIncludingDeletedDirect().any { !it.isDeleted }
            val hasPieces = workerDb.pieceTypeDao().getAllPieceTypesIncludingDeletedDirect().any { !it.isDeleted }
            val hasHist = workerDb.salaryHistoryDao().getAllSalaryHistoriesIncludingDeletedDirect().any { !it.isDeleted }
            if (hasTx || hasLeave || hasPieces || hasHist) return false
            val settings = workerDb.salaryDao().getSalarySettingsDirect()
            val empName = settings?.employeeName?.trim().orEmpty()
            settings == null || (
                (empName.isBlank() || empName.equals("حساب_افتراضي", ignoreCase = true)) &&
                    kotlin.math.abs(settings.monthlySalary - 150_000.0) < 0.01 &&
                    kotlin.math.abs(settings.openingBalance) < 0.01 &&
                    settings.priorSpendingsAmount == 0.0 &&
                    settings.priorDrawsAmount == 0.0 &&
                    settings.priorAbsenceCount == 0
                )
        } catch (_: Exception) {
            true
        }
    }

    private suspend fun hasRealLocalWorkerData(context: Context): Boolean {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val users = (prefs.getStringSet("registered_users", emptySet()) ?: emptySet())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toMutableSet()
        prefs.getString("active_user", null)?.trim()?.takeIf { it.isNotBlank() }?.let { users.add(it) }
        if (users.isEmpty()) {
            return !isDefaultSqliteDbUntouchedOrEmpty(context)
        }
        return users.any { !isUntouchedDefaultPlaceholderWorker(context, it) }
    }

    private suspend fun backfillExistingWorkersToQueue(
        context: Context,
        dao: SyncDao,
        account: LocalAccountEntity
    ) {
        try {
            val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            val users = prefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
            val active = prefs.getString("active_user", null)
            if (!active.isNullOrBlank()) users.add(active)

            val workerKeys: List<String?> = if (users.isEmpty()) {
                if (isDefaultSqliteDbUntouchedOrEmpty(context)) emptyList() else listOf(null)
            } else {
                users.filterNot { isUntouchedDefaultPlaceholderWorker(context, it) }
            }
            for (workerKey in workerKeys) {
                val workerDb = AppDatabase.getDatabaseForUser(context, workerKey)
                val settings = workerDb.salaryDao().getSalarySettingsDirect()
                val normalizedKey = workerKey?.trim().orEmpty().ifBlank {
                    settings?.employeeName?.trim().orEmpty().ifBlank { "default" }
                }
                if (settings != null && (settings.employeeName.isNotBlank() || workerKey != null)) {
                    enqueueInternal(
                        dao = dao,
                        entityType = "WORKER",
                        operation = "UPSERT",
                        localKey = normalizedKey,
                        payload = workerPayload(normalizedKey, settings),
                        eventId = UUID.nameUUIDFromBytes("backfill_worker:$normalizedKey".toByteArray()).toString()
                    )
                }
                workerDb.transactionDao().getAllTransactionsIncludingDeletedDirect().forEach { tx ->
                    enqueueInternal(
                        dao = dao,
                        entityType = "TRANSACTION",
                        operation = if (tx.isDeleted) "DELETE" else "UPSERT",
                        localKey = normalizedKey,
                        payload = txPayload(normalizedKey, tx),
                        eventId = UUID.nameUUIDFromBytes("backfill_tx:${tx.clientUuid}".toByteArray()).toString()
                    )
                }
                workerDb.salaryHistoryDao().getAllSalaryHistoriesIncludingDeletedDirect().forEach { h ->
                    enqueueInternal(
                        dao = dao,
                        entityType = "SALARY_HISTORY",
                        operation = if (h.isDeleted) "DELETE" else "UPSERT",
                        localKey = normalizedKey,
                        payload = salaryHistoryPayload(normalizedKey, h),
                        eventId = UUID.nameUUIDFromBytes("backfill_sh:${h.clientUuid}".toByteArray()).toString()
                    )
                }
                workerDb.spendingHistoryDao().getAllSpendingHistoriesIncludingDeletedDirect().forEach { sp ->
                    enqueueInternal(
                        dao = dao,
                        entityType = "SPENDING_HISTORY",
                        operation = if (sp.isDeleted) "DELETE" else "UPSERT",
                        localKey = normalizedKey,
                        payload = spendingHistoryPayload(normalizedKey, sp),
                        eventId = UUID.nameUUIDFromBytes("backfill_sph:${sp.clientUuid}".toByteArray()).toString()
                    )
                }
                workerDb.leaveDao().getAllLeavesIncludingDeletedDirect().forEach { l ->
                    enqueueInternal(
                        dao = dao,
                        entityType = "LEAVE",
                        operation = if (l.isDeleted) "DELETE" else "UPSERT",
                        localKey = normalizedKey,
                        payload = leavePayload(normalizedKey, l),
                        eventId = UUID.nameUUIDFromBytes("backfill_leave:${l.clientUuid}".toByteArray()).toString()
                    )
                }
                workerDb.pieceTypeDao().getAllPieceTypesIncludingDeletedDirect().forEach { pt ->
                    enqueueInternal(
                        dao = dao,
                        entityType = "PIECE_TYPE",
                        operation = if (pt.isDeleted) "DELETE" else "UPSERT",
                        localKey = normalizedKey,
                        payload = pieceTypePayload(normalizedKey, pt),
                        eventId = UUID.nameUUIDFromBytes("backfill_pt:${pt.clientUuid}".toByteArray()).toString()
                    )
                }
                workerDb.currencyDao().getAllCurrenciesDirect()
                    .filter { it.isCustom || (settings != null && it.name == settings.currency) }
                    .forEach { cur ->
                        enqueueInternal(
                            dao = dao,
                            entityType = "CURRENCY",
                            operation = "UPSERT",
                            localKey = normalizedKey,
                            payload = currencyPayload(normalizedKey, cur, isDeleted = false),
                            eventId = UUID.nameUUIDFromBytes("backfill_currency:$normalizedKey:${cur.id}".toByteArray()).toString()
                        )
                    }
            }
            upsertSealedAccount(context, dao, account.copy(initialBackfillDone = true))
        } catch (e: Exception) {
            Log.e(TAG, "Error during initial backfill", e)
        }
    }

    suspend fun syncNow(context: Context): SyncRunResult = syncMutex.withLock {
        val account0 = ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        dao.resetInFlightToPending()

        if (!transport.isConfigured()) {
            val pending = dao.getPendingCountDirect()
            return@withLock SyncRunResult.DeferredConfigMissing(
                AppErrorFormatter.withCode(
                    "المفتاح السحابي غير مضاف بعد. تم حفظ $pending عملية محلياً وستُرسل فور الإعداد.",
                    "SYNC-CFG-MISSING"
                )
            )
        }

        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return@withLock SyncRunResult.RetryLater(
                AppErrorFormatter.withCode(
                    "لا يوجد اتصال بالإنترنت حالياً؛ تم حفظ العمليات محلياً وستُرسل عند عودة الاتصال.",
                    "SYNC-OFFLINE"
                )
            )
        }

        val sessionRes = transport.ensureSession(context)
        val session = when (sessionRes) {
            is TransportCallResult.Success -> sessionRes.data
            is TransportCallResult.NotConfigured -> {
                return@withLock SyncRunResult.DeferredConfigMissing(
                    AppErrorFormatter.withCode("المفتاح السحابي غير مضاف", "SYNC-CFG-MISSING")
                )
            }
            is TransportCallResult.HttpError -> {
                if (SupabaseClient.isAnonymousSignInDisabledError(sessionRes.code, sessionRes.message)) {
                    Log.i(TAG, "syncNow deferred: anonymous sign-in disabled; waiting for user sign-in")
                    return@withLock SyncRunResult.DeferredConfigMissing(
                        AppErrorFormatter.withCode(
                            "يرجى تسجيل الدخول أو إنشاء حساب سحابي لبدء المزامنة (بياناتك محفوظة محلياً).",
                            "SYNC-AUTH-REQUIRED"
                        )
                    )
                }
                return@withLock SyncRunResult.RetryLater(
                    AppErrorFormatter.withCode(
                        friendlySyncError("التحقق من الجلسة", sessionRes.code, sessionRes.message),
                        AppErrorFormatter.httpCode("SYNC-SESS", sessionRes.code, sessionRes.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                return@withLock SyncRunResult.RetryLater(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء التحقق من الجلسة: ${sessionRes.message}",
                        AppErrorFormatter.networkCode("SYNC-SESS", sessionRes.message)
                    )
                )
            }
        }

        val meta = DeviceIdentityProvider.getDeviceMetadata(context)
        val firstInstall = dao.getFirstInstallEvent()

        // Ensure localUserId is a single consistent valid UUID across bootstrap, batch sync, and status RPCs.
        var account = if (SupabaseClient.isValidUuid(account0.localUserId)) {
            account0
        } else {
            val repaired = account0.copy(localUserId = SupabaseClient.ensureValidUuid(account0.localUserId))
            upsertSealedAccount(context, dao, repaired)
            Log.w(TAG, "Repaired malformed localUserId before syncNow for supabaseUserId=${session.userId}")
            repaired
        }

        // 1) Bootstrap or link profile idempotently (with safe recovery fallback on HTTP errors)
        when (val bootRes = transport.bootstrapOfflineAccount(context, session, account, meta, firstInstall)) {
            is TransportCallResult.Success -> {
                account = applyServerStatus(context, dao, account, bootRes.data, session)
                dao.getPendingInstallEvents().forEach { inst ->
                    dao.markInstallEventSent(inst.installId, wallClockProvider())
                }
            }
            is TransportCallResult.HttpError -> {
                Log.w(TAG, "syncNow bootstrapOfflineAccount HttpError: code=${bootRes.code}, msg=${bootRes.message}")
                val isAuthOrPermError = bootRes.code == 401 || bootRes.code == 403
                if (isAuthOrPermError) {
                    return@withLock SyncRunResult.RetryLater(
                        AppErrorFormatter.withCode(
                            friendlySyncError("تهيئة الحساب", bootRes.code, bootRes.message),
                            AppErrorFormatter.httpCode("SYNC-BOOT", bootRes.code, bootRes.message),
                            replaceExisting = true
                        )
                    )
                }
                when (
                    val rec = recoverOrEnsureProfileAfterBootstrapHttpError(
                        context = context,
                        session = session,
                        account = account,
                        meta = meta,
                        firstInstall = firstInstall,
                        bootRes = bootRes,
                        codePrefix = "SYNC-BOOT",
                        actionLabel = "تعذر تشغيل دالة تهيئة الحساب الكاملة"
                    )
                ) {
                    is ProfileBootstrapRecoveryResult.Recovered -> {
                        account = applyServerStatus(context, dao, account, rec.status, session)
                    }
                    is ProfileBootstrapRecoveryResult.Failed -> {
                        val detailed = friendlySyncError("تهيئة الحساب", bootRes.code, bootRes.message)
                        return@withLock SyncRunResult.RetryLater(
                            AppErrorFormatter.withCode(
                                detailed,
                                AppErrorFormatter.httpCode("SYNC-BOOT", bootRes.code, bootRes.message),
                                replaceExisting = true
                            )
                        )
                    }
                }
            }
            is TransportCallResult.NetworkError -> return@withLock SyncRunResult.RetryLater(
                AppErrorFormatter.withCode(
                    "تعذر الاتصال بالخادم أثناء تهيئة الحساب: ${bootRes.message}",
                    AppErrorFormatter.networkCode("SYNC-BOOT", bootRes.message)
                )
            )
            TransportCallResult.NotConfigured -> return@withLock SyncRunResult.DeferredConfigMissing(
                AppErrorFormatter.withCode("غير مهيأ", "SYNC-CFG-MISSING")
            )
        }

        // 2) Dispatch queued sync items with strict per-worker closure ordering barrier:
        //    For any worker with a pending/retryable/in-flight/deferred ACCOUNT_CLOSURE:
        //      a) All events with id < closure.id go to process_sync_batch FIRST.
        //      b) The closure executes ONLY via RPC close_worker_period (never inside process_sync_batch).
        //      c) All events with id > closure.id stay HARD-BLOCKED until close_worker_period succeeds
        //         (including idempotent already_closed: true).
        var totalSynced = 0
        var lastClosureError: String? = null
        while (true) {
            val allQueue = dao.getAllQueueItemsDirect()
            val unsynced = allQueue.filter {
                it.status == "PENDING" ||
                    it.status == "FAILED_RETRYABLE" ||
                    it.status == "IN_FLIGHT" ||
                    it.status == "DEFERRED_ACCESS"
            }
            if (unsynced.isEmpty()) break

            val nowDispatchMs = wallClockProvider()
            val earliestClosureByWorker = linkedMapOf<String, SyncQueueItemEntity>()
            unsynced.forEach { item ->
                if (item.entityType == "ACCOUNT_CLOSURE") {
                    val wKey = workerBarrierKeyForItem(item) ?: "default"
                    if (!earliestClosureByWorker.containsKey(wKey)) {
                        earliestClosureByWorker[wKey] = item
                    }
                }
            }

            // Step A: dispatch non-closure events that are NOT behind any pending closure barrier for their worker
            val batch = unsynced.filter { item ->
                if (item.entityType == "ACCOUNT_CLOSURE") return@filter false
                if (item.status != "PENDING" && item.status != "FAILED_RETRYABLE") return@filter false
                if (item.nextRetryAt > nowDispatchMs) return@filter false
                val wKey = workerBarrierKeyForItem(item)
                if (wKey != null) {
                    val barrier = earliestClosureByWorker[wKey]
                    if (barrier != null && item.id > barrier.id) {
                        return@filter false
                    }
                }
                true
            }.take(25)

            if (batch.isNotEmpty()) {
                val batchIds = batch.map { it.eventId }
                dao.markInFlight(batchIds)

                when (val batchRes = transport.processSyncBatch(context, session, account, meta, batch)) {
                    is TransportCallResult.Success -> {
                        val acked = batchRes.data.ackedEventIds
                        val deferredFromServer = batchRes.data.deferredEventIds
                        val now = wallClockProvider()
                        if (acked.isNotEmpty()) {
                            dao.markSynced(acked.toList(), now)
                            // V-002: propagate SYNCED state back into each worker's local transactions table.
                            val ackedTxByWorker = linkedMapOf<String, MutableList<String>>()
                            batch.forEach { qItem ->
                                if (qItem.eventId in acked && qItem.entityType == "TRANSACTION") {
                                    val txUuid = try {
                                        JSONObject(qItem.payloadJson).optString("client_uuid", "").trim()
                                    } catch (_: Exception) {
                                        ""
                                    }
                                    val workerKey = workerBarrierKeyForItem(qItem).orEmpty()
                                    if (txUuid.isNotBlank()) {
                                        ackedTxByWorker.getOrPut(workerKey) { mutableListOf() }.add(txUuid)
                                    }
                                }
                            }
                            ackedTxByWorker.forEach { (wKey, uuids) ->
                                try {
                                    val dbKey = wKey.takeIf { it.isNotBlank() && it != "default" }
                                    AppDatabase.getDatabaseForUser(context, dbKey)
                                        .transactionDao()
                                        .markTransactionsSynced(uuids)
                                } catch (t: Throwable) {
                                    Log.w("SyncManager", "markTransactionsSynced failed for worker=$wKey: ${t.message}")
                                }
                            }
                            totalSynced += acked.size
                        }
                        val unacked = batchIds.filterNot { acked.contains(it) }
                        if (unacked.isNotEmpty()) {
                            val deferredIds = unacked.filter {
                                deferredFromServer.contains(it) || !batchRes.data.canWrite
                            }
                            val retryableIds = unacked.filterNot { deferredIds.contains(it) }
                            if (deferredIds.isNotEmpty()) {
                                dao.markDeferredAccess(deferredIds, "الحساب مقيد بانتظار الاشتراك أو التفعيل")
                            }
                            if (retryableIds.isNotEmpty()) {
                                dao.markFailedRetryable(retryableIds, now + 60_000L, "بانتظار إعادة المحاولة")
                            }
                            account = applyServerStatus(context, dao, account, batchRes.data, session)
                            break
                        }
                        account = applyServerStatus(context, dao, account, batchRes.data, session)
                        continue
                    }
                    is TransportCallResult.HttpError -> {
                        val backoffMs = 30_000L * (1 shl min(batch.maxOf { it.retryCount }, 5))
                        val detailed = friendlySyncError("إرسال دفعة المزامنة", batchRes.code, batchRes.message)
                        dao.markFailedRetryable(batchIds, wallClockProvider() + backoffMs, detailed)
                        return@withLock SyncRunResult.RetryLater(
                            AppErrorFormatter.withCode(
                                detailed,
                                AppErrorFormatter.httpCode("SYNC-BATCH", batchRes.code, batchRes.message),
                                replaceExisting = true
                            )
                        )
                    }
                    is TransportCallResult.NetworkError -> {
                        val backoffMs = 20_000L * (1 shl min(batch.maxOf { it.retryCount }, 5))
                        dao.markFailedRetryable(batchIds, wallClockProvider() + backoffMs, batchRes.message)
                        return@withLock SyncRunResult.RetryLater(
                            AppErrorFormatter.withCode(
                                batchRes.message,
                                AppErrorFormatter.networkCode("SYNC-BATCH", batchRes.message)
                            )
                        )
                    }
                    TransportCallResult.NotConfigured -> {
                        dao.resetInFlightToPending()
                        return@withLock SyncRunResult.DeferredConfigMissing(
                            AppErrorFormatter.withCode("غير مهيأ", "SYNC-CFG-MISSING")
                        )
                    }
                }
            }

            // Step B: find earliest ready ACCOUNT_CLOSURE whose worker has NO earlier unsynced events at all
            val readyClosure = earliestClosureByWorker.entries.firstOrNull { (wKey, closureItem) ->
                if (closureItem.status != "PENDING" && closureItem.status != "FAILED_RETRYABLE") return@firstOrNull false
                if (closureItem.nextRetryAt > nowDispatchMs) return@firstOrNull false
                val hasEarlierForWorker = unsynced.any { other ->
                    other.id < closureItem.id && workerBarrierKeyForItem(other) == wKey
                }
                !hasEarlierForWorker
            }?.value ?: break

            val payloadObj = try {
                JSONObject(readyClosure.payloadJson)
            } catch (_: Exception) {
                JSONObject()
            }
            val closedByScope = payloadObj.optString("closed_by_user_id", "")
                .ifBlank { payloadObj.optJSONObject("snapshot")?.optString("closed_by_user_id", "").orEmpty() }
            if (payloadObj.optBoolean("local_only", false) ||
                AccountClosureGuard.isLocalOnlyScope(closedByScope) ||
                !isCloudIdentityConfirmedForClosures(account)
            ) {
                dao.markDeferredAccess(
                    listOf(readyClosure.eventId),
                    "إقفال محلي بانتظار تأكيد هوية الحساب السحابية"
                )
                continue
            }

            val closeUuid = payloadObj.optString("close_uuid", "")
                .ifBlank { payloadObj.optString("client_uuid", "") }
                .trim()
                .ifBlank { readyClosure.eventId }
            val workerKey = payloadObj.optString("local_worker_key", readyClosure.localEntityKey)
                .trim()
                .ifBlank { "default" }
            val periodStartMs = payloadObj.optLong("period_start_ms", 0L)
            val periodEndMs = payloadObj.optLong("period_end_ms", 0L)
            val openingBalance = payloadObj.optDouble("opening_balance", 0.0)
            val closingBalance = if (payloadObj.has("closing_balance") && !payloadObj.isNull("closing_balance")) {
                payloadObj.optDouble("closing_balance", 0.0)
            } else {
                payloadObj.optDouble("net_balance_carried_forward", 0.0)
            }
            val currency = payloadObj.optString("currency", "")
            val workMode = payloadObj.optString("work_mode", "MONTHLY").ifBlank { "MONTHLY" }
            val snapshotJson = payloadObj.optJSONObject("snapshot") ?: JSONObject()
                .put("earned_total", payloadObj.optDouble("earned_total", 0.0))
                .put("spending_total", payloadObj.optDouble("spending_total", 0.0))
                .put("draw_total", payloadObj.optDouble("draw_total", 0.0))
                .put("deposit_total", payloadObj.optDouble("deposit_total", 0.0))
                .put("absence_deduction_total", payloadObj.optDouble("absence_deduction_total", 0.0))
                .put("settlement_tx_uuid", closeUuid)
                .put("note", payloadObj.optString("note", ""))
                .put("closed_by_user_id", closedByScope)
                .put("closed_at_ms", payloadObj.optLong("closed_at_ms", wallClockProvider()))

            dao.markInFlight(listOf(readyClosure.eventId))
            when (
                val closeRes = transport.closeWorkerPeriod(
                    context = context,
                    session = session,
                    localUserId = account.localUserId,
                    deviceId = meta.deviceId,
                    localWorkerKey = workerKey,
                    closeUuid = closeUuid,
                    periodStartMs = periodStartMs,
                    periodEndMs = periodEndMs,
                    openingBalance = openingBalance,
                    closingBalance = closingBalance,
                    currency = currency,
                    workMode = workMode,
                    snapshotJson = snapshotJson
                )
            ) {
                is TransportCallResult.Success -> {
                    val now = wallClockProvider()
                    val canonicalCloseUuid = closeRes.data.closeUuid.trim().ifBlank { closeUuid }
                    dao.markSynced(listOf(readyClosure.eventId), now)
                    markLocalClosureAndSettlementSynced(context, workerKey, closeUuid, canonicalCloseUuid)
                    totalSynced += 1
                    continue
                }
                is TransportCallResult.HttpError -> {
                    val backoffMs = 30_000L * (1 shl min(readyClosure.retryCount, 5))
                    val detailed = friendlySyncError("إقفال الفترة المالية", closeRes.code, closeRes.message)
                    dao.markFailedRetryable(listOf(readyClosure.eventId), wallClockProvider() + backoffMs, detailed)
                    lastClosureError = AppErrorFormatter.withCode(
                        detailed,
                        AppErrorFormatter.httpCode("SYNC-CLOSE", closeRes.code, closeRes.message),
                        replaceExisting = true
                    )
                    continue
                }
                is TransportCallResult.NetworkError -> {
                    val backoffMs = 20_000L * (1 shl min(readyClosure.retryCount, 5))
                    dao.markFailedRetryable(listOf(readyClosure.eventId), wallClockProvider() + backoffMs, closeRes.message)
                    return@withLock SyncRunResult.RetryLater(
                        AppErrorFormatter.withCode(
                            closeRes.message,
                            AppErrorFormatter.networkCode("SYNC-CLOSE", closeRes.message)
                        )
                    )
                }
                TransportCallResult.NotConfigured -> {
                    dao.resetInFlightToPending()
                    return@withLock SyncRunResult.DeferredConfigMissing(
                        AppErrorFormatter.withCode("غير مهيأ", "SYNC-CFG-MISSING")
                    )
                }
            }
        }
        if (lastClosureError != null && totalSynced == 0) {
            return@withLock SyncRunResult.RetryLater(lastClosureError)
        }

        if (account.isAuthenticatedUser && !session.isAnonymous) {
            account = verifyAndPersistAdminFlag(context, dao, account, session)
        }

        val remaining = dao.getPendingCountDirect()
        return@withLock SyncRunResult.Success(syncedEventsCount = totalSynced, pendingEventsCount = remaining)
    }

    suspend fun refreshStatusFromServer(context: Context): LocalAccountEntity? {
        return when (val out = refreshStatusFromServerWithOutcome(context)) {
            is PlansRefreshOutcome.Success -> out.account
            is PlansRefreshOutcome.Error -> out.account
        }
    }

    suspend fun refreshStatusFromServerWithOutcome(context: Context): PlansRefreshOutcome = syncMutex.withLock {
        val account = ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        Log.d(TAG_PLANS_SYNC, "refreshStatusFromServer start: localUserId=${account.localUserId}, isAuth=${account.isAuthenticatedUser}")
        if (!transport.isConfigured()) {
            val msg = AppErrorFormatter.withCode(
                "الخدمة السحابية غير مهيأة؛ لم يتم جلب الباقات من الخادم.",
                "PLANS-CFG-MISSING"
            )
            Log.e(TAG_PLANS_SYNC, "Plans refresh aborted: Supabase not configured")
            return@withLock PlansRefreshOutcome.Error(msg, account)
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            val cachedCount = dao.getPlansDirect().size
            val msg = if (cachedCount > 0) {
                "لا يوجد اتصال بالإنترنت. تم الاحتفاظ بـ $cachedCount باقة مخزنة محلياً."
            } else {
                "لا يوجد اتصال بالإنترنت لتحديث الباقات من الخادم."
            }
            Log.w(TAG_PLANS_SYNC, "Plans refresh skipped offline (cached=$cachedCount)")
            return@withLock PlansRefreshOutcome.Error(
                AppErrorFormatter.withCode(msg, "PLANS-OFFLINE"),
                account
            )
        }
        val session = when (val sessionRes = transport.ensureSession(context)) {
            is TransportCallResult.Success -> sessionRes.data
            is TransportCallResult.HttpError -> {
                if (SupabaseClient.isAnonymousSignInDisabledError(sessionRes.code, sessionRes.message)) {
                    Log.i(TAG_PLANS_SYNC, "Anonymous sign-in disabled; loading public plans & config without auth session")
                    return@withLock when (val pubRes = transport.fetchPublicPlansAndConfig(context)) {
                        is TransportCallResult.Success -> {
                            val updatedAcc = applyPublicPlansAndConfig(context, dao, account, pubRes.data)
                            val cachedCount = dao.getPlansDirect().size
                            Log.d(TAG_PLANS_SYNC, "Public plans refresh completed: totalCachedPlans=$cachedCount")
                            PlansRefreshOutcome.Success(updatedAcc, cachedCount)
                        }
                        is TransportCallResult.HttpError -> {
                            Log.e(TAG_PLANS_SYNC, "fetchPublicPlansAndConfig HttpError: code=${pubRes.code}, msg=${pubRes.message}")
                            PlansRefreshOutcome.Error(
                                AppErrorFormatter.withCode(
                                    friendlySyncError("تحديث الباقات", pubRes.code, pubRes.message),
                                    AppErrorFormatter.httpCode("PLANS-PUB", pubRes.code, pubRes.message),
                                    replaceExisting = true
                                ),
                                account
                            )
                        }
                        is TransportCallResult.NetworkError -> {
                            Log.e(TAG_PLANS_SYNC, "fetchPublicPlansAndConfig NetworkError: ${pubRes.message}")
                            PlansRefreshOutcome.Error(
                                AppErrorFormatter.withCode(
                                    "تعذر الاتصال بالخادم لتحديث الباقات: ${pubRes.message}",
                                    AppErrorFormatter.networkCode("PLANS-PUB", pubRes.message)
                                ),
                                account
                            )
                        }
                        TransportCallResult.NotConfigured -> {
                            PlansRefreshOutcome.Error(
                                AppErrorFormatter.withCode(
                                    "يرجى تسجيل الدخول بحسابك السحابي لتحديث حالة الاشتراك والباقات.",
                                    "PLANS-AUTH-REQUIRED"
                                ),
                                account
                            )
                        }
                    }
                }
                Log.e(TAG_PLANS_SYNC, "ensureSession HttpError: code=${sessionRes.code}, msg=${sessionRes.message}")
                val isReauth = sessionRes.message.contains("REAUTH_REQUIRED")
                val msg = if (isReauth) {
                    "انتهت جلسة الحساب، يرجى إعادة تسجيل الدخول لتحديث الحالة والباقات."
                } else {
                    friendlySyncError("التحقق من الجلسة لتحديث الباقات", sessionRes.code, sessionRes.message)
                }
                val code = if (isReauth) "PLANS-REAUTH" else AppErrorFormatter.httpCode("PLANS-SESS", sessionRes.code, sessionRes.message)
                return@withLock PlansRefreshOutcome.Error(AppErrorFormatter.withCode(msg, code, replaceExisting = true), account)
            }
            is TransportCallResult.NetworkError -> {
                Log.e(TAG_PLANS_SYNC, "ensureSession NetworkError: ${sessionRes.message}")
                return@withLock PlansRefreshOutcome.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم لتحديث الباقات: ${sessionRes.message}",
                        AppErrorFormatter.networkCode("PLANS-SESS", sessionRes.message)
                    ),
                    account
                )
            }
            TransportCallResult.NotConfigured -> {
                return@withLock PlansRefreshOutcome.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "PLANS-CFG-MISSING"),
                    account
                )
            }
        }

        return@withLock when (val res = transport.fetchAccountStatus(context, session, account)) {
            is TransportCallResult.Success -> {
                var updated = if (!res.data.found) {
                    Log.d(TAG_PLANS_SYNC, "fetchAccountStatus found=false, calling bootstrapOfflineAccount")
                    when (
                        val boot = transport.bootstrapOfflineAccount(
                            context, session, account,
                            DeviceIdentityProvider.getDeviceMetadata(context),
                            dao.getFirstInstallEvent()
                        )
                    ) {
                        is TransportCallResult.Success -> applyServerStatus(context, dao, account, boot.data, session)
                        is TransportCallResult.HttpError -> {
                            Log.e(TAG_PLANS_SYNC, "bootstrapOfflineAccount HttpError: code=${boot.code}, msg=${boot.message}")
                            return@withLock PlansRefreshOutcome.Error(
                                AppErrorFormatter.withCode(
                                    friendlySyncError("تحديث حالة الحساب والباقات", boot.code, boot.message),
                                    AppErrorFormatter.httpCode("PLANS-BOOT", boot.code, boot.message),
                                    replaceExisting = true
                                ),
                                account
                            )
                        }
                        is TransportCallResult.NetworkError -> {
                            Log.e(TAG_PLANS_SYNC, "bootstrapOfflineAccount NetworkError: ${boot.message}")
                            return@withLock PlansRefreshOutcome.Error(
                                AppErrorFormatter.withCode(
                                    "تعذر الاتصال بالخادم أثناء تهيئة الحساب: ${boot.message}",
                                    AppErrorFormatter.networkCode("PLANS-BOOT", boot.message)
                                ),
                                account
                            )
                        }
                        TransportCallResult.NotConfigured -> {
                            return@withLock PlansRefreshOutcome.Error(
                                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "PLANS-CFG-MISSING"),
                                account
                            )
                        }
                    }
                } else {
                    applyServerStatus(context, dao, account, res.data, session)
                }
                // Fallback: if authenticated status RPC returned zero plans, try public plans endpoint.
                var fallbackPlansError: String? = null
                if (res.data.plans.isEmpty() && dao.getPlansDirect().isEmpty()) {
                    when (val pubRes = transport.fetchPublicPlansAndConfig(context)) {
                        is TransportCallResult.Success -> {
                            if (pubRes.data.plans.isNotEmpty()) {
                                updated = applyPublicPlansAndConfig(context, dao, updated, pubRes.data)
                            }
                        }
                        is TransportCallResult.HttpError -> {
                            fallbackPlansError = AppErrorFormatter.withCode(
                                friendlySyncError("جلب الباقات", pubRes.code, pubRes.message),
                                AppErrorFormatter.httpCode("PLANS-PUB", pubRes.code, pubRes.message),
                                replaceExisting = true
                            )
                        }
                        is TransportCallResult.NetworkError -> {
                            fallbackPlansError = AppErrorFormatter.withCode(
                                "تعذر الاتصال بالخادم لجلب الباقات: ${pubRes.message}",
                                AppErrorFormatter.networkCode("PLANS-PUB", pubRes.message)
                            )
                        }
                        TransportCallResult.NotConfigured -> Unit
                    }
                }
                val finalAcc = verifyAndPersistAdminFlag(context, dao, updated, session)
                val cachedCount = dao.getPlansDirect().size
                Log.d(TAG_PLANS_SYNC, "refreshStatusFromServer completed: serverPlans=${res.data.plans.size}, totalCachedPlans=$cachedCount")
                if (cachedCount == 0 && fallbackPlansError != null) {
                    PlansRefreshOutcome.Error(fallbackPlansError, finalAcc)
                } else {
                    PlansRefreshOutcome.Success(finalAcc, cachedCount)
                }
            }
            is TransportCallResult.HttpError -> {
                Log.e(TAG_PLANS_SYNC, "fetchAccountStatus HttpError: code=${res.code}, msg=${res.message}")
                PlansRefreshOutcome.Error(
                    AppErrorFormatter.withCode(
                        "${friendlySyncError("تحديث الباقات من الخادم", res.code, res.message)} تم الإبقاء على الباقات المحفوظة محلياً.",
                        AppErrorFormatter.httpCode("PLANS", res.code, res.message),
                        replaceExisting = true
                    ),
                    account
                )
            }
            is TransportCallResult.NetworkError -> {
                Log.e(TAG_PLANS_SYNC, "fetchAccountStatus NetworkError: ${res.message}")
                PlansRefreshOutcome.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء تحديث الباقات: ${res.message}. تم الإبقاء على الباقات المحفوظة محلياً.",
                        AppErrorFormatter.networkCode("PLANS", res.message)
                    ),
                    account
                )
            }
            TransportCallResult.NotConfigured -> {
                PlansRefreshOutcome.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "PLANS-CFG-MISSING"),
                    account
                )
            }
        }
    }

    fun setPendingReferralCode(context: Context, code: String?) {
        val norm = com.example.util.InviteReferralHelper.normalizeCode(code)
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        if (norm.isBlank()) {
            prefs.edit().remove(KEY_PENDING_REFERRAL_CODE).apply()
        } else {
            prefs.edit().putString(KEY_PENDING_REFERRAL_CODE, norm).apply()
        }
    }

    fun getPendingReferralCode(context: Context): String? {
        return context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            .getString(KEY_PENDING_REFERRAL_CODE, null)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    fun getCloudLinkedWorkerKey(context: Context): String? {
        return context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            .getString(KEY_CLOUD_LINKED_WORKER, null)
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    fun recordCloudLinkedPrimaryWorker(context: Context, workerName: String?) {
        val trimmed = workerName?.trim()?.takeIf { it.isNotBlank() } ?: return
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val existingUsers = prefs.getStringSet("registered_users", emptySet()).orEmpty()
        val canonical = existingUsers.firstOrNull { it.equals(trimmed, ignoreCase = true) } ?: trimmed
        prefs.edit()
            .putString(KEY_CLOUD_LINKED_WORKER, canonical)
            .putString("active_user", canonical)
            .apply()
    }

    fun clearCloudLinkedPrimaryWorker(context: Context) {
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_CLOUD_LINKED_WORKER)
            .apply()
    }

    fun isIndividualCloudSwitchLocked(
        context: Context,
        account: LocalAccountEntity?,
        workers: List<String>
    ): Boolean {
        if (account == null) return false
        if (account.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) return false
        val linked = getCloudLinkedWorkerKey(context) ?: return false
        return workers.size > 1 && workers.any { it.equals(linked, ignoreCase = true) }
    }

    fun canSwitchToWorker(
        context: Context,
        account: LocalAccountEntity?,
        targetWorker: String,
        allWorkers: List<String>
    ): Boolean {
        if (!isIndividualCloudSwitchLocked(context, account, allWorkers)) return true
        val linked = getCloudLinkedWorkerKey(context) ?: return true
        return targetWorker.trim().equals(linked, ignoreCase = true)
    }

    sealed class PhoneOtpSendResult {
        data class Sent(val phoneE164: String) : PhoneOtpSendResult()
        data class Error(val message: String, val retryAfterSeconds: Int? = null) : PhoneOtpSendResult()
    }

    internal fun extractRateLimitWaitSeconds(httpCode: Int, rawMessage: String): Int? {
        val isRateLimited = httpCode == 429 ||
            rawMessage.contains("over_request_rate_limit", ignoreCase = true) ||
            rawMessage.contains("too_many_requests", ignoreCase = true) ||
            rawMessage.contains("rate limit", ignoreCase = true)
        if (!isRateLimited) return null
        val match = Regex("""(?:after|wait|retry[_\s-]*after)\D{0,10}(\d{1,4})""", RegexOption.IGNORE_CASE)
            .find(rawMessage)
        val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull()
        return (parsed ?: 60).coerceIn(10, 300)
    }

    sealed class PhoneOtpVerifyResult {
        data class Verified(val phoneE164: String, val session: SupabaseSession) : PhoneOtpVerifyResult()
        data class Error(val message: String) : PhoneOtpVerifyResult()
    }

    sealed class PasswordResetSendResult {
        data class Sent(val target: String) : PasswordResetSendResult()
        data class Error(val message: String) : PasswordResetSendResult()
    }

    fun resolveCloudBackupOwnerId(context: Context, fallbackUserId: String): String {
        val prefs = context.applicationContext.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val canonicalOwner = prefs.getString(KEY_CLOUD_BACKUP_OWNER_UID, null)?.trim().orEmpty()
        if (canonicalOwner.isNotBlank()) return canonicalOwner
        val recordedOwner = prefs.getString(KEY_CLOUD_OWNER_USER_ID, null)?.trim().orEmpty()
        return recordedOwner.ifBlank { fallbackUserId.trim() }
    }

    fun getKnownLinkedAuthUserIds(context: Context): Set<String> {
        val prefs = context.applicationContext.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val known = prefs.getStringSet(KEY_KNOWN_PROFILE_AUTH_UIDS, emptySet()).orEmpty()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toMutableSet()
        prefs.getString(KEY_CLOUD_BACKUP_OWNER_UID, null)?.trim()?.takeIf { it.isNotBlank() }?.let { known.add(it) }
        prefs.getString(KEY_CLOUD_OWNER_USER_ID, null)?.trim()?.takeIf { it.isNotBlank() }?.let { known.add(it) }
        return known
    }

    fun clearPendingPhoneLinkState() {
        pendingPhoneLinkState = null
    }

    suspend fun fetchMessageTemplates(
        context: Context,
        session: SupabaseSession? = null
    ): TransportCallResult<String> {
        if (!transport.isConfigured()) return TransportCallResult.NotConfigured
        return transport.fetchMessageTemplates(context, session)
    }

    suspend fun sendPhoneSignupOtp(
        context: Context,
        phoneE164: String
    ): PhoneOtpSendResult {
        if (!transport.isConfigured()) {
            return PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفتاح Supabase في الإعدادات السحابية أولاً", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت لإرسال رمز التحقق SMS.", "AUTH-OTP-OFFLINE")
            )
        }
        val cleanPhone = SupabaseClient.normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val templateKey = com.example.util.MessageTemplateId.OTP_ACTIVATION.name
        return when (val res = transport.sendPhoneOtp(context, cleanPhone, createUser = true, templateKey = templateKey)) {
            is TransportCallResult.Success -> {
                Log.d(TAG_AUTH, "sendPhoneSignupOtp succeeded for $cleanPhone (templateKey=$templateKey)")
                PhoneOtpSendResult.Sent(cleanPhone)
            }
            is TransportCallResult.HttpError -> {
                val waitSec = extractRateLimitWaitSeconds(res.code, res.message)
                PhoneOtpSendResult.Error(
                    message = AppErrorFormatter.withCode(
                        friendlyAuthError(res.message, res.code),
                        AppErrorFormatter.httpCode("AUTH-OTP-SEND", res.code, res.message),
                        replaceExisting = true
                    ),
                    retryAfterSeconds = waitSec
                )
            }
            is TransportCallResult.NetworkError -> {
                PhoneOtpSendResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء إرسال رمز التحقق: ${res.message}",
                        AppErrorFormatter.networkCode("AUTH-OTP-SEND", res.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
            )
        }
    }

    suspend fun verifyPhoneSignupOtp(
        context: Context,
        phoneE164: String,
        otpCode: String
    ): PhoneOtpVerifyResult {
        if (!transport.isConfigured()) {
            return PhoneOtpVerifyResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفتاح Supabase أولاً", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return PhoneOtpVerifyResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت للتحقق من رمز SMS.", "AUTH-OTP-OFFLINE")
            )
        }
        val cleanPhone = SupabaseClient.normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val cleanOtp = SupabaseClient.normalizeDigitsAndStripBidi(otpCode).replace(Regex("[^0-9]"), "")
        return when (val res = transport.verifyPhoneOtp(context, cleanPhone, cleanOtp)) {
            is TransportCallResult.Success -> {
                Log.d(TAG_AUTH, "verifyPhoneSignupOtp succeeded: userId=${res.data.userId}")
                PhoneOtpVerifyResult.Verified(cleanPhone, res.data)
            }
            is TransportCallResult.HttpError -> {
                PhoneOtpVerifyResult.Error(
                    AppErrorFormatter.withCode(
                        friendlyAuthError(res.message),
                        AppErrorFormatter.httpCode("AUTH-OTP-VERIFY", res.code, res.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                PhoneOtpVerifyResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء التحقق من الرمز: ${res.message}",
                        AppErrorFormatter.networkCode("AUTH-OTP-VERIFY", res.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> PhoneOtpVerifyResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
            )
        }
    }

    suspend fun startAuthenticatedPhoneLinkOtp(
        context: Context,
        phoneE164: String
    ): PhoneOtpSendResult {
        if (!transport.isConfigured()) {
            return PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفتاح Supabase أولاً", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت لإرسال رمز ربط رقم الهاتف.", "AUTH-LINK-OFFLINE")
            )
        }
        val session = getAuthenticatedOnlineSession(context)
            ?: return PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("يرجى تسجيل الدخول بحسابك السحابي أولاً قبل ربط رقم الهاتف.", "AUTH-LINK-NOT-AUTH")
            )
        val cleanPhone = SupabaseClient.normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        if (!cleanPhone.matches(Regex("^\\+967(70|71|73|77|78)[0-9]{7}$"))) {
            return PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode(
                    "يُقبل فقط رقم هاتف يمني صحيح بمفتاح الدولة +967 (9 أرقام تبدأ بـ 70/71/73/77/78).",
                    "AUTH-YEMEN-PHONE-ONLY"
                )
            )
        }
        val currentAcc = ensureInitializedOffline(context)
        val currentNorm = SupabaseClient.normalizeDigitsAndStripBidi(currentAcc.phone).replace(Regex("[^0-9]"), "")
        val newNorm = cleanPhone.replace(Regex("[^0-9]"), "")
        if (currentAcc.phoneVerified && currentNorm.isNotBlank() && currentNorm == newNorm) {
            return PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode(
                    "هذا الرقم موثق ومرتبط بحسابك حالياً بالفعل.",
                    "AUTH-PHONE-SAME-AS-CURRENT"
                )
            )
        }
        return when (val res = transport.sendLinkPhoneOtp(context, session, cleanPhone)) {
            is TransportCallResult.Success -> {
                pendingPhoneLinkState = PendingPhoneLinkState(
                    phoneE164 = cleanPhone,
                    mode = PhoneLinkMode.PHONE_CHANGE,
                    challengeSecret = null,
                    previousSession = session
                )
                PhoneOtpSendResult.Sent(cleanPhone)
            }
            is TransportCallResult.HttpError -> {
                val isPhoneExists = (res.code == 422 || res.code == 400 || res.code == 409) &&
                    (res.message.contains("phone_exists", ignoreCase = true) ||
                        res.message.contains("PHONE_ALREADY_USED", ignoreCase = true) ||
                        res.message.contains("already", ignoreCase = true))
                if (!isPhoneExists) {
                    val waitSec = extractRateLimitWaitSeconds(res.code, res.message)
                    return PhoneOtpSendResult.Error(
                        message = AppErrorFormatter.withCode(
                            friendlyAuthError(res.message, res.code),
                            AppErrorFormatter.httpCode("AUTH-LINK-SEND", res.code, res.message),
                            replaceExisting = true
                        ),
                        retryAfterSeconds = waitSec
                    )
                }
                if (res.message.contains("PHONE_ALREADY_USED", ignoreCase = true)) {
                    return PhoneOtpSendResult.Error(
                        AppErrorFormatter.withCode(
                            "رقم الهاتف هذا مستخدم وموثق في حساب آخر. يرجى استخدام رقم يمني آخر أو تسجيل الدخول بالحساب المرتبط به.",
                            "AUTH-PHONE-ALREADY-USED"
                        )
                    )
                }
                // Fallback: Phone may be an orphaned unverified auth.users record — ask server RPC to validate
                // uniqueness against all verified profiles before sending any SMS OTP.
                val challengeRes = transport.createPhoneLinkChallenge(context, session, cleanPhone)
                val challengeSecret = when (challengeRes) {
                    is TransportCallResult.Success -> challengeRes.data
                    is TransportCallResult.HttpError -> {
                        val isDup = challengeRes.message.contains("PHONE_ALREADY_USED", ignoreCase = true)
                        return PhoneOtpSendResult.Error(
                            AppErrorFormatter.withCode(
                                if (isDup) {
                                    "رقم الهاتف هذا مستخدم وموثق في حساب آخر. يرجى استخدام رقم يمني آخر أو تسجيل الدخول بالحساب المرتبط به."
                                } else {
                                    "تعذر بدء ربط رقم الهاتف المسجل مسبقاً: ${friendlyAuthError(challengeRes.message)}"
                                },
                                if (isDup) "AUTH-PHONE-ALREADY-USED" else AppErrorFormatter.httpCode("AUTH-LINK-CHALLENGE", challengeRes.code, challengeRes.message),
                                replaceExisting = true
                            )
                        )
                    }
                    is TransportCallResult.NetworkError -> {
                        return PhoneOtpSendResult.Error(
                            AppErrorFormatter.withCode(
                                "تعذر الاتصال بالخادم أثناء تهيئة ربط الهاتف: ${challengeRes.message}",
                                AppErrorFormatter.networkCode("AUTH-LINK-CHALLENGE", challengeRes.message)
                            )
                        )
                    }
                    TransportCallResult.NotConfigured -> {
                        return PhoneOtpSendResult.Error(
                            AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
                        )
                    }
                }
                val verifyTemplateKey = com.example.util.MessageTemplateId.OTP_PHONE_VERIFICATION.name
                when (val otpRes = transport.sendPhoneOtp(context, cleanPhone, createUser = false, templateKey = verifyTemplateKey)) {
                    is TransportCallResult.Success -> {
                        pendingPhoneLinkState = PendingPhoneLinkState(
                            phoneE164 = cleanPhone,
                            mode = PhoneLinkMode.RELINK_EXISTING_PHONE,
                            challengeSecret = challengeSecret,
                            previousSession = session
                        )
                        PhoneOtpSendResult.Sent(cleanPhone)
                    }
                    is TransportCallResult.HttpError -> {
                        val waitSec = extractRateLimitWaitSeconds(otpRes.code, otpRes.message)
                        PhoneOtpSendResult.Error(
                            message = AppErrorFormatter.withCode(
                                friendlyAuthError(otpRes.message, otpRes.code),
                                AppErrorFormatter.httpCode("AUTH-LINK-OTP", otpRes.code, otpRes.message),
                                replaceExisting = true
                            ),
                            retryAfterSeconds = waitSec
                        )
                    }
                    is TransportCallResult.NetworkError -> PhoneOtpSendResult.Error(
                        AppErrorFormatter.withCode(
                            "تعذر الاتصال بالخادم أثناء إرسال رمز التحقق: ${otpRes.message}",
                            AppErrorFormatter.networkCode("AUTH-LINK-OTP", otpRes.message)
                        )
                    )
                    TransportCallResult.NotConfigured -> PhoneOtpSendResult.Error(
                        AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
                    )
                }
            }
            is TransportCallResult.NetworkError -> PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode(
                    "تعذر الاتصال بالخادم أثناء إرسال رمز ربط الهاتف: ${res.message}",
                    AppErrorFormatter.networkCode("AUTH-LINK-SEND", res.message)
                )
            )
            TransportCallResult.NotConfigured -> PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
            )
        }
    }

    suspend fun verifyAndCompletePhoneLinkOtp(
        context: Context,
        phoneE164: String,
        otpCode: String
    ): AuthActionResult = syncMutex.withLock {
        val account0 = ensureInitializedOffline(context)
        if (!transport.isConfigured()) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت لإتمام ربط رقم الهاتف.", "AUTH-LINK-OFFLINE")
            )
        }
        val cleanPhone = SupabaseClient.normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val cleanOtp = SupabaseClient.normalizeDigitsAndStripBidi(otpCode).replace(Regex("[^0-9]"), "")
        if (!cleanPhone.matches(Regex("^\\+967(70|71|73|77|78)[0-9]{7}$"))) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode(
                    "يُقبل فقط رقم هاتف يمني صحيح بمفتاح الدولة +967.",
                    "AUTH-YEMEN-PHONE-ONLY"
                )
            )
        }
        val pending = pendingPhoneLinkState
        val dao = db(context).syncDao()

        if (pending != null &&
            pending.mode == PhoneLinkMode.RELINK_EXISTING_PHONE &&
            !pending.challengeSecret.isNullOrBlank()
        ) {
            val phoneSession = when (val verifyRes = transport.verifyPhoneOtp(context, cleanPhone, cleanOtp)) {
                is TransportCallResult.Success -> verifyRes.data
                is TransportCallResult.HttpError -> {
                    return@withLock AuthActionResult.Error(
                        AppErrorFormatter.withCode(
                            friendlyAuthError(verifyRes.message),
                            AppErrorFormatter.httpCode("AUTH-LINK-VERIFY", verifyRes.code, verifyRes.message),
                            replaceExisting = true
                        )
                    )
                }
                is TransportCallResult.NetworkError -> {
                    return@withLock AuthActionResult.Error(
                        AppErrorFormatter.withCode(
                            "تعذر الاتصال بالخادم أثناء التحقق من الرمز: ${verifyRes.message}",
                            AppErrorFormatter.networkCode("AUTH-LINK-VERIFY", verifyRes.message)
                        )
                    )
                }
                TransportCallResult.NotConfigured -> {
                    return@withLock AuthActionResult.Error(
                        AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
                    )
                }
            }

            val completeRes = transport.completePhoneLinkChallenge(
                context = context,
                session = phoneSession,
                challengeSecret = pending.challengeSecret
            )
            return@withLock when (completeRes) {
                is TransportCallResult.Success -> {
                    if (!completeRes.data.phoneVerified) {
                        SupabaseClient.saveSession(context, pending.previousSession)
                        return@withLock AuthActionResult.Error(
                            AppErrorFormatter.withCode(
                                "لم يؤكد الخادم توثيق رقم الهاتف بعد. يرجى إعادة المحاولة.",
                                "AUTH-LINK-UNCONFIRMED"
                            )
                        )
                    }
                    pendingPhoneLinkState = null
                    val updatedLocal = account0.copy(
                        supabaseUserId = phoneSession.userId,
                        phone = completeRes.data.phone.ifBlank { cleanPhone },
                        phoneVerified = true,
                        phoneVerifiedAt = completeRes.data.phoneVerifiedAt ?: wallClockProvider(),
                        contactInfo = account0.email.ifBlank { cleanPhone },
                        isAuthenticatedUser = true,
                        accountLinked = true
                    )
                    var finalAcc = applyServerStatus(context, dao, updatedLocal, completeRes.data, phoneSession)
                    finalAcc = verifyAndPersistAdminFlag(context, dao, finalAcc, phoneSession)
                    AuthActionResult.Success(account = finalAcc)
                }
                is TransportCallResult.HttpError -> {
                    SupabaseClient.saveSession(context, pending.previousSession)
                    AuthActionResult.Error(
                        AppErrorFormatter.withCode(
                            friendlyAuthError(completeRes.message),
                            AppErrorFormatter.httpCode("AUTH-LINK-COMPLETE", completeRes.code, completeRes.message),
                            replaceExisting = true
                        )
                    )
                }
                is TransportCallResult.NetworkError -> {
                    SupabaseClient.saveSession(context, pending.previousSession)
                    AuthActionResult.Error(
                        AppErrorFormatter.withCode(
                            "تعذر الاتصال بالخادم أثناء ربط رقم الهاتف: ${completeRes.message}",
                            AppErrorFormatter.networkCode("AUTH-LINK-COMPLETE", completeRes.message)
                        )
                    )
                }
                TransportCallResult.NotConfigured -> {
                    SupabaseClient.saveSession(context, pending.previousSession)
                    AuthActionResult.Error(
                        AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
                    )
                }
            }
        }

        val previousSessionForRestore = pending?.previousSession ?: SupabaseClient.getSavedSession(context)
        val verifiedSession = when (val verifyRes = transport.verifyPhoneChangeOtp(context, cleanPhone, cleanOtp)) {
            is TransportCallResult.Success -> verifyRes.data
            is TransportCallResult.HttpError -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        friendlyAuthError(verifyRes.message),
                        AppErrorFormatter.httpCode("AUTH-LINK-VERIFY", verifyRes.code, verifyRes.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء التحقق من الرمز: ${verifyRes.message}",
                        AppErrorFormatter.networkCode("AUTH-LINK-VERIFY", verifyRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
                )
            }
        }

        // لا يُعتمد الرقم محلياً ولا يُستبدل الرقم القديم إلا بعد تأكيد الخادم الصريح (phone_verified = true)
        val rpcRes = transport.linkCurrentAuthPhoneIdentity(context, verifiedSession)
        return@withLock when (rpcRes) {
            is TransportCallResult.Success -> {
                if (!rpcRes.data.phoneVerified) {
                    previousSessionForRestore?.let { SupabaseClient.saveSession(context, it) }
                    AuthActionResult.Error(
                        AppErrorFormatter.withCode(
                            "لم يؤكد الخادم توثيق رقم الهاتف بعد. يرجى المحاولة مرة أخرى.",
                            "AUTH-LINK-UNCONFIRMED"
                        )
                    )
                } else {
                    pendingPhoneLinkState = null
                    val updatedLocal = account0.copy(
                        supabaseUserId = verifiedSession.userId,
                        phone = rpcRes.data.phone.ifBlank { cleanPhone },
                        phoneVerified = true,
                        phoneVerifiedAt = rpcRes.data.phoneVerifiedAt ?: wallClockProvider(),
                        contactInfo = account0.email.ifBlank { cleanPhone },
                        isAuthenticatedUser = true,
                        accountLinked = true
                    )
                    var finalAcc = applyServerStatus(context, dao, updatedLocal, rpcRes.data, verifiedSession)
                    finalAcc = verifyAndPersistAdminFlag(context, dao, finalAcc, verifiedSession)
                    AuthActionResult.Success(account = finalAcc)
                }
            }
            is TransportCallResult.HttpError -> {
                previousSessionForRestore?.let { SupabaseClient.saveSession(context, it) }
                AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        friendlyAuthError(rpcRes.message),
                        AppErrorFormatter.httpCode("AUTH-LINK-RPC", rpcRes.code, rpcRes.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                previousSessionForRestore?.let { SupabaseClient.saveSession(context, it) }
                AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر تأكيد توثيق الرقم من الخادم بسبب الاتصال: ${rpcRes.message}",
                        AppErrorFormatter.networkCode("AUTH-LINK-RPC", rpcRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                previousSessionForRestore?.let { SupabaseClient.saveSession(context, it) }
                AuthActionResult.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
                )
            }
        }
    }

    suspend fun sendEmailPasswordReset(
        context: Context,
        email: String
    ): PasswordResetSendResult {
        if (!transport.isConfigured()) {
            return PasswordResetSendResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفتاح Supabase أولاً", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return PasswordResetSendResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت لإرسال رابط إعادة تعيين كلمة المرور.", "AUTH-RESET-OFFLINE")
            )
        }
        val cleanEmail = SupabaseClient.normalizeDigitsAndStripBidi(email).replace(" ", "").lowercase()
        if (!SupabaseClient.isValidAuthContact(cleanEmail) || !cleanEmail.contains("@")) {
            return PasswordResetSendResult.Error(
                AppErrorFormatter.withCode("يرجى إدخال بريد إلكتروني صحيح", "AUTH-EMAIL-INVALID")
            )
        }
        return when (val res = transport.sendPasswordResetEmail(context, cleanEmail)) {
            is TransportCallResult.Success -> PasswordResetSendResult.Sent(cleanEmail)
            is TransportCallResult.HttpError -> PasswordResetSendResult.Error(
                AppErrorFormatter.withCode(
                    friendlyAuthError(res.message),
                    AppErrorFormatter.httpCode("AUTH-RESET-EMAIL", res.code, res.message),
                    replaceExisting = true
                )
            )
            is TransportCallResult.NetworkError -> PasswordResetSendResult.Error(
                AppErrorFormatter.withCode(
                    "تعذر الاتصال بالخادم: ${res.message}",
                    AppErrorFormatter.networkCode("AUTH-RESET-EMAIL", res.message)
                )
            )
            TransportCallResult.NotConfigured -> PasswordResetSendResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
            )
        }
    }

    suspend fun sendPhonePasswordResetOtp(
        context: Context,
        phoneE164: String
    ): PhoneOtpSendResult {
        if (!transport.isConfigured()) {
            return PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفتاح Supabase أولاً", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت لإرسال رمز استعادة كلمة المرور.", "AUTH-RESET-OFFLINE")
            )
        }
        val cleanPhone = SupabaseClient.normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val resetTemplateKey = com.example.util.MessageTemplateId.OTP_PASSWORD_RESET.name
        return when (val res = transport.sendPhoneOtp(context, cleanPhone, createUser = false, templateKey = resetTemplateKey)) {
            is TransportCallResult.Success -> {
                Log.d(TAG_AUTH, "sendPhonePasswordResetOtp succeeded for $cleanPhone (templateKey=$resetTemplateKey)")
                PhoneOtpSendResult.Sent(cleanPhone)
            }
            is TransportCallResult.HttpError -> {
                val waitSec = extractRateLimitWaitSeconds(res.code, res.message)
                PhoneOtpSendResult.Error(
                    message = AppErrorFormatter.withCode(
                        friendlyAuthError(res.message, res.code),
                        AppErrorFormatter.httpCode("AUTH-RESET-OTP-SEND", res.code, res.message),
                        replaceExisting = true
                    ),
                    retryAfterSeconds = waitSec
                )
            }
            is TransportCallResult.NetworkError -> PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode(
                    "تعذر الاتصال بالخادم أثناء إرسال رمز التحقق: ${res.message}",
                    AppErrorFormatter.networkCode("AUTH-RESET-OTP-SEND", res.message)
                )
            )
            TransportCallResult.NotConfigured -> PhoneOtpSendResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
            )
        }
    }

    suspend fun completePhonePasswordReset(
        context: Context,
        verifiedSession: SupabaseSession,
        phoneE164: String,
        newPassword: String
    ): AuthActionResult = syncMutex.withLock {
        val account0 = ensureInitializedOffline(context)
        if (!transport.isConfigured()) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت لتحديث كلمة المرور.", "AUTH-RESET-OFFLINE")
            )
        }
        val cleanPhone = SupabaseClient.normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val updatedSession = when (val passRes = transport.updateUserPassword(context, verifiedSession, newPassword)) {
            is TransportCallResult.Success -> passRes.data
            is TransportCallResult.HttpError -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        friendlyAuthError(passRes.message),
                        AppErrorFormatter.httpCode("AUTH-RESET-PASS", passRes.code, passRes.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء تحديث كلمة المرور: ${passRes.message}",
                        AppErrorFormatter.networkCode("AUTH-RESET-PASS", passRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
                )
            }
        }

        val switched = prepareLocalWorkspaceForAuthenticatedSession(context, updatedSession)
        val dao = db(context).syncDao()
        val baseAcc = if (switched) (dao.getAccountDirect() ?: account0) else account0
        val updatedLocal = baseAcc.copy(
            supabaseUserId = updatedSession.userId,
            phone = cleanPhone.ifBlank { baseAcc.phone },
            contactInfo = baseAcc.email.ifBlank { cleanPhone }.ifBlank { baseAcc.contactInfo },
            isAuthenticatedUser = true,
            accountLinked = true
        )
        val meta = DeviceIdentityProvider.getDeviceMetadata(context)
        var syncWarning: String? = null
        var finalAcc = when (val bootRes = transport.bootstrapOfflineAccount(context, updatedSession, updatedLocal, meta, dao.getFirstInstallEvent())) {
            is TransportCallResult.Success -> applyServerStatus(context, dao, updatedLocal, bootRes.data, updatedSession)
            is TransportCallResult.HttpError -> {
                syncWarning = AppErrorFormatter.withCode(
                    "تم تغيير كلمة المرور بنجاح، لكن تعذر تحديث حالة الحساب (HTTP ${bootRes.code}).",
                    AppErrorFormatter.httpCode("AUTH-RESET-BOOT", bootRes.code, bootRes.message)
                )
                val fallback = transport.fetchOwnProfileFallback(context, updatedSession)
                if (fallback is TransportCallResult.Success && fallback.data.found) {
                    applyServerStatus(context, dao, updatedLocal, fallback.data, updatedSession)
                } else {
                    upsertSealedAccount(context, dao, updatedLocal)
                    updatedLocal
                }
            }
            is TransportCallResult.NetworkError -> updatedLocal
            TransportCallResult.NotConfigured -> updatedLocal
        }
        finalAcc = verifyAndPersistAdminFlag(context, dao, finalAcc, updatedSession)
        val recovery = performUnifiedCloudRestore(context, updatedSession, allowEmptyFoundSuccess = true)
        val summary = (recovery as? CloudRecoveryOutcome.Success)?.summary
        if (summary != null && summary.workersCount > 0) {
            recordCloudLinkedPrimaryWorker(context, summary.activeWorker ?: summary.recoveredWorkers.firstOrNull())
        }
        AuthActionResult.Success(
            account = finalAcc,
            recoveredWorkersCount = summary?.workersCount ?: 0,
            recoveredOperationsCount = summary?.operationsCount ?: 0,
            recoveredWorkers = summary?.recoveredWorkers ?: emptyList(),
            cloudSyncWarning = syncWarning
        )
    }

    suspend fun completePhoneOtpSignup(
        context: Context,
        verifiedSession: SupabaseSession,
        phoneE164: String,
        displayName: String,
        password: String,
        referredByCode: String = ""
    ): AuthActionResult = syncMutex.withLock {
        val account0 = ensureInitializedOffline(context)
        if (!transport.isConfigured()) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفتاح Supabase أولاً", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت لإكمال التسجيل.", "AUTH-OFFLINE")
            )
        }
        val cleanPhone = SupabaseClient.normalizeDigitsAndStripBidi(phoneE164).replace(" ", "")
        val normalizedRef = com.example.util.InviteReferralHelper.normalizeCode(referredByCode)
            .ifBlank { getPendingReferralCode(context).orEmpty() }
        if (normalizedRef.isNotBlank()) {
            setPendingReferralCode(context, normalizedRef)
        }
        val cleanName = com.example.util.InviteReferralHelper.cleanDisplayName(
            displayName.trim().ifBlank { account0.displayName }
        )

        val finalSession = when (
            val profRes = transport.completePhoneOtpUserProfile(
                context = context,
                session = verifiedSession,
                phoneE164 = cleanPhone,
                password = password,
                displayName = cleanName,
                referredByCode = normalizedRef
            )
        ) {
            is TransportCallResult.Success -> profRes.data
            is TransportCallResult.HttpError -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        friendlyAuthError(profRes.message),
                        AppErrorFormatter.httpCode("AUTH-PHONE-PASS", profRes.code, profRes.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء حفظ كلمة المرور: ${profRes.message}",
                        AppErrorFormatter.networkCode("AUTH-PHONE-PASS", profRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
                )
            }
        }

        val switched = prepareLocalWorkspaceForAuthenticatedSession(context, finalSession)
        val dao = db(context).syncDao()
        val baseAcc = if (switched) (dao.getAccountDirect() ?: account0) else account0
        if (switched || !hasRealLocalWorkerData(context)) {
            dao.clearAllSyncQueue()
        }
        val updatedLocal = baseAcc.copy(
            displayName = cleanName.ifBlank { baseAcc.displayName },
            phone = cleanPhone,
            phoneVerified = false,
            phoneVerifiedAt = null,
            contactInfo = cleanPhone,
            supabaseUserId = finalSession.userId,
            isAuthenticatedUser = true,
            isAdmin = false,
            accountLinked = true,
            initialBackfillDone = true
        )
        upsertSealedAccount(context, dao, updatedLocal)

        val outboundDisplayName = com.example.util.InviteReferralHelper.encodeDisplayNameWithReferral(
            displayName = updatedLocal.displayName,
            referredByCode = normalizedRef,
            ownInviteCode = com.example.util.InviteReferralHelper.codeForUser(updatedLocal.localUserId)
        )
        val outboundAccount = updatedLocal.copy(displayName = outboundDisplayName)
        val meta = DeviceIdentityProvider.getDeviceMetadata(context)
        val bootRes = transport.bootstrapOfflineAccount(
            context = context,
            session = finalSession,
            account = outboundAccount,
            device = meta,
            firstInstall = dao.getFirstInstallEvent()
        )
        var syncWarning: String? = null
        var finalAcc = when (bootRes) {
            is TransportCallResult.Success -> applyServerStatus(context, dao, updatedLocal, bootRes.data, finalSession)
            is TransportCallResult.HttpError -> {
                when (val rec = recoverOrEnsureProfileAfterBootstrapHttpError(
                    context = context,
                    session = finalSession,
                    account = outboundAccount,
                    meta = meta,
                    firstInstall = dao.getFirstInstallEvent(),
                    bootRes = bootRes,
                    codePrefix = "AUTH-BOOT",
                    actionLabel = "تم التحقق وإنشاء الحساب"
                )) {
                    is ProfileBootstrapRecoveryResult.Recovered -> {
                        syncWarning = rec.warning
                        applyServerStatus(context, dao, updatedLocal, rec.status, finalSession)
                    }
                    is ProfileBootstrapRecoveryResult.Failed -> {
                        syncWarning = rec.errorMessage
                        updatedLocal
                    }
                }
            }
            is TransportCallResult.NetworkError -> updatedLocal
            TransportCallResult.NotConfigured -> updatedLocal
        }
        finalAcc = verifyAndPersistAdminFlag(context, dao, finalAcc, finalSession)

        val recovery = performUnifiedCloudRestore(context, finalSession, allowEmptyFoundSuccess = true)
        val recoveredSummary = (recovery as? CloudRecoveryOutcome.Success)?.summary
        if (recoveredSummary != null && recoveredSummary.workersCount > 0) {
            recordCloudLinkedPrimaryWorker(
                context,
                recoveredSummary.activeWorker ?: recoveredSummary.recoveredWorkers.firstOrNull()
            )
        }
        if (normalizedRef.isNotBlank()) {
            com.example.util.AppNotificationHelper.notifyReferralRewardPending(
                context = context,
                eventKey = "ref_pending_${finalSession.userId}_$normalizedRef",
                referralCode = normalizedRef
            )
        }
        AuthActionResult.Success(
            account = finalAcc,
            recoveredWorkersCount = recoveredSummary?.workersCount ?: 0,
            recoveredOperationsCount = recoveredSummary?.operationsCount ?: 0,
            recoveredWorkers = recoveredSummary?.recoveredWorkers ?: emptyList(),
            cloudSyncWarning = syncWarning
        )
    }

    suspend fun registerCloudCredentials(
        context: Context,
        displayName: String,
        emailOrPhone: String,
        password: String,
        referredByCode: String = ""
    ): AuthActionResult {
        val account0 = ensureInitializedOffline(context)
        if (!transport.isConfigured()) {
            return AuthActionResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفتاح Supabase في الإعدادات السحابية أولاً", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return AuthActionResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت. يرجى الاتصال بالشبكة لإنشاء الحساب.", "AUTH-OFFLINE")
            )
        }
        val normalizedRef = com.example.util.InviteReferralHelper.normalizeCode(referredByCode)
            .ifBlank { getPendingReferralCode(context).orEmpty() }
        if (normalizedRef.isNotBlank()) {
            setPendingReferralCode(context, normalizedRef)
        }

        val (_, phoneExtracted) = SupabaseClient.normalizeAuthEmail(emailOrPhone)
        val emailField = if (emailOrPhone.contains("@")) emailOrPhone.trim().lowercase() else ""
        val phoneField = if (emailOrPhone.contains("@")) account0.phone else emailOrPhone.trim()
        val cleanName = com.example.util.InviteReferralHelper.cleanDisplayName(
            displayName.trim().ifBlank { account0.displayName }
        )

        return when (
            val authRes = transport.signUpWithCredentialsWithReferral(
                context = context,
                emailOrPhone = emailOrPhone,
                password = password,
                displayName = cleanName,
                phone = phoneField,
                referredByCode = normalizedRef
            )
        ) {
            is TransportCallResult.Success -> {
                Log.d(TAG_AUTH, "registerCloudCredentials succeeded: userId=${authRes.data.userId}")
                val switched = prepareLocalWorkspaceForAuthenticatedSession(context, authRes.data)
                val dao = db(context).syncDao()
                val baseAcc = dao.getAccountDirect() ?: account0
                if (switched || !hasRealLocalWorkerData(context)) {
                    dao.clearAllSyncQueue()
                }
                val resolvedPhone = if (emailOrPhone.contains("@")) {
                    ""
                } else {
                    phoneExtracted.ifBlank { phoneField }
                }
                val updatedLocal = baseAcc.copy(
                    displayName = cleanName,
                    email = if (emailOrPhone.contains("@")) emailField else "",
                    phone = resolvedPhone,
                    phoneVerified = false,
                    phoneVerifiedAt = null,
                    contactInfo = if (emailOrPhone.contains("@")) emailField else resolvedPhone,
                    supabaseUserId = authRes.data.userId,
                    isAuthenticatedUser = true,
                    isAdmin = false,
                    initialBackfillDone = true
                )
                upsertSealedAccount(context, dao, updatedLocal)

                val outboundDisplayName = com.example.util.InviteReferralHelper.encodeDisplayNameWithReferral(
                    displayName = cleanName,
                    referredByCode = normalizedRef,
                    ownInviteCode = com.example.util.InviteReferralHelper.codeForUser(updatedLocal.localUserId)
                )
                val outboundAccount = updatedLocal.copy(displayName = outboundDisplayName)
                val meta = DeviceIdentityProvider.getDeviceMetadata(context)
                val bootRes = transport.bootstrapOfflineAccount(context, authRes.data, outboundAccount, meta, dao.getFirstInstallEvent())
                var syncWarning: String? = null
                var finalAcc = when (bootRes) {
                    is TransportCallResult.Success -> applyServerStatus(context, dao, updatedLocal, bootRes.data, authRes.data)
                    is TransportCallResult.HttpError -> {
                        Log.w(TAG_AUTH, "registerCloudCredentials bootstrap HttpError: code=${bootRes.code}, msg=${bootRes.message}")
                        when (val rec = recoverOrEnsureProfileAfterBootstrapHttpError(
                            context = context,
                            session = authRes.data,
                            account = outboundAccount,
                            meta = meta,
                            firstInstall = dao.getFirstInstallEvent(),
                            bootRes = bootRes,
                            codePrefix = "AUTH-BOOT",
                            actionLabel = "تم إنشاء الحساب"
                        )) {
                            is ProfileBootstrapRecoveryResult.Recovered -> {
                                syncWarning = rec.warning
                                applyServerStatus(context, dao, updatedLocal, rec.status, authRes.data)
                            }
                            is ProfileBootstrapRecoveryResult.Failed -> {
                                syncWarning = rec.errorMessage
                                updatedLocal
                            }
                        }
                    }
                    is TransportCallResult.NetworkError -> {
                        Log.w(TAG_AUTH, "registerCloudCredentials bootstrap NetworkError: ${bootRes.message}")
                        updatedLocal
                    }
                    TransportCallResult.NotConfigured -> updatedLocal
                }

                finalAcc = verifyAndPersistAdminFlag(context, dao, finalAcc, authRes.data)
                syncNow(context)
                AuthActionResult.Success(finalAcc, cloudSyncWarning = syncWarning)
            }
            is TransportCallResult.HttpError -> AuthActionResult.Error(
                AppErrorFormatter.withCode(
                    friendlyAuthError(authRes.message),
                    AppErrorFormatter.httpCode("AUTH-SIGNUP", authRes.code, authRes.message),
                    replaceExisting = true
                )
            )
            is TransportCallResult.NetworkError -> AuthActionResult.Error(
                AppErrorFormatter.withCode(
                    "لا يوجد اتصال بالإنترنت: ${authRes.message}",
                    AppErrorFormatter.networkCode("AUTH-SIGNUP", authRes.message)
                )
            )
            TransportCallResult.NotConfigured -> AuthActionResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
            )
        }
    }

    private sealed class ProfileBootstrapRecoveryResult {
        data class Recovered(val status: ServerAccountStatus, val warning: String?) : ProfileBootstrapRecoveryResult()
        data class Failed(val errorMessage: String) : ProfileBootstrapRecoveryResult()
    }

    private suspend fun recoverOrEnsureProfileAfterBootstrapHttpError(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        meta: DeviceMetadata,
        firstInstall: LocalInstallEventEntity?,
        bootRes: TransportCallResult.HttpError,
        codePrefix: String,
        actionLabel: String
    ): ProfileBootstrapRecoveryResult {
        if (bootRes.code == 401 || bootRes.code == 403) {
            return ProfileBootstrapRecoveryResult.Failed(
                AppErrorFormatter.withCode(
                    "تم رفض الجلسة من الخادم (HTTP ${bootRes.code}): ${friendlyAuthError(bootRes.message)}",
                    AppErrorFormatter.httpCode(codePrefix, bootRes.code, bootRes.message),
                    replaceExisting = true
                )
            )
        }

        // 1) Retry bootstrap once with a fresh local_user_id UUID when hitting unique collision / invalid UUID.
        val lowerMsg = bootRes.message.lowercase()
        val isLocalUuidCollisionOrSyntax =
            bootRes.code == 409 ||
                lowerMsg.contains("23505") ||
                lowerMsg.contains("local_user_id") ||
                lowerMsg.contains("duplicate key") ||
                lowerMsg.contains("22p02")
        if (isLocalUuidCollisionOrSyntax) {
            val freshAccount = account.copy(localUserId = java.util.UUID.randomUUID().toString())
            val retryBoot = transport.bootstrapOfflineAccount(context, session, freshAccount, meta, firstInstall)
            if (retryBoot is TransportCallResult.Success) {
                Log.i(TAG_AUTH, "bootstrapOfflineAccount retry with fresh local_user_id succeeded for userId=${session.userId}")
                return ProfileBootstrapRecoveryResult.Recovered(retryBoot.data, null)
            }
        }

        // 2) Try fetch_account_status RPC (resolves linked profiles even when bootstrap RPC fails).
        val statusFallback = transport.fetchAccountStatus(context, session, account)
        if (statusFallback is TransportCallResult.Success && statusFallback.data.found) {
            return ProfileBootstrapRecoveryResult.Recovered(
                status = statusFallback.data,
                warning = AppErrorFormatter.withCode(
                    "$actionLabel لكن تعذر تحديث التهيئة الكاملة على الخادم (HTTP ${bootRes.code}).",
                    AppErrorFormatter.httpCode(codePrefix, bootRes.code, bootRes.message)
                )
            )
        }

        // 3) Try direct RLS read from profiles.
        when (val profileFallback = transport.fetchOwnProfileFallback(context, session)) {
            is TransportCallResult.Success -> {
                if (profileFallback.data.found) {
                    return ProfileBootstrapRecoveryResult.Recovered(
                        status = profileFallback.data,
                        warning = AppErrorFormatter.withCode(
                            "$actionLabel عبر قراءة الملف الشخصي مباشرة (دوال الترقية السحابية غير مكتملة: HTTP ${bootRes.code}).",
                            AppErrorFormatter.httpCode(codePrefix, bootRes.code, bootRes.message)
                        )
                    )
                }
            }
            is TransportCallResult.HttpError -> {
                return ProfileBootstrapRecoveryResult.Failed(
                    AppErrorFormatter.withCode(
                        "$actionLabel لكن تعذر قراءة بيانات الحساب من profiles (HTTP ${profileFallback.code}): ${friendlyAuthError(profileFallback.message)}",
                        AppErrorFormatter.httpCode("AUTH-PROFILE", profileFallback.code, profileFallback.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                return ProfileBootstrapRecoveryResult.Failed(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء قراءة بيانات الحساب: ${profileFallback.message}",
                        AppErrorFormatter.networkCode("AUTH-PROFILE", profileFallback.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> Unit
        }

        // 4) No profile exists yet — safely ensure/create a TRIAL profile bound to session.userId.
        return when (val ensureRes = transport.ensureOwnProfileFallback(context, session, account)) {
            is TransportCallResult.Success -> {
                if (ensureRes.data.found) {
                    Log.i(TAG_AUTH, "ensureOwnProfileFallback created/resolved profile for userId=${session.userId}")
                    ProfileBootstrapRecoveryResult.Recovered(ensureRes.data, null)
                } else {
                    ProfileBootstrapRecoveryResult.Failed(
                        AppErrorFormatter.withCode(
                            "$actionLabel لكن تعذر تجهيز ملف الحساب على الخادم (HTTP ${bootRes.code}): ${friendlyAuthError(bootRes.message)}. يرجى تحديث قاعدة البيانات في Supabase والمحاولة مجدداً.",
                            AppErrorFormatter.httpCode(codePrefix, bootRes.code, bootRes.message),
                            replaceExisting = true
                        )
                    )
                }
            }
            is TransportCallResult.HttpError -> {
                ProfileBootstrapRecoveryResult.Failed(
                    AppErrorFormatter.withCode(
                        "$actionLabel لكن تعذر إنشاء ملف الحساب تلقائياً (HTTP ${ensureRes.code}): ${friendlyAuthError(ensureRes.message)}",
                        AppErrorFormatter.httpCode("AUTH-PROFILE-CREATE", ensureRes.code, ensureRes.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                ProfileBootstrapRecoveryResult.Failed(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء إنشاء ملف الحساب: ${ensureRes.message}",
                        AppErrorFormatter.networkCode("AUTH-PROFILE-CREATE", ensureRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                ProfileBootstrapRecoveryResult.Failed(
                    AppErrorFormatter.withCode(
                        "$actionLabel لكن تعذر إنشاء أو قراءة ملف الحساب على الخادم (HTTP ${bootRes.code}): ${friendlyAuthError(bootRes.message)}. يرجى تشغيل ملف التحديث في Supabase والمحاولة مجدداً.",
                        AppErrorFormatter.httpCode(codePrefix, bootRes.code, bootRes.message),
                        replaceExisting = true
                    )
                )
            }
        }
    }

    suspend fun signInCloudCredentials(
        context: Context,
        emailOrPhone: String,
        password: String
    ): AuthActionResult = syncMutex.withLock {
        val account0 = ensureInitializedOffline(context)
        if (!transport.isConfigured()) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفتاح Supabase أولاً", "AUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت. يرجى الاتصال بالشبكة لتسجيل الدخول.", "AUTH-OFFLINE")
            )
        }
        Log.d(TAG_AUTH, "signInCloudCredentials start: identifierType=${if (emailOrPhone.contains("@")) "email" else "phone"}")
        when (val authRes = transport.signInWithCredentials(context, emailOrPhone, password)) {
            is TransportCallResult.Success -> {
                Log.d(TAG_AUTH, "signInCloudCredentials auth succeeded: userId=${authRes.data.userId}, isAnon=${authRes.data.isAnonymous}")
                val switched = prepareLocalWorkspaceForAuthenticatedSession(context, authRes.data)
                val dao = db(context).syncDao()
                val baseAcc = if (switched) (dao.getAccountDirect() ?: account0) else account0
                val sessionEmail = authRes.data.email.trim().lowercase()
                    .takeIf { it.isNotBlank() && !SupabaseClient.isSyntheticPhoneEmail(it) }
                    .orEmpty()
                val emailField = sessionEmail.ifBlank {
                    if (emailOrPhone.contains("@")) emailOrPhone.trim().lowercase() else baseAcc.email
                }
                val (_, phoneExtracted) = SupabaseClient.normalizeAuthEmail(emailOrPhone)
                val phoneField = if (!emailOrPhone.contains("@")) {
                    phoneExtracted.ifBlank { emailOrPhone.trim() }
                } else {
                    baseAcc.phone
                }
                val updatedLocal = baseAcc.copy(
                    supabaseUserId = authRes.data.userId,
                    email = emailField,
                    phone = phoneField,
                    contactInfo = if (!emailOrPhone.contains("@")) phoneField else emailOrPhone.trim(),
                    isAuthenticatedUser = true,
                    isAdmin = false
                )

                val meta = DeviceIdentityProvider.getDeviceMetadata(context)
                var syncWarning: String? = null
                val bootRes = transport.bootstrapOfflineAccount(context, authRes.data, updatedLocal, meta, dao.getFirstInstallEvent())
                var finalAcc = when (bootRes) {
                    is TransportCallResult.Success -> applyServerStatus(context, dao, updatedLocal, bootRes.data, authRes.data)
                    is TransportCallResult.HttpError -> {
                        Log.e(TAG_AUTH, "bootstrapOfflineAccount HttpError during sign-in: code=${bootRes.code}, msg=${bootRes.message}")
                        when (val rec = recoverOrEnsureProfileAfterBootstrapHttpError(
                            context = context,
                            session = authRes.data,
                            account = updatedLocal,
                            meta = meta,
                            firstInstall = dao.getFirstInstallEvent(),
                            bootRes = bootRes,
                            codePrefix = "AUTH-BOOT",
                            actionLabel = "تم التحقق من بيانات الدخول"
                        )) {
                            is ProfileBootstrapRecoveryResult.Recovered -> {
                                syncWarning = rec.warning
                                applyServerStatus(context, dao, updatedLocal, rec.status, authRes.data)
                            }
                            is ProfileBootstrapRecoveryResult.Failed -> {
                                return@withLock AuthActionResult.Error(rec.errorMessage)
                            }
                        }
                    }
                    is TransportCallResult.NetworkError -> {
                        Log.e(TAG_AUTH, "bootstrapOfflineAccount NetworkError during sign-in: ${bootRes.message}")
                        return@withLock AuthActionResult.Error(
                            AppErrorFormatter.withCode(
                                "تعذر مزامنة حالة الحساب مع الخادم: ${bootRes.message}",
                                AppErrorFormatter.networkCode("AUTH-BOOT", bootRes.message)
                            )
                        )
                    }
                    TransportCallResult.NotConfigured -> {
                        return@withLock AuthActionResult.Error(
                            AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
                        )
                    }
                }

                // Ensure available_plans are fetched/refreshed after sign-in too
                if (dao.getPlansDirect().isEmpty()) {
                    val statusRes = transport.fetchAccountStatus(context, authRes.data, finalAcc)
                    if (statusRes is TransportCallResult.Success && statusRes.data.found) {
                        finalAcc = applyServerStatus(context, dao, finalAcc, statusRes.data, authRes.data)
                    } else if (statusRes is TransportCallResult.HttpError) {
                        Log.w(TAG_AUTH, "fetchAccountStatus plans refresh HttpError: code=${statusRes.code}")
                    }
                }

                finalAcc = verifyAndPersistAdminFlag(context, dao, finalAcc, authRes.data)
                Log.d(TAG_AUTH, "signInCloudCredentials profile & admin check complete: isAdmin=${finalAcc.isAdmin}, status=${finalAcc.accountStatus}, canWrite=${finalAcc.canWrite}")

                when (val recovery = performUnifiedCloudRestore(context, authRes.data, allowEmptyFoundSuccess = true)) {
                    is CloudRecoveryOutcome.Success -> {
                        if (recovery.summary.workersCount > 0) {
                            recordCloudLinkedPrimaryWorker(context, recovery.summary.activeWorker ?: recovery.summary.recoveredWorkers.firstOrNull())
                        }
                        Log.d(
                            TAG_CLOUD_RECOVERY,
                            "signInCloudCredentials success: workers=${recovery.summary.workersCount}, ops=${recovery.summary.operationsCount}"
                        )
                        AuthActionResult.Success(
                            account = finalAcc,
                            recoveredWorkersCount = recovery.summary.workersCount,
                            recoveredOperationsCount = recovery.summary.operationsCount,
                            recoveredWorkers = recovery.summary.recoveredWorkers,
                            cloudSyncWarning = syncWarning
                        )
                    }
                    is CloudRecoveryOutcome.Error -> {
                        // Do NOT block sign-in if authentication and profile check already succeeded,
                        // e.g., when cloud recovery RPC fails due to partial DB schema mismatch.
                        val combinedWarning = listOfNotNull(syncWarning, recovery.message).joinToString(" | ")
                        Log.w(TAG_CLOUD_RECOVERY, "signInCloudCredentials recovery warning (login preserved): ${recovery.message}")
                        AuthActionResult.Success(
                            account = finalAcc,
                            recoveredWorkersCount = 0,
                            recoveredOperationsCount = 0,
                            recoveredWorkers = emptyList(),
                            cloudSyncWarning = combinedWarning.ifBlank { recovery.message }
                        )
                    }
                }
            }
            is TransportCallResult.HttpError -> {
                Log.e(TAG_AUTH, "signInWithCredentials HttpError: code=${authRes.code}")
                AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        friendlyAuthError(authRes.message),
                        AppErrorFormatter.httpCode("AUTH-LOGIN", authRes.code, authRes.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                Log.e(TAG_AUTH, "signInWithCredentials NetworkError: ${authRes.message}")
                AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم: ${authRes.message}",
                        AppErrorFormatter.networkCode("AUTH-LOGIN", authRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> AuthActionResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "AUTH-CFG-MISSING")
            )
        }
    }

    internal fun parseOAuthCallbackParams(uri: Uri): Map<String, String> {
        val params = linkedMapOf<String, String>()
        fun collectEncodedPairs(raw: String?) {
            if (raw.isNullOrBlank()) return
            raw.split('&').forEach { entry ->
                if (entry.isBlank()) return@forEach
                val idx = entry.indexOf('=')
                val rawKey = if (idx >= 0) entry.substring(0, idx) else entry
                val rawVal = if (idx >= 0) entry.substring(idx + 1) else ""
                val key = Uri.decode(rawKey).trim()
                val value = Uri.decode(rawVal).trim()
                if (key.isNotBlank() && value.isNotBlank()) {
                    params[key] = value
                }
            }
        }
        collectEncodedPairs(uri.encodedQuery)
        collectEncodedPairs(uri.encodedFragment)
        return params
    }

    suspend fun completeGoogleSignIn(context: Context, uri: Uri): AuthActionResult = syncMutex.withLock {
        val account0 = ensureInitializedOffline(context)
        if (!transport.isConfigured()) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفاتيح Supabase أولاً قبل تسجيل الدخول عبر Google.", "OAUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت لإتمام تسجيل الدخول عبر Google.", "OAUTH-OFFLINE")
            )
        }

        val params = parseOAuthCallbackParams(uri)
        val oauthError = params["error"].orEmpty()
        val oauthErrorDesc = params["error_description"].orEmpty()
        if (oauthError.isNotBlank() || oauthErrorDesc.isNotBlank()) {
            val message = when {
                oauthError.equals("access_denied", ignoreCase = true) ->
                    "تم إلغاء تسجيل الدخول عبر Google."
                oauthErrorDesc.isNotBlank() ->
                    "فشل تسجيل الدخول عبر Google: $oauthErrorDesc"
                else ->
                    "فشل تسجيل الدخول عبر Google: $oauthError"
            }
            val code = if (oauthError.equals("access_denied", ignoreCase = true)) {
                "OAUTH-CANCEL"
            } else {
                "OAUTH-CB-${oauthError.ifBlank { "ERROR" }.uppercase(java.util.Locale.US)}"
            }
            Log.e(TAG_CLOUD_RECOVERY, "completeGoogleSignIn OAuth callback error: error=$oauthError, desc=$oauthErrorDesc")
            return@withLock AuthActionResult.Error(AppErrorFormatter.withCode(message, code))
        }

        // Security: Never accept raw access_token/refresh_token directly inside a custom-scheme URI.
        // Only PKCE authorization `code` exchanged with our locally stored `code_verifier` is accepted.
        if (params.containsKey("access_token") || params.containsKey("refresh_token")) {
            Log.w(TAG_CLOUD_RECOVERY, "completeGoogleSignIn ignored/rejected URI-supplied tokens (PKCE required)")
            if (params["code"].isNullOrBlank()) {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تم رفض رابط تسجيل الدخول لأنه يحتوي على رمز جلسة غير آمن. يرجى إعادة تسجيل الدخول من داخل التطبيق.",
                        "OAUTH-TOKEN-IN-URI-BLOCKED"
                    )
                )
            }
        }

        val authCode = params["code"].orEmpty().trim()
        if (authCode.isBlank()) {
            Log.e(TAG_CLOUD_RECOVERY, "completeGoogleSignIn missing PKCE authorization code: keys=${params.keys}")
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode(
                    "تعذر إتمام تسجيل الدخول عبر Google لعدم توفر رمز تفويض PKCE صالح.",
                    "OAUTH-PKCE-CODE-MISSING"
                )
            )
        }
        val pkceVerifier = SupabaseClient.consumePkceCodeVerifier(context)
        if (pkceVerifier.isBlank()) {
            Log.e(TAG_CLOUD_RECOVERY, "completeGoogleSignIn missing stored PKCE code_verifier")
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode(
                    "انتهت صلاحية جلسة التحقق أو لم يبدأ الطلب من داخل التطبيق. يرجى المحاولة مجدداً.",
                    "OAUTH-PKCE-VERIFIER-MISSING"
                )
            )
        }
        return@withLock when (val pkceRes = transport.exchangeOAuthCodeForSession(context, authCode, pkceVerifier)) {
            is TransportCallResult.Success -> {
                completeResolvedGoogleSignIn(
                    context = context,
                    account0 = account0,
                    resolved = pkceRes.data,
                    sourceTag = "completeGoogleSignIn(PKCE)"
                )
            }
            is TransportCallResult.HttpError -> {
                Log.e(TAG_CLOUD_RECOVERY, "completeGoogleSignIn PKCE exchange HttpError ${pkceRes.code}: ${pkceRes.message}")
                AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        friendlyAuthError(pkceRes.message, pkceRes.code),
                        AppErrorFormatter.httpCode("OAUTH-PKCE", pkceRes.code, pkceRes.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                Log.e(TAG_CLOUD_RECOVERY, "completeGoogleSignIn PKCE exchange NetworkError: ${pkceRes.message}")
                AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء استكمال دخول Google.",
                        AppErrorFormatter.networkCode("OAUTH-PKCE", pkceRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> AuthActionResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة.", "OAUTH-CFG-MISSING")
            )
        }
    }

    suspend fun completeGoogleIdTokenSignIn(
        context: Context,
        idToken: String,
        rawNonce: String
    ): AuthActionResult = syncMutex.withLock {
        val account0 = ensureInitializedOffline(context)
        if (!transport.isConfigured()) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("يرجى إعداد مفاتيح Supabase أولاً قبل تسجيل الدخول عبر Google.", "OAUTH-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("لا يوجد اتصال بالإنترنت لإتمام تسجيل الدخول عبر Google.", "OAUTH-OFFLINE")
            )
        }
        if (idToken.isBlank()) {
            return@withLock AuthActionResult.Error(
                AppErrorFormatter.withCode("تعذر الحصول على رمز التحقق من Google.", "OAUTH-EMPTY-TOKEN")
            )
        }

        val resolved = when (
            val tokenRes = transport.signInWithGoogleIdToken(
                context = context,
                idToken = idToken.trim(),
                rawNonce = rawNonce.trim()
            )
        ) {
            is TransportCallResult.Success -> tokenRes.data
            is TransportCallResult.HttpError -> {
                Log.e(TAG_CLOUD_RECOVERY, "completeGoogleIdTokenSignIn HttpError ${tokenRes.code}: ${tokenRes.message}")
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر تسجيل الدخول عبر Google (HTTP ${tokenRes.code}): ${friendlyAuthError(tokenRes.message)}",
                        AppErrorFormatter.httpCode("OAUTH-IDTOKEN", tokenRes.code, tokenRes.message),
                        replaceExisting = true
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                Log.e(TAG_CLOUD_RECOVERY, "completeGoogleIdTokenSignIn NetworkError: ${tokenRes.message}")
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء تسجيل الدخول عبر Google: ${tokenRes.message}",
                        AppErrorFormatter.networkCode("OAUTH-IDTOKEN", tokenRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                return@withLock AuthActionResult.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة.", "OAUTH-CFG-MISSING")
                )
            }
        }

        completeResolvedGoogleSignIn(context, account0, resolved, "completeGoogleIdTokenSignIn")
    }

    private suspend fun completeResolvedGoogleSignIn(
        context: Context,
        account0: LocalAccountEntity,
        resolved: ResolvedOAuthSession,
        sourceTag: String
    ): AuthActionResult {
        val session = resolved.session
        val switched = prepareLocalWorkspaceForAuthenticatedSession(context, session)
        val dao = db(context).syncDao()
        val baseAcc = if (switched) (dao.getAccountDirect() ?: account0) else account0
        val resolvedEmail = session.email.trim().lowercase()
            .takeIf { it.isNotBlank() && !SupabaseClient.isSyntheticPhoneEmail(it) }
            ?: baseAcc.email
        val resolvedName = com.example.util.InviteReferralHelper.cleanDisplayName(
            baseAcc.displayName.ifBlank { resolved.displayName }
        )

        val updatedLocal = baseAcc.copy(
            supabaseUserId = session.userId,
            displayName = resolvedName,
            email = resolvedEmail,
            phone = if (baseAcc.phoneVerified) baseAcc.phone else "",
            phoneVerified = false,
            phoneVerifiedAt = null,
            contactInfo = resolvedEmail.ifBlank { baseAcc.contactInfo },
            isAuthenticatedUser = true,
            isAdmin = false,
            accountLinked = true
        )

        val pendingRef = getPendingReferralCode(context)
        val outboundDisplayName = com.example.util.InviteReferralHelper.encodeDisplayNameWithReferral(
            displayName = resolvedName,
            referredByCode = pendingRef,
            ownInviteCode = com.example.util.InviteReferralHelper.codeForUser(updatedLocal.localUserId)
        )
        val outboundAccount = updatedLocal.copy(displayName = outboundDisplayName)

        val meta = DeviceIdentityProvider.getDeviceMetadata(context)
        var syncWarning: String? = null
        val bootRes = transport.bootstrapOfflineAccount(
            context = context,
            session = session,
            account = outboundAccount,
            device = meta,
            firstInstall = dao.getFirstInstallEvent()
        )
        var finalAcc = when (bootRes) {
            is TransportCallResult.Success -> applyServerStatus(context, dao, updatedLocal, bootRes.data, session)
            is TransportCallResult.HttpError -> {
                Log.e(TAG_CLOUD_RECOVERY, "bootstrapOfflineAccount HttpError during $sourceTag: code=${bootRes.code}, msg=${bootRes.message}")
                when (val rec = recoverOrEnsureProfileAfterBootstrapHttpError(
                    context = context,
                    session = session,
                    account = outboundAccount,
                    meta = meta,
                    firstInstall = dao.getFirstInstallEvent(),
                    bootRes = bootRes,
                    codePrefix = "OAUTH-BOOT",
                    actionLabel = "تم التحقق من حساب Google"
                )) {
                    is ProfileBootstrapRecoveryResult.Recovered -> {
                        syncWarning = rec.warning
                        applyServerStatus(context, dao, updatedLocal, rec.status, session)
                    }
                    is ProfileBootstrapRecoveryResult.Failed -> {
                        return AuthActionResult.Error(rec.errorMessage)
                    }
                }
            }
            is TransportCallResult.NetworkError -> {
                Log.e(TAG_CLOUD_RECOVERY, "bootstrapOfflineAccount NetworkError during $sourceTag: ${bootRes.message}")
                return AuthActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر ربط حساب Google بالخادم: ${bootRes.message}",
                        AppErrorFormatter.networkCode("OAUTH-BOOT", bootRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                return AuthActionResult.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة.", "OAUTH-CFG-MISSING")
                )
            }
        }

        if (dao.getPlansDirect().isEmpty()) {
            val statusRes = transport.fetchAccountStatus(context, session, finalAcc)
            if (statusRes is TransportCallResult.Success && statusRes.data.found) {
                finalAcc = applyServerStatus(context, dao, finalAcc, statusRes.data, session)
            }
        }

        finalAcc = verifyAndPersistAdminFlag(context, dao, finalAcc, session)
        if (!pendingRef.isNullOrBlank()) {
            com.example.util.AppNotificationHelper.notifyReferralRewardPending(
                context = context,
                eventKey = "ref_pending_${session.userId}_$pendingRef",
                referralCode = pendingRef
            )
        }
        Log.d(TAG_AUTH, "$sourceTag profile & admin check complete: isAdmin=${finalAcc.isAdmin}, status=${finalAcc.accountStatus}, canWrite=${finalAcc.canWrite}")

        return when (val recovery = performUnifiedCloudRestore(context, session, allowEmptyFoundSuccess = true)) {
            is CloudRecoveryOutcome.Success -> {
                if (recovery.summary.workersCount > 0) {
                    recordCloudLinkedPrimaryWorker(context, recovery.summary.activeWorker ?: recovery.summary.recoveredWorkers.firstOrNull())
                }
                Log.d(
                    TAG_CLOUD_RECOVERY,
                    "$sourceTag success: userId=${session.userId}, email=$resolvedEmail, workers=${recovery.summary.workersCount}, ops=${recovery.summary.operationsCount}"
                )
                AuthActionResult.Success(
                    account = finalAcc,
                    recoveredWorkersCount = recovery.summary.workersCount,
                    recoveredOperationsCount = recovery.summary.operationsCount,
                    recoveredWorkers = recovery.summary.recoveredWorkers,
                    cloudSyncWarning = syncWarning
                )
            }
            is CloudRecoveryOutcome.Error -> {
                val combinedWarning = listOfNotNull(syncWarning, recovery.message).joinToString(" | ")
                Log.w(TAG_CLOUD_RECOVERY, "$sourceTag recovery warning (login preserved): ${recovery.message}")
                AuthActionResult.Success(
                    account = finalAcc,
                    recoveredWorkersCount = 0,
                    recoveredOperationsCount = 0,
                    recoveredWorkers = emptyList(),
                    cloudSyncWarning = combinedWarning.ifBlank { recovery.message }
                )
            }
        }
    }

    internal suspend fun recoverSqlTablesOnly(
        context: Context,
        session: SupabaseSession,
        allowEmptyFoundSuccess: Boolean
    ): CloudRecoveryOutcome = recoveryMutex.withLock {
        recoverCloudWorkersIntoLocalRoomWithOutcome(context, session, allowEmptyFoundSuccess)
    }

    suspend fun recoverCloudDataNow(context: Context): CloudRecoveryOutcome = recoveryMutex.withLock {
        val account = ensureInitializedOffline(context)
        Log.d(TAG_CLOUD_RECOVERY, "recoverCloudDataNow requested: localUserId=${account.localUserId}, isAuth=${account.isAuthenticatedUser}")
        if (!transport.isConfigured()) {
            return@withLock CloudRecoveryOutcome.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة بعد.", "RECOVER-CFG-MISSING")
            )
        }
        if (transport === SupabaseClient && !isInternetAvailable(context)) {
            return@withLock CloudRecoveryOutcome.Error(
                AppErrorFormatter.withCode(
                    "لا يوجد اتصال بالإنترنت. يرجى الاتصال بالشبكة لاستعادة الحسابات من السحابة.",
                    "RECOVER-OFFLINE"
                )
            )
        }
        val session = when (val sessionRes = transport.ensureSession(context)) {
            is TransportCallResult.Success -> sessionRes.data
            is TransportCallResult.HttpError -> {
                if (SupabaseClient.isAnonymousSignInDisabledError(sessionRes.code, sessionRes.message)) {
                    return@withLock CloudRecoveryOutcome.Error(
                        AppErrorFormatter.withCode(
                            "يرجى تسجيل الدخول بحسابك السحابي (البريد الإلكتروني أو Google) أولاً لاستعادة بيانات العمال.",
                            "RECOVER-NOT-AUTH"
                        ),
                        isNotAuthenticated = true
                    )
                }
                Log.e(TAG_CLOUD_RECOVERY, "recoverCloudDataNow ensureSession HttpError: ${sessionRes.code} ${sessionRes.message}")
                val isReauth = sessionRes.message.contains("REAUTH_REQUIRED")
                return@withLock CloudRecoveryOutcome.Error(
                    AppErrorFormatter.withCode(
                        if (isReauth) {
                            "انتهت جلسة الحساب السحابي، يرجى إعادة تسجيل الدخول."
                        } else {
                            "تعذر التحقق من الجلسة (HTTP ${sessionRes.code})."
                        },
                        if (isReauth) "RECOVER-REAUTH" else AppErrorFormatter.httpCode("RECOVER-SESS", sessionRes.code, sessionRes.message)
                    ),
                    isNotAuthenticated = sessionRes.code == 401
                )
            }
            is TransportCallResult.NetworkError -> {
                return@withLock CloudRecoveryOutcome.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم: ${sessionRes.message}",
                        AppErrorFormatter.networkCode("RECOVER-SESS", sessionRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                return@withLock CloudRecoveryOutcome.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة.", "RECOVER-CFG-MISSING")
                )
            }
        }
        if (session.isAnonymous || !account.isAuthenticatedUser) {
            return@withLock CloudRecoveryOutcome.Error(
                AppErrorFormatter.withCode(
                    "يرجى تسجيل الدخول بحسابك السحابي (البريد أو الهاتف وكلمة المرور) أولاً لاستعادة بيانات العمال.",
                    "RECOVER-NOT-AUTH"
                ),
                isNotAuthenticated = true
            )
        }

        return@withLock performUnifiedCloudRestore(
            context = context,
            session = session,
            allowEmptyFoundSuccess = false
        )
    }

    internal suspend fun recoverCloudDataForAuthenticatedSession(
        context: Context,
        session: SupabaseSession,
        allowEmptyFoundSuccess: Boolean = false
    ): CloudRecoveryOutcome = recoveryMutex.withLock {
        ensureInitializedOffline(context)
        performUnifiedCloudRestore(
            context = context,
            session = session,
            allowEmptyFoundSuccess = allowEmptyFoundSuccess
        )
    }

    private suspend fun isUntouchedDefaultPlaceholderWorker(context: Context, workerName: String): Boolean {
        if (!workerName.trim().equals("حساب_افتراضي", ignoreCase = true)) return false
        return try {
            val db = AppDatabase.getDatabaseForUser(context, workerName)
            val hasTx = db.transactionDao().getAllTransactionsIncludingDeletedDirect().any { !it.isDeleted }
            val hasLeave = db.leaveDao().getAllLeavesIncludingDeletedDirect().any { !it.isDeleted }
            val hasPieces = db.pieceTypeDao().getAllPieceTypesIncludingDeletedDirect().any { !it.isDeleted }
            val hasHist = db.salaryHistoryDao().getAllSalaryHistoriesIncludingDeletedDirect().any { !it.isDeleted }
            if (hasTx || hasLeave || hasPieces || hasHist) return false
            val settings = db.salaryDao().getSalarySettingsDirect()
            settings == null || (
                kotlin.math.abs(settings.monthlySalary - 150_000.0) < 0.01 &&
                    kotlin.math.abs(settings.openingBalance) < 0.01 &&
                    settings.priorSpendingsAmount == 0.0 &&
                    settings.priorDrawsAmount == 0.0 &&
                    settings.priorAbsenceCount == 0
                )
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun prepareLocalWorkspaceForAuthenticatedSession(
        context: Context,
        session: SupabaseSession
    ): Boolean {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val prevOwnerId = prefs.getString(KEY_CLOUD_OWNER_USER_ID, null)?.trim()
        val prevOwnerEmail = prefs.getString(KEY_CLOUD_OWNER_EMAIL, null)?.trim()?.lowercase()
        val knownAuthUids = getKnownLinkedAuthUserIds(context)
        val sessionEmail = session.email.trim().lowercase()
            .takeIf { it.isNotBlank() && !SupabaseClient.isSyntheticPhoneEmail(it) }
            .orEmpty()

        val sameKnownProfile = prevOwnerId == session.userId ||
            knownAuthUids.contains(session.userId) ||
            (prevOwnerId.isNullOrBlank() && !prevOwnerEmail.isNullOrBlank() && sessionEmail.isNotBlank() && prevOwnerEmail == sessionEmail)
        val switchedAccount = (!prevOwnerId.isNullOrBlank() || !prevOwnerEmail.isNullOrBlank()) && !sameKnownProfile

        val canonicalBackupOwner = if (switchedAccount) {
            session.userId
        } else {
            resolveCloudBackupOwnerId(context, session.userId)
        }

        if (switchedAccount) {
            Log.i(TAG_CLOUD_RECOVERY, "Cloud account switched ($prevOwnerId -> ${session.userId}); performing full local workspace isolation.")
            com.example.backup.CloudBackupManager.resetStatusForAccountSwitch(context, canonicalBackupOwner)

            AppDatabase.closeDatabase()
            context.databaseList()
                .filter { dbName ->
                    dbName == "salary_friend_database" || dbName.startsWith("salary_worker_")
                }
                .forEach { dbName ->
                    try {
                        val dbFile = context.getDatabasePath(dbName)
                        AppDatabase.cleanupJournalSidecars(dbFile)
                        context.deleteDatabase(dbName)
                    } catch (_: Exception) {
                    }
                }

            val dao = db(context).syncDao()
            dao.clearAllSyncQueue()
            val freshLocalUserId = UUID.randomUUID().toString()
            DeviceIdentityProvider.persistLocalUserId(context, freshLocalUserId)
            val meta = DeviceIdentityProvider.getDeviceMetadata(context)
            val now = wallClockProvider()
            val trialEnd = now + DEFAULT_TRIAL_DAYS * ONE_DAY_MS
            val graceEnd = trialEnd + DEFAULT_GRACE_DAYS * ONE_DAY_MS
            upsertSealedAccount(
                context,
                dao,
                LocalAccountEntity(
                    localUserId = freshLocalUserId,
                    deviceId = meta.deviceId,
                    supabaseUserId = session.userId,
                    displayName = "",
                    phone = "",
                    email = sessionEmail,
                    contactInfo = sessionEmail,
                    accountStatus = AccountStatus.TRIAL,
                    trialStartedAt = now,
                    trialEndsAt = trialEnd,
                    accessUntil = trialEnd,
                    trialOperationsLimit = DEFAULT_TRIAL_OPS_LIMIT,
                    trialOperationsUsed = 0,
                    graceDays = DEFAULT_GRACE_DAYS,
                    graceUntil = graceEnd,
                    canWrite = true,
                    isAuthenticatedUser = true,
                    isAdmin = false,
                    lastElapsedRealtimeMs = elapsedRealtimeProvider(),
                    appVersion = meta.appVersion,
                    initialBackfillDone = true,
                    createdAt = now
                )
            )

            val editor = prefs.edit()
                .putStringSet("registered_users", emptySet())
                .remove("active_user")
                .putStringSet("archived_workers", emptySet())
                .putStringSet(KEY_CLOUD_OWNED_WORKERS, emptySet())
                .remove(KEY_CLOUD_LINKED_WORKER)
                .remove(KEY_CANONICAL_PROFILE_ID)
                .remove(KEY_CLOUD_BACKUP_OWNER_UID)
                .remove(KEY_KNOWN_PROFILE_AUTH_UIDS)
                .remove("default_account_name")
                .remove("always_open_default_account")
                .remove("legacy_db_owner")
            prefs.all.keys
                .filter { it.startsWith("deleted_spending_dates_") }
                .forEach { editor.remove(it) }
            editor.commit()
        } else {
            com.example.backup.CloudBackupManager.resetStatusForAccountSwitch(context, canonicalBackupOwner)
        }

        val ownerEditor = prefs.edit().putString(KEY_CLOUD_OWNER_USER_ID, session.userId)
        if (sessionEmail.isNotBlank()) {
            ownerEditor.putString(KEY_CLOUD_OWNER_EMAIL, sessionEmail)
        } else if (switchedAccount) {
            ownerEditor.remove(KEY_CLOUD_OWNER_EMAIL)
        }
        ownerEditor.commit()
        return switchedAccount
    }

    private suspend fun finalizeCloudRecoveredWorkspace(
        context: Context,
        session: SupabaseSession,
        recoveredWorkers: List<String>,
        preferredPrimary: String?
    ): String? {
        if (recoveredWorkers.isEmpty()) return null
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val regMap = linkedMapOf<String, String>()
        (prefs.getStringSet("registered_users", emptySet()) ?: emptySet())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .forEach { regMap[it.lowercase()] = it }
        recoveredWorkers.forEach { w ->
            val trimmed = w.trim()
            if (trimmed.isNotBlank()) regMap[trimmed.lowercase()] = trimmed
        }

        val hasNonDefaultCloudWorker = recoveredWorkers.any { !it.equals("حساب_افتراضي", ignoreCase = true) }
        val filteredRecovered = if (hasNonDefaultCloudWorker) {
            recoveredWorkers.filterNot {
                it.equals("حساب_افتراضي", ignoreCase = true) && isUntouchedDefaultPlaceholderWorker(context, it)
            }.ifEmpty { recoveredWorkers }
        } else {
            recoveredWorkers
        }

        if (hasNonDefaultCloudWorker &&
            regMap.containsKey("حساب_افتراضي") &&
            isUntouchedDefaultPlaceholderWorker(context, "حساب_افتراضي")
        ) {
            regMap.remove("حساب_افتراضي")
            val archived = (prefs.getStringSet("archived_workers", emptySet()) ?: emptySet())
                .filterNot { it.equals("حساب_افتراضي", ignoreCase = true) }
                .toSet()
            prefs.edit().putStringSet("archived_workers", archived).apply()
            try {
                AppDatabase.closeDatabaseForUser("حساب_افتراضي")
            } catch (_: Exception) {
            }
        }

        val resolvedActive = preferredPrimary
            ?.trim()
            ?.takeIf { pref -> filteredRecovered.any { it.equals(pref, ignoreCase = true) } }
            ?.let { pref -> filteredRecovered.first { it.equals(pref, ignoreCase = true) } }
            ?: filteredRecovered.firstOrNull { !it.equals("حساب_افتراضي", ignoreCase = true) }
            ?: filteredRecovered.first()

        val prevOwned = prefs.getStringSet(KEY_CLOUD_OWNED_WORKERS, emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val updatedOwned = (prevOwned + filteredRecovered)
            .distinctBy { it.lowercase() }
            .toSet()

        val sessionEmail = session.email.trim().lowercase()
            .takeIf { it.isNotBlank() && !SupabaseClient.isSyntheticPhoneEmail(it) }
            .orEmpty()

        val editor = prefs.edit()
            .putStringSet("registered_users", LinkedHashSet(regMap.values))
            .putString("active_user", resolvedActive)
            .putString(KEY_CLOUD_LINKED_WORKER, resolvedActive)
            .putString(KEY_CLOUD_OWNER_USER_ID, session.userId)
            .putStringSet(KEY_CLOUD_OWNED_WORKERS, updatedOwned)
        if (sessionEmail.isNotBlank()) {
            editor.putString(KEY_CLOUD_OWNER_EMAIL, sessionEmail)
        }
        val currDefault = prefs.getString("default_account_name", null)?.trim()
        if (currDefault.isNullOrBlank() ||
            (currDefault.equals("حساب_افتراضي", ignoreCase = true) && hasNonDefaultCloudWorker)
        ) {
            if (prefs.getBoolean("always_open_default_account", false)) {
                editor.putString("default_account_name", resolvedActive)
            }
        }
        if (prefs.getString("legacy_db_owner", null).isNullOrBlank() ||
            (prefs.getString("legacy_db_owner", null).equals("حساب_افتراضي", ignoreCase = true) && hasNonDefaultCloudWorker)
        ) {
            editor.putString("legacy_db_owner", resolvedActive)
        }
        editor.commit()
        return resolvedActive
    }

    private suspend fun performUnifiedCloudRestore(
        context: Context,
        session: SupabaseSession,
        allowEmptyFoundSuccess: Boolean
    ): CloudRecoveryOutcome {
        prepareLocalWorkspaceForAuthenticatedSession(context, session)

        // Single canonical recovery order:
        // 1) Compressed JSON (.json.gz) from user's private cloud bucket folder
        // 2) SQL tables LWW-merge for the exact signed-in user session
        val storageOutcome = com.example.backup.CloudBackupManager.downloadAndRestoreStorageOnly(
            context = context,
            session = session,
            mergeWithExisting = true
        )
        if (storageOutcome is com.example.backup.RestoreOutcome.Error &&
            (storageOutcome.reason.contains("OWNER-MISMATCH") ||
                storageOutcome.reason.contains("OWNER-MISSING") ||
                storageOutcome.reason.contains("OWNER-AUTH-REQUIRED"))
        ) {
            return CloudRecoveryOutcome.Error(storageOutcome.reason)
        }
        val storageSucceeded = storageOutcome is com.example.backup.RestoreOutcome.Success
        val sqlOutcome = recoverCloudWorkersIntoLocalRoomWithOutcome(
            context = context,
            session = session,
            allowEmptyFoundSuccess = allowEmptyFoundSuccess || storageSucceeded
        )

        val storageSuccess = storageOutcome as? com.example.backup.RestoreOutcome.Success
        if (sqlOutcome is CloudRecoveryOutcome.Success) {
            val s = sqlOutcome.summary
            val mergedWorkers = (s.recoveredWorkers + storageSuccess?.restoredWorkers.orEmpty())
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }
            val preferredPrimary = s.activeWorker
                ?.takeIf { !it.equals("حساب_افتراضي", ignoreCase = true) }
                ?: storageSuccess?.activeWorker?.takeIf { !it.equals("حساب_افتراضي", ignoreCase = true) }
                ?: s.activeWorker
                ?: storageSuccess?.activeWorker
            val finalActive = finalizeCloudRecoveredWorkspace(
                context = context,
                session = session,
                recoveredWorkers = mergedWorkers,
                preferredPrimary = preferredPrimary
            ) ?: preferredPrimary
            val finalOps = maxOf(s.operationsCount, storageSuccess?.totalOperations ?: 0)
            return CloudRecoveryOutcome.Success(
                s.copy(
                    workersCount = mergedWorkers.size,
                    operationsCount = finalOps,
                    recoveredWorkers = mergedWorkers,
                    activeWorker = finalActive
                )
            )
        }

        if (storageSuccess != null) {
            val workers = storageSuccess.restoredWorkers
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }
            val finalActive = finalizeCloudRecoveredWorkspace(
                context = context,
                session = session,
                recoveredWorkers = workers,
                preferredPrimary = storageSuccess.activeWorker
            ) ?: storageSuccess.activeWorker
            return CloudRecoveryOutcome.Success(
                CloudRecoverySummary(
                    workersCount = workers.size,
                    operationsCount = storageSuccess.totalOperations,
                    transactionsCount = storageSuccess.totalOperations,
                    salaryHistoriesCount = 0,
                    leavesCount = 0,
                    pieceTypesCount = 0,
                    currenciesCount = 0,
                    recoveredWorkers = workers,
                    activeWorker = finalActive
                )
            )
        }

        return sqlOutcome
    }

    suspend fun signOutCloudAccount(context: Context): LocalAccountEntity {
        clearPendingPhoneLinkState()
        transport.clearSession(context)
        if (transport === SupabaseClient) {
            GoogleSignInHelper.clearCredentialState(context)
        }
        clearCloudLinkedPrimaryWorker(context)
        com.example.backup.CloudBackupManager.resetStatusForAccountSwitch(context, null)
        val current = ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        val updated = current.copy(
            supabaseUserId = null,
            phone = "",
            phoneVerified = false,
            phoneVerifiedAt = null,
            isAuthenticatedUser = false,
            isAdmin = false
        )
        upsertSealedAccount(context, dao, updated)
        if (current.isAuthenticatedUser && current.supabaseUserId != null) {
            val deviceName = DeviceIdentityProvider.getDeviceMetadata(context).deviceModel.ifBlank { android.os.Build.MODEL.orEmpty() }
            com.example.util.AppNotificationHelper.notifyDeviceUnlinked(
                context = context,
                eventKey = "DEVICE_UNLINKED:${current.supabaseUserId}:${current.deviceId}:${wallClockProvider() / 60_000L}",
                deviceName = deviceName
            )
        }
        return updated
    }

    internal suspend fun mergeCloudTablesAfterStorageRestore(
        context: Context,
        session: SupabaseSession
    ): CloudRecoveryOutcome = syncMutex.withLock {
        recoverCloudWorkersIntoLocalRoomWithOutcome(
            context = context,
            session = session,
            allowEmptyFoundSuccess = false
        )
    }

    private suspend fun verifyAndPersistAdminFlag(
        context: Context,
        dao: SyncDao,
        account: LocalAccountEntity,
        session: SupabaseSession
    ): LocalAccountEntity {
        if (session.isAnonymous || !account.isAuthenticatedUser) {
            return if (account.isAdmin) {
                account.copy(isAdmin = false).also { upsertSealedAccount(context, dao, it) }
            } else {
                account
            }
        }
        return when (val check = transport.checkProfileIsAdmin(context, session)) {
            is TransportCallResult.Success -> {
                val resolvedAdmin = check.data
                Log.d(TAG_AUTH, "verifyAndPersistAdminFlag: userId=${session.userId}, isAdmin=$resolvedAdmin")
                if (resolvedAdmin != account.isAdmin) {
                    account.copy(isAdmin = resolvedAdmin).also { upsertSealedAccount(context, dao, it) }
                } else {
                    account
                }
            }
            is TransportCallResult.HttpError -> {
                Log.w(TAG_AUTH, "verifyAndPersistAdminFlag HttpError: code=${check.code}, detail=${check.message}")
                if ((check.code == 401 || check.code == 403) && account.isAdmin) {
                    account.copy(isAdmin = false).also { upsertSealedAccount(context, dao, it) }
                } else {
                    account
                }
            }
            is TransportCallResult.NetworkError -> {
                Log.w(TAG_AUTH, "verifyAndPersistAdminFlag NetworkError: ${check.message}")
                account
            }
            TransportCallResult.NotConfigured -> account
        }
    }

    private suspend fun requireAdminOnlineSession(context: Context): Pair<SupabaseSession?, AdminActionResult.Error?> {
        if (!isInternetAvailable(context)) {
            return null to AdminActionResult.Error(
                message = AppErrorFormatter.withCode("عمليات إدارة النظام تتطلب اتصالاً نشطاً بالإنترنت.", "ADMIN-OFFLINE"),
                isOffline = true
            )
        }
        if (!transport.isConfigured()) {
            return null to AdminActionResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "ADMIN-CFG-MISSING")
            )
        }
        val sessionRes = transport.ensureSession(context)
        val session = when (sessionRes) {
            is TransportCallResult.Success -> sessionRes.data
            is TransportCallResult.HttpError -> return null to AdminActionResult.Error(
                AppErrorFormatter.withCode(
                    "خطأ في المصادقة (${sessionRes.code})",
                    AppErrorFormatter.httpCode("ADMIN-SESS", sessionRes.code, sessionRes.message)
                )
            )
            is TransportCallResult.NetworkError -> return null to AdminActionResult.Error(
                AppErrorFormatter.withCode(
                    "تعذر الاتصال بالإنترنت: ${sessionRes.message}",
                    AppErrorFormatter.networkCode("ADMIN-SESS", sessionRes.message)
                ),
                isOffline = true
            )
            TransportCallResult.NotConfigured -> return null to AdminActionResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "ADMIN-CFG-MISSING")
            )
        }
        if (session.isAnonymous) {
            clearLocalAdminFlag(context)
            return null to AdminActionResult.Error(
                AppErrorFormatter.withCode("غير مصرح: يجب تسجيل الدخول بحساب أدمن", "ADMIN-FORBIDDEN-ANON"),
                isForbidden = true
            )
        }
        when (val check = transport.checkProfileIsAdmin(context, session)) {
            is TransportCallResult.Success -> {
                if (!check.data) {
                    clearLocalAdminFlag(context)
                    return null to AdminActionResult.Error(
                        AppErrorFormatter.withCode("غير مصرح: هذا الحساب لا يملك صلاحية الأدمن", "ADMIN-FORBIDDEN-ROLE"),
                        isForbidden = true
                    )
                }
                db(context).syncDao().getAccountDirect()?.let { acc ->
                    if (!acc.isAdmin) upsertSealedAccount(context, db(context).syncDao(), acc.copy(isAdmin = true))
                }
            }
            is TransportCallResult.HttpError -> {
                if (check.code == 401 || check.code == 403 || check.message.contains("Forbidden", ignoreCase = true)) {
                    clearLocalAdminFlag(context)
                    return null to AdminActionResult.Error(
                        AppErrorFormatter.withCode(
                            "غير مصرح: صلاحية الأدمن مطلوبة",
                            AppErrorFormatter.httpCode("ADMIN-FORBIDDEN", check.code, check.message)
                        ),
                        isForbidden = true
                    )
                }
                return null to AdminActionResult.Error(friendlyAdminError(check.code, check.message))
            }
            is TransportCallResult.NetworkError -> {
                return null to AdminActionResult.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالإنترنت: ${check.message}",
                        AppErrorFormatter.networkCode("ADMIN-CHECK", check.message)
                    ),
                    isOffline = true
                )
            }
            TransportCallResult.NotConfigured -> {
                return null to AdminActionResult.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "ADMIN-CFG-MISSING")
                )
            }
        }
        return session to null
    }

    private suspend fun clearLocalAdminFlag(context: Context) {
        val dao = db(context).syncDao()
        val acc = dao.getAccountDirect() ?: return
        if (acc.isAdmin) {
            upsertSealedAccount(context, dao, acc.copy(isAdmin = false))
        }
    }

    private fun friendlyAdminError(code: Int, raw: String): String {
        val base = when {
            code == 401 || code == 403 || raw.contains("Forbidden", ignoreCase = true) || raw.contains("admin privilege", ignoreCase = true) ->
                "غير مصرح: هذه العملية تتطلب صلاحية أدمن معتمدة من الخادم."
            raw.contains("PGRST202", ignoreCase = true) &&
                (raw.contains("grant_referral_reward", ignoreCase = true) || raw.contains("grant-referral-reward", ignoreCase = true)) ->
                "تعذر العثور على دالة منح المكافآت (grant_referral_reward) في الخادم (PGRST202). يرجى تشغيل ملف supabase/migrations/20261221_fix_grant_referral_reward_rpc.sql (أو supabase/audit_and_referrals_upgrade.sql) في SQL Editor ثم إعادة تحميل المخطط (NOTIFY pgrst, 'reload schema';)."
            raw.contains("PGRST202", ignoreCase = true) || raw.contains("Could not find the function", ignoreCase = true) ->
                "الدالة الإدارية المطلوبة غير منشورة بعد على الخادم أو تحتاج تحديث ذاكرة المخطط (PGRST202). يرجى تنفيذ ملف الترقية SQL وتحديث المخطط."
            code == 409 || raw.contains("already_granted", ignoreCase = true) || raw.contains("مسبقاً") ->
                raw.takeIf { it.contains("مكافأة") } ?: "تم منح مكافأة هذه الدعوة مسبقاً ولا يمكن تكرارها."
            raw.contains("نفسه") || raw.contains("self-referral", ignoreCase = true) ->
                "لا يمكن منح مكافأة لدعوة ذاتية."
            else -> "تعذر تنفيذ العملية الإدارية: $raw"
        }
        return AppErrorFormatter.withCode(base, AppErrorFormatter.httpCode("ADMIN", code, raw))
    }

    private suspend fun <T> mapAdminTransportFailure(context: Context, err: TransportCallResult<T>): AdminActionResult.Error {
        return when (err) {
            is TransportCallResult.HttpError -> {
                val forbidden = err.code == 401 || err.code == 403 || err.message.contains("Forbidden", ignoreCase = true)
                AdminActionResult.Error(friendlyAdminError(err.code, err.message), isForbidden = forbidden)
            }
            is TransportCallResult.NetworkError -> {
                AdminActionResult.Error(
                    AppErrorFormatter.withCode(
                        "انقطع الاتصال بالإنترنت: ${err.message}",
                        AppErrorFormatter.networkCode("ADMIN", err.message)
                    ),
                    isOffline = true
                )
            }
            TransportCallResult.NotConfigured -> AdminActionResult.Error(
                AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة", "ADMIN-CFG-MISSING")
            )
            is TransportCallResult.Success -> AdminActionResult.Error(
                AppErrorFormatter.withCode("خطأ غير متوقع", "ADMIN-UNKNOWN")
            )
        }
    }

    suspend fun adminLoadDashboardSnapshot(
        context: Context,
        paymentsLimit: Int = 50,
        paymentsOffset: Int = 0,
        actionsLimit: Int = 50,
        actionsOffset: Int = 0
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        return when (
            val res = transport.adminGetDashboardSnapshot(
                context, session, paymentsLimit, paymentsOffset, actionsLimit, actionsOffset
            )
        ) {
            is TransportCallResult.Success -> {
                res.data.referrals
                    .filter { it.status.equals("REJECTED", ignoreCase = true) && it.id.isNotBlank() }
                    .forEach { ref ->
                        com.example.util.AppNotificationHelper.notifyReferralRewardRejected(
                            context = context,
                            eventKey = "ref_rejected_${ref.id}",
                            reason = ref.rewardReason,
                            referralCode = ref.inviteCode
                        )
                    }
                AdminActionResult.Success(res.data)
            }
            else -> mapAdminTransportFailure(context, res)
        }
    }

    suspend fun adminUpdateUserAccess(
        context: Context,
        userId: String,
        accountStatus: String,
        accessUntilMs: Long?,
        trialOperationsLimit: Int?,
        graceDays: Int,
        adminNote: String,
        reason: String
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminUpdateUserAccess(
            context, session, userId, accountStatus, accessUntilMs, trialOperationsLimit, graceDays, adminNote, reason
        )
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        return adminLoadDashboardSnapshot(context)
    }

    suspend fun adminManualActivateSubscription(
        context: Context,
        userId: String,
        planId: String?,
        customDays: Int?,
        reason: String
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminManualActivateSubscription(context, session, userId, planId, customDays, reason)
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        return adminLoadDashboardSnapshot(context)
    }

    suspend fun adminManagePlan(
        context: Context,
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
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminManagePlan(
            context, session, id, code, name, description, billingPeriod, price, currency, durationDays, discountPercent, isActive, currencyName, currencySymbol
        )
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        return adminLoadDashboardSnapshot(context)
    }

    suspend fun adminUpdateTrialConfig(
        context: Context,
        trialMode: String,
        defaultTrialDays: Int,
        defaultOperationsLimit: Int,
        startTrigger: String,
        defaultGraceDays: Int,
        supportContact: String,
        adminWhatsappNumber: String,
        transferInstructions: String
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminUpdateTrialConfig(
            context, session, trialMode, defaultTrialDays, defaultOperationsLimit, startTrigger, defaultGraceDays, supportContact, adminWhatsappNumber, transferInstructions
        )
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        return adminLoadDashboardSnapshot(context)
    }

    suspend fun adminReviewPayment(
        context: Context,
        paymentId: String,
        decision: String,
        customDays: Int?,
        customExpiresAtMs: Long?,
        rejectionReason: String
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminReviewPayment(
            context, session, paymentId, decision, customDays, customExpiresAtMs, rejectionReason
        )
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        return adminLoadDashboardSnapshot(context)
    }

    suspend fun adminSetWorkerSuspended(
        context: Context,
        workerAccountId: String,
        suspend: Boolean,
        reason: String = ""
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminSetWorkerSuspended(context, session, workerAccountId, suspend, reason)
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        return adminLoadDashboardSnapshot(context)
    }

    suspend fun adminUpdateUserTier(
        context: Context,
        userId: String,
        accountTier: String,
        maxWorkers: Int,
        reason: String = ""
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminUpdateUserTier(context, session, userId, accountTier, maxWorkers, reason)
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        return adminLoadDashboardSnapshot(context)
    }

    suspend fun adminGrantReferralReward(
        context: Context,
        request: GrantReferralRewardRequest
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminGrantReferralReward(context, session, request)
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        if (!res.data) {
            return AdminActionResult.Error(
                AppErrorFormatter.withCode(
                    "تم منح مكافأة هذه الدعوة مسبقاً ولا يمكن تكرارها.",
                    "ADMIN-REFERRAL-ALREADY-GRANTED"
                )
            )
        }
        val eventStamp = "${request.invitedProfileId}:${request.rewardType}:${request.rewardDays}:${request.rewardPoints}:${request.rewardPlanId.orEmpty()}:${request.rewardValue}"
        when (request.rewardType.trim().uppercase()) {
            "DAYS" -> com.example.util.AppNotificationHelper.notifyAdminRewardDays(
                context = context,
                eventKey = "ADMIN_REWARD_DAYS:$eventStamp",
                days = request.rewardDays,
                reason = request.reason
            )
            "PLAN" -> com.example.util.AppNotificationHelper.notifyAdminRewardPlan(
                context = context,
                eventKey = "ADMIN_REWARD_PLAN:$eventStamp",
                planName = request.rewardValue.ifBlank { request.rewardPlanId.orEmpty() },
                reason = request.reason
            )
            "POINTS" -> com.example.util.AppNotificationHelper.notifyAdminRewardPoints(
                context = context,
                eventKey = "ADMIN_REWARD_POINTS:$eventStamp",
                points = request.rewardPoints,
                reason = request.reason
            )
            else -> com.example.util.AppNotificationHelper.notifyAdminRewardCustom(
                context = context,
                eventKey = "ADMIN_REWARD_CUSTOM:$eventStamp",
                rewardValue = request.rewardValue,
                reason = request.reason
            )
        }
        com.example.util.AppNotificationHelper.notifyAdminGrant(
            context = context,
            eventKey = "ADMIN_GRANT_NOTIFICATION:$eventStamp",
            rewardType = request.rewardType,
            rewardValue = request.rewardValue.ifBlank { request.rewardDays.takeIf { it > 0 }?.toString() ?: request.rewardPoints.toString() },
            reason = request.reason
        )
        return adminLoadDashboardSnapshot(context)
    }

    suspend fun adminRetryRewardSms(
        context: Context,
        smsRequestId: String,
        reason: String = "إعادة محاولة إرسال رسالة المكافأة"
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminRetryRewardSms(context, session, smsRequestId, reason)
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        return adminLoadDashboardSnapshot(context)
    }

    suspend fun adminManagePlanExtended(
        context: Context,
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
    ): AdminActionResult<AdminDashboardSnapshot> {
        val (session, guardErr) = requireAdminOnlineSession(context)
        if (guardErr != null || session == null) return guardErr ?: AdminActionResult.Error("غير مصرح")
        val res = transport.adminManagePlanExtended(
            context, session, id, code, name, description, billingPeriod,
            price, currency, durationDays, discountPercent, isActive, currencyName, currencySymbol,
            accountTier, maxWorkers, operationsLimit, features
        )
        if (res !is TransportCallResult.Success) return mapAdminTransportFailure(context, res)
        return adminLoadDashboardSnapshot(context)
    }

    private fun resolveServerUpdatedMs(obj: JSONObject, fallback: Long = 0L): Long {
        val direct = obj.optLong("updated_at_ms", 0L)
        if (direct > 0L) return direct
        val parsed = SupabaseClient.parseIsoOrEpochMs(obj.opt("updated_at"))
        return parsed ?: fallback
    }

    private suspend fun recoverCloudWorkersIntoLocalRoomWithOutcome(
        context: Context,
        session: SupabaseSession,
        allowEmptyFoundSuccess: Boolean
    ): CloudRecoveryOutcome = SalaryRepository.withSystemWriteAccess {
        Log.d(TAG_CLOUD_RECOVERY, "recoverCloudWorkersIntoLocalRoom start: allowEmptyFoundSuccess=$allowEmptyFoundSuccess")
        val cloud = when (val res = transport.pullUserCloudData(context, session)) {
            is TransportCallResult.Success -> res.data
            is TransportCallResult.HttpError -> {
                Log.e(TAG_CLOUD_RECOVERY, "pullUserCloudData failed HTTP ${res.code}: ${res.message}")
                return@withSystemWriteAccess CloudRecoveryOutcome.Error(
                    AppErrorFormatter.withCode(
                        "فشل استدعاء الخادم لاسترجاع البيانات (HTTP ${res.code}): ${res.message.take(120)}",
                        AppErrorFormatter.httpCode("RECOVER", res.code, res.message)
                    )
                )
            }
            is TransportCallResult.NetworkError -> {
                Log.e(TAG_CLOUD_RECOVERY, "pullUserCloudData failed network: ${res.message}")
                return@withSystemWriteAccess CloudRecoveryOutcome.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالخادم أثناء استرجاع البيانات: ${res.message}",
                        AppErrorFormatter.networkCode("RECOVER", res.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                return@withSystemWriteAccess CloudRecoveryOutcome.Error(
                    AppErrorFormatter.withCode("الخدمة السحابية غير مهيأة.", "RECOVER-CFG-MISSING")
                )
            }
        }

        if (!cloud.found) {
            if (cloud.errorMessage.isNotBlank()) {
                Log.e(TAG_CLOUD_RECOVERY, "pullUserCloudData returned found=false with error: ${cloud.errorMessage}")
                return@withSystemWriteAccess CloudRecoveryOutcome.Error(
                    AppErrorFormatter.withCode(
                        "رفض الخادم استرجاع البيانات: ${cloud.errorMessage}",
                        AppErrorFormatter.extractServerCode(cloud.errorMessage)?.let { "RECOVER-DENIED-$it" } ?: "RECOVER-DENIED"
                    )
                )
            }
            if (!allowEmptyFoundSuccess) {
                Log.w(TAG_CLOUD_RECOVERY, "pullUserCloudData returned found=false (no cloud records for user)")
                return@withSystemWriteAccess CloudRecoveryOutcome.Error(
                    AppErrorFormatter.withCode("لم يتم العثور على بيانات عمال محفوظة لهذا الحساب في السحابة.", "RECOVER-EMPTY")
                )
            }
            Log.d(TAG_CLOUD_RECOVERY, "pullUserCloudData found=false (new/empty cloud account), continuing sign-in cleanly")
            return@withSystemWriteAccess CloudRecoveryOutcome.Success(
                CloudRecoverySummary(
                    workersCount = 0,
                    operationsCount = 0,
                    transactionsCount = 0,
                    salaryHistoriesCount = 0,
                    leavesCount = 0,
                    pieceTypesCount = 0,
                    currenciesCount = 0,
                    recoveredWorkers = emptyList(),
                    activeWorker = null
                )
            )
        }

        val cloudHasAnyRecords = cloud.workers.isNotEmpty() ||
            cloud.transactions.isNotEmpty() ||
            cloud.salaryHistories.isNotEmpty() ||
            cloud.spendingHistories.isNotEmpty() ||
            cloud.leaves.isNotEmpty() ||
            cloud.pieceTypes.isNotEmpty() ||
            cloud.currencies.isNotEmpty() ||
            cloud.accountClosures.isNotEmpty()
        if (!cloudHasAnyRecords) {
            if (!allowEmptyFoundSuccess) {
                Log.w(TAG_CLOUD_RECOVERY, "pullUserCloudData returned 0 workers and 0 operations for user=${session.userId}")
                return@withSystemWriteAccess CloudRecoveryOutcome.Error(
                    AppErrorFormatter.withCode("لم يتم العثور على بيانات عمال محفوظة لهذا الحساب في السحابة.", "RECOVER-EMPTY")
                )
            }
            return@withSystemWriteAccess CloudRecoveryOutcome.Success(
                CloudRecoverySummary(
                    workersCount = 0,
                    operationsCount = 0,
                    transactionsCount = 0,
                    salaryHistoriesCount = 0,
                    leavesCount = 0,
                    pieceTypesCount = 0,
                    currenciesCount = 0,
                    recoveredWorkers = emptyList(),
                    activeWorker = null
                )
            )
        }

        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val registeredByLower = linkedMapOf<String, String>()
        prefs.getStringSet("registered_users", emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.forEach { existing ->
                if (existing.equals("حساب_افتراضي", ignoreCase = true) && isUntouchedDefaultPlaceholderWorker(context, existing)) {
                    return@forEach
                }
                val norm = existing.lowercase()
                if (!registeredByLower.containsKey(norm)) {
                    registeredByLower[norm] = existing
                }
            }

        val recoveredKeys = linkedSetOf<String>()
        val deletedKeysLower = mutableSetOf<String>()
        val defaultAliasTargets = linkedMapOf<String, String>()

        var txCount = 0
        var shCount = 0
        var sphCount = 0
        var lvCount = 0
        var ptCount = 0
        var curCount = 0

        fun addRegisteredCanonical(name: String) {
            val trimmed = name.trim()
            if (trimmed.isBlank()) return
            registeredByLower[trimmed.lowercase()] = trimmed
        }

        fun removeRegisteredCanonical(name: String) {
            registeredByLower.remove(name.trim().lowercase())
        }

        fun resolveCanonicalExistingOrNew(key: String): String {
            val trimmed = key.trim()
            return registeredByLower[trimmed.lowercase()] ?: trimmed
        }

        fun normalizeWorkerKey(rawKey: String, employeeName: String = ""): String {
            val trimmedKey = rawKey.trim()
            val trimmedName = employeeName.trim()
            return when {
                trimmedKey.equals("default", ignoreCase = true) && trimmedName.isNotBlank() -> trimmedName
                trimmedKey.isNotBlank() -> trimmedKey
                else -> trimmedName
            }
        }

        suspend fun ensureCurrenciesSeeded(workerDb: AppDatabase, preferredCurrencyName: String? = null) {
            val curDao = workerDb.currencyDao()
            if (curDao.getCurrencyCount() == 0) {
                curDao.insertCurrencies(SalaryRepository.DEFAULT_CURRENCIES)
            }
            val targetName = preferredCurrencyName?.trim().orEmpty()
            if (targetName.isNotBlank()) {
                val existing = curDao.getAllCurrenciesDirect()
                if (existing.none { it.name.equals(targetName, ignoreCase = true) || it.id.equals(targetName, ignoreCase = true) }) {
                    val code = MoneyUtils.normalizePlanCurrency(targetName, "")
                    val meta = if (code.isNotBlank()) MoneyUtils.getCurrencyMetadata(code) else null
                    curDao.insertCurrency(
                        CurrencyItem(
                            id = meta?.code ?: "CLOUD_${targetName.hashCode()}",
                            name = targetName,
                            symbol = meta?.symbol ?: targetName,
                            flag = meta?.flag ?: "💱",
                            isCustom = meta == null
                        )
                    )
                }
            }
        }

        try {
            cloud.workers.forEach { w ->
                val rawKey = w.optString("local_worker_key").trim()
                val rawEmpName = w.optString("employee_name").trim()
                val key = resolveCanonicalExistingOrNew(normalizeWorkerKey(rawKey, rawEmpName))
                if (key.isBlank()) return@forEach
                if (rawKey.isBlank() || rawKey.equals("default", ignoreCase = true)) {
                    defaultAliasTargets[rawKey.lowercase()] = key
                    defaultAliasTargets["default"] = key
                    defaultAliasTargets[""] = key
                    registeredByLower.remove("default")
                }
                val serverUpdatedMs = resolveServerUpdatedMs(w, System.currentTimeMillis())
                val isWorkerDeleted = w.optBoolean("is_deleted", false)
                val isWorkerArchived = w.optBoolean("is_archived", false)
                val archivedSet = prefs.getStringSet("archived_workers", emptySet())?.toMutableSet() ?: mutableSetOf()
                if (isWorkerDeleted) {
                    removeRegisteredCanonical(key)
                    archivedSet.removeAll { it.equals(key, ignoreCase = true) }
                    prefs.edit().putStringSet("archived_workers", archivedSet).apply()
                    deletedKeysLower.add(key.lowercase())
                    return@forEach
                }
                if (isWorkerArchived) {
                    archivedSet.add(key)
                } else {
                    archivedSet.removeAll { it.equals(key, ignoreCase = true) }
                }
                prefs.edit().putStringSet("archived_workers", archivedSet).apply()
                val workerDb = AppDatabase.getDatabaseForUser(context, key)
                val existingSettings = workerDb.salaryDao().getSalarySettingsDirect()
                val workerCurrency = w.optString("currency", existingSettings?.currency ?: "ريال يمني")
                    .ifBlank { "ريال يمني" }
                val shouldApplyWorker = existingSettings == null ||
                    existingSettings.employeeName.isBlank() ||
                    serverUpdatedMs > existingSettings.updatedAt ||
                    (serverUpdatedMs == existingSettings.updatedAt && existingSettings.syncState != "PENDING")
                val incomingEmpNumber = w.optInt("employee_number", 0)
                    .takeIf { it >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER } ?: 0
                val existingEmpNumber = existingSettings?.employeeNumber
                    ?.takeIf { it >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER } ?: 0
                val lockedEmpNumber = when {
                    existingEmpNumber >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER -> existingEmpNumber
                    incomingEmpNumber >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER -> incomingEmpNumber
                    else -> 0
                }
                if (lockedEmpNumber >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) {
                    EmployeeRegistryManager.mergeExternalRegistryState(
                        prefs = prefs,
                        externalUsedNumbers = listOf(lockedEmpNumber),
                        externalNextCounter = lockedEmpNumber + 1,
                        externalWorkerNumbers = mapOf(key to lockedEmpNumber)
                    )
                }
                if (shouldApplyWorker) {
                    val baseSettings = existingSettings ?: SalarySettings(id = 1)
                    workerDb.salaryDao().insertOrUpdateSalarySettings(
                        baseSettings.copy(
                            id = 1,
                            employeeName = rawEmpName.ifBlank { key },
                            workMode = w.optString("work_mode", baseSettings.workMode),
                            monthlySalary = w.optDouble("monthly_salary", baseSettings.monthlySalary),
                            currency = workerCurrency,
                            standardSpendingAmount = w.optDouble("standard_spending_amount", baseSettings.standardSpendingAmount),
                            openingBalance = w.optDouble("opening_balance", baseSettings.openingBalance),
                            startWorkDate = w.optLong("start_work_date", baseSettings.startWorkDate),
                            stopWorkDate = if (w.isNull("stop_work_date")) null else w.optLong("stop_work_date"),
                            isWorkPaused = w.optBoolean("is_work_paused", baseSettings.isWorkPaused),
                            isSpendingDeductedFromSalary = w.optBoolean("is_spending_deducted_from_salary", baseSettings.isSpendingDeductedFromSalary),
                            employeeNumber = lockedEmpNumber,
                            contactPhone = w.optString("contact_phone", baseSettings.contactPhone),
                            contactEmail = w.optString("contact_email", baseSettings.contactEmail),
                            employeeNotes = w.optString("employee_notes", baseSettings.employeeNotes),
                            updatedAt = serverUpdatedMs,
                            syncState = "SYNCED"
                        )
                    )
                }
                ensureCurrenciesSeeded(workerDb, workerCurrency)
                addRegisteredCanonical(key)
                recoveredKeys.add(key)
            }

            // Merge server-side employee registry (monotonic counter + reserved deleted/archived numbers)
            cloud.employeeRegistry?.let { reg ->
                val extNext = reg.optInt("next_employee_number", EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER)
                val extUsed = mutableListOf<Int>()
                reg.optJSONArray("used_employee_numbers")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val n = arr.optInt(i, 0)
                        if (n >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) extUsed.add(n)
                    }
                }
                EmployeeRegistryManager.mergeExternalRegistryState(
                    prefs = prefs,
                    externalUsedNumbers = extUsed,
                    externalNextCounter = extNext
                )
            }

            // Merge organization/company settings via LWW (never overwrites newer local PENDING edits)
            cloud.companySettings?.let { csJson ->
                val incoming = CompanySettings.fromJson(csJson)
                CompanySettingsStore.mergeFromCloud(prefs, incoming)
            }

            fun resolveCanonicalChildKey(rawKey: String): String {
                val trimmed = rawKey.trim()
                if (trimmed.isBlank() || trimmed.equals("default", ignoreCase = true)) {
                    defaultAliasTargets[trimmed.lowercase()]?.let { return it }
                    defaultAliasTargets["default"]?.let { return it }
                    if (recoveredKeys.size == 1) return recoveredKeys.first()
                }
                return resolveCanonicalExistingOrNew(trimmed)
            }

            suspend fun resolveWorkerDbForChild(rawKey: String): AppDatabase? {
                val key = resolveCanonicalChildKey(rawKey)
                if (key.isBlank() || deletedKeysLower.contains(key.lowercase())) return null
                val db = AppDatabase.getDatabaseForUser(context, key)
                if (recoveredKeys.none { it.equals(key, ignoreCase = true) }) {
                    val existingSettings = db.salaryDao().getSalarySettingsDirect()
                    if (existingSettings == null || existingSettings.employeeName.isBlank()) {
                        db.salaryDao().insertOrUpdateSalarySettings(
                            SalarySettings(
                                id = 1,
                                employeeName = key,
                                updatedAt = existingSettings?.updatedAt ?: System.currentTimeMillis(),
                                syncState = "SYNCED"
                            )
                        )
                    }
                    ensureCurrenciesSeeded(db, existingSettings?.currency)
                    addRegisteredCanonical(key)
                    recoveredKeys.add(key)
                }
                return db
            }

            // Restore custom & worker currencies across matched worker(s)
            cloud.currencies.forEach { c ->
                val localId = c.optString("local_currency_id").ifBlank { c.optString("local_id") }.trim()
                if (localId.isBlank()) return@forEach
                val rawWorkerKey = c.optString("local_worker_key").trim()
                val isSharedLegacyCurrency = rawWorkerKey.isBlank() || rawWorkerKey.equals("default", ignoreCase = true)
                val targetDbs: List<AppDatabase> = if (isSharedLegacyCurrency && recoveredKeys.isNotEmpty()) {
                    recoveredKeys.mapNotNull { key -> resolveWorkerDbForChild(key) }
                } else {
                    listOfNotNull(resolveWorkerDbForChild(rawWorkerKey.ifBlank { "default" }))
                }
                val isDeleted = c.optBoolean("is_deleted", false)
                val name = c.optString("name", "").trim()
                val symbol = c.optString("symbol", name).ifBlank { name }
                val flag = c.optString("flag", "💱").ifBlank { "💱" }
                val isCustom = c.optBoolean("is_custom", true)
                var applied = false
                targetDbs.forEach { db ->
                    val curDao = db.currencyDao()
                    if (isDeleted) {
                        curDao.deleteCurrencyById(localId)
                    } else if (name.isNotBlank()) {
                        curDao.insertCurrency(
                            CurrencyItem(
                                id = localId,
                                name = name,
                                symbol = symbol,
                                flag = flag,
                                isCustom = isCustom
                            )
                        )
                        applied = true
                    }
                }
                if (applied) curCount++
            }

            // Phase 8: Merge immutable account_closures BEFORE transactions so locked periods are guarded
            cloud.accountClosures.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
                val db = resolveWorkerDbForChild(key) ?: return@forEach
                val closureDao = db.accountClosureDao()
                list.forEach { obj ->
                    val parsed = com.example.util.AccountClosure.fromJson(obj) ?: return@forEach
                    closureDao.insertIfAbsent(parsed.copy(syncState = "SYNCED").toEntity())
                }
            }

            // LWW merge + tombstone propagation + natural-key zero-duplication for transactions
            cloud.transactions.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
                val db = resolveWorkerDbForChild(key) ?: return@forEach
                val txDao = db.transactionDao()
                val localClosures = db.accountClosureDao().getAllClosuresDirect()
                    .map { com.example.util.AccountClosure.fromEntity(it) }
                val latestLockedCutoffMs = com.example.util.AccountClosureGuard.latestClosedCutoffMs(localClosures)
                val existingList = txDao.getAllTransactionsIncludingDeletedDirect()
                val byUuid = existingList.associateByTo(linkedMapOf()) { it.clientUuid }
                val byNatural = existingList.associateByTo(linkedMapOf()) { com.example.backup.CompressedJsonBackupCodec.transactionNaturalKey(it) }
                list.forEach { t ->
                    val cuuid = t.optString("client_uuid").trim()
                    if (cuuid.isBlank()) return@forEach
                    val txTime = t.optLong("tx_timestamp", t.optLong("timestamp", System.currentTimeMillis()))
                    val serverUpdatedMs = resolveServerUpdatedMs(t, txTime)
                    val serverDeleted = t.optBoolean("is_deleted", false)
                    val lockedClosureUuid = if (t.isNull("locked_closure_uuid")) null else t.optString("locked_closure_uuid").trim().takeIf { it.isNotBlank() }
                    val candidate = Transaction(
                        id = 0,
                        type = t.optString("type", "SPENDING"),
                        amount = t.optDouble("amount", 0.0),
                        timestamp = txTime,
                        voiceNotePath = null,
                        voiceText = if (t.isNull("voice_text")) null else t.optString("voice_text"),
                        pieceName = if (t.isNull("piece_name")) null else t.optString("piece_name"),
                        pieceQuantity = t.optDouble("piece_quantity", 0.0),
                        pieceUnitPrice = t.optDouble("piece_unit_price", 0.0),
                        clientUuid = cuuid,
                        updatedAt = serverUpdatedMs,
                        syncState = "SYNCED",
                        isDeleted = serverDeleted,
                        withSpending = t.optBoolean("with_spending", true),
                        lockedClosureUuid = lockedClosureUuid
                    )
                    val matchedClosure = if (candidate.type == "SETTLEMENT") {
                        localClosures.firstOrNull {
                            it.isLocked && (it.clientUuid == cuuid || it.settlementTxUuid == cuuid)
                        }
                    } else null
                    val effectiveCandidate = if (matchedClosure != null && candidate.lockedClosureUuid.isNullOrBlank()) {
                        candidate.copy(lockedClosureUuid = matchedClosure.clientUuid)
                    } else {
                        candidate
                    }
                    val natKey = com.example.backup.CompressedJsonBackupCodec.transactionNaturalKey(effectiveCandidate)
                    val existing = byUuid[cuuid] ?: byNatural[natKey]
                    val existingIsLocked = existing != null && (
                        !existing.lockedClosureUuid.isNullOrBlank() ||
                            (latestLockedCutoffMs != null && existing.timestamp <= latestLockedCutoffMs) ||
                            (existing.type == "SETTLEMENT" && localClosures.any {
                                it.isLocked && (
                                    it.clientUuid == existing.clientUuid ||
                                        it.settlementTxUuid == existing.clientUuid ||
                                        existing.timestamp <= it.periodEndMs
                                    )
                            })
                        )
                    // Protect EXISTING locked rows from reverse mutation/deletion while preserving missing historical rows during recovery.
                    if (existingIsLocked) {
                        if (existing != null && !existing.isDeleted) txCount++
                        return@forEach
                    }
                    if (existing == null || serverUpdatedMs > existing.updatedAt || (serverUpdatedMs == existing.updatedAt && existing.syncState != "PENDING")) {
                        val toSave = effectiveCandidate.copy(
                            id = existing?.id ?: 0,
                            voiceNotePath = existing?.voiceNotePath,
                            clientUuid = existing?.clientUuid ?: cuuid
                        )
                        val rowId = txDao.insertTransaction(toSave).toInt()
                        val saved = toSave.copy(id = existing?.id ?: rowId)
                        byUuid[saved.clientUuid] = saved
                        byNatural[natKey] = saved
                    }
                    if (!serverDeleted) txCount++
                }
            }

            // LWW merge + tombstone propagation + natural-key zero-duplication for piece types
            cloud.pieceTypes.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
                val db = resolveWorkerDbForChild(key) ?: return@forEach
                val ptDao = db.pieceTypeDao()
                val existingList = ptDao.getAllPieceTypesIncludingDeletedDirect()
                val byUuid = existingList.associateByTo(linkedMapOf()) { it.clientUuid }
                val byNatural = existingList.associateByTo(linkedMapOf()) { com.example.backup.CompressedJsonBackupCodec.pieceTypeNaturalKey(it) }
                list.forEach { pt ->
                    val cuuid = pt.optString("client_uuid").trim()
                    if (cuuid.isBlank()) return@forEach
                    val serverUpdatedMs = resolveServerUpdatedMs(pt, pt.optLong("created_at", System.currentTimeMillis()))
                    val serverDeleted = pt.optBoolean("is_deleted", false)
                    val candidate = PieceType(
                        id = 0,
                        name = pt.optString("name", ""),
                        unitPrice = pt.optDouble("unit_price", 0.0),
                        createdAt = pt.optLong("created_at", System.currentTimeMillis()),
                        clientUuid = cuuid,
                        updatedAt = serverUpdatedMs,
                        syncState = "SYNCED",
                        isDeleted = serverDeleted
                    )
                    val natKey = com.example.backup.CompressedJsonBackupCodec.pieceTypeNaturalKey(candidate)
                    val existing = byUuid[cuuid] ?: byNatural[natKey]
                    if (existing == null || serverUpdatedMs > existing.updatedAt || (serverUpdatedMs == existing.updatedAt && existing.syncState != "PENDING")) {
                        val toSave = candidate.copy(
                            id = existing?.id ?: 0,
                            clientUuid = existing?.clientUuid ?: cuuid
                        )
                        val rowId = ptDao.insertPieceType(toSave).toInt()
                        val saved = toSave.copy(id = existing?.id ?: rowId)
                        byUuid[saved.clientUuid] = saved
                        byNatural[natKey] = saved
                    }
                    if (!serverDeleted) ptCount++
                }
            }

            // LWW merge + tombstone propagation + natural-key zero-duplication for leaves
            cloud.leaves.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
                val db = resolveWorkerDbForChild(key) ?: return@forEach
                val lvDao = db.leaveDao()
                val existingList = lvDao.getAllLeavesIncludingDeletedDirect()
                val byUuid = existingList.associateByTo(linkedMapOf()) { it.clientUuid }
                val byNatural = existingList.associateByTo(linkedMapOf()) { com.example.backup.CompressedJsonBackupCodec.leaveNaturalKey(it) }
                list.forEach { lv ->
                    val cuuid = lv.optString("client_uuid").trim()
                    if (cuuid.isBlank()) return@forEach
                    val serverUpdatedMs = resolveServerUpdatedMs(lv, lv.optLong("created_at", System.currentTimeMillis()))
                    val serverDeleted = lv.optBoolean("is_deleted", false)
                    val candidate = LeaveRecord(
                        id = 0,
                        startDate = lv.optLong("start_date", 0L),
                        endDate = if (lv.isNull("end_date")) null else lv.optLong("end_date"),
                        reason = lv.optString("reason", "إجازة"),
                        createdAt = lv.optLong("created_at", System.currentTimeMillis()),
                        clientUuid = cuuid,
                        updatedAt = serverUpdatedMs,
                        syncState = "SYNCED",
                        isDeleted = serverDeleted
                    )
                    val natKey = com.example.backup.CompressedJsonBackupCodec.leaveNaturalKey(candidate)
                    val existing = byUuid[cuuid] ?: byNatural[natKey]
                    if (existing == null || serverUpdatedMs > existing.updatedAt || (serverUpdatedMs == existing.updatedAt && existing.syncState != "PENDING")) {
                        val toSave = candidate.copy(
                            id = existing?.id ?: 0,
                            clientUuid = existing?.clientUuid ?: cuuid
                        )
                        val rowId = lvDao.insertLeave(toSave).toInt()
                        val saved = toSave.copy(id = existing?.id ?: rowId)
                        byUuid[saved.clientUuid] = saved
                        byNatural[natKey] = saved
                    }
                    if (!serverDeleted) lvCount++
                }
            }

            // LWW merge + tombstone propagation + natural-key zero-duplication for salary histories
            cloud.salaryHistories.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
                val db = resolveWorkerDbForChild(key) ?: return@forEach
                val shDao = db.salaryHistoryDao()
                val existingList = shDao.getAllSalaryHistoriesIncludingDeletedDirect()
                val byUuid = existingList.associateByTo(linkedMapOf()) { it.clientUuid }
                val byNatural = existingList.associateByTo(linkedMapOf()) { com.example.backup.CompressedJsonBackupCodec.salaryHistoryNaturalKey(it) }
                list.forEach { sh ->
                    val cuuid = sh.optString("client_uuid").trim()
                    if (cuuid.isBlank()) return@forEach
                    val serverUpdatedMs = resolveServerUpdatedMs(sh, sh.optLong("effective_start_date", System.currentTimeMillis()))
                    val serverDeleted = sh.optBoolean("is_deleted", false)
                    val candidate = SalaryHistory(
                        id = 0,
                        monthlySalary = sh.optDouble("monthly_salary", 0.0),
                        dailyRate = sh.optDouble("daily_rate", 0.0),
                        effectiveStartDate = sh.optLong("effective_start_date", 0L),
                        note = sh.optString("note", ""),
                        clientUuid = cuuid,
                        updatedAt = serverUpdatedMs,
                        syncState = "SYNCED",
                        isDeleted = serverDeleted
                    )
                    val natKey = com.example.backup.CompressedJsonBackupCodec.salaryHistoryNaturalKey(candidate)
                    val existing = byUuid[cuuid] ?: byNatural[natKey]
                    if (existing == null || serverUpdatedMs > existing.updatedAt || (serverUpdatedMs == existing.updatedAt && existing.syncState != "PENDING")) {
                        val toSave = candidate.copy(
                            id = existing?.id ?: 0,
                            clientUuid = existing?.clientUuid ?: cuuid
                        )
                        val rowId = shDao.insertSalaryHistory(toSave).toInt()
                        val saved = toSave.copy(id = existing?.id ?: rowId)
                        byUuid[saved.clientUuid] = saved
                        byNatural[natKey] = saved
                    }
                    if (!serverDeleted) shCount++
                }
            }

            // LWW merge + tombstone propagation + natural-key zero-duplication for spending histories
            cloud.spendingHistories.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
                val db = resolveWorkerDbForChild(key) ?: return@forEach
                val sphDao = db.spendingHistoryDao()
                val existingList = sphDao.getAllSpendingHistoriesIncludingDeletedDirect()
                val byUuid = existingList.associateByTo(linkedMapOf()) { it.clientUuid }
                val byNatural = existingList.associateByTo(linkedMapOf()) { com.example.backup.CompressedJsonBackupCodec.spendingHistoryNaturalKey(it) }
                list.forEach { sp ->
                    val cuuid = sp.optString("client_uuid").trim()
                    if (cuuid.isBlank()) return@forEach
                    val serverUpdatedMs = resolveServerUpdatedMs(sp, sp.optLong("effective_start_date", System.currentTimeMillis()))
                    val serverDeleted = sp.optBoolean("is_deleted", false)
                    val candidate = SpendingHistory(
                        id = 0,
                        dailyAmount = sp.optDouble("daily_amount", 0.0),
                        effectiveStartDate = sp.optLong("effective_start_date", 0L),
                        note = sp.optString("note", ""),
                        clientUuid = cuuid,
                        updatedAt = serverUpdatedMs,
                        syncState = "SYNCED",
                        isDeleted = serverDeleted
                    )
                    val natKey = com.example.backup.CompressedJsonBackupCodec.spendingHistoryNaturalKey(candidate)
                    val existing = byUuid[cuuid] ?: byNatural[natKey]
                    if (existing == null || serverUpdatedMs > existing.updatedAt || (serverUpdatedMs == existing.updatedAt && existing.syncState != "PENDING")) {
                        val toSave = candidate.copy(
                            id = existing?.id ?: 0,
                            clientUuid = existing?.clientUuid ?: cuuid
                        )
                        val rowId = sphDao.insertSpendingHistory(toSave).toInt()
                        val saved = toSave.copy(id = existing?.id ?: rowId)
                        byUuid[saved.clientUuid] = saved
                        byNatural[natKey] = saved
                    }
                    if (!serverDeleted) sphCount++
                }
            }
        } catch (e: Exception) {
            Log.e(TAG_ROOM_DB, "Room write failed during cloud recovery: ${e.message}", e)
            return@withSystemWriteAccess CloudRecoveryOutcome.Error(
                AppErrorFormatter.withCode(
                    "تعذر حفظ البيانات المسترجعة في قاعدة البيانات المحلية: ${e.localizedMessage ?: "خطأ غير معروف"}",
                    AppErrorFormatter.exceptionCode("RECOVER-ROOM", e)
                )
            )
        }

        val finalRegistered = registeredByLower.values.toList()
        var activeResolved: String? = prefs.getString("active_user", null)?.trim()
        if (finalRegistered.isNotEmpty()) {
            val matchedExisting = activeResolved?.let { curr ->
                finalRegistered.firstOrNull { it.equals(curr, ignoreCase = true) }
            }
            activeResolved = matchedExisting ?: recoveredKeys.firstOrNull() ?: finalRegistered.first()
            val editor = prefs.edit()
                .putStringSet("registered_users", LinkedHashSet(finalRegistered))
                .putString("active_user", activeResolved)
            if (prefs.getString("legacy_db_owner", null).isNullOrBlank()) {
                editor.putString("legacy_db_owner", activeResolved)
            }
            editor.commit()
        }

        val opsCount = txCount + shCount + sphCount + lvCount + ptCount
        Log.d(
            TAG_CLOUD_RECOVERY,
            "recoverCloudWorkersIntoLocalRoom completed: workers=${recoveredKeys.size}, active=$activeResolved, tx=$txCount, sh=$shCount, sph=$sphCount, leaves=$lvCount, pieces=$ptCount, currencies=$curCount"
        )
        CloudRecoveryOutcome.Success(
            CloudRecoverySummary(
                workersCount = recoveredKeys.size,
                operationsCount = opsCount,
                transactionsCount = txCount,
                salaryHistoriesCount = shCount,
                leavesCount = lvCount,
                pieceTypesCount = ptCount,
                currenciesCount = curCount,
                recoveredWorkers = recoveredKeys.toList(),
                activeWorker = activeResolved,
                spendingHistoriesCount = sphCount
            )
        )
    }

    fun normalizeWhatsappDigits(raw: String?): String {
        val digitsOnly = raw.orEmpty().replace(Regex("[^0-9]"), "")
        val trimmedZeroes = if (digitsOnly.startsWith("00")) digitsOnly.drop(2) else digitsOnly
        return trimmedZeroes.ifBlank { DEFAULT_ADMIN_WHATSAPP }
    }

    fun buildWhatsAppPaymentUrl(
        account: LocalAccountEntity?,
        planName: String,
        billingPeriod: String,
        amount: Double,
        currency: String,
        transferReference: String,
        userNote: String,
        timestampMs: Long = wallClockProvider(),
        currencyName: String = "",
        currencySymbol: String = "",
        accountTier: String = account?.accountTier.orEmpty(),
        maxWorkers: Int = account?.maxWorkers ?: 1
    ): String {
        val waNumber = normalizeWhatsappDigits(account?.adminWhatsappNumber)
        val userName = com.example.util.InviteReferralHelper
            .cleanDisplayName(account?.displayName.orEmpty())
            .ifBlank { "مستخدم جديد" }
        val emailVal = account?.email?.trim().orEmpty()
        val phoneVal = account?.phone?.trim().orEmpty()
        val fallbackContact = account?.contactInfo?.trim().orEmpty()
        val contactParts = listOfNotNull(
            phoneVal.takeIf { it.isNotBlank() },
            emailVal.takeIf { it.isNotBlank() },
            fallbackContact.takeIf { it.isNotBlank() && it != phoneVal && it != emailVal }
        ).distinct()
        val contactDisplay = contactParts.joinToString(" | ").ifBlank { "غير متوفر" }
        val accountId = account?.localUserId?.ifBlank { "غير محدد" } ?: "غير محدد"

        val periodLabel = when (billingPeriod.uppercase()) {
            "YEARLY" -> "سنوي"
            "MONTHLY" -> "شهري"
            else -> billingPeriod
        }
        val resolvedTierLabel = if (accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            "مؤسسة (حتى ${maxWorkers.coerceAtLeast(1)} عمال)"
        } else {
            "فردي (عامل واحد)"
        }
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
        val formattedTime = sdf.format(java.util.Date(timestampMs))
        val safeCurrency = MoneyUtils.normalizePlanCurrency(currency)
        val currMeta = MoneyUtils.getCurrencyMetadata(safeCurrency, currencyName, currencySymbol)
        val formattedAmount = "${MoneyUtils.formatMoney2(amount, safeCurrency)} (${currMeta.symbol} - ${currMeta.name})"
        val refDisplay = if (transferReference.isNotBlank()) transferReference.trim() else "(سيتم إرفاقه مع صورة الإيصال)"

        val message = buildString {
            appendLine("✨ *طلب تفعيل اشتراك جديد* ✨")
            appendLine("━━━━━━━━━━━━━━━━━━━━")
            appendLine("👤 *بيانات المشترك:*")
            appendLine("• الاسم: $userName")
            appendLine("• البريد / الجوال: $contactDisplay")
            appendLine("• معرف الحساب: $accountId")
            appendLine("━━━━━━━━━━━━━━━━━━━━")
            appendLine("📦 *تفاصيل الباقة والاشتراك:*")
            appendLine("• نوع الحساب: $resolvedTierLabel")
            appendLine("• الباقة: $planName ($periodLabel)")
            appendLine("• المبلغ: $formattedAmount")
            appendLine("━━━━━━━━━━━━━━━━━━━━")
            appendLine("💳 *تفاصيل الدفع والتحويل:*")
            appendLine("• رقم الحوالة / المرجع: $refDisplay")
            if (userNote.isNotBlank()) {
                appendLine("• ملاحظة المشترك: ${userNote.trim()}")
            }
            appendLine("• تاريخ ووقت الطلب: $formattedTime")
            appendLine("━━━━━━━━━━━━━━━━━━━━")
            appendLine("📎 صورة إيصال الدفع مرفقة في هذه المحادثة.")
            append("⏳ الطلب بانتظار مراجعة الإدارة وتفعيل الاشتراك.")
        }
        return "https://wa.me/$waNumber?text=${android.net.Uri.encode(message)}"
    }

    fun buildWhatsAppSupportUrl(account: LocalAccountEntity?): String {
        val waNumber = normalizeWhatsappDigits(account?.adminWhatsappNumber)
        val userName = account?.displayName?.ifBlank { "مستخدم" } ?: "مستخدم"
        val idPart = account?.localUserId.orEmpty()
        val msg = "السلام عليكم، أحتاج مساعدة بخصوص حسابي في تطبيق حساب العامل الذكي.\nالاسم: $userName\nمعرف الحساب: $idPart"
        return "https://wa.me/$waNumber?text=${android.net.Uri.encode(msg)}"
    }

    /**
     * Builds the WhatsApp URL for requesting additional workers under a custom enterprise plan.
     * Strictly returns null if the configured admin WhatsApp number is missing or invalid
     * (never falls back silently to an unconfigured number). Does NOT modify any DB limits.
     */
    fun buildEnterpriseCustomWhatsAppUrl(
        account: LocalAccountEntity?,
        enterpriseName: String = "",
        requestedExtraWorkers: Int? = null
    ): String? {
        val rawDigits = account?.adminWhatsappNumber.orEmpty().replace(Regex("[^0-9]"), "")
        val normalized = if (rawDigits.startsWith("00")) rawDigits.drop(2) else rawDigits
        if (normalized.length < 7) return null

        val message = buildEnterpriseCustomWhatsAppMessage(
            account = account,
            enterpriseName = enterpriseName,
            requestedExtraWorkers = requestedExtraWorkers
        )
        return "https://wa.me/$normalized?text=${android.net.Uri.encode(message)}"
    }

    fun buildEnterpriseCustomWhatsAppMessage(
        account: LocalAccountEntity?,
        enterpriseName: String = "",
        requestedExtraWorkers: Int? = null
    ): String {
        val managerName = com.example.util.InviteReferralHelper
            .cleanDisplayName(account?.displayName.orEmpty())
            .trim()
        val cleanEnterprise = enterpriseName.trim()
        val accountId = account?.supabaseUserId?.trim()?.takeIf { it.isNotBlank() }
            ?: account?.localUserId?.trim()?.takeIf { it.isNotBlank() }
            ?: ""
        val currentPlan = account?.activePlanName?.trim().orEmpty()
        val currentMaxWorkers = account?.maxWorkers?.takeIf { it > 0 }

        return buildString {
            appendLine("السلام عليكم، أنا مدير مؤسسة وأرغب في زيادة عدد العمال المسموح بهم في اشتراكي الحالي. أرجو التواصل معي لتحديد العدد الإضافي والتكلفة وطريقة التفعيل.")
            appendLine()
            if (cleanEnterprise.isNotBlank()) {
                appendLine("• اسم المؤسسة: $cleanEnterprise")
            }
            if (managerName.isNotBlank()) {
                appendLine("• اسم مدير المؤسسة: $managerName")
            }
            if (accountId.isNotBlank()) {
                appendLine("• رقم الحساب / معرف المؤسسة: $accountId")
            }
            if (currentPlan.isNotBlank()) {
                appendLine("• الباقة الحالية: $currentPlan")
            }
            if (currentMaxWorkers != null) {
                appendLine("• عدد العمال الحالي المسموح به: $currentMaxWorkers")
            }
            if (requestedExtraWorkers != null && requestedExtraWorkers > 0) {
                appendLine("• عدد العمال الإضافيين المطلوب: $requestedExtraWorkers")
            }
        }.trim()
    }

    suspend fun submitManualPaymentRequest(
        context: Context,
        plan: CachedPlanEntity,
        transferReference: String,
        userNote: String
    ): ManualPaymentSubmission {
        val account = ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        val nowMs = currentVerifiedUtcMs(context, account)
        val clientUuid = UUID.randomUUID().toString()
        val cleanRef = transferReference.trim()
        val cleanNote = userNote.trim()
        val finalAmount = MoneyUtils.computeDiscountedPrice(plan.price, plan.discountPercent)
        val safeCurrency = MoneyUtils.normalizePlanCurrency(plan.currency)
        val currMeta = MoneyUtils.getCurrencyMetadata(safeCurrency, plan.currencyName, plan.currencySymbol)

        // 1. Always save locally first as PENDING_REVIEW (never active client-side!)
        val localPayment = CachedPaymentEntity(
            id = "local_$clientUuid",
            clientUuid = clientUuid,
            planName = plan.name,
            billingPeriod = plan.billingPeriod,
            amount = finalAmount,
            currency = safeCurrency,
            currencyName = currMeta.name,
            currencySymbol = currMeta.symbol,
            status = PaymentStatus.PENDING_REVIEW,
            provider = "MANUAL_TRANSFER",
            transferReference = cleanRef,
            userNote = cleanNote,
            paidAt = null,
            createdAt = nowMs,
            failureReason = "",
            isSyncedToServer = false
        )
        dao.upsertPayment(localPayment)

        // 2. Always enqueue into sync_queue with client_uuid + eventId = clientUuid for idempotency
        val payloadJson = JSONObject()
            .put("client_uuid", clientUuid)
            .put("plan_id", plan.id)
            .put("plan_code", plan.code)
            .put("plan_name", plan.name)
            .put("billing_period", plan.billingPeriod)
            .put("amount", finalAmount)
            .put("currency", safeCurrency)
            .put("currency_name", currMeta.name)
            .put("currency_symbol", currMeta.symbol)
            .put("transfer_reference", cleanRef)
            .put("user_note", cleanNote)
            .toString()

        enqueueInternal(
            dao = dao,
            entityType = "PAYMENT_REQUEST",
            operation = "UPSERT",
            localKey = clientUuid,
            payload = payloadJson,
            eventId = clientUuid
        )

        var queuedOffline = true
        if (transport.isConfigured()) {
            val sessionRes = transport.ensureSession(context)
            if (sessionRes is TransportCallResult.Success) {
                val rpcRes = transport.submitManualPaymentRequest(
                    context = context,
                    session = sessionRes.data,
                    clientUuid = clientUuid,
                    planId = plan.id,
                    planCode = plan.code,
                    billingPeriod = plan.billingPeriod,
                    transferReference = cleanRef,
                    userNote = cleanNote
                )
                if (rpcRes is TransportCallResult.Success) {
                    queuedOffline = false
                    dao.markSynced(listOf(clientUuid), wallClockProvider())
                    val rpcCurr = MoneyUtils.normalizePlanCurrency(rpcRes.data.currency, safeCurrency)
                    val rpcMeta = MoneyUtils.getCurrencyMetadata(
                        rpcCurr,
                        rpcRes.data.currencyName.ifBlank { currMeta.name },
                        rpcRes.data.currencySymbol.ifBlank { currMeta.symbol }
                    )
                    dao.upsertPayment(
                        localPayment.copy(
                            id = rpcRes.data.paymentId.ifBlank { localPayment.id },
                            amount = if (rpcRes.data.amount > 0.0) rpcRes.data.amount else localPayment.amount,
                            currency = rpcCurr,
                            currencyName = rpcMeta.name,
                            currencySymbol = rpcMeta.symbol,
                            isSyncedToServer = true
                        )
                    )
                    refreshStatusFromServer(context)
                }
            }
        }
        if (queuedOffline) {
            SyncScheduler.scheduleOneTimeSync(context)
        }

        val latestAcc = dao.getAccountDirect() ?: account
        val waUrl = buildWhatsAppPaymentUrl(
            account = latestAcc,
            planName = plan.name,
            billingPeriod = plan.billingPeriod,
            amount = finalAmount,
            currency = plan.currency,
            transferReference = cleanRef,
            userNote = cleanNote,
            timestampMs = nowMs,
            currencyName = currMeta.name,
            currencySymbol = currMeta.symbol,
            accountTier = plan.accountTier,
            maxWorkers = plan.maxWorkers
        )
        return ManualPaymentSubmission(
            payment = localPayment,
            whatsAppUrl = waUrl,
            queuedOffline = queuedOffline
        )
    }

    suspend fun initiateCheckoutPayment(
        context: Context,
        planId: String,
        provider: String = "STRIPE"
    ): TransportCallResult<CheckoutInitResult> {
        ensureInitializedOffline(context)
        if (!transport.isConfigured()) return TransportCallResult.NotConfigured
        val sessionRes = transport.ensureSession(context)
        val session = when (sessionRes) {
            is TransportCallResult.Success -> sessionRes.data
            is TransportCallResult.HttpError -> {
                if (SupabaseClient.isAnonymousSignInDisabledError(sessionRes.code, sessionRes.message)) {
                    return TransportCallResult.HttpError(
                        401,
                        "يرجى تسجيل الدخول بحسابك السحابي أولاً لإتمام الدفع.",
                        isRetryable = false
                    )
                }
                return sessionRes
            }
            is TransportCallResult.NetworkError -> return sessionRes
            TransportCallResult.NotConfigured -> return TransportCallResult.NotConfigured
        }
        val res = transport.createCheckoutPayment(context, session, planId, provider)
        if (res is TransportCallResult.Success) {
            // Note: Checkout creates PENDING payment ONLY. We NEVER mark account ACTIVE client-side!
            refreshStatusFromServer(context)
        }
        return res
    }

    private suspend fun applyPublicPlansAndConfig(
        context: Context,
        dao: SyncDao,
        current: LocalAccountEntity,
        server: ServerAccountStatus
    ): LocalAccountEntity {
        val nowWall = wallClockProvider()
        val elapsedNow = elapsedRealtimeProvider()
        val updated = current.copy(
            supportContact = server.supportContact.ifBlank { current.supportContact },
            adminWhatsappNumber = normalizeWhatsappDigits(
                server.adminWhatsappNumber.ifBlank { current.adminWhatsappNumber }
            ),
            transferInstructions = server.transferInstructions.ifBlank {
                current.transferInstructions.ifBlank { DEFAULT_TRANSFER_INSTRUCTIONS }
            },
            serverTimeOffsetMs = server.serverNow - nowWall,
            lastServerVerifiedAt = server.serverNow,
            lastElapsedRealtimeMs = elapsedNow
        )
        upsertSealedAccount(context, dao, updated)

        if (server.plans.isNotEmpty()) {
            dao.clearPlans()
            dao.upsertPlans(
                server.plans.map {
                    val curr = MoneyUtils.normalizePlanCurrency(it.currency)
                    val meta = MoneyUtils.getCurrencyMetadata(curr, it.currencyName, it.currencySymbol)
                    CachedPlanEntity(
                        id = it.id,
                        code = it.code,
                        name = it.name,
                        description = it.description,
                        billingPeriod = it.billingPeriod,
                        price = MoneyUtils.roundMoney2(it.price),
                        currency = curr,
                        currencyName = meta.name,
                        currencySymbol = meta.symbol,
                        durationDays = it.durationDays,
                        discountPercent = it.discountPercent,
                        accountTier = it.accountTier.ifBlank { AccountTier.INDIVIDUAL }.uppercase(),
                        maxWorkers = it.maxWorkers.coerceAtLeast(1),
                        operationsLimit = it.operationsLimit,
                        features = it.features
                    )
                }
            )
        }
        return updated
    }

    private suspend fun applyServerStatus(
        context: Context,
        dao: SyncDao,
        current: LocalAccountEntity,
        server: ServerAccountStatus,
        session: SupabaseSession
    ): LocalAccountEntity {
        val nowWall = wallClockProvider()
        val elapsedNow = elapsedRealtimeProvider()
        val offset = server.serverNow - nowWall

        val sessionRealEmail = session.email.trim().lowercase()
            .takeIf { it.isNotBlank() && !SupabaseClient.isSyntheticPhoneEmail(it) }
            .orEmpty()
        val cleanServerName = com.example.util.InviteReferralHelper.cleanDisplayName(server.displayName)
        val updated = current.copy(
            localUserId = server.localUserId.ifBlank { current.localUserId },
            supabaseUserId = session.userId,
            displayName = cleanServerName.ifBlank { com.example.util.InviteReferralHelper.cleanDisplayName(current.displayName) },
            phone = if (server.phoneVerified) server.phone else server.phone.ifBlank { "" },
            phoneVerified = server.phoneVerified,
            phoneVerifiedAt = if (server.phoneVerified) server.phoneVerifiedAt else null,
            email = server.email.ifBlank { current.email }.ifBlank { sessionRealEmail },
            accountStatus = server.accountStatus,
            trialStartedAt = if (server.trialStartedAt > 0L) server.trialStartedAt else current.trialStartedAt,
            trialEndsAt = if (server.trialEndsAt > 0L) server.trialEndsAt else current.trialEndsAt,
            accessUntil = if (server.accessUntil > 0L) server.accessUntil else current.accessUntil,
            trialOperationsLimit = server.trialOperationsLimit,
            trialOperationsUsed = maxOf(current.trialOperationsUsed, server.trialOperationsUsed),
            graceDays = server.graceDays,
            graceUntil = server.graceUntil,
            adminNote = server.adminNote,
            supportContact = server.supportContact,
            adminWhatsappNumber = normalizeWhatsappDigits(server.adminWhatsappNumber),
            transferInstructions = server.transferInstructions.ifBlank { DEFAULT_TRANSFER_INSTRUCTIONS },
            activePlanName = server.activePlanName,
            accountTier = server.accountTier.ifBlank { AccountTier.INDIVIDUAL }.uppercase(),
            maxWorkers = server.maxWorkers.coerceAtLeast(1),
            canWrite = server.canWrite,
            serverTimeOffsetMs = offset,
            isAuthenticatedUser = current.isAuthenticatedUser || !session.isAnonymous,
            isAdmin = if (session.isAnonymous) {
                false
            } else {
                // V-048: Always trust server-verified admin status (never keep a stale local flag if revoked).
                server.isAdmin
            },
            lastSyncAt = server.serverNow,
            lastServerVerifiedAt = server.serverNow,
            lastElapsedRealtimeMs = elapsedNow,
            accountLinked = true
        )
        upsertSealedAccount(context, dao, updated)

        val canonicalOwnerUid = server.ownerAuthUserId.trim().ifBlank { session.userId }
        val resolvedLinkedUids = if (server.linkedAuthUserIds.isNotEmpty()) {
            (server.linkedAuthUserIds + listOf(session.userId, canonicalOwnerUid))
        } else {
            (getKnownLinkedAuthUserIds(context) + listOf(session.userId, canonicalOwnerUid))
        }.map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()

        val identityPrefs = context.applicationContext.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit()
            .putString(KEY_CLOUD_OWNER_USER_ID, session.userId)
            .putString(KEY_CLOUD_BACKUP_OWNER_UID, canonicalOwnerUid)
            .putStringSet(KEY_KNOWN_PROFILE_AUTH_UIDS, LinkedHashSet(resolvedLinkedUids))
        if (server.profileId.isNotBlank()) {
            identityPrefs.putString(KEY_CANONICAL_PROFILE_ID, server.profileId.trim())
        }
        if (updated.email.isNotBlank()) {
            identityPrefs.putString(KEY_CLOUD_OWNER_EMAIL, updated.email.trim().lowercase())
        }
        identityPrefs.apply()

        com.example.backup.CloudBackupManager.syncFromServerStatus(
            context = context,
            serverLastBackupAtMs = server.lastBackupAtMs,
            serverStatus = server.lastBackupStatus,
            serverError = server.lastBackupError,
            ownerUserId = canonicalOwnerUid
        )
        if (updated.localUserId.isNotBlank()) {
            DeviceIdentityProvider.persistLocalUserId(context, updated.localUserId)
        }
        // Dispatch template_key + template_vars notifications for real server events (deduplicated).
        if (!session.isAnonymous && session.userId.isNotBlank()) {
            val deviceMeta = DeviceIdentityProvider.getDeviceMetadata(context)
            val deviceName = deviceMeta.deviceModel.ifBlank { android.os.Build.MODEL.orEmpty() }
            if (current.supabaseUserId != session.userId) {
                com.example.util.AppNotificationHelper.notifyNewDeviceLogin(
                    context = context,
                    eventKey = "NEW_DEVICE_LOGIN:${session.userId}:${updated.deviceId}",
                    deviceName = deviceName
                )
                com.example.util.AppNotificationHelper.notifyDeviceLinked(
                    context = context,
                    eventKey = "DEVICE_LINKED:${session.userId}:${updated.deviceId}",
                    deviceName = deviceName
                )
            }
            val cleanAdminNote = server.adminNote.trim()
            if (cleanAdminNote.isNotBlank() && cleanAdminNote != current.adminNote.trim()) {
                val noteHash = cleanAdminNote.hashCode().toUInt().toString(16)
                com.example.util.AppNotificationHelper.notifyAdminBroadcast(
                    context = context,
                    eventKey = "ADMIN_NOTIFICATION:${session.userId}:$noteHash",
                    messageBody = cleanAdminNote
                )
            }
        }

        if (isCloudIdentityConfirmedForClosures(updated)) {
            try {
                promoteGuestClosuresAfterCloudLink(context, updated)
            } catch (e: Exception) {
                Log.w(TAG, "promoteGuestClosuresAfterCloudLink failed: ${e.message}")
            }
        }

        if (server.canWrite) {
            dao.requeueDeferredAccessItems()
        }

        if (server.plans.isNotEmpty()) {
            dao.clearPlans()
            dao.upsertPlans(
                server.plans.map {
                    val curr = MoneyUtils.normalizePlanCurrency(it.currency)
                    val meta = MoneyUtils.getCurrencyMetadata(curr, it.currencyName, it.currencySymbol)
                    CachedPlanEntity(
                        id = it.id,
                        code = it.code,
                        name = it.name,
                        description = it.description,
                        billingPeriod = it.billingPeriod,
                        price = MoneyUtils.roundMoney2(it.price),
                        currency = curr,
                        currencyName = meta.name,
                        currencySymbol = meta.symbol,
                        durationDays = it.durationDays,
                        discountPercent = it.discountPercent,
                        accountTier = it.accountTier.ifBlank { AccountTier.INDIVIDUAL }.uppercase(),
                        maxWorkers = it.maxWorkers.coerceAtLeast(1),
                        operationsLimit = it.operationsLimit,
                        features = it.features
                    )
                }
            )
        }
        if (server.recentPayments.isNotEmpty()) {
            val serverClientUuids = server.recentPayments
                .mapNotNull { it.clientUuid.takeIf(String::isNotBlank) }
                .distinct()
            if (serverClientUuids.isNotEmpty()) {
                dao.deleteUnsyncedByClientUuids(serverClientUuids)
            }
            // Merge without deleting historical synced payments so offline payment history stays intact
            dao.upsertPayments(
                server.recentPayments.map {
                    val curr = MoneyUtils.normalizePlanCurrency(it.currency)
                    val meta = MoneyUtils.getCurrencyMetadata(curr, it.currencyName, it.currencySymbol)
                    CachedPaymentEntity(
                        id = it.id,
                        clientUuid = it.clientUuid,
                        planName = it.planName,
                        billingPeriod = it.billingPeriod,
                        amount = MoneyUtils.roundMoney2(it.amount),
                        currency = curr,
                        currencyName = meta.name,
                        currencySymbol = meta.symbol,
                        status = it.status,
                        provider = it.provider,
                        transferReference = it.transferReference,
                        userNote = it.userNote,
                        paidAt = it.paidAt,
                        createdAt = it.createdAt,
                        failureReason = it.failureReason,
                        isSyncedToServer = true
                    )
                }
            )
        }
        return updated
    }

    internal fun friendlyAuthError(raw: String, httpCode: Int = 0): String {
        val trimmed = raw.trim()
        val parsed = if (trimmed.startsWith("{")) {
            try {
                val obj = JSONObject(trimmed)
                val code = obj.optString("error_code", obj.optString("code", "")).trim()
                val msg = listOf(
                    obj.optString("msg", ""),
                    obj.optString("error_description", ""),
                    obj.optString("message", ""),
                    obj.optString("error", "")
                ).firstOrNull { it.isNotBlank() }.orEmpty().trim()
                listOf(code, msg).filter { it.isNotBlank() }.joinToString(": ")
            } catch (_: Exception) {
                trimmed.replace("{", "").replace("}", "")
            }
        } else {
            trimmed
        }
        val combined = parsed.ifBlank { trimmed.replace("{", "").replace("}", "") }
        val extracted = AppErrorFormatter.extractServerCode(raw)
        val rateLimitWait = extractRateLimitWaitSeconds(httpCode, combined)
        val (message, errCode) = when {
            rateLimitWait != null ->
                "تم تجاوز عدد المحاولات المسموح بها. انتظر $rateLimitWait ثانية ثم أعد المحاولة." to "AUTH-RATE-LIMIT"
            combined.contains("EMAIL_CONFIRMATION_REQUIRED", ignoreCase = true) ->
                "تم إنشاء الحساب بنجاح، يرجى تأكيد البريد الإلكتروني من رسالة التفعيل ثم تسجيل الدخول." to "AUTH-EMAIL-CONFIRM-REQ"
            combined.contains("email_not_confirmed", ignoreCase = true) ||
                combined.contains("Email not confirmed", ignoreCase = true) ->
                "لم يتم تأكيد البريد الإلكتروني لهذا الحساب بعد. يرجى تأكيد البريد ثم إعادة المحاولة." to "AUTH-EMAIL-NOT-CONFIRMED"
            combined.contains("otp_expired", ignoreCase = true) ||
                combined.contains("Token has expired", ignoreCase = true) ||
                combined.contains("INVALID_OTP_FORMAT", ignoreCase = true) ->
                "رمز التحقق غير صحيح أو انتهت صلاحيته، يرجى إعادة المحاولة أو طلب رمز جديد." to "AUTH-OTP-INVALID"
            combined.contains("Missing phone or otp payload", ignoreCase = true) ||
                combined.contains("sms_send_failed", ignoreCase = true) ||
                combined.contains("sending confirmation sms", ignoreCase = true) ||
                combined.contains("Smart-SMS-Gateway", ignoreCase = true) ->
                "تعذر إرسال رمز التحقق حالياً، يرجى التأكد من الرقم والمحاولة بعد قليل." to "AUTH-SMS-GATEWAY"
            combined.contains("phone_provider_disabled", ignoreCase = true) ||
                combined.contains("Phone logins are disabled", ignoreCase = true) ||
                combined.contains("Phone signups are disabled", ignoreCase = true) ->
                "التحقق عبر رسائل SMS غير مفعل حالياً." to "AUTH-PHONE-PROVIDER-DISABLED"
            combined.contains("user_not_found", ignoreCase = true) ||
                combined.contains("User not found", ignoreCase = true) ->
                "لم يتم العثور على حساب مسجل بهذا الرقم أو البريد الإلكتروني." to "AUTH-USER-NOT-FOUND"
            combined.contains("PHONE_ALREADY_USED", ignoreCase = true) ->
                "رقم الهاتف هذا مستخدم وموثق في حساب آخر. يرجى استخدام رقم يمني آخر أو تسجيل الدخول بالحساب المرتبط به." to "AUTH-PHONE-ALREADY-USED"
            combined.contains("INVALID_YEMEN_PHONE", ignoreCase = true) ->
                "يُقبل فقط رقم هاتف يمني صحيح بمفتاح الدولة +967 (9 أرقام تبدأ بـ 70/71/73/77/78)." to "AUTH-YEMEN-PHONE-ONLY"
            combined.contains("phone_exists", ignoreCase = true) ->
                "رقم الهاتف هذا مسجل مسبقاً في حساب آخر. يرجى استخدام رقم يمني آخر أو تسجيل الدخول بالحساب المرتبط به." to "AUTH-PHONE-EXISTS"
            combined.contains("Invalid or expired link challenge", ignoreCase = true) ||
                combined.contains("Confirmed phone does not match challenge", ignoreCase = true) ->
                "انتهت صلاحية جلسة الربط أو لم يطابق الرقم؛ يرجى إعادة إرسال رمز التحقق." to "AUTH-LINK-CHALLENGE-EXPIRED"
            combined.contains("invalid_credentials", ignoreCase = true) ||
                combined.contains("Invalid login", ignoreCase = true) ||
                combined.contains("invalid_grant", ignoreCase = true) ->
                "البريد الإلكتروني/الهاتف أو كلمة المرور غير صحيحة." to "AUTH-INVALID-CREDENTIALS"
            combined.contains("already registered", ignoreCase = true) ||
                combined.contains("user_already_exists", ignoreCase = true) ->
                "هذا الحساب مسجل مسبقاً، يرجى التبديل إلى (لدي حساب مسبق) لتسجيل الدخول." to "AUTH-USER-EXISTS"
            combined.contains("Password should be", ignoreCase = true) ||
                combined.contains("weak_password", ignoreCase = true) ->
                "كلمة المرور يجب أن تكون 6 أحرف على الأقل." to "AUTH-WEAK-PASSWORD"
            combined.contains("user_banned", ignoreCase = true) ||
                combined.contains("banned", ignoreCase = true) ->
                "تم حظر هذا الحساب." to "AUTH-USER-BANNED"
            combined.contains("INVALID_PHONE_FORMAT", ignoreCase = true) ->
                "يرجى إدخال رقم جوال صحيح (9 أرقام يمني بعد +967)." to "AUTH-PHONE-INVALID"
            combined.contains("INVALID_EMAIL_FORMAT", ignoreCase = true) ||
                combined.contains("email_address_invalid", ignoreCase = true) ->
                "صيغة البريد الإلكتروني أو رقم الهاتف غير صالحة." to "AUTH-EMAIL-INVALID"
            combined.contains("validation_failed", ignoreCase = true) ->
                "تحقق من صحة البريد الإلكتروني أو رقم الهاتف وكلمة المرور." to "AUTH-VAL-FAILED"
            combined.contains("signup_disabled", ignoreCase = true) ->
                "التسجيل الجديد مغلق حالياً." to "AUTH-SIGNUP-DISABLED"
            combined.contains("42703", ignoreCase = true) ||
                combined.contains("42501", ignoreCase = true) ||
                combined.contains("PGRST", ignoreCase = true) ||
                combined.contains("does not exist", ignoreCase = true) ||
                combined.contains("permission denied", ignoreCase = true) ||
                combined.contains("row-level security", ignoreCase = true) -> {
                Log.w(TAG_AUTH, "Suppressed internal DB/schema error from user UI: ${combined.take(240)}")
                "تعذر إتمام العملية حالياً بسبب خطأ مؤقت في الخادم، يرجى المحاولة لاحقاً." to (extracted?.let { "AUTH-SRV" } ?: "AUTH-SRV")
            }
            combined.isBlank() ->
                "تعذر إتمام طلب المصادقة، يرجى المحاولة مجدداً." to "AUTH-EMPTY-ERR"
            else -> {
                Log.w(TAG_AUTH, "Mapped raw auth error to unified Arabic message: ${combined.take(240)}")
                "تعذر إتمام العملية حالياً، يرجى المحاولة مرة أخرى لاحقاً." to "AUTH-ERR"
            }
        }
        return AppErrorFormatter.withCode(message, errCode)
    }

    internal fun friendlySyncError(stage: String, httpCode: Int, rawMessage: String): String {
        val trimmed = rawMessage.trim()
        val parsedDetail = if (trimmed.startsWith("{")) {
            try {
                val obj = JSONObject(trimmed)
                val code = listOf("code", "error_code").firstNotNullOfOrNull {
                    obj.optString(it, "").trim().takeIf { s -> s.isNotBlank() }
                }.orEmpty()
                val msg = listOf("message", "msg", "error_description", "error", "details", "hint")
                    .firstNotNullOfOrNull {
                        obj.optString(it, "").trim().takeIf { s -> s.isNotBlank() && !s.equals("null", ignoreCase = true) }
                    }.orEmpty()
                listOf(code, msg).filter { it.isNotBlank() }.joinToString(": ")
            } catch (_: Exception) {
                trimmed.replace("{", "").replace("}", "")
            }
        } else {
            trimmed
        }
        val combined = parsedDetail.ifBlank { trimmed }.trim()
        val lower = combined.lowercase(Locale.US)
        val missingFn = Regex("""public\.([a-zA-Z0-9_]+)""").find(combined)?.groupValues?.getOrNull(1)
        return when {
            lower.contains("plans_parse_error") ->
                "فشل $stage بسبب تنسيق بيانات غير صالح من الخادم."
            lower.contains("pgrst202") || lower.contains("could not find the function") -> {
                if (!missingFn.isNullOrBlank()) {
                    "فشل $stage (HTTP $httpCode): الدالة السحابية ($missingFn) غير موجودة على Supabase. يرجى تنفيذ ملف الترقية (Migration) أولاً."
                } else {
                    "فشل $stage (HTTP $httpCode): إحدى الدوال المطلوبة غير موجودة في قاعدة البيانات السحابية. يرجى تنفيذ ملف الترقية أولاً."
                }
            }
            lower.contains("pgrst204") || lower.contains("42703") || lower.contains("column") && lower.contains("does not exist") ->
                "فشل $stage (HTTP $httpCode): عدم تطابق في أعمدة قاعدة البيانات السحابية ($combined)."
            lower.contains("42p01") || lower.contains("relation") && lower.contains("does not exist") ->
                "فشل $stage (HTTP $httpCode): جدول مطلوب غير موجود في قاعدة البيانات السحابية."
            lower.contains("42883") ->
                "فشل $stage (HTTP $httpCode): عدم تطابق في معاملات دالة قاعدة البيانات."
            lower.contains("42501") || lower.contains("permission denied") || lower.contains("row-level security") ->
                "فشل $stage (HTTP $httpCode): صلاحية الوصول مرفوضة بسبب سياسات الحماية (RLS) أو صلاحيات المستخدم."
            lower.contains("22p02") || lower.contains("invalid input syntax for type uuid") ->
                "فشل $stage (HTTP $httpCode): تنسيق معرّف الحساب أو العملية (UUID) غير صالح."
            lower.contains("23505") || lower.contains("duplicate key") ->
                "فشل $stage (HTTP $httpCode): تعارض في معرّف الحساب المكرر على الخادم."
            lower.contains("profile not bootstrapped") ->
                "فشل $stage (HTTP $httpCode): ملف الحساب غير منشأ في جدول profiles بعد."
            httpCode == 401 || lower.contains("reauth_required") || lower.contains("jwt") || lower.contains("authentication required") ->
                "فشل $stage (HTTP $httpCode): انتهت جلسة تسجيل الدخول أو غير صالحة. يرجى إعادة تسجيل الدخول."
            httpCode == 403 ->
                "فشل $stage (HTTP 403): الحساب غير مصرح له بهذه العملية أو موقوف مؤقتاً."
            httpCode == 429 ->
                "فشل $stage (HTTP 429): تم تجاوز الحد المسموح من الطلبات مؤقتاً، يرجى الانتظار قليلاً."
            httpCode >= 500 ->
                "فشل $stage (HTTP $httpCode): خطأ داخلي في الخادم السحابي${if (combined.isNotBlank()) " (${combined.take(160)})" else ""}."
            combined.isNotBlank() ->
                "فشل $stage (HTTP $httpCode): ${combined.take(180)}"
            else ->
                "فشل $stage (HTTP $httpCode)."
        }
    }

    suspend fun updateProfileIdentity(context: Context, displayName: String, contactInfo: String) {
        val current = ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        val emailVal = if (contactInfo.contains("@")) contactInfo.trim().lowercase() else current.email
        // لا يُسمح بتغيير رقم الهاتف عبر تحديث الملف الشخصي العام — التغيير فقط عبر توثيق OTP!
        upsertSealedAccount(
            context,
            dao,
            current.copy(
                displayName = displayName.trim(),
                contactInfo = emailVal.ifBlank { current.phone.ifBlank { current.contactInfo } },
                email = emailVal
            )
        )
        enqueueInternal(
            dao = dao,
            entityType = "PROFILE",
            operation = "UPSERT",
            localKey = current.localUserId,
            payload = JSONObject()
                .put("display_name", displayName.trim())
                .put("email", emailVal)
                .toString()
        )
        SyncScheduler.scheduleOneTimeSync(context)
        val changedParts = buildList {
            if (displayName.trim().isNotBlank() && displayName.trim() != current.displayName.trim()) add("الاسم")
            if (emailVal.isNotBlank() && emailVal != current.email) add("البريد الإلكتروني")
        }
        if (changedParts.isNotEmpty()) {
            com.example.util.AppNotificationHelper.notifyAccountUpdated(
                context = context,
                eventKey = "ACCOUNT_UPDATED:${current.localUserId}:${wallClockProvider() / 60_000L}:${changedParts.joinToString("-")}",
                changeSummary = "تحديث ${changedParts.joinToString(" و ")}"
            )
        }
    }

    suspend fun recordLocalOperationUsage(context: Context, operationUniqueKey: String? = null) {
        val account = ensureInitializedOffline(context)
        if (account.accountStatus != AccountStatus.TRIAL) return
        val key = operationUniqueKey?.trim().orEmpty()
        if (key.isNotBlank()) {
            val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            val counted = prefs.getStringSet("sync_counted_op_keys", emptySet()).orEmpty().toMutableSet()
            if (counted.contains(key)) {
                return // Idempotent: never double-count edits, retries, or migrations of the same operation
            }
            counted.add(key)
            prefs.edit().putStringSet("sync_counted_op_keys", counted).apply()
        }
        val dao = db(context).syncDao()
        val newUsed = account.trialOperationsUsed + 1
        val limitExceeded = account.trialOperationsLimit > 0 && newUsed >= account.trialOperationsLimit
        val nextStatus = if (limitExceeded) {
            val now = currentVerifiedUtcMs(context, account)
            val graceEnd = account.graceUntil
            if (graceEnd != null && now <= graceEnd) AccountStatus.GRACE_PERIOD else AccountStatus.EXPIRED
        } else {
            account.accountStatus
        }
        upsertSealedAccount(
            context,
            dao,
            account.copy(
                trialOperationsUsed = newUsed,
                accountStatus = nextStatus,
                canWrite = nextStatus == AccountStatus.TRIAL || nextStatus == AccountStatus.GRACE_PERIOD
            )
        )
    }

    suspend fun getPendingSyncCountDirect(context: Context): Int {
        return try {
            db(context).syncDao().getPendingCountDirect()
        } catch (_: Exception) {
            0
        }
    }

    suspend fun enqueueCompanySettings(context: Context, settings: CompanySettings) {
        enqueue(context, "COMPANY_SETTINGS", "company", "UPSERT", settings.toSyncPayloadJson().toString())
    }

    suspend fun enqueueWorkerSettings(context: Context, user: String?, value: SalarySettings) {
        enqueue(context, "WORKER", user, "UPSERT", workerPayload(user, value))
    }

    suspend fun enqueueTransaction(
        context: Context,
        user: String?,
        value: Transaction,
        operation: String = "UPSERT",
        countUsage: Boolean = true
    ) {
        enqueue(context, "TRANSACTION", user, operation, txPayload(user, value, isDeleted = operation == "DELETE"))
        if (operation == "UPSERT" && countUsage) {
            recordLocalOperationUsage(context, operationUniqueKey = "tx:${value.clientUuid}")
        }
    }

    suspend fun enqueueLeave(context: Context, user: String?, value: LeaveRecord, operation: String = "UPSERT") {
        enqueue(context, "LEAVE", user, operation, leavePayload(user, value, isDeleted = operation == "DELETE"))
    }

    suspend fun enqueuePieceType(context: Context, user: String?, value: PieceType, operation: String = "UPSERT") {
        enqueue(context, "PIECE_TYPE", user, operation, pieceTypePayload(user, value, isDeleted = operation == "DELETE"))
    }

    suspend fun enqueueSalaryHistory(context: Context, user: String?, value: SalaryHistory, operation: String = "UPSERT") {
        enqueue(context, "SALARY_HISTORY", user, operation, salaryHistoryPayload(user, value, isDeleted = operation == "DELETE"))
    }

    suspend fun enqueueSpendingHistory(context: Context, user: String?, value: SpendingHistory, operation: String = "UPSERT") {
        enqueue(context, "SPENDING_HISTORY", user, operation, spendingHistoryPayload(user, value, isDeleted = operation == "DELETE"))
    }

    fun isCloudIdentityConfirmedForClosures(account: LocalAccountEntity?): Boolean {
        return account != null &&
            account.isAuthenticatedUser &&
            account.accountLinked &&
            !account.supabaseUserId.isNullOrBlank() &&
            SupabaseClient.isValidUuid(account.localUserId)
    }

    fun localGuestClosureScope(context: Context): String {
        return "${AccountClosureGuard.LOCAL_GUEST_SCOPE_PREFIX}${DeviceIdentityProvider.getOrCreateDeviceId(context)}"
    }

    private fun workerBarrierKeyForItem(item: SyncQueueItemEntity): String? {
        return when (item.entityType) {
            "WORKER",
            "TRANSACTION",
            "SALARY_HISTORY",
            "SPENDING_HISTORY",
            "LEAVE",
            "PIECE_TYPE",
            "ACCOUNT_CLOSURE" -> {
                val payloadKey = try {
                    JSONObject(item.payloadJson).optString("local_worker_key", "").trim()
                } catch (_: Exception) {
                    ""
                }
                val raw = payloadKey.ifBlank { item.localEntityKey.trim() }
                raw.lowercase().ifBlank { "default" }
            }
            else -> null
        }
    }

    private suspend fun markLocalClosureAndSettlementSynced(
        context: Context,
        workerKey: String,
        localCloseUuid: String,
        canonicalCloseUuid: String
    ) = withContext(Dispatchers.IO) {
        try {
            val workerDb = AppDatabase.getDatabaseForUser(context, workerKey.takeUnless { it == "default" })
            val sqlDb = workerDb.openHelper.writableDatabase
            workerDb.runInTransaction {
                if (canonicalCloseUuid != localCloseUuid) {
                    sqlDb.execSQL(
                        "UPDATE account_closures SET clientUuid = ?, settlementTxUuid = ?, syncState = 'SYNCED' WHERE clientUuid = ?",
                        arrayOf(canonicalCloseUuid, canonicalCloseUuid, localCloseUuid)
                    )
                    sqlDb.execSQL(
                        "UPDATE transactions SET clientUuid = ?, lockedClosureUuid = ?, syncState = 'SYNCED' WHERE clientUuid = ? OR lockedClosureUuid = ?",
                        arrayOf(canonicalCloseUuid, canonicalCloseUuid, localCloseUuid, localCloseUuid)
                    )
                } else {
                    sqlDb.execSQL(
                        "UPDATE account_closures SET syncState = 'SYNCED' WHERE clientUuid = ?",
                        arrayOf(canonicalCloseUuid)
                    )
                    sqlDb.execSQL(
                        "UPDATE transactions SET syncState = 'SYNCED', lockedClosureUuid = ? WHERE clientUuid = ? AND type = 'SETTLEMENT'",
                        arrayOf(canonicalCloseUuid, canonicalCloseUuid)
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "markLocalClosureAndSettlementSynced failed for $workerKey: ${e.message}")
        }
    }

    /**
     * Promotes strictly local guest period closures (never sent to Supabase yet) once the account
     * is authenticated, linked, and has a server-confirmed `localUserId`.
     * Atomically re-keys `account_closures` and its matching `SETTLEMENT` row inside a Room transaction
     * without changing Room schemas.
     */
    suspend fun promoteGuestClosuresAfterCloudLink(context: Context, account: LocalAccountEntity): Int = withContext(Dispatchers.IO) {
        if (!isCloudIdentityConfirmedForClosures(account)) return@withContext 0
        val prefs = context.applicationContext.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val candidateKeys = LinkedHashSet<String>().apply {
            add("default")
            prefs.getStringSet("registered_users", emptySet()).orEmpty().forEach { k ->
                val clean = k.trim()
                if (clean.isNotBlank()) add(clean)
            }
        }
        val syncDao = db(context).syncDao()
        var promotedCount = 0
        for (rawKey in candidateKeys) {
            val workerArg = rawKey.takeUnless { it == "default" }
            val dbName = AppDatabase.getDatabaseNameForUser(workerArg)
            if (!context.getDatabasePath(dbName).exists()) continue
            val workerDb = AppDatabase.getDatabaseForUser(context, workerArg)
            val closures = workerDb.accountClosureDao().getAllClosuresDirect()
                .filter {
                    it.syncState == AccountClosureGuard.SYNC_STATE_LOCAL_ONLY ||
                        AccountClosureGuard.isLocalOnlyScope(it.closedByUserId)
                }
                .sortedBy { it.periodEndMs }
            if (closures.isEmpty()) continue
            val settingsNow = workerDb.salaryDao().getSalarySettingsDirect()
            val currency = settingsNow?.currency.orEmpty()
            val workMode = settingsNow?.workMode.orEmpty().ifBlank { "MONTHLY" }
            val allQueueItems = syncDao.getAllQueueItemsDirect()
            val existingQueueEventIds = allQueueItems.map { it.eventId }.toSet()
            val existingQueueTxClientUuids = allQueueItems
                .filter { it.entityType == "TRANSACTION" }
                .mapNotNull { item ->
                    try {
                        JSONObject(item.payloadJson).optString("client_uuid", "").takeIf { it.isNotBlank() }
                    } catch (_: Exception) {
                        null
                    }
                }
                .toSet()

            for (entity in closures) {
                val oldUuid = entity.clientUuid
                val normKey = entity.workerKey.trim().ifBlank { rawKey }
                val newCloseUuid = AccountClosureGuard.deterministicClosureUuid(
                    accountScope = account.localUserId,
                    workerKey = normKey,
                    periodStartMs = entity.periodStartMs,
                    periodEndMs = entity.periodEndMs
                )
                if (newCloseUuid in existingQueueEventIds || oldUuid in existingQueueEventIds) {
                    continue
                }
                val oldSettlementUuid = entity.settlementTxUuid.ifBlank { oldUuid }
                val txListBefore = workerDb.transactionDao().getAllTransactionsDirect()
                val openingTx = txListBefore.firstOrNull {
                    !it.isDeleted && it.type == "OPENING_BALANCE" && it.timestamp <= entity.periodEndMs
                }
                val openingBalanceValue = openingTx?.amount ?: 0.0

                val sqlDb = workerDb.openHelper.writableDatabase
                workerDb.runInTransaction {
                    sqlDb.execSQL(
                        "UPDATE account_closures SET clientUuid = ?, settlementTxUuid = ?, closedByUserId = ?, syncState = 'PENDING' WHERE clientUuid = ?",
                        arrayOf(newCloseUuid, newCloseUuid, account.localUserId, oldUuid)
                    )
                    sqlDb.execSQL(
                        "UPDATE transactions SET clientUuid = ?, lockedClosureUuid = ?, syncState = 'SYNCED' WHERE clientUuid = ? OR clientUuid = ? OR lockedClosureUuid = ?",
                        arrayOf(newCloseUuid, newCloseUuid, oldUuid, oldSettlementUuid, oldUuid)
                    )
                }

                // Ensure pre-closure OPENING_BALANCE is enqueued BEFORE the promoted closure barrier
                if (openingTx != null &&
                    openingTx.clientUuid !in existingQueueEventIds &&
                    openingTx.clientUuid !in existingQueueTxClientUuids
                ) {
                    enqueueTransaction(context, workerArg, openingTx, "UPSERT", countUsage = false)
                }
                val promoted = AccountClosure.fromEntity(entity).copy(
                    clientUuid = newCloseUuid,
                    workerKey = normKey,
                    settlementTxUuid = newCloseUuid,
                    closedByUserId = account.localUserId,
                    syncState = "PENDING",
                    openingBalance = openingBalanceValue,
                    currency = currency,
                    workMode = workMode
                )
                enqueueAccountClosure(context, workerArg, promoted, isLocalOnly = false)
                promotedCount++
            }
        }
        promotedCount
    }

    suspend fun enqueueAccountClosure(
        context: Context,
        user: String?,
        closure: AccountClosure,
        isLocalOnly: Boolean = false
    ) {
        if (isLocalOnly || AccountClosureGuard.isLocalOnlyScope(closure.closedByUserId)) {
            // Strictly local-only for unlinked guests; promoted once cloud identity is confirmed.
            return
        }
        val dao = db(context).syncDao()
        val key = user?.trim().orEmpty().ifBlank { closure.workerKey.trim().ifBlank { "default" } }
        val payload = closure.copy(workerKey = key, settlementTxUuid = closure.clientUuid)
            .toCloseRpcPayloadJson()
            .toString()
        enqueueInternal(
            dao = dao,
            entityType = "ACCOUNT_CLOSURE",
            operation = "UPSERT",
            localKey = key,
            payload = payload,
            eventId = closure.clientUuid
        )
        SyncScheduler.scheduleOneTimeSync(context)
    }

    suspend fun enqueueCurrency(context: Context, user: String?, value: CurrencyItem, operation: String = "UPSERT") {
        enqueue(context, "CURRENCY", user, operation, currencyPayload(user, value, isDeleted = operation == "DELETE"))
    }

    /**
     * Allocates an employee number using the authoritative server RPC when authenticated & online,
     * with conflict handling across devices:
     * - If the user explicitly requested a number and the server rejects it as duplicate/reserved, returns failure.
     * - If auto-allocating and a race conflict occurs, retries once with requestedNumber = null.
     * - If offline or unconfigured, falls back cleanly to local monotonic EmployeeRegistryManager.
     */
    suspend fun allocateEmployeeNumberOnlineOrLocal(
        context: Context,
        prefs: SharedPreferences,
        workerName: String,
        requestedNumber: Int? = null,
        existingSavedNumber: Int = 0,
        additionalExistingNumbers: Collection<Int> = emptySet(),
        scope: String? = null
    ): Result<Int> {
        if (existingSavedNumber >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) {
            return EmployeeRegistryManager.allocateOrGetLockedNumber(
                prefs = prefs,
                workerName = workerName,
                existingSavedNumber = existingSavedNumber,
                additionalExistingNumbers = additionalExistingNumbers,
                scope = scope
            )
        }
        val alreadyLocal = EmployeeRegistryManager.getAssignedNumber(prefs, workerName, scope = scope)
        if (alreadyLocal != null && alreadyLocal >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) {
            return Result.success(alreadyLocal)
        }

        val session = if (transport.isConfigured()) transport.getSavedSession(context) else null
        val account = getAccountDirect(context)
        val profileId = account?.supabaseUserId?.trim().orEmpty()
        val canCallServer = session != null && !session.isAnonymous &&
            account?.isAuthenticatedUser == true && profileId.isNotBlank()

        if (canCallServer) {
            val firstRes = transport.allocateEmployeeNumber(
                context = context,
                session = session!!,
                profileId = profileId,
                requestedNumber = requestedNumber
            )
            when (firstRes) {
                is TransportCallResult.Success -> {
                    val serverNum = firstRes.data
                    EmployeeRegistryManager.mergeExternalRegistryState(
                        prefs = prefs,
                        externalUsedNumbers = listOf(serverNum),
                        externalNextCounter = serverNum + 1,
                        externalWorkerNumbers = mapOf(workerName.trim() to serverNum),
                        scope = scope
                    )
                    return Result.success(serverNum)
                }
                is TransportCallResult.HttpError -> {
                    val lower = firstRes.message.lowercase()
                    val isConflict = firstRes.code == 409 ||
                        lower.contains("already used") ||
                        lower.contains("reserved") ||
                        lower.contains("duplicate") ||
                        lower.contains("unique")
                    if (isConflict) {
                        if (requestedNumber != null && requestedNumber >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) {
                            return Result.failure(
                                IllegalStateException(
                                    "رقم الموظف ($requestedNumber) مستخدم بالفعل أو محجوز على جهاز آخر ولا يمكن إعادة استخدامه."
                                )
                            )
                        }
                        // Auto-allocation race across devices: retry once asking server for next free number
                        val retry = transport.allocateEmployeeNumber(
                            context = context,
                            session = session,
                            profileId = profileId,
                            requestedNumber = null
                        )
                        if (retry is TransportCallResult.Success) {
                            val serverNum = retry.data
                            EmployeeRegistryManager.mergeExternalRegistryState(
                                prefs = prefs,
                                externalUsedNumbers = listOf(serverNum),
                                externalNextCounter = serverNum + 1,
                                externalWorkerNumbers = mapOf(workerName.trim() to serverNum),
                                scope = scope
                            )
                            return Result.success(serverNum)
                        }
                    }
                    // Fall back to local monotonic allocation only if not a user-requested conflict
                }
                is TransportCallResult.NetworkError,
                TransportCallResult.NotConfigured -> {
                    // Offline fallback below
                }
            }
        }

        return EmployeeRegistryManager.allocateOrGetLockedNumber(
            prefs = prefs,
            workerName = workerName,
            requestedNumber = requestedNumber,
            existingSavedNumber = existingSavedNumber,
            additionalExistingNumbers = additionalExistingNumbers,
            scope = scope
        )
    }

    /**
     * Checks/claims the hashed install ID against public.claim_or_check_guest_trial on Supabase
     * to block reinstall bypasses server-side.
     */
    suspend fun verifyGuestTrialWithServer(
        context: Context,
        prefs: SharedPreferences,
        accountTier: String
    ): Result<GuestTrialState> {
        if (!transport.isConfigured()) {
            return Result.success(GuestTrialManager.loadState(prefs))
        }
        val installHash = GuestTrialManager.computeInstallIdHash(context, prefs)
        if (!GuestTrialManager.isValidSha256Hex(installHash)) {
            return Result.failure(IllegalArgumentException("Invalid install hash"))
        }
        return when (val res = transport.claimOrCheckGuestTrial(context, installHash, accountTier)) {
            is TransportCallResult.Success -> {
                val d = res.data
                val updated = GuestTrialManager.applyServerTrialVerification(
                    prefs = prefs,
                    allowed = d.allowed,
                    lockedTier = d.lockedTier,
                    startedAtMs = d.startedAtMs,
                    endsAtMs = d.endsAtMs,
                    operationsUsed = d.operationsUsed,
                    operationsLimit = d.operationsLimit,
                    maxWorkers = d.maxWorkers,
                    rejectedReason = d.reason.takeIf { it.isNotBlank() }
                )
                Result.success(updated)
            }
            is TransportCallResult.HttpError -> Result.failure(IllegalStateException(res.message))
            is TransportCallResult.NetworkError -> Result.failure(IllegalStateException(res.message))
            TransportCallResult.NotConfigured -> Result.success(GuestTrialManager.loadState(prefs))
        }
    }

    suspend fun linkGuestTrialInstallToProfile(
        context: Context,
        prefs: SharedPreferences
    ): Result<GuestTrialState> {
        if (!transport.isConfigured()) {
            return Result.success(GuestTrialManager.loadState(prefs))
        }
        val session = transport.getSavedSession(context) ?: return Result.success(GuestTrialManager.loadState(prefs))
        if (session.isAnonymous) return Result.success(GuestTrialManager.loadState(prefs))
        val installHash = GuestTrialManager.computeInstallIdHash(context, prefs)
        if (!GuestTrialManager.isValidSha256Hex(installHash)) {
            return Result.success(GuestTrialManager.loadState(prefs))
        }
        val state = GuestTrialManager.loadState(prefs)
        return when (val res = transport.linkGuestTrialInstallToProfile(context, session, installHash, state.selectedAccountTier)) {
            is TransportCallResult.Success -> {
                val d = res.data
                Result.success(
                    GuestTrialManager.applyServerTrialVerification(
                        prefs = prefs,
                        allowed = d.allowed,
                        lockedTier = d.lockedTier,
                        startedAtMs = d.startedAtMs,
                        endsAtMs = d.endsAtMs,
                        operationsUsed = d.operationsUsed,
                        operationsLimit = d.operationsLimit,
                        maxWorkers = d.maxWorkers,
                        rejectedReason = d.reason.takeIf { it.isNotBlank() }
                    )
                )
            }
            is TransportCallResult.HttpError -> Result.failure(IllegalStateException(res.message))
            is TransportCallResult.NetworkError -> Result.failure(IllegalStateException(res.message))
            TransportCallResult.NotConfigured -> Result.success(GuestTrialManager.loadState(prefs))
        }
    }

    suspend fun enqueueWorkerDeleted(context: Context, user: String?) {
        val key = user?.trim().orEmpty().ifBlank { "default" }
        enqueue(
            context,
            "WORKER",
            key,
            "DELETE",
            JSONObject()
                .put("local_worker_key", key)
                .put("employee_name", key)
                .put("is_deleted", true)
                .put("updated_at_ms", wallClockProvider())
                .toString()
        )
    }

    private suspend fun enqueue(context: Context, type: String, user: String?, operation: String, payload: String) {
        ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        enqueueInternal(dao, type, operation, user?.trim().orEmpty().ifBlank { "default" }, payload)
        SyncScheduler.scheduleOneTimeSync(context)
    }

    private suspend fun enqueueInternal(
        dao: SyncDao,
        entityType: String,
        operation: String,
        localKey: String,
        payload: String,
        eventId: String = UUID.randomUUID().toString()
    ) {
        dao.enqueue(
            SyncQueueItemEntity(
                eventId = eventId,
                entityType = entityType,
                operation = operation,
                localEntityKey = localKey,
                payloadJson = payload
            )
        )
    }

    fun evaluateEffectiveLocalAccess(context: Context, account: LocalAccountEntity?): String {
        if (account == null) return AccountStatus.TRIAL
        if (LicenseSecurityManager.isLicenseTampered(context, account)) {
            return AccountStatus.EXPIRED
        }
        return evaluateEffectiveLocalAccessWithClock(account, currentVerifiedUtcMs(context, account))
    }

    fun evaluateEffectiveLocalAccess(account: LocalAccountEntity?): String {
        if (account == null) return AccountStatus.TRIAL
        return evaluateEffectiveLocalAccessWithClock(account, wallClockProvider())
    }

    private fun evaluateEffectiveLocalAccessWithClock(account: LocalAccountEntity, nowMs: Long): String {
        return when (account.accountStatus) {
            AccountStatus.BLOCKED -> AccountStatus.BLOCKED
            AccountStatus.SUSPENDED -> AccountStatus.SUSPENDED
            AccountStatus.PENDING_PAYMENT -> AccountStatus.PENDING_PAYMENT
            AccountStatus.ACTIVE -> {
                if (nowMs <= account.accessUntil) AccountStatus.ACTIVE
                else if (account.graceUntil != null && nowMs <= account.graceUntil) AccountStatus.GRACE_PERIOD
                else AccountStatus.EXPIRED
            }
            AccountStatus.GRACE_PERIOD -> {
                if (account.graceUntil != null && nowMs <= account.graceUntil) AccountStatus.GRACE_PERIOD
                else AccountStatus.EXPIRED
            }
            AccountStatus.TRIAL -> {
                val timeEnd = if (account.trialEndsAt > 0L) account.trialEndsAt else account.accessUntil
                val opsExceeded = account.trialOperationsLimit > 0 && account.trialOperationsUsed >= account.trialOperationsLimit
                if (nowMs <= timeEnd && !opsExceeded) {
                    AccountStatus.TRIAL
                } else if (account.graceUntil != null && nowMs <= account.graceUntil) {
                    AccountStatus.GRACE_PERIOD
                } else {
                    AccountStatus.EXPIRED
                }
            }
            else -> AccountStatus.EXPIRED
        }
    }

    fun canPerformWriteOperation(context: Context, account: LocalAccountEntity?): Boolean {
        if (account == null) return true
        val effective = evaluateEffectiveLocalAccess(context, account)
        return effective == AccountStatus.TRIAL || effective == AccountStatus.ACTIVE || effective == AccountStatus.GRACE_PERIOD
    }

    fun getMaxAllowedWorkers(account: LocalAccountEntity?): Int {
        if (account == null) return 1
        return if (account.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            account.maxWorkers.coerceAtLeast(1)
        } else {
            1
        }
    }

    fun canCreateAdditionalWorker(
        context: Context,
        account: LocalAccountEntity?,
        existingWorkersCount: Int
    ): Boolean {
        if (account != null && !canPerformWriteOperation(context, account)) {
            return false
        }
        return existingWorkersCount < getMaxAllowedWorkers(account)
    }

    fun isAdFreeAccount(context: Context, account: LocalAccountEntity?): Boolean {
        if (account == null) return false
        return evaluateEffectiveLocalAccess(context, account) == AccountStatus.ACTIVE
    }

    fun isExpiringSoon(
        context: Context,
        account: LocalAccountEntity?,
        thresholdDays: Long = 3L
    ): Boolean {
        if (account == null) return false
        val effective = evaluateEffectiveLocalAccess(context, account)
        if (effective != AccountStatus.ACTIVE && effective != AccountStatus.TRIAL) return false
        val daysLeft = remainingTrialOrAccessDays(context, account)
        return daysLeft in 1L..thresholdDays
    }

    fun currentTransport(): SupabaseTransport = transport

    suspend fun getAuthenticatedOnlineSession(context: Context): SupabaseSession? {
        if (!transport.isConfigured()) return null
        if (transport === SupabaseClient && !isInternetAvailable(context)) return null
        val res = transport.ensureSession(context)
        if (res !is TransportCallResult.Success) return null
        val session = res.data
        return if (session.isAnonymous || session.userId.isBlank()) null else session
    }

    fun remainingTrialOrAccessDays(context: Context, account: LocalAccountEntity?): Long {
        if (account == null) return DEFAULT_TRIAL_DAYS
        val now = currentVerifiedUtcMs(context, account)
        return remainingDaysFrom(account, now)
    }

    fun remainingTrialOrAccessDays(account: LocalAccountEntity?): Long {
        if (account == null) return DEFAULT_TRIAL_DAYS
        return remainingDaysFrom(account, wallClockProvider())
    }

    private fun remainingDaysFrom(account: LocalAccountEntity, nowMs: Long): Long {
        val target = when (evaluateEffectiveLocalAccessWithClock(account, nowMs)) {
            AccountStatus.GRACE_PERIOD -> account.graceUntil ?: account.accessUntil
            else -> account.accessUntil
        }
        val remaining = target - nowMs
        return if (remaining <= 0L) 0L else (remaining + ONE_DAY_MS - 1L) / ONE_DAY_MS
    }

    private fun workerPayload(user: String?, s: SalarySettings): String {
        val key = user?.trim().orEmpty().ifBlank { s.employeeName.trim().ifBlank { "default" } }
        return JSONObject()
            .put("local_worker_key", key)
            .put("employee_name", s.employeeName)
            .put("work_mode", s.workMode)
            .put("monthly_salary", s.monthlySalary)
            .put("currency", s.currency)
            .put("standard_spending_amount", s.standardSpendingAmount)
            .put("opening_balance", s.openingBalance)
            .put("start_work_date", s.startWorkDate)
            .put("stop_work_date", s.stopWorkDate ?: JSONObject.NULL)
            .put("is_work_paused", s.isWorkPaused)
            .put("is_spending_deducted_from_salary", s.isSpendingDeductedFromSalary)
            .put("employee_number", s.employeeNumber)
            .put("contact_phone", s.contactPhone)
            .put("contact_email", s.contactEmail)
            .put("employee_notes", s.employeeNotes)
            .put("is_deleted", false)
            .put("updated_at_ms", s.updatedAt.coerceAtLeast(wallClockProvider()))
            .toString()
    }

    private fun txPayload(user: String?, t: Transaction, isDeleted: Boolean = t.isDeleted): String {
        val key = user?.trim().orEmpty().ifBlank { "default" }
        return JSONObject()
            .put("client_uuid", t.clientUuid)
            .put("local_worker_key", key)
            .put("type", t.type)
            .put("amount", t.amount)
            .put("timestamp", t.timestamp)
            .put("voice_text", t.voiceText ?: JSONObject.NULL)
            .put("piece_name", t.pieceName ?: JSONObject.NULL)
            .put("piece_quantity", t.pieceQuantity)
            .put("piece_unit_price", t.pieceUnitPrice)
            .put("with_spending", t.withSpending)
            .put("locked_closure_uuid", t.lockedClosureUuid?.trim()?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("is_deleted", isDeleted)
            .put("updated_at_ms", t.updatedAt.coerceAtLeast(wallClockProvider()))
            .toString()
    }

    private fun salaryHistoryPayload(user: String?, h: SalaryHistory, isDeleted: Boolean = h.isDeleted): String {
        val key = user?.trim().orEmpty().ifBlank { "default" }
        return JSONObject()
            .put("client_uuid", h.clientUuid)
            .put("local_worker_key", key)
            .put("monthly_salary", h.monthlySalary)
            .put("daily_rate", h.dailyRate)
            .put("effective_start_date", h.effectiveStartDate)
            .put("note", h.note)
            .put("is_deleted", isDeleted)
            .put("updated_at_ms", h.updatedAt.coerceAtLeast(wallClockProvider()))
            .toString()
    }

    private fun spendingHistoryPayload(user: String?, s: SpendingHistory, isDeleted: Boolean = s.isDeleted): String {
        val key = user?.trim().orEmpty().ifBlank { "default" }
        return JSONObject()
            .put("client_uuid", s.clientUuid)
            .put("local_worker_key", key)
            .put("daily_amount", s.dailyAmount)
            .put("effective_start_date", s.effectiveStartDate)
            .put("note", s.note)
            .put("is_deleted", isDeleted)
            .put("updated_at_ms", s.updatedAt.coerceAtLeast(wallClockProvider()))
            .toString()
    }

    private fun leavePayload(user: String?, l: LeaveRecord, isDeleted: Boolean = l.isDeleted): String {
        val key = user?.trim().orEmpty().ifBlank { "default" }
        return JSONObject()
            .put("client_uuid", l.clientUuid)
            .put("local_worker_key", key)
            .put("start_date", l.startDate)
            .put("end_date", l.endDate ?: JSONObject.NULL)
            .put("reason", l.reason)
            .put("created_at", l.createdAt)
            .put("is_deleted", isDeleted)
            .put("updated_at_ms", l.updatedAt.coerceAtLeast(wallClockProvider()))
            .toString()
    }

    private fun pieceTypePayload(user: String?, pt: PieceType, isDeleted: Boolean = pt.isDeleted): String {
        val key = user?.trim().orEmpty().ifBlank { "default" }
        return JSONObject()
            .put("client_uuid", pt.clientUuid)
            .put("local_worker_key", key)
            .put("name", pt.name)
            .put("unit_price", pt.unitPrice)
            .put("created_at", pt.createdAt)
            .put("is_deleted", isDeleted)
            .put("updated_at_ms", pt.updatedAt.coerceAtLeast(wallClockProvider()))
            .toString()
    }

    private fun currencyPayload(user: String?, c: CurrencyItem, isDeleted: Boolean = false): String {
        val key = user?.trim().orEmpty().ifBlank { "default" }
        return JSONObject()
            .put("local_worker_key", key)
            .put("local_currency_id", c.id)
            .put("local_id", c.id)
            .put("name", c.name)
            .put("symbol", c.symbol)
            .put("flag", c.flag)
            .put("is_custom", c.isCustom)
            .put("is_deleted", isDeleted)
            .put("updated_at_ms", wallClockProvider())
            .toString()
    }

    private const val TAG_NOTIFICATIONS = "UserNotifications"

    @Volatile
    private var cloudNotificationBackoffUntilMs: Long = 0L

    internal fun resetCloudNotificationBackoffForTests() {
        cloudNotificationBackoffUntilMs = 0L
    }

    internal suspend fun pushUserNotificationToCloud(
        context: Context,
        templateKey: String,
        title: String,
        body: String,
        templateVars: Map<String, String> = emptyMap(),
        dedupeSeed: String? = null
    ): PushUserNotificationResult? {
        val cleanKey = templateKey.trim().uppercase(java.util.Locale.US)
        if (!com.example.util.AppNotificationHelper.isAllowedForCloudPush(cleanKey)) {
            Log.d(TAG_NOTIFICATIONS, "pushUserNotificationToCloud skipped blocked/server-only template: $cleanKey")
            return null
        }
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        if (cleanTitle.isBlank() || cleanBody.isBlank()) {
            Log.w(TAG_NOTIFICATIONS, "pushUserNotificationToCloud skipped empty title/body (22023) for $cleanKey")
            return null
        }
        val now = wallClockProvider()
        if (now < cloudNotificationBackoffUntilMs) {
            val remainingSec = ((cloudNotificationBackoffUntilMs - now) / 1000L).toInt().coerceAtLeast(1)
            Log.d(TAG_NOTIFICATIONS, "pushUserNotificationToCloud deferred due to RATE_LIMITED backoff (${remainingSec}s left)")
            return PushUserNotificationResult(ok = false, error = "RATE_LIMITED", retryAfterSeconds = remainingSec)
        }
        if (!isInternetAvailable(context)) return null
        val session = try {
            transport.getSavedSession(context)
        } catch (_: Throwable) {
            null
        }
        if (session == null || session.isAnonymous || session.accessToken.isBlank()) {
            return null
        }
        return when (
            val res = transport.pushUserNotification(
                context = context,
                session = session,
                templateKey = cleanKey,
                title = cleanTitle,
                body = cleanBody,
                templateVars = templateVars,
                dedupeSeed = dedupeSeed?.trim()?.takeIf { it.isNotBlank() }
            )
        ) {
            is TransportCallResult.Success -> {
                val result = res.data
                if (!result.ok && result.error.equals("RATE_LIMITED", ignoreCase = true)) {
                    val waitSec = result.retryAfterSeconds.takeIf { it > 0 } ?: 300
                    cloudNotificationBackoffUntilMs = now + (waitSec * 1000L)
                    Log.w(TAG_NOTIFICATIONS, "pushUserNotificationToCloud hit RATE_LIMITED; backing off ${waitSec}s")
                } else if (result.deduped) {
                    Log.d(TAG_NOTIFICATIONS, "pushUserNotificationToCloud deduped $cleanKey (id=${result.notificationId})")
                }
                result
            }
            is TransportCallResult.HttpError -> {
                val msg = res.message
                when {
                    msg.contains("28000") -> Log.w(TAG_NOTIFICATIONS, "pushUserNotificationToCloud unauthenticated (28000) for $cleanKey")
                    msg.contains("42501") -> Log.w(TAG_NOTIFICATIONS, "pushUserNotificationToCloud forbidden template (42501) for $cleanKey")
                    msg.contains("P0002") -> Log.w(TAG_NOTIFICATIONS, "pushUserNotificationToCloud missing profile/template (P0002) for $cleanKey")
                    msg.contains("22023") || msg.contains("22001") -> Log.w(TAG_NOTIFICATIONS, "pushUserNotificationToCloud invalid field length/empty for $cleanKey")
                    else -> Log.w(TAG_NOTIFICATIONS, "pushUserNotificationToCloud failed (${res.code}) for $cleanKey")
                }
                null
            }
            is TransportCallResult.NetworkError -> {
                Log.d(TAG_NOTIFICATIONS, "pushUserNotificationToCloud network unavailable for $cleanKey")
                null
            }
            TransportCallResult.NotConfigured -> null
        }
    }

    data class ReopenClosureOutcome(
        val success: Boolean,
        val message: String,
        val errorCode: String = ""
    )

    fun mapReopenClosureError(rawMessage: String): String {
        return when {
            rawMessage.contains("55000") -> "لا يمكن فتح إقفال قديم ما دام هناك إقفال أحدث منه."
            rawMessage.contains("42501") -> "لا تملك صلاحية فتح هذا الإقفال."
            rawMessage.contains("P0002") -> "لم يتم العثور على سجل الإقفال المطلوب."
            rawMessage.contains("28000") -> "يرجى تسجيل الدخول أولاً لفتح الإقفال."
            rawMessage.contains("22023") -> "يجب إدخال سبب واضح لا يقل عن 4 أحرف."
            else -> "تعذّر فتح الإقفال حالياً. يرجى المحاولة لاحقاً."
        }
    }

    suspend fun reopenAccountPeriod(
        context: Context,
        workerKey: String,
        closureId: String,
        reason: String,
        isLocalOnlyClosure: Boolean = false
    ): ReopenClosureOutcome {
        val cleanId = closureId.trim()
        val cleanReason = reason.trim()
        if (cleanReason.length < 4) {
            return ReopenClosureOutcome(
                success = false,
                message = "يجب إدخال سبب واضح لا يقل عن 4 أحرف.",
                errorCode = "22023"
            )
        }
        val dbKey = workerKey.ifBlank { "default" }
        val roomDb = AppDatabase.getDatabaseForUser(context, dbKey)

        if (!isLocalOnlyClosure) {
            val session = transport.getSavedSession(context)
            if (session == null || session.isAnonymous || session.accessToken.isBlank()) {
                return ReopenClosureOutcome(
                    success = false,
                    message = "يرجى تسجيل الدخول أولاً لفتح الإقفال السحابي.",
                    errorCode = "28000"
                )
            }
            if (!isInternetAvailable(context)) {
                return ReopenClosureOutcome(
                    success = false,
                    message = "يتطلب فتح الإقفال اتصالاً بالإنترنت لتوثيقه على الخادم.",
                    errorCode = "NETWORK"
                )
            }
            when (val res = transport.reopenAccountPeriod(context, session, cleanId, cleanReason)) {
                is TransportCallResult.Success -> {
                    if (!res.data.ok) {
                        val mapped = mapReopenClosureError(res.data.error)
                        return ReopenClosureOutcome(false, mapped, res.data.error)
                    }
                }
                is TransportCallResult.HttpError -> {
                    val mapped = mapReopenClosureError(res.message)
                    return ReopenClosureOutcome(false, mapped, res.code.toString())
                }
                is TransportCallResult.NetworkError -> {
                    return ReopenClosureOutcome(
                        success = false,
                        message = "تعذّر الاتصال بالخادم أثناء فتح الإقفال.",
                        errorCode = "NETWORK"
                    )
                }
                TransportCallResult.NotConfigured -> {
                    return ReopenClosureOutcome(
                        success = false,
                        message = "الخدمة السحابية غير مهيأة حالياً.",
                        errorCode = "NOT_CONFIGURED"
                    )
                }
            }
        }

        val allClosures = roomDb.accountClosureDao().getAllClosuresDirect()
        val target = allClosures.firstOrNull { it.clientUuid == cleanId }
        val latestLocked = allClosures.filter { it.isLocked }.maxByOrNull { it.periodEndMs }
        if (target != null && latestLocked != null && target.clientUuid != latestLocked.clientUuid && target.periodEndMs < latestLocked.periodEndMs) {
            return ReopenClosureOutcome(
                success = false,
                message = "لا يمكن فتح إقفال قديم ما دام هناك إقفال أحدث منه.",
                errorCode = "55000"
            )
        }
        roomDb.accountClosureDao().markClosureReopened(cleanId)
        roomDb.transactionDao().clearLockedClosureUuid(cleanId)
        return ReopenClosureOutcome(
            success = true,
            message = "تم فتح الإقفال بنجاح وإلغاء قفل المعاملات المرتبطة به."
        )
    }
}
