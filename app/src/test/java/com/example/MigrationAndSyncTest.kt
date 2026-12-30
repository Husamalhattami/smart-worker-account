package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.data.SalaryRepository
import com.example.data.Transaction
import com.example.sync.*
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationAndSyncTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        context.deleteDatabase("core_sync_database")
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        LicenseSecurityManager.clearForTests(context)
        SalaryRepository.setWriteAccessCheckerForTests(null)
        SyncManager.resetTestHooks()
        val config = Configuration.Builder().build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    @After
    fun tearDown() {
        SalaryRepository.setWriteAccessCheckerForTests(null)
        LicenseSecurityManager.clearForTests(context)
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun migration14To15_preservesAllExistingLocalRows() = runTest {
        val dbName = "test_v14_preserve_db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // Create authentic v14 schema + sample existing user data
        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL("CREATE TABLE `salary_settings` (`id` INTEGER NOT NULL, `monthlySalary` REAL NOT NULL, `startWorkDate` INTEGER NOT NULL, `stopWorkDate` INTEGER, `currency` TEXT NOT NULL, `standardSpendingAmount` REAL NOT NULL, `priorAbsenceCount` INTEGER NOT NULL, `priorSpendingsAmount` REAL NOT NULL, `priorDrawsAmount` REAL NOT NULL, `dailyReminderEnabled` INTEGER NOT NULL, `dailyReminderHour` INTEGER NOT NULL, `dailyReminderMinute` INTEGER NOT NULL, `employeeName` TEXT NOT NULL, `voiceEnabled` INTEGER NOT NULL, `openingBalance` REAL NOT NULL, `securityEnabled` INTEGER NOT NULL, `securityPin` TEXT NOT NULL, `biometricEnabled` INTEGER NOT NULL, `autoAddDailySpending` INTEGER NOT NULL, `isSpendingDeductedFromSalary` INTEGER NOT NULL, `isWorkPaused` INTEGER NOT NULL, `themeMode` TEXT NOT NULL, `appLanguage` TEXT NOT NULL, `workMode` TEXT NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `amount` REAL NOT NULL, `timestamp` INTEGER NOT NULL, `voiceNotePath` TEXT, `voiceText` TEXT, `pieceName` TEXT, `pieceQuantity` REAL NOT NULL, `pieceUnitPrice` REAL NOT NULL)")
        sqlite.execSQL("CREATE TABLE `currencies` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `symbol` TEXT NOT NULL, `flag` TEXT NOT NULL, `isCustom` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE `salary_histories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `monthlySalary` REAL NOT NULL, `dailyRate` REAL NOT NULL, `effectiveStartDate` INTEGER NOT NULL, `note` TEXT NOT NULL)")
        sqlite.execSQL("CREATE TABLE `leave_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startDate` INTEGER NOT NULL, `endDate` INTEGER, `reason` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        sqlite.execSQL("CREATE TABLE `piece_types` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `unitPrice` REAL NOT NULL, `createdAt` INTEGER NOT NULL)")

        sqlite.execSQL("INSERT INTO salary_settings VALUES (1, 180000.0, 1700000000000, NULL, 'ريال يمني', 2000.0, 0, 0.0, 0.0, 1, 5, 0, 'أحمد الصالح', 1, 5000.0, 0, '', 0, 0, 1, 0, 'DARK', 'ar', 'MONTHLY')")
        sqlite.execSQL("INSERT INTO transactions (type, amount, timestamp, voiceText, pieceName, pieceQuantity, pieceUnitPrice) VALUES ('SPENDING', 3500.0, 1700001000000, 'غداء', NULL, 0.0, 0.0)")
        sqlite.execSQL("INSERT INTO salary_histories (monthlySalary, dailyRate, effectiveStartDate, note) VALUES (180000.0, 6000.0, 1700000000000, 'أساسي')")
        sqlite.execSQL("INSERT INTO leave_records (startDate, endDate, reason, createdAt) VALUES (1700002000000, NULL, 'سفر', 1700002000000)")
        sqlite.execSQL("INSERT INTO piece_types (name, unitPrice, createdAt) VALUES ('ثوب', 1200.0, 1700000000000)")
        sqlite.version = 14
        sqlite.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        val settings = upgraded.salaryDao().getSalarySettingsDirect()
        val txs = upgraded.transactionDao().getAllTransactionsDirect()
        val histories = upgraded.salaryHistoryDao().getAllSalaryHistoriesDirect()
        val leaves = upgraded.leaveDao().getAllLeavesDirect()
        val pieces = upgraded.pieceTypeDao().getAllPieceTypesDirect()

        assertEquals("أحمد الصالح", settings?.employeeName)
        assertEquals(180000.0, settings?.monthlySalary ?: 0.0, 0.01)
        assertEquals(1, txs.size)
        assertTrue(txs.first().clientUuid.isNotBlank())
        assertEquals(1, histories.size)
        assertEquals(1, leaves.size)
        assertEquals(1, pieces.size)

        upgraded.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun offlineBootstrapAndIdempotentQueueSyncWithWorkManager() = runTest {
        val processedEventIds = linkedSetOf<String>()
        var serverDispatchCount = 0

        val fakeTransport = object : FakeSupabaseTransport() {
            override suspend fun processSyncBatch(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                events: List<SyncQueueItemEntity>
            ): TransportCallResult<ServerAccountStatus> {
                serverDispatchCount++
                // Fail first attempt to prove WorkManager / queue retries without duplication
                if (serverDispatchCount == 1) {
                    return TransportCallResult.NetworkError("Temporary offline")
                }
                val acked = events.map { it.eventId }.toSet()
                processedEventIds.addAll(acked)
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-1",
                        localUserId = account.localUserId,
                        accountStatus = AccountStatus.TRIAL,
                        canWrite = true,
                        trialStartedAt = account.trialStartedAt,
                        trialEndsAt = account.trialEndsAt,
                        accessUntil = account.accessUntil,
                        serverNow = account.createdAt + 1000L,
                        ackedEventIds = acked
                    )
                )
            }
        }
        SyncManager.setTestHooks(testTransport = fakeTransport)

        val account = SyncManager.ensureInitializedOffline(context)
        assertTrue(account.localUserId.isNotBlank())
        assertTrue(account.deviceId.isNotBlank())
        assertEquals(AccountStatus.TRIAL, account.accountStatus)
        assertEquals(5L, SyncManager.remainingTrialOrAccessDays(context, account))

        // Enqueue operations offline
        SyncManager.enqueueTransaction(context, "عامل_1", Transaction(type = "SPENDING", amount = 2500.0))
        SyncManager.enqueueTransaction(context, "عامل_1", Transaction(type = "DRAW", amount = 5000.0))

        val pendingBefore = SyncDatabase.getInstance(context).syncDao().getPendingCountDirect()
        assertEquals(2, pendingBefore)

        // First WorkManager run encounters simulated network error -> Retry
        val worker1 = TestListenableWorkerBuilder<SyncWorker>(context).build()
        val result1 = worker1.doWork()
        assertEquals(ListenableWorker.Result.retry(), result1)
        assertEquals(2, SyncDatabase.getInstance(context).syncDao().getPendingCountDirect())

        // Simulate retry backoff window elapsed
        SyncManager.setTestHooks(
            testTransport = fakeTransport,
            wallClock = { System.currentTimeMillis() + 120_000L }
        )

        // Second WorkManager run succeeds & drains queue without duplicates
        val worker2 = TestListenableWorkerBuilder<SyncWorker>(context).build()
        val result2 = worker2.doWork()
        assertEquals(ListenableWorker.Result.success(), result2)
        assertEquals(0, SyncDatabase.getInstance(context).syncDao().getPendingCountDirect())
        assertEquals(2, processedEventIds.size)
        assertTrue(SyncManager.getAccountDirect(context)?.accountLinked == true)
    }

    @Test
    fun syncDbMigration2To3_preservesAccountAndPayments() = runTest {
        val dbName = "test_sync_v2_to_v3"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL("CREATE TABLE `local_account` (`id` INTEGER NOT NULL, `localUserId` TEXT NOT NULL, `supabaseUserId` TEXT, `deviceId` TEXT NOT NULL, `displayName` TEXT NOT NULL, `contactInfo` TEXT NOT NULL, `email` TEXT NOT NULL, `phone` TEXT NOT NULL, `accountStatus` TEXT NOT NULL, `trialStartedAt` INTEGER NOT NULL, `trialEndsAt` INTEGER NOT NULL, `accessUntil` INTEGER NOT NULL, `trialOperationsLimit` INTEGER NOT NULL, `trialOperationsUsed` INTEGER NOT NULL, `graceDays` INTEGER NOT NULL, `graceUntil` INTEGER, `adminNote` TEXT NOT NULL, `supportContact` TEXT NOT NULL, `activePlanName` TEXT NOT NULL, `canWrite` INTEGER NOT NULL, `serverTimeOffsetMs` INTEGER NOT NULL, `isAuthenticatedUser` INTEGER NOT NULL, `lastSyncAt` INTEGER, `lastServerVerifiedAt` INTEGER, `lastElapsedRealtimeMs` INTEGER NOT NULL, `appVersion` TEXT NOT NULL, `accountLinked` INTEGER NOT NULL, `initialBackfillDone` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE `install_events_local` (`installId` TEXT NOT NULL, `localUserId` TEXT NOT NULL, `deviceId` TEXT NOT NULL, `appVersion` TEXT NOT NULL, `versionCode` INTEGER NOT NULL, `isUpgradedInstall` INTEGER NOT NULL, `installedAt` INTEGER NOT NULL, `sentToServer` INTEGER NOT NULL, `sentAt` INTEGER, PRIMARY KEY(`installId`))")
        sqlite.execSQL("CREATE TABLE `sync_queue` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `eventId` TEXT NOT NULL, `entityType` TEXT NOT NULL, `operation` TEXT NOT NULL, `localEntityKey` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `status` TEXT NOT NULL, `retryCount` INTEGER NOT NULL, `nextRetryAt` INTEGER NOT NULL, `lastError` TEXT, `createdAt` INTEGER NOT NULL, `syncedAt` INTEGER)")
        sqlite.execSQL("CREATE UNIQUE INDEX `index_sync_queue_eventId` ON `sync_queue` (`eventId`)")
        sqlite.execSQL("CREATE INDEX `index_sync_queue_status_nextRetryAt` ON `sync_queue` (`status`, `nextRetryAt`)")
        sqlite.execSQL("CREATE INDEX `index_sync_queue_entityType_localEntityKey` ON `sync_queue` (`entityType`, `localEntityKey`)")
        sqlite.execSQL("CREATE TABLE `cached_subscription_plans` (`id` TEXT NOT NULL, `code` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `billingPeriod` TEXT NOT NULL, `price` REAL NOT NULL, `currency` TEXT NOT NULL, `durationDays` INTEGER NOT NULL, `discountPercent` REAL NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE `cached_payments` (`id` TEXT NOT NULL, `amount` REAL NOT NULL, `currency` TEXT NOT NULL, `status` TEXT NOT NULL, `provider` TEXT NOT NULL, `paidAt` INTEGER, `createdAt` INTEGER NOT NULL, `failureReason` TEXT NOT NULL, PRIMARY KEY(`id`))")

        sqlite.execSQL("INSERT INTO local_account VALUES (1, 'loc-123', 'sb-123', 'dev-1', 'سعيد', '777111222', '', '777111222', 'TRIAL', 1700000000000, 1702592000000, 1702592000000, 150, 12, 3, NULL, '', '', '', 1, 0, 1, NULL, NULL, 1000, '1.3.2', 1, 1, 1700000000000)")
        sqlite.execSQL("INSERT INTO cached_payments VALUES ('pay-old', 4.99, 'USD', 'PENDING', 'STRIPE', NULL, 1700000000000, '')")
        sqlite.version = 2
        sqlite.close()

        val upgraded = Room.databaseBuilder(context, SyncDatabase::class.java, dbName)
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

        val acc = upgraded.syncDao().getAccountDirect()!!
        val pays = upgraded.syncDao().getPaymentsDirect()
        assertEquals("سعيد", acc.displayName)
        assertEquals("967778383570", acc.adminWhatsappNumber)
        assertFalse(acc.isAdmin)
        assertEquals(1, pays.size)
        assertEquals("pay-old", pays.first().id)

        upgraded.close()
        context.deleteDatabase(dbName)
    }
}
