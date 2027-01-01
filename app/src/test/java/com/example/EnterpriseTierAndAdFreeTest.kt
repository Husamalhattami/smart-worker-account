package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.AdminDashboardSnapshot
import com.example.sync.AdminPaymentDto
import com.example.sync.AdminUserDto
import com.example.sync.AdminWorkerAccountDto
import com.example.sync.AuthActionResult
import com.example.sync.LocalAccountEntity
import com.example.sync.PaymentStatus
import com.example.sync.ResolvedOAuthSession
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.ui.AdminDashboardDialog
import com.example.ui.MainMenuDialog
import com.example.util.AdMobManager
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EnterpriseTierAndAdFreeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        TestKeystoreSupport.install()
        AdMobManager.resetInitializationForTesting()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.deleteDatabase("core_sync_database")
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        AdMobManager.resetInitializationForTesting()
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        TestKeystoreSupport.uninstall()
    }

    private fun buildJwtWithClaims(sub: String, email: String, fullName: String): String {
        val header = Base64.encodeToString(
            """{"alg":"HS256","typ":"JWT"}""".toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val payloadObj = JSONObject()
            .put("sub", sub)
            .put("email", email)
            .put("user_metadata", JSONObject().put("full_name", fullName))
        val payload = Base64.encodeToString(
            payloadObj.toString().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "$header.$payload.sig"
    }

    @Test
    fun syncDatabaseMigration5To6_preservesRowsAndAddsTierAndWorkerDefaults() = runTest {
        val dbName = "test_sync_v5_migrate"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL(
            """
            CREATE TABLE `local_account` (
                `id` INTEGER NOT NULL,
                `localUserId` TEXT NOT NULL,
                `supabaseUserId` TEXT,
                `deviceId` TEXT NOT NULL,
                `displayName` TEXT NOT NULL,
                `contactInfo` TEXT NOT NULL,
                `email` TEXT NOT NULL,
                `phone` TEXT NOT NULL,
                `accountStatus` TEXT NOT NULL,
                `trialStartedAt` INTEGER NOT NULL,
                `trialEndsAt` INTEGER NOT NULL,
                `accessUntil` INTEGER NOT NULL,
                `trialOperationsLimit` INTEGER NOT NULL,
                `trialOperationsUsed` INTEGER NOT NULL,
                `graceDays` INTEGER NOT NULL,
                `graceUntil` INTEGER,
                `adminNote` TEXT NOT NULL,
                `supportContact` TEXT NOT NULL,
                `adminWhatsappNumber` TEXT NOT NULL,
                `transferInstructions` TEXT NOT NULL,
                `activePlanName` TEXT NOT NULL,
                `canWrite` INTEGER NOT NULL,
                `serverTimeOffsetMs` INTEGER NOT NULL,
                `isAuthenticatedUser` INTEGER NOT NULL,
                `isAdmin` INTEGER NOT NULL,
                `lastSyncAt` INTEGER,
                `lastServerVerifiedAt` INTEGER,
                `lastElapsedRealtimeMs` INTEGER NOT NULL,
                `appVersion` TEXT NOT NULL,
                `accountLinked` INTEGER NOT NULL,
                `initialBackfillDone` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            CREATE TABLE `install_events_local` (
                `installId` TEXT NOT NULL,
                `localUserId` TEXT NOT NULL,
                `deviceId` TEXT NOT NULL,
                `appVersion` TEXT NOT NULL,
                `versionCode` INTEGER NOT NULL,
                `isUpgradedInstall` INTEGER NOT NULL,
                `installedAt` INTEGER NOT NULL,
                `sentToServer` INTEGER NOT NULL,
                `sentAt` INTEGER,
                PRIMARY KEY(`installId`)
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            CREATE TABLE `sync_queue` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `eventId` TEXT NOT NULL,
                `entityType` TEXT NOT NULL,
                `operation` TEXT NOT NULL,
                `localEntityKey` TEXT NOT NULL,
                `payloadJson` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `retryCount` INTEGER NOT NULL,
                `nextRetryAt` INTEGER NOT NULL,
                `lastError` TEXT,
                `createdAt` INTEGER NOT NULL,
                `syncedAt` INTEGER
            )
            """.trimIndent()
        )
        sqlite.execSQL("CREATE UNIQUE INDEX `index_sync_queue_eventId` ON `sync_queue` (`eventId`)")
        sqlite.execSQL("CREATE INDEX `index_sync_queue_status_nextRetryAt` ON `sync_queue` (`status`, `nextRetryAt`)")
        sqlite.execSQL("CREATE INDEX `index_sync_queue_entityType_localEntityKey` ON `sync_queue` (`entityType`, `localEntityKey`)")
        sqlite.execSQL(
            """
            CREATE TABLE `cached_subscription_plans` (
                `id` TEXT NOT NULL,
                `code` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `description` TEXT NOT NULL,
                `billingPeriod` TEXT NOT NULL,
                `price` REAL NOT NULL,
                `currency` TEXT NOT NULL,
                `currencyName` TEXT NOT NULL,
                `currencySymbol` TEXT NOT NULL,
                `durationDays` INTEGER NOT NULL,
                `discountPercent` REAL NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            CREATE TABLE `cached_payments` (
                `id` TEXT NOT NULL,
                `clientUuid` TEXT NOT NULL,
                `planName` TEXT NOT NULL,
                `billingPeriod` TEXT NOT NULL,
                `amount` REAL NOT NULL,
                `currency` TEXT NOT NULL,
                `currencyName` TEXT NOT NULL,
                `currencySymbol` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `provider` TEXT NOT NULL,
                `transferReference` TEXT NOT NULL,
                `userNote` TEXT NOT NULL,
                `paidAt` INTEGER,
                `createdAt` INTEGER NOT NULL,
                `failureReason` TEXT NOT NULL,
                `isSyncedToServer` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO `local_account` VALUES (
                1, 'loc-v5-1', NULL, 'dev-v5', 'سعيد القديم', '', 'old@example.com', '',
                'TRIAL', 1760000000000, 1762592000000, 1762592000000, 150, 12,
                3, NULL, '', '', '967778383570', 'حوالة', '', 1, 0,
                0, 0, NULL, NULL, 0, '1.3.3', 0, 1, 1760000000000
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO `cached_subscription_plans` VALUES (
                'plan-v5-1', 'monthly', 'باقة قديمة', 'وصف', 'MONTHLY', 3000.0, 'YER',
                'ريال يمني', 'ر.ي', 30, 0.0
            )
            """.trimIndent()
        )
        sqlite.version = 5
        sqlite.close()

        val upgraded = Room.databaseBuilder(context, SyncDatabase::class.java, dbName)
            .addMigrations(SyncDatabase.MIGRATION_5_6, SyncDatabase.MIGRATION_6_7)
            .allowMainThreadQueries()
            .build()

        val account = upgraded.syncDao().getAccountDirect()
        val plans = upgraded.syncDao().getPlansDirect()
        assertNotNull(account)
        assertEquals("سعيد القديم", account!!.displayName)
        assertEquals(AccountTier.INDIVIDUAL, account.accountTier)
        assertEquals(1, account.maxWorkers)

        assertEquals(1, plans.size)
        assertEquals("باقة قديمة", plans.first().name)
        assertEquals(AccountTier.INDIVIDUAL, plans.first().accountTier)
        assertEquals(1, plans.first().maxWorkers)

        upgraded.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun workerLimitEnforcesIndividualVsEnterpriseAndAdFreeMatchesEffectiveActiveStatus() {
        val nowMs = 1_762_000_000_000L
        SyncManager.setTestHooks(wallClock = { nowMs }, elapsedClock = { 1000L })

        val individualAcc = LocalAccountEntity(
            localUserId = "loc-ind",
            deviceId = "dev-ind",
            accountStatus = AccountStatus.TRIAL,
            trialStartedAt = nowMs - 86_400_000L,
            trialEndsAt = nowMs + 86_400_000L * 10,
            accessUntil = nowMs + 86_400_000L * 10,
            appVersion = "1.3.3",
            createdAt = nowMs - 86_400_000L,
            accountTier = AccountTier.INDIVIDUAL,
            maxWorkers = 1
        )
        assertTrue(SyncManager.canCreateAdditionalWorker(context, individualAcc, existingWorkersCount = 0))
        assertFalse(SyncManager.canCreateAdditionalWorker(context, individualAcc, existingWorkersCount = 1))
        assertFalse(SyncManager.isAdFreeAccount(context, individualAcc))

        val enterpriseActiveAcc = individualAcc.copy(
            accountStatus = AccountStatus.ACTIVE,
            accessUntil = nowMs + 86_400_000L * 30,
            accountTier = AccountTier.ENTERPRISE,
            maxWorkers = 5
        )
        assertTrue(SyncManager.canCreateAdditionalWorker(context, enterpriseActiveAcc, existingWorkersCount = 1))
        assertTrue(SyncManager.canCreateAdditionalWorker(context, enterpriseActiveAcc, existingWorkersCount = 4))
        assertFalse(SyncManager.canCreateAdditionalWorker(context, enterpriseActiveAcc, existingWorkersCount = 5))
        assertTrue(SyncManager.isAdFreeAccount(context, enterpriseActiveAcc))

        val expiredPaidAcc = enterpriseActiveAcc.copy(
            accessUntil = nowMs - 86_400_000L,
            graceUntil = nowMs - 1000L
        )
        assertFalse(SyncManager.isAdFreeAccount(context, expiredPaidAcc))

        AdMobManager.setAdsDisabled(true)
        assertTrue(AdMobManager.isAdsDisabled())
        AdMobManager.setAdsDisabled(false)
        assertFalse(AdMobManager.isAdsDisabled())
    }

    @Test
    fun completeGoogleIdTokenSignInExchangesTokenSavesSessionAndRecoversCloudData() = runTest {
        val nowMs = 1_762_500_000_000L
        SyncManager.ensureInitializedOffline(context)
        val jwt = buildJwtWithClaims(
            sub = "native-google-uid-42",
            email = "native.worker@gmail.com",
            fullName = "عبدالله الحداد"
        )
        var exchangedToken = ""
        var exchangedNonce = ""

        val transport = object : FakeSupabaseTransport() {
            override suspend fun signInWithGoogleIdToken(
                context: Context,
                idToken: String,
                rawNonce: String
            ): TransportCallResult<ResolvedOAuthSession> {
                exchangedToken = idToken
                exchangedNonce = rawNonce
                val session = SupabaseSession(
                    accessToken = jwt,
                    refreshToken = "native-refresh-42",
                    userId = "native-google-uid-42",
                    expiresAtMs = nowMs + 3_600_000L,
                    isAnonymous = false,
                    email = "native.worker@gmail.com"
                )
                SupabaseClient.saveSession(context, session)
                return TransportCallResult.Success(ResolvedOAuthSession(session, "عبدالله الحداد"))
            }
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val result = SyncManager.completeGoogleIdTokenSignIn(
            context = context,
            idToken = "google-id-token-xyz",
            rawNonce = "nonce-123"
        )

        assertTrue("Expected Success but got $result", result is AuthActionResult.Success)
        assertEquals("google-id-token-xyz", exchangedToken)
        assertEquals("nonce-123", exchangedNonce)

        val savedSession = SupabaseClient.getSavedSession(context)
        assertNotNull(savedSession)
        assertEquals("native.worker@gmail.com", savedSession!!.email)
        assertEquals("native-google-uid-42", savedSession.userId)

        val acc = SyncManager.getAccountDirect(context)!!
        assertEquals("native-google-uid-42", acc.supabaseUserId)
        assertEquals("native.worker@gmail.com", acc.email)
        assertTrue(acc.isAuthenticatedUser)
        assertTrue(acc.accountLinked)
    }

    @Test
    fun mainMenuDialogHidesPieceTypesInMonthlyModeAndShowsInPieceMode() {
        val modeState = androidx.compose.runtime.mutableStateOf("MONTHLY")
        composeRule.setContent {
            MainMenuDialog(
                workMode = modeState.value,
                onDismiss = {},
                onOpenAppSettings = {},
                onOpenUserSettings = {},
                onOpenBackup = {},
                onCheckUpdate = {},
                onOpenGuide = {},
                onOpenDeveloperInfo = {}
            )
        }
        assertEquals(
            0,
            composeRule.onAllNodesWithText("أصناف وأسعار القطع", substring = true)
                .fetchSemanticsNodes().size
        )

        composeRule.runOnUiThread { modeState.value = "PIECE" }
        composeRule.onNodeWithText("أصناف وأسعار القطع", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun adminDashboardShowsCollectionSummaryPriorityBannerTiersAndWorkerSuspension() {
        val nowMs = 1_762_600_000_000L
        SyncManager.setTestHooks(isOnline = { true })
        val adminAcc = LocalAccountEntity(
            id = 1,
            localUserId = "adm-boss",
            deviceId = "dev-boss",
            trialStartedAt = nowMs - 86_400_000L,
            accessUntil = nowMs + 86_400_000L * 30,
            appVersion = "1.3.3",
            isAuthenticatedUser = true,
            isAdmin = true,
            createdAt = nowMs - 86_400_000L
        )
        val snapshot = AdminDashboardSnapshot(
            users = listOf(
                AdminUserDto(
                    id = "u-active",
                    localUserId = "loc-active",
                    displayName = "حساب نشط عادي",
                    accountStatus = AccountStatus.ACTIVE,
                    rawStatus = AccountStatus.ACTIVE,
                    accessUntilMs = nowMs + 86_400_000L * 30,
                    accountTier = AccountTier.INDIVIDUAL,
                    maxWorkers = 1,
                    workersCount = 1
                ),
                AdminUserDto(
                    id = "u-pending",
                    localUserId = "loc-pending",
                    displayName = "مؤسسة البشائر للمقاولات",
                    accountStatus = AccountStatus.PENDING_PAYMENT,
                    rawStatus = AccountStatus.PENDING_PAYMENT,
                    accountTier = AccountTier.ENTERPRISE,
                    maxWorkers = 8,
                    workersCount = 3
                )
            ),
            payments = listOf(
                AdminPaymentDto(
                    id = "pay-rev-1",
                    userId = "u-pending",
                    userName = "مؤسسة البشائر للمقاولات",
                    planName = "باقة المؤسسة",
                    billingPeriod = "MONTHLY",
                    amount = 15000.0,
                    currency = "YER",
                    status = PaymentStatus.PENDING_REVIEW
                ),
                AdminPaymentDto(
                    id = "pay-app-1",
                    userId = "u-active",
                    userName = "حساب نشط عادي",
                    planName = "الباقة الشهرية",
                    billingPeriod = "MONTHLY",
                    amount = 3000.0,
                    currency = "YER",
                    status = PaymentStatus.APPROVED
                )
            ),
            workerAccounts = listOf(
                AdminWorkerAccountDto(
                    id = "wa-ent-1",
                    userId = "u-pending",
                    ownerDisplayName = "مؤسسة البشائر للمقاولات",
                    localWorkerKey = "سالم النجار",
                    employeeName = "سالم النجار",
                    monthlySalary = 120000.0,
                    currency = "ريال يمني",
                    isSuspended = false
                )
            ),
            paymentsTotal = 2,
            actionsTotal = 0,
            revenueByCurrency = linkedMapOf("YER" to 3000.0),
            approvedPaymentsCount = 1
        )

        var suspendedWorkerIdCalled = ""
        var suspendedFlagCalled = false

        composeRule.setContent {
            AdminDashboardDialog(
                account = adminAcc,
                snapshot = snapshot,
                isLoading = false,
                errorMessage = null,
                isOfflineError = false,
                onRefresh = {},
                onUpdateUserAccess = { _, _, _, _, _, _, _, _ -> },
                onManualActivate = { _, _, _, _, _ -> },
                onManagePlan = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                onUpdateTrialConfig = { _, _, _, _, _, _, _, _, _ -> },
                onReviewPayment = { _, _, _, _, _, _ -> },
                onSetWorkerSuspended = { workerAccountId, suspend, _, _ ->
                    suspendedWorkerIdCalled = workerAccountId
                    suspendedFlagCalled = suspend
                },
                onDismiss = {}
            )
        }

        // Urgent pending banner & financial collection card visible
        composeRule.onNodeWithTag("admin_pending_alert_banner").assertIsDisplayed()
        composeRule.onNodeWithText("طلب اشتراك بانتظار مراجعتك", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("admin_collection_card").assertExists()
        composeRule.onNodeWithText("التحصيل المالي", substring = true).assertExists()
        composeRule.onNodeWithText("معتمد: 1", substring = true).assertExists()

        // Enterprise & Individual badges on user cards
        composeRule.onNodeWithTag("admin_users_list")
            .performScrollToNode(hasTestTag("admin_user_card_u-pending"))
        composeRule.onNodeWithText("مؤسسة (8 عمال)").assertIsDisplayed()
        composeRule.onNodeWithText("العمال: 3/8").assertIsDisplayed()

        composeRule.onNodeWithTag("admin_users_list")
            .performScrollToNode(hasTestTag("admin_user_card_u-active"))
        composeRule.onNodeWithText("فردي (عامل واحد)").assertIsDisplayed()

        // Switch to Worker Accounts tab and trigger suspension toggle
        composeRule.onNodeWithTag("admin_tabs_row")
            .performScrollToNode(hasTestTag("admin_tab_worker_accounts"))
        composeRule.onNodeWithTag("admin_tab_worker_accounts").performClick()
        composeRule.onNodeWithTag("admin_worker_accounts_list")
            .performScrollToNode(hasTestTag("admin_worker_suspend_button_wa-ent-1"))
        composeRule.onNodeWithText("توقيف العامل مؤقتاً").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_worker_suspend_button_wa-ent-1").performClick()

        assertEquals("wa-ent-1", suspendedWorkerIdCalled)
        assertTrue(suspendedFlagCalled)
    }
}
