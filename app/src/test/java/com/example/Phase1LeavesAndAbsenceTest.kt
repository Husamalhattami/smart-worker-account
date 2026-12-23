package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.data.AppDatabase
import com.example.data.LeaveRecord
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.LeaveUtils
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase1LeavesAndAbsenceTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        AppDatabase.closeDatabase()
    }

    private fun timeAt(
        year: Int,
        monthZeroBased: Int,
        day: Int,
        hour: Int = 0,
        minute: Int = 0,
        second: Int = 0
    ): Long {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, second)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun monthlySettings(
        startDay: Long,
        monthlySalary: Double = 36_000.0 // 1,200/day, 100/hour (12h shift)
    ): SalarySettings {
        return SalarySettings(
            id = 1,
            workMode = "MONTHLY",
            monthlySalary = monthlySalary,
            startWorkDate = startDay,
            currency = "ريال",
            employeeName = "خالد",
            isSpendingDeductedFromSalary = true
        )
    }

    @Test
    fun migration16To17_preservesExistingRowsWithDefaultWithSpendingTrueAndStoresFalse() = runTest {
        val dbName = "test_v16_to_v17_phase1_db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `salary_settings` (`id` INTEGER NOT NULL, `monthlySalary` REAL NOT NULL, `startWorkDate` INTEGER NOT NULL, `stopWorkDate` INTEGER, `currency` TEXT NOT NULL, `standardSpendingAmount` REAL NOT NULL, `priorAbsenceCount` INTEGER NOT NULL, `priorSpendingsAmount` REAL NOT NULL, `priorDrawsAmount` REAL NOT NULL, `dailyReminderEnabled` INTEGER NOT NULL, `dailyReminderHour` INTEGER NOT NULL, `dailyReminderMinute` INTEGER NOT NULL, `employeeName` TEXT NOT NULL, `voiceEnabled` INTEGER NOT NULL, `openingBalance` REAL NOT NULL, `securityEnabled` INTEGER NOT NULL, `securityPin` TEXT NOT NULL, `biometricEnabled` INTEGER NOT NULL, `autoAddDailySpending` INTEGER NOT NULL, `isSpendingDeductedFromSalary` INTEGER NOT NULL, `isWorkPaused` INTEGER NOT NULL, `themeMode` TEXT NOT NULL, `appLanguage` TEXT NOT NULL, `workMode` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, PRIMARY KEY(`id`))"
        )
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `amount` REAL NOT NULL, `timestamp` INTEGER NOT NULL, `voiceNotePath` TEXT, `voiceText` TEXT, `pieceName` TEXT, `pieceQuantity` REAL NOT NULL, `pieceUnitPrice` REAL NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
        )
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_clientUuid` ON `transactions` (`clientUuid`)")
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `currencies` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `symbol` TEXT NOT NULL, `flag` TEXT NOT NULL, `isCustom` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `salary_histories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `monthlySalary` REAL NOT NULL, `dailyRate` REAL NOT NULL, `effectiveStartDate` INTEGER NOT NULL, `note` TEXT NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
        )
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_salary_histories_clientUuid` ON `salary_histories` (`clientUuid`)")
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `leave_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startDate` INTEGER NOT NULL, `endDate` INTEGER, `reason` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
        )
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_leave_records_clientUuid` ON `leave_records` (`clientUuid`)")
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `piece_types` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `unitPrice` REAL NOT NULL, `createdAt` INTEGER NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
        )
        sqlite.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_piece_types_clientUuid` ON `piece_types` (`clientUuid`)")

        sqlite.execSQL(
            "INSERT INTO salary_settings VALUES (1, 36000.0, 1700000000000, NULL, 'ريال', 500.0, 0, 0.0, 0.0, 1, 5, 0, 'خالد', 1, 1200.0, 0, '', 0, 0, 1, 0, 'LIGHT', 'ar', 'MONTHLY', 1700000000000, 'SYNCED')"
        )
        sqlite.execSQL(
            "INSERT INTO transactions (type, amount, timestamp, voiceNotePath, voiceText, pieceName, pieceQuantity, pieceUnitPrice, clientUuid, updatedAt, syncState, isDeleted) VALUES ('ABSENCE', 12.0, 1700001000000, NULL, 'غياب قديم', NULL, 0.0, 0.0, 'uuid-old-absence', 1700001000000, 'SYNCED', 0)"
        )
        sqlite.version = 16
        sqlite.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        val oldTxs = upgraded.transactionDao().getAllTransactionsDirect()
        assertEquals(1, oldTxs.size)
        assertEquals("uuid-old-absence", oldTxs.first().clientUuid)
        assertTrue("Legacy row must default to withSpending = true", oldTxs.first().withSpending)

        // Insert new absence with withSpending = false
        upgraded.transactionDao().insertTransaction(
            Transaction(
                type = "ABSENCE",
                amount = 4.0,
                timestamp = 1700002000000,
                voiceText = "غياب بدون صرفية",
                clientUuid = "uuid-new-no-spending",
                withSpending = false
            )
        )

        val allTxs = upgraded.transactionDao().getAllTransactionsDirect()
        assertEquals(2, allTxs.size)
        val newTx = allTxs.first { it.clientUuid == "uuid-new-no-spending" }
        assertFalse(newTx.withSpending)
        assertEquals(4.0, newTx.amount, 0.001)

        upgraded.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun leaveManualEndDateSkipsAccrualAndPreventsDuplicateAbsenceDeduction() {
        val day1 = timeAt(2026, Calendar.NOVEMBER, 1)
        val day2 = timeAt(2026, Calendar.NOVEMBER, 2)
        val day3 = timeAt(2026, Calendar.NOVEMBER, 3)
        val day4 = timeAt(2026, Calendar.NOVEMBER, 4)
        val day5 = timeAt(2026, Calendar.NOVEMBER, 5)
        val settings = monthlySettings(startDay = day1, monthlySalary = 36_000.0) // 1,200/day

        val ongoingLeave = LeaveRecord(
            id = 1,
            startDate = day2,
            endDate = null,
            reason = "إجازة مفتوحة"
        )
        assertTrue(LeaveUtils.isDayInLeave(day2, listOf(ongoingLeave)))
        assertTrue(LeaveUtils.isDayInLeave(day4, listOf(ongoingLeave)))

        // User manually picks end date = day3
        val endedLeave = ongoingLeave.copy(endDate = day3)
        assertEquals(2, LeaveUtils.calculateLeaveDays(endedLeave))
        assertFalse(LeaveUtils.isDayInLeave(day1, listOf(endedLeave)))
        assertTrue(LeaveUtils.isDayInLeave(day2, listOf(endedLeave)))
        assertTrue(LeaveUtils.isDayInLeave(day3, listOf(endedLeave)))
        assertFalse(LeaveUtils.isDayInLeave(day4, listOf(endedLeave)))

        // Absence recorded on leave day (day2) + absence on work day (day4, 6 hours = 600)
        val txs = listOf(
            Transaction(id = 1, clientUuid = "abs-in-leave", type = "ABSENCE", amount = 12.0, timestamp = timeAt(2026, Calendar.NOVEMBER, 2, hour = 10), withSpending = true),
            Transaction(id = 2, clientUuid = "abs-day4-6h", type = "ABSENCE", amount = 6.0, timestamp = timeAt(2026, Calendar.NOVEMBER, 4, hour = 10), withSpending = true)
        )

        // Check as of Day 5: prior days = 1,2,3,4. Leaves = 2,3 (0 earned, no double deduction).
        // Worked days before Day 5 = Day 1 (1,200) + Day 4 (1,200 - 600 = 600) => accumulated = 1,800.
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            leaves = listOf(endedLeave),
            nowMs = timeAt(2026, Calendar.NOVEMBER, 5, hour = 12)
        )
        assertEquals(1_800.0, metrics.accumulatedEarned, 0.01)
        assertEquals(1_200.0, metrics.todayPendingEarned, 0.01)
        assertEquals(1_800.0, metrics.netBalance, 0.01)
        assertEquals(0.5, metrics.absenceCount, 0.001) // only day4 6h counted, NOT day2
        assertEquals(2.5, metrics.workedDays, 0.001) // 5 elapsed - 2 leave - 0.5 absence

        // Updating end date again manually to day4 shrinks accumulated to only Day 1 (1,200) and ignores day4 absence too
        val extendedLeave = endedLeave.copy(endDate = day4)
        assertEquals(3, LeaveUtils.calculateLeaveDays(extendedLeave))
        val metricsExtended = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            leaves = listOf(extendedLeave),
            nowMs = timeAt(2026, Calendar.NOVEMBER, 5, hour = 12)
        )
        assertEquals(1_200.0, metricsExtended.accumulatedEarned, 0.01)
        assertEquals(0.0, metricsExtended.absenceCount, 0.001)
        assertEquals(2.0, metricsExtended.workedDays, 0.001)
    }

    @Test
    fun absenceWithoutSpendingHasZeroFinancialAndStatementImpactWhileWithSpendingDeductsOnce() {
        val day1 = timeAt(2026, Calendar.NOVEMBER, 1)
        val day2 = timeAt(2026, Calendar.NOVEMBER, 2)
        val day3 = timeAt(2026, Calendar.NOVEMBER, 3)
        val day4 = timeAt(2026, Calendar.NOVEMBER, 4)
        val now = timeAt(2026, Calendar.NOVEMBER, 4, hour = 15)
        val settings = monthlySettings(startDay = day1, monthlySalary = 36_000.0) // 1,200/day, 100/h

        val baselineMetrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, emptyList(), nowMs = now)
        val baselineBreakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = emptyList(),
            salaryHistories = emptyList(),
            cutoffDateMs = now,
            nowMs = now
        )
        val baselineSettlement = SalaryCalculationEngine.computeSettlementPlan(
            settings = settings,
            txList = emptyList(),
            salaryHistories = emptyList(),
            leaves = emptyList(),
            cutOffDateMs = day3
        )

        val noSpendingAbsences = listOf(
            Transaction(
                id = 10,
                clientUuid = "no-sp-full",
                type = "ABSENCE",
                amount = 12.0,
                timestamp = timeAt(2026, Calendar.NOVEMBER, 2, hour = 9),
                voiceText = "غياب يوم كامل بدون صرفية خاص",
                withSpending = false
            ),
            Transaction(
                id = 11,
                clientUuid = "no-sp-hours",
                type = "ABSENCE",
                amount = 3.5,
                timestamp = timeAt(2026, Calendar.NOVEMBER, 3, hour = 11),
                voiceText = "غياب ساعات بدون صرفية",
                withSpending = false
            ),
            Transaction(
                id = 12,
                clientUuid = "no-sp-today",
                type = "ABSENCE",
                amount = 2.0,
                timestamp = timeAt(2026, Calendar.NOVEMBER, 4, hour = 10),
                voiceText = "غياب اليوم بدون صرفية",
                withSpending = false
            )
        )

        val withNoSpendingMetrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, noSpendingAbsences, nowMs = now)
        assertEquals(baselineMetrics.earnedSalary, withNoSpendingMetrics.earnedSalary, 0.001)
        assertEquals(baselineMetrics.accumulatedEarned, withNoSpendingMetrics.accumulatedEarned, 0.001)
        assertEquals(baselineMetrics.todayPendingEarned, withNoSpendingMetrics.todayPendingEarned, 0.001)
        assertEquals(baselineMetrics.netBalance, withNoSpendingMetrics.netBalance, 0.001)
        assertEquals(0.0, withNoSpendingMetrics.absenceCount, 0.001)
        assertEquals(baselineMetrics.workedDays, withNoSpendingMetrics.workedDays, 0.001)
        assertEquals(0.0, withNoSpendingMetrics.todayAbsenceDeduction, 0.001)

        val withNoSpendingBreakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = noSpendingAbsences,
            salaryHistories = emptyList(),
            cutoffDateMs = now,
            nowMs = now
        )
        assertEquals(baselineBreakdown.netBalance, withNoSpendingBreakdown.netBalance, 0.001)
        assertEquals(baselineBreakdown.totalEarned, withNoSpendingBreakdown.totalEarned, 0.001)
        assertEquals(baselineBreakdown.totalDeductions, withNoSpendingBreakdown.totalDeductions, 0.001)

        val withNoSpendingSettlement = SalaryCalculationEngine.computeSettlementPlan(
            settings = settings,
            txList = noSpendingAbsences,
            salaryHistories = emptyList(),
            leaves = emptyList(),
            cutOffDateMs = day3
        )
        assertEquals(baselineSettlement.settlementAmount, withNoSpendingSettlement.settlementAmount, 0.001)

        // Settlement repair should NOT change a valid settlement when only no-spending absences exist
        val existingSettlementTx = Transaction(
            id = 50,
            clientUuid = "settle-1",
            type = "SETTLEMENT",
            amount = baselineSettlement.settlementAmount,
            timestamp = SalaryCalculationEngine.endOfDayMs(day3)
        )
        val repairResult = SalaryCalculationEngine.computeSettlementRepairs(
            settings = settings.copy(openingBalance = baselineSettlement.settlementAmount),
            txList = noSpendingAbsences + existingSettlementTx,
            salaryHistories = emptyList(),
            leaves = emptyList()
        )
        assertFalse("Repair must not alter settlement for no-spending absences", repairResult.changed)

        // PDF statement modes (including ABSENCE filter) must completely omit no-spending absences
        listOf("AFTER_EACH_TX", "SUMMARY_ONLY").forEach { mode ->
            val html = PdfPrintHelper.buildSalaryReportHtml(
                settings = settings,
                transactions = noSpendingAbsences,
                metrics = withNoSpendingMetrics,
                balanceDisplayMode = mode,
                nowMs = now
            )
            assertFalse("No-spending full-day absence leaked into $mode PDF", html.contains("غياب يوم كامل بدون صرفية خاص"))
            assertFalse("No-spending hourly absence leaked into $mode PDF", html.contains("غياب ساعات بدون صرفية"))
            assertFalse("No-spending today absence leaked into $mode PDF", html.contains("غياب اليوم بدون صرفية"))
        }
        val absenceFilterHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = noSpendingAbsences,
            metrics = withNoSpendingMetrics,
            transactionTypeFilter = "ABSENCE",
            nowMs = now
        )
        assertFalse(absenceFilterHtml.contains("غياب يوم كامل بدون صرفية خاص"))
        assertFalse(absenceFilterHtml.contains("غياب ساعات بدون صرفية"))

        // Mixed with-spending (default true) & without-spending on the SAME day deducts ONLY the with-spending one
        val mixedTxs = noSpendingAbsences + listOf(
            Transaction(
                id = 20,
                clientUuid = "sp-day2-3h",
                type = "ABSENCE",
                amount = 3.0, // 3 * 100 = 300 deduction
                timestamp = timeAt(2026, Calendar.NOVEMBER, 2, hour = 14),
                voiceText = "غياب مع صرفية 3 ساعات",
                withSpending = true
            ),
            Transaction(
                id = 21,
                clientUuid = "sp-today-1.5h",
                type = "ABSENCE",
                amount = 1.5, // 1.5 * 100 = 150 pending deduction
                timestamp = timeAt(2026, Calendar.NOVEMBER, 4, hour = 12),
                voiceText = "غياب اليوم مع صرفية",
                withSpending = true
            )
        )
        val mixedMetrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, mixedTxs, nowMs = now)
        // Prior days 1,2,3 = 3,600 - 300 = 3,300
        assertEquals(3_300.0, mixedMetrics.accumulatedEarned, 0.01)
        assertEquals(3_300.0, mixedMetrics.netBalance, 0.01)
        // Today pending = 1,200 - 150 = 1,050
        assertEquals(1_050.0, mixedMetrics.todayPendingEarned, 0.01)
        assertEquals(150.0, mixedMetrics.todayAbsenceDeduction, 0.01)
        assertEquals(4.5 / 12.0, mixedMetrics.absenceCount, 0.0001)

        val mixedBreakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = mixedTxs,
            salaryHistories = emptyList(),
            cutoffDateMs = now,
            nowMs = now
        )
        assertEquals(mixedMetrics.netBalance, mixedBreakdown.netBalance, 0.01)
        assertEquals(mixedMetrics.todayPendingEarned, mixedBreakdown.todayPendingEarned, 0.01)
        assertEquals(300.0, mixedBreakdown.totalDeductions, 0.01)

        val mixedPdf = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = mixedTxs,
            metrics = mixedMetrics,
            nowMs = now
        )
        assertTrue("With-spending absence should appear in PDF", mixedPdf.contains("غياب مع صرفية 3 ساعات"))
        assertFalse("Without-spending absence must stay hidden from PDF", mixedPdf.contains("غياب يوم كامل بدون صرفية خاص"))
    }

    @Test
    fun backupCodecAndMergePreserveWithSpendingAndKeepLegacyCompatibility() = runTest {
        val dbName = "test_backup_merge_phase1_db"
        context.deleteDatabase(dbName)
        val roomDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        val ts = timeAt(2026, Calendar.NOVEMBER, 10, hour = 8)
        val txWithSpending = Transaction(
            clientUuid = "tx-with-sp",
            type = "ABSENCE",
            amount = 12.0,
            timestamp = ts,
            voiceText = "غياب بعذر",
            withSpending = true,
            updatedAt = ts
        )
        val txWithoutSpending = Transaction(
            clientUuid = "tx-no-sp",
            type = "ABSENCE",
            amount = 12.0,
            timestamp = ts,
            voiceText = "غياب بعذر",
            withSpending = false,
            updatedAt = ts
        )

        // Legacy natural key format preserved for withSpending = true, distinct for withSpending = false
        val expectedLegacyKey = "ABSENCE|${ts / 1000L}|12.0||غياب بعذر"
        assertEquals(expectedLegacyKey, CompressedJsonBackupCodec.transactionNaturalKey(txWithSpending))
        assertEquals("$expectedLegacyKey|no_spending", CompressedJsonBackupCodec.transactionNaturalKey(txWithoutSpending))
        assertNotEquals(
            CompressedJsonBackupCodec.transactionNaturalKey(txWithSpending),
            CompressedJsonBackupCodec.transactionNaturalKey(txWithoutSpending)
        )

        val settings = monthlySettings(startDay = timeAt(2026, Calendar.NOVEMBER, 1))
        val payload = GzipJsonBackupPayload(
            createdAtMs = ts,
            activeUser = "خالد",
            registeredUsers = listOf("خالد"),
            workers = listOf(
                GzipJsonWorkerPayload(
                    workerName = "خالد",
                    employeeName = "خالد",
                    settings = settings,
                    transactions = listOf(txWithSpending, txWithoutSpending),
                    salaryHistories = emptyList(),
                    leaves = emptyList(),
                    pieceTypes = emptyList(),
                    currencies = emptyList()
                )
            )
        )

        val encoded = CompressedJsonBackupCodec.encodeToJson(payload)
        val decoded = CompressedJsonBackupCodec.decodeFromJson(encoded)
        val decodedTxs = decoded.workers.single().transactions
        assertEquals(2, decodedTxs.size)
        assertTrue(decodedTxs.first { it.clientUuid == "tx-with-sp" }.withSpending)
        assertFalse(decodedTxs.first { it.clientUuid == "tx-no-sp" }.withSpending)

        // Legacy backup JSON omitting `withSpending` field defaults to true
        val legacyJsonObj = JSONObject(encoded)
        val legacyTxsArr = legacyJsonObj.getJSONArray("workers").getJSONObject(0).getJSONArray("transactions")
        for (i in 0 until legacyTxsArr.length()) {
            legacyTxsArr.getJSONObject(i).remove("withSpending")
        }
        val legacyDecoded = CompressedJsonBackupCodec.decodeFromJson(legacyJsonObj.toString())
        assertTrue(legacyDecoded.workers.single().transactions.all { it.withSpending })

        // Merging both into Room DB preserves both without deduplicating them against each other
        CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
            roomDb = roomDb,
            workerName = "خالد",
            incomingSettings = settings,
            incomingCurrencies = emptyList(),
            incomingTransactions = decodedTxs,
            incomingHistories = emptyList(),
            incomingLeaves = emptyList(),
            incomingPieceTypes = emptyList()
        )
        // Merge a second time to verify idempotency (no duplicates)
        CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
            roomDb = roomDb,
            workerName = "خالد",
            incomingSettings = settings,
            incomingCurrencies = emptyList(),
            incomingTransactions = decodedTxs,
            incomingHistories = emptyList(),
            incomingLeaves = emptyList(),
            incomingPieceTypes = emptyList()
        )

        val stored = roomDb.transactionDao().getAllTransactionsDirect()
        assertEquals(2, stored.size)
        assertTrue(stored.first { it.clientUuid == "tx-with-sp" }.withSpending)
        assertFalse(stored.first { it.clientUuid == "tx-no-sp" }.withSpending)

        roomDb.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun supabasePhase1MigrationAddsWithSpendingDefaultTrueAndUpdatesSyncRpc() {
        val candidates = listOf(
            File("supabase/migrations/20261223_phase1_absence_with_spending.sql"),
            File("../supabase/migrations/20261223_phase1_absence_with_spending.sql")
        )
        val sqlFile = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate 20261223_phase1_absence_with_spending.sql")
        val sql = sqlFile.readText()

        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS with_spending boolean NOT NULL DEFAULT true"))
        assertTrue(sql.contains("CREATE OR REPLACE FUNCTION public.process_sync_batch"))
        assertTrue(sql.contains("COALESCE((v_payload->>'with_spending')::boolean, true)"))
        assertTrue(sql.contains("with_spending = EXCLUDED.with_spending"))
    }

    @Test
    fun unifiedLeaveEndDateFlowPreventsImplicitCurrentTimeAndEnforcesMinDate() {
        fun locate(relPath: String): File {
            return listOf(File(relPath), File("../$relPath")).firstOrNull { it.exists() }
                ?: error("Could not locate $relPath")
        }

        val uiSource = locate("app/src/main/java/com/example/ui/SalaryApp.kt").readText()
        val vmSource = locate("app/src/main/java/com/example/viewmodel/SalaryViewModel.kt").readText()

        // No direct silent endOngoingLeave(..., System.currentTimeMillis()) calls anywhere in UI
        assertFalse(
            "Active leave banner or UI must not pass System.currentTimeMillis() directly to endOngoingLeave",
            uiSource.contains("endOngoingLeave(activeLeave.id, System.currentTimeMillis())")
        )
        assertFalse(
            "ViewModel.endOngoingLeave must require an explicit endDate instead of defaulting to System.currentTimeMillis()",
            vmSource.contains("fun endOngoingLeave(leaveId: Int, endDate: Long = System.currentTimeMillis())")
        )
        assertTrue(vmSource.contains("fun endOngoingLeave(leaveId: Int, endDate: Long)"))
        assertTrue(vmSource.contains("if (endMidnight < startMidnight)"))

        // Both active leave banner and LeaveManagementDialog route through the shared LeaveEndDatePickerDialog
        assertTrue(uiSource.contains("activeLeaveToPickEndDate = activeLeave"))
        assertTrue(uiSource.contains("fun LeaveEndDatePickerDialog("))
        val pickerUsages = Regex("LeaveEndDatePickerDialog\\(").findAll(uiSource).count()
        assertTrue("Expected LeaveEndDatePickerDialog to be called from both banner and dialog", pickerUsages >= 2)
        assertTrue(uiSource.contains("datePicker.minDate = startMinMs"))
        assertTrue(uiSource.contains("if (pickedEndMs < startMinMs)"))
        assertTrue(uiSource.contains("setOnCancelListener"))
        assertTrue(uiSource.contains("setOnDismissListener"))
    }
}
