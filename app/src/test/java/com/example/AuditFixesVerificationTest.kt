package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.SalarySettings
import com.example.data.SpendingHistory
import com.example.data.Transaction
import com.example.util.EmployeeRegistryManager
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import com.example.util.WeeklyWorkSchedule
import com.example.util.WorkScheduleResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuditFixesVerificationTest {

    private lateinit var context: Context
    private lateinit var prefsName: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefsName = "audit_fixes_test_prefs"
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun dateMs(year: Int, month1Based: Int, day: Int, hour: Int = 10, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, month1Based - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun employeeRename_chainsCanonicalSyncKeyAlias_preservesLockedNumber_andBlocksDeleteWithRecords() {
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val assigned = EmployeeRegistryManager.allocateOrGetLockedNumber(
            prefs = prefs,
            workerName = "عامل فلان",
            requestedNumber = 1005,
            existingSavedNumber = 0
        ).getOrThrow()
        assertEquals(1005, assigned)

        // First rename: "عامل فلان" -> "أحمد"
        val canonical1 = EmployeeRegistryManager.recordSyncKeyAlias(prefs, "عامل فلان", "أحمد")
        EmployeeRegistryManager.transferNumberOnRename(prefs, "عامل فلان", "أحمد", assigned)
        assertEquals("عامل فلان", canonical1)
        assertEquals("عامل فلان", EmployeeRegistryManager.resolveSyncKey(prefs, "أحمد"))
        assertEquals(1005, EmployeeRegistryManager.getAssignedNumber(prefs, "أحمد"))

        // Second rename: "أحمد" -> "أحمد علي"
        val canonical2 = EmployeeRegistryManager.recordSyncKeyAlias(prefs, "أحمد", "أحمد علي")
        EmployeeRegistryManager.transferNumberOnRename(prefs, "أحمد", "أحمد علي", assigned)
        assertEquals("عامل فلان", canonical2)
        assertEquals("عامل فلان", EmployeeRegistryManager.resolveSyncKey(prefs, "أحمد علي"))
        assertEquals(1005, EmployeeRegistryManager.getAssignedNumber(prefs, "أحمد علي"))

        // Renaming back to the original canonical name clears redundant alias cleanly
        val canonical3 = EmployeeRegistryManager.recordSyncKeyAlias(prefs, "أحمد علي", "عامل فلان")
        assertEquals("عامل فلان", canonical3)
        assertEquals("عامل فلان", EmployeeRegistryManager.resolveSyncKey(prefs, "عامل فلان"))

        // Delete guard blocks deletion when linked records exist
        val blocked = EmployeeRegistryManager.checkCanDeleteWorker(
            transactionCount = 2,
            salaryHistoryCount = 0,
            spendingHistoryCount = 1,
            leaveCount = 0,
            pieceTypeCount = 0
        )
        assertFalse(blocked.canDelete)
        assertEquals(3, blocked.totalLinkedRecords)

        val allowed = EmployeeRegistryManager.checkCanDeleteWorker(0, 0, 0, 0, 0)
        assertTrue(allowed.canDelete)
    }

    @Test
    fun workSchedules_groupByHoursAndState_andFridaySixHourAbsenceMath() {
        // Legacy 7-day entries: Sat-Thu = 12h, Fri = 6h
        val legacySevenDays = listOf(
            WeeklyWorkSchedule("day-7", "السبت", 12.0, setOf(Calendar.SATURDAY), isActive = true),
            WeeklyWorkSchedule("day-1", "الأحد", 12.0, setOf(Calendar.SUNDAY), isActive = true),
            WeeklyWorkSchedule("day-2", "الإثنين", 12.0, setOf(Calendar.MONDAY), isActive = true),
            WeeklyWorkSchedule("day-3", "الثلاثاء", 12.0, setOf(Calendar.TUESDAY), isActive = true),
            WeeklyWorkSchedule("day-4", "الأربعاء", 12.0, setOf(Calendar.WEDNESDAY), isActive = true),
            WeeklyWorkSchedule("day-5", "الخميس", 12.0, setOf(Calendar.THURSDAY), isActive = true),
            WeeklyWorkSchedule("day-6", "الجمعة", 6.0, setOf(Calendar.FRIDAY), isActive = true)
        )
        val grouped = WorkScheduleResolver.groupSchedulesByHoursAndState(legacySevenDays)
        assertEquals(2, grouped.size)
        assertEquals(6, grouped[0].daysOfWeek.size)
        assertEquals(12.0, grouped[0].hoursPerDay, 0.001)
        assertEquals("السبت - الخميس", WorkScheduleResolver.daysSummaryAr(grouped[0].daysOfWeek))
        assertEquals(setOf(Calendar.FRIDAY), grouped[1].daysOfWeek)
        assertEquals(6.0, grouped[1].hoursPerDay, 0.001)
        assertEquals("الجمعة", WorkScheduleResolver.daysSummaryAr(grouped[1].daysOfWeek))

        // Validate Friday 6h: 2h absence = 2/6 day, full-day Friday absence = 6h (1.0 day) NOT 12h
        val friMs = dateMs(2026, 12, 25) // Friday
        val satAfterMs = dateMs(2026, 12, 26, 12, 0)
        val settings = SalarySettings(
            employeeName = "سالم",
            workMode = "MONTHLY",
            monthlySalary = 300_000.0, // 10,000/day
            standardSpendingAmount = 0.0,
            startWorkDate = dateMs(2026, 12, 25, 0, 0)
        )

        val twoHourMetrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = listOf(Transaction(type = "ABSENCE", amount = 2.0, timestamp = friMs, withSpending = true)),
            nowMs = satAfterMs,
            weeklySchedules = grouped
        )
        // 1 completed day (Fri 25) * 10,000 = 10,000 gross; 2h/6h = 1/3 day deduction
        assertEquals(2.0 / 6.0, twoHourMetrics.absenceCount, 0.001)
        assertEquals(10_000.0 * (1.0 - 2.0 / 6.0), twoHourMetrics.accumulatedEarned, 1.0)

        val fullFridayMetrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = listOf(Transaction(type = "ABSENCE", amount = 6.0, timestamp = friMs, withSpending = true)),
            nowMs = satAfterMs,
            weeklySchedules = grouped
        )
        // Full Friday (6h) = 1.0 day absence, earned = 0.0 (NOT 12h!)
        assertEquals(1.0, fullFridayMetrics.absenceCount, 0.001)
        assertEquals(0.0, fullFridayMetrics.accumulatedEarned, 1.0)
    }

    @Test
    fun spendingHistory_editPreservesClientUuid_allowsZero_andLeavesPriorMonthsUnchanged() {
        val novStart = dateMs(2026, 11, 1, 0, 0)
        val novMid = dateMs(2026, 11, 15, 12, 0)
        val decStart = dateMs(2026, 12, 1, 0, 0)
        val decMid = dateMs(2026, 12, 15, 12, 0)

        val settings = SalarySettings(
            employeeName = "محمد",
            workMode = "MONTHLY",
            monthlySalary = 150_000.0,
            standardSpendingAmount = 2_000.0,
            startWorkDate = novStart
        )
        val novEntry = SpendingHistory(
            id = 1,
            dailyAmount = 2_000.0,
            effectiveStartDate = novStart,
            note = "صرفية نوفمبر",
            clientUuid = "uuid-nov-fixed"
        )
        val decEntryOriginal = SpendingHistory(
            id = 2,
            dailyAmount = 3_000.0,
            effectiveStartDate = decStart,
            note = "صرفية ديسمبر",
            clientUuid = "uuid-dec-fixed"
        )
        // Simulate edit of December record to 0.0 while preserving clientUuid
        val decEntryEdited = decEntryOriginal.copy(
            dailyAmount = 0.0,
            note = "بدون صرفية يومية في ديسمبر",
            syncState = "PENDING"
        )
        assertEquals("uuid-dec-fixed", decEntryEdited.clientUuid)

        val histories = listOf(novEntry, decEntryEdited)
        val resolvedNov = SalaryCalculationEngine.resolveSpendingAmountForDay(novMid, settings, histories)
        val resolvedDec = SalaryCalculationEngine.resolveSpendingAmountForDay(decMid, settings, histories)
        assertEquals(2_000.0, resolvedNov, 0.001)
        assertEquals(0.0, resolvedDec, 0.001)
    }

    @Test
    fun pdfPrintHelper_printsAllTransactionsFromFirstDayAfterSettlement_andRespectsExplicitFilter() {
        val nov10 = dateMs(2026, 11, 10, 9, 0)
        val nov30 = dateMs(2026, 11, 30, 18, 0)
        val dec10 = dateMs(2026, 12, 10, 9, 0)
        val nowMs = dateMs(2026, 12, 20, 12, 0)

        val settings = SalarySettings(
            employeeName = "علي",
            workMode = "MONTHLY",
            monthlySalary = 300_000.0,
            standardSpendingAmount = 0.0,
            currency = "ريال",
            startWorkDate = dateMs(2026, 11, 1, 0, 0)
        )
        val txs = listOf(
            Transaction(id = 1, type = "DRAW", amount = 11_111.0, voiceText = "سلفة قبل الإقفال", timestamp = nov10, clientUuid = "tx-pre"),
            Transaction(id = 2, type = "SETTLEMENT", amount = 50_000.0, voiceText = "إقفال وتصفية نوفمبر", timestamp = nov30, clientUuid = "tx-settle"),
            Transaction(id = 3, type = "DRAW", amount = 22_222.0, voiceText = "سلفة بعد الإقفال", timestamp = dec10, clientUuid = "tx-post")
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(settings = settings, txList = txs, nowMs = nowMs)

        // Full report (startDateFilter = null, endDateFilter = null) MUST include pre-settlement, settlement, and post-settlement
        val fullHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            startDateFilter = null,
            endDateFilter = null,
            nowMs = nowMs
        )
        assertTrue("Pre-settlement tx must appear in full statement", fullHtml.contains("سلفة قبل الإقفال"))
        assertTrue("Settlement tx must appear in full statement", fullHtml.contains("إقفال وتصفية نوفمبر"))
        assertTrue("Post-settlement tx must appear in full statement", fullHtml.contains("سلفة بعد الإقفال"))
        assertTrue("Full statement must start from first work day", fullHtml.contains("2026/11/01"))

        // Explicit December-only filter MUST exclude November pre-settlement transaction and include December
        val decOnlyHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            startDateFilter = dateMs(2026, 12, 1, 0, 0),
            endDateFilter = dateMs(2026, 12, 31, 23, 59),
            nowMs = nowMs
        )
        assertFalse("Filtered report must exclude Nov tx", decOnlyHtml.contains("سلفة قبل الإقفال"))
        assertTrue("Filtered report must include Dec tx", decOnlyHtml.contains("سلفة بعد الإقفال"))
    }
}
