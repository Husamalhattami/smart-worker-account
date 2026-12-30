package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.sync.CloudRecoveryOutcome
import com.example.sync.PlansRefreshOutcome
import com.example.sync.SupabaseClient
import org.json.JSONArray
import org.robolectric.Shadows
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.data.CurrencyItem
import com.example.data.LeaveRecord
import com.example.data.PieceType
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AccountStatus
import com.example.sync.CachedPlanEntity
import com.example.sync.DeviceIdentityProvider
import com.example.sync.DeviceMetadata
import com.example.sync.LocalAccountEntity
import com.example.sync.LocalInstallEventEntity
import com.example.sync.MoneyUtils
import com.example.sync.RecoveredCloudData
import com.example.sync.ServerAccountStatus
import com.example.sync.ServerPlanDto
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.SyncQueueItemEntity
import com.example.sync.SyncRunResult
import com.example.sync.TransportCallResult
import com.example.sync.AuthActionResult
import com.example.ui.SubscriptionPaywallDialog
import com.example.ui.WorkerAccountsDialog
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudRecoveryAndCurrencyTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val createdViewModels = mutableListOf<SalaryViewModel>()

    private fun locateRepoFile(relativePath: String): File {
        return listOf(File(relativePath), File("..", relativePath)).firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath")
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.deleteDatabase("core_sync_database")
        context.deleteDatabase("salary_friend_database")
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        SyncManager.resetTestHooks()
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
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun fullCloudSyncAndEmailSignInRecoveryRestoresAllWorkersTransactionsSalariesLeavesPiecesAndCurrencies() {
        runBlocking(Dispatchers.IO) {
        val nowMs = 1_760_500_000_000L
        val worker1 = "أحمد اليافعي"
        val worker2 = "خالد السعودي"
        val expectedCloudLocalUserId = "cloud-loc-uuid-recovery-1"

        // In-memory Supabase user cloud storage
        val cloudWorkers = mutableMapOf<String, JSONObject>()
        val cloudTransactions = mutableMapOf<String, JSONObject>()
        val cloudSalaryHistories = mutableMapOf<String, JSONObject>()
        val cloudLeaves = mutableMapOf<String, JSONObject>()
        val cloudPieceTypes = mutableMapOf<String, JSONObject>()
        val cloudCurrencies = mutableMapOf<String, JSONObject>()

        val cloudTransport = object : FakeSupabaseTransport() {
            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-cloud-1",
                        localUserId = expectedCloudLocalUserId,
                        displayName = "حسام",
                        email = "worker@example.com",
                        accountStatus = AccountStatus.TRIAL,
                        canWrite = true,
                        trialStartedAt = nowMs,
                        trialEndsAt = nowMs + 30L * 86_400_000L,
                        accessUntil = nowMs + 30L * 86_400_000L,
                        serverNow = nowMs
                    )
                )
            }

            override suspend fun processSyncBatch(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                events: List<SyncQueueItemEntity>
            ): TransportCallResult<ServerAccountStatus> {
                events.forEach { ev ->
                    val p = JSONObject(ev.payloadJson)
                    when (ev.entityType) {
                        "WORKER" -> {
                            val k = p.optString("local_worker_key")
                            cloudWorkers[k] = JSONObject(p.toString())
                                .put("is_deleted", ev.operation == "DELETE")
                                .put("updated_at_ms", ev.createdAt)
                        }
                        "TRANSACTION" -> {
                            val cuuid = p.optString("client_uuid")
                            cloudTransactions[cuuid] = JSONObject(p.toString())
                                .put("tx_timestamp", p.optLong("timestamp"))
                                .put("updated_at_ms", ev.createdAt)
                        }
                        "SALARY_HISTORY" -> {
                            val cuuid = p.optString("client_uuid")
                            cloudSalaryHistories[cuuid] = JSONObject(p.toString())
                                .put("updated_at_ms", ev.createdAt)
                        }
                        "LEAVE" -> {
                            val cuuid = p.optString("client_uuid")
                            cloudLeaves[cuuid] = JSONObject(p.toString())
                                .put("updated_at_ms", ev.createdAt)
                        }
                        "PIECE_TYPE" -> {
                            val cuuid = p.optString("client_uuid")
                            cloudPieceTypes[cuuid] = JSONObject(p.toString())
                                .put("updated_at_ms", ev.createdAt)
                        }
                        "CURRENCY" -> {
                            val key = "${p.optString("local_worker_key")}::${p.optString("local_id")}"
                            cloudCurrencies[key] = JSONObject(p.toString())
                        }
                    }
                }
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-cloud-1",
                        localUserId = expectedCloudLocalUserId,
                        displayName = "حسام",
                        email = "worker@example.com",
                        accountStatus = AccountStatus.TRIAL,
                        canWrite = true,
                        trialStartedAt = nowMs,
                        trialEndsAt = nowMs + 30L * 86_400_000L,
                        accessUntil = nowMs + 30L * 86_400_000L,
                        serverNow = nowMs,
                        ackedEventIds = events.map { it.eventId }.toSet()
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
                        workers = cloudWorkers.values.toList(),
                        transactions = cloudTransactions.values.toList(),
                        salaryHistories = cloudSalaryHistories.values.toList(),
                        leaves = cloudLeaves.values.toList(),
                        pieceTypes = cloudPieceTypes.values.toList(),
                        currencies = cloudCurrencies.values.toList()
                    )
                )
            }
        }

        SyncManager.setTestHooks(testTransport = cloudTransport, isOnline = { true }, wallClock = { nowMs })

        // Step A: Create rich local data across 2 workers + custom currency
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit()
            .putStringSet("registered_users", setOf(worker1, worker2))
            .putString("active_user", worker1)
            .apply()

        val db1 = AppDatabase.getDatabaseForUser(context, worker1)
        val settings1 = SalarySettings(
            id = 1,
            employeeName = worker1,
            workMode = "MONTHLY",
            monthlySalary = 150_000.0,
            currency = "ريال يمني",
            openingBalance = 5000.0,
            updatedAt = nowMs
        )
        val tx1 = Transaction(
            clientUuid = "tx-w1-1",
            type = "SPENDING",
            amount = 2500.0,
            timestamp = nowMs,
            voiceText = "غداء ومواصلات",
            updatedAt = nowMs
        )
        val sh1 = SalaryHistory(
            clientUuid = "sh-w1-1",
            monthlySalary = 150_000.0,
            dailyRate = 5000.0,
            effectiveStartDate = nowMs,
            note = "تثبيت الراتب",
            updatedAt = nowMs
        )
        val lv1 = LeaveRecord(
            clientUuid = "lv-w1-1",
            startDate = nowMs,
            endDate = nowMs + 86_400_000L,
            reason = "إجازة مرضية",
            createdAt = nowMs,
            updatedAt = nowMs
        )
        val pt1 = PieceType(
            clientUuid = "pt-w1-1",
            name = "تفصيل ثوب",
            unitPrice = 3500.0,
            createdAt = nowMs,
            updatedAt = nowMs
        )
        val customCurrency = CurrencyItem(
            id = "CUSTOM_999",
            name = "دينار ذهبي",
            symbol = "د.ذ",
            flag = "🪙",
            isCustom = true
        )

        db1.salaryDao().insertOrUpdateSalarySettings(settings1)
        db1.transactionDao().insertTransaction(tx1)
        db1.salaryHistoryDao().insertSalaryHistory(sh1)
        db1.leaveDao().insertLeave(lv1)
        db1.pieceTypeDao().insertPieceType(pt1)
        db1.currencyDao().insertCurrency(customCurrency)

        val db2 = AppDatabase.getDatabaseForUser(context, worker2)
        val settings2 = SalarySettings(
            id = 1,
            employeeName = worker2,
            workMode = "PIECE",
            monthlySalary = 0.0,
            currency = "ريال سعودي",
            updatedAt = nowMs
        )
        val tx2 = Transaction(
            clientUuid = "tx-w2-1",
            type = "PIECE",
            amount = 150.0,
            pieceName = "باب ألمنيوم",
            pieceQuantity = 2.0,
            pieceUnitPrice = 75.0,
            timestamp = nowMs,
            updatedAt = nowMs
        )
        db2.salaryDao().insertOrUpdateSalarySettings(settings2)
        db2.transactionDao().insertTransaction(tx2)

        SyncManager.enqueueWorkerSettings(context, worker1, settings1)
        SyncManager.enqueueTransaction(context, worker1, tx1)
        SyncManager.enqueueSalaryHistory(context, worker1, sh1)
        SyncManager.enqueueLeave(context, worker1, lv1)
        SyncManager.enqueuePieceType(context, worker1, pt1)
        SyncManager.enqueueCurrency(context, worker1, customCurrency)
        SyncManager.enqueueWorkerSettings(context, worker2, settings2)
        SyncManager.enqueueTransaction(context, worker2, tx2)

        // Step B: Sync everything to Supabase
        val syncRes = SyncManager.syncNow(context)
        assertTrue(syncRes is SyncRunResult.Success)
        assertEquals(0, SyncDatabase.getInstance(context).syncDao().getPendingCountDirect())
        assertEquals(2, cloudWorkers.size)
        assertEquals(2, cloudTransactions.size)
        assertEquals(1, cloudSalaryHistories.size)
        assertEquals(1, cloudLeaves.size)
        assertEquals(1, cloudPieceTypes.size)
        assertTrue(cloudCurrencies.containsKey("$worker1::CUSTOM_999"))

        // Step C: Simulate complete uninstall / switching to a fresh phone
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.deleteDatabase("core_sync_database")
        context.deleteDatabase("salary_friend_database")
        context.deleteDatabase(AppDatabase.getDatabaseNameForUser(worker1))
        context.deleteDatabase(AppDatabase.getDatabaseNameForUser(worker2))
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().apply()

        // Step D: Sign in with the same email on the clean device -> restore ALL local Room data
        val signInRes = SyncManager.signInCloudCredentials(context, "worker@example.com", "secret123")
        assertTrue(signInRes is AuthActionResult.Success)
        val recoveredSuccess = signInRes as AuthActionResult.Success
        assertEquals(2, recoveredSuccess.recoveredWorkersCount)
        assertEquals(expectedCloudLocalUserId, DeviceIdentityProvider.getOrCreateLocalUserId(context))

        val prefsAfter = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val regAfter = prefsAfter.getStringSet("registered_users", emptySet()) ?: emptySet()
        assertTrue(regAfter.contains(worker1))
        assertTrue(regAfter.contains(worker2))
        assertNotNull(prefsAfter.getString("active_user", null))

        // Verify Worker 1 complete Room restoration
        val restoredDb1 = AppDatabase.getDatabaseForUser(context, worker1)
        val restoredSettings1 = restoredDb1.salaryDao().getSalarySettingsDirect()!!
        assertEquals(worker1, restoredSettings1.employeeName)
        assertEquals(150_000.0, restoredSettings1.monthlySalary, 0.01)
        assertEquals("ريال يمني", restoredSettings1.currency)

        val restoredTxs1 = restoredDb1.transactionDao().getAllTransactionsDirect()
        assertEquals(1, restoredTxs1.size)
        assertEquals("tx-w1-1", restoredTxs1.first().clientUuid)
        assertEquals(2500.0, restoredTxs1.first().amount, 0.01)

        val restoredSh1 = restoredDb1.salaryHistoryDao().getAllSalaryHistoriesDirect()
        assertEquals(1, restoredSh1.size)
        assertEquals("sh-w1-1", restoredSh1.first().clientUuid)

        val restoredLv1 = restoredDb1.leaveDao().getAllLeavesDirect()
        assertEquals(1, restoredLv1.size)
        assertEquals("إجازة مرضية", restoredLv1.first().reason)

        val restoredPt1 = restoredDb1.pieceTypeDao().getAllPieceTypesDirect()
        assertEquals(1, restoredPt1.size)
        assertEquals("تفصيل ثوب", restoredPt1.first().name)

        val restoredCurrencies1 = restoredDb1.currencyDao().getAllCurrenciesDirect()
        assertTrue("Default currencies must be seeded", restoredCurrencies1.any { it.id == "YER" })
        assertTrue("Default SAR currency must be seeded", restoredCurrencies1.any { it.id == "SAR" })
        val restoredCustom = restoredCurrencies1.firstOrNull { it.id == "CUSTOM_999" }
        assertNotNull("Custom currency must be restored", restoredCustom)
        assertEquals("دينار ذهبي", restoredCustom?.name)
        assertEquals("د.ذ", restoredCustom?.symbol)

        // Verify Worker 2 complete Room restoration
        val restoredDb2 = AppDatabase.getDatabaseForUser(context, worker2)
        val restoredSettings2 = restoredDb2.salaryDao().getSalarySettingsDirect()!!
        assertEquals("PIECE", restoredSettings2.workMode)
        assertEquals("ريال سعودي", restoredSettings2.currency)
        assertEquals(1, restoredDb2.transactionDao().getAllTransactionsDirect().size)
        }
    }

    @Test
    fun emailSignInViaViewModelAfterFreshInstallRestoresRegisteredUsersActiveUserAndSwitcherUi() {
        val nowMs = 1_760_600_000_000L
        val workerDefaultName = "محمود الحميري"
        val workerSecond = "ياسين التعزي"

        val transport = object : FakeSupabaseTransport() {
            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-vm-1",
                    localUserId = "loc-vm-1",
                    displayName = "حساب المالك",
                    email = "owner@example.com",
                    accountStatus = AccountStatus.ACTIVE,
                    canWrite = true,
                    accessUntil = nowMs + 30L * 86_400_000L,
                    serverNow = nowMs
                )
            )

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> = TransportCallResult.Success(
                RecoveredCloudData(
                    found = true,
                    workers = listOf(
                        // Legacy "default" key with employee_name should normalize into workerDefaultName
                        JSONObject()
                            .put("local_worker_key", "default")
                            .put("employee_name", workerDefaultName)
                            .put("work_mode", "MONTHLY")
                            .put("monthly_salary", 120000.0)
                            .put("currency", "ريال يمني")
                            .put("updated_at_ms", nowMs),
                        JSONObject()
                            .put("local_worker_key", workerSecond)
                            .put("employee_name", workerSecond)
                            .put("work_mode", "PIECE")
                            .put("monthly_salary", 0.0)
                            .put("currency", "ريال سعودي")
                            .put("updated_at_ms", nowMs)
                    ),
                    transactions = listOf(
                        JSONObject()
                            .put("client_uuid", "vm-tx-1")
                            .put("local_worker_key", "default")
                            .put("type", "SPENDING")
                            .put("amount", 1500.0)
                            .put("tx_timestamp", nowMs)
                            .put("updated_at_ms", nowMs)
                    ),
                    salaryHistories = listOf(
                        JSONObject()
                            .put("client_uuid", "vm-sh-1")
                            .put("local_worker_key", "default")
                            .put("monthly_salary", 120000.0)
                            .put("daily_rate", 4000.0)
                            .put("effective_start_date", nowMs)
                            .put("note", "راتب بعد الاستعادة")
                            .put("updated_at_ms", nowMs)
                    ),
                    leaves = listOf(
                        JSONObject()
                            .put("client_uuid", "vm-lv-1")
                            .put("local_worker_key", "default")
                            .put("start_date", nowMs)
                            .put("reason", "إجازة استثنائية")
                            .put("created_at", nowMs)
                            .put("updated_at_ms", nowMs)
                    ),
                    pieceTypes = listOf(
                        JSONObject()
                            .put("client_uuid", "vm-pt-1")
                            .put("local_worker_key", workerSecond)
                            .put("name", "خياطة قميص")
                            .put("unit_price", 20.0)
                            .put("created_at", nowMs)
                            .put("updated_at_ms", nowMs)
                    ),
                    currencies = listOf(
                        // Server column name `local_currency_id` with blank worker key
                        JSONObject()
                            .put("local_worker_key", "")
                            .put("local_currency_id", "CUSTOM_CLOUD_77")
                            .put("name", "دينار سحابي")
                            .put("symbol", "د.س")
                            .put("flag", "💱")
                            .put("is_custom", true)
                    )
                )
            )
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = SalaryViewModel(app).also { createdViewModels.add(it) }

        var signInDone = false
        vm.signInCloudAccount("owner@example.com", "pass123456") {
            signInDone = true
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            signInDone
        }

        // ViewModel registeredUsers and activeUser must be populated with recovered workers
        assertTrue(vm.registeredUsers.value.contains(workerDefaultName))
        assertTrue(vm.registeredUsers.value.contains(workerSecond))
        assertFalse("Legacy 'default' alias must not appear when employee_name is set", vm.registeredUsers.value.contains("default"))
        assertEquals(workerDefaultName, vm.activeUser.value)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.settings.value?.employeeName == workerDefaultName &&
                vm.transactions.value.any { it.clientUuid == "vm-tx-1" } &&
                vm.salaryHistoriesState.value.any { it.clientUuid == "vm-sh-1" } &&
                vm.leavesState.value.any { it.clientUuid == "vm-lv-1" }
        }

        // Verify currency using `local_currency_id` is restored across recovered workers
        runBlocking(Dispatchers.IO) {
            val w1Currencies = AppDatabase.getDatabaseForUser(context, workerDefaultName).currencyDao().getAllCurrenciesDirect()
            val w2Currencies = AppDatabase.getDatabaseForUser(context, workerSecond).currencyDao().getAllCurrenciesDirect()
            assertTrue(w1Currencies.any { it.id == "CUSTOM_CLOUD_77" && it.name == "دينار سحابي" })
            assertTrue(w2Currencies.any { it.id == "CUSTOM_CLOUD_77" && it.name == "دينار سحابي" })
            assertTrue(AppDatabase.getDatabaseForUser(context, workerSecond).pieceTypeDao().getAllPieceTypesDirect().any { it.name == "خياطة قميص" })
        }

        // Verify recovered workers appear inside "تبديل الحسابات" (WorkerAccountsDialog)
        composeRule.setContent {
            WorkerAccountsDialog(
                currentActiveUser = vm.activeUser.value,
                registeredUsers = vm.registeredUsers.value,
                onDismiss = {},
                onLogin = {},
                onRegister = { _, _, _, _, _, _, _, _, _, _, _ -> },
                onDeleteUser = {}
            )
        }
        composeRule.onAllNodesWithText(workerDefaultName, substring = true)[0].assertExists()
        composeRule.onNodeWithText(workerSecond, substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun syncDatabaseMigration4To5PreservesDataAndPaywallShowsExactAdminCurrency() {
        val dbFile = context.getDatabasePath("core_sync_database")
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        // Create pre-existing SyncDatabase v4 on disk
        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL("CREATE TABLE `local_account` (`id` INTEGER NOT NULL, `localUserId` TEXT NOT NULL, `supabaseUserId` TEXT, `deviceId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `contactInfo` TEXT NOT NULL, `email` TEXT NOT NULL, `phone` TEXT NOT NULL, `accountStatus` TEXT NOT NULL, `trialStartedAt` INTEGER NOT NULL, `trialEndsAt` INTEGER NOT NULL, `accessUntil` INTEGER NOT NULL, `trialOperationsLimit` INTEGER NOT NULL, `trialOperationsUsed` INTEGER NOT NULL, `graceDays` INTEGER NOT NULL, `graceUntil` INTEGER, `adminNote` TEXT NOT NULL, `supportContact` TEXT NOT NULL, `adminWhatsappNumber` TEXT NOT NULL, `transferInstructions` TEXT NOT NULL, `activePlanName` TEXT NOT NULL, `canWrite` INTEGER NOT NULL, `serverTimeOffsetMs` INTEGER NOT NULL, `isAuthenticatedUser` INTEGER NOT NULL, `isAdmin` INTEGER NOT NULL, `lastSyncAt` INTEGER, `lastServerVerifiedAt` INTEGER, `lastElapsedRealtimeMs` INTEGER NOT NULL, `appVersion` TEXT NOT NULL, `accountLinked` INTEGER NOT NULL, `initialBackfillDone` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE `install_events_local` (`installId` TEXT NOT NULL, `localUserId` TEXT NOT NULL, `deviceId` TEXT NOT NULL, `appVersion` TEXT NOT NULL, `versionCode` INTEGER NOT NULL, `isUpgradedInstall` INTEGER NOT NULL, `installedAt` INTEGER NOT NULL, `sentToServer` INTEGER NOT NULL, `sentAt` INTEGER, PRIMARY KEY(`installId`))")
        sqlite.execSQL("CREATE TABLE `sync_queue` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `eventId` TEXT NOT NULL, `entityType` TEXT NOT NULL, `operation` TEXT NOT NULL, `localEntityKey` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `status` TEXT NOT NULL, `retryCount` INTEGER NOT NULL, `nextRetryAt` INTEGER NOT NULL, `lastError` TEXT, `createdAt` INTEGER NOT NULL, `syncedAt` INTEGER)")
        sqlite.execSQL("CREATE UNIQUE INDEX `index_sync_queue_eventId` ON `sync_queue` (`eventId`)")
        sqlite.execSQL("CREATE INDEX `index_sync_queue_status_nextRetryAt` ON `sync_queue` (`status`, `nextRetryAt`)")
        sqlite.execSQL("CREATE INDEX `index_sync_queue_entityType_localEntityKey` ON `sync_queue` (`entityType`, `localEntityKey`)")
        sqlite.execSQL("CREATE TABLE `cached_subscription_plans` (`id` TEXT NOT NULL, `code` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `billingPeriod` TEXT NOT NULL, `price` REAL NOT NULL, `currency` TEXT NOT NULL, `durationDays` INTEGER NOT NULL, `discountPercent` REAL NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE `cached_payments` (`id` TEXT NOT NULL, `clientUuid` TEXT NOT NULL, `planName` TEXT NOT NULL, `billingPeriod` TEXT NOT NULL, `amount` REAL NOT NULL, `currency` TEXT NOT NULL, `status` TEXT NOT NULL, `provider` TEXT NOT NULL, `transferReference` TEXT NOT NULL, `userNote` TEXT NOT NULL, `paidAt` INTEGER, `createdAt` INTEGER NOT NULL, `failureReason` TEXT NOT NULL, `isSyncedToServer` INTEGER NOT NULL, PRIMARY KEY(`id`))")

        sqlite.execSQL("INSERT INTO cached_subscription_plans VALUES ('p1', 'monthly_pro', 'الاشتراك الشهري', 'خطة شهرية', 'MONTHLY', 3000.0, 'YER', 30, 0.0)")
        sqlite.version = 4
        sqlite.close()

        val (refreshedAcc, cachedPlans) = runBlocking(Dispatchers.IO) {
            val upgraded = Room.databaseBuilder(context, SyncDatabase::class.java, "core_sync_database")
                .addMigrations(
                    SyncDatabase.MIGRATION_1_2,
                    SyncDatabase.MIGRATION_2_3,
                    SyncDatabase.MIGRATION_3_4,
                    SyncDatabase.MIGRATION_4_5,
                    SyncDatabase.MIGRATION_5_6,

                    SyncDatabase.MIGRATION_6_7
                )
                .allowMainThreadQueries()
                .build()

            val preservedPlans = upgraded.syncDao().getPlansDirect()
            assertEquals(1, preservedPlans.size)
            assertEquals("YER", preservedPlans.first().currency)
            assertEquals(3000.0, preservedPlans.first().price, 0.01)
            upgraded.close()
            SyncDatabase.resetInstanceForTests()
            emptyList<CachedPlanEntity>() to emptyList<CachedPlanEntity>()
        }

        // Verify server Admin-configured currency name, symbol, and price flow straight to Paywall UI without USD conversion
        val nowMs = 1_760_000_000_000L
        val sarTransport = object : FakeSupabaseTransport() {
            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-1",
                    localUserId = account.localUserId,
                    accountStatus = AccountStatus.EXPIRED,
                    canWrite = false,
                    accessUntil = nowMs - 10_000L,
                    plans = listOf(
                        ServerPlanDto(
                            id = "p-sar",
                            code = "monthly_sar",
                            name = "الباقة السعودية",
                            description = "شهري",
                            billingPeriod = "MONTHLY",
                            price = 25.0,
                            currency = "SAR",
                            currencyName = "ريال سعودي",
                            currencySymbol = "ر.س",
                            durationDays = 30,
                            discountPercent = 0.0
                        ),
                        ServerPlanDto(
                            id = "p-yer",
                            code = "yearly_yer",
                            name = "الباقة اليمنية",
                            description = "سنوي",
                            billingPeriod = "YEARLY",
                            price = 24000.0,
                            currency = "YER",
                            currencyName = "ريال يمني",
                            currencySymbol = "ر.ي",
                            durationDays = 365,
                            discountPercent = 0.0
                        )
                    ),
                    serverNow = nowMs
                )
            )
        }
        SyncManager.setTestHooks(testTransport = sarTransport, isOnline = { true }, wallClock = { nowMs })
        val (refreshedAccLoaded, cachedPlansLoaded) = runBlocking(Dispatchers.IO) {
            SyncManager.ensureInitializedOffline(context)
            val acc = SyncManager.refreshStatusFromServer(context)!!
            val plans = SyncDatabase.getInstance(context).syncDao().getPlansDirect()
            acc to plans
        }
        assertEquals(2, cachedPlansLoaded.size)
        val refreshedAccFinal = refreshedAccLoaded
        val cachedPlansFinal = cachedPlansLoaded

        composeRule.setContent {
            SubscriptionPaywallDialog(
                account = refreshedAccFinal,
                plans = cachedPlansFinal,
                payments = emptyList(),
                isBusy = false,
                onSubmitManualPayment = { _, _, _, _ -> },
                onRefreshStatus = {},
                onOpenAuth = {},
                onExportBackup = {},
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText("25.00 ر.س (ريال سعودي)", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("24000.00 ر.ي (ريال يمني)", substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("USD", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun supabaseSchemaWebhookAndAdminDashboardEnforceUnifiedCurrenciesAndFullPull() {
        val sql = locateRepoFile("supabase/schema_phase2_subscriptions.sql").readText()
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS public.worker_currencies"))
        assertTrue(sql.contains("WHEN 'CURRENCY' THEN"))
        assertTrue(sql.contains("local_worker_key"))
        assertTrue(sql.contains("local_currency_id"))
        assertTrue(sql.contains("'worker_accounts',"))
        assertTrue(sql.contains("'workers',"))
        assertTrue(sql.contains("'transactions',"))
        assertTrue(sql.contains("'salary_histories',"))
        assertTrue(sql.contains("'leaves',"))
        assertTrue(sql.contains("'piece_types',"))
        assertTrue(sql.contains("'currencies',"))
        assertTrue(sql.contains("currency_name"))
        assertTrue(sql.contains("currency_symbol"))
        assertTrue(sql.contains("resolve_currency_metadata"))

        val webhookTs = locateRepoFile("supabase/functions/payment-webhook/index.ts").readText()
        assertFalse("payment-webhook must not default currency to USD", webhookTs.contains("?? \"USD\""))
        assertTrue(webhookTs.contains("!providerPaymentId || !currency"))

        val dashboardHtml = locateRepoFile("admin-dashboard/index.html").readText()
        assertTrue(dashboardHtml.contains("حسابات العمال داخل المستخدمين"))
        assertTrue(dashboardHtml.contains("renderWorkerAccounts"))
        assertTrue(dashboardHtml.contains("planCurrencyName"))
        assertTrue(dashboardHtml.contains("planCurrencySymbol"))
        assertTrue(dashboardHtml.contains("p_currency_name"))
        assertTrue(dashboardHtml.contains("p_currency_symbol"))
        assertTrue(dashboardHtml.contains("revenue_by_currency"))
        assertFalse("admin-dashboard must not hardcode USD price default", dashboardHtml.contains("value=\"4.99\""))
    }

    @Test
    fun signOutThenSignInAndRepeatedManualRecoveryDoNotDuplicateWorkersOrRecords() {
        val nowMs = 1_760_700_000_000L
        val workerA = "علي اليماني"
        val workerB = "سالم العدني"

        var shouldFailPull = false
        val recoveryTransport = object : FakeSupabaseTransport() {
            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-idem-1",
                    localUserId = "loc-idem-1",
                    displayName = "حسام",
                    email = "idem@example.com",
                    accountStatus = AccountStatus.ACTIVE,
                    canWrite = true,
                    accessUntil = nowMs + 30L * 86_400_000L,
                    serverNow = nowMs
                )
            )

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> {
                if (shouldFailPull) {
                    return TransportCallResult.HttpError(503, "Service Unavailable", isRetryable = true)
                }
                return TransportCallResult.Success(
                    RecoveredCloudData(
                        found = true,
                        workers = listOf(
                            JSONObject()
                                .put("local_worker_key", workerA)
                                .put("employee_name", workerA)
                                .put("work_mode", "MONTHLY")
                                .put("monthly_salary", 100_000.0)
                                .put("currency", "ريال يمني")
                                .put("updated_at_ms", nowMs),
                            JSONObject()
                                .put("local_worker_key", workerB)
                                .put("employee_name", workerB)
                                .put("work_mode", "MONTHLY")
                                .put("monthly_salary", 80_000.0)
                                .put("currency", "ريال يمني")
                                .put("updated_at_ms", nowMs)
                        ),
                        transactions = listOf(
                            JSONObject()
                                .put("client_uuid", "idem-tx-a1")
                                .put("local_worker_key", workerA)
                                .put("type", "DRAW")
                                .put("amount", 5000.0)
                                .put("tx_timestamp", nowMs)
                                .put("updated_at_ms", nowMs),
                            JSONObject()
                                .put("client_uuid", "idem-tx-b1")
                                .put("local_worker_key", workerB)
                                .put("type", "SPENDING")
                                .put("amount", 1500.0)
                                .put("tx_timestamp", nowMs)
                                .put("updated_at_ms", nowMs)
                        )
                    )
                )
            }
        }

        SyncManager.setTestHooks(testTransport = recoveryTransport, isOnline = { true }, wallClock = { nowMs })

        runBlocking(Dispatchers.IO) {
            // First sign-in
            val firstSignIn = SyncManager.signInCloudCredentials(context, "idem@example.com", "pass123456")
            assertTrue(firstSignIn is AuthActionResult.Success)
            assertEquals(2, (firstSignIn as AuthActionResult.Success).recoveredWorkersCount)

            // Sign out and wipe local prefs to simulate sign-out -> clean login with same email
            SyncManager.signOutCloudAccount(context)
            context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()

            val secondSignIn = SyncManager.signInCloudCredentials(context, "idem@example.com", "pass123456")
            assertTrue(secondSignIn is AuthActionResult.Success)

            // Also run manual recovery repeatedly
            val manual1 = SyncManager.recoverCloudDataNow(context)
            val manual2 = SyncManager.recoverCloudDataNow(context)
            assertTrue(manual1 is CloudRecoveryOutcome.Success)
            assertTrue(manual2 is CloudRecoveryOutcome.Success)

            val regUsers = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
                .getStringSet("registered_users", emptySet()) ?: emptySet()
            assertEquals(2, regUsers.size)
            assertTrue(regUsers.contains(workerA))
            assertTrue(regUsers.contains(workerB))

            // Verify zero transaction duplication in either worker DB
            assertEquals(1, AppDatabase.getDatabaseForUser(context, workerA).transactionDao().getAllTransactionsDirect().size)
            assertEquals(1, AppDatabase.getDatabaseForUser(context, workerB).transactionDao().getAllTransactionsDirect().size)

            // Verify RPC failure is NOT treated as success
            shouldFailPull = true
            val failedRecovery = SyncManager.recoverCloudDataNow(context)
            assertTrue("Failed pull_user_cloud_data must return Error", failedRecovery is CloudRecoveryOutcome.Error)
            assertTrue((failedRecovery as CloudRecoveryOutcome.Error).message.isNotBlank())
        }

        // Verify WorkerAccountsDialog shows busy progress & disables recover button while recovering
        composeRule.setContent {
            WorkerAccountsDialog(
                currentActiveUser = workerA,
                registeredUsers = listOf(workerA, workerB),
                onDismiss = {},
                onLogin = {},
                onRegister = { _, _, _, _, _, _, _, _, _, _, _ -> },
                onDeleteUser = {},
                isRecovering = true,
                onRecoverFromCloud = {}
            )
        }
        composeRule.onNodeWithTag("worker_dialog_recovery_progress").assertIsDisplayed()
        composeRule.onNodeWithTag("worker_dialog_recover_cloud_button").assertIsNotEnabled()
    }

    @Test
    fun availablePlansParsingCachesPlansOfflineAndFailedRefreshPreservesCacheAndShowsBanner() {
        val nowMs = 1_760_800_000_000L

        // 1. Verify SupabaseClient.parseAccountStatus reads `available_plans` accurately
        val serverPayload = JSONObject()
            .put("found", true)
            .put("profile_id", "prof-plans-1")
            .put("local_user_id", "loc-plans-1")
            .put("account_status", AccountStatus.EXPIRED)
            .put("can_write", false)
            .put("access_until", nowMs - 60_000L)
            .put("server_now", nowMs)
            .put(
                "available_plans",
                JSONArray().apply {
                    put(
                        JSONObject()
                            .put("id", "plan-m-yer")
                            .put("code", "monthly_yer")
                            .put("name", "الباقة الشهرية الذكية")
                            .put("description", "وصول كامل للمزامنة والنسخ الاحتياطي")
                            .put("billing_period", "MONTHLY")
                            .put("price", 3500.0)
                            .put("currency", "YER")
                            .put("currency_name", "ريال يمني")
                            .put("currency_symbol", "ر.ي")
                            .put("duration_days", 30)
                            .put("discount_percent", 0.0)
                    )
                }
            )
        val parsed = SupabaseClient.parseAccountStatus(serverPayload)
        assertEquals(1, parsed.plans.size)
        assertEquals("plan-m-yer", parsed.plans.first().id)
        assertEquals(3500.0, parsed.plans.first().price, 0.01)
        assertEquals("YER", parsed.plans.first().currency)
        assertEquals("ريال يمني", parsed.plans.first().currencyName)

        // 2. Refresh succeeds and caches plans in Room SyncDatabase
        var failNetwork = false
        val plansTransport = object : FakeSupabaseTransport() {
            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> {
                if (failNetwork) {
                    return TransportCallResult.NetworkError("انتهت مهلة الاتصال بالخادم")
                }
                return TransportCallResult.Success(parsed)
            }
        }
        SyncManager.setTestHooks(testTransport = plansTransport, isOnline = { true }, wallClock = { nowMs })
        val (errMsg, cachedAfterFailure, cachedAccount) = runBlocking(Dispatchers.IO) {
            SyncManager.ensureInitializedOffline(context)

            val okOutcome = SyncManager.refreshStatusFromServerWithOutcome(context)
            assertTrue(okOutcome is PlansRefreshOutcome.Success)
            val dao = SyncDatabase.getInstance(context).syncDao()
            val cachedAfterSuccess = dao.getPlansDirect()
            assertEquals(1, cachedAfterSuccess.size)
            assertEquals("الباقة الشهرية الذكية", cachedAfterSuccess.first().name)

            // 3. Failed refresh MUST preserve existing cached plans and return clear Arabic error
            failNetwork = true
            val errOutcome = SyncManager.refreshStatusFromServerWithOutcome(context)
            assertTrue(errOutcome is PlansRefreshOutcome.Error)
            val err = (errOutcome as PlansRefreshOutcome.Error).message
            assertTrue(err.contains("تعذر الاتصال") || err.contains("فشل"))

            val afterFail = dao.getPlansDirect()
            assertEquals("Cached plans must NOT be cleared on failed refresh", 1, afterFail.size)
            assertEquals(3500.0, afterFail.first().price, 0.01)

            Triple(err, afterFail, dao.getAccountDirect()!!)
        }

        // 4. Paywall displays cached plans offline alongside error banner AND always-visible refresh button
        composeRule.setContent {
            SubscriptionPaywallDialog(
                account = cachedAccount,
                plans = cachedAfterFailure,
                payments = emptyList(),
                isBusy = false,
                plansSyncError = errMsg,
                onSubmitManualPayment = { _, _, _, _ -> },
                onRefreshStatus = {},
                onOpenAuth = {},
                onExportBackup = {},
                onDismiss = {}
            )
        }
        composeRule.onNodeWithTag("plans_sync_error_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("الباقة الشهرية الذكية", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("3500.00 ر.ي", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("refresh_plans_now_button").performScrollTo().assertIsDisplayed()
    }
}
