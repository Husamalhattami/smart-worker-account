package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.backup.BackupManager
import com.example.backup.CloudBackupManager
import com.example.backup.CloudBackupOutcome
import com.example.backup.ExportOutcome
import com.example.backup.RestoreOutcome
import com.example.data.AppDatabase
import com.example.data.CurrencyItem
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AccountTier
import com.example.sync.CloudBackupWorker
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudBackupWorkerAndRestoreTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        BackupManager.testAfterCopyBeforeVerifyHook = null
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        clearAllStorage()
        SyncManager.resetTestHooks()
        CloudBackupManager.resetStatusForTests(context)
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        try {
            WorkManager.getInstance(context).cancelAllWork()
        } catch (_: Exception) {
        }
        BackupManager.testAfterCopyBeforeVerifyHook = null
        SyncManager.resetTestHooks()
        CloudBackupManager.resetStatusForTests(context)
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    private fun clearAllStorage() {
        context.databaseList()
            .filterNot { it.startsWith("androidx.work") }
            .forEach { name ->
                context.deleteDatabase(name)
            }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "SmartWorker").deleteRecursively()
    }

    private suspend fun seedWorker(
        workerName: String,
        salary: Double,
        startWorkDate: Long,
        openingBalance: Double = 0.0,
        transactions: List<Transaction> = emptyList()
    ) {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val users = (prefs.getStringSet("registered_users", emptySet()) ?: emptySet()).toMutableSet()
        users.add(workerName)
        prefs.edit()
            .putStringSet("registered_users", users)
            .putString("active_user", workerName)
            .commit()

        val db = AppDatabase.getDatabaseForUser(context, workerName)
        db.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(
                id = 1,
                employeeName = workerName,
                workMode = "MONTHLY",
                monthlySalary = salary,
                startWorkDate = startWorkDate,
                currency = "ريال يمني",
                openingBalance = openingBalance
            )
        )
        db.currencyDao().insertCurrency(
            CurrencyItem(
                id = "CUR_YER",
                name = "ريال يمني",
                symbol = "ر.ي",
                flag = "🇾🇪",
                isCustom = false
            )
        )
        transactions.forEach { tx ->
            db.transactionDao().insertTransaction(tx)
        }
    }

    @Test
    fun cloudBackupWorkerUploadsVerifiedZipRecordsMetadataAndRetriesOnServerFailure() {
        runBlocking(Dispatchers.IO) {
        val nowMs = 1_762_700_000_000L
        SyncManager.ensureInitializedOffline(context)
        seedWorker(
            workerName = "ماجد السحابي",
            salary = 150_000.0,
            startWorkDate = nowMs - 5L * 86_400_000L,
            transactions = listOf(
                Transaction(
                    clientUuid = "tx-cloud-bkp-1",
                    type = "DRAW",
                    amount = 4500.0,
                    timestamp = nowMs - 86_400_000L,
                    voiceText = "سحب قبل النسخ السحابي"
                )
            )
        )

        var uploadedPath = ""
        var uploadedBytes = ByteArray(0)
        var recordedStatus = ""
        var recordedSize = 0L

        val session = SupabaseSession(
            accessToken = "header.payload.sig",
            refreshToken = "refresh-cloud-1",
            userId = "auth-cloud-user-1",
            expiresAtMs = nowMs + 3_600_000L,
            isAnonymous = false,
            email = "cloud.worker@gmail.com"
        )

        val successTransport = object : FakeSupabaseTransport() {
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> {
                return TransportCallResult.Success(session)
            }

            override suspend fun uploadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String,
                bytes: ByteArray
            ): TransportCallResult<String> {
                uploadedPath = objectPath
                uploadedBytes = bytes
                return TransportCallResult.Success(objectPath)
            }

            override suspend fun recordCloudBackupMetadata(
                context: Context,
                session: SupabaseSession,
                objectPath: String,
                status: String,
                errorMessage: String,
                sizeBytes: Long,
                backupAtMs: Long
            ): TransportCallResult<Boolean> {
                recordedStatus = status
                recordedSize = sizeBytes
                return TransportCallResult.Success(true)
            }
        }

        SyncManager.setTestHooks(testTransport = successTransport, isOnline = { true }, wallClock = { nowMs })
        val worker = TestListenableWorkerBuilder<CloudBackupWorker>(context).build()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals("auth-cloud-user-1/latest_backup.json.gz", uploadedPath)
        assertTrue(uploadedBytes.isNotEmpty())
        assertEquals("SUCCESS", recordedStatus)
        assertTrue(recordedSize > 0L)

        // Verify uploaded bytes pass BackupManager inspection integrity checks
        val (inspected, inspectErr) = BackupManager.inspectBackupFromBytes(context, uploadedBytes)
        assertNull("Uploaded ZIP must pass BackupManager integrity check: $inspectErr", inspectErr)
        assertNotNull(inspected)
        BackupManager.cleanupInspectedBackup(inspected)

        val savedStatus = CloudBackupManager.getCurrentStatus(context)
        assertEquals("SUCCESS", savedStatus.status)
        assertEquals("auth-cloud-user-1/latest_backup.json.gz", savedStatus.lastObjectPath)

        // Verify transient server failure triggers RetryableError and ListenableWorker.Result.retry()
        CloudBackupManager.resetStatusForTests(context)
        val failingTransport = object : FakeSupabaseTransport() {
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> {
                return TransportCallResult.Success(session)
            }

            override suspend fun uploadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String,
                bytes: ByteArray
            ): TransportCallResult<String> {
                return TransportCallResult.HttpError(503, "Service Unavailable", isRetryable = true)
            }

            override suspend fun recordCloudBackupMetadata(
                context: Context,
                session: SupabaseSession,
                objectPath: String,
                status: String,
                errorMessage: String,
                sizeBytes: Long,
                backupAtMs: Long
            ): TransportCallResult<Boolean> {
                recordedStatus = status
                return TransportCallResult.Success(true)
            }
        }
        SyncManager.setTestHooks(testTransport = failingTransport, isOnline = { true }, wallClock = { nowMs })
        val retryOutcome = CloudBackupManager.performCloudBackup(context, force = true)
        assertTrue(retryOutcome is CloudBackupOutcome.RetryableError)
        assertEquals("FAILED", recordedStatus)

        val retryWorker = TestListenableWorkerBuilder<CloudBackupWorker>(context).build()
        assertEquals(ListenableWorker.Result.retry(), retryWorker.doWork())
        }
    }

    @Test
    fun mergeRestorePreservesNewerLiveEditsAndTombstonesOverOlderBackup() {
        runBlocking(Dispatchers.IO) {
        val tOld = 1_760_000_000_000L
        val tNew = System.currentTimeMillis() + 60_000L

        seedWorker(
            workerName = "ياسر التزامن",
            salary = 120_000.0,
            startWorkDate = tOld,
            transactions = listOf(
                Transaction(
                    clientUuid = "tx-edit-lww",
                    type = "DRAW",
                    amount = 2000.0,
                    timestamp = tOld + 10_000L,
                    voiceText = "نسخة قديمة",
                    updatedAt = tOld
                ),
                Transaction(
                    clientUuid = "tx-delete-tombstone",
                    type = "SPENDING",
                    amount = 1500.0,
                    timestamp = tOld + 20_000L,
                    voiceText = "مصروف سيُحذف",
                    updatedAt = tOld
                )
            )
        )

        val exportRes = BackupManager.saveFullBackupToDevice(context) as ExportOutcome.Success
        val oldBackupZip = File(context.cacheDir, "lww_old_${exportRes.file!!.name}").apply {
            exportRes.file!!.copyTo(this, overwrite = true)
        }

        // Apply newer edit and tombstone to live database AFTER backup was created
        val liveDb = AppDatabase.getDatabaseForUser(context, "ياسر التزامن")
        val existingEdit = liveDb.transactionDao().getTransactionByClientUuid("tx-edit-lww")!!
        liveDb.transactionDao().insertTransaction(
            existingEdit.copy(
                amount = 8500.0,
                voiceText = "تعديل أحدث يجب الحفاظ عليه",
                updatedAt = tNew,
                syncState = "PENDING"
            )
        )
        val existingDelete = liveDb.transactionDao().getTransactionByClientUuid("tx-delete-tombstone")!!
        liveDb.transactionDao().insertTransaction(
            existingDelete.copy(
                isDeleted = true,
                updatedAt = tNew,
                syncState = "PENDING"
            )
        )

        val (inspected, inspectErr) = BackupManager.inspectBackupFromFile(context, oldBackupZip)
        assertNull(inspectErr)
        assertNotNull(inspected)

        val restoreOutcome = BackupManager.executeRestore(
            context = context,
            inspected = inspected!!,
            selectedWorkers = null,
            mergeWithExisting = true
        )
        assertTrue("Restore should succeed: $restoreOutcome", restoreOutcome is RestoreOutcome.Success)

        val restoredDb = AppDatabase.getDatabaseForUser(context, "ياسر التزامن")
        val afterEdit = restoredDb.transactionDao().getTransactionByClientUuid("tx-edit-lww")
        assertNotNull(afterEdit)
        assertEquals(8500.0, afterEdit!!.amount, 0.01)
        assertEquals("تعديل أحدث يجب الحفاظ عليه", afterEdit.voiceText)

        val afterDelete = restoredDb.transactionDao().getTransactionByClientUuid("tx-delete-tombstone")
        assertNotNull(afterDelete)
        assertTrue("Newer deletion tombstone must not be resurrected by older backup", afterDelete!!.isDeleted)
        oldBackupZip.delete()
        }
    }

    @Test
    fun phase2SqlSchemaDefinesPrivateBackupBucketRlsTierRpcsAndLwwSync() {
        val candidates = listOf(
            File("supabase/schema_phase2_subscriptions.sql"),
            File("../supabase/schema_phase2_subscriptions.sql"),
            File("/app/supabase/schema_phase2_subscriptions.sql")
        )
        val schemaFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Expected schema_phase2_subscriptions.sql to exist", schemaFile)

        val sql = schemaFile!!.readText()
        assertTrue(sql.contains("'worker-backups'"))
        assertTrue(sql.contains("public = false"))
        assertTrue(sql.contains("(storage.foldername(name))[1] = auth.uid()::text"))
        assertTrue(sql.contains("admin_set_worker_suspended"))
        assertTrue(sql.contains("p_suspend"))
        assertTrue(sql.contains("admin_update_user_tier"))
        assertTrue(sql.contains("record_cloud_backup_metadata"))
        assertTrue(sql.contains("updated_at_ms"))
        assertTrue(sql.contains("max_workers"))
    }

    @Test
    fun fetchPublicPlansUsesSelectWildcardAndParsesLegacyPlansSafely() {
        val clientCandidates = listOf(
            File("app/src/main/java/com/example/sync/SupabaseClient.kt"),
            File("src/main/java/com/example/sync/SupabaseClient.kt"),
            File("/app/app/src/main/java/com/example/sync/SupabaseClient.kt")
        )
        val clientFile = clientCandidates.firstOrNull { it.exists() }
        assertNotNull("Expected SupabaseClient.kt to exist", clientFile)
        val source = clientFile!!.readText()
        assertTrue(source.contains("/rest/v1/subscription_plans?select=*&is_active=eq.true"))
        assertFalse(source.contains("/rest/v1/subscription_plans?select=id,code,name,description,billing_period,price,currency,currency_name,currency_symbol,duration_days,discount_percent,sort_order,account_tier"))

        val legacyPlansJson = """
            [
              {
                "id": "plan-legacy-1",
                "code": "monthly_pro",
                "name": "الباقة الشهرية",
                "description": "خطة قديمة بدون أعمدة المرحلة الثانية",
                "billing_period": "MONTHLY",
                "price": 3000.0,
                "currency": "YER",
                "duration_days": 30,
                "discount_percent": 0.0
              }
            ]
        """.trimIndent()
        val parsed = SupabaseClient.parsePublicPlansAndConfigJson(legacyPlansJson, "[]")
        assertEquals(1, parsed.plans.size)
        val plan = parsed.plans.first()
        assertEquals("monthly_pro", plan.code)
        assertEquals(AccountTier.INDIVIDUAL, plan.accountTier)
        assertEquals(1, plan.maxWorkers)
        assertNull(plan.operationsLimit)
        assertEquals("", plan.features)
    }

    @Test
    fun metadataRpc404_surfacesPermanentErrorInsteadOfSilentSuccess() = runBlocking(Dispatchers.IO) {
        val nowMs = 1_762_700_000_000L
        SyncManager.ensureInitializedOffline(context)
        seedWorker(workerName = "عامل اختبار النسخ", salary = 120_000.0, startWorkDate = nowMs - 86_400_000L)
        CloudBackupManager.resetStatusForTests(context)

        val session = SupabaseSession(
            accessToken = "header.payload.sig",
            refreshToken = "refresh-404",
            userId = "auth-cloud-404",
            expiresAtMs = nowMs + 3_600_000L,
            isAnonymous = false,
            email = "cloud404@gmail.com"
        )
        val missingRpcTransport = object : FakeSupabaseTransport() {
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
                TransportCallResult.Success(session)

            override suspend fun uploadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String,
                bytes: ByteArray
            ): TransportCallResult<String> = TransportCallResult.Success(objectPath)

            override suspend fun recordCloudBackupMetadata(
                context: Context,
                session: SupabaseSession,
                objectPath: String,
                status: String,
                errorMessage: String,
                sizeBytes: Long,
                backupAtMs: Long
            ): TransportCallResult<Boolean> =
                TransportCallResult.HttpError(404, "Could not find the function public.record_cloud_backup_metadata", isRetryable = false)
        }
        SyncManager.setTestHooks(testTransport = missingRpcTransport, isOnline = { true }, wallClock = { nowMs })
        val outcome = CloudBackupManager.performCloudBackup(context, force = true)
        assertTrue("Expected PermanentError on HTTP 404 metadata RPC, got $outcome", outcome is CloudBackupOutcome.PermanentError)
        val msg = (outcome as CloudBackupOutcome.PermanentError).message
        assertTrue("Error message must mention HTTP 404, got: $msg", msg.contains("404"))
        val savedStatus = CloudBackupManager.getCurrentStatus(context)
        assertEquals("FAILED", savedStatus.status)
    }
}
