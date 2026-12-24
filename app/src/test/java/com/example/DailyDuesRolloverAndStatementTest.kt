package com.example

import com.example.data.DailyReportApproval
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import com.example.viewmodel.WorkerBalanceItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DailyDuesRolloverAndStatementTest {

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

    private fun extractFinalTotalRowHtml(html: String): String {
        val marker = """<tr class="final-total-row""""
        val start = html.indexOf(marker)
        assertTrue("Expected final-total-row in HTML", start >= 0)
        val end = html.indexOf("</tr>", start)
        assertTrue("Expected closing </tr> for final-total-row", end > start)
        return html.substring(start, end + "</tr>".length)
    }

    private fun countTdCells(rowHtml: String): Int {
        return Regex("<td\\b").findAll(rowHtml).count()
    }

    @Test
    fun pieceModeOnlyAccruesApprovedDaysAfterFirstApprovalAndKeepsTodayPending() {
        val day1 = timeAt(2026, Calendar.JUNE, 1)
        val day2 = timeAt(2026, Calendar.JUNE, 2)
        val day3 = timeAt(2026, Calendar.JUNE, 3)
        val day4 = timeAt(2026, Calendar.JUNE, 4)
        val settings = SalarySettings(
            id = 1, workMode = "PIECE", monthlySalary = 0.0,
            startWorkDate = day1, dailyApprovalStartDate = day2,
            currency = "ريال", employeeName = "أحمد"
        )
        val txs = listOf(
            Transaction(type = "PIECE_WORK", amount = 1_000.0, pieceQuantity = 1.0, pieceUnitPrice = 1_000.0, timestamp = timeAt(2026, Calendar.JUNE, 1, 10)),
            Transaction(type = "PIECE_WORK", amount = 2_000.0, pieceQuantity = 2.0, pieceUnitPrice = 1_000.0, timestamp = timeAt(2026, Calendar.JUNE, 2, 10)),
            Transaction(type = "PIECE_WORK", amount = 3_000.0, pieceQuantity = 3.0, pieceUnitPrice = 1_000.0, timestamp = timeAt(2026, Calendar.JUNE, 3, 10)),
            Transaction(type = "PIECE_WORK", amount = 4_000.0, pieceQuantity = 4.0, pieceUnitPrice = 1_000.0, timestamp = timeAt(2026, Calendar.JUNE, 4, 10))
        )
        val approvals = listOf(
            DailyReportApproval(
                reportDate = day2, approvedAt = day3,
                reportSnapshotJson = """{"schemaVersion":1}""",
                grossEarned = 2_000.0, deductions = 0.0, netEarned = 2_000.0,
                currency = "ريال", workMode = "PIECE"
            )
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings, txList = txs,
            nowMs = timeAt(2026, Calendar.JUNE, 4, 18),
            dailyReportApprovals = approvals
        )
        assertEquals(3_000.0, metrics.accumulatedEarned, 0.01)
        assertEquals(4_000.0, metrics.todayPendingEarned, 0.01)
    }

    @Test
    fun monthlyModeUsesApprovedSnapshotAndSettlementUsesSameApprovedAccrual() {
        val day1 = timeAt(2026, Calendar.JUNE, 1)
        val day2 = timeAt(2026, Calendar.JUNE, 2)
        val day3 = timeAt(2026, Calendar.JUNE, 3)
        val day4 = timeAt(2026, Calendar.JUNE, 4)
        val settings = SalarySettings(
            id = 1, workMode = "MONTHLY", monthlySalary = 3_000.0,
            startWorkDate = day1, dailyApprovalStartDate = day2,
            currency = "ريال", employeeName = "أحمد"
        )
        val approvals = listOf(
            DailyReportApproval(
                reportDate = day2, approvedAt = day3,
                reportSnapshotJson = """{"schemaVersion":1}""",
                grossEarned = 100.0, deductions = 20.0, netEarned = 80.0,
                currency = "ريال", workMode = "MONTHLY"
            )
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings, txList = emptyList(),
            nowMs = timeAt(2026, Calendar.JUNE, 4, 18),
            dailyReportApprovals = approvals
        )
        assertEquals(180.0, metrics.accumulatedEarned, 0.01)
        assertEquals(100.0, metrics.todayPendingEarned, 0.01)

        val breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings, txList = emptyList(), salaryHistories = emptyList(),
            cutoffDateMs = day3, nowMs = timeAt(2026, Calendar.JUNE, 4, 18),
            dailyReportApprovals = approvals
        )
        assertEquals(180.0, breakdown.netBalance, 0.01)

        val settlement = SalaryCalculationEngine.computeSettlementPlan(
            settings = settings, txList = emptyList(), salaryHistories = emptyList(),
            leaves = emptyList(), cutOffDateMs = day3,
            dailyReportApprovals = approvals
        )
        assertEquals(180.0, settlement.settlementAmount, 0.01)
    }

    @Test
    fun pieceModeWorkedExampleDuringDayAndNextDayRolloverMatchesOptionA() {
        val day1 = timeAt(2026, Calendar.JUNE, 1)
        val day2 = timeAt(2026, Calendar.JUNE, 2)
        val settings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            monthlySalary = 0.0,
            startWorkDate = day1,
            currency = "ريال",
            employeeName = "أحمد",
            isSpendingDeductedFromSalary = true
        )
        val txs = listOf(
            Transaction(
                id = 1,
                clientUuid = "prior-piece",
                type = "PIECE_WORK",
                amount = 20_000.0,
                pieceQuantity = 20.0,
                pieceUnitPrice = 1_000.0,
                pieceName = "قطعة أ",
                timestamp = timeAt(2026, Calendar.JUNE, 1, hour = 10)
            ),
            Transaction(
                id = 2,
                clientUuid = "today-piece",
                type = "PIECE_WORK",
                amount = 5_000.0,
                pieceQuantity = 5.0,
                pieceUnitPrice = 1_000.0,
                pieceName = "قطعة أ",
                timestamp = timeAt(2026, Calendar.JUNE, 2, hour = 11)
            ),
            Transaction(
                id = 3,
                clientUuid = "today-draw",
                type = "DRAW",
                amount = 2_000.0,
                timestamp = timeAt(2026, Calendar.JUNE, 2, hour = 12)
            ),
            Transaction(
                id = 4,
                clientUuid = "today-spending",
                type = "SPENDING",
                amount = 500.0,
                timestamp = timeAt(2026, Calendar.JUNE, 2, hour = 13)
            )
        )

        // During Day 2 (Option A): 20,000 accumulated, 5,000 pending, net = 20,000 - 2,000 - 500 = 17,500
        val duringDay = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            nowMs = timeAt(2026, Calendar.JUNE, 2, hour = 23, minute = 59, second = 50)
        )
        assertEquals(20_000.0, duringDay.accumulatedEarned, 0.01)
        assertEquals(20_000.0, duringDay.earnedSalary, 0.01)
        assertEquals(5_000.0, duringDay.todayPendingEarned, 0.01)
        assertEquals(5.0, duringDay.todayPiecesProduced, 0.01)
        assertEquals(25.0, duringDay.totalPiecesProduced, 0.01)
        assertEquals(17_500.0, duringDay.netBalance, 0.01)

        // After midnight on Day 3: yesterday rolls into accumulated (25,000), today resets to 0, net = 22,500
        val nextDay = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            nowMs = timeAt(2026, Calendar.JUNE, 3, hour = 0, minute = 0, second = 5)
        )
        assertEquals(25_000.0, nextDay.accumulatedEarned, 0.01)
        assertEquals(25_000.0, nextDay.earnedSalary, 0.01)
        assertEquals(0.0, nextDay.todayPendingEarned, 0.01)
        assertEquals(0.0, nextDay.todayPiecesProduced, 0.01)
        assertEquals(25.0, nextDay.totalPiecesProduced, 0.01)
        assertEquals(22_500.0, nextDay.netBalance, 0.01)
    }

    @Test
    fun monthlyModeSeparatesTodayWageAndRollsOverOnceAtMidnight() {
        val day1 = timeAt(2026, Calendar.JULY, 1)
        val settings = SalarySettings(
            id = 1,
            workMode = "MONTHLY",
            monthlySalary = 30_000.0, // 1,000/day
            startWorkDate = day1,
            currency = "ريال",
            employeeName = "سعيد"
        )

        val duringDay3 = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = emptyList(),
            nowMs = timeAt(2026, Calendar.JULY, 3, hour = 18)
        )
        assertEquals(2_000.0, duringDay3.accumulatedEarned, 0.01)
        assertEquals(2_000.0, duringDay3.earnedSalary, 0.01)
        assertEquals(1_000.0, duringDay3.todayPendingEarned, 0.01)
        assertEquals(2_000.0, duringDay3.netBalance, 0.01)

        // Day 3 absence reduces ONLY today's pending wage during Day 3
        val day3Absence = listOf(
            Transaction(
                id = 10,
                clientUuid = "abs-day3",
                type = "ABSENCE",
                amount = 12.0,
                timestamp = timeAt(2026, Calendar.JULY, 3, hour = 10)
            )
        )
        val duringDay3WithAbsence = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = day3Absence,
            nowMs = timeAt(2026, Calendar.JULY, 3, hour = 18)
        )
        assertEquals(2_000.0, duringDay3WithAbsence.accumulatedEarned, 0.01)
        assertEquals(0.0, duringDay3WithAbsence.todayPendingEarned, 0.01)
        assertEquals(1_000.0, duringDay3WithAbsence.todayAbsenceDeduction, 0.01)
        assertEquals(2_000.0, duringDay3WithAbsence.netBalance, 0.01)

        // Day 4 without absence: Days 1..3 accumulated (3,000), Day 4 pending (1,000)
        val day4Clean = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = emptyList(),
            nowMs = timeAt(2026, Calendar.JULY, 4, hour = 0, minute = 5)
        )
        assertEquals(3_000.0, day4Clean.accumulatedEarned, 0.01)
        assertEquals(1_000.0, day4Clean.todayPendingEarned, 0.01)
        assertEquals(3_000.0, day4Clean.netBalance, 0.01)

        // Day 4 with Day 3 absence: Day 3 rolled over cleanly with its absence deduction (2,000)
        val day4WithAbsence = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = day3Absence,
            nowMs = timeAt(2026, Calendar.JULY, 4, hour = 0, minute = 5)
        )
        assertEquals(2_000.0, day4WithAbsence.accumulatedEarned, 0.01)
        assertEquals(1_000.0, day4WithAbsence.todayPendingEarned, 0.01)
        assertEquals(0.0, day4WithAbsence.todayAbsenceDeduction, 0.01)
        assertEquals(2_000.0, day4WithAbsence.netBalance, 0.01)
    }

    @Test
    fun repeatedRecalculationsAfterMidnightNeverDuplicateRollover() {
        val settings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            startWorkDate = timeAt(2026, Calendar.JUNE, 1),
            currency = "ريال"
        )
        val txs = listOf(
            Transaction(id = 1, clientUuid = "p1", type = "PIECE_WORK", amount = 20_000.0, pieceQuantity = 20.0, timestamp = timeAt(2026, Calendar.JUNE, 1, hour = 9)),
            Transaction(id = 2, clientUuid = "p2", type = "PIECE_WORK", amount = 5_000.0, pieceQuantity = 5.0, timestamp = timeAt(2026, Calendar.JUNE, 2, hour = 14)),
            Transaction(id = 3, clientUuid = "d1", type = "DRAW", amount = 2_000.0, timestamp = timeAt(2026, Calendar.JUNE, 2, hour = 15)),
            Transaction(id = 4, clientUuid = "s1", type = "SPENDING", amount = 500.0, timestamp = timeAt(2026, Calendar.JUNE, 2, hour = 16))
        )

        val checkTimes = listOf(
            timeAt(2026, Calendar.JUNE, 3, hour = 0, minute = 0, second = 1),
            timeAt(2026, Calendar.JUNE, 3, hour = 8, minute = 30),
            timeAt(2026, Calendar.JUNE, 3, hour = 23, minute = 59)
        )
        checkTimes.forEach { now ->
            val m = SalaryCalculationEngine.calculateSalaryMetrics(settings, txs, nowMs = now)
            assertEquals(25_000.0, m.accumulatedEarned, 0.01)
            assertEquals(0.0, m.todayPendingEarned, 0.01)
            assertEquals(22_500.0, m.netBalance, 0.01)

            val b = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
                settings = settings,
                txList = txs,
                salaryHistories = emptyList(),
                cutoffDateMs = now,
                nowMs = now
            )
            assertEquals(25_000.0, b.accumulatedEarned, 0.01)
            assertEquals(0.0, b.todayPendingEarned, 0.01)
            assertEquals(22_500.0, b.netBalance, 0.01)
        }
    }

    @Test
    fun appClosedBeforeMidnightAndReopenedDaysLaterRollsOverAllElapsedDaysOffline() {
        val pieceSettings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            startWorkDate = timeAt(2026, Calendar.AUGUST, 1),
            currency = "ريال"
        )
        val pieceTxs = listOf(
            Transaction(id = 1, clientUuid = "pc1", type = "PIECE_WORK", amount = 10_000.0, pieceQuantity = 10.0, timestamp = timeAt(2026, Calendar.AUGUST, 1, hour = 10)),
            Transaction(id = 2, clientUuid = "pc2", type = "PIECE_WORK", amount = 5_000.0, pieceQuantity = 5.0, timestamp = timeAt(2026, Calendar.AUGUST, 2, hour = 15))
        )
        val reopenedPiece = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = pieceSettings,
            txList = pieceTxs,
            nowMs = timeAt(2026, Calendar.AUGUST, 7, hour = 9)
        )
        assertEquals(15_000.0, reopenedPiece.accumulatedEarned, 0.01)
        assertEquals(0.0, reopenedPiece.todayPendingEarned, 0.01)
        assertEquals(15_000.0, reopenedPiece.netBalance, 0.01)

        val monthlySettings = SalarySettings(
            id = 2,
            workMode = "MONTHLY",
            monthlySalary = 30_000.0, // 1,000/day
            startWorkDate = timeAt(2026, Calendar.AUGUST, 1),
            currency = "ريال"
        )
        val reopenedMonthly = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = monthlySettings,
            txList = emptyList(),
            nowMs = timeAt(2026, Calendar.AUGUST, 6, hour = 10)
        )
        assertEquals(5_000.0, reopenedMonthly.accumulatedEarned, 0.01)
        assertEquals(1_000.0, reopenedMonthly.todayPendingEarned, 0.01)
        assertEquals(5_000.0, reopenedMonthly.netBalance, 0.01)
    }

    @Test
    fun drawsSpendingsAbsencesAndDepositsDuringTodayDoNotRollOverTodayPendingDues() {
        val settings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            startWorkDate = timeAt(2026, Calendar.SEPTEMBER, 1),
            currency = "ريال",
            isSpendingDeductedFromSalary = true
        )
        val txs = listOf(
            Transaction(id = 1, clientUuid = "p-prior", type = "PIECE_WORK", amount = 20_000.0, pieceQuantity = 20.0, timestamp = timeAt(2026, Calendar.SEPTEMBER, 1, hour = 10)),
            Transaction(id = 2, clientUuid = "p-today", type = "PIECE_WORK", amount = 5_000.0, pieceQuantity = 5.0, timestamp = timeAt(2026, Calendar.SEPTEMBER, 2, hour = 8)),
            Transaction(id = 3, clientUuid = "dr-today", type = "DRAW", amount = 2_000.0, timestamp = timeAt(2026, Calendar.SEPTEMBER, 2, hour = 9)),
            Transaction(id = 4, clientUuid = "sp-today", type = "SPENDING", amount = 500.0, timestamp = timeAt(2026, Calendar.SEPTEMBER, 2, hour = 10)),
            Transaction(id = 5, clientUuid = "dep-today", type = "DEPOSIT", amount = 1_000.0, timestamp = timeAt(2026, Calendar.SEPTEMBER, 2, hour = 11)),
            Transaction(id = 6, clientUuid = "abs-today", type = "ABSENCE", amount = 12.0, timestamp = timeAt(2026, Calendar.SEPTEMBER, 2, hour = 12))
        )

        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            nowMs = timeAt(2026, Calendar.SEPTEMBER, 2, hour = 20)
        )
        assertEquals(20_000.0, metrics.accumulatedEarned, 0.01)
        assertEquals(5_000.0, metrics.todayPendingEarned, 0.01)
        // 20,000 + 1,000 deposit - 2,000 draw - 500 spending = 18,500
        assertEquals(18_500.0, metrics.netBalance, 0.01)
    }

    @Test
    fun pdfStatementMatchesEngineBeforeAndAfterMidnightAndPreservesFinalTotalRow() {
        val settings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            monthlySalary = 0.0,
            startWorkDate = timeAt(2026, Calendar.JUNE, 1),
            currency = "ريال",
            employeeName = "أحمد",
            isSpendingDeductedFromSalary = true
        )
        val txs = listOf(
            Transaction(id = 1, clientUuid = "prior-piece", type = "PIECE_WORK", amount = 20_000.0, pieceQuantity = 20.0, pieceUnitPrice = 1_000.0, pieceName = "قطعة أ", timestamp = timeAt(2026, Calendar.JUNE, 1, hour = 10)),
            Transaction(id = 2, clientUuid = "today-piece", type = "PIECE_WORK", amount = 5_000.0, pieceQuantity = 5.0, pieceUnitPrice = 1_000.0, pieceName = "قطعة أ", timestamp = timeAt(2026, Calendar.JUNE, 2, hour = 11)),
            Transaction(id = 3, clientUuid = "today-draw", type = "DRAW", amount = 2_000.0, timestamp = timeAt(2026, Calendar.JUNE, 2, hour = 12)),
            Transaction(id = 4, clientUuid = "today-spending", type = "SPENDING", amount = 500.0, timestamp = timeAt(2026, Calendar.JUNE, 2, hour = 13))
        )

        val duringNow = timeAt(2026, Calendar.JUNE, 2, hour = 22)
        val duringMetrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, txs, nowMs = duringNow)
        val duringHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = duringMetrics,
            nowMs = duringNow
        )
        assertTrue(duringHtml.contains("20,000"))
        assertTrue(duringHtml.contains("5,000"))
        assertTrue(duringHtml.contains("مستحقات اليوم المعلّقة"))
        val duringTotalRow = extractFinalTotalRowHtml(duringHtml)
        assertEquals(2, countTdCells(duringTotalRow))
        assertTrue(duringTotalRow.contains("الإجمالي لكم"))
        assertTrue(duringTotalRow.contains("17,500"))

        val nextDayNow = timeAt(2026, Calendar.JUNE, 3, hour = 1)
        val nextDayMetrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, txs, nowMs = nextDayNow)
        val nextDayHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = nextDayMetrics,
            nowMs = nextDayNow
        )
        assertTrue(nextDayHtml.contains("25,000"))
        val nextTotalRow = extractFinalTotalRowHtml(nextDayHtml)
        assertEquals(2, countTdCells(nextTotalRow))
        assertTrue(nextTotalRow.contains("الإجمالي لكم"))
        assertTrue(nextTotalRow.contains("22,500"))

        // All-workers summary HTML shows pending sub-label only when todayPendingEarned > 0
        val pendingWorkerHtml = PdfPrintHelper.buildWorkerBalancesHtml(
            workerBalances = listOf(
                WorkerBalanceItem(
                    workerName = "أحمد",
                    currency = "ريال",
                    monthlySalary = 0.0,
                    startWorkDate = timeAt(2026, Calendar.JUNE, 1),
                    netBalance = 17_500.0,
                    statusText = "له",
                    workMode = "PIECE",
                    totalEarned = 20_000.0,
                    totalDeductions = 2_500.0,
                    totalPieces = 25.0,
                    accumulatedEarned = 20_000.0,
                    todayPendingEarned = 5_000.0
                )
            ),
            nowMs = duringNow
        )
        assertTrue(pendingWorkerHtml.contains("معلّق اليوم: +5,000"))

        val rolledWorkerHtml = PdfPrintHelper.buildWorkerBalancesHtml(
            workerBalances = listOf(
                WorkerBalanceItem(
                    workerName = "أحمد",
                    currency = "ريال",
                    monthlySalary = 0.0,
                    startWorkDate = timeAt(2026, Calendar.JUNE, 1),
                    netBalance = 22_500.0,
                    statusText = "له",
                    workMode = "PIECE",
                    totalEarned = 25_000.0,
                    totalDeductions = 2_500.0,
                    totalPieces = 25.0,
                    accumulatedEarned = 25_000.0,
                    todayPendingEarned = 0.0
                )
            ),
            nowMs = nextDayNow
        )
        assertFalse(rolledWorkerHtml.contains("معلّق اليوم:"))
    }

    @Test
    fun workerBalanceBreakdownAtCutoffMatchesLiveMetricsInPieceAndMonthlyModes() {
        val pieceSettings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            startWorkDate = timeAt(2026, Calendar.OCTOBER, 1),
            currency = "ريال"
        )
        val pieceTxs = listOf(
            Transaction(id = 1, clientUuid = "pp1", type = "PIECE_WORK", amount = 8_000.0, pieceQuantity = 8.0, timestamp = timeAt(2026, Calendar.OCTOBER, 1, hour = 10)),
            Transaction(id = 2, clientUuid = "pp2", type = "PIECE_WORK", amount = 3_000.0, pieceQuantity = 3.0, timestamp = timeAt(2026, Calendar.OCTOBER, 2, hour = 10)),
            Transaction(id = 3, clientUuid = "pd1", type = "DRAW", amount = 1_500.0, timestamp = timeAt(2026, Calendar.OCTOBER, 2, hour = 12))
        )
        val day2Now = timeAt(2026, Calendar.OCTOBER, 2, hour = 16)
        val pMetricsDay2 = SalaryCalculationEngine.calculateSalaryMetrics(pieceSettings, pieceTxs, nowMs = day2Now)
        val pBreakdownDay2 = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = pieceSettings,
            txList = pieceTxs,
            salaryHistories = emptyList(),
            cutoffDateMs = day2Now,
            nowMs = day2Now
        )
        assertEquals(pMetricsDay2.accumulatedEarned, pBreakdownDay2.accumulatedEarned, 0.01)
        assertEquals(pMetricsDay2.todayPendingEarned, pBreakdownDay2.todayPendingEarned, 0.01)
        assertEquals(pMetricsDay2.netBalance, pBreakdownDay2.netBalance, 0.01)

        val monthlySettings = SalarySettings(
            id = 2,
            workMode = "MONTHLY",
            monthlySalary = 60_000.0, // 2,000/day
            startWorkDate = timeAt(2026, Calendar.OCTOBER, 1),
            currency = "ريال"
        )
        val mMetricsDay2 = SalaryCalculationEngine.calculateSalaryMetrics(monthlySettings, emptyList(), nowMs = day2Now)
        val mBreakdownDay2 = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = monthlySettings,
            txList = emptyList(),
            salaryHistories = emptyList(),
            cutoffDateMs = day2Now,
            nowMs = day2Now
        )
        assertEquals(2_000.0, mBreakdownDay2.accumulatedEarned, 0.01)
        assertEquals(2_000.0, mBreakdownDay2.todayPendingEarned, 0.01)
        assertEquals(mMetricsDay2.accumulatedEarned, mBreakdownDay2.accumulatedEarned, 0.01)
        assertEquals(mMetricsDay2.todayPendingEarned, mBreakdownDay2.todayPendingEarned, 0.01)
        assertEquals(mMetricsDay2.netBalance, mBreakdownDay2.netBalance, 0.01)
    }

    @Test
    fun pdfStatementDetailedAndSummaryOnlyModesKeepTodayPendingOutOfNetBalance() {
        val settings = SalarySettings(
            id = 1,
            workMode = "MONTHLY",
            monthlySalary = 30_000.0, // 1,000/day
            startWorkDate = timeAt(2026, Calendar.JULY, 1),
            currency = "ريال",
            employeeName = "سعيد"
        )
        val day3Now = timeAt(2026, Calendar.JULY, 3, hour = 14)
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, emptyList(), nowMs = day3Now)

        listOf("AFTER_EACH_TX", "SUMMARY_ONLY").forEach { mode ->
            val html = PdfPrintHelper.buildSalaryReportHtml(
                settings = settings,
                transactions = emptyList(),
                metrics = metrics,
                balanceDisplayMode = mode,
                nowMs = day3Now
            )
            assertTrue("Expected pending badge in $mode", html.contains("مستحقات اليوم المعلّقة"))
            assertTrue("Expected pending amount 1,000 in $mode", html.contains("1,000"))
            val totalRow = extractFinalTotalRowHtml(html)
            assertEquals("Expected 2 cells in final-total-row for $mode", 2, countTdCells(totalRow))
            assertTrue("Expected 2,000 in final-total-row for $mode", totalRow.contains("2,000"))
        }
    }
}
