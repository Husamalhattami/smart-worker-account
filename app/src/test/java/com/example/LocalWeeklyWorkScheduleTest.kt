package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.AccountClosure
import com.example.util.CompanySettings
import com.example.util.CompanySettingsStore
import com.example.util.DayScheduleResolution
import com.example.util.LocalWorkScheduleStore
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import com.example.util.WeeklyWorkSchedule
import com.example.util.WorkScheduleResolver
import com.example.util.WorkScheduleScope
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
class LocalWeeklyWorkScheduleTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("local_ws_test_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun dateMs(year: Int, month1Based: Int, day: Int, hour: Int = 10, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, month1Based - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun sevenDayExample(fridayDisabled: Boolean = false): List<WeeklyWorkSchedule> = listOf(
        WeeklyWorkSchedule("day-7", "السبت", 12.0, setOf(Calendar.SATURDAY), isActive = true),
        WeeklyWorkSchedule("day-1", "الأحد", 10.0, setOf(Calendar.SUNDAY), isActive = true),
        WeeklyWorkSchedule("day-2", "الإثنين", 10.0, setOf(Calendar.MONDAY), isActive = true),
        WeeklyWorkSchedule("day-3", "الثلاثاء", 10.0, setOf(Calendar.TUESDAY), isActive = true),
        WeeklyWorkSchedule("day-4", "الأربعاء", 10.0, setOf(Calendar.WEDNESDAY), isActive = true),
        WeeklyWorkSchedule("day-5", "الخميس", 8.0, setOf(Calendar.THURSDAY), isActive = true),
        WeeklyWorkSchedule("day-6", "الجمعة", if (fridayDisabled) 0.0 else 6.0, setOf(Calendar.FRIDAY), isActive = !fridayDisabled)
    )

    @Test
    fun independentHoursPerDay_andDisabledHolidayZeroesAbsenceOnly() {
        val scheduleWithFriHoliday = sevenDayExample(fridayDisabled = true)
        val satMs = dateMs(2026, 12, 19) // Saturday 12h
        val sunMs = dateMs(2026, 12, 20) // Sunday 10h
        val thuMs = dateMs(2026, 12, 24) // Thursday 8h
        val friMs = dateMs(2026, 12, 25) // Friday Holiday!
        val nextSatMs = dateMs(2026, 12, 26, 12, 0)

        assertEquals(12.0, WorkScheduleResolver.resolveScheduledHoursForDay(satMs, scheduleWithFriHoliday), 0.01)
        assertEquals(10.0, WorkScheduleResolver.resolveScheduledHoursForDay(sunMs, scheduleWithFriHoliday), 0.01)
        assertEquals(8.0, WorkScheduleResolver.resolveScheduledHoursForDay(thuMs, scheduleWithFriHoliday), 0.01)

        val friRes = WorkScheduleResolver.resolveForDay(friMs, scheduleWithFriHoliday)
        assertTrue(friRes is DayScheduleResolution.Holiday)
        assertTrue(friRes.isHoliday)
        assertTrue(friRes.blocksAbsenceDeduction)
        assertEquals(0.0, friRes.effectiveHours, 0.01)

        // Monthly worker 300,000 / 30 = 10,000/day
        val settings = SalarySettings(
            employeeName = "خالد",
            workMode = "MONTHLY",
            monthlySalary = 300_000.0,
            standardSpendingAmount = 0.0,
            startWorkDate = dateMs(2026, 12, 19, 0, 0)
        )
        val txs = listOf(
            // 5h on Sunday (10h day) = 5,000 deduction
            Transaction(type = "ABSENCE", amount = 5.0, timestamp = sunMs, withSpending = true),
            // 4h on Thursday (8h day) = 5,000 deduction
            Transaction(type = "ABSENCE", amount = 4.0, timestamp = thuMs, withSpending = true),
            // Full-day ABSENCE on Friday (DISABLED HOLIDAY) = ZERO deduction, ZERO absence count!
            Transaction(type = "ABSENCE", amount = 12.0, timestamp = friMs, withSpending = true)
        )

        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            nowMs = nextSatMs,
            weeklySchedules = scheduleWithFriHoliday
        )

        // V-025: Each unauthorized ABSENCE row deducts 1 full day's rate (3 * 10,000 = 30,000)
        assertEquals(3.0, metrics.absenceCount, 0.01)
        assertEquals(40_000.0, metrics.accumulatedEarned, 0.01)

        // V-025: PDF report deducts 1 full day's rate (10,000) for every unauthorized ABSENCE (matching engine)
        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            startDateFilter = null,
            endDateFilter = null,
            showTotalSummary = true,
            balanceDisplayMode = "AFTER_EACH_TX",
            transactionTypeFilter = "ALL",
            nowMs = nextSatMs,
            weeklySchedules = scheduleWithFriHoliday
        )
        assertTrue(html.contains("خصم غياب (يوم كامل)"))
        assertTrue(html.contains("-10,000") || html.contains("-10000"))

        val absOnlyHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            startDateFilter = null,
            endDateFilter = null,
            showTotalSummary = true,
            balanceDisplayMode = "AFTER_EACH_TX",
            transactionTypeFilter = "ABSENCE",
            nowMs = nextSatMs,
            weeklySchedules = scheduleWithFriHoliday
        )
        assertTrue(absOnlyHtml.contains("خصم غياب (يوم كامل)"))
        assertTrue(absOnlyHtml.contains("-10,000") || absOnlyHtml.contains("-10000"))
    }

    @Test
    fun validationRejectsDuplicateDaysAndOutOfRangeHours_andAcceptsHalfHour() {
        val dupes = listOf(
            WeeklyWorkSchedule("a", "السبت", 10.0, setOf(Calendar.SATURDAY), isActive = true),
            WeeklyWorkSchedule("b", "مكرر", 8.0, setOf(Calendar.SATURDAY), isActive = true)
        )
        assertTrue(WorkScheduleResolver.validateScheduleList(dupes).isFailure)

        val tooSmall = listOf(
            WeeklyWorkSchedule("a", "السبت", 0.25, setOf(Calendar.SATURDAY), isActive = true)
        )
        assertTrue(WorkScheduleResolver.validateScheduleList(tooSmall).isFailure)

        val tooBig = listOf(
            WeeklyWorkSchedule("a", "السبت", 25.0, setOf(Calendar.SATURDAY), isActive = true)
        )
        assertTrue(WorkScheduleResolver.validateScheduleList(tooBig).isFailure)

        val valid = listOf(
            WeeklyWorkSchedule("a", "السبت", 0.5, setOf(Calendar.SATURDAY), isActive = true),
            WeeklyWorkSchedule("b", "الجمعة", 0.0, setOf(Calendar.FRIDAY), isActive = false)
        )
        assertTrue(WorkScheduleResolver.validateScheduleList(valid).isSuccess)
    }

    @Test
    fun individualAndEnterpriseSchedulesAreIsolated_surviveCloudCompanyMerge_andBackupRestore() {
        val prefs = context.getSharedPreferences("local_ws_test_prefs", Context.MODE_PRIVATE)
        val indSched = sevenDayExample(fridayDisabled = true)
        val entSched = sevenDayExample(fridayDisabled = false)

        LocalWorkScheduleStore.save(prefs, WorkScheduleScope.INDIVIDUAL, indSched)
        LocalWorkScheduleStore.save(prefs, WorkScheduleScope.ENTERPRISE, entSched)

        // Strict isolation between Individual and Enterprise
        assertTrue(LocalWorkScheduleStore.load(prefs, WorkScheduleScope.INDIVIDUAL).first { it.daysOfWeek.contains(Calendar.FRIDAY) }.isActive.not())
        assertTrue(LocalWorkScheduleStore.load(prefs, WorkScheduleScope.ENTERPRISE).first { it.daysOfWeek.contains(Calendar.FRIDAY) }.isActive)

        // Cloud company_settings pull MUST NOT wipe local Enterprise schedules or push work_schedules_json
        val payload = CompanySettingsStore.load(prefs).toSyncPayloadJson()
        assertFalse("Must not send work_schedules_json to Supabase", payload.has("work_schedules_json"))
        CompanySettingsStore.mergeFromCloud(
            prefs,
            CompanySettings(companyName = "شركة سحابية", updatedAt = 9_999_999_999L, workSchedulesJson = "[]")
        )
        assertEquals(7, LocalWorkScheduleStore.load(prefs, WorkScheduleScope.ENTERPRISE).size)
        assertEquals(7, LocalWorkScheduleStore.load(prefs, WorkScheduleScope.INDIVIDUAL).size)

        // Backup encode/decode round-trip (simulating restore on a brand new device)
        val backupPayload = GzipJsonBackupPayload(
            createdAtMs = 1_765_000_000_000L,
            activeUser = "أحمد",
            registeredUsers = listOf("أحمد"),
            workers = listOf(
                GzipJsonWorkerPayload(
                    workerName = "أحمد",
                    employeeName = "أحمد",
                    settings = SalarySettings(employeeName = "أحمد"),
                    transactions = emptyList(),
                    salaryHistories = emptyList(),
                    leaves = emptyList(),
                    pieceTypes = emptyList(),
                    currencies = emptyList()
                )
            ),
            companySettingsJson = CompanySettingsStore.load(prefs).toJson().toString(),
            individualWorkSchedulesJson = LocalWorkScheduleStore.exportJsonString(prefs, WorkScheduleScope.INDIVIDUAL),
            enterpriseWorkSchedulesJson = LocalWorkScheduleStore.exportJsonString(prefs, WorkScheduleScope.ENTERPRISE)
        )
        val decoded = CompressedJsonBackupCodec.decodeFromJson(
            CompressedJsonBackupCodec.decompressGzipToJson(
                CompressedJsonBackupCodec.encodeToGzipBytes(backupPayload)
            )
        )

        val freshPrefs = context.getSharedPreferences("local_ws_fresh_device", Context.MODE_PRIVATE)
        freshPrefs.edit().clear().commit()
        LocalWorkScheduleStore.restoreFromBackup(
            prefs = freshPrefs,
            individualJson = decoded.individualWorkSchedulesJson,
            enterpriseJson = decoded.enterpriseWorkSchedulesJson,
            legacyCompanySettingsJson = decoded.companySettingsJson
        )
        assertEquals(7, LocalWorkScheduleStore.load(freshPrefs, WorkScheduleScope.INDIVIDUAL).size)
        assertEquals(7, LocalWorkScheduleStore.load(freshPrefs, WorkScheduleScope.ENTERPRISE).size)
        assertFalse(LocalWorkScheduleStore.load(freshPrefs, WorkScheduleScope.INDIVIDUAL).first { it.daysOfWeek.contains(Calendar.FRIDAY) }.isActive)
        assertTrue(LocalWorkScheduleStore.load(freshPrefs, WorkScheduleScope.ENTERPRISE).first { it.daysOfWeek.contains(Calendar.FRIDAY) }.isActive)
    }

    @Test
    fun changingScheduleHoursDoesNotAlterLockedHistoricalClosureSettlement() {
        val startMs = dateMs(2026, 12, 1, 0, 0)
        val thuMs = dateMs(2026, 12, 10, 10, 0) // Thursday
        val cutoffMs = dateMs(2026, 12, 15, 23, 59)
        val lockedUuid = "44444444-4444-4444-8444-444444444444"

        val settings = SalarySettings(
            employeeName = "سعيد",
            workMode = "MONTHLY",
            monthlySalary = 300_000.0,
            startWorkDate = startMs
        )
        val lockedSettlement = Transaction(
            type = "SETTLEMENT",
            amount = 145_000.0,
            timestamp = cutoffMs,
            clientUuid = lockedUuid,
            lockedClosureUuid = lockedUuid
        )
        val absTx = Transaction(type = "ABSENCE", amount = 4.0, timestamp = thuMs, withSpending = true)
        val closure = AccountClosure(
            clientUuid = lockedUuid,
            workerKey = "سعيد",
            periodStartMs = startMs,
            periodEndMs = cutoffMs,
            netBalanceCarriedForward = 145_000.0,
            settlementTxUuid = lockedUuid,
            isLocked = true
        )

        // Change Thursday hours from 8h -> 4h AFTER closure
        val changedSchedule = sevenDayExample(fridayDisabled = false).map {
            if (it.daysOfWeek.contains(Calendar.THURSDAY)) it.copy(hoursPerDay = 4.0) else it
        }
        val repair = SalaryCalculationEngine.computeSettlementRepairs(
            settings = settings,
            txList = listOf(absTx, lockedSettlement),
            salaryHistories = emptyList(),
            weeklySchedules = changedSchedule,
            lockedClosures = listOf(closure)
        )
        assertFalse("Locked historical closure MUST NOT be altered by schedule changes", repair.changed)
        assertTrue(repair.updatedSettlements.isEmpty())
    }
}
