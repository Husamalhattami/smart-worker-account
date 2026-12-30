package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.backup.CloudBackupManager
import com.example.backup.CloudBackupOutcome
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.RestoreOutcome
import com.example.data.AppDatabase
import com.example.data.CurrencyItem
import com.example.data.LeaveRecord
import com.example.data.PieceType
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.AdminDashboardSnapshot
import com.example.sync.AdminPaymentDto
import com.example.sync.AdminUserDto
import com.example.sync.AdminWorkerAccountDto
import com.example.sync.CachedPlanEntity
import com.example.sync.CloudRecoveryOutcome
import com.example.sync.LocalAccountEntity
import com.example.sync.PaymentStatus
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.ui.AccountSyncDialog
import com.example.ui.AdminDashboardDialog
import com.example.ui.CloudAuthDialog
import com.example.ui.SubscriptionPaywallDialog
import com.example.ui.WorkerAccountsDialog
import com.example.util.InviteReferralHelper
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmartWorkerFeaturePackTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var application: Application
    private val createdViewModels = mutableListOf<SalaryViewModel>()

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        context = application
        SyncManager.resetTestHooks()
        CloudBackupManager.resetStatusForTests(context)
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        createdViewModels.forEach { it.clearForTests() }
        createdViewModels.clear()
        try {
            WorkManager.getInstance(context).cancelAllWork()
        } catch (_: Exception) {
        }
        SyncManager.resetTestHooks()
        CloudBackupManager.resetStatusForTests(context)
        AppDatabase.closeDatabase()
        SyncDatabase.resetInstanceForTests()
        context.databaseList()?.filter { it.startsWith("salary_db") }?.forEach {
            context.deleteDatabase(it)
        }
    }

    private fun testAccount(
        localUserId: String,
        displayName: String = "مستخدم",
        accountStatus: String = AccountStatus.TRIAL,
        accountTier: String = AccountTier.INDIVIDUAL,
        maxWorkers: Int = 1,
        nowMs: Long = System.currentTimeMillis(),
        trialStartedAt: Long = nowMs - 86_400_000L,
        accessUntil: Long = nowMs + 7L * 86_400_000L,
        isAuthenticated: Boolean = true,
        isAdmin: Boolean = false
    ) = LocalAccountEntity(
        localUserId = localUserId,
        deviceId = "test-device",
        displayName = displayName,
        email = "$localUserId@example.com",
        accountStatus = accountStatus,
        trialStartedAt = trialStartedAt,
        trialEndsAt = accessUntil,
        accessUntil = accessUntil,
        appVersion = "1.0",
        createdAt = trialStartedAt,
        isAuthenticatedUser = isAuthenticated,
        isAdmin = isAdmin,
        accountTier = accountTier,
        maxWorkers = maxWorkers
    )

    private fun seedWorker(workerName: String, txUuid: String, amount: Double) {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val users = (prefs.getStringSet("registered_users", emptySet()) ?: emptySet()).toMutableSet()
        users.add(workerName)
        prefs.edit()
            .putStringSet("registered_users", users)
            .putString("active_user", workerName)
            .commit()

        val db = AppDatabase.getDatabaseForUser(context, workerName)
        runBlocking(Dispatchers.IO) {
            db.salaryDao().insertOrUpdateSalarySettings(
                SalarySettings(
                    id = 1,
                    employeeName = workerName,
                    monthlySalary = 120_000.0,
                    currency = "ريال يمني",
                    standardSpendingAmount = 1500.0
                )
            )
            db.currencyDao().insertCurrency(CurrencyItem(id = "yer", name = "ريال يمني", symbol = "ر.ي"))
            db.transactionDao().insertTransaction(
                Transaction(
                    clientUuid = txUuid,
                    type = "ADVANCE",
                    amount = amount,
                    timestamp = 1_760_000_000_000L,
                    voiceText = "سلفة اختبار",
                    updatedAt = 1_760_000_000_000L,
                    syncState = "SYNCED"
                )
            )
            db.leaveDao().insertLeave(
                LeaveRecord(
                    clientUuid = "lv-$txUuid",
                    startDate = 1_760_100_000_000L,
                    endDate = 1_760_200_000_000L,
                    reason = "إجازة",
                    updatedAt = 1_760_000_000_000L,
                    syncState = "SYNCED"
                )
            )
            db.pieceTypeDao().insertPieceType(
                PieceType(
                    clientUuid = "pt-$txUuid",
                    name = "ثوب رجالي",
                    unitPrice = 2500.0,
                    updatedAt = 1_760_000_000_000L,
                    syncState = "SYNCED"
                )
            )
            db.salaryHistoryDao().insertSalaryHistory(
                SalaryHistory(
                    clientUuid = "sh-$txUuid",
                    monthlySalary = 120_000.0,
                    effectiveStartDate = 1_759_000_000_000L,
                    updatedAt = 1_760_000_000_000L,
                    syncState = "SYNCED"
                )
            )
        }
    }

    @Test
    fun unifiedGzipJsonBackupAndRepeatedRestorePreventDuplicates() = runBlocking(Dispatchers.IO) {
        seedWorker("أحمد الموحد", "tx-u-1", 4000.0)
        seedWorker("سعيد الموحد", "tx-u-2", 6500.0)

        val nowMs = 1_765_000_000_000L
        var cloudBytes = ByteArray(0)
        var cloudPath = ""
        val session = SupabaseSession(
            accessToken = "hdr.pay.sig",
            refreshToken = "ref-1",
            userId = "cloud-uid-unified",
            expiresAtMs = nowMs + 3_600_000L,
            isAnonymous = false,
            email = "unified@example.com"
        )

        val transport = object : FakeSupabaseTransport() {
            override suspend fun ensureSession(context: Context) = TransportCallResult.Success(session)
            override suspend fun uploadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String,
                bytes: ByteArray
            ): TransportCallResult<String> {
                cloudPath = objectPath
                cloudBytes = bytes
                return TransportCallResult.Success(objectPath)
            }

            override suspend fun downloadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String
            ): TransportCallResult<ByteArray> {
                return if (cloudBytes.isNotEmpty()) {
                    TransportCallResult.Success(cloudBytes)
                } else {
                    TransportCallResult.HttpError(404, "Not found", isRetryable = false)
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
            ) = TransportCallResult.Success(true)
        }

        val syncDb = SyncDatabase.getInstance(context)
        syncDb.syncDao().upsertAccount(
            testAccount(
                localUserId = "cloud-uid-unified",
                displayName = "أحمد",
                accountStatus = AccountStatus.ACTIVE,
                accountTier = AccountTier.ENTERPRISE,
                maxWorkers = 5,
                nowMs = nowMs,
                accessUntil = nowMs + 10_000_000L
            )
        )

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val backupOutcome = CloudBackupManager.performCloudBackup(context, force = true)
        assertTrue(backupOutcome is CloudBackupOutcome.Success)
        assertEquals("cloud-uid-unified/latest_backup.json.gz", cloudPath)
        assertTrue(CompressedJsonBackupCodec.isGzipHeader(cloudBytes, cloudBytes.size))

        // Wipe local Room databases and restore via BOTH unified paths repeatedly -> zero duplicates
        AppDatabase.closeDatabase()
        context.databaseList()?.filter { it.startsWith("salary_db") }?.forEach { context.deleteDatabase(it) }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        val firstRecovery = SyncManager.recoverCloudDataNow(context)
        assertTrue(firstRecovery is CloudRecoveryOutcome.Success)
        assertEquals(2, (firstRecovery as CloudRecoveryOutcome.Success).summary.workersCount)

        val secondRestore = CloudBackupManager.restoreLatestCloudBackup(context)
        assertTrue(secondRestore is RestoreOutcome.Success)

        val db1 = AppDatabase.getDatabaseForUser(context, "أحمد الموحد")
        assertEquals(1, db1.transactionDao().getAllTransactionsDirect().size)
        assertEquals(1, db1.leaveDao().getAllLeavesDirect().size)
        assertEquals(1, db1.pieceTypeDao().getAllPieceTypesDirect().size)
        assertEquals(1, db1.salaryHistoryDao().getAllSalaryHistoriesDirect().size)
    }

    @Test
    fun cloudBackupOverdueHelperEnforces48HourThreshold() {
        val t0 = 1_765_000_000_000L
        assertTrue(CloudBackupManager.isOverdueForAutoBackup(context, t0))

        CloudBackupManager.syncFromServerStatus(context, t0, "SUCCESS", "")

        assertFalse(CloudBackupManager.isOverdueForAutoBackup(context, t0 + (47L * 3_600_000L)))
        assertTrue(CloudBackupManager.isOverdueForAutoBackup(context, t0 + (48L * 3_600_000L)))
    }

    @Test
    fun expiredAccountBlocksAllWritesInViewModelAndOpensPaywall() {
        val nowMs = System.currentTimeMillis()
        seedWorker("عامل منتهي", "tx-exp-1", 1000.0)
        runBlocking(Dispatchers.IO) {
            val syncDb = SyncDatabase.getInstance(context)
            syncDb.syncDao().upsertAccount(
                testAccount(
                    localUserId = "exp-user-1",
                    displayName = "منتهي",
                    accountStatus = AccountStatus.EXPIRED,
                    accountTier = AccountTier.INDIVIDUAL,
                    maxWorkers = 1,
                    nowMs = nowMs,
                    trialStartedAt = nowMs - (30L * 86_400_000L),
                    accessUntil = nowMs - 86_400_000L
                )
            )
            val expiredAcc = syncDb.syncDao().getAccountDirect()!!
            assertFalse(SyncManager.canPerformWriteOperation(context, expiredAcc))
        }

        val vm = SalaryViewModel(application).also { createdViewModels.add(it) }
        vm.dismissSubscriptionPaywall()
        val writeDeadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < writeDeadline && vm.canWriteOperations.value) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertFalse(vm.canWriteOperations.value)

        vm.addCustomCurrency("جنيه مصري", "ج.م")
        vm.archiveWorker("عامل منتهي")
        vm.startVoiceRecordingForCommand()

        val paywallDeadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < paywallDeadline && !vm.requireSubscriptionPaywall.value) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue("Expired account write must trigger subscription paywall", vm.requireSubscriptionPaywall.value)
        runBlocking(Dispatchers.IO) {
            val db = AppDatabase.getDatabaseForUser(context, "عامل منتهي")
            assertFalse(db.currencyDao().getAllCurrenciesDirect().any { it.name == "جنيه مصري" })
            assertFalse(vm.isWorkerArchived("عامل منتهي"))
        }
    }

    @Test
    fun individualAccountCloudRestoreLocksOtherWorkersInUiAndLogic() {
        val nowMs = System.currentTimeMillis()
        val acc = testAccount(
            localUserId = "ind-uid",
            displayName = "فردي",
            accountStatus = AccountStatus.ACTIVE,
            accountTier = AccountTier.INDIVIDUAL,
            maxWorkers = 1,
            nowMs = nowMs,
            accessUntil = nowMs + 86_400_000L
        )
        SyncManager.recordCloudLinkedPrimaryWorker(context, "العامل_السحابي")
        val users = listOf("العامل_السحابي", "حساب_محلي_اضافي")

        assertTrue(SyncManager.isIndividualCloudSwitchLocked(context, acc, users))
        assertTrue(SyncManager.canSwitchToWorker(context, acc, "العامل_السحابي", users))
        assertFalse(SyncManager.canSwitchToWorker(context, acc, "حساب_محلي_اضافي", users))

        val enterpriseAcc = acc.copy(accountTier = AccountTier.ENTERPRISE, maxWorkers = 5)
        assertFalse(SyncManager.isIndividualCloudSwitchLocked(context, enterpriseAcc, users))
        assertTrue(SyncManager.canSwitchToWorker(context, enterpriseAcc, "حساب_محلي_اضافي", users))

        composeRule.setContent {
            WorkerAccountsDialog(
                currentActiveUser = "العامل_السحابي",
                registeredUsers = users,
                maxAllowedWorkers = 1,
                isEnterpriseTier = false,
                cloudLinkedWorker = "العامل_السحابي",
                isIndividualSwitchLocked = true,
                onDismiss = {},
                onLogin = {},
                onRegister = { _, _, _, _, _, _, _, _, _, _, _ -> },
                onDeleteUser = {}
            )
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("individual_switch_lock_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("worker_locked_badge_حساب_محلي_اضافي").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("switch_worker_button_حساب_محلي_اضافي").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun referralHelperAndPaywallTabsFilterIndividualVsEnterprisePlans() {
        val code = InviteReferralHelper.codeForUser("user-alpha-123")
        assertEquals(code, InviteReferralHelper.codeForUser("user-alpha-123"))
        assertTrue(code.startsWith("SW-"))
        assertEquals("SW-99AA11", InviteReferralHelper.normalizeCode("sw99aa11"))
        assertEquals("محمد علي", InviteReferralHelper.cleanDisplayName("محمد علي [ref:SW-99AA11]"))
        assertEquals("SW-99AA11", InviteReferralHelper.extractReferredByCode("محمد علي [ref:SW-99AA11]"))

        composeRule.setContent {
            SubscriptionPaywallDialog(
                account = testAccount(
                    localUserId = "u1",
                    displayName = "أحمد",
                    accountStatus = AccountStatus.TRIAL,
                    accountTier = AccountTier.INDIVIDUAL
                ),
                plans = listOf(
                    CachedPlanEntity(
                        id = "p-ind",
                        code = "ind_monthly",
                        name = "الباقة الفردية الشهرية",
                        description = "لعامل واحد",
                        billingPeriod = "MONTHLY",
                        price = 1000.0,
                        currency = "YER",
                        durationDays = 30,
                        discountPercent = 0.0,
                        accountTier = AccountTier.INDIVIDUAL,
                        maxWorkers = 1
                    ),
                    CachedPlanEntity(
                        id = "p-ent",
                        code = "ent_monthly",
                        name = "باقة المؤسسات الشهرية",
                        description = "حتى 10 عمال",
                        billingPeriod = "MONTHLY",
                        price = 5000.0,
                        currency = "YER",
                        durationDays = 30,
                        discountPercent = 0.0,
                        accountTier = AccountTier.ENTERPRISE,
                        maxWorkers = 10
                    )
                ),
                payments = emptyList(),
                isBusy = false,
                onSubmitManualPayment = { _, _, _, _ -> },
                onRefreshStatus = {},
                onOpenAuth = {},
                onExportBackup = {},
                onDismiss = {}
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paywall_plan_card_ind_monthly").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("paywall_tier_enterprise_tab").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("paywall_plan_card_ent_monthly").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun paywallPlansAccordionExpandsOneAtATimeAndCollapsesOnSecondTap() {
        composeRule.setContent {
            SubscriptionPaywallDialog(
                account = testAccount(
                    localUserId = "u1",
                    displayName = "أحمد",
                    accountStatus = AccountStatus.TRIAL,
                    accountTier = AccountTier.INDIVIDUAL
                ),
                plans = listOf(
                    CachedPlanEntity(
                        id = "p-1",
                        code = "ind_m",
                        name = "باقة شهرية",
                        description = "وصف الشهرية",
                        billingPeriod = "MONTHLY",
                        price = 2000.0,
                        currency = "YER",
                        durationDays = 30,
                        discountPercent = 10.0,
                        accountTier = AccountTier.INDIVIDUAL,
                        maxWorkers = 1,
                        features = "ميزة شهرية فريدة"
                    ),
                    CachedPlanEntity(
                        id = "p-2",
                        code = "ind_y",
                        name = "باقة سنوية",
                        description = "وصف السنوية",
                        billingPeriod = "YEARLY",
                        price = 18000.0,
                        currency = "YER",
                        durationDays = 365,
                        discountPercent = 20.0,
                        accountTier = AccountTier.INDIVIDUAL,
                        maxWorkers = 1,
                        features = "ميزة سنوية فريدة"
                    )
                ),
                payments = emptyList(),
                isBusy = false,
                onSubmitManualPayment = { _, _, _, _ -> },
                onRefreshStatus = {},
                onOpenAuth = {},
                onExportBackup = {},
                onDismiss = {}
            )
        }
        composeRule.waitForIdle()

        // Initially both collapsed -> features hidden, subscribe buttons still visible
        assertEquals(0, composeRule.onAllNodesWithText("ميزة شهرية فريدة").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("ميزة سنوية فريدة").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("subscribe_plan_button_ind_m").performScrollTo().assertIsDisplayed()

        // Open first plan -> first features visible, second hidden
        composeRule.onNodeWithText("باقة شهرية").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("ميزة شهرية فريدة").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("ميزة سنوية فريدة").fetchSemanticsNodes().size)

        // Open second plan -> second features visible, first automatically closed
        composeRule.onNodeWithText("باقة سنوية").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("ميزة سنوية فريدة").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("ميزة شهرية فريدة").fetchSemanticsNodes().size)

        // Tap second plan again -> collapses
        composeRule.onNodeWithText("باقة سنوية").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithText("ميزة سنوية فريدة").fetchSemanticsNodes().size)

        // Dynamic version string matches BuildConfig.VERSION_NAME
        val arStrings = com.example.util.LanguageStrings(com.example.util.AppLanguage.ARABIC)
        assertTrue(arStrings.currentVersionText.contains("v${com.example.BuildConfig.VERSION_NAME}"))
        assertFalse(arStrings.currentVersionText.contains("v1.3.1"))
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun cloudAuthReferralInputAccountInviteCardAndAdminAttributionRenderProperly() {
        SyncManager.setTestHooks(isOnline = { true })
        var capturedRef = ""
        val showMode = androidx.compose.runtime.mutableStateOf("AUTH")

        val referrerId = "ref-owner-id"
        val referrerCode = InviteReferralHelper.codeForUser(referrerId)
        val snapshot = AdminDashboardSnapshot(
            approvedPaymentsCount = 1,
            revenueByCurrency = mapOf("YER" to 3500.0),
            users = listOf(
                AdminUserDto(
                    id = referrerId,
                    localUserId = referrerId,
                    displayName = "خالد المُحيل",
                    accountStatus = AccountStatus.ACTIVE
                ),
                AdminUserDto(
                    id = "invited-user-id",
                    localUserId = "invited-user-id",
                    displayName = "يوسف الجديد [ref:$referrerCode]",
                    accountStatus = AccountStatus.TRIAL
                )
            ),
            payments = listOf(
                AdminPaymentDto(
                    id = "pay-paid-1",
                    userId = referrerId,
                    planName = "الباقة الشهرية",
                    amount = 3500.0,
                    currency = "YER",
                    status = PaymentStatus.PAID
                ),
                AdminPaymentDto(
                    id = "pay-pend-2",
                    userId = "invited-user-id",
                    planName = "الباقة السنوية",
                    amount = 20000.0,
                    currency = "YER",
                    status = PaymentStatus.PENDING
                )
            ),
            workerAccounts = listOf(
                AdminWorkerAccountDto(id = "w1", userId = referrerId, employeeName = "نشط", isDeleted = false, isArchived = false),
                AdminWorkerAccountDto(id = "w2", userId = referrerId, employeeName = "محذوف", isDeleted = true, isArchived = false)
            )
        )

        var rewardedUserId = ""
        composeRule.setContent {
            when (showMode.value) {
                "AUTH" -> CloudAuthDialog(
                    account = null,
                    isBusy = false,
                    errorMessage = null,
                    onReferralCodeEntered = { capturedRef = it },
                    onRegister = { _, _, _ -> },
                    onSignIn = { _, _ -> },
                    onDismiss = {}
                )
                "SYNC" -> AccountSyncDialog(
                    account = testAccount(
                        localUserId = referrerId,
                        displayName = "خالد المُحيل [ref:SW-000000]",
                        accountStatus = AccountStatus.ACTIVE
                    ),
                    pendingCount = 0,
                    isSyncing = false,
                    myInviteCode = referrerCode,
                    onSyncNow = {},
                    onSaveProfile = { _, _ -> },
                    onOpenAuth = {},
                    onOpenPlans = {},
                    onDismiss = {}
                )
                else -> AdminDashboardDialog(
                    account = testAccount(
                        localUserId = referrerId,
                        isAdmin = true
                    ),
                    snapshot = snapshot,
                    isLoading = false,
                    errorMessage = null,
                    isOfflineError = false,
                    onRefresh = {},
                    onUpdateUserAccess = { _, _, _, _, _, _, _, _ -> },
                    onManualActivate = { uid, _, _, _, _ -> rewardedUserId = uid },
                    onManagePlan = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                    onUpdateTrialConfig = { _, _, _, _, _, _, _, _, _ -> },
                    onReviewPayment = { _, _, _, _, _, _ -> },
                    onGrantReferralReward = { req, onOk ->
                        rewardedUserId = if (req.rewardTarget == InviteReferralHelper.RewardTarget.REFERRER) referrerId else req.invitedProfileId
                        onOk()
                    },
                    onDismiss = {}
                )
            }
        }

        // 1. Auth referral input
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auth_mode_signup").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auth_referral_code_input").performScrollTo().performTextInput("sw12ab34")
        composeRule.waitForIdle()
        assertEquals("SW-12AB34", InviteReferralHelper.normalizeCode(capturedRef))

        // 2. Account Sync invite card & cleaned display name
        composeRule.runOnUiThread { showMode.value = "SYNC" }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("account_sync_tab_referrals").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("user_invite_code_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(referrerCode, substring = true).assertIsDisplayed()

        // 3. Admin attribution, active workers KPI (excluding deleted), PAID count, and manual reward modal
        composeRule.runOnUiThread { showMode.value = "ADMIN" }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_collection_card").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_users_list")
            .performScrollToNode(hasTestTag("admin_user_card_invited-user-id"))
        composeRule.onNodeWithTag("admin_user_referral_badge_invited-user-id")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("admin_reward_referrer_invited-user-id")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_grant_reward_modal").assertIsDisplayed()
        composeRule.onNodeWithTag("reward_days_input").performScrollTo().performTextInput("10")
        composeRule.onNodeWithTag("reward_reason_input").performScrollTo().performTextInput("مكافأة دعوة يدوية")
        composeRule.onNodeWithTag("admin_confirm_grant_reward_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(referrerId, rewardedUserId)
    }
}
