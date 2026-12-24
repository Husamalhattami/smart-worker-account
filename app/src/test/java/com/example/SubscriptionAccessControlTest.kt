package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.data.SalaryRepository
import com.example.data.Transaction
import com.example.sync.*
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubscriptionAccessControlTest {

    private lateinit var context: Context
    private val oneDayMs = 86_400_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        context.deleteDatabase("core_sync_database")
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        LicenseSecurityManager.clearForTests(context)
        SalaryRepository.setWriteAccessCheckerForTests(null)
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        WorkManager.getInstance(context).cancelAllWork()
    }

    @After
    fun tearDown() {
        WorkManager.getInstance(context).cancelAllWork()
        SalaryRepository.setWriteAccessCheckerForTests(null)
        LicenseSecurityManager.clearForTests(context)
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun buildConfigHasSupabaseUrlAndPublishableKeyConfigured() {
        assertEquals("https://uhltmyilhsjusssvughr.supabase.co", BuildConfig.SUPABASE_URL)
        assertEquals("sb_publishable_K0hD3zHsZ44F0rbhBAksug__dUtXPCi", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
        assertTrue(SupabaseClient.isConfigured())
    }

    @Test
    fun missingLocalAccountFailsClosedForWritesAndWorkerCreation() {
        assertEquals(AccountStatus.EXPIRED, SyncManager.evaluateEffectiveLocalAccess(context, null))
        assertFalse(SyncManager.canPerformWriteOperation(context, null))
        assertFalse(SyncManager.canCreateAdditionalWorker(context, null, 0))
        assertEquals(0L, SyncManager.remainingTrialOrAccessDays(context, null))
    }

    @Test
    fun trialExpiresByDaysAndRespectsGracePeriodThenBlocksWrites() = runTest {
        var fakeWallMs = 1_700_000_000_000L
        var fakeElapsedMs = 10_000L
        SyncManager.setTestHooks(wallClock = { fakeWallMs }, elapsedClock = { fakeElapsedMs })

        val account = SyncManager.ensureInitializedOffline(context)
        assertEquals(AccountStatus.TRIAL, SyncManager.evaluateEffectiveLocalAccess(context, account))
        assertTrue(SyncManager.canPerformWriteOperation(context, account))

        // Day 6 -> inside the configured 5-day grace period after the 5-day trial
        fakeWallMs += 6L * oneDayMs
        fakeElapsedMs += 6L * oneDayMs
        assertEquals(AccountStatus.GRACE_PERIOD, SyncManager.evaluateEffectiveLocalAccess(context, account))
        assertTrue(SyncManager.canPerformWriteOperation(context, account))

        // Day 11 -> expired completely
        fakeWallMs += 5L * oneDayMs
        fakeElapsedMs += 5L * oneDayMs
        assertEquals(AccountStatus.EXPIRED, SyncManager.evaluateEffectiveLocalAccess(context, account))
        assertFalse(SyncManager.canPerformWriteOperation(context, account))
    }

    @Test
    fun clockTamperBackwardsCannotReopenExpiredTrial() = runTest {
        var fakeWallMs = 1_700_000_000_000L
        var fakeElapsedMs = 5_000L
        SyncManager.setTestHooks(wallClock = { fakeWallMs }, elapsedClock = { fakeElapsedMs })

        val account = SyncManager.ensureInitializedOffline(context)

        // Advance past the trial and grace period
        fakeWallMs += 20L * oneDayMs
        fakeElapsedMs += 20L * oneDayMs
        assertEquals(AccountStatus.EXPIRED, SyncManager.evaluateEffectiveLocalAccess(context, account))

        // User rewinds phone clock backward by 15 days offline!
        fakeWallMs -= 15L * oneDayMs
        // elapsedRealtime did not move backward -> monotonic guard catches tampering
        assertEquals(AccountStatus.EXPIRED, SyncManager.evaluateEffectiveLocalAccess(context, account))
        assertFalse(SyncManager.canPerformWriteOperation(context, account))
    }

    @Test
    fun trialOperationsLimitExpiresTrialEvenBefore30Days() = runTest {
        val offlineTransport = object : FakeSupabaseTransport() {
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
                TransportCallResult.NetworkError("Offline test")
        }
        SyncManager.setTestHooks(testTransport = offlineTransport, isOnline = { false })
        val dao = SyncDatabase.getInstance(context).syncDao()
        val now = System.currentTimeMillis()
        val acc = LocalAccountEntity(
            localUserId = "u-1",
            deviceId = "d-1",
            accountStatus = AccountStatus.TRIAL,
            trialStartedAt = now,
            trialEndsAt = now + 15L * oneDayMs,
            accessUntil = now + 15L * oneDayMs,
            trialOperationsLimit = 3,
            trialOperationsUsed = 0,
            graceDays = 0,
            graceUntil = null,
            appVersion = "1.3.2",
            initialBackfillDone = true,
            createdAt = now
        )
        dao.upsertAccount(acc)

        repeat(3) { idx ->
            SyncManager.enqueueTransaction(context, "عامل", Transaction(type = "SPENDING", amount = 100.0 * (idx + 1)))
        }

        val afterOps = dao.getAccountDirect()!!
        assertEquals(3, afterOps.trialOperationsUsed)
        assertEquals(AccountStatus.EXPIRED, SyncManager.evaluateEffectiveLocalAccess(context, afterOps))
        assertFalse(SyncManager.canPerformWriteOperation(context, afterOps))
    }

    @Test
    fun suspendedBlockedAndPendingPaymentDisallowWritesWhilePreservingData() = runTest {
        val base = SyncManager.ensureInitializedOffline(context)
        listOf(AccountStatus.SUSPENDED, AccountStatus.BLOCKED, AccountStatus.PENDING_PAYMENT).forEach { st ->
            val mod = base.copy(accountStatus = st)
            assertEquals(st, SyncManager.evaluateEffectiveLocalAccess(context, mod))
            assertFalse(SyncManager.canPerformWriteOperation(context, mod))
        }
    }

    @Test
    fun checkoutDoesNotActivateClientSide_OnlyServerStatusUnlocks_AndMultiDeviceRecoveryRestoresData() = runTest {
        var serverApproved = false

        val fakeTransport = object : FakeSupabaseTransport() {
            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-1",
                        localUserId = account.localUserId,
                        accountStatus = if (serverApproved) AccountStatus.ACTIVE else AccountStatus.PENDING_PAYMENT,
                        canWrite = serverApproved,
                        trialStartedAt = account.trialStartedAt,
                        trialEndsAt = account.trialEndsAt,
                        accessUntil = System.currentTimeMillis() + 30L * oneDayMs,
                        activePlanName = if (serverApproved) "الاشتراك الشهري" else "",
                        serverNow = System.currentTimeMillis()
                    )
                )
            }

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> {
                return TransportCallResult.Success(
                    RecoveredCloudData(
                        found = true,
                        workers = listOf(
                            JSONObject()
                                .put("local_worker_key", "خالد المقطري")
                                .put("employee_name", "خالد المقطري")
                                .put("work_mode", "MONTHLY")
                                .put("monthly_salary", 120000.0)
                                .put("currency", "ريال يمني")
                                .put("standard_spending_amount", 2000.0)
                                .put("opening_balance", 0.0)
                                .put("start_work_date", 1700000000000L)
                                .put("is_work_paused", false)
                                .put("is_spending_deducted_from_salary", true)
                        ),
                        transactions = listOf(
                            JSONObject()
                                .put("client_uuid", "11111111-1111-1111-1111-111111111111")
                                .put("local_worker_key", "خالد المقطري")
                                .put("type", "SPENDING")
                                .put("amount", 1500.0)
                                .put("tx_timestamp", 1700001000000L)
                                .put("voice_text", "مستعادة")
                                .put("piece_quantity", 0.0)
                                .put("piece_unit_price", 0.0)
                        )
                    )
                )
            }
        }
        SyncManager.setTestHooks(testTransport = fakeTransport)

        // 1. Checkout creates PENDING only -> writes remain locked!
        val checkout = SyncManager.initiateCheckoutPayment(context, "plan-1", "STRIPE")
        assertTrue(checkout is TransportCallResult.Success)
        val afterCheckout = SyncManager.getAccountDirect(context)!!
        assertEquals(AccountStatus.PENDING_PAYMENT, afterCheckout.accountStatus)
        assertFalse(SyncManager.canPerformWriteOperation(context, afterCheckout))

        // 2. Server webhook marks PAID -> refresh unlocks account automatically
        serverApproved = true
        val refreshed = SyncManager.refreshStatusFromServer(context)!!
        assertEquals(AccountStatus.ACTIVE, refreshed.accountStatus)
        assertTrue(SyncManager.canPerformWriteOperation(context, refreshed))

        // 3. Multi-device recovery restores remote workers and transactions into local Room DB
        val signInRes = SyncManager.signInCloudCredentials(context, "khalid@example.com", "secret123")
        assertTrue(signInRes is AuthActionResult.Success)
        assertEquals(1, (signInRes as AuthActionResult.Success).recoveredWorkersCount)

        val recoveredDb = AppDatabase.getDatabaseForUser(context, "خالد المقطري")
        val recoveredSettings = recoveredDb.salaryDao().getSalarySettingsDirect()
        val recoveredTxs = recoveredDb.transactionDao().getAllTransactionsDirect()
        assertEquals("خالد المقطري", recoveredSettings?.employeeName)
        assertEquals(1, recoveredTxs.size)
        assertEquals(1500.0, recoveredTxs.first().amount, 0.01)
    }

    @Test
    fun endToEndManualTransferWhatsAppReceiptAndAdminReviewScenario() = runTest {
        var fakeWallMs = 1_750_000_000_000L
        var fakeElapsedMs = 20_000L
        var online = true
        var serverStatus = AccountStatus.TRIAL
        var serverCanWrite = true
        var serverAccessUntil = fakeWallMs + 30L * oneDayMs
        var serverWhatsapp = "967778383570"
        var serverActivePlan = ""
        val serverPayments = mutableListOf<ServerPaymentDto>()
        val syncedPaymentEventIds = linkedSetOf<String>()

        val transport = object : FakeSupabaseTransport() {
            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> {
                if (!online) return TransportCallResult.NetworkError("Offline")
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-e2e",
                        localUserId = account.localUserId,
                        displayName = account.displayName,
                        phone = account.phone,
                        accountStatus = serverStatus,
                        canWrite = serverCanWrite,
                        trialStartedAt = account.trialStartedAt,
                        trialEndsAt = account.trialEndsAt,
                        accessUntil = serverAccessUntil,
                        adminWhatsappNumber = serverWhatsapp,
                        activePlanName = serverActivePlan,
                        recentPayments = serverPayments.toList(),
                        serverNow = fakeWallMs
                    )
                )
            }

            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> {
                if (!online) return TransportCallResult.NetworkError("Offline")
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-e2e",
                        localUserId = account.localUserId,
                        displayName = account.displayName,
                        phone = account.phone,
                        accountStatus = serverStatus,
                        canWrite = serverCanWrite,
                        trialStartedAt = account.trialStartedAt,
                        trialEndsAt = account.trialEndsAt,
                        accessUntil = serverAccessUntil,
                        adminWhatsappNumber = serverWhatsapp,
                        activePlanName = serverActivePlan,
                        recentPayments = serverPayments.toList(),
                        serverNow = fakeWallMs
                    )
                )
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
                if (!online) return TransportCallResult.NetworkError("Offline")
                val amount = if (billingPeriod == "YEARLY") 39.99 else 4.99
                val existing = serverPayments.indexOfFirst { it.clientUuid == clientUuid }
                val dto = ServerPaymentDto(
                    id = "srv_$clientUuid",
                    clientUuid = clientUuid,
                    planName = if (billingPeriod == "YEARLY") "الاشتراك السنوي" else "الاشتراك الشهري",
                    billingPeriod = billingPeriod,
                    amount = amount,
                    currency = "USD",
                    status = PaymentStatus.PENDING_REVIEW,
                    provider = "MANUAL_TRANSFER",
                    transferReference = transferReference,
                    userNote = userNote,
                    paidAt = null,
                    createdAt = fakeWallMs,
                    failureReason = ""
                )
                if (existing >= 0) serverPayments[existing] = dto else serverPayments.add(0, dto)
                return TransportCallResult.Success(ManualPaymentRpcResult(dto.id, clientUuid, PaymentStatus.PENDING_REVIEW, amount, "USD"))
            }

            override suspend fun processSyncBatch(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                events: List<SyncQueueItemEntity>
            ): TransportCallResult<ServerAccountStatus> {
                if (!online) return TransportCallResult.NetworkError("Offline")
                events.forEach { ev ->
                    if (ev.entityType == "PAYMENT_REQUEST" && syncedPaymentEventIds.add(ev.eventId)) {
                        val p = JSONObject(ev.payloadJson)
                        val cuuid = p.optString("client_uuid", ev.eventId)
                        if (serverPayments.none { it.clientUuid == cuuid }) {
                            serverPayments.add(
                                0,
                                ServerPaymentDto(
                                    id = "srv_$cuuid",
                                    clientUuid = cuuid,
                                    planName = p.optString("plan_name"),
                                    billingPeriod = p.optString("billing_period", "MONTHLY"),
                                    amount = p.optDouble("amount", 0.0),
                                    currency = p.optString("currency", "USD"),
                                    status = PaymentStatus.PENDING_REVIEW,
                                    provider = "MANUAL_TRANSFER",
                                    transferReference = p.optString("transfer_reference"),
                                    userNote = p.optString("user_note"),
                                    paidAt = null,
                                    createdAt = ev.createdAt,
                                    failureReason = ""
                                )
                            )
                        }
                    }
                }
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-e2e",
                        localUserId = account.localUserId,
                        accountStatus = serverStatus,
                        canWrite = serverCanWrite,
                        trialStartedAt = account.trialStartedAt,
                        trialEndsAt = account.trialEndsAt,
                        accessUntil = serverAccessUntil,
                        adminWhatsappNumber = serverWhatsapp,
                        activePlanName = serverActivePlan,
                        recentPayments = serverPayments.toList(),
                        serverNow = fakeWallMs,
                        ackedEventIds = events.map { it.eventId }.toSet()
                    )
                )
            }
        }
        SyncManager.setTestHooks(testTransport = transport, wallClock = { fakeWallMs }, elapsedClock = { fakeElapsedMs })

        // 1-2. New user registers offline, enters data, receives 30-day trial
        val initAccount = SyncManager.ensureInitializedOffline(context)
        assertEquals(AccountStatus.TRIAL, SyncManager.evaluateEffectiveLocalAccess(context, initAccount))
        SyncManager.updateProfileIdentity(context, "علي الوصابي", "777000111")
        SyncManager.enqueueTransaction(context, "علي الوصابي", Transaction(type = "SPENDING", amount = 2000.0))
        val activeAfterOp = SyncManager.getAccountDirect(context)!!
        assertTrue(SyncManager.canPerformWriteOperation(context, activeAfterOp))

        // 3-4. Trial expires -> write blocked while data stays intact
        fakeWallMs += 35L * oneDayMs
        fakeElapsedMs += 35L * oneDayMs
        serverStatus = AccountStatus.EXPIRED
        serverCanWrite = false
        serverAccessUntil = fakeWallMs - oneDayMs
        val expiredAcc = SyncManager.refreshStatusFromServer(context)!!
        assertEquals(AccountStatus.EXPIRED, SyncManager.evaluateEffectiveLocalAccess(context, expiredAcc))
        assertFalse(SyncManager.canPerformWriteOperation(context, expiredAcc))

        // 5-6. User selects Monthly plan, enters transfer ref & note, prepares WhatsApp URL -> remains PENDING_REVIEW!
        val monthlyPlan = CachedPlanEntity("p-m", "monthly_pro", "الاشتراك الشهري", "", "MONTHLY", 4.99, "USD", durationDays = 30, discountPercent = 0.0)
        val monthlySubmit = SyncManager.submitManualPaymentRequest(context, monthlyPlan, "HW-998811", "حوالة من الكريمي")
        assertFalse(monthlySubmit.queuedOffline)
        assertTrue(monthlySubmit.whatsAppUrl.startsWith("https://wa.me/967778383570?text="))
        val decodedMsg = android.net.Uri.decode(monthlySubmit.whatsAppUrl)
        assertTrue(decodedMsg.contains("علي الوصابي"))
        assertTrue(decodedMsg.contains("شهري"))
        assertTrue(decodedMsg.contains("4.99 USD"))
        assertTrue(decodedMsg.contains("HW-998811"))
        assertTrue(decodedMsg.contains("صورة إيصال الدفع"))

        // Critically: clicking WhatsApp NEVER activates account!
        val stillExpired = SyncManager.getAccountDirect(context)!!
        assertEquals(AccountStatus.EXPIRED, SyncManager.evaluateEffectiveLocalAccess(context, stillExpired))
        assertFalse(SyncManager.canPerformWriteOperation(context, stillExpired))
        assertEquals(PaymentStatus.PENDING_REVIEW, serverPayments.first().status)

        // 7-8. Admin approves monthly payment on server -> user refreshes -> ACTIVE!
        serverPayments[0] = serverPayments[0].copy(status = PaymentStatus.APPROVED, paidAt = fakeWallMs)
        serverStatus = AccountStatus.ACTIVE
        serverCanWrite = true
        serverAccessUntil = fakeWallMs + 30L * oneDayMs
        serverActivePlan = "الاشتراك الشهري"
        val activatedAcc = SyncManager.refreshStatusFromServer(context)!!
        assertEquals(AccountStatus.ACTIVE, SyncManager.evaluateEffectiveLocalAccess(context, activatedAcc))
        assertTrue(SyncManager.canPerformWriteOperation(context, activatedAcc))
        assertEquals(PaymentStatus.APPROVED, SyncDatabase.getInstance(context).syncDao().getPaymentsDirect().first().status)

        // 9. Admin rejects a second invalid request -> REJECTED + reason shown
        val badSubmit = SyncManager.submitManualPaymentRequest(context, monthlyPlan, "HW-000", "")
        serverPayments[0] = serverPayments[0].copy(status = PaymentStatus.REJECTED, failureReason = "رقم الحوالة غير صحيح")
        SyncManager.refreshStatusFromServer(context)
        val rejectedLocal = SyncDatabase.getInstance(context).syncDao().getPaymentsDirect().first { it.clientUuid == badSubmit.payment.clientUuid }
        assertEquals(PaymentStatus.REJECTED, rejectedLocal.status)
        assertEquals("رقم الحوالة غير صحيح", rejectedLocal.failureReason)

        // 10. Admin suspends & reopens user
        serverStatus = AccountStatus.SUSPENDED
        serverCanWrite = false
        val suspendedAcc = SyncManager.refreshStatusFromServer(context)!!
        assertFalse(SyncManager.canPerformWriteOperation(context, suspendedAcc))

        serverStatus = AccountStatus.ACTIVE
        serverCanWrite = true
        val reopenedAcc = SyncManager.refreshStatusFromServer(context)!!
        assertTrue(SyncManager.canPerformWriteOperation(context, reopenedAcc))

        // 11-12. Offline Yearly plan submission queues cleanly and syncs once online with zero duplicates
        online = false
        val yearlyPlan = CachedPlanEntity("p-y", "yearly_pro", "الاشتراك السنوي", "", "YEARLY", 39.99, "USD", durationDays = 365, discountPercent = 0.0)
        val offlineYearly = SyncManager.submitManualPaymentRequest(context, yearlyPlan, "HW-OFFLINE-77", "حوالة أوفلاين")
        assertTrue(offlineYearly.queuedOffline)
        assertTrue(offlineYearly.whatsAppUrl.startsWith("https://wa.me/967778383570?text="))
        assertTrue(SyncDatabase.getInstance(context).syncDao().getPaymentsDirect().any { it.clientUuid == offlineYearly.payment.clientUuid && !it.isSyncedToServer })

        // Back online -> syncNow sends offline request idempotently
        online = true
        val syncRes = SyncManager.syncNow(context)
        assertTrue(syncRes is SyncRunResult.Success)
        assertEquals(1, serverPayments.count { it.clientUuid == offlineYearly.payment.clientUuid })

        // 13. Admin updates WhatsApp number remotely without app update
        serverWhatsapp = "+967 771122334"
        val updatedWaAcc = SyncManager.refreshStatusFromServer(context)!!
        assertEquals("967771122334", updatedWaAcc.adminWhatsappNumber)
        val newWaUrl = SyncManager.buildWhatsAppSupportUrl(updatedWaAcc)
        assertTrue(newWaUrl.startsWith("https://wa.me/967771122334?text="))
    }
}

