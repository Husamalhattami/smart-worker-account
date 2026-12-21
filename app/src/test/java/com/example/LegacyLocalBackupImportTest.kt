package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.backup.BackupManager
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.InspectedBackup
import com.example.backup.LegacyImportOutcome
import com.example.backup.RestoreOutcome
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.ui.BackupSelectionDialog
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LegacyLocalBackupImportTest {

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
            .forEach { context.deleteDatabase(it) }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun setAuthenticatedOwner(ownerId: String, ownerEmail: String, activeWorker: String) {
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(SyncManager.KEY_CLOUD_OWNER_USER_ID, ownerId)
            .putString(SyncManager.KEY_CLOUD_OWNER_EMAIL, ownerEmail)
            .putString("active_user", activeWorker)
            .putStringSet("registered_users", setOf(activeWorker))
            .commit()
    }

    private fun createLegacyV13SqliteBackup(file: File, workerName: String): File {
        if (file.exists()) file.delete()
        val rawDb = SQLiteDatabase.openOrCreateDatabase(file, null)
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
                isSpendingDeductedFromSalary INTEGER NOT NULL,
                isWorkPaused INTEGER NOT NULL,
                themeMode TEXT NOT NULL,
                appLanguage TEXT NOT NULL
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            """
            INSERT INTO salary_settings VALUES (
                1, 140000.0, 1759000000000, NULL, 'ريال يمني', 2500.0, 0, 0.0, 0.0,
                1, 5, 0, '$workerName', 1, 0.0, 0, '', 0, 0, 1, 0, 'SYSTEM', 'ar'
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
            "INSERT INTO transactions (type, amount, timestamp, voiceText) VALUES ('DRAW', 7500.0, 1760000000000, 'سحب من النسخة القديمة')"
        )
        rawDb.execSQL(
            "INSERT INTO transactions (type, amount, timestamp, voiceText) VALUES ('DEPOSIT', 20000.0, 1760100000000, 'دفعة قديمة')"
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
        return file
    }

    private fun createLegacyJsonBackup(
        file: File,
        workerName: String,
        ownerUserId: String? = null
    ): File {
        val payload = JSONObject().apply {
            if (!ownerUserId.isNullOrBlank()) {
                put("ownerUserId", ownerUserId)
            }
            put("settings", JSONObject().apply {
                put("employeeName", workerName)
                put("monthlySalary", 110_000.0)
                put("currency", "ريال يمني")
                put("workMode", "PIECE")
                put("startWorkDate", 1_759_000_000_000L)
            })
            put("transactions", JSONArray().apply {
                put(JSONObject().apply {
                    put("type", "DEPOSIT")
                    put("amount", 15_000.0)
                    put("timestamp", 1_760_200_000_000L)
                    put("voiceText", "دفعة JSON قديمة")
                })
            })
            put("salaryHistories", JSONArray().apply {
                put(JSONObject().apply {
                    put("monthlySalary", 110_000.0)
                    put("effectiveStartDate", 1_759_000_000_000L)
                    put("note", "بداية العمل")
                })
            })
            put("leaves", JSONArray().apply {
                put(JSONObject().apply {
                    put("startDate", 1_759_500_000_000L)
                    put("endDate", 1_759_600_000_000L)
                    put("reason", "إجازة مرضية")
                })
            })
            put("pieceTypes", JSONArray().apply {
                put(JSONObject().apply {
                    put("name", "خياطة قميص")
                    put("unitPrice", 1800.0)
                })
            })
        }
        file.writeText(payload.toString())
        return file
    }

    private fun createModernV2GzipBackup(ownerUserId: String?): ByteArray {
        val worker = JSONObject().apply {
            put("workerName", "عامل_حديث")
            put("employeeName", "عامل_حديث")
            put("isArchived", false)
            put("settings", JSONObject().apply {
                put("monthlySalary", 200_000.0)
                put("currency", "ريال يمني")
                put("workMode", "MONTHLY")
            })
            put("currencies", JSONArray())
            put("transactions", JSONArray())
            put("salaryHistories", JSONArray())
            put("leaves", JSONArray())
            put("pieceTypes", JSONArray())
        }
        val root = JSONObject().apply {
            put("format", CompressedJsonBackupCodec.FORMAT_V2)
            put("version", CompressedJsonBackupCodec.VERSION_V2)
            put("createdAtMs", 1_760_500_000_000L)
            put("activeUser", "عامل_حديث")
            put("registeredUsers", JSONArray().put("عامل_حديث"))
            if (!ownerUserId.isNullOrBlank()) {
                put("ownerUserId", ownerUserId)
            }
            put("workers", JSONArray().put(worker))
        }
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(root.toString().toByteArray(Charsets.UTF_8)) }
        return bos.toByteArray()
    }

    @Test
    fun legacySqliteImportPreservesExistingDataBindsToCurrentAccountDeduplicatesAndKeepsFileUnmodified() = runTest {
        val currentOwner = "user-current-111"
        val currentEmail = "worker@example.com"
        val currentWorker = "حساب_حالي"
        setAuthenticatedOwner(currentOwner, currentEmail, currentWorker)

        // Seed existing data in current authenticated account that MUST NOT be wiped or overwritten
        val currentDb = AppDatabase.getDatabaseForUser(context, currentWorker)
        currentDb.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(id = 1, employeeName = currentWorker, monthlySalary = 250_000.0, currency = "ريال سعودي")
        )
        currentDb.transactionDao().insertTransaction(
            Transaction(type = "DEPOSIT", amount = 50_000.0, timestamp = 1_760_300_000_000L, voiceText = "سجل حالي يجب إبقاؤه")
        )

        val legacyFile = createLegacyV13SqliteBackup(
            File(context.cacheDir, "legacy_v13_single.db"),
            workerName = "عامل_قديم"
        )
        val originalHash = sha256(legacyFile.readBytes())

        // 1. Inspect legacy backup
        val (inspected1, err1) = BackupManager.inspectBackupFromFile(context, legacyFile)
        assertNull("Expected clean inspection: $err1", err1)
        assertTrue(inspected1 is InspectedBackup.SingleSqliteBackup)
        val single1 = inspected1 as InspectedBackup.SingleSqliteBackup
        assertEquals("عامل_قديم", single1.detectedWorkerName)
        assertEquals(2, single1.transactionsCount)
        assertTrue(BackupManager.isEligibleForLegacyLocalImport(single1))

        // 2. Modern executeRestore MUST still reject ownerless backup with RESTORE-OWNER-MISSING
        val modernRestore = BackupManager.executeRestore(context, single1)
        assertTrue("executeRestore must reject legacy ownerless backup for signed-in user", modernRestore is RestoreOutcome.Error)
        assertTrue((modernRestore as RestoreOutcome.Error).reason.contains("RESTORE-OWNER-MISSING"))

        // 3. Dedicated legacy import MUST refuse without explicit confirmation
        val (inspectedNoConfirm, _) = BackupManager.inspectBackupFromFile(context, legacyFile)
        val unconfirmed = BackupManager.importLegacyLocalBackup(
            context = context,
            inspected = inspectedNoConfirm!!,
            targetWorkerName = currentWorker,
            userConfirmed = false
        )
        assertTrue(unconfirmed is LegacyImportOutcome.Error)
        assertTrue((unconfirmed as LegacyImportOutcome.Error).reason.contains("LEGACY-IMPORT-CONFIRM-REQUIRED"))
        BackupManager.cleanupInspectedBackup(inspectedNoConfirm)

        // 4. First confirmed legacy import merges safely into current worker
        val (inspectedRun1, _) = BackupManager.inspectBackupFromFile(context, legacyFile)
        val outcome1 = BackupManager.importLegacyLocalBackup(
            context = context,
            inspected = inspectedRun1!!,
            targetWorkerName = currentWorker,
            userConfirmed = true
        )
        assertTrue("First legacy import should succeed: $outcome1", outcome1 is LegacyImportOutcome.Success)
        val ok1 = outcome1 as LegacyImportOutcome.Success
        assertEquals(currentWorker, ok1.targetWorker)
        assertEquals(2, ok1.importedTransactions)
        assertEquals(0, ok1.skippedDuplicates)

        // Existing settings & transaction must remain intact!
        val afterRun1Settings = currentDb.salaryDao().getSalarySettingsDirect()!!
        assertEquals(250_000.0, afterRun1Settings.monthlySalary, 0.01)
        assertEquals("ريال سعودي", afterRun1Settings.currency)
        val afterRun1Txs = currentDb.transactionDao().getAllTransactionsDirect()
        assertEquals(3, afterRun1Txs.size)
        assertTrue(afterRun1Txs.any { it.voiceText == "سجل حالي يجب إبقاؤه" })
        assertTrue(afterRun1Txs.any { it.voiceText == "سحب من النسخة القديمة" })

        // Cloud owner binding must stay untouched and bound to current authenticated account
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        assertEquals(currentOwner, prefs.getString(SyncManager.KEY_CLOUD_OWNER_USER_ID, null))
        assertEquals(currentEmail, prefs.getString(SyncManager.KEY_CLOUD_OWNER_EMAIL, null))

        // Newly imported rows must be queued for sync to the current account
        val queuedCount = SyncDatabase.getInstance(context).syncDao().getPendingCountDirect()
        assertTrue("Expected imported transactions queued for sync, got $queuedCount", queuedCount >= 2)

        // 5. Second import of the EXACT SAME legacy backup MUST create ZERO duplicates
        val (inspectedRun2, _) = BackupManager.inspectBackupFromFile(context, legacyFile)
        val outcome2 = BackupManager.importLegacyLocalBackup(
            context = context,
            inspected = inspectedRun2!!,
            targetWorkerName = currentWorker,
            userConfirmed = true
        )
        assertTrue("Second legacy import should succeed with 0 new rows: $outcome2", outcome2 is LegacyImportOutcome.Success)
        val ok2 = outcome2 as LegacyImportOutcome.Success
        assertEquals(0, ok2.importedTransactions)
        assertEquals(2, ok2.skippedDuplicates)
        assertEquals(3, currentDb.transactionDao().getAllTransactionsDirect().size)

        // 6. Original legacy backup file must remain completely unmodified
        assertArrayEquals(originalHash, sha256(legacyFile.readBytes()))
        legacyFile.delete()
    }

    @Test
    fun legacyJsonImportReadsAllEntitiesDeduplicatesAndRejectsUnauthenticated() = runTest {
        val legacyJsonFile = createLegacyJsonBackup(
            File(context.cacheDir, "legacy_single_worker.json"),
            workerName = "خالد_قديم"
        )
        val (inspectedUnauth, err) = BackupManager.inspectBackupFromFile(context, legacyJsonFile)
        assertNull(err)
        assertTrue(inspectedUnauth is InspectedBackup.LegacyJsonBackup)
        val jsonInspected = inspectedUnauth as InspectedBackup.LegacyJsonBackup
        assertEquals(1, jsonInspected.transactionsCount)
        assertEquals(1, jsonInspected.salaryHistoriesCount)
        assertEquals(1, jsonInspected.leavesCount)
        assertEquals(1, jsonInspected.pieceTypesCount)
        assertFalse(jsonInspected.hasEmbeddedOwnerIdentity)

        // Must reject when no authenticated account is active
        val unauthOutcome = BackupManager.importLegacyLocalBackup(
            context = context,
            inspected = jsonInspected,
            userConfirmed = true
        )
        assertTrue(unauthOutcome is LegacyImportOutcome.Error)
        assertTrue((unauthOutcome as LegacyImportOutcome.Error).reason.contains("LEGACY-IMPORT-AUTH-REQUIRED"))

        // Sign in and import into current worker
        val currentWorker = "خالد_حالي"
        setAuthenticatedOwner("user-json-222", "khalid@example.com", currentWorker)
        val (inspected1, _) = BackupManager.inspectBackupFromFile(context, legacyJsonFile)
        val first = BackupManager.importLegacyLocalBackup(
            context = context,
            inspected = inspected1!!,
            targetWorkerName = currentWorker,
            userConfirmed = true
        ) as LegacyImportOutcome.Success
        assertEquals(1, first.importedTransactions)
        assertEquals(1, first.importedSalaryHistories)
        assertEquals(1, first.importedLeaves)
        assertEquals(1, first.importedPieceTypes)
        assertEquals(0, first.skippedDuplicates)

        // Re-import must skip all 4 records with 0 duplicates
        val (inspected2, _) = BackupManager.inspectBackupFromFile(context, legacyJsonFile)
        val second = BackupManager.importLegacyLocalBackup(
            context = context,
            inspected = inspected2!!,
            targetWorkerName = currentWorker,
            userConfirmed = true
        ) as LegacyImportOutcome.Success
        assertEquals(0, second.totalImported)
        assertEquals(4, second.skippedDuplicates)

        val db = AppDatabase.getDatabaseForUser(context, currentWorker)
        assertEquals(1, db.transactionDao().getAllTransactionsDirect().size)
        assertEquals(1, db.salaryHistoryDao().getAllSalaryHistoriesDirect().size)
        assertEquals(1, db.leaveDao().getAllLeavesDirect().size)
        assertEquals(1, db.pieceTypeDao().getAllPieceTypesDirect().size)
        legacyJsonFile.delete()
    }

    @Test
    fun modernAndOwnerTaggedBackupsAreStrictlyBlockedFromLegacyImport() = runTest {
        setAuthenticatedOwner("user-owner-aaa", "owner@example.com", "عامل_رئيسي")

        // 1. Modern V2 .json.gz missing ownerUserId
        val ownerlessV2Bytes = createModernV2GzipBackup(ownerUserId = null)
        val (ownerlessV2, err1) = BackupManager.inspectBackupFromBytes(context, ownerlessV2Bytes, "v2_missing_owner.json.gz")
        assertNull(err1)
        assertNotNull(ownerlessV2)
        assertFalse(BackupManager.isEligibleForLegacyLocalImport(ownerlessV2!!))

        val legacyTryV2 = BackupManager.importLegacyLocalBackup(context, ownerlessV2, userConfirmed = true)
        assertTrue(legacyTryV2 is LegacyImportOutcome.Error)
        assertTrue((legacyTryV2 as LegacyImportOutcome.Error).reason.contains("RESTORE-OWNER-MISSING"))

        val modernTryV2 = BackupManager.executeRestore(context, ownerlessV2)
        assertTrue(modernTryV2 is RestoreOutcome.Error)
        assertTrue((modernTryV2 as RestoreOutcome.Error).reason.contains("RESTORE-OWNER-MISSING"))

        // 2. Modern V2 .json.gz owned by another account
        val foreignV2Bytes = createModernV2GzipBackup(ownerUserId = "other-user-bbb")
        val (foreignV2, err2) = BackupManager.inspectBackupFromBytes(context, foreignV2Bytes, "v2_foreign.json.gz")
        assertNull(err2)
        assertNotNull(foreignV2)
        assertFalse(BackupManager.isEligibleForLegacyLocalImport(foreignV2!!))

        val legacyTryForeign = BackupManager.importLegacyLocalBackup(context, foreignV2, userConfirmed = true)
        assertTrue(legacyTryForeign is LegacyImportOutcome.Error)
        assertTrue((legacyTryForeign as LegacyImportOutcome.Error).reason.contains("RESTORE-OWNER-MISSING"))

        val modernTryForeign = BackupManager.executeRestore(context, foreignV2)
        assertTrue(modernTryForeign is RestoreOutcome.Error)
        assertTrue((modernTryForeign as RestoreOutcome.Error).reason.contains("RESTORE-OWNER-MISMATCH"))

        // 3. Crafted legacy JSON containing an embedded ownerUserId
        val taggedJsonFile = createLegacyJsonBackup(
            File(context.cacheDir, "tagged_legacy.json"),
            workerName = "عامل_موسوم",
            ownerUserId = "other-user-ccc"
        )
        val (taggedInspected, err3) = BackupManager.inspectBackupFromFile(context, taggedJsonFile)
        assertNull(err3)
        assertTrue((taggedInspected as InspectedBackup.LegacyJsonBackup).hasEmbeddedOwnerIdentity)
        assertFalse(BackupManager.isEligibleForLegacyLocalImport(taggedInspected))

        val legacyTryTagged = BackupManager.importLegacyLocalBackup(context, taggedInspected, userConfirmed = true)
        assertTrue(legacyTryTagged is LegacyImportOutcome.Error)
        assertTrue((legacyTryTagged as LegacyImportOutcome.Error).reason.contains("RESTORE-OWNER-MISSING"))
        taggedJsonFile.delete()
    }

    @Test
    fun legacyImportDialogShowsPreviewRequiresExplicitCheckboxAndPassesSelectedTarget() {
        val dummyFile = File(context.cacheDir, "preview_dummy.db").apply { writeText("stub") }
        val inspected = InspectedBackup.SingleSqliteBackup(
            tempFile = dummyFile,
            displayName = "old_local_worker.db",
            sizeBytes = 24_576L,
            detectedWorkerName = "أحمد_قديم",
            currency = "ريال يمني",
            monthlySalary = 130_000.0,
            transactionsCount = 5,
            operationsCount = 8,
            salaryHistoriesCount = 1,
            leavesCount = 1,
            pieceTypesCount = 1,
            workMode = "MONTHLY"
        )

        var chosenTarget: String? = null
        var confirmed = false
        composeRule.setContent {
            BackupSelectionDialog(
                inspected = inspected,
                isBusy = false,
                isAuthenticatedUser = true,
                currentActiveWorker = "أحمد_حالي",
                onConfirmRestore = {},
                onConfirmLegacyImport = { target ->
                    confirmed = true
                    chosenTarget = target
                },
                onCancel = {}
            )
        }

        composeRule.onNodeWithTag("legacy_backup_import_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("legacy_backup_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_legacy_import_button")
            .performScrollTo()
            .assertIsNotEnabled()

        composeRule.onNodeWithTag("legacy_import_confirm_checkbox")
            .performScrollTo()
            .performClick()

        composeRule.onNodeWithTag("confirm_legacy_import_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()

        assertTrue(confirmed)
        assertEquals("أحمد_حالي", chosenTarget)
        dummyFile.delete()
    }
}
