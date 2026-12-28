package com.example

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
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
import com.example.ui.WelcomeLoginScreen
import com.example.viewmodel.SalaryViewModel
import org.json.JSONArray
import org.json.JSONObject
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
    private val createdViewModels = mutableListOf<SalaryViewModel>()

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
        createdViewModels.forEach { it.clearForTests() }
        createdViewModels.clear()
        try {
            WorkManager.getInstance(context).cancelAllWork()
        } catch (_: Exception) {
        }
        BackupManager.testAfterCopyBeforeVerifyHook = null
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    private fun clearAllAppStorage() {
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
        assertTrue(exportedOrig.name.endsWith(".json.gz"))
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
        assertTrue(inspectedAll is InspectedBackup.MultiWorkerGzipJsonBackup)
        val zipInspected = inspectedAll as InspectedBackup.MultiWorkerGzipJsonBackup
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
        val vm = SalaryViewModel(app).also { createdViewModels.add(it) }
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

    @Test
    fun viewModelStaysOpenAndOperationalAfterExportAndFailedRestore() = runTest {
        seedWorkerData("سعيد العدني", 150_000.0, "ريال يمني", "tx-stay-open", 1500.0)
        val liveDbBefore = AppDatabase.getDatabaseForUser(context, "سعيد العدني")
        val prevSettings = liveDbBefore.salaryDao().getSalarySettingsDirect()!!
        liveDbBefore.salaryDao().insertOrUpdateSalarySettings(
            prevSettings.copy(autoAddDailySpending = true, standardSpendingAmount = 1500.0)
        )

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SalaryViewModel(app).also { createdViewModels.add(it) }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.settings.value?.employeeName == "سعيد العدني"
        }

        // 1. Export full backup (internally calls checkpointAndCloseAll)
        var exportDone = false
        var exportOk = false
        vm.exportFullBackupToPhone { ok, _ ->
            exportOk = ok
            exportDone = true
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            exportDone && !vm.isBackupRestoreBusy.value
        }
        assertTrue("Export should succeed cleanly", exportOk)
        assertEquals("سعيد العدني", vm.activeUser.value)
        val openAfterExport = AppDatabase.getDatabaseForUser(context, "سعيد العدني")
        assertEquals(150_000.0, openAfterExport.salaryDao().getSalarySettingsDirect()!!.monthlySalary, 0.01)
        assertTrue("Database must be rebound & open after export", openAfterExport.isOpen)

        // 2. Prepare another backup and force a Throwable failure during restore
        val savedZip = BackupManager.listSavedBackupFiles(context).first()
        val copyZip = File(context.cacheDir, "fail_copy_${savedZip.name}").apply {
            savedZip.copyTo(this, overwrite = true)
        }
        vm.inspectBackupFromFile(copyZip)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.pendingBackupInspection.value != null
        }

        BackupManager.testAfterCopyBeforeVerifyHook = {
            throw OutOfMemoryError("Simulated restore failure")
        }
        var restoreDone = false
        var restoreOk = true
        vm.confirmPendingBackupRestore { ok, _ ->
            restoreOk = ok
            restoreDone = true
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            restoreDone && !vm.isBackupRestoreBusy.value
        }
        assertFalse("Failed restore must report false without crashing", restoreOk)
        assertEquals("سعيد العدني", vm.activeUser.value)
        val openAfterFailure = AppDatabase.getDatabaseForUser(context, "سعيد العدني")
        val settingsAfterFailure = openAfterFailure.salaryDao().getSalarySettingsDirect()!!
        assertEquals(150_000.0, settingsAfterFailure.monthlySalary, 0.01)
        assertTrue("DB must be open after failed restore", openAfterFailure.isOpen)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.settings.value?.monthlySalary == 150_000.0
        }
        copyZip.delete()
    }

    @Test
    fun walModeSqliteBackupWithoutSidecarsRestoresCleanly() = runTest {
        seedWorkerData("خالد التهامي", 135_000.0, "ريال يمني", "tx-wal-1", 2200.0)
        val walSnapshot = File(context.cacheDir, "wal_flagged_backup.db")
        assertTrue(AppDatabase.exportDatabaseSnapshotAtomic(context, "خالد التهامي", walSnapshot))

        // Flip SQLite header bytes 18..19 to 2 (WAL format) and ensure no -wal/-shm sidecars exist
        val bytes = walSnapshot.readBytes()
        bytes[18] = 2
        bytes[19] = 2
        walSnapshot.writeBytes(bytes)
        AppDatabase.cleanupJournalSidecars(walSnapshot)

        AppDatabase.closeDatabase()
        clearAllAppStorage()

        val (inspected, err) = BackupManager.inspectBackupFromFile(context, walSnapshot)
        assertNull("WAL-flagged DB should inspect without error: $err", err)
        assertTrue(inspected is InspectedBackup.SingleSqliteBackup)

        val outcome = BackupManager.executeRestore(context, inspected!!)
        assertTrue("WAL-flagged DB should restore cleanly: $outcome", outcome is RestoreOutcome.Success)
        val restoredDb = AppDatabase.getDatabaseForUser(context, "خالد التهامي")
        assertEquals(135_000.0, restoredDb.salaryDao().getSalarySettingsDirect()!!.monthlySalary, 0.01)
        assertEquals(1, restoredDb.transactionDao().getAllTransactionsDirect().size)
        walSnapshot.delete()
    }

    @Test
    fun olderSchemaSqliteBackupMissingNewColumnsPreviewsAndMigratesCleanly() = runTest {
        val legacyFile = File(context.cacheDir, "legacy_v13_worker.db")
        val rawDb = SQLiteDatabase.openOrCreateDatabase(legacyFile, null)
        rawDb.execSQL(
            """
            CREATE TABLE salary_settings (
                id INTEGER NOT NULL PRIMARY KEY,
                monthlySalary REAL NOT NULL,
                startWorkDate INTEGER NOT NULL,
                stopWorkDate INTEGER,
                currency TEXT NOT NULL,
                standardSpendingAmount REAL NOT NULL,
                priorAbsenceCount INTEGER NOT NULL,
                priorSpendingsAmount REAL NOT NULL,
                priorDrawsAmount REAL NOT NULL,
                dailyReminderEnabled INTEGER NOT NULL,
                dailyReminderHour INTEGER NOT NULL,
                dailyReminderMinute INTEGER NOT NULL,
                employeeName TEXT NOT NULL,
                voiceEnabled INTEGER NOT NULL,
                openingBalance REAL NOT NULL,
                securityEnabled INTEGER NOT NULL,
                securityPin TEXT NOT NULL,
                biometricEnabled INTEGER NOT NULL,
                autoAddDailySpending INTEGER NOT NULL,
                themeMode TEXT NOT NULL,
                appLanguage TEXT NOT NULL
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            """
            INSERT INTO salary_settings VALUES (
                1, 125000.0, 1760000000000, NULL, 'ريال يمني', 2000.0, 0, 0.0, 0.0,
                1, 5, 0, 'عامل_قديم_13', 1, 0.0, 0, '', 0, 0, 'DARK', 'ar'
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            """
            CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                type TEXT NOT NULL,
                amount REAL NOT NULL,
                timestamp INTEGER NOT NULL,
                voiceNotePath TEXT,
                voiceText TEXT
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            "INSERT INTO transactions (type, amount, timestamp, voiceText) VALUES ('DRAW', 5000.0, 1760000000000, 'سحب قديم')"
        )
        rawDb.execSQL(
            """
            CREATE TABLE currencies (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                symbol TEXT NOT NULL,
                flag TEXT NOT NULL,
                isCustom INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawDb.version = 13
        rawDb.close()

        val (inspected, err) = BackupManager.inspectBackupFromFile(context, legacyFile)
        assertNull("Legacy v13 DB should inspect cleanly without column error: $err", err)
        assertTrue(inspected is InspectedBackup.SingleSqliteBackup)
        val single = inspected as InspectedBackup.SingleSqliteBackup
        assertEquals("عامل_قديم_13", single.detectedWorkerName)
        assertEquals(1, single.transactionsCount)

        val restoreOutcome = BackupManager.executeRestore(context, single)
        assertTrue("Legacy v13 DB should migrate to v21 cleanly: $restoreOutcome", restoreOutcome is RestoreOutcome.Success)

        val migratedDb = AppDatabase.getDatabaseForUser(context, "عامل_قديم_13")
        assertEquals(21, migratedDb.openHelper.readableDatabase.version)
        val settings = migratedDb.salaryDao().getSalarySettingsDirect()!!
        assertEquals(125_000.0, settings.monthlySalary, 0.01)
        assertEquals("MONTHLY", settings.workMode)
        val txs = migratedDb.transactionDao().getAllTransactionsDirect()
        assertEquals(1, txs.size)
        assertEquals(5000.0, txs.first().amount, 0.01)
        assertNull(txs.first().lockedClosureUuid)
        assertTrue(migratedDb.accountClosureDao().getAllClosuresDirect().isEmpty())
        legacyFile.delete()
    }

    @Test
    fun legacyJsonBackupInspectsRendersInDialogAndRestoresCleanly() = runTest {
        val jsonFile = File(context.cacheDir, "legacy_worker_backup.json")
        val payload = JSONObject().apply {
            put("settings", JSONObject().apply {
                put("employeeName", "عمر الذماري")
                put("monthlySalary", 95_000.0)
                put("currency", "ريال يمني")
                put("workMode", "PIECE")
            })
            put("transactions", JSONArray().apply {
                put(JSONObject().apply {
                    put("type", "DEPOSIT")
                    put("amount", 12_000.0)
                    put("timestamp", 1_760_000_000_000L)
                    put("voiceText", "دفعة مستعادة من JSON")
                })
            })
            put("pieceTypes", JSONArray().apply {
                put(JSONObject().apply {
                    put("name", "خياطة ثوب")
                    put("unitPrice", 2500.0)
                })
            })
        }
        jsonFile.writeText(payload.toString())

        val (inspected, err) = BackupManager.inspectBackupFromFile(context, jsonFile)
        assertNull("Legacy JSON should inspect cleanly: $err", err)
        assertTrue(inspected is InspectedBackup.LegacyJsonBackup)
        val jsonInspected = inspected as InspectedBackup.LegacyJsonBackup
        assertEquals("عمر الذماري", jsonInspected.detectedWorkerName)
        assertEquals(1, jsonInspected.transactionsCount)
        assertEquals(1, jsonInspected.pieceTypesCount)

        var confirmClicked = false
        composeRule.setContent {
            BackupSelectionDialog(
                inspected = jsonInspected,
                isBusy = false,
                onConfirmRestore = { confirmClicked = true },
                onCancel = {}
            )
        }
        composeRule.onNodeWithTag("confirm_single_restore_button").assertIsDisplayed().performClick()
        assertTrue(confirmClicked)

        val restoreOutcome = BackupManager.executeRestore(context, jsonInspected)
        assertTrue("Legacy JSON should restore cleanly: $restoreOutcome", restoreOutcome is RestoreOutcome.Success)

        val db = AppDatabase.getDatabaseForUser(context, "عمر الذماري")
        assertEquals("PIECE", db.salaryDao().getSalarySettingsDirect()!!.workMode)
        assertEquals(1, db.transactionDao().getAllTransactionsDirect().size)
        assertEquals(1, db.pieceTypeDao().getAllPieceTypesDirect().size)
        jsonFile.delete()
    }

    @Test
    fun corruptZipAndUnreadableUrisReturnClearErrorsWithoutCrashing() {
        // 1. Corrupt truncated ZIP header (triggers ZipException / ZipError in ZipFile + fallback)
        val corruptZip = File(context.cacheDir, "broken_archive.zip").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00, 0x7F, 0x7F))
        }
        val (zipRes, zipErr) = BackupManager.inspectBackupFromUri(context, Uri.fromFile(corruptZip))
        assertNull(zipRes)
        assertNotNull(zipErr)
        assertTrue("Expected Arabic error for broken ZIP, got: $zipErr", zipErr!!.isNotBlank())
        corruptZip.delete()

        // 2. Non-existent file:// URI
        val missingUri = Uri.fromFile(File(context.cacheDir, "does_not_exist_12345.zip"))
        val (missingRes, missingErr) = BackupManager.inspectBackupFromUri(context, missingUri)
        assertNull(missingRes)
        assertNotNull(missingErr)
        assertTrue("Expected non-existent error message, got: $missingErr", missingErr!!.contains("غير موجود") || missingErr.contains("تعذر"))
    }

    @Test
    fun welcomeLoginScreenShowsLocalBackupRestoreButtonAndTriggersCallback() {
        var clicked = false
        composeRule.setContent {
            WelcomeLoginScreen(
                registeredUsers = emptyList(),
                onLogin = { _, _ -> },
                onRegister = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
                onDeleteUser = {},
                onOpenLocalBackupRestore = { clicked = true }
            )
        }
        composeRule.onNodeWithTag("welcome_local_backup_restore_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(clicked)
    }
}
