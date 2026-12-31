package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AccountStatus
import com.example.sync.AdminDashboardSnapshot
import com.example.sync.CheckoutInitResult
import com.example.sync.CloseWorkerPeriodResult
import com.example.sync.DeviceMetadata
import com.example.sync.LicenseSecurityManager
import com.example.sync.LocalAccountEntity
import com.example.sync.LocalInstallEventEntity
import com.example.sync.ManualPaymentRpcResult
import com.example.sync.RecoveredCloudData
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseSession
import com.example.sync.SupabaseTransport
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.SyncQueueItemEntity
import com.example.sync.SyncRunResult
import com.example.sync.TransportCallResult
import com.example.util.AccountClosure
import com.example.util.AccountClosureGuard
import com.example.util.ClosureGuardResult
import com.example.util.ConfigurableTrialPolicy
import com.example.util.SalaryCalculationEngine
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PeriodClosureSyncBarrierAndCompatTest {

    private lateinit var context: Context
    private val verifiedLocalUserId = "11111111-1111-4111-8111-111111111111"
    private val otherLocalUserId = "22222222-2222-4222-8222-222222222222"
    private val supabaseUid = "33333333-3333-4333-8333-333333333333"
    private val fakeSession = SupabaseSession(
        accessToken = "tok-test",
        refreshToken = "ref-test",
        userId = supabaseUid,
        email = "owner@example.com",
        expiresAtMs = 4_000_000_000_000L,
        isAnonymous = false
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        LicenseSecurityManager.clearForTests(context)
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @After
    fun tearDown() {
        WorkManager.getInstance(context).cancelAllWork()
        SyncManager.resetTestHooks()
        LicenseSecurityManager.clearForTests(context)
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    private fun dateMs(year: Int, month1Based: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, month1Based - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun serverOkStatus(
        localUserId: String = verifiedLocalUserId,
        ackedIds: Set<String> = emptySet(),
        nowMs: Long = 1_765_000_000_000L
    ) = ServerAccountStatus(
        found = true,
        localUserId = localUserId,
        accountStatus = AccountStatus.ACTIVE,
        canWrite = true,
        trialStartedAt = nowMs - 86_400_000L,
        trialEndsAt = nowMs + 5 * 86_400_000L,
        accessUntil = nowMs + 30 * 86_400_000L,
        trialOperationsLimit = 20,
        serverNow = nowMs,
        ackedEventIds = ackedIds
    )

    private fun fakeTransport(
        onProcessBatch: (List<SyncQueueItemEntity>) -> TransportCallResult<ServerAccountStatus> = { events ->
            TransportCallResult.Success(serverOkStatus(ackedIds = events.map { it.eventId }.toSet()))
        },
        onCloseWorkerPeriod: (String, String, Long, Long, Double, Double, JSONObject) -> TransportCallResult<CloseWorkerPeriodResult> = { _, closeUuid, _, _, _, _, _ ->
            TransportCallResult.Success(CloseWorkerPeriodResult(closeUuid = closeUuid, alreadyClosed = false))
        },
        onPull: () -> TransportCallResult<RecoveredCloudData> = {
            TransportCallResult.Success(RecoveredCloudData(found = true))
        }
    ): SupabaseTransport = object : SupabaseTransport {
        override fun isConfigured(): Boolean = true
        override fun getSavedSession(context: Context): SupabaseSession? = fakeSession
        override fun clearSession(context: Context) {}
        override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> = TransportCallResult.Success(fakeSession)
        override suspend fun signUpWithCredentials(context: Context, emailOrPhone: String, password: String, displayName: String, phone: String) = TransportCallResult.NotConfigured
        override suspend fun signInWithCredentials(context: Context, emailOrPhone: String, password: String) = TransportCallResult.NotConfigured
        override suspend fun bootstrapOfflineAccount(context: Context, session: SupabaseSession, account: LocalAccountEntity, device: DeviceMetadata, firstInstall: LocalInstallEventEntity?) =
            TransportCallResult.Success(serverOkStatus(localUserId = account.localUserId))
        override suspend fun processSyncBatch(context: Context, session: SupabaseSession, account: LocalAccountEntity, device: DeviceMetadata, events: List<SyncQueueItemEntity>) =
            onProcessBatch(events)
        override suspend fun fetchAccountStatus(context: Context, session: SupabaseSession, account: LocalAccountEntity) =
            TransportCallResult.Success(serverOkStatus(localUserId = account.localUserId))
        override suspend fun pullUserCloudData(context: Context, session: SupabaseSession) = onPull()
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
        ) = onCloseWorkerPeriod(localWorkerKey, closeUuid, periodStartMs, periodEndMs, openingBalance, closingBalance, snapshotJson)
        override suspend fun createCheckoutPayment(context: Context, session: SupabaseSession, planId: String, provider: String) = TransportCallResult.NotConfigured
        override suspend fun submitManualPaymentRequest(context: Context, session: SupabaseSession, clientUuid: String, planId: String?, planCode: String, billingPeriod: String, transferReference: String, userNote: String) = TransportCallResult.NotConfigured
        override suspend fun checkProfileIsAdmin(context: Context, session: SupabaseSession) = TransportCallResult.Success(false)
        override suspend fun adminGetDashboardSnapshot(context: Context, session: SupabaseSession, paymentsLimit: Int, paymentsOffset: Int, actionsLimit: Int, actionsOffset: Int) = TransportCallResult.NotConfigured
        override suspend fun adminUpdateUserAccess(context: Context, session: SupabaseSession, userId: String, accountStatus: String, accessUntilMs: Long?, trialOperationsLimit: Int?, graceDays: Int, adminNote: String, reason: String) = TransportCallResult.NotConfigured
        override suspend fun adminManualActivateSubscription(context: Context, session: SupabaseSession, userId: String, planId: String?, customDays: Int?, reason: String) = TransportCallResult.NotConfigured
        override suspend fun adminManagePlan(context: Context, session: SupabaseSession, id: String?, code: String, name: String, description: String, billingPeriod: String, price: Double, currency: String, durationDays: Int, discountPercent: Double, isActive: Boolean, currencyName: String, currencySymbol: String) = TransportCallResult.NotConfigured
        override suspend fun adminUpdateTrialConfig(context: Context, session: SupabaseSession, trialMode: String, defaultTrialDays: Int, defaultOperationsLimit: Int, startTrigger: String, defaultGraceDays: Int, supportContact: String, adminWhatsappNumber: String, transferInstructions: String) = TransportCallResult.NotConfigured
        override suspend fun adminReviewPayment(context: Context, session: SupabaseSession, paymentId: String, decision: String, customDays: Int?, customExpiresAtMs: Long?, rejectionReason: String) = TransportCallResult.NotConfigured
    }

    private suspend fun seedVerifiedAccount(nowMs: Long): LocalAccountEntity {
        val acc = LocalAccountEntity(
            localUserId = verifiedLocalUserId,
            supabaseUserId = supabaseUid,
            deviceId = "dev-test-1",
            displayName = "Owner",
            accountStatus = AccountStatus.ACTIVE,
            trialStartedAt = nowMs - 86_400_000L,
            trialEndsAt = nowMs + 5 * 86_400_000L,
            accessUntil = nowMs + 30 * 86_400_000L,
            trialOperationsLimit = 20,
            canWrite = true,
            isAuthenticatedUser = true,
            accountLinked = true,
            appVersion = "1.3.3",
            createdAt = nowMs - 86_400_000L
        )
        SyncDatabase.getInstance(context).syncDao().upsertAccount(acc)
        return acc
    }

    @Test
    fun trialFallbacksMatchLiveSupabaseSettings() {
        val policy = ConfigurableTrialPolicy()
        assertEquals(5, policy.trialDurationDays)
        assertEquals(20, policy.trialOperationsLimit)
        assertEquals(1, policy.individualMaxWorkers)
        assertEquals(3, policy.enterpriseMaxWorkers)
        assertEquals(5L, SyncManager.DEFAULT_TRIAL_DAYS)
        assertEquals(20, SyncManager.DEFAULT_TRIAL_OPS_LIMIT)

        val parsedEmpty = ConfigurableTrialPolicy.fromJson(JSONObject())
        assertEquals(5, parsedEmpty.trialDurationDays)
        assertEquals(20, parsedEmpty.trialOperationsLimit)
    }

    @Test
    fun deterministicClosureUuid_dependsOnAccountWorkerAndPeriod_andRejectsLocalOwner() {
        val start1 = dateMs(2026, 12, 1, 0, 0)
        val end1 = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 15))
        val end2 = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 20))

        val uuidA = AccountClosureGuard.deterministicClosureUuid(verifiedLocalUserId, "Ali", start1, end1)
        // Case-insensitive worker key across two devices for the same verified account matches exactly
        assertEquals(uuidA, AccountClosureGuard.deterministicClosureUuid(verifiedLocalUserId, "ali", start1, end1))
        assertEquals(uuidA, UUID.fromString(uuidA).toString())

        // Changing account, worker, start, or end produces a distinct UUID
        assertNotEquals(uuidA, AccountClosureGuard.deterministicClosureUuid(otherLocalUserId, "ali", start1, end1))
        assertNotEquals(uuidA, AccountClosureGuard.deterministicClosureUuid(verifiedLocalUserId, "omar", start1, end1))
        assertNotEquals(uuidA, AccountClosureGuard.deterministicClosureUuid(verifiedLocalUserId, "ali", start1 + 86_400_000L, end1))
        assertNotEquals(uuidA, AccountClosureGuard.deterministicClosureUuid(verifiedLocalUserId, "ali", start1, end2))

        // Must NEVER allow generic "local-owner"
        var threw = false
        try {
            AccountClosureGuard.deterministicClosureUuid("local-owner", "ali", start1, end1)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Generic 'local-owner' must be rejected for closure UUID", threw)
    }

    @Test
    fun strictPerWorkerBarrier_blocksPostClosureEventsWhileOffline_andUnblocksAfterAlreadyClosed() = runTest {
        var nowMs = 1_765_000_000_000L
        val sentBatchEventUuids = mutableListOf<String>()
        val sentClosureUuids = mutableListOf<String>()
        var failClosureWithNetwork = true
        var serverAlreadyClosed = false
        val stepOrder = mutableListOf<String>()

        SyncManager.setTestHooks(
            testTransport = fakeTransport(
                onProcessBatch = { events ->
                    events.forEach { ev ->
                        assertNotEquals("ACCOUNT_CLOSURE must NEVER enter process_sync_batch", "ACCOUNT_CLOSURE", ev.entityType)
                        if (ev.entityType == "TRANSACTION") {
                            assertTrue("txPayload must include locked_closure_uuid (V-003)", ev.payloadJson.contains("locked_closure_uuid"))
                        }
                        val clientUuid = try {
                            JSONObject(ev.payloadJson).optString("client_uuid", ev.eventId).ifBlank { ev.eventId }
                        } catch (_: Exception) {
                            ev.eventId
                        }
                        sentBatchEventUuids.add(clientUuid)
                        stepOrder.add("BATCH:${ev.localEntityKey}:${ev.entityType}")
                    }
                    TransportCallResult.Success(serverOkStatus(ackedIds = events.map { it.eventId }.toSet(), nowMs = nowMs))
                },
                onCloseWorkerPeriod = { workerKey, closeUuid, _, _, _, _, _ ->
                    stepOrder.add("CLOSE:$workerKey")
                    sentClosureUuids.add(closeUuid)
                    if (failClosureWithNetwork) {
                        TransportCallResult.NetworkError("offline")
                    } else {
                        TransportCallResult.Success(CloseWorkerPeriodResult(closeUuid = closeUuid, alreadyClosed = serverAlreadyClosed))
                    }
                }
            ),
            wallClock = { nowMs },
            elapsedClock = { 50_000L },
            isOnline = { true }
        )

        seedVerifiedAccount(nowMs)
        val startMs = dateMs(2026, 12, 1, 0, 0)
        val endMs = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 15))
        val closeUuid = AccountClosureGuard.deterministicClosureUuid(verifiedLocalUserId, "ali", startMs, endMs)

        // Worker "ali": pre-closure tx -> closure (fails offline) -> post-closure tx
        val preTx = Transaction(type = "SPENDING", amount = 2_000.0, timestamp = dateMs(2026, 12, 10), clientUuid = "tx-pre-ali")
        SyncManager.enqueueTransaction(context, "ali", preTx, countUsage = false)
        SyncManager.enqueueAccountClosure(
            context,
            "ali",
            AccountClosure(
                clientUuid = closeUuid,
                workerKey = "ali",
                periodStartMs = startMs,
                periodEndMs = endMs,
                netBalanceCarriedForward = 50_000.0,
                openingBalance = 1_000.0,
                currency = "ريال يمني",
                workMode = "MONTHLY",
                settlementTxUuid = closeUuid,
                closedByUserId = verifiedLocalUserId,
                syncState = "PENDING"
            ),
            isLocalOnly = false
        )
        val postTx = Transaction(type = "DRAW", amount = 5_000.0, timestamp = dateMs(2026, 12, 18), clientUuid = "tx-post-ali")
        SyncManager.enqueueTransaction(context, "ali", postTx, countUsage = false)

        // Unrelated worker "omar" should NOT be blocked by ali's pending closure!
        val omarTx = Transaction(type = "SPENDING", amount = 1_000.0, timestamp = dateMs(2026, 12, 18), clientUuid = "tx-omar")
        SyncManager.enqueueTransaction(context, "omar", omarTx, countUsage = false)

        // Run #1: pre-closure ali + omar go through; closure fails offline; post-closure ali MUST stay blocked!
        val run1 = SyncManager.syncNow(context)
        assertTrue(run1 is SyncRunResult.RetryLater)
        assertTrue("omar's tx should sync despite ali's blocked closure", sentBatchEventUuids.contains("tx-omar"))
        assertTrue("ali's pre-closure tx must sync before closure", sentBatchEventUuids.contains("tx-pre-ali"))
        assertFalse("ali's post-closure tx MUST NOT bypass pending closure", sentBatchEventUuids.contains("tx-post-ali"))
        assertEquals(listOf(closeUuid), sentClosureUuids)

        // Run #2 (still inside closure backoff window): post-closure ali MUST STILL remain blocked!
        nowMs += 5_000L
        SyncManager.syncNow(context)
        assertFalse("ali's post-closure tx MUST remain blocked during closure retry backoff", sentBatchEventUuids.contains("tx-post-ali"))

        // Run #3 (after backoff, server replies already_closed: true with same close_uuid):
        // barrier lifts and ali's post-closure tx finally dispatches!
        nowMs += 60_000L
        failClosureWithNetwork = false
        serverAlreadyClosed = true
        val run3 = SyncManager.syncNow(context)
        assertTrue(run3 is SyncRunResult.Success)
        assertTrue("ali's post-closure tx must sync once close_worker_period succeeds", sentBatchEventUuids.contains("tx-post-ali"))
        assertEquals(listOf(closeUuid, closeUuid), sentClosureUuids)

        // Verify strict ordering: pre-ali -> close:ali -> post-ali
        val preIdx = stepOrder.indexOf("BATCH:ali:TRANSACTION")
        val closeIdx = stepOrder.indexOfLast { it == "CLOSE:ali" }
        val postIdx = stepOrder.lastIndexOf("BATCH:ali:TRANSACTION")
        assertTrue(preIdx >= 0 && closeIdx > preIdx && postIdx > closeIdx)
    }

    @Test
    fun openingBaseline_belongsToClosedPeriod_andNeverDoubleCountsAfterClosure() {
        val startMs = dateMs(2026, 12, 1, 0, 0)
        val cutoffMs = dateMs(2026, 12, 15, 12, 0)
        val settings = SalarySettings(
            employeeName = "علي",
            workMode = "MONTHLY",
            monthlySalary = 300_000.0, // 10,000 / day
            openingBalance = 1_000.0,
            startWorkDate = startMs
        )
        val tx1 = Transaction(type = "SPENDING", amount = 5_000.0, timestamp = dateMs(2026, 12, 5), clientUuid = "tx-1")
        val plan1 = SalaryCalculationEngine.computeSettlementPlan(settings, listOf(tx1), emptyList(), emptyList(), cutoffMs)

        // Baseline belongs to START of closed period with pre-closure opening balance 1,000
        assertNotEquals(null, plan1.openingBaselineTxToInsert)
        assertEquals("OPENING_BALANCE", plan1.openingBaselineTxToInsert!!.type)
        assertEquals(1_000.0, plan1.openingBaselineTxToInsert!!.amount, 0.01)
        assertEquals(startMs, plan1.openingBaselineTxToInsert!!.timestamp)

        val closeUuid = AccountClosureGuard.deterministicClosureUuid(verifiedLocalUserId, "ali", plan1.priorStartMidnightMs, plan1.effectiveCutoffMs)
        val baselineUuid = AccountClosureGuard.deterministicOpeningBaselineUuid(verifiedLocalUserId, "ali", plan1.priorStartMidnightMs)
        val baselineTx = plan1.openingBaselineTxToInsert!!.copy(clientUuid = baselineUuid, lockedClosureUuid = closeUuid)
        val settlementTx = Transaction(
            type = "SETTLEMENT",
            amount = plan1.settlementAmount,
            timestamp = plan1.effectiveCutoffMs,
            clientUuid = closeUuid,
            lockedClosureUuid = closeUuid
        )

        // After closure: worker settings roll forward to plan1.settlementAmount; no second OPENING_BALANCE created
        val nextSettings = settings.copy(
            openingBalance = plan1.settlementAmount,
            startWorkDate = plan1.nextPeriodStartMs
        )
        val secondTx = Transaction(type = "DRAW", amount = 10_000.0, timestamp = dateMs(2026, 12, 18), clientUuid = "tx-2")
        val plan2 = SalaryCalculationEngine.computeSettlementPlan(
            nextSettings,
            listOf(baselineTx, tx1, settlementTx, secondTx),
            emptyList(),
            emptyList(),
            dateMs(2026, 12, 20)
        )
        assertEquals("Second closure must NOT create a second OPENING_BALANCE", null, plan2.openingBaselineTxToInsert)

        // Closed-period OPENING_BALANCE (1,000) and SETTLEMENT must never be double-counted in the new period balance
        // Period 2 = Dec 16..20 (5 days * 10,000 = 50,000) - draw 10,000 + carried net = plan1.settlementAmount + 40,000
        assertEquals(plan1.settlementAmount + 40_000.0, plan2.settlementAmount, 0.01)
    }

    @Test
    fun guestClosure_isNeverQueuedToSupabase_andPromotesAtomicallyOnVerifiedCloudLink() = runTest {
        val nowMs = 1_765_000_000_000L
        SyncManager.setTestHooks(wallClock = { nowMs }, elapsedClock = { 50_000L })

        val guestScope = SyncManager.localGuestClosureScope(context)
        assertTrue(guestScope.startsWith(AccountClosureGuard.LOCAL_GUEST_SCOPE_PREFIX))
        assertTrue(AccountClosureGuard.isLocalOnlyScope(guestScope))

        val startMs = dateMs(2026, 12, 1, 0, 0)
        val endMs = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 10))
        val guestCloseUuid = AccountClosureGuard.deterministicClosureUuid(guestScope, "default", startMs, endMs)

        val workerDb = AppDatabase.getDatabaseForUser(context, null)
        workerDb.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(employeeName = "سعيد", currency = "ريال يمني", workMode = "MONTHLY", startWorkDate = startMs)
        )
        val guestClosure = AccountClosure(
            clientUuid = guestCloseUuid,
            workerKey = "default",
            periodStartMs = startMs,
            periodEndMs = endMs,
            netBalanceCarriedForward = 12_000.0,
            settlementTxUuid = guestCloseUuid,
            closedByUserId = guestScope,
            syncState = AccountClosureGuard.SYNC_STATE_LOCAL_ONLY,
            isLocked = true
        )
        workerDb.accountClosureDao().insertIfAbsent(guestClosure.toEntity())
        workerDb.transactionDao().insertTransaction(
            Transaction(
                type = "SETTLEMENT",
                amount = 12_000.0,
                timestamp = endMs,
                clientUuid = guestCloseUuid,
                lockedClosureUuid = guestCloseUuid,
                syncState = "SYNCED"
            )
        )

        // Calling enqueueAccountClosure as guest MUST NOT enqueue anything
        SyncManager.enqueueAccountClosure(context, null, guestClosure, isLocalOnly = true)
        assertEquals(0, SyncDatabase.getInstance(context).syncDao().getAllQueueItemsDirect().size)

        // Now verify cloud account identity and promote
        val verifiedAcc = seedVerifiedAccount(nowMs)
        val promoted = SyncManager.promoteGuestClosuresAfterCloudLink(context, verifiedAcc)
        assertEquals(1, promoted)

        val expectedCloudUuid = AccountClosureGuard.deterministicClosureUuid(verifiedLocalUserId, "default", startMs, endMs)
        val localClosures = workerDb.accountClosureDao().getAllClosuresDirect()
        assertEquals(1, localClosures.size)
        assertEquals(expectedCloudUuid, localClosures.first().clientUuid)
        assertEquals(expectedCloudUuid, localClosures.first().settlementTxUuid)
        assertEquals(verifiedLocalUserId, localClosures.first().closedByUserId)

        val localSettlements = workerDb.transactionDao().getAllTransactionsDirect().filter { it.type == "SETTLEMENT" }
        assertEquals(1, localSettlements.size)
        assertEquals(expectedCloudUuid, localSettlements.first().clientUuid)

        val queue = SyncDatabase.getInstance(context).syncDao().getAllQueueItemsDirect()
        assertEquals(1, queue.size)
        assertEquals("ACCOUNT_CLOSURE", queue.first().entityType)
        assertEquals(expectedCloudUuid, queue.first().eventId)

        // Calling promote a second time is strictly idempotent
        assertEquals(0, SyncManager.promoteGuestClosuresAfterCloudLink(context, verifiedAcc))
        assertEquals(1, SyncDatabase.getInstance(context).syncDao().getAllQueueItemsDirect().size)
    }

    @Test
    fun pullUserCloudData_readsPeriodClosures_restoresHistoricalTxsWithoutLockedUuid_andProtectsReverseMutation() = runTest {
        val nowMs = 1_765_000_000_000L
        val startMs = dateMs(2026, 12, 1, 0, 0)
        val endMs = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 15))
        val closeUuid = AccountClosureGuard.deterministicClosureUuid(verifiedLocalUserId, "ali", startMs, endMs)

        // Live `period_closures` shape: close_uuid + snapshot jsonb + dedicated columns
        val liveClosureJson = JSONObject()
            .put("close_uuid", closeUuid)
            .put("local_worker_key", "ali")
            .put("period_start_ms", startMs)
            .put("period_end_ms", endMs)
            .put("opening_balance", 500.0)
            .put("closing_balance", 30_000.0)
            .put("currency", "ريال يمني")
            .put("work_mode", "MONTHLY")
            .put(
                "snapshot",
                JSONObject()
                    .put("earned_total", 40_000.0)
                    .put("spending_total", 5_000.0)
                    .put("draw_total", 5_500.0)
                    .put("note", "إقفال معتمد")
                    .put("closed_by_user_id", verifiedLocalUserId)
                    .put("closed_at_ms", endMs + 1000L)
            )
        // Verify model parses both live format AND legacy backup format
        val parsedLive = AccountClosure.fromJson(liveClosureJson)!!
        assertEquals(closeUuid, parsedLive.clientUuid)
        assertEquals(closeUuid, parsedLive.settlementTxUuid)
        assertEquals(30_000.0, parsedLive.netBalanceCarriedForward, 0.01)
        assertEquals(40_000.0, parsedLive.earnedTotal, 0.01)
        assertEquals("إقفال معتمد", parsedLive.note)
        assertEquals(500.0, parsedLive.openingBalance, 0.01)

        val legacyJson = JSONObject()
            .put("client_uuid", "legacy-cl-1")
            .put("local_worker_key", "ali")
            .put("period_start_ms", startMs)
            .put("period_end_ms", endMs)
            .put("net_balance_carried_forward", 19_000.0)
            .put("earned_total", 20_000.0)
            .put("spending_total", 1_000.0)
        val parsedLegacy = AccountClosure.fromJson(legacyJson)!!
        assertEquals("legacy-cl-1", parsedLegacy.clientUuid)
        assertEquals(19_000.0, parsedLegacy.netBalanceCarriedForward, 0.01)
        assertEquals(20_000.0, parsedLegacy.earnedTotal, 0.01)

        // Live historical transactions have NO `locked_closure_uuid` column!
        val historicalTx = JSONObject()
            .put("client_uuid", "hist-tx-1")
            .put("local_worker_key", "ali")
            .put("type", "SPENDING")
            .put("amount", 5_000.0)
            .put("timestamp", dateMs(2026, 12, 5))
            .put("is_deleted", false)
            .put("updated_at_ms", endMs)
        val serverSettlement = JSONObject()
            .put("client_uuid", closeUuid)
            .put("local_worker_key", "ali")
            .put("type", "SETTLEMENT")
            .put("amount", 30_000.0)
            .put("timestamp", endMs)
            .put("is_deleted", false)
            .put("updated_at_ms", endMs + 1000L)

        var returnMutatedAttempt = false
        SyncManager.setTestHooks(
            testTransport = fakeTransport(
                onPull = {
                    val txs = if (!returnMutatedAttempt) {
                        listOf(historicalTx, serverSettlement)
                    } else {
                        listOf(
                            JSONObject(historicalTx.toString()).put("amount", 999_999.0).put("updated_at_ms", nowMs + 9999L),
                            JSONObject(serverSettlement.toString()).put("is_deleted", true).put("updated_at_ms", nowMs + 9999L)
                        )
                    }
                    TransportCallResult.Success(
                        RecoveredCloudData(
                            found = true,
                            workers = listOf(
                                JSONObject()
                                    .put("local_worker_key", "ali")
                                    .put("employee_name", "علي")
                                    .put("monthly_salary", 300_000.0)
                                    .put("updated_at_ms", nowMs)
                            ),
                            transactions = txs,
                            accountClosures = listOf(liveClosureJson)
                        )
                    )
                }
            ),
            wallClock = { nowMs },
            elapsedClock = { 50_000L },
            isOnline = { true }
        )

        seedVerifiedAccount(nowMs)
        // First recovery: fresh device MUST import historical tx AND server SETTLEMENT even without locked_closure_uuid
        SyncManager.recoverCloudDataNow(context)
        val aliDb = AppDatabase.getDatabaseForUser(context, "ali")
        val afterFirst = aliDb.transactionDao().getAllTransactionsDirect()
        assertEquals(2, afterFirst.size)
        assertEquals(5_000.0, afterFirst.first { it.clientUuid == "hist-tx-1" }.amount, 0.01)
        assertEquals(closeUuid, afterFirst.first { it.type == "SETTLEMENT" }.clientUuid)
        assertEquals(1, aliDb.accountClosureDao().getAllClosuresDirect().size)

        // Second pull with mutated/deleted locked rows: local locked rows MUST be protected!
        returnMutatedAttempt = true
        SyncManager.recoverCloudDataNow(context)
        val afterSecond = aliDb.transactionDao().getAllTransactionsDirect()
        assertEquals(2, afterSecond.size)
        assertEquals(5_000.0, afterSecond.first { it.clientUuid == "hist-tx-1" }.amount, 0.01)
        assertFalse(afterSecond.first { it.type == "SETTLEMENT" }.isDeleted)
        assertTrue(
            AccountClosureGuard.canMutateTransaction(
                afterSecond.first { it.type == "SETTLEMENT" }.copy(lockedClosureUuid = null),
                null,
                listOf(parsedLive)
            ) is ClosureGuardResult.Blocked
        )
    }
}
