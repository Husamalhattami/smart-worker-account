package com.example.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.example.BuildConfig
import com.example.data.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID
import kotlin.math.min

sealed interface SyncRunResult {
    data class Success(val syncedEventsCount: Int, val pendingEventsCount: Int = 0) : SyncRunResult
    data class DeferredConfigMissing(val message: String) : SyncRunResult
    data class RetryLater(val message: String = "retry") : SyncRunResult
}

sealed interface AuthActionResult {
    data class Success(val account: LocalAccountEntity, val recoveredWorkersCount: Int = 0) : AuthActionResult
    data class Error(val message: String) : AuthActionResult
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
    const val DEFAULT_TRIAL_DAYS = 30L
    const val DEFAULT_TRIAL_OPS_LIMIT = 150
    const val DEFAULT_GRACE_DAYS = 3
    const val DEFAULT_ADMIN_WHATSAPP = "967778383570"
    const val DEFAULT_TRANSFER_INSTRUCTIONS =
        "التحويل البنكي / الحوالة: يرجى التحويل وإرسال صورة إيصال الدفع عبر واتساب لإتمام التفعيل بعد مراجعة الأدمن."
    private const val ONE_DAY_MS = 86_400_000L
    private const val PREF_TIME_GUARD = "sync_time_guard_prefs"
    private const val KEY_LAST_MONOTONIC_WALL_MS = "last_monotonic_wall_ms"
    private const val KEY_LAST_MONOTONIC_ELAPSED_MS = "last_monotonic_elapsed_ms"

    private val initMutex = Mutex()
    private val syncMutex = Mutex()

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