open class FakeSupabaseTransport : SupabaseTransport {
    override fun isConfigured(): Boolean = true
    override fun getSavedSession(context: Context): SupabaseSession? =
        SupabaseSession("tok", "ref", "auth-uid-1", System.currentTimeMillis() + 3600_000L, isAnonymous = false)
    override fun clearSession(context: Context) {}

    override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
        TransportCallResult.Success(getSavedSession(context)!!)

    override suspend fun signUpWithCredentials(
        context: Context, emailOrPhone: String, password: String, displayName: String, phone: String
    ): TransportCallResult<SupabaseSession> = TransportCallResult.Success(getSavedSession(context)!!)

    override suspend fun signInWithCredentials(
        context: Context, emailOrPhone: String, password: String
    ): TransportCallResult<SupabaseSession> = TransportCallResult.Success(getSavedSession(context)!!)

    override suspend fun sendPhoneOtp(
        context: Context,
        phoneE164: String,
        createUser: Boolean
    ): TransportCallResult<Boolean> = TransportCallResult.Success(true)

    override suspend fun verifyPhoneOtp(
        context: Context,
        phoneE164: String,
        otpCode: String
    ): TransportCallResult<SupabaseSession> {
        val base = getSavedSession(context)!!
        return TransportCallResult.Success(base.copy(phone = phoneE164))
    }

