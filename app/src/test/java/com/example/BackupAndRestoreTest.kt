package com.example

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.backup.BackupManager
import com.example.backup.ExportOutcome
import com.example.backup.InspectedBackup
import com.example.backup.RestoreOutcome
import com.example.data.AppDatabase
import com.example.data.CurrencyItem
import com.example.data.LeaveRecord
import com.example.data.PieceType
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.ui.BackupSelectionDialog
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupAndRestoreTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        BackupManager.testAfterCopyBeforeVerifyHook = null
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        clearAllAppStorage()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        BackupManager.testAfterCopyBeforeVerifyHook = null
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    private fun clearAllAppStorage() {
        context.databaseList().forEach { name ->
            context.deleteDatabase(name)
        }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "SmartWorker").deleteRecursively()
        context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS)
            ?.let { File(it, "SmartWorker").deleteRecursively() }
    }

    private suspend fun seedWorkerData(
        workerName: String,
        salary: Double,
        currency: String,
        txUuid: String,
        txAmount: Double,
        deletedDates: Set<String> = emptySet()
    ) {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val users = (prefs.getStringSet("registered_users", emptySet()) ?: emptySet()).toMutableSet()
        users.add(workerName)
        prefs.edit()
            .putStringSet("registered_users", users)
            .putString("active_user", workerName)
            .apply {
                if (deletedDates.isNotEmpty()) {
                    putStringSet("deleted_spending_dates_$workerName", deletedDates)
                }
            }
            .commit()

        val db = AppDatabase.getDatabaseForUser(context, workerName)
        db.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(
                id = 1,
                employeeName = workerName,
                workMode = "MONTHLY",
                monthlySalary = salary,
                currency = currency,
                openingBalance = 2500.0
            )
        )
        db.transactionDao().insertTransaction(
            Transaction(
                clientUuid = txUuid,
                type = "DRAW",
                amount = txAmount,
                timestamp = 1_760_000_000_000L,
                voiceText = "سحب $workerName"
            )
        )
        db.salaryHistoryDao().insertSalaryHistory(
            SalaryHistory(
                clientUuid = "sh-$txUuid",
                monthlySalary = salary,
                dailyRate = salary / 30.0,
                effectiveStartDate = 1_760_000_000_000L,
                note = "تثبيت $workerName"
            )
        )
        db.leaveDao().insertLeave(
            LeaveRecord(
                clientUuid = "lv-$txUuid",
                startDate = 1_760_000_000_000L,
                endDate = 1_760_086_400_000L,
                reason = "إجازة $workerName"
            )
        )
        db.pieceTypeDao().insertPieceType(
            PieceType(
                clientUuid = "pt-$txUuid",
                name = "صنف $workerName",
                unitPrice = 400.0
            )
        )
        db.currencyDao().insertCurrency(
            CurrencyItem(
                id = "CUR_$txUuid",
                name = currency,
                symbol = "ع",
                flag = "💱",
                isCustom = true
            )
        )
    }

    @Test
    fun invalidAndEmptyAndCorruptFilesAreRejectedWithClearArabicMessages() {
        // 1. Empty 0-byte file
        val emptyFile = File(context.cacheDir, "empty_backup.db").apply { writeBytes(ByteArray(0)) }
        val (emptyInspected, emptyErr) = BackupManager.inspectBackupFromFile(context, emptyFile)
        assertNull(emptyInspected)
        assertNotNull(emptyErr)
        assertTrue(emptyErr!!.contains("فارغ"))
        emptyFile.delete()

        // 2. Non-SQLite / non-ZIP plain text file
        val textFile = File(context.cacheDir, "notes.txt").apply { writeText("Hello not a backup") }
        val (textInspected, textErr) = BackupManager.inspectBackupFromFile(context, textFile)
        assertNull(textInspected)
        assertNotNull(textErr)
        assertTrue(textErr!!.contains("ليس نسخة احتياطية صالحة"))
        textFile.delete()

        // 3. File with SQLite magic header but corrupt/non-SQLite body
        val fakeSqlite = File(context.cacheDir, "corrupt_magic.db").apply {
            val header = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
            val garbage = ByteArray(512) { 0x7F }
            writeBytes(header + garbage)
        }
        val (fakeInspected, fakeErr) = BackupManager.inspectBackupFromFile(context, fakeSqlite)
        assertNull(fakeInspected)
        assertNotNull(fakeErr)
        assertTrue(
            "Expected clear Arabic rejection message, got: $fakeErr",
            fakeErr!!.contains("تالف") || fakeErr.contains("تعذر فتح") || fakeErr.contains("غير صالح")
        )
        fakeSqlite.delete()

        // 4. Valid SQLite database missing `salary_settings` (wrong schema DB)
        val unrelatedSqlite = File(context.cacheDir, "other_app.db")
        val rawDb = SQLiteDatabase.openOrCreateDatabase(unrelatedSqlite, null)
        rawDb.execSQL("CREATE TABLE other_table(id INTEGER PRIMARY KEY, label TEXT)")
        rawDb.execSQL("INSERT INTO other_table VALUES(1, 'abc')")
        rawDb.close()
        val (wrongSchemaInspected, wrongSchemaErr) = BackupManager.inspectBackupFromFile(context, unrelatedSqlite)
        assertNull(wrongSchemaInspected)
        assertNotNull(wrongSchemaErr)
        assertTrue(wrongSchemaErr!!.contains("salary_settings") || wrongSchemaErr.contains("لا ينتمي"))
        unrelatedSqlite.delete()
    }

    @Test
    fun safStreamIsReadOnlyOnceAcrossInspectionAndRestore() = runTest {
        seedWorkerData("حسان الصنعاني", 120_000.0, "ريال يمني", "tx-saf-1", 4500.0)
        val exportOutcome = BackupManager.saveFullBackupToDevice(context)
        assertTrue(exportOutcome is ExportOutcome.Success)
        val backupFile = (exportOutcome as ExportOutcome.Success).file!!
        val zipBytes = backupFile.readBytes()

        // Wipe local storage cleanly
        AppDatabase.closeDatabase()
        clearAllAppStorage()

        // Simulate a SAF content URI stream that can ONLY be opened once
        val openAttempts = AtomicInteger(0)
        val (inspected, err) = BackupManager.inspectBackupFromStream(
            context = context,
            streamProvider = {
                if (openAttempts.incrementAndGet() > 1) {
                    throw IllegalStateException("SAF stream reopened more than once!")
                }
                ByteArrayInputStream(zipBytes)
            },
            sourceName = "saf_once.zip"
        )
        assertNull(err)
        assertNotNull(inspected)
        assertEquals("streamProvider must only be called once", 1, openAttempts.get())

        val restoreOutcome = BackupManager.executeRestore(context, inspected!!)
        assertTrue(restoreOutcome is RestoreOutcome.Success)
        assertEquals("streamProvider must STILL only have been called once", 1, openAttempts.get())

        val restoredDb = AppDatabase.getDatabaseForUser(context, "حسان الصنعاني")
        assertEquals(120_000.0, restoredDb.salaryDao().getSalarySettingsDirect()!!.monthlySalary, 0.01)
        assertEquals(1, restoredDb.transactionDao().getAllTransactionsDirect().size)
    }

    @Test
    fun legacySingleWorkerDbBackupRestoresProperlyAndMergesWithoutWipingOtherWorkers() = runTest {
        seedWorkerData("العامل_الأول", 90_000.0, "ريال يمني", "tx-legacy-1", 3000.0)
        val legacyDbSnapshot = File(context.cacheDir, "legacy_worker_one.db")
        assertTrue(AppDatabase.exportDatabaseSnapshotAtomic(context, "العامل_الأول", legacyDbSnapshot))

        // Wipe and create a different existing worker on the target device
        AppDatabase.closeDatabase()
        clearAllAppStorage()
        seedWorkerData("العامل_الثاني", 140_000.0, "ريال سعودي", "tx-existing-2", 500.0)

        val (inspected, err) = BackupManager.inspectBackupFromFile(context, legacyDbSnapshot)
        assertNull(err)
        assertTrue(inspected is InspectedBackup.SingleSqliteBackup)
        assertEquals("العامل_الأول", (inspected as InspectedBackup.SingleSqliteBackup).detectedWorkerName)

        val outcome = BackupManager.executeRestore(context, inspected)
        assertTrue(outcome is RestoreOutcome.Success)

        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val regUsers = prefs.getStringSet("registered_users", emptySet()) ?: emptySet()
        assertTrue(regUsers.contains("العامل_الأول"))
        assertTrue(regUsers.contains("العامل_الثاني"))
        assertEquals("العامل_الأول", prefs.getString("active_user", null))

        val restoredFirst = AppDatabase.getDatabaseForUser(context, "العامل_الأول")
        assertEquals(90_000.0, restoredFirst.salaryDao().getSalarySettingsDirect()!!.monthlySalary, 0.01)
        assertEquals("tx-legacy-1", restoredFirst.transactionDao().getAllTransactionsDirect().first().clientUuid)
        legacyDbSnapshot.delete()
    }

    @Test
    fun fullMultiWorkerZipExportAndSelectiveOrAllRestoreViaManagerAndSelectionDialogWork() = runTest {
        seedWorkerData("طاهر الحديدي", 110_000.0, "ريال يمني", "tx-w1", 2000.0, deletedDates = setOf("2025-01-05"))
        seedWorkerData("ماجد المأربي", 160_000.0, "ريال سعودي", "tx-w2", 300.0)
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("always_open_default_account", true)
            .putString("default_account_name", "طاهر الحديدي")
            .putString("active_user", "ماجد المأربي")
            .commit()

        val exportRes = BackupManager.saveFullBackupToDevice(context)
        assertTrue(exportRes is ExportOutcome.Success)
        val exportOk = exportRes as ExportOutcome.Success
        assertEquals(2, exportOk.summary.workersCount)
        assertTrue(exportOk.summary.isMultiWorker)
        val exportedOrig = exportOk.file!!
        assertTrue(exportedOrig.name.endsWith(".zip"))
        val zipFile = File(context.cacheDir, "copy_${exportedOrig.name}").apply {
            exportedOrig.copyTo(this, overwrite = true)
        }

        // Clean phone
        AppDatabase.closeDatabase()
        clearAllAppStorage()

        val (inspectedAll, errAll) = BackupManager.inspectBackupFromStream(
            context = context,
            streamProvider = { FileInputStream(zipFile) },
            sourceName = zipFile.name
        )
        assertNull(errAll)
        assertTrue(inspectedAll is InspectedBackup.MultiWorkerZipBackup)
        val zipInspected = inspectedAll as InspectedBackup.MultiWorkerZipBackup
        assertEquals(2, zipInspected.workers.size)

        // Verify BackupSelectionDialog renders workers and supports selecting subset or all
        var selectedArgFromUi: Set<String>? = emptySet()
        composeRule.setContent {
            BackupSelectionDialog(
                inspected = zipInspected,
                isBusy = false,
                onConfirmRestore = { sel -> selectedArgFromUi = sel },
                onCancel = {}
            )
        }
        composeRule.onNodeWithTag("backup_worker_selection_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("طاهر الحديدي", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ماجد المأربي", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("restore_all_workers_button").performScrollTo().performClick()
        assertNull("Clicking Restore All must pass null for all workers", selectedArgFromUi)

        // Execute full restore (all workers)
        val fullRestoreRes = BackupManager.executeRestore(context, zipInspected, selectedWorkers = null)
        assertTrue(fullRestoreRes is RestoreOutcome.Success)
        val prefsAfterAll = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val regAfterAll = prefsAfterAll.getStringSet("registered_users", emptySet()) ?: emptySet()
        assertEquals(2, regAfterAll.size)
        assertTrue(prefsAfterAll.getBoolean("always_open_default_account", false))
        assertEquals("طاهر الحديدي", prefsAfterAll.getString("default_account_name", null))
        assertEquals(setOf("2025-01-05"), prefsAfterAll.getStringSet("deleted_spending_dates_طاهر الحديدي", emptySet()))
        assertEquals(1, AppDatabase.getDatabaseForUser(context, "طاهر الحديدي").leaveDao().getAllLeavesDirect().size)
        assertEquals(1, AppDatabase.getDatabaseForUser(context, "ماجد المأربي").pieceTypeDao().getAllPieceTypesDirect().size)

        // Clean again & test selective restore of ONE worker only
        AppDatabase.closeDatabase()
        clearAllAppStorage()
        val (inspectedSelective, errSel) = BackupManager.inspectBackupFromFile(context, zipFile)
        assertNull(errSel)
        val selRestoreRes = BackupManager.executeRestore(
            context = context,
            inspected = inspectedSelective!!,
            selectedWorkers = setOf("طاهر الحديدي")
        )
        assertTrue(selRestoreRes is RestoreOutcome.Success)
        val regSel = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            .getStringSet("registered_users", emptySet()) ?: emptySet()
        assertEquals(setOf("طاهر الحديدي"), regSel)
        assertEquals(110_000.0, AppDatabase.getDatabaseForUser(context, "طاهر الحديدي").salaryDao().getSalarySettingsDirect()!!.monthlySalary, 0.01)
    }

    @Test
    fun failedRestoreRollsBackExistingDatabasesAndCancelPreservesData() = runTest {
        // Seed "backup file" worker
        seedWorkerData("عامل_من_النسخة", 200_000.0, "ريال يمني", "tx-new-bkp", 100.0)
        val exportOk = BackupManager.saveFullBackupToDevice(context) as ExportOutcome.Success
        val bkpFile = File(context.cacheDir, "rb_${exportOk.file!!.name}").apply {
            exportOk.file!!.copyTo(this, overwrite = true)
        }

        // Now reset device to pre-existing "live" data that MUST survive rollback & cancel
        AppDatabase.closeDatabase()
        clearAllAppStorage()
        seedWorkerData("العامل_الحالي", 75_000.0, "ريال يمني", "tx-live-safe", 900.0)

        // 1. Inspect and Cancel -> existing data stays untouched
        val (inspectedToCancel, cancelErr) = BackupManager.inspectBackupFromFile(context, bkpFile)
        assertNull(cancelErr)
        assertNotNull(inspectedToCancel)
        BackupManager.cleanupInspectedBackup(inspectedToCancel)
        assertEquals(
            setOf("العامل_الحالي"),
            context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
                .getStringSet("registered_users", emptySet())
        )

        // 2. Inject failure right after copying DB before verification/commit -> rollback must restore live DB & prefs
        val (inspectedFail, failInspectErr) = BackupManager.inspectBackupFromFile(context, bkpFile)
        assertNull(failInspectErr)
        BackupManager.testAfterCopyBeforeVerifyHook = {
            throw RuntimeException("Simulated migration/verification crash")
        }
        val failedOutcome = BackupManager.executeRestore(context, inspectedFail!!)
        assertTrue(failedOutcome is RestoreOutcome.Error)
        assertTrue((failedOutcome as RestoreOutcome.Error).reason.contains("تم الإبقاء على بياناتك السابقة"))

        val prefsAfterRollback = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val regAfterRollback = prefsAfterRollback.getStringSet("registered_users", emptySet()) ?: emptySet()
        assertEquals(setOf("العامل_الحالي"), regAfterRollback)
        assertEquals("العامل_الحالي", prefsAfterRollback.getString("active_user", null))

        val liveDbAfterRollback = AppDatabase.getDatabaseForUser(context, "العامل_الحالي")
        assertEquals(75_000.0, liveDbAfterRollback.salaryDao().getSalarySettingsDirect()!!.monthlySalary, 0.01)
        val txsAfterRollback = liveDbAfterRollback.transactionDao().getAllTransactionsDirect()
        assertEquals(1, txsAfterRollback.size)
        assertEquals("tx-live-safe", txsAfterRollback.first().clientUuid)
    }

    @Test
    fun viewModelUpdatesLiveStateImmediatelyAfterBackupRestoreWithoutRestart() = runTest {
        seedWorkerData("رشيد الإبي", 180_000.0, "ريال يمني", "tx-vm-live-1", 4000.0)
        val exportOk = BackupManager.saveFullBackupToDevice(context) as ExportOutcome.Success
        val bkpFile = File(context.cacheDir, "vm_${exportOk.file!!.name}").apply {
            exportOk.file!!.copyTo(this, overwrite = true)
        }

        AppDatabase.closeDatabase()
        clearAllAppStorage()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SalaryViewModel(app)
        assertTrue(vm.registeredUsers.value.isEmpty())

        vm.inspectBackupFromFile(bkpFile)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.pendingBackupInspection.value != null
        }

        var restoreCallbackSuccess = false
        vm.confirmPendingBackupRestore(selectedWorkers = null) { ok, _ ->
            restoreCallbackSuccess = ok
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            restoreCallbackSuccess &&
                vm.registeredUsers.value.contains("رشيد الإبي") &&
                vm.activeUser.value == "رشيد الإبي" &&
                vm.settings.value?.monthlySalary == 180_000.0 &&
                vm.transactions.value.any { it.clientUuid == "tx-vm-live-1" }
        }
        assertTrue(vm.backupOperationResult.value?.first == true)
    }

    @Test
    fun concurrentRestoreCallsAreBlockedSafelyWithoutCorruption() = runTest {
        seedWorkerData("عامل_تزامن", 100_000.0, "ريال يمني", "tx-conc-1", 500.0)
        val exportOk = BackupManager.saveFullBackupToDevice(context) as ExportOutcome.Success
        val bkpFile = exportOk.file!!

        val (inspected1, _) = BackupManager.inspectBackupFromFile(context, bkpFile)
        val (inspected2, _) = BackupManager.inspectBackupFromFile(context, bkpFile)

        // Hold first restore momentarily inside hook while launching second concurrent restore
        BackupManager.testAfterCopyBeforeVerifyHook = {
            Thread.sleep(150)
        }

        val d1 = async(kotlinx.coroutines.Dispatchers.IO) {
            BackupManager.executeRestore(context, inspected1!!)
        }
        delay(30)
        val d2 = async(kotlinx.coroutines.Dispatchers.IO) {
            BackupManager.executeRestore(context, inspected2!!)
        }

        val results = listOf(d1, d2).awaitAll()
        val successCount = results.count { it is RestoreOutcome.Success }
        val errorCount = results.count { it is RestoreOutcome.Error }
        assertEquals("Exactly one concurrent restore should succeed", 1, successCount)
        assertEquals("Second simultaneous restore must be blocked", 1, errorCount)

        val errReason = (results.first { it is RestoreOutcome.Error } as RestoreOutcome.Error).reason
        assertTrue(errReason.contains("قيد التنفيذ"))

        val db = AppDatabase.getDatabaseForUser(context, "عامل_تزامن")
        assertEquals(1, db.transactionDao().getAllTransactionsDirect().size)
    }
}