    /**
     * Computes a tamper-resistant timestamp:
     * Combines last verified server time + monotonic elapsed delta, preventing users from
     * bypassing expiration by rewinding the Android system clock offline.
     */
    fun currentVerifiedUtcMs(context: Context, account: LocalAccountEntity?): Long {
        val rawWallNow = wallClockProvider()
        val elapsedNow = elapsedRealtimeProvider()
        val prefs = context.applicationContext.getSharedPreferences(PREF_TIME_GUARD, Context.MODE_PRIVATE)
        val savedWall = prefs.getLong(KEY_LAST_MONOTONIC_WALL_MS, 0L)
        val savedElapsed = prefs.getLong(KEY_LAST_MONOTONIC_ELAPSED_MS, 0L)

        var bestNow = rawWallNow
        if (savedWall > 0L && elapsedNow >= savedElapsed) {
            val monotonicAdvanced = savedWall + (elapsedNow - savedElapsed)
            if (monotonicAdvanced > bestNow) {
                bestNow = monotonicAdvanced
            }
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
        }
        return bestNow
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
            dao.upsertAccount(created)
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
                dao.upsertAccount(updated)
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

            val workerKeys: List<String?> = if (users.isEmpty()) listOf(null) else users.toList()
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
                workerDb.transactionDao().getAllTransactionsDirect().forEach { tx ->
                    enqueueInternal(
                        dao = dao,
                        entityType = "TRANSACTION",
                        operation = if (tx.isDeleted) "DELETE" else "UPSERT",
                        localKey = normalizedKey,
                        payload = txPayload(normalizedKey, tx),
                        eventId = UUID.nameUUIDFromBytes("backfill_tx:${tx.clientUuid}".toByteArray()).toString()
                    )
                }
                workerDb.salaryHistoryDao().getAllSalaryHistoriesDirect().forEach { h ->
                    enqueueInternal(
                        dao = dao,
                        entityType = "SALARY_HISTORY",
                        operation = if (h.isDeleted) "DELETE" else "UPSERT",
                        localKey = normalizedKey,
                        payload = salaryHistoryPayload(normalizedKey, h),
                        eventId = UUID.nameUUIDFromBytes("backfill_sh:${h.clientUuid}".toByteArray()).toString()
                    )
                }
                workerDb.leaveDao().getAllLeavesDirect().forEach { l ->
                    enqueueInternal(
                        dao = dao,
                        entityType = "LEAVE",
                        operation = if (l.isDeleted) "DELETE" else "UPSERT",
                        localKey = normalizedKey,
                        payload = leavePayload(normalizedKey, l),
                        eventId = UUID.nameUUIDFromBytes("backfill_leave:${l.clientUuid}".toByteArray()).toString()
                    )
                }
                workerDb.pieceTypeDao().getAllPieceTypesDirect().forEach { pt ->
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
            dao.upsertAccount(account.copy(initialBackfillDone = true))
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
            return SyncRunResult.DeferredConfigMissing(
                "المفتاح السحابي غير مضاف بعد. تم حفظ $pending عملية محلياً وستُرسل فور الإعداد."
            )
        }

        val sessionRes = transport.ensureSession(context)
        val session = when (sessionRes) {
            is TransportCallResult.Success -> sessionRes.data
            is TransportCallResult.NotConfigured -> {
                return SyncRunResult.DeferredConfigMissing("المفتاح السحابي غير مضاف")
            }
            is TransportCallResult.HttpError -> {
                return SyncRunResult.RetryLater("خطأ في المصادقة (${sessionRes.code})")
            }
            is TransportCallResult.NetworkError -> {
                return SyncRunResult.RetryLater(sessionRes.message)
            }
        }

        val meta = DeviceIdentityProvider.getDeviceMetadata(context)
        val firstInstall = dao.getFirstInstallEvent()

        // 1) Bootstrap or link profile idempotently
        var account = account0
        when (val bootRes = transport.bootstrapOfflineAccount(context, session, account, meta, firstInstall)) {
            is TransportCallResult.Success -> {
                account = applyServerStatus(context, dao, account, bootRes.data, session)
                dao.getPendingInstallEvents().forEach { inst ->
                    dao.markInstallEventSent(inst.installId, wallClockProvider())
                }
            }
            is TransportCallResult.HttpError -> return SyncRunResult.RetryLater(bootRes.message)
            is TransportCallResult.NetworkError -> return SyncRunResult.RetryLater(bootRes.message)
            TransportCallResult.NotConfigured -> return SyncRunResult.DeferredConfigMissing("غير مهيأ")
        }

        // 2) Dispatch queued sync batches with eventId idempotency
        var totalSynced = 0
        while (true) {
            val batch = dao.getDispatchableBatch(wallClockProvider(), limit = 25)
            if (batch.isEmpty()) break

            val batchIds = batch.map { it.eventId }
            dao.markInFlight(batchIds)

            when (val batchRes = transport.processSyncBatch(context, session, account, meta, batch)) {
                is TransportCallResult.Success -> {
                    val acked = batchRes.data.ackedEventIds
                    val deferredFromServer = batchRes.data.deferredEventIds
                    val now = wallClockProvider()
                    if (acked.isNotEmpty()) {
                        dao.markSynced(acked.toList(), now)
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
                }
                is TransportCallResult.HttpError -> {
                    val backoffMs = 30_000L * (1 shl min(batch.maxOf { it.retryCount }, 5))
                    dao.markFailedRetryable(batchIds, wallClockProvider() + backoffMs, batchRes.message)
                    return SyncRunResult.RetryLater(batchRes.message)
                }
                is TransportCallResult.NetworkError -> {
                    val backoffMs = 20_000L * (1 shl min(batch.maxOf { it.retryCount }, 5))
                    dao.markFailedRetryable(batchIds, wallClockProvider() + backoffMs, batchRes.message)
                    return SyncRunResult.RetryLater(batchRes.message)
                }
                TransportCallResult.NotConfigured -> {
                    dao.resetInFlightToPending()
                    return SyncRunResult.DeferredConfigMissing("غير مهيأ")
                }
            }
        }

        val remaining = dao.getPendingCountDirect()
        return SyncRunResult.Success(syncedEventsCount = totalSynced, pendingEventsCount = remaining)
    }

    suspend fun refreshStatusFromServer(context: Context): LocalAccountEntity? = syncMutex.withLock {
        val account = ensureInitializedOffline(context)
        if (!transport.isConfigured()) return@withLock account
        val sessionRes = transport.ensureSession(context)
        val session = (sessionRes as? TransportCallResult.Success)?.data ?: return@withLock account
        val dao = db(context).syncDao()

        val res = transport.fetchAccountStatus(context, session, account)
        if (res is TransportCallResult.Success) {
            val updated = if (!res.data.found) {
                val boot = transport.bootstrapOfflineAccount(
                    context, session, account,
                    DeviceIdentityProvider.getDeviceMetadata(context),
                    dao.getFirstInstallEvent()
                )
                if (boot is TransportCallResult.Success) {
                    applyServerStatus(context, dao, account, boot.data, session)
                } else account
            } else {
                applyServerStatus(context, dao, account, res.data, session)
            }
            return@withLock verifyAndPersistAdminFlag(context, dao, updated, session)
        }
        account
    }

    suspend fun registerCloudCredentials(
        context: Context,
        displayName: String,
        emailOrPhone: String,
        password: String
    ): AuthActionResult {
        val account0 = ensureInitializedOffline(context)
        if (!transport.isConfigured()) {
            return AuthActionResult.Error("يرجى إعداد مفتاح Supabase في الإعدادات السحابية أولاً")
        }
        val (_, phoneExtracted) = SupabaseClient.normalizeAuthEmail(emailOrPhone)
        val emailField = if (emailOrPhone.contains("@")) emailOrPhone.trim().lowercase() else ""
        val phoneField = if (emailOrPhone.contains("@")) account0.phone else emailOrPhone.trim()

        return when (val authRes = transport.signUpWithCredentials(context, emailOrPhone, password, displayName, phoneField)) {
            is TransportCallResult.Success -> {
                val dao = db(context).syncDao()
                val updatedLocal = account0.copy(
                    displayName = displayName.trim().ifBlank { account0.displayName },
                    email = emailField.ifBlank { account0.email },
                    phone = phoneField.ifBlank { phoneExtracted }.ifBlank { account0.phone },
                    contactInfo = emailOrPhone.trim(),
                    supabaseUserId = authRes.data.userId,
                    isAuthenticatedUser = true,
                    isAdmin = false
                )
                dao.upsertAccount(updatedLocal)

                val meta = DeviceIdentityProvider.getDeviceMetadata(context)
                val bootRes = transport.bootstrapOfflineAccount(context, authRes.data, updatedLocal, meta, dao.getFirstInstallEvent())
                var finalAcc = if (bootRes is TransportCallResult.Success) {
                    applyServerStatus(context, dao, updatedLocal, bootRes.data, authRes.data)
                } else updatedLocal

                finalAcc = verifyAndPersistAdminFlag(context, dao, finalAcc, authRes.data)
                syncNow(context)
                AuthActionResult.Success(finalAcc)
            }
            is TransportCallResult.HttpError -> AuthActionResult.Error(friendlyAuthError(authRes.message))
            is TransportCallResult.NetworkError -> AuthActionResult.Error("لا يوجد اتصال بالإنترنت: ${authRes.message}")
            TransportCallResult.NotConfigured -> AuthActionResult.Error("الخدمة السحابية غير مهيأة")
        }
    }

    suspend fun signInCloudCredentials(
        context: Context,
        emailOrPhone: String,
        password: String
    ): AuthActionResult {
        val account0 = ensureInitializedOffline(context)
        if (!transport.isConfigured()) {
            return AuthActionResult.Error("يرجى إعداد مفتاح Supabase أولاً")
        }
        return when (val authRes = transport.signInWithCredentials(context, emailOrPhone, password)) {
            is TransportCallResult.Success -> {
                val dao = db(context).syncDao()
                val emailField = if (emailOrPhone.contains("@")) emailOrPhone.trim().lowercase() else account0.email
                val phoneField = if (!emailOrPhone.contains("@")) emailOrPhone.trim() else account0.phone
                val updatedLocal = account0.copy(
                    supabaseUserId = authRes.data.userId,
                    email = emailField,
                    phone = phoneField,
                    contactInfo = emailOrPhone.trim(),
                    isAuthenticatedUser = true,
                    isAdmin = false
                )
                dao.upsertAccount(updatedLocal)

                val meta = DeviceIdentityProvider.getDeviceMetadata(context)
                val bootRes = transport.bootstrapOfflineAccount(context, authRes.data, updatedLocal, meta, dao.getFirstInstallEvent())
                var finalAcc = if (bootRes is TransportCallResult.Success) {
                    applyServerStatus(context, dao, updatedLocal, bootRes.data, authRes.data)
                } else updatedLocal

                finalAcc = verifyAndPersistAdminFlag(context, dao, finalAcc, authRes.data)
                val recovered = recoverCloudWorkersIntoLocalRoom(context, authRes.data)
                AuthActionResult.Success(finalAcc, recoveredWorkersCount = recovered)
            }
            is TransportCallResult.HttpError -> AuthActionResult.Error(friendlyAuthError(authRes.message))
            is TransportCallResult.NetworkError -> AuthActionResult.Error("تعذر الاتصال بالخادم: ${authRes.message}")
            TransportCallResult.NotConfigured -> AuthActionResult.Error("الخدمة السحابية غير مهيأة")
        }
    }

    suspend fun signOutCloudAccount(context: Context): LocalAccountEntity {
        transport.clearSession(context)
        val current = ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        val updated = current.copy(
            supabaseUserId = null,
            isAuthenticatedUser = false,
            isAdmin = false
        )
        dao.upsertAccount(updated)
        return updated
    }

    private suspend fun verifyAndPersistAdminFlag(
        context: Context,
        dao: SyncDao,
        account: LocalAccountEntity,
        session: SupabaseSession
    ): LocalAccountEntity {
        if (session.isAnonymous || !account.isAuthenticatedUser) {
            return if (account.isAdmin) {
                account.copy(isAdmin = false).also { dao.upsertAccount(it) }
            } else {
                account
            }
        }
        return when (val check = transport.checkProfileIsAdmin(context, session)) {
            is TransportCallResult.Success -> {
                val resolvedAdmin = check.data
                if (resolvedAdmin != account.isAdmin) {
                    account.copy(isAdmin = resolvedAdmin).also { dao.upsertAccount(it) }
                } else {
                    account
                }
            }
            else -> account
        }
    }

    private suspend fun requireAdminOnlineSession(context: Context): Pair<SupabaseSession?, AdminActionResult.Error?> {
        if (!isInternetAvailable(context)) {
            return null to AdminActionResult.Error(
                message = "عمليات إدارة النظام تتطلب اتصالاً نشطاً بالإنترنت.",
                isOffline = true
            )
        }
        if (!transport.isConfigured()) {
            return null to AdminActionResult.Error("الخدمة السحابية غير مهيأة")
        }
        val sessionRes = transport.ensureSession(context)
        val session = when (sessionRes) {
            is TransportCallResult.Success -> sessionRes.data
            is TransportCallResult.HttpError -> return null to AdminActionResult.Error("خطأ في المصادقة (${sessionRes.code})")
            is TransportCallResult.NetworkError -> return null to AdminActionResult.Error(
                "تعذر الاتصال بالإنترنت: ${sessionRes.message}",
                isOffline = true
            )
            TransportCallResult.NotConfigured -> return null to AdminActionResult.Error("الخدمة السحابية غير مهيأة")
        }
        if (session.isAnonymous) {
            clearLocalAdminFlag(context)
            return null to AdminActionResult.Error("غير مصرح: يجب تسجيل الدخول بحساب أدمن", isForbidden = true)
        }
        when (val check = transport.checkProfileIsAdmin(context, session)) {
            is TransportCallResult.Success -> {
                if (!check.data) {
                    clearLocalAdminFlag(context)
                    return null to AdminActionResult.Error("غير مصرح: هذا الحساب لا يملك صلاحية الأدمن", isForbidden = true)
                }
                db(context).syncDao().getAccountDirect()?.let { acc ->
                    if (!acc.isAdmin) db(context).syncDao().upsertAccount(acc.copy(isAdmin = true))
                }
            }
            is TransportCallResult.HttpError -> {
                if (check.code == 401 || check.code == 403 || check.message.contains("Forbidden", ignoreCase = true)) {
                    clearLocalAdminFlag(context)
                    return null to AdminActionResult.Error("غير مصرح: صلاحية الأدمن مطلوبة", isForbidden = true)
                }
                return null to AdminActionResult.Error(friendlyAdminError(check.code, check.message))
            }
            is TransportCallResult.NetworkError -> {
                return null to AdminActionResult.Error("تعذر الاتصال بالإنترنت: ${check.message}", isOffline = true)
            }
            TransportCallResult.NotConfigured -> {
                return null to AdminActionResult.Error("الخدمة السحابية غير مهيأة")
            }
        }
        return session to null
    }

    private suspend fun clearLocalAdminFlag(context: Context) {
        val dao = db(context).syncDao()
        val acc = dao.getAccountDirect() ?: return
        if (acc.isAdmin) {
            dao.upsertAccount(acc.copy(isAdmin = false))
        }
    }

    private fun friendlyAdminError(code: Int, raw: String): String {
        return when {
            code == 401 || code == 403 || raw.contains("Forbidden", ignoreCase = true) || raw.contains("admin privilege", ignoreCase = true) ->
                "غير مصرح: هذه العملية تتطلب صلاحية أدمن معتمدة من الخادم."
            else -> "تعذر تنفيذ العملية الإدارية: $raw"
        }
    }

    private suspend fun <T> mapAdminTransportFailure(context: Context, err: TransportCallResult<T>): AdminActionResult.Error {
        return when (err) {
            is TransportCallResult.HttpError -> {
                val forbidden = err.code == 401 || err.code == 403 || err.message.contains("Forbidden", ignoreCase = true)
                if (forbidden) clearLocalAdminFlag(context)
                AdminActionResult.Error(friendlyAdminError(err.code, err.message), isForbidden = forbidden)
            }
            is TransportCallResult.NetworkError -> {
                AdminActionResult.Error("انقطع الاتصال بالإنترنت: ${err.message}", isOffline = true)
            }
            TransportCallResult.NotConfigured -> AdminActionResult.Error("الخدمة السحابية غير مهيأة")
            is TransportCallResult.Success -> AdminActionResult.Error("خطأ غير متوقع")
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
            is TransportCallResult.Success -> AdminActionResult.Success(res.data)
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

    private fun resolveServerUpdatedMs(obj: JSONObject, fallback: Long = 0L): Long {
        val direct = obj.optLong("updated_at_ms", 0L)
        if (direct > 0L) return direct
        val parsed = SupabaseClient.parseIsoOrEpochMs(obj.opt("updated_at"))
        return parsed ?: fallback
    }

    private suspend fun recoverCloudWorkersIntoLocalRoom(context: Context, session: SupabaseSession): Int {
        val res = transport.pullUserCloudData(context, session)
        if (res !is TransportCallResult.Success || !res.data.found) return 0
        val cloud = res.data
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val registered = prefs.getStringSet("registered_users", emptySet())
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.toMutableSet() ?: mutableSetOf()
        val recoveredKeys = linkedSetOf<String>()
        val deletedKeys = mutableSetOf<String>()
        val defaultAliasTargets = linkedMapOf<String, String>()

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

        cloud.workers.forEach { w ->
            val rawKey = w.optString("local_worker_key").trim()
            val rawEmpName = w.optString("employee_name").trim()
            val key = normalizeWorkerKey(rawKey, rawEmpName)
            if (key.isBlank()) return@forEach
            if (rawKey.isBlank() || rawKey.equals("default", ignoreCase = true)) {
                defaultAliasTargets[rawKey.lowercase()] = key
                defaultAliasTargets["default"] = key
                defaultAliasTargets[""] = key
            }
            val serverUpdatedMs = resolveServerUpdatedMs(w, System.currentTimeMillis())
            val isWorkerDeleted = w.optBoolean("is_deleted", false)
            if (isWorkerDeleted) {
                registered.remove(key)
                deletedKeys.add(key)
                return@forEach
            }
            val workerDb = AppDatabase.getDatabaseForUser(context, key)
            val existingSettings = workerDb.salaryDao().getSalarySettingsDirect()
            val workerCurrency = w.optString("currency", existingSettings?.currency ?: "ريال يمني")
                .ifBlank { "ريال يمني" }
            if (existingSettings == null || existingSettings.employeeName.isBlank() || serverUpdatedMs >= existingSettings.updatedAt) {
                workerDb.salaryDao().insertOrUpdateSalarySettings(
                    SalarySettings(
                        id = 1,
                        employeeName = rawEmpName.ifBlank { key },
                        workMode = w.optString("work_mode", existingSettings?.workMode ?: "MONTHLY"),
                        monthlySalary = w.optDouble("monthly_salary", existingSettings?.monthlySalary ?: 0.0),
                        currency = workerCurrency,
                        standardSpendingAmount = w.optDouble("standard_spending_amount", existingSettings?.standardSpendingAmount ?: 0.0),
                        openingBalance = w.optDouble("opening_balance", existingSettings?.openingBalance ?: 0.0),
                        startWorkDate = w.optLong("start_work_date", existingSettings?.startWorkDate ?: System.currentTimeMillis()),
                        stopWorkDate = if (w.isNull("stop_work_date")) null else w.optLong("stop_work_date"),
                        isWorkPaused = w.optBoolean("is_work_paused", existingSettings?.isWorkPaused ?: false),
                        isSpendingDeductedFromSalary = w.optBoolean("is_spending_deducted_from_salary", existingSettings?.isSpendingDeductedFromSalary ?: true),
                        updatedAt = serverUpdatedMs,
                        syncState = "SYNCED"
                    )
                )
            }
            ensureCurrenciesSeeded(workerDb, workerCurrency)
            registered.add(key)
            recoveredKeys.add(key)
        }

        fun resolveCanonicalChildKey(rawKey: String): String {
            val trimmed = rawKey.trim()
            if (trimmed.isBlank() || trimmed.equals("default", ignoreCase = true)) {
                defaultAliasTargets[trimmed.lowercase()]?.let { return it }
                defaultAliasTargets["default"]?.let { return it }
                if (recoveredKeys.size == 1) return recoveredKeys.first()
            }
            return trimmed
        }

        suspend fun resolveWorkerDbForChild(rawKey: String): AppDatabase? {
            val key = resolveCanonicalChildKey(rawKey)
            if (key.isBlank() || deletedKeys.contains(key)) return null
            val db = AppDatabase.getDatabaseForUser(context, key)
            if (!recoveredKeys.contains(key)) {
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
                registered.add(key)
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
                }
            }
        }

        // LWW merge + tombstone propagation for transactions
        cloud.transactions.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
            val db = resolveWorkerDbForChild(key) ?: return@forEach
            val txDao = db.transactionDao()
            list.forEach { t ->
                val cuuid = t.optString("client_uuid").trim()
                if (cuuid.isBlank()) return@forEach
                val serverUpdatedMs = resolveServerUpdatedMs(t, t.optLong("tx_timestamp", System.currentTimeMillis()))
                val serverDeleted = t.optBoolean("is_deleted", false)
                val existing = txDao.getTransactionByClientUuid(cuuid)
                if (existing == null || serverUpdatedMs >= existing.updatedAt) {
                    txDao.insertTransaction(
                        Transaction(
                            id = existing?.id ?: 0,
                            type = t.optString("type", existing?.type ?: "SPENDING"),
                            amount = t.optDouble("amount", existing?.amount ?: 0.0),
                            timestamp = t.optLong("tx_timestamp", existing?.timestamp ?: System.currentTimeMillis()),
                            voiceNotePath = existing?.voiceNotePath,
                            voiceText = if (t.isNull("voice_text")) null else t.optString("voice_text"),
                            pieceName = if (t.isNull("piece_name")) null else t.optString("piece_name"),
                            pieceQuantity = t.optDouble("piece_quantity", existing?.pieceQuantity ?: 0.0),
                            pieceUnitPrice = t.optDouble("piece_unit_price", existing?.pieceUnitPrice ?: 0.0),
                            clientUuid = cuuid,
                            updatedAt = serverUpdatedMs,
                            syncState = "SYNCED",
                            isDeleted = serverDeleted
                        )
                    )
                }
            }
        }

        // LWW merge + tombstone propagation for piece types
        cloud.pieceTypes.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
            val db = resolveWorkerDbForChild(key) ?: return@forEach
            val ptDao = db.pieceTypeDao()
            list.forEach { pt ->
                val cuuid = pt.optString("client_uuid").trim()
                if (cuuid.isBlank()) return@forEach
                val serverUpdatedMs = resolveServerUpdatedMs(pt, pt.optLong("created_at", System.currentTimeMillis()))
                val serverDeleted = pt.optBoolean("is_deleted", false)
                val existing = ptDao.getPieceTypeByClientUuid(cuuid)
                if (existing == null || serverUpdatedMs >= existing.updatedAt) {
                    ptDao.insertPieceType(
                        PieceType(
                            id = existing?.id ?: 0,
                            name = pt.optString("name", existing?.name ?: ""),
                            unitPrice = pt.optDouble("unit_price", existing?.unitPrice ?: 0.0),
                            createdAt = pt.optLong("created_at", existing?.createdAt ?: System.currentTimeMillis()),
                            clientUuid = cuuid,
                            updatedAt = serverUpdatedMs,
                            syncState = "SYNCED",
                            isDeleted = serverDeleted
                        )
                    )
                }
            }
        }

        // LWW merge + tombstone propagation for leaves
        cloud.leaves.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
            val db = resolveWorkerDbForChild(key) ?: return@forEach
            val lvDao = db.leaveDao()
            list.forEach { lv ->
                val cuuid = lv.optString("client_uuid").trim()
                if (cuuid.isBlank()) return@forEach
                val serverUpdatedMs = resolveServerUpdatedMs(lv, lv.optLong("created_at", System.currentTimeMillis()))
                val serverDeleted = lv.optBoolean("is_deleted", false)
                val existing = lvDao.getLeaveByClientUuid(cuuid)
                if (existing == null || serverUpdatedMs >= existing.updatedAt) {
                    lvDao.insertLeave(
                        LeaveRecord(
                            id = existing?.id ?: 0,
                            startDate = lv.optLong("start_date", existing?.startDate ?: 0L),
                            endDate = if (lv.isNull("end_date")) null else lv.optLong("end_date"),
                            reason = lv.optString("reason", existing?.reason ?: "إجازة"),
                            createdAt = lv.optLong("created_at", existing?.createdAt ?: System.currentTimeMillis()),
                            clientUuid = cuuid,
                            updatedAt = serverUpdatedMs,
                            syncState = "SYNCED",
                            isDeleted = serverDeleted
                        )
                    )
                }
            }
        }