    override suspend fun completePhoneOtpUserProfile(
        context: Context,
        session: SupabaseSession,
        phoneE164: String,
        password: String,
        displayName: String,
        referredByCode: String
    ): TransportCallResult<SupabaseSession> = TransportCallResult.Success(session.copy(phone = phoneE164))

    override suspend fun resolveOAuthSessionFromTokens(
        context: Context,
        accessToken: String,
        refreshToken: String,
        expiresInSeconds: Long
    ): TransportCallResult<com.example.sync.ResolvedOAuthSession> {
        val claims = com.example.sync.SupabaseClient.decodeJwtClaims(accessToken)
        val userId = claims?.optString("sub", "")?.trim().orEmpty().ifBlank { "auth-uid-1" }
        val email = claims?.optString("email", "")?.trim()?.lowercase().orEmpty().ifBlank { "oauth@example.com" }
        val displayName = claims?.optJSONObject("user_metadata")?.optString("full_name", "")?.trim().orEmpty()
        val session = SupabaseSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            userId = userId,
            expiresAtMs = System.currentTimeMillis() + expiresInSeconds * 1000L,
            isAnonymous = false,
            email = email
        )
        com.example.sync.SupabaseClient.saveSession(context, session)
        return TransportCallResult.Success(
            com.example.sync.ResolvedOAuthSession(session = session, displayName = displayName)
        )
    }

    override suspend fun bootstrapOfflineAccount(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        firstInstall: LocalInstallEventEntity?
    ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
        ServerAccountStatus(
            profileId = "prof-1",
            localUserId = account.localUserId,
            accountStatus = account.accountStatus,
            canWrite = true,
            trialStartedAt = account.trialStartedAt,
            trialEndsAt = account.trialEndsAt,
            accessUntil = account.accessUntil,
            serverNow = System.currentTimeMillis()
        )
    )

    override suspend fun processSyncBatch(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        events: List<SyncQueueItemEntity>
    ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
        ServerAccountStatus(
            profileId = "prof-1",
            localUserId = account.localUserId,
            accountStatus = account.accountStatus,
            canWrite = true,
            trialStartedAt = account.trialStartedAt,
            trialEndsAt = account.trialEndsAt,
            accessUntil = account.accessUntil,
            serverNow = System.currentTimeMillis(),
            ackedEventIds = events.map { it.eventId }.toSet()
        )
    )

    override suspend fun fetchAccountStatus(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity
    ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
        ServerAccountStatus(
            profileId = "prof-1",
            localUserId = account.localUserId,
            accountStatus = account.accountStatus,
            canWrite = true,
            trialStartedAt = account.trialStartedAt,
            trialEndsAt = account.trialEndsAt,
            accessUntil = account.accessUntil,
            serverNow = System.currentTimeMillis()
        )
    )

    override suspend fun pullUserCloudData(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<RecoveredCloudData> = TransportCallResult.Success(RecoveredCloudData(found = false))

    override suspend fun createCheckoutPayment(
        context: Context,
        session: SupabaseSession,
        planId: String,
        provider: String
    ): TransportCallResult<CheckoutInitResult> = TransportCallResult.Success(
        CheckoutInitResult("pay-1", planId, "Monthly", 4.99, "USD", "PENDING", provider)
    )

    override suspend fun submitManualPaymentRequest(
        context: Context,
        session: SupabaseSession,
        clientUuid: String,
        planId: String?,
        planCode: String,
        billingPeriod: String,
        transferReference: String,
        userNote: String
    ): TransportCallResult<ManualPaymentRpcResult> = TransportCallResult.Success(
        ManualPaymentRpcResult("pay-$clientUuid", clientUuid, PaymentStatus.PENDING_REVIEW, 4.99, "USD")
    )

    override suspend fun checkProfileIsAdmin(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<Boolean> = TransportCallResult.Success(false)

    override suspend fun adminGetDashboardSnapshot(
        context: Context,
        session: SupabaseSession,
        paymentsLimit: Int,
        paymentsOffset: Int,
        actionsLimit: Int,
        actionsOffset: Int
    ): TransportCallResult<AdminDashboardSnapshot> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)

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
    ): TransportCallResult<Boolean> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)

    override suspend fun adminManualActivateSubscription(
        context: Context,
        session: SupabaseSession,
        userId: String,
        planId: String?,
        customDays: Int?,
        reason: String
    ): TransportCallResult<Boolean> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)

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
    ): TransportCallResult<Boolean> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)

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
    ): TransportCallResult<Boolean> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)

    override suspend fun adminReviewPayment(
        context: Context,
        session: SupabaseSession,
        paymentId: String,
        decision: String,
        customDays: Int?,
        customExpiresAtMs: Long?,
        rejectionReason: String
    ): TransportCallResult<Boolean> = TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)
}
