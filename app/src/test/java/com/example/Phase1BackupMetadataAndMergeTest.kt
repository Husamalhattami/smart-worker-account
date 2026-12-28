package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.backup.BackupManager
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.RestoreOutcome
import com.example.data.AccountClosureEntity
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.util.DailyReportApprovalStore
import com.example.util.LocalShiftSnapshotStore
import com.example.util.LocalShiftStore
import com.example.util.LocalWorkScheduleStore
import com.example.util.SalaryCalculationEngine
import com.example.util.ShiftAbsenceSnapshot
import com.example.util.ShiftDistributionMode
import com.example.util.WeeklyWorkSchedule
import com.example.util.WorkScheduleScope
import com.example.util.WorkShift
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase1BackupMetadataAndMergeTest {

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.databaseList()
            .filterNot { it.startsWith("androidx.work") }
            .forEach { context.deleteDatabase(it) }
        prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    @After
    fun tearDown() {
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.databaseList()
            .filterNot { it.startsWith("androidx.work") }
            .forEach { context.deleteDatabase(it) }
        prefs.edit().clear().commit()
    }

    private fun seedOwner(ownerId: String, email: String, workers: List<String>) {
        prefs.edit()
            .putString(SyncManager.KEY_CLOUD_OWNER_USER_ID, ownerId)
            .putString(SyncManager.KEY_CLOUD_OWNER_EMAIL, email)
            .putStringSet("registered_users", workers.toSet())
            .putString("active_user", workers.first())
            .commit()
    }

    @Test
    fun fullBackupAndRestore_preservesApprovalsShiftsSchedulesSnapshotsAndBalances() = runTest {
        val ownerId = "phase1-owner-1"
        val ownerEmail = "phase1@example.com"
        val w1 = "عامل_واحد"
        val w2 = "عامل_اثنين"
        seedOwner(ownerId, ownerEmail, listOf(w1, w2))

        // Populate Room data & closures for both workers
        val db1 = AppDatabase.getDatabaseForUser(context, w1)
        db1.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(id = 1, employeeName = w1, monthlySalary = 180000.0, openingBalance = 12000.0)
        )
        db1.transactionDao().insertTransaction(
            Transaction(type = "DRAW", amount = 15000.0, timestamp = 1760000000000L, clientUuid = "p1-tx-1")
        )
        db1.accountClosureDao().insertIfAbsent(
            AccountClosureEntity(
                clientUuid = "p1-cl-1",
                workerKey = w1,
                periodStartMs = 1759000000000L,
                periodEndMs = 1759900000000L,
                netBalanceCarriedForward = 90000.0,
                settlementTxUuid = "p1-cl-1"
            )
        )
        val db2 = AppDatabase.getDatabaseForUser(context, w2)
        db2.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(id = 1, employeeName = w2, monthlySalary = 150000.0, openingBalance = 5000.0)
        )
        db2.transactionDao().insertTransaction(
            Transaction(type = "DEPOSIT", amount = 7000.0, timestamp = 1760050000000L, clientUuid = "p1-tx-2")
        )

        // Daily report approvals for both workers
        val day1 = SalaryCalculationEngine.startOfDayMs(1760100000000L)
        val day2 = SalaryCalculationEngine.startOfDayMs(1760186400000L)
        assertTrue(DailyReportApprovalStore.approveDayOnce(prefs, w1, day1))
        assertTrue(DailyReportApprovalStore.approveDayOnce(prefs, w1, day2))
        assertTrue(DailyReportApprovalStore.approveDayOnce(prefs, w2, day1))

        // Individual & Enterprise weekly schedules
        LocalWorkScheduleStore.save(
            prefs,
            WorkScheduleScope.INDIVIDUAL,
            listOf(
                WeeklyWorkSchedule(
                    clientUuid = "ws-ind-1",
                    name = "دوام فردي",
                    hoursPerDay = 9.0,
                    daysOfWeek = setOf(Calendar.SATURDAY, Calendar.SUNDAY),
                    updatedAt = 2000L
                )
            )
        )
        LocalWorkScheduleStore.save(
            prefs,
            WorkScheduleScope.ENTERPRISE,
            listOf(
                WeeklyWorkSchedule(
                    clientUuid = "ws-ent-1",
                    name = "دوام مؤسسة",
                    hoursPerDay = 10.0,
                    daysOfWeek = setOf(Calendar.MONDAY, Calendar.TUESDAY),
                    updatedAt = 2500L
                )
            )
        )

        // Shifts, distribution modes with timestamps, and snapshot
        LocalShiftStore.saveShifts(
            prefs,
            WorkScheduleScope.ENTERPRISE,
            listOf(
                WorkShift(
                    shiftUuid = "sh-ent-1",
                    name = "وردية صباحية",
                    startTime = "08:00",
                    endTime = "16:00",
                    daysOfWeek = setOf(Calendar.SATURDAY, Calendar.SUNDAY),
                    updatedAt = 3000L
                )
            )
        )
        LocalShiftStore.saveDistributionMode(prefs, WorkScheduleScope.ENTERPRISE, ShiftDistributionMode.EQUAL_SPLIT, updatedAt = 3100L)
        LocalShiftStore.saveDistributionMode(prefs, WorkScheduleScope.INDIVIDUAL, ShiftDistributionMode.BY_HOURS, updatedAt = 2900L)
        LocalShiftSnapshotStore.put(
            prefs,
            w1,
            ShiftAbsenceSnapshot(
                txClientUuid = "p1-tx-1",
                shiftUuid = "sh-ent-1",
                shiftName = "وردية صباحية",
                startTime = "08:00",
                endTime = "16:00",
                shiftHours = 8.0,
                dayTotalHours = 8.0,
                activeShiftsCountForDay = 1,
                distributionMode = ShiftDistributionMode.EQUAL_SPLIT,
                withSpending = false,
                isSpendingDeductedFromSalary = true,
                salaryDeductionAmount = 6000.0,
                shiftSpendingAmount = 0.0,
                externalSpendingCharge = 0.0,
                dayMidnightMs = day1,
                recordedAtMs = 3200L
            )
        )

        // Export SINGLE .json.gz containing entire enterprise account
        val (summary, gzBytes) = BackupManager.exportCloudBackupJsonGzBytes(context, ownerId, ownerEmail)
        assertNotNull(summary)
        assertNotNull(gzBytes)
        assertEquals(2, summary!!.workersCount)

        // Wipe local device storage completely to simulate new phone install
        AppDatabase.closeDatabase()
        context.databaseList()
            .filterNot { it.startsWith("androidx.work") }
            .forEach { context.deleteDatabase(it) }
        prefs.edit().clear().commit()
        seedOwner(ownerId, ownerEmail, listOf(w1))

        // Inspect & restore from single .json.gz
        val (inspected, err) = BackupManager.inspectBackupFromBytes(context, gzBytes!!, "latest_backup.json.gz")
        assertTrue("Inspect error: $err", inspected != null && err == null)
        val outcome = BackupManager.executeRestore(
            context = context,
            inspected = inspected!!,
            mergeWithExisting = true,
            expectedOwnerUserId = ownerId,
            expectedOwnerEmail = ownerEmail
        )
        assertTrue("Restore failed: $outcome", outcome is RestoreOutcome.Success)

        // Verify daily report approvals restored cleanly for both workers
        assertTrue(DailyReportApprovalStore.isDayApproved(prefs, w1, day1))
        assertTrue(DailyReportApprovalStore.isDayApproved(prefs, w1, day2))
        assertTrue(DailyReportApprovalStore.isDayApproved(prefs, w2, day1))
        assertFalse(DailyReportApprovalStore.isDayApproved(prefs, w2, day2))
        assertEquals(listOf(day1, day2), DailyReportApprovalStore.exportApprovedDaysForWorker(prefs, w1))

        // Verify schedules restored cleanly per scope
        val indSchedules = LocalWorkScheduleStore.load(prefs, WorkScheduleScope.INDIVIDUAL)
        assertEquals(1, indSchedules.size)
        assertEquals("دوام فردي", indSchedules.first().name)
        val entSchedules = LocalWorkScheduleStore.load(prefs, WorkScheduleScope.ENTERPRISE)
        assertEquals(1, entSchedules.size)
        assertEquals("دوام مؤسسة", entSchedules.first().name)

        // Verify shifts, distribution mode + timestamps, and snapshots restored cleanly
        val entShifts = LocalShiftStore.loadShifts(prefs, WorkScheduleScope.ENTERPRISE)
        assertEquals(1, entShifts.size)
        assertEquals("وردية صباحية", entShifts.first().name)
        assertEquals(ShiftDistributionMode.EQUAL_SPLIT, LocalShiftStore.loadDistributionMode(prefs, WorkScheduleScope.ENTERPRISE))
        assertEquals(3100L, LocalShiftStore.loadDistributionModeUpdatedAt(prefs, WorkScheduleScope.ENTERPRISE))
        assertEquals(ShiftDistributionMode.BY_HOURS, LocalShiftStore.loadDistributionMode(prefs, WorkScheduleScope.INDIVIDUAL))
        assertEquals(2900L, LocalShiftStore.loadDistributionModeUpdatedAt(prefs, WorkScheduleScope.INDIVIDUAL))
        val snap = LocalShiftSnapshotStore.loadAll(prefs, w1)["p1-tx-1"]
        assertNotNull(snap)
        assertEquals("وردية صباحية", snap!!.shiftName)
        assertEquals(6000.0, snap.salaryDeductionAmount, 0.001)

        // Verify financial balances/settings/closures stayed 100% intact
        val rDb1 = AppDatabase.getDatabaseForUser(context, w1)
        val s1 = rDb1.salaryDao().getSalarySettingsDirect()!!
        assertEquals(180000.0, s1.monthlySalary, 0.001)
        assertEquals(12000.0, s1.openingBalance, 0.001)
        assertEquals(1, rDb1.transactionDao().getAllTransactionsDirect().size)
        assertEquals(15000.0, rDb1.transactionDao().getAllTransactionsDirect().first().amount, 0.001)
        assertEquals(1, rDb1.accountClosureDao().getAllClosuresDirect().size)
        assertEquals(90000.0, rDb1.accountClosureDao().getAllClosuresDirect().first().netBalanceCarriedForward, 0.001)

        val rDb2 = AppDatabase.getDatabaseForUser(context, w2)
        assertEquals(150000.0, rDb2.salaryDao().getSalarySettingsDirect()!!.monthlySalary, 0.001)
        assertEquals(7000.0, rDb2.transactionDao().getAllTransactionsDirect().first().amount, 0.001)

        // Re-restore same archive: verify zero duplicates in approvals or transactions
        val (inspected2, _) = BackupManager.inspectBackupFromBytes(context, gzBytes, "latest_backup.json.gz")
        val outcome2 = BackupManager.executeRestore(
            context = context,
            inspected = inspected2!!,
            mergeWithExisting = true,
            expectedOwnerUserId = ownerId,
            expectedOwnerEmail = ownerEmail
        )
        assertTrue(outcome2 is RestoreOutcome.Success)
        assertEquals(listOf(day1, day2), DailyReportApprovalStore.exportApprovedDaysForWorker(prefs, w1))
        val rDb1After = AppDatabase.getDatabaseForUser(context, w1)
        assertEquals(1, rDb1After.transactionDao().getAllTransactionsDirect().size)
    }

    @Test
    fun workScheduleMerge_handlesEditsTombstonesAndLegacyMissingUpdatedAt() {
        // Local device B state
        val s1Local = WeeklyWorkSchedule(clientUuid = "s1", name = "قديم", hoursPerDay = 8.0, daysOfWeek = setOf(Calendar.SATURDAY), updatedAt = 1000L)
        val s2Local = WeeklyWorkSchedule(clientUuid = "s2", name = "سيُحذف", hoursPerDay = 6.0, daysOfWeek = setOf(Calendar.FRIDAY), updatedAt = 1500L)
        val s3Local = WeeklyWorkSchedule(clientUuid = "s3", name = "محلي جديد", hoursPerDay = 7.0, daysOfWeek = setOf(Calendar.THURSDAY), updatedAt = 1800L)
        LocalWorkScheduleStore.save(prefs, WorkScheduleScope.INDIVIDUAL, listOf(s1Local, s2Local, s3Local))

        // Saving without s2 creates a tombstone automatically
        val afterDelete = LocalWorkScheduleStore.save(
            prefs,
            WorkScheduleScope.INDIVIDUAL,
            listOf(s1Local.copy(name = "معدّل محلياً", updatedAt = 2000L), s3Local)
        )
        assertEquals(2, afterDelete.size)
        val allWithTomb = LocalWorkScheduleStore.load(prefs, WorkScheduleScope.INDIVIDUAL, includeDeleted = true)
        assertTrue(allWithTomb.any { it.clientUuid == "s2" && it.isDeleted })

        // Restoring an OLDER backup (even with missing updated_at_ms!) must NEVER revert s1 or resurrect s2
        val legacyBackupJson = JSONArray().apply {
            put(
                JSONObject()
                    .put("client_uuid", "s1")
                    .put("name", "اسم قديم جداً بدون تاريخ")
                    .put("hours_per_day", 12.0)
                    .put("days_of_week", JSONArray(listOf(Calendar.SATURDAY)))
                    .put("is_active", true)
            )
            put(
                JSONObject()
                    .put("client_uuid", "s2")
                    .put("name", "عودة غير مرغوبة")
                    .put("hours_per_day", 6.0)
                    .put("days_of_week", JSONArray(listOf(Calendar.FRIDAY)))
                    .put("is_active", true)
                    .put("updated_at_ms", 1600L)
            )
            put(
                JSONObject()
                    .put("client_uuid", "s4")
                    .put("name", "جدول من جهاز آخر")
                    .put("hours_per_day", 10.0)
                    .put("days_of_week", JSONArray(listOf(Calendar.SUNDAY)))
                    .put("is_active", true)
                    .put("updated_at_ms", 2100L)
            )
        }.toString()

        LocalWorkScheduleStore.restoreFromBackup(prefs, legacyBackupJson, null, null)

        val activeAfterMerge = LocalWorkScheduleStore.load(prefs, WorkScheduleScope.INDIVIDUAL)
        assertEquals("معدّل محلياً", activeAfterMerge.first { it.clientUuid == "s1" }.name)
        assertFalse("Tombstoned s2 must stay deleted", activeAfterMerge.any { it.clientUuid == "s2" })
        assertTrue("Local s3 must stay intact", activeAfterMerge.any { it.clientUuid == "s3" })
        assertEquals("جدول من جهاز آخر", activeAfterMerge.first { it.clientUuid == "s4" }.name)
    }

    @Test
    fun shiftMerge_respectsUpdatedAtTombstonesDistModeTimestampAndImmutableSnapshots() {
        // Local device B state
        LocalShiftStore.saveShifts(
            prefs,
            WorkScheduleScope.ENTERPRISE,
            listOf(
                WorkShift(shiftUuid = "sh-1", name = "صباحية محدثة", startTime = "07:00", endTime = "15:00", daysOfWeek = setOf(Calendar.SATURDAY), updatedAt = 3000L),
                WorkShift(shiftUuid = "sh-2", name = "مسائية ستُحذف", startTime = "15:00", endTime = "23:00", daysOfWeek = setOf(Calendar.SATURDAY), updatedAt = 1200L)
            )
        )
        LocalShiftStore.saveDistributionMode(prefs, WorkScheduleScope.ENTERPRISE, ShiftDistributionMode.EQUAL_SPLIT, updatedAt = 3000L)

        val originalSnap = ShiftAbsenceSnapshot(
            txClientUuid = "tx-immut-1",
            shiftUuid = "sh-1",
            shiftName = "صباحية أصلية",
            startTime = "08:00",
            endTime = "16:00",
            shiftHours = 8.0,
            dayTotalHours = 8.0,
            activeShiftsCountForDay = 1,
            distributionMode = ShiftDistributionMode.BY_HOURS,
            withSpending = false,
            isSpendingDeductedFromSalary = true,
            salaryDeductionAmount = 5000.0,
            shiftSpendingAmount = 0.0,
            externalSpendingCharge = 0.0,
            dayMidnightMs = 1760000000000L,
            recordedAtMs = 1000L
        )
        LocalShiftSnapshotStore.put(prefs, "عامل_أ", originalSnap)

        // Incoming backup from Device A:
        // - older sh-1 without updated_at_ms (must NOT win)
        // - newer tombstone for sh-2 (updatedAt=3500L -> MUST win)
        // - new sh-3 (MUST be added)
        // - older mode BY_HOURS (updatedAt=1000L -> must NOT overwrite EQUAL_SPLIT)
        // - altered snapshot for tx-immut-1 (must NOT overwrite originalSnap)
        val incomingShifts = JSONArray().apply {
            put(
                JSONObject()
                    .put("shift_uuid", "sh-1")
                    .put("name", "صباحية قديمة")
                    .put("start_time", "08:00")
                    .put("end_time", "16:00")
                    .put("days_of_week", JSONArray(listOf(Calendar.SATURDAY)))
            )
            put(
                JSONObject()
                    .put("shift_uuid", "sh-2")
                    .put("name", "مسائية محذوفة")
                    .put("start_time", "15:00")
                    .put("end_time", "23:00")
                    .put("days_of_week", JSONArray(listOf(Calendar.SATURDAY)))
                    .put("is_active", false)
                    .put("is_deleted", true)
                    .put("updated_at_ms", 3500L)
            )
            put(
                JSONObject()
                    .put("shift_uuid", "sh-3")
                    .put("name", "ليلية جديدة")
                    .put("start_time", "23:00")
                    .put("end_time", "07:00")
                    .put("days_of_week", JSONArray(listOf(Calendar.SATURDAY)))
                    .put("updated_at_ms", 3200L)
            )
        }.toString()

        LocalShiftStore.restoreFromBackup(
            prefs = prefs,
            individualShiftsJson = null,
            enterpriseShiftsJson = incomingShifts,
            individualMode = null,
            enterpriseMode = ShiftDistributionMode.BY_HOURS.name,
            enterpriseModeUpdatedAt = 1000L
        )
        LocalShiftSnapshotStore.restoreFromBackup(
            prefs = prefs,
            workerKey = "عامل_أ",
            rawJson = JSONObject().put("tx-immut-1", originalSnap.copy(shiftName = "اسم محرف", salaryDeductionAmount = 99999.0).toJson()).toString()
        )

        val activeShifts = LocalShiftStore.loadShifts(prefs, WorkScheduleScope.ENTERPRISE)
        assertEquals("صباحية محدثة", activeShifts.first { it.shiftUuid == "sh-1" }.name)
        assertFalse("sh-2 must stay tombstoned", activeShifts.any { it.shiftUuid == "sh-2" })
        assertEquals("ليلية جديدة", activeShifts.first { it.shiftUuid == "sh-3" }.name)
        assertEquals(ShiftDistributionMode.EQUAL_SPLIT, LocalShiftStore.loadDistributionMode(prefs, WorkScheduleScope.ENTERPRISE))
        assertEquals(3000L, LocalShiftStore.loadDistributionModeUpdatedAt(prefs, WorkScheduleScope.ENTERPRISE))

        val loadedSnap = LocalShiftSnapshotStore.loadAll(prefs, "عامل_أ")["tx-immut-1"]!!
        assertEquals("صباحية أصلية", loadedSnap.shiftName)
        assertEquals(5000.0, loadedSnap.salaryDeductionAmount, 0.001)
    }

    @Test
    fun olderGzipJsonV2WithoutApprovalsOrModeTimestamps_decodesBackwardCompatibly() {
        val oldJson = JSONObject()
            .put("format", CompressedJsonBackupCodec.FORMAT_V2)
            .put("version", CompressedJsonBackupCodec.VERSION_V2)
            .put("createdAtMs", 1760000000000L)
            .put("registeredUsers", JSONArray(listOf("عامل_قديم")))
            .put(
                "workers",
                JSONArray().put(
                    JSONObject()
                        .put("workerName", "عامل_قديم")
                        .put("employeeName", "عامل_قديم")
                        .put("settings", JSONObject().put("monthlySalary", 100000.0))
                        .put("transactions", JSONArray())
                )
            )
            .toString()

        val decoded = CompressedJsonBackupCodec.decodeFromJson(oldJson)
        assertEquals(1, decoded.workers.size)
        assertTrue(decoded.workers.first().approvedReportDays.isEmpty())
        assertEquals(0L, decoded.individualShiftDistributionModeUpdatedAt)
        assertEquals(0L, decoded.enterpriseShiftDistributionModeUpdatedAt)
    }
}
