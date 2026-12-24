package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.data.SalarySettings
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OfflineSyncAndDatabaseHardeningTest {

    private lateinit var context: Context

    private fun locateRepoFile(relativePath: String): File {
        return listOf(File(relativePath), File("..", relativePath)).firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath")
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        context.deleteDatabase("core_sync_database")
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun retryableQueueCountExcludesDeferredAccessAndSyncedItems() = runTest {
        val dao = SyncDatabase.getInstance(context).syncDao()
        suspend fun enqueue(eventId: String, status: String) {
            dao.enqueue(
                SyncQueueItemEntity(
                    eventId = eventId,
                    entityType = "TRANSACTION",
                    operation = "UPSERT",
                    localEntityKey = "worker-1",
                    payloadJson = "{}",
                    status = status
                )
            )
        }

        enqueue("queue-pending", SyncQueueStatus.PENDING)
        enqueue("queue-retry", SyncQueueStatus.FAILED_RETRYABLE)
        enqueue("queue-deferred", SyncQueueStatus.DEFERRED_ACCESS)
        enqueue("queue-synced", SyncQueueStatus.SYNCED)

        assertEquals(2, dao.getRetryablePendingCountDirect())
        assertEquals(4, dao.getPendingCountDirect())

        dao.markDeferredAccess(listOf("queue-pending"), "access locked")
        assertEquals(1, dao.getRetryablePendingCountDirect())
        assertEquals(4, dao.getPendingCountDirect())
    }

    @Test
    fun deferredAccessQueueItemsDoNotLoseDataAndRequeueOnSubscriptionUnlock() = runTest {
        val nowMs = 1_760_000_000_000L
        var accountActiveOnServer = false
        val ackedOnUnlock = mutableSetOf<String>()

        val transport = object : FakeSupabaseTransport() {
            override suspend fun processSyncBatch(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                events: List<SyncQueueItemEntity>
            ): TransportCallResult<ServerAccountStatus> {
                return if (!accountActiveOnServer) {
                    val deferredIds = events.map { it.eventId }.toSet()
                    TransportCallResult.Success(
                        ServerAccountStatus(
                            profileId = "prof-1",
                            localUserId = account.localUserId,
                            accountStatus = AccountStatus.EXPIRED,
                            canWrite = false,
                            trialStartedAt = account.trialStartedAt,
                            trialEndsAt = account.trialEndsAt,
                            accessUntil = nowMs - 10_000L,
                            serverNow = nowMs,
                            deferredEventIds = deferredIds
                        )
                    )
                } else {
                    val ackIds = events.map { it.eventId }.toSet()
                    ackedOnUnlock.addAll(ackIds)
                    TransportCallResult.Success(
                        ServerAccountStatus(
                            profileId = "prof-1",
                            localUserId = account.localUserId,
                            accountStatus = AccountStatus.ACTIVE,
                            canWrite = true,
                            trialStartedAt = account.trialStartedAt,
                            trialEndsAt = account.trialEndsAt,
                            accessUntil = nowMs + 86_400_000L * 30,
                            serverNow = nowMs,
                            ackedEventIds = ackIds
                        )
                    )
                }
            }

            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-1",
                        localUserId = account.localUserId,
                        accountStatus = if (accountActiveOnServer) AccountStatus.ACTIVE else AccountStatus.EXPIRED,
                        canWrite = accountActiveOnServer,
                        trialStartedAt = account.trialStartedAt,
                        trialEndsAt = account.trialEndsAt,
                        accessUntil = if (accountActiveOnServer) nowMs + 86_400_000L * 30 else nowMs - 10_000L,
                        serverNow = nowMs
                    )
                )
            }
        }
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })

        SyncManager.ensureInitializedOffline(context)
        SyncManager.enqueueTransaction(context, "عامل_1", Transaction(clientUuid = "tx-def-1", type = "SPENDING", amount = 1200.0))

        // First sync hits EXPIRED gate -> item must move to DEFERRED_ACCESS (NOT LOST / NOT DISPATCHABLE!)
        val firstRun = SyncManager.syncNow(context)
        assertTrue(firstRun is SyncRunResult.Success)
        val syncDao = SyncDatabase.getInstance(context).syncDao()
        assertEquals(0, syncDao.getDispatchableBatch(nowMs, limit = 10).size)
        assertEquals(1, syncDao.getPendingCountDirect()) // still unsynced (preserved)
        val deferred = syncDao.getAllQueueItemsDirect().filter { it.status == SyncQueueStatus.DEFERRED_ACCESS }
        assertEquals(1, deferred.size)
        assertEquals(SyncQueueStatus.DEFERRED_ACCESS, deferred.first().status)

        // Subscription unlocked -> refreshStatusFromServer transitions expired->active and requeues deferred items
        accountActiveOnServer = true
        SyncManager.refreshStatusFromServer(context)
        assertEquals(0, syncDao.getDeferredAccessCountDirect())
        assertEquals(1, syncDao.getDispatchableBatch(nowMs, limit = 10).size)

        // Subsequent sync sends deferred item and succeeds
        val secondRun = SyncManager.syncNow(context)
        assertTrue(secondRun is SyncRunResult.Success)
        assertEquals(0, syncDao.getPendingCountDirect())
        assertEquals(0, syncDao.getDeferredAccessCountDirect())
        assertEquals(1, ackedOnUnlock.size)
    }

    @Test
    fun tombstoneAndLastWriteWinsRecoverySkipsDeletedRowsAndUpdatesNewerOnes() = runTest {
        val dbName = "خالد_تزامن"
        AppDatabase.closeDatabase()
        val db = AppDatabase.getDatabaseForUser(context, dbName)
        val txDao = db.transactionDao()

        val salaryDao = db.salaryDao()

        salaryDao.insertOrUpdateSalarySettings(SalarySettings(employeeName = dbName, monthlySalary = 120_000.0, updatedAt = 1000L))
        txDao.insertTransaction(
            Transaction(
                clientUuid = "uuid-keep-newer",
                type = "DRAW",
                amount = 4000.0,
                timestamp = 2000L,
                updatedAt = 5000L // Local is NEWER than remote 2000L
            )
        )
        txDao.insertTransaction(
            Transaction(
                clientUuid = "uuid-delete-me",
                type = "SPENDING",
                amount = 1500.0,
                timestamp = 2000L,
                updatedAt = 1000L
            )
        )

        val recoveredTransport = object : FakeSupabaseTransport() {
            override suspend fun pullUserCloudData(context: Context, session: SupabaseSession): TransportCallResult<RecoveredCloudData> {
                return TransportCallResult.Success(
                    RecoveredCloudData(
                        found = true,
                        workers = listOf(
                            JSONObject()
                                .put("local_worker_key", dbName)
                                .put("employee_name", dbName)
                                .put("work_mode", "MONTHLY")
                                .put("monthly_salary", 120_000.0)
                                .put("updated_at_ms", 2000L)
                        ),
                        transactions = listOf(
                            JSONObject()
                                .put("client_uuid", "uuid-keep-newer")
                                .put("local_worker_key", dbName)
                                .put("type", "DRAW")
                                .put("amount", 999.0)
                                .put("tx_timestamp", 2000L)
                                .put("updated_at_ms", 2000L)
                                .put("is_deleted", false),
                            JSONObject()
                                .put("client_uuid", "uuid-delete-me")
                                .put("local_worker_key", dbName)
                                .put("type", "SPENDING")
                                .put("amount", 1500.0)
                                .put("tx_timestamp", 2000L)
                                .put("updated_at_ms", 8000L)
                                .put("is_deleted", true),
                            JSONObject()
                                .put("client_uuid", "uuid-remote-deleted-new")
                                .put("local_worker_key", dbName)
                                .put("type", "SPENDING")
                                .put("amount", 500.0)
                                .put("tx_timestamp", 2000L)
                                .put("updated_at_ms", 9000L)
                                .put("is_deleted", true)
                        )
                    )
                )
            }
        }
        SyncManager.setTestHooks(testTransport = recoveredTransport, isOnline = { true })

        val signIn = SyncManager.signInCloudCredentials(context, "lww@example.com", "pass123456")
        assertTrue(signIn is AuthActionResult.Success)

        val localAfter = AppDatabase.getDatabaseForUser(context, dbName).transactionDao().getAllTransactionsDirect()
        val kept = localAfter.first { it.clientUuid == "uuid-keep-newer" }
        assertEquals("Local newer updatedAtMs must win over stale cloud row", 4000.0, kept.amount, 0.01)
        assertNull("Deleted cloud tombstone must remove local row", localAfter.firstOrNull { it.clientUuid == "uuid-delete-me" })
        assertNull("Remote deleted row must not be inserted", localAfter.firstOrNull { it.clientUuid == "uuid-remote-deleted-new" })
    }

    @Test
    fun migration15To16AddsUniqueClientUuidIndicesAndAtomicBackupExportCleansTmpFiles() = runTest {
        val dbName = "test_v15_to_v16"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL("CREATE TABLE `salary_settings` (`id` INTEGER NOT NULL, `monthlySalary` REAL NOT NULL, `startWorkDate` INTEGER NOT NULL, `stopWorkDate` INTEGER, `currency` TEXT NOT NULL, `standardSpendingAmount` REAL NOT NULL, `priorAbsenceCount` INTEGER NOT NULL, `priorSpendingsAmount` REAL NOT NULL, `priorDrawsAmount` REAL NOT NULL, `dailyReminderEnabled` INTEGER NOT NULL, `dailyReminderHour` INTEGER NOT NULL, `dailyReminderMinute` INTEGER NOT NULL, `employeeName` TEXT NOT NULL, `voiceEnabled` INTEGER NOT NULL, `openingBalance` REAL NOT NULL, `securityEnabled` INTEGER NOT NULL, `securityPin` TEXT NOT NULL, `biometricEnabled` INTEGER NOT NULL, `autoAddDailySpending` INTEGER NOT NULL, `isSpendingDeductedFromSalary` INTEGER NOT NULL, `isWorkPaused` INTEGER NOT NULL, `themeMode` TEXT NOT NULL, `appLanguage` TEXT NOT NULL, `workMode` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL DEFAULT 0, `syncState` TEXT NOT NULL DEFAULT 'PENDING', PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `amount` REAL NOT NULL, `timestamp` INTEGER NOT NULL, `voiceNotePath` TEXT, `voiceText` TEXT, `pieceName` TEXT, `pieceQuantity` REAL NOT NULL, `pieceUnitPrice` REAL NOT NULL, `clientUuid` TEXT NOT NULL DEFAULT '', `updatedAt` INTEGER NOT NULL DEFAULT 0, `syncState` TEXT NOT NULL DEFAULT 'PENDING', `isDeleted` INTEGER NOT NULL DEFAULT 0)")
        sqlite.execSQL("CREATE TABLE `currencies` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `symbol` TEXT NOT NULL, `flag` TEXT NOT NULL, `isCustom` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE `salary_histories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `monthlySalary` REAL NOT NULL, `dailyRate` REAL NOT NULL, `effectiveStartDate` INTEGER NOT NULL, `note` TEXT NOT NULL, `clientUuid` TEXT NOT NULL DEFAULT '', `updatedAt` INTEGER NOT NULL DEFAULT 0, `syncState` TEXT NOT NULL DEFAULT 'PENDING', `isDeleted` INTEGER NOT NULL DEFAULT 0)")
        sqlite.execSQL("CREATE TABLE `leave_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startDate` INTEGER NOT NULL, `endDate` INTEGER, `reason` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `clientUuid` TEXT NOT NULL DEFAULT '', `updatedAt` INTEGER NOT NULL DEFAULT 0, `syncState` TEXT NOT NULL DEFAULT 'PENDING', `isDeleted` INTEGER NOT NULL DEFAULT 0)")
        sqlite.execSQL("CREATE TABLE `piece_types` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `unitPrice` REAL NOT NULL, `createdAt` INTEGER NOT NULL, `clientUuid` TEXT NOT NULL DEFAULT '', `updatedAt` INTEGER NOT NULL DEFAULT 0, `syncState` TEXT NOT NULL DEFAULT 'PENDING', `isDeleted` INTEGER NOT NULL DEFAULT 0)")
        sqlite.execSQL("INSERT INTO transactions (clientUuid, type, amount, timestamp, pieceQuantity, pieceUnitPrice, updatedAt, syncState, isDeleted) VALUES ('same-uuid', 'DRAW', 100.0, 1000, 0.0, 0.0, 1000, 'PENDING', 0)")
        sqlite.execSQL("INSERT INTO transactions (clientUuid, type, amount, timestamp, pieceQuantity, pieceUnitPrice, updatedAt, syncState, isDeleted) VALUES ('same-uuid', 'DRAW', 100.0, 1000, 0.0, 0.0, 1000, 'PENDING', 0)")
        sqlite.version = 15
        sqlite.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        // Duplicate clientUuid rows are reassigned distinct UUIDs (zero data loss) and unique index exists
        val migratedRows = upgraded.transactionDao().getAllTransactionsDirect()
        assertEquals(2, migratedRows.size)
        assertEquals(2, migratedRows.map { it.clientUuid }.toSet().size)
        var constraintBlocked = false
        try {
            upgraded.openHelper.writableDatabase.execSQL(
                "INSERT INTO transactions (clientUuid, type, amount, timestamp, pieceQuantity, pieceUnitPrice, updatedAt, syncState, isDeleted) VALUES ('same-uuid', 'DRAW', 200.0, 2000, 0.0, 0.0, 2000, 'PENDING', 0)"
            )
        } catch (_: SQLiteException) {
            constraintBlocked = true
        }
        assertTrue("Unique clientUuid index must block duplicate inserts", constraintBlocked)
        upgraded.close()
        context.deleteDatabase(dbName)

        // Atomic backup test on active worker DB
        val workerName = "atomic_worker"
        val workerDb = AppDatabase.getDatabaseForUser(context, workerName)
        workerDb.salaryDao().insertOrUpdateSalarySettings(SalarySettings(employeeName = workerName, monthlySalary = 90_000.0))
        val targetBackup = File(context.cacheDir, "atomic_backup_test.db")
        if (targetBackup.exists()) targetBackup.delete()

        assertTrue(AppDatabase.exportDatabaseSnapshotAtomic(context, workerName, targetBackup))
        assertTrue(targetBackup.exists())
        assertFalse(File(targetBackup.absolutePath + ".tmp").exists())
        val bytes = targetBackup.readBytes()
        assertTrue("SQLite format 3", String(bytes.copyOfRange(0, 15)) == "SQLite format 3")
        targetBackup.delete()
    }

    @Test
    fun versionBuildManifestAndUpdateJsonMeetReleaseHardeningContract() {
        assertEquals(133, BuildConfig.VERSION_CODE)
        assertEquals("1.3.3", BuildConfig.VERSION_NAME)

        val updateJson = JSONObject(locateRepoFile("update.json").readText())
        assertEquals(BuildConfig.VERSION_CODE, updateJson.getInt("versionCode"))
        assertEquals(BuildConfig.VERSION_NAME, updateJson.getString("versionName"))

        val manifestText = locateRepoFile("app/src/main/AndroidManifest.xml").readText()
        assertFalse(manifestText.contains("MANAGE_EXTERNAL_STORAGE"))
        assertFalse(manifestText.contains("WRITE_EXTERNAL_STORAGE"))
        assertFalse(manifestText.contains("READ_EXTERNAL_STORAGE"))
    }
}
