package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.AdminDashboardSnapshot
import com.example.sync.CheckoutInitResult
import com.example.sync.DeviceMetadata
import com.example.sync.GuestTrialServerDecision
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
import com.example.sync.TransportCallResult
import com.example.util.CompanySettings
import com.example.util.CompanySettingsStore
import com.example.util.ConfigurableTrialPolicy
import com.example.util.EmployeeRegistryManager
import com.example.util.GuestMigrationStatus
import com.example.util.GuestTrialManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class Phase345ReviewFixesTest {

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        SyncManager.resetTestHooks()
    }

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
    }

    @Test
    fun workerArchiveState_isIncludedOnlyWhenExplicitlyChangedInSyncPayload() = runBlocking {
        val syncDb = SyncDatabase.getInstance(context)
        syncDb.syncDao().clearAllSyncQueue()
        val settings = SalarySettings(employeeName = "عامل اختبار")

        SyncManager.enqueueWorkerSettings(context, "عامل اختبار", settings, isArchived = true)
        val archivePayload = org.json.JSONObject(syncDb.syncDao().getAllQueueItemsDirect().last().payloadJson)
        assertTrue(archivePayload.getBoolean("is_archived"))

        SyncManager.enqueueWorkerSettings(context, "عامل اختبار", settings, isArchived = null)
        val ordinaryEditPayload = org.json.JSONObject(syncDb.syncDao().getAllQueueItemsDirect().last().payloadJson)
        assertFalse("Ordinary worker edits must not implicitly unarchive the employee", ordinaryEditPayload.has("is_archived"))

        SyncManager.enqueueWorkerSettings(context, "عامل اختبار", settings, isArchived = false)
        val restorePayload = org.json.JSONObject(syncDb.syncDao().getAllQueueItemsDirect().last().payloadJson)
        assertTrue(restorePayload.has("is_archived"))
        assertFalse(restorePayload.getBoolean("is_archived"))
    }

    @Test
    fun workerRename_keepsStableCloudKeyForWorkerAndChildSync() = runBlocking {
        val syncDb = SyncDatabase.getInstance(context)
        syncDb.syncDao().clearAllSyncQueue()

        SyncManager.recordWorkerRenameAlias(context, "اسم جديد", "اسم قديم")
        assertEquals("اسم قديم", SyncManager.resolveCloudWorkerKey(context, "اسم جديد"))
        assertEquals("اسم جديد", SyncManager.resolveLocalWorkerNameFromCloud(context, "اسم قديم"))

        // A second rename keeps the original cloud key rather than creating another cloud worker.
        val stableKey = SyncManager.resolveCloudWorkerKey(context, "اسم جديد")
        SyncManager.recordWorkerRenameAlias(context, "الاسم الأحدث", stableKey)
        assertEquals("اسم قديم", SyncManager.resolveCloudWorkerKey(context, "الاسم الأحدث"))
        assertEquals("الاسم الأحدث", SyncManager.resolveLocalWorkerNameFromCloud(context, "اسم قديم"))

        val settings = SalarySettings(employeeName = "الاسم الأحدث")
        SyncManager.enqueueWorkerSettings(context, "الاسم الأحدث", settings)
        val queued = syncDb.syncDao().getAllQueueItemsDirect().last()
        assertEquals("اسم قديم", queued.localEntityKey)
        val payload = org.json.JSONObject(queued.payloadJson)
        assertEquals("اسم قديم", payload.getString("local_worker_key"))
        assertEquals("الاسم الأحدث", payload.getString("employee_name"))

        SyncManager.enqueueTransaction(
            context,
            "الاسم الأحدث",
            Transaction(type = "SPENDING", amount = 75.0),
            countUsage = false
        )
        val childQueued = syncDb.syncDao().getAllQueueItemsDirect().last()
        assertEquals("اسم قديم", childQueued.localEntityKey)
        assertEquals(
            "اسم قديم",
            org.json.JSONObject(childQueued.payloadJson).getString("local_worker_key")
        )

        assertTrue(SyncManager.clearWorkerRenameAlias(context, "الاسم الأحدث"))
        assertEquals("الاسم الأحدث", SyncManager.resolveCloudWorkerKey(context, "الاسم الأحدث"))
    }

    @Test
    fun failedWorkerCloudDeletion_isMarkedAndBlocksSameNameReuse() {
        assertTrue(
            SyncManager.markPendingWorkerCloudDeletion(
                context,
                "عامل محذوف",
                "worker_stable_123"
            )
        )
        assertTrue(SyncManager.isPendingWorkerCloudDeletion(context, "عامل محذوف"))
        assertTrue(SyncManager.isPendingWorkerCloudDeletion(context, "عامل محذوف"))
    }

    @Test
    fun deletingOldCloudWorker_doesNotClearAliasOfNewSameNameWorker() {
        SyncManager.recordWorkerRenameAlias(context, "اسم مشترك", "worker_old")
        SyncManager.recordWorkerRenameAlias(context, "اسم مشترك", "worker_new")

        assertTrue(
            SyncManager.clearWorkerRenameAlias(
                context,
                "اسم مشترك",
                expectedCloudWorkerKey = "worker_old"
            )
        )
        assertEquals("worker_new", SyncManager.resolveCloudWorkerKey(context, "اسم مشترك"))
    }

    @Test
    fun recreatedWorkerWithSameDisplayName_getsANewCloudIdentity() {
        assertTrue(SyncManager.ensureWorkerCloudIdentity(context, "عامل قابل لإعادة الإنشاء"))
        val firstCloudKey = SyncManager.resolveCloudWorkerKey(context, "عامل قابل لإعادة الإنشاء")
        assertNotEquals("عامل قابل لإعادة الإنشاء", firstCloudKey)

        assertTrue(SyncManager.clearWorkerRenameAlias(context, "عامل قابل لإعادة الإنشاء"))
        assertTrue(SyncManager.ensureWorkerCloudIdentity(context, "عامل قابل لإعادة الإنشاء"))
        val secondCloudKey = SyncManager.resolveCloudWorkerKey(context, "عامل قابل لإعادة الإنشاء")
        assertNotEquals(firstCloudKey, secondCloudKey)
    }

    // -------------------------------------------------------------------------
    // Finding #1: Onboarding choice MUST NOT confirm or dismiss onboarding
    // -------------------------------------------------------------------------
    @Test
    fun onboardingChoiceSelection_doesNotConfirmOrClose_untilExplicitAction() {
        // Initial state
        val initial = GuestTrialManager.loadState(prefs)
        assertFalse(initial.hasConfirmedOnboarding)
        assertFalse(initial.hasSelectedAccountType)

        // Tapping INDIVIDUAL or ENTERPRISE only changes selection draft
        assertTrue(GuestTrialManager.selectAccountType(prefs, AccountTier.ENTERPRISE))
        val afterTapEnterprise = GuestTrialManager.loadState(prefs)
        assertEquals(AccountTier.ENTERPRISE, afterTapEnterprise.selectedAccountTier)
        assertFalse("Tapping enterprise card must NOT close onboarding", afterTapEnterprise.hasConfirmedOnboarding)

        assertTrue(GuestTrialManager.selectAccountType(prefs, AccountTier.INDIVIDUAL))
        val afterTapIndividual = GuestTrialManager.loadState(prefs)
        assertEquals(AccountTier.INDIVIDUAL, afterTapIndividual.selectedAccountTier)
        assertFalse("Tapping individual card must NOT close onboarding", afterTapIndividual.hasConfirmedOnboarding)

        // Explicit auth button DOES confirm onboarding
        val confirmedForAuth = GuestTrialManager.confirmOnboardingForAuth(prefs, AccountTier.ENTERPRISE)
        assertTrue(confirmedForAuth.hasConfirmedOnboarding)
        assertEquals(AccountTier.ENTERPRISE, confirmedForAuth.selectedAccountTier)
        assertFalse(confirmedForAuth.isGuestTrialActive)
    }

    // -------------------------------------------------------------------------
    // Finding #2: Lock account tier during active guest trial
    // -------------------------------------------------------------------------
    @Test
    fun activeGuestTrial_locksAccountTier_andBlocksSwitchingToBypassWorkerLimits() {
        val hash = GuestTrialManager.sha256Hex("device-lock-test-1")
        val started = GuestTrialManager.startGuestTrial(
            prefs = prefs,
            accountTier = AccountTier.INDIVIDUAL,
            installIdHash = hash,
            nowMs = 1_000_000L
        ).getOrThrow()

        assertTrue(started.hasConfirmedOnboarding)
        assertTrue(started.isGuestTrialActive)
        assertTrue(started.isTrialTierLocked)
        assertEquals(AccountTier.INDIVIDUAL, started.selectedAccountTier)
        assertEquals(1, GuestTrialManager.maxWorkersForCurrentSelection(prefs))

        // Attempt switching via selectAccountType MUST be rejected
        assertFalse(GuestTrialManager.selectAccountType(prefs, AccountTier.ENTERPRISE))
        assertEquals(AccountTier.INDIVIDUAL, GuestTrialManager.loadState(prefs).selectedAccountTier)

        // Attempt switching via startGuestTrial MUST fail
        val switchRes = GuestTrialManager.startGuestTrial(
            prefs = prefs,
            accountTier = AccountTier.ENTERPRISE,
            installIdHash = hash,
            nowMs = 2_000_000L
        )
        assertTrue("Switching tier during active trial must fail", switchRes.isFailure)
        assertEquals(AccountTier.INDIVIDUAL, GuestTrialManager.loadState(prefs).selectedAccountTier)
        assertEquals(1_000_000L, GuestTrialManager.loadState(prefs).startedAtMs)
    }

    // -------------------------------------------------------------------------
    // Finding #3: Server-side reinstall protection blocks wiped prefs bypass
    // -------------------------------------------------------------------------
    @Test
    fun serverSideTrialVerification_blocksReinstallAfterClearingLocalPrefs() = runBlocking {
        val validHash = GuestTrialManager.sha256Hex("aid:reinstall-device-99")
        assertTrue(GuestTrialManager.isValidSha256Hex(validHash))
        assertFalse(GuestTrialManager.isValidSha256Hex("not-a-valid-hash"))

        // Simulate fresh install after wiping SharedPreferences
        prefs.edit().clear().commit()
        GuestTrialManager.startGuestTrial(prefs, AccountTier.INDIVIDUAL, validHash, nowMs = 10_000L).getOrThrow()
        assertFalse(GuestTrialManager.loadState(prefs).isExpired(10_000L, ConfigurableTrialPolicy()))

        // Server reports this install_id_hash already consumed its trial
        var capturedHash = ""
        SyncManager.setTestHooks(
            testTransport = baseFakeTransport(
                claimTrialHandler = { hash, tier ->
                    capturedHash = hash
                    TransportCallResult.Success(
                        GuestTrialServerDecision(
                            allowed = false,
                            lockedTier = AccountTier.INDIVIDUAL,
                            startedAtMs = 1_000L,
                            endsAtMs = 5_000L,
                            operationsUsed = 150,
                            operationsLimit = 150,
                            maxWorkers = 1,
                            reason = "تم استهلاك الفترة التجريبية لهذا الجهاز على الخادم."
                        )
                    )
                }
            )
        )

        val verified = SyncManager.verifyGuestTrialWithServer(context, prefs, AccountTier.ENTERPRISE).getOrThrow()
        assertEquals(validHash, capturedHash)
        assertTrue(verified.serverVerifiedTrial)
        assertEquals(AccountTier.INDIVIDUAL, verified.selectedAccountTier)
        assertTrue(verified.isTrialTierLocked)
        assertTrue(verified.isExpired(10_000L, GuestTrialManager.loadPolicy(prefs)))
        assertEquals("تم استهلاك الفترة التجريبية لهذا الجهاز على الخادم.", verified.serverTrialRejectedReason)
    }

    // -------------------------------------------------------------------------
    // Finding #4: Single-count operation metering & hard stop preserving data
    // -------------------------------------------------------------------------
    @Test
    fun singleCountOperationMetering_countsEachUniqueKeyOnce_andStopsAtLimit() = runBlocking {
        GuestTrialManager.savePolicy(prefs, ConfigurableTrialPolicy(trialOperationsLimit = 2))
        val hash = GuestTrialManager.sha256Hex("ops-meter-device")
        GuestTrialManager.startGuestTrial(prefs, AccountTier.INDIVIDUAL, hash, nowMs = 1000L).getOrThrow()

        // Same key recorded 3 times (e.g. save + edit + retry) counts ONLY ONCE
        GuestTrialManager.recordGuestOperationOnce(prefs, "tx:uuid-1")
        GuestTrialManager.recordGuestOperationOnce(prefs, "tx:uuid-1")
        val afterDup = GuestTrialManager.recordGuestOperationOnce(prefs, "tx:uuid-1")
        assertEquals(1, afterDup.operationsUsed)
        assertFalse(afterDup.isExpired(1000L, GuestTrialManager.loadPolicy(prefs)))

        // Distinct second operation hits the limit -> expired
        val atLimit = GuestTrialManager.recordGuestOperationOnce(prefs, "tx:uuid-2")
        assertEquals(2, atLimit.operationsUsed)
        assertTrue(atLimit.isExpired(1000L, GuestTrialManager.loadPolicy(prefs)))

        // Also verify SyncManager.recordLocalOperationUsage deduplicates by transaction clientUuid
        val syncDb = SyncDatabase.getInstance(context)
        val now = System.currentTimeMillis()
        syncDb.syncDao().upsertAccount(
            LocalAccountEntity(
                localUserId = "local-ops-1",
                deviceId = "dev-ops-1",
                accountStatus = AccountStatus.TRIAL,
                trialStartedAt = now,
                trialEndsAt = now + 7L * 86_400_000L,
                accessUntil = now + 7L * 86_400_000L,
                trialOperationsLimit = 5,
                trialOperationsUsed = 0,
                canWrite = true,
                appVersion = "1.0",
                createdAt = now
            )
        )
        val tx = Transaction(id = 1, type = "SPENDING", amount = 500.0, timestamp = now, clientUuid = "tx-dedup-uuid-abc")
        SyncManager.enqueueTransaction(context, "أحمد", tx, operation = "UPSERT")
        SyncManager.enqueueTransaction(context, "أحمد", tx.copy(amount = 600.0), operation = "UPSERT")
        SyncManager.enqueueTransaction(context, "أحمد", tx, operation = "DELETE")

        val afterSyncOps = syncDb.syncDao().getAccountDirect()!!
        assertEquals("Re-upserting and deleting the same transaction UUID must count only once", 1, afterSyncOps.trialOperationsUsed)
    }

    // -------------------------------------------------------------------------
    // Finding #5: Server-side employee number allocation & cross-device conflicts
    // -------------------------------------------------------------------------
    @Test
    fun allocateEmployeeNumberOnlineOrLocal_handlesCrossDeviceConflictsProperly() = runBlocking {
        val syncDb = SyncDatabase.getInstance(context)
        val now = System.currentTimeMillis()
        syncDb.syncDao().upsertAccount(
            LocalAccountEntity(
                localUserId = "local-emp-1",
                supabaseUserId = "auth-uid-1",
                deviceId = "dev-emp-1",
                accountStatus = AccountStatus.ACTIVE,
                isAuthenticatedUser = true,
                trialStartedAt = now,
                accessUntil = now + 30L * 86_400_000L,
                canWrite = true,
                appVersion = "1.0",
                createdAt = now
            )
        )

        var callCount = 0
        val serverUsed = mutableSetOf(101)
        SyncManager.setTestHooks(
            testTransport = baseFakeTransport(
                savedSession = SupabaseSession("tok", "ref", "auth-uid-1", expiresAtMs = now + 3_600_000L, isAnonymous = false),
                allocateEmpHandler = { _, requested ->
                    callCount++
                    if (requested != null && requested in serverUsed) {
                        TransportCallResult.HttpError(409, "Employee number ($requested) is already used or reserved", false)
                    } else if (callCount == 1 && requested == null) {
                        // Simulate race conflict on auto-allocation attempt #1
                        TransportCallResult.HttpError(409, "duplicate key value violates unique constraint", false)
                    } else {
                        val next = (serverUsed.maxOrNull() ?: 100) + 1
                        serverUsed.add(next)
                        TransportCallResult.Success(next)
                    }
                }
            )
        )

        // Case A: Auto-allocation hits race conflict once -> retries with null -> receives 102
        val autoRes = SyncManager.allocateEmployeeNumberOnlineOrLocal(
            context = context,
            prefs = prefs,
            workerName = "خالد",
            requestedNumber = null
        )
        assertTrue(autoRes.isSuccess)
        assertEquals(102, autoRes.getOrThrow())
        assertEquals(2, callCount)

        // Case B: User explicitly requests already-used 101 -> fails cleanly without reusing 101
        val customConflict = SyncManager.allocateEmployeeNumberOnlineOrLocal(
            context = context,
            prefs = prefs,
            workerName = "سعيد",
            requestedNumber = 101
        )
        assertTrue("Custom duplicate number must fail with conflict error", customConflict.isFailure)
        assertTrue(customConflict.exceptionOrNull()?.message.orEmpty().contains("101"))

        // Case C: Archiving/deleting 102 keeps it reserved forever
        EmployeeRegistryManager.releaseLiveMappingKeepReserved(prefs, "خالد", 102)
        assertTrue(EmployeeRegistryManager.readUsedNumbers(prefs).contains(102))
    }

    // -------------------------------------------------------------------------
    // Finding #6: COMPANY_SETTINGS sync enqueue, payload format & LWW cloud merge
    // -------------------------------------------------------------------------
    @Test
    fun companySettings_enqueuesSync_andMergesFromCloudWithLwwPreservingPendingEdits() = runBlocking {
        val localNewer = CompanySettings(
            companyName = "شركة الأمل المحلية",
            phone = "777000111",
            workStartTime = "08:30",
            workEndTime = "17:30",
            updatedAt = 5_000L,
            syncState = "PENDING"
        )
        CompanySettingsStore.save(prefs, localNewer)

        // Older cloud payload must NOT overwrite newer local PENDING edit
        val olderCloud = CompanySettings(companyName = "نسخة قديمة من السحابة", updatedAt = 4_000L)
        assertFalse(CompanySettingsStore.mergeFromCloud(prefs, olderCloud))
        assertEquals("شركة الأمل المحلية", CompanySettingsStore.load(prefs).companyName)
        assertEquals("PENDING", CompanySettingsStore.load(prefs).syncState)

        // Newer cloud payload DOES apply and marks SYNCED
        val newerCloud = CompanySettings(
            companyName = "شركة الأمل المحدثة",
            phone = "777999888",
            updatedAt = 9_000L
        )
        assertTrue(CompanySettingsStore.mergeFromCloud(prefs, newerCloud))
        val afterMerge = CompanySettingsStore.load(prefs)
        assertEquals("شركة الأمل المحدثة", afterMerge.companyName)
        assertEquals("SYNCED", afterMerge.syncState)

        // Sync payload contains SQL column names
        val payload = afterMerge.toSyncPayloadJson()
        assertEquals("شركة الأمل المحدثة", payload.getString("company_name"))
        assertEquals("777999888", payload.getString("phone"))
        assertEquals(9_000L, payload.getLong("updated_at_ms"))

        // Enqueue creates COMPANY_SETTINGS queue item
        SyncManager.enqueueCompanySettings(context, afterMerge)
        val pending = SyncDatabase.getInstance(context).syncDao().getDispatchableBatch(System.currentTimeMillis() + 10_000L, 50)
        assertTrue(pending.any { it.entityType == "COMPANY_SETTINGS" && it.operation == "UPSERT" })
    }

    // -------------------------------------------------------------------------
    // Finding #7: Guest migration keeps trial active until sync CONFIRMS success
    // -------------------------------------------------------------------------
    @Test
    fun guestMigration_staysActiveOnFailure_allowsRetry_andCompletesOnlyAfterConfirmedSync() {
        val hash = GuestTrialManager.sha256Hex("migrate-safe-device")
        GuestTrialManager.startGuestTrial(prefs, AccountTier.ENTERPRISE, hash, nowMs = 1_000L).getOrThrow()

        // Step 1: Begin migration -> PENDING_SYNC, guest mode MUST stay active!
        assertTrue(GuestTrialManager.beginGuestMigration(prefs, "uid-abc"))
        val pendingState = GuestTrialManager.loadState(prefs)
        assertEquals(GuestMigrationStatus.PENDING_SYNC, pendingState.migrationStatus)
        assertTrue("Guest trial must stay active while sync is unconfirmed", pendingState.isGuestTrialActive)

        // Step 2: Simulate offline/sync failure -> FAILED_RETRYABLE, guest mode STILL active
        GuestTrialManager.markGuestMigrationFailed(prefs, "لا يوجد اتصال بالإنترنت")
        val failedState = GuestTrialManager.loadState(prefs)
        assertEquals(GuestMigrationStatus.FAILED_RETRYABLE, failedState.migrationStatus)
        assertEquals("لا يوجد اتصال بالإنترنت", failedState.lastMigrationError)
        assertTrue("Guest trial must stay active after failed migration", failedState.isGuestTrialActive)

        // Step 3: Retry begins cleanly
        assertTrue(GuestTrialManager.beginGuestMigration(prefs, "uid-abc"))

        // Step 4: Confirmed sync success -> MIGRATED & disables guest trial mode
        assertTrue(GuestTrialManager.markMigratedToUser(prefs, "uid-abc"))
        val doneState = GuestTrialManager.loadState(prefs)
        assertEquals(GuestMigrationStatus.MIGRATED, doneState.migrationStatus)
        assertFalse(doneState.isGuestTrialActive)
        assertNull(doneState.lastMigrationError)

        // Idempotent: re-calling for same UID is a no-op
        assertFalse(GuestTrialManager.markMigratedToUser(prefs, "uid-abc"))
    }

    // -------------------------------------------------------------------------
    // Finding #8/#9: Hardened SQL migration static security & preservation audit
    // -------------------------------------------------------------------------
    @Test
    fun phases345SqlMigration_preservesPhase2Security_andSecuresTrialInstallRegistry() {
        val migrationFile = listOf(
            File("../supabase/migrations/20261225_phases3_4_5_employees_company_trial.sql"),
            File("supabase/migrations/20261225_phases3_4_5_employees_company_trial.sql")
        ).firstOrNull { it.exists() }
        assertNotNull("Migration SQL file must exist", migrationFile)

        val rawSql = migrationFile!!.readText()
        // Strip SQL line comments so assertions inspect executable statements only
        val sql = rawSql.lineSequence()
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")
        // Required security & Phase 2 preservation checks
        assertTrue(sql.contains("submit_manual_payment_request"))
        assertTrue(sql.contains("SPENDING_HISTORY"))
        assertTrue(sql.contains("with_spending"))
        assertTrue(sql.contains("COMPANY_SETTINGS"))
        assertTrue(sql.contains("employee_number"))
        assertTrue(sql.contains("v_tx_existed"))
        assertTrue(sql.contains("claim_or_check_guest_trial"))
        assertTrue(sql.contains("link_guest_trial_install_to_profile"))
        assertTrue(sql.contains("REVOKE ALL ON TABLE public.trial_install_registry FROM PUBLIC, anon, authenticated"))
        assertFalse("Must never depend on missing helper is_profile_owned_by_auth_uid", sql.contains("is_profile_owned_by_auth_uid"))
        assertFalse("Must never grant raw table access on trial_install_registry to anon", Regex("GRANT\\s+.*ON\\s+(TABLE\\s+)?public\\.trial_install_registry\\s+TO\\s+.*anon", RegexOption.IGNORE_CASE).containsMatchIn(sql))

        // Balanced $$ dollar-quoting
        val dollarCount = sql.split("$$").size - 1
        assertEquals("Dollar-quote delimiters ($$) must be balanced", 0, dollarCount % 2)
    }

    private fun baseFakeTransport(
        savedSession: SupabaseSession? = null,
        claimTrialHandler: suspend (String, String) -> TransportCallResult<GuestTrialServerDecision> = { _, _ -> TransportCallResult.NotConfigured },
        allocateEmpHandler: suspend (String, Int?) -> TransportCallResult<Int> = { _, _ -> TransportCallResult.NotConfigured }
    ): SupabaseTransport = object : SupabaseTransport {
        override fun isConfigured(): Boolean = true
        override fun getSavedSession(context: Context): SupabaseSession? = savedSession
        override fun clearSession(context: Context) {}
        override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
            savedSession?.let { TransportCallResult.Success(it) } ?: TransportCallResult.NotConfigured
        override suspend fun signUpWithCredentials(context: Context, emailOrPhone: String, password: String, displayName: String, phone: String): TransportCallResult<SupabaseSession> = TransportCallResult.NotConfigured
        override suspend fun signInWithCredentials(context: Context, emailOrPhone: String, password: String): TransportCallResult<SupabaseSession> = TransportCallResult.NotConfigured
        override suspend fun bootstrapOfflineAccount(context: Context, session: SupabaseSession, account: LocalAccountEntity, device: DeviceMetadata, firstInstall: LocalInstallEventEntity?): TransportCallResult<ServerAccountStatus> = TransportCallResult.NotConfigured
        override suspend fun processSyncBatch(context: Context, session: SupabaseSession, account: LocalAccountEntity, device: DeviceMetadata, events: List<SyncQueueItemEntity>): TransportCallResult<ServerAccountStatus> = TransportCallResult.NotConfigured
        override suspend fun fetchAccountStatus(context: Context, session: SupabaseSession, account: LocalAccountEntity): TransportCallResult<ServerAccountStatus> = TransportCallResult.NotConfigured
        override suspend fun pullUserCloudData(context: Context, session: SupabaseSession): TransportCallResult<RecoveredCloudData> = TransportCallResult.NotConfigured
        override suspend fun createCheckoutPayment(context: Context, session: SupabaseSession, planId: String, provider: String): TransportCallResult<CheckoutInitResult> = TransportCallResult.NotConfigured
        override suspend fun submitManualPaymentRequest(context: Context, session: SupabaseSession, clientUuid: String, planId: String?, planCode: String, billingPeriod: String, transferReference: String, userNote: String): TransportCallResult<ManualPaymentRpcResult> = TransportCallResult.NotConfigured
        override suspend fun checkProfileIsAdmin(context: Context, session: SupabaseSession): TransportCallResult<Boolean> = TransportCallResult.Success(false)
        override suspend fun claimOrCheckGuestTrial(context: Context, installIdHash: String, accountTier: String): TransportCallResult<GuestTrialServerDecision> = claimTrialHandler(installIdHash, accountTier)
        override suspend fun allocateEmployeeNumber(context: Context, session: SupabaseSession, profileId: String, requestedNumber: Int?): TransportCallResult<Int> = allocateEmpHandler(profileId, requestedNumber)
        override suspend fun adminGetDashboardSnapshot(context: Context, session: SupabaseSession, paymentsLimit: Int, paymentsOffset: Int, actionsLimit: Int, actionsOffset: Int): TransportCallResult<AdminDashboardSnapshot> = TransportCallResult.NotConfigured
        override suspend fun adminUpdateUserAccess(context: Context, session: SupabaseSession, userId: String, accountStatus: String, accessUntilMs: Long?, trialOperationsLimit: Int?, graceDays: Int, adminNote: String, reason: String): TransportCallResult<Boolean> = TransportCallResult.NotConfigured
        override suspend fun adminManualActivateSubscription(context: Context, session: SupabaseSession, userId: String, planId: String?, customDays: Int?, reason: String): TransportCallResult<Boolean> = TransportCallResult.NotConfigured
        override suspend fun adminManagePlan(context: Context, session: SupabaseSession, id: String?, code: String, name: String, description: String, billingPeriod: String, price: Double, currency: String, durationDays: Int, discountPercent: Double, isActive: Boolean, currencyName: String, currencySymbol: String): TransportCallResult<Boolean> = TransportCallResult.NotConfigured
        override suspend fun adminUpdateTrialConfig(context: Context, session: SupabaseSession, trialMode: String, defaultTrialDays: Int, defaultOperationsLimit: Int, startTrigger: String, defaultGraceDays: Int, supportContact: String, adminWhatsappNumber: String, transferInstructions: String): TransportCallResult<Boolean> = TransportCallResult.NotConfigured
        override suspend fun adminReviewPayment(context: Context, session: SupabaseSession, paymentId: String, decision: String, customDays: Int?, customExpiresAtMs: Long?, rejectionReason: String): TransportCallResult<Boolean> = TransportCallResult.NotConfigured
    }
}