        // LWW merge + tombstone propagation for salary histories
        cloud.salaryHistories.groupBy { resolveCanonicalChildKey(it.optString("local_worker_key")) }.forEach { (key, list) ->
            val db = resolveWorkerDbForChild(key) ?: return@forEach
            val shDao = db.salaryHistoryDao()
            list.forEach { sh ->
                val cuuid = sh.optString("client_uuid").trim()
                if (cuuid.isBlank()) return@forEach
                val serverUpdatedMs = resolveServerUpdatedMs(sh, sh.optLong("effective_start_date", System.currentTimeMillis()))
                val serverDeleted = sh.optBoolean("is_deleted", false)
                val existing = shDao.getSalaryHistoryByClientUuid(cuuid)
                if (existing == null || serverUpdatedMs >= existing.updatedAt) {
                    shDao.insertSalaryHistory(
                        SalaryHistory(
                            id = existing?.id ?: 0,
                            monthlySalary = sh.optDouble("monthly_salary", existing?.monthlySalary ?: 0.0),
                            dailyRate = sh.optDouble("daily_rate", existing?.dailyRate ?: 0.0),
                            effectiveStartDate = sh.optLong("effective_start_date", existing?.effectiveStartDate ?: 0L),
                            note = sh.optString("note", existing?.note ?: ""),
                            clientUuid = cuuid,
                            updatedAt = serverUpdatedMs,
                            syncState = "SYNCED",
                            isDeleted = serverDeleted
                        )
                    )
                }
            }
        }

