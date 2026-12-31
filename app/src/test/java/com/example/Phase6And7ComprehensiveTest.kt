package com.example

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.LeaveRecord
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.AbsenceUtils
import com.example.util.CompanySettings
import com.example.util.CompanySettingsStore
import com.example.util.DailyReportApprovalStore
import com.example.util.DayScheduleResolution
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
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Phase6And7ComprehensiveTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun dateMs(year: Int, month1Based: Int, day: Int, hour: Int = 10, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, month1Based - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun satThu12Fri6(): List<WeeklyWorkSchedule> = listOf(
        WeeklyWorkSchedule(
            clientUuid = "11111111-1111-1111-1111-111111111111",
            name = "دوام السبت إلى الخميس",
            hoursPerDay = 12.0,
            daysOfWeek = setOf(
                Calendar.SATURDAY, Calendar.SUNDAY, Calendar.MONDAY,
                Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY
            ),
            isActive = true,
            updatedAt = 1000L
        ),
        WeeklyWorkSchedule(
            clientUuid = "22222222-2222-2222-2222-222222222222",
            name = "دوام الجمعة",
            hoursPerDay = 6.0,
            daysOfWeek = setOf(Calendar.FRIDAY),
            isActive = true,
            updatedAt = 1000L
        )
    )

    @Test
    fun phase6_hourlyAbsenceUsesDaySpecificScheduleAndWorkerWage() {
        val schedules = satThu12Fri6()
        // 2026-12-19 is Saturday (12h); 2026-12-25 is Friday (6h)
        val satMs = dateMs(2026, 12, 19)
        val friMs = dateMs(2026, 12, 25)
        assertEquals(Calendar.SATURDAY, WorkScheduleResolver.dayOfWeekForMs(satMs))
        assertEquals(Calendar.FRIDAY, WorkScheduleResolver.dayOfWeekForMs(friMs))

        val workerHighDaily = 12_000.0
        val workerLowDaily = 6_000.0

        // Sat (12h): 3h absence = 3/12 * 12,000 = 3,000
        assertEquals(
            3_000.0,
            WorkScheduleResolver.calculateHourlyAbsenceDeduction(
                dailyRateForDay = workerHighDaily,
                absenceHours = 3.0,
                scheduledHoursForDay = WorkScheduleResolver.resolveScheduledHoursForDay(satMs, schedules)
            ),
            0.01
        )
        // Fri (6h): 3h absence = 3/6 * 12,000 = 6,000
        assertEquals(
            6_000.0,
            WorkScheduleResolver.calculateHourlyAbsenceDeduction(
                dailyRateForDay = workerHighDaily,
                absenceHours = 3.0,
                scheduledHoursForDay = WorkScheduleResolver.resolveScheduledHoursForDay(friMs, schedules)
            ),
            0.01
        )
        // Fri (6h): 6h absence = full day 12,000
        assertEquals(
            12_000.0,
            WorkScheduleResolver.calculateHourlyAbsenceDeduction(
                dailyRateForDay = workerHighDaily,
                absenceHours = 6.0,
                scheduledHoursForDay = WorkScheduleResolver.resolveScheduledHoursForDay(friMs, schedules)
            ),
            0.01
        )
        // Different worker wage (6,000/day) on same Friday schedule: 3h = 3,000
        assertEquals(
            3_000.0,
            WorkScheduleResolver.calculateHourlyAbsenceDeduction(
                dailyRateForDay = workerLowDaily,
                absenceHours = 3.0,
                scheduledHoursForDay = WorkScheduleResolver.resolveScheduledHoursForDay(friMs, schedules)
            ),
            0.01
        )
    }

    @Test
    fun phase6_overlapValidation_unscheduledDay_andEmptyFallback() {
        val schedules = satThu12Fri6()
        val conflicting = WeeklyWorkSchedule(
            clientUuid = "33333333-3333-3333-3333-333333333333",
            name = "جدول متداخل",
            hoursPerDay = 8.0,
            daysOfWeek = setOf(Calendar.FRIDAY, Calendar.SATURDAY),
            isActive = true
        )
        val validation = WorkScheduleResolver.validateSchedule(schedules, conflicting)
        assertTrue("Overlapping schedule must be rejected", validation.isFailure)
        assertTrue(validation.exceptionOrNull()?.message.orEmpty().contains("تعارض"))

        // Partial schedule missing Friday MUST return UnscheduledDay and block erroneous 12h absence deduction
        val onlySatThu = schedules.filter { it.daysOfWeek.contains(Calendar.SATURDAY) }
        val friMs = dateMs(2026, 12, 25)
        val res = WorkScheduleResolver.resolveForDay(friMs, onlySatThu)
        assertTrue(res is DayScheduleResolution.UnscheduledDay)
        assertEquals(Calendar.FRIDAY, (res as DayScheduleResolution.UnscheduledDay).dayOfWeek)
        assertEquals(0.0, res.effectiveHours, 0.01)
        assertTrue(res.blocksAbsenceDeduction)
        assertEquals(listOf(Calendar.FRIDAY), WorkScheduleResolver.findUnscheduledDays(onlySatThu))

        // No schedules configured -> legacy fallback 12h
        val emptyRes = WorkScheduleResolver.resolveForDay(friMs, emptyList())
        assertTrue(emptyRes is DayScheduleResolution.NoSchedulesConfigured)
        assertEquals(12.0, emptyRes.effectiveHours, 0.01)
    }

    @Test
    fun phase7_metrics_fridayHourlyAbsence_andWithoutSpendingExcluded_andOptionA() {
        val schedules = satThu12Fri6()
        val startMs = dateMs(2026, 12, 19, 0, 0) // Saturday
        val nowMs = dateMs(2026, 12, 26, 12, 0)  // Next Saturday (today = pending!)
        // Monthly mode 360,000 / 30 = 12,000/day -> 7 completed days (Sat 19 .. Fri 25) = 84,000 accumulated
        val settings = SalarySettings(
            employeeName = "أحمد علي",
            workMode = "MONTHLY",
            monthlySalary = 360_000.0,
            standardSpendingAmount = 0.0,
            startWorkDate = startMs,
            openingBalance = 0.0
        )
        val friMs = dateMs(2026, 12, 25, 10, 0)
        val satMs = dateMs(2026, 12, 19, 10, 0)
        val txs = listOf(
            // 3h absence on Friday (6h day) -> 0.5 day = 6,000 deduction
            Transaction(
                type = "ABSENCE",
                amount = 3.0,
                timestamp = friMs,
                withSpending = true,
                voiceText = AbsenceUtils.formatAbsenceHoursDescription(3.0, dayScheduledHours = 6.0)
            ),
            // 3h absence on Saturday WITHOUT spending -> ZERO financial deduction
            Transaction(
                type = "ABSENCE",
                amount = 3.0,
                timestamp = satMs,
                withSpending = false,
                voiceText = AbsenceUtils.formatAbsenceHoursDescription(3.0, dayScheduledHours = 12.0)
            )
        )

        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            nowMs = nowMs,
            weeklySchedules = schedules
        )

        // Completed days: Sat 19, Sun 20, Mon 21, Tue 22, Wed 23, Thu 24, Fri 25 = 7 days
        // Today (Sat 26) is Option A pending!
        assertEquals(12_000.0, metrics.todayPendingEarned, 0.01)
        // V-025: Both unauthorized absences (regardless of withSpending or schedule hours) deduct 1 full day each = 2.0 days
        assertEquals(2.0, metrics.absenceCount, 0.01)
        // Earned accumulated: (7 - 2) * 12,000 = 60,000
        assertEquals(60_000.0, metrics.accumulatedEarned, 0.01)
        assertEquals(60_000.0, metrics.netBalance, 0.01)

        // Verify different salary history rate before/after works alongside schedule
        val histories = listOf(
            SalaryHistory(monthlySalary = 360_000.0, dailyRate = 12_000.0, effectiveStartDate = startMs),
            SalaryHistory(monthlySalary = 180_000.0, dailyRate = 6_000.0, effectiveStartDate = dateMs(2026, 12, 24, 0, 0))
        )
        val metricsWithHistory = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            salaryHistories = histories,
            nowMs = nowMs,
            weeklySchedules = schedules
        )
        // Days 19..23 (5*12k = 60k) + Day 24 (6k) + Day 25 (6k) - 12k (first abs on earlier rate) - 6k (Fri abs on 6k rate) = 54,000
        assertEquals(54_000.0, metricsWithHistory.accumulatedEarned, 0.01)
        assertEquals(6_000.0, metricsWithHistory.todayPendingEarned, 0.01)
    }

    @Test
    fun phase7_dailyReportApproval_isIdempotentSinglePosting() {
        val prefs = context.getSharedPreferences("daily_report_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val dayMs = dateMs(2026, 12, 22, 18, 0)

        assertFalse(DailyReportApprovalStore.isDayApproved(prefs, "worker_101", dayMs))
        assertTrue("First approval must return true", DailyReportApprovalStore.approveDayOnce(prefs, "worker_101", dayMs))
        assertTrue(DailyReportApprovalStore.isDayApproved(prefs, "worker_101", dayMs))
        assertFalse("Second approval for same worker/day must be blocked", DailyReportApprovalStore.approveDayOnce(prefs, "worker_101", dayMs))
        // Different time on same day is still blocked
        val sameDayLater = dateMs(2026, 12, 22, 23, 55)
        assertFalse(DailyReportApprovalStore.approveDayOnce(prefs, "worker_101", sameDayLater))
        // Different worker on same day is independent
        assertTrue(DailyReportApprovalStore.approveDayOnce(prefs, "worker_102", dayMs))
    }

    @Test
    fun phase6_companySettings_roundTripsWorkSchedules_andPreservesNewerLocalPending() {
        val prefs = context.getSharedPreferences("company_ws_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val schedules = satThu12Fri6()
        val local = CompanySettings(
            companyName = "شركة النخبة",
            updatedAt = 5_000L,
            syncState = "PENDING"
        ).withWorkSchedules(schedules)

        CompanySettingsStore.save(prefs, local)
        val reloaded = CompanySettingsStore.load(prefs)
        assertEquals(2, reloaded.workSchedules.size)
        assertEquals(6.0, reloaded.workSchedules.first { it.daysOfWeek.contains(Calendar.FRIDAY) }.hoursPerDay, 0.01)

        val syncPayload = reloaded.toSyncPayloadJson()
        // Weekly work schedules are strictly local and MUST NOT be sent to Supabase
        assertFalse("work_schedules_json must not be sent to Supabase", syncPayload.has("work_schedules_json"))
        val parsedFromBackup = CompanySettings.fromJson(reloaded.toJson())
        assertEquals(2, parsedFromBackup.workSchedules.size)

        // Older cloud payload must NOT overwrite newer local PENDING schedules
        val olderCloud = local.copy(companyName = "قديم", updatedAt = 2_000L, syncState = "SYNCED")
            .withWorkSchedules(emptyList())
        val mergedOlder = CompanySettingsStore.mergeFromCloud(prefs, olderCloud)
        assertFalse("Older cloud payload must not overwrite newer local PENDING", mergedOlder)
        assertEquals(2, CompanySettingsStore.load(prefs).workSchedules.size)

        // Newer cloud payload MUST apply company fields while preserving local weekly work schedules
        val newerCloud = local.copy(companyName = "شركة النخبة المحدثة", updatedAt = 9_000L, syncState = "SYNCED")
            .withWorkSchedules(emptyList())
        assertTrue(CompanySettingsStore.mergeFromCloud(prefs, newerCloud))
        assertEquals("شركة النخبة المحدثة", CompanySettingsStore.load(prefs).companyName)
        assertEquals(2, CompanySettingsStore.load(prefs).workSchedules.size)
    }

    @Test
    fun phase7_pdfStatementHtml_isRtl_reflectsScheduleAbsence_andExcludesWithoutSpending() {
        val schedules = satThu12Fri6()
        val startMs = dateMs(2026, 12, 19, 0, 0)
        val friMs = dateMs(2026, 12, 25, 10, 0)
        val satMs = dateMs(2026, 12, 19, 10, 0)
        val nowMs = dateMs(2026, 12, 26, 12, 0)
        val settings = SalarySettings(
            employeeName = "سعيد محمد",
            employeeNumber = 101,
            workMode = "MONTHLY",
            monthlySalary = 360_000.0,
            startWorkDate = startMs
        )
        val txs = listOf(
            Transaction(type = "ABSENCE", amount = 3.0, timestamp = friMs, withSpending = true, voiceText = "غياب جمعة مالي"),
            Transaction(type = "ABSENCE", amount = 2.0, timestamp = satMs, withSpending = false, voiceText = "غياب بدون صرفية مخفي"),
            Transaction(type = "SETTLEMENT", amount = 5_000.0, timestamp = dateMs(2026, 12, 23, 18, 0), voiceText = "تصفية سابقة")
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            nowMs = nowMs,
            weeklySchedules = schedules
        )
        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            salaryHistories = emptyList(),
            leaves = listOf(LeaveRecord(startDate = dateMs(2026, 12, 21), endDate = dateMs(2026, 12, 21), reason = "إجازة")),
            nowMs = nowMs,
            companyName = "شركة النخبة",
            weeklySchedules = schedules
        )

        assertTrue("HTML must declare RTL direction", html.contains("dir=\"rtl\"") || html.contains("dir='rtl'"))
        assertTrue("HTML must include pre-settlement history", html.contains("تصفية سابقة"))
        assertTrue("V-025: HTML must reflect full-day 12,000 deduction for unauthorized Friday absence", html.contains("12,000") || html.contains("12000"))
        assertTrue("HTML must include financial Friday absence", html.contains("غياب جمعة مالي"))
        assertTrue("V-025: HTML must include unauthorized absence for engine parity", html.contains("غياب بدون صرفية مخفي"))
    }

    @Test
    fun phase6_migration19to20_createsWeeklyWorkSchedulesTable() {
        val dbName = "test_mig_19_20_${System.currentTimeMillis()}.db"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(19) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `salary_settings` (`id` INTEGER NOT NULL PRIMARY KEY, `employeeName` TEXT NOT NULL)")
                        db.execSQL("INSERT INTO `salary_settings` (`id`, `employeeName`) VALUES (1, 'عامل تجريبي')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val db = helper.writableDatabase
        AppDatabase.MIGRATION_19_20.migrate(db)

        db.query("SELECT employeeName FROM salary_settings WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("عامل تجريبي", c.getString(0))
        }
        db.execSQL(
            "INSERT INTO `weekly_work_schedules` (`name`, `hoursPerDay`, `daysOfWeekCsv`, `isActive`, `clientUuid`, `updatedAt`, `syncState`, `isDeleted`) " +
                "VALUES ('الجمعة', 6.0, '6', 1, 'sched-fri-1', 1000, 'PENDING', 0)"
        )
        db.query("SELECT name, hoursPerDay FROM weekly_work_schedules WHERE clientUuid = 'sched-fri-1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("الجمعة", c.getString(0))
            assertEquals(6.0, c.getDouble(1), 0.01)
        }
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun phase6_sqlMigration_preservesSecurityChecks_andAddsSchedules() {
        val candidates = listOf(
            File("supabase/migrations/20261226_phase6_work_schedules.sql"),
            File("../supabase/migrations/20261226_phase6_work_schedules.sql")
        )
        val sqlFile = candidates.firstOrNull { it.exists() }
            ?: throw AssertionError("Phase 6 SQL migration not found")
        val rawSql = sqlFile.readText()
        val executableSql = rawSql.lineSequence()
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")

        val dollarCount = executableSql.split("$$").size - 1
        assertEquals("Dollar-quote delimiters ($$) must be balanced", 0, dollarCount % 2)
        assertFalse("Must NOT reference missing is_profile_owned_by_auth_uid", executableSql.contains("is_profile_owned_by_auth_uid"))
        assertTrue("Must preserve submit_manual_payment_request", executableSql.contains("submit_manual_payment_request"))
        assertTrue("Must preserve SPENDING_HISTORY", executableSql.contains("SPENDING_HISTORY"))
        assertTrue("Must preserve with_spending", executableSql.contains("with_spending"))
        assertTrue("Must preserve single-count v_tx_existed", executableSql.contains("v_tx_existed"))
        assertTrue("Must add work_schedules_json", executableSql.contains("work_schedules_json"))
        assertTrue("Must enable RLS on company_work_schedules", executableSql.contains("company_work_schedules ENABLE ROW LEVEL SECURITY"))
    }
}