        if (registered.isNotEmpty()) {
            val existingActive = prefs.getString("active_user", null)?.trim()
            val active = if (!existingActive.isNullOrBlank() && registered.contains(existingActive)) {
                existingActive
            } else {
                recoveredKeys.firstOrNull() ?: registered.first()
            }
            val editor = prefs.edit()
                .putStringSet("registered_users", HashSet(registered))
                .putString("active_user", active)
            if (prefs.getString("legacy_db_owner", null).isNullOrBlank()) {
                editor.putString("legacy_db_owner", active)
            }
            editor.commit()
        }
        return recoveredKeys.size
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
        currencySymbol: String = ""
    ): String {
        val waNumber = normalizeWhatsappDigits(account?.adminWhatsappNumber)
        val userName = account?.displayName?.ifBlank { "مستخدم جديد" } ?: "مستخدم جديد"
        val accountRef = buildString {
            val contact = account?.phone?.ifBlank { account.email }?.ifBlank { account.contactInfo }.orEmpty()
            if (contact.isNotBlank()) {
                append(contact)
                append(" | ID: ")
            }
            append(account?.localUserId ?: "غير محدد")
        }
        val periodLabel = when (billingPeriod.uppercase()) {
            "YEARLY" -> "سنوي"
            "MONTHLY" -> "شهري"
            else -> billingPeriod
        }
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
        val formattedTime = sdf.format(java.util.Date(timestampMs))
        val safeCurrency = MoneyUtils.normalizePlanCurrency(currency)
        val currMeta = MoneyUtils.getCurrencyMetadata(safeCurrency, currencyName, currencySymbol)
        val formattedAmount = "${MoneyUtils.formatMoney2(amount, safeCurrency)} (${currMeta.symbol} - ${currMeta.name})"

        val message = buildString {
            appendLine("السلام عليكم، أرجو تفعيل اشتراكي في تطبيق حساب العامل الذكي:")
            appendLine("• اسم المستخدم: $userName")
            appendLine("• رقم/معرف الحساب: $accountRef")
            appendLine("• نوع الاشتراك: $periodLabel ($planName)")
            appendLine("• قيمة المبلغ: $formattedAmount")
            if (transferReference.isNotBlank()) {
                appendLine("• رقم الحوالة: ${transferReference.trim()}")
            } else {
                appendLine("• رقم الحوالة: (سيتم إرفاقه بالصورة)")
            }
            if (userNote.isNotBlank()) {
                appendLine("• ملاحظة: ${userNote.trim()}")
            }
            appendLine("• تاريخ ووقت الطلب: $formattedTime")
            append("• مرفق لكم صورة إيصال الدفع في هذه المحادثة لتأكيد وتفعيل الاشتراك من الإدارة.")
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
            currencySymbol = currMeta.symbol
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
            is TransportCallResult.HttpError -> return sessionRes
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

        val updated = current.copy(
            localUserId = server.localUserId.ifBlank { current.localUserId },
            supabaseUserId = session.userId,
            displayName = server.displayName.ifBlank { current.displayName },
            phone = server.phone.ifBlank { current.phone },
            email = server.email.ifBlank { current.email },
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
            canWrite = server.canWrite,
            serverTimeOffsetMs = offset,
            isAuthenticatedUser = current.isAuthenticatedUser || !session.isAnonymous,
            isAdmin = !session.isAnonymous && server.isAdmin,
            lastSyncAt = server.serverNow,
            lastServerVerifiedAt = server.serverNow,
            lastElapsedRealtimeMs = elapsedNow,
            accountLinked = true
        )
        dao.upsertAccount(updated)
        if (updated.localUserId.isNotBlank()) {
            DeviceIdentityProvider.persistLocalUserId(context, updated.localUserId)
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
                        discountPercent = it.discountPercent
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

    private fun friendlyAuthError(raw: String): String {
        return when {
            raw.contains("already registered", ignoreCase = true) -> "هذا الحساب مسجل مسبقاً، يمكنك تسجيل الدخول لاستعادة بياناتك."
            raw.contains("Invalid login", ignoreCase = true) -> "البريد/الهاتف أو كلمة المرور غير صحيحة."
            raw.contains("Password should be", ignoreCase = true) -> "كلمة المرور يجب أن تكون 6 أحرف على الأقل."
            else -> "تعذر إتمام الطلب: $raw"
        }
    }

    suspend fun updateProfileIdentity(context: Context, displayName: String, contactInfo: String) {
        val current = ensureInitializedOffline(context)
        val dao = db(context).syncDao()
        val emailVal = if (contactInfo.contains("@")) contactInfo.trim().lowercase() else current.email
        val phoneVal = if (!contactInfo.contains("@")) contactInfo.trim() else current.phone
        dao.upsertAccount(
            current.copy(
                displayName = displayName.trim(),
                contactInfo = contactInfo.trim(),
                email = emailVal,
                phone = phoneVal
            )
        )
        enqueueInternal(
            dao = dao,
            entityType = "PROFILE",
            operation = "UPSERT",
            localKey = current.localUserId,
            payload = JSONObject()
                .put("display_name", displayName.trim())
                .put("phone", phoneVal)
                .put("email", emailVal)
                .toString()
        )
        SyncScheduler.scheduleOneTimeSync(context)
    }

    suspend fun recordLocalOperationUsage(context: Context) {
        val account = ensureInitializedOffline(context)
        if (account.accountStatus != AccountStatus.TRIAL) return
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
        dao.upsertAccount(
            account.copy(
                trialOperationsUsed = newUsed,
                accountStatus = nextStatus,
                canWrite = nextStatus == AccountStatus.TRIAL || nextStatus == AccountStatus.GRACE_PERIOD
            )
        )
    }

    suspend fun enqueueWorkerSettings(context: Context, user: String?, value: SalarySettings) {
        enqueue(context, "WORKER", user, "UPSERT", workerPayload(user, value))
    }

    suspend fun enqueueTransaction(context: Context, user: String?, value: Transaction, operation: String = "UPSERT") {
        enqueue(context, "TRANSACTION", user, operation, txPayload(user, value, isDeleted = operation == "DELETE"))
        if (operation == "UPSERT") {
            recordLocalOperationUsage(context)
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

    suspend fun enqueueCurrency(context: Context, user: String?, value: CurrencyItem, operation: String = "UPSERT") {
        enqueue(context, "CURRENCY", user, operation, currencyPayload(user, value, isDeleted = operation == "DELETE"))
    }

    suspend fun enqueueWorkerDeleted(context: Context, user: String?) {
        val key = user?.trim().orEmpty().ifBlank { "default" }
        enqueue(
            context,
            "WORKER",
            key,
            "DELETE",
            JSONObject().put("local_worker_key", key).put("employee_name", key).toString()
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
            .put("is_deleted", isDeleted)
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
}
