package com.example

import com.example.data.LeaveRecord
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SalaryCalculationEngineTest {

    private fun dayAt(year: Int, monthZeroBased: Int, day: Int, hour: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun repairSettlementBalancesIfNeededIsIdempotentAcrossRepeatedRuns() {
        val day1 = dayAt(2026, Calendar.JANUARY, 1)
        val day5 = dayAt(2026, Calendar.JANUARY, 5, hour = 23)
        val day8 = dayAt(2026, Calendar.JANUARY, 8)

        // Period 1: 5 days * 1000/day = 5000 earned, opening 2000, draw 1000 => net = 6000
        val settingsAfterSettle = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0,
            startWorkDate = dayAt(2026, Calendar.JANUARY, 6),
            currency = "ريال يمني",
            openingBalance = 9999.0 // Deliberately corrupted opening balance to verify first repair + subsequent idempotency
        )
        val txs = listOf(
            Transaction(id = 1, clientUuid = "op-1", type = "OPENING_BALANCE", amount = 2000.0, timestamp = day1),
            Transaction(id = 2, clientUuid = "dr-1", type = "DRAW", amount = 1000.0, timestamp = dayAt(2026, Calendar.JANUARY, 3)),
            Transaction(id = 3, clientUuid = "st-1", type = "SETTLEMENT", amount = 1234.0, timestamp = day5)
        )

        val repair1 = SalaryCalculationEngine.computeSettlementRepairs(settingsAfterSettle, txs, emptyList(), emptyList())
        assertTrue(repair1.changed)
        assertEquals(6000.0, repair1.updatedSettlements.single().amount, 0.01)
        assertEquals(6000.0, repair1.updatedOpeningBalance!!, 0.01)

        // Apply repair1 and run repair a second and third time -> must yield changed = false & exact 6000.0
        val repairedSettings = settingsAfterSettle.copy(openingBalance = repair1.updatedOpeningBalance!!)
        val repairedTxs = txs.map { tx ->
            if (tx.clientUuid == "st-1") repair1.updatedSettlements.single() else tx
        }

        val repair2 = SalaryCalculationEngine.computeSettlementRepairs(repairedSettings, repairedTxs, emptyList(), emptyList())
        assertFalse(repair2.changed)
        assertTrue(repair2.updatedSettlements.isEmpty())
        assertNull(repair2.updatedOpeningBalance)
    }

    @Test
    fun leaveDaysSkipBothSalaryAccrualAndAbsenceDeductionInLiveAndPdf() {
        val day1 = dayAt(2026, Calendar.MARCH, 1)
        val day2 = dayAt(2026, Calendar.MARCH, 2)
        val day3 = dayAt(2026, Calendar.MARCH, 3)

        val settings = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0, // 1000 / day
            startWorkDate = day1,
            currency = "ريال يمني",
            employeeName = "خالد"
        )
        // Day 2 is a full leave day, yet also has a stray ABSENCE tx recorded on Day 2
        val leaves = listOf(LeaveRecord(id = 1, startDate = day2, endDate = day2, reason = "إجازة"))
        val txs = listOf(
            Transaction(id = 10, clientUuid = "abs-day2", type = "ABSENCE", amount = 12.0, timestamp = dayAt(2026, Calendar.MARCH, 2, hour = 10)),
            // Deleted tx should be ignored everywhere
            Transaction(id = 11, clientUuid = "del-draw", type = "DRAW", amount = 5000.0, timestamp = day1, isDeleted = true),
            // Future tx beyond today should be excluded
            Transaction(id = 12, clientUuid = "future-draw", type = "DRAW", amount = 900.0, timestamp = dayAt(2026, Calendar.MARCH, 10))
        )

        val nowMs = dayAt(2026, Calendar.MARCH, 3, hour = 15)
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            salaryHistories = emptyList(),
            leaves = leaves,
            nowMs = nowMs
        )

        // 3 elapsed days (Mar 1..3), 1 leave day (Mar 2) => 2 worked days, 0 valid absence deduction.
        // Under Option A: Day 1 (1000) is accumulated/net, Day 3 (1000) is pending today.
        assertEquals(3, metrics.elapsedDays)
        assertEquals(2.0, metrics.workedDays, 0.01)
        assertEquals(0.0, metrics.absenceCount, 0.01)
        assertEquals(1000.0, metrics.accumulatedEarned, 0.01)
        assertEquals(1000.0, metrics.earnedSalary, 0.01)
        assertEquals(1000.0, metrics.todayPendingEarned, 0.01)
        assertEquals(1000.0, metrics.netBalance, 0.01)

        // Verify PdfPrintHelper HTML produces matching net balance and excludes future/deleted txs
        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            salaryHistories = emptyList(),
            leaves = leaves,
            nowMs = nowMs
        )
        assertTrue(html.contains("1,000"))
        assertTrue(html.contains("مستحقات اليوم المعلّقة"))
        assertFalse(html.contains("5,000"))
        assertFalse(html.contains("900"))
    }

    @Test
    fun stopWorkDatePreventsAccrualAfterStopInBothLiveAndWorkerBreakdown() {
        val day1 = dayAt(2026, Calendar.APRIL, 1)
        val day4 = dayAt(2026, Calendar.APRIL, 4)
        val day10Now = dayAt(2026, Calendar.APRIL, 10, hour = 12)

        val settings = SalarySettings(
            id = 1,
            monthlySalary = 60_000.0, // 2000/day
            startWorkDate = day1,
            stopWorkDate = day4,
            currency = "ريال يمني"
        )

        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = emptyList(),
            nowMs = day10Now
        )
        val breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = emptyList(),
            salaryHistories = emptyList(),
            leaves = emptyList(),
            cutoffDateMs = day10Now,
            nowMs = day10Now
        )

        assertEquals(4, metrics.elapsedDays)
        assertEquals(8000.0, metrics.earnedSalary, 0.01)
        assertEquals(8000.0, breakdown.netBalance, 0.01)
    }

    @Test
    fun pieceWorkSpendingDrawDepositAreSingleCountedWithoutDuplication() {
        val day1 = dayAt(2026, Calendar.MAY, 1)
        val day2 = dayAt(2026, Calendar.MAY, 2)
        val settings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            monthlySalary = 0.0,
            startWorkDate = day1,
            openingBalance = 500.0,
            isSpendingDeductedFromSalary = true
        )
        val txs = listOf(
            Transaction(id = 1, clientUuid = "p1", type = "PIECE_WORK", amount = 4000.0, pieceQuantity = 4.0, pieceUnitPrice = 1000.0, timestamp = day1),
            Transaction(id = 2, clientUuid = "d1", type = "DEPOSIT", amount = 1000.0, timestamp = day1),
            Transaction(id = 3, clientUuid = "s1", type = "SPENDING", amount = 600.0, timestamp = day2),
            Transaction(id = 4, clientUuid = "w1", type = "DRAW", amount = 900.0, timestamp = day2)
        )

        val nowMs = dayAt(2026, Calendar.MAY, 2, hour = 20)
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, txs, nowMs = nowMs)
        // 500 + 4000 + 1000 - 600 - 900 = 4000
        assertEquals(4000.0, metrics.earnedSalary, 0.01)
        assertEquals(4000.0, metrics.netBalance, 0.01)
        assertEquals(4.0, metrics.totalPiecesProduced, 0.01)
    }

    @Test
    fun pieceWorkAmountRejectsInvalidInputsAndRoundsToTwoDecimals() {
        assertEquals(1234.57, SalaryCalculationEngine.calculatePieceWorkAmount(1.5, 823.045)!!, 0.001)
        assertEquals(4000.0, SalaryCalculationEngine.calculatePieceWorkAmount(4.0, 1000.0)!!, 0.001)
        assertNull(SalaryCalculationEngine.calculatePieceWorkAmount(0.0, 100.0))
        assertNull(SalaryCalculationEngine.calculatePieceWorkAmount(-1.0, 100.0))
        assertNull(SalaryCalculationEngine.calculatePieceWorkAmount(Double.NaN, 100.0))
        assertNull(SalaryCalculationEngine.calculatePieceWorkAmount(Double.POSITIVE_INFINITY, 100.0))
        assertNull(SalaryCalculationEngine.calculatePieceWorkAmount(1.0, Double.NaN))
        assertNull(SalaryCalculationEngine.calculatePieceWorkAmount(1.0, Double.POSITIVE_INFINITY))
        assertNull(SalaryCalculationEngine.calculatePieceWorkAmount(1.0e308, 1.0e308))
        assertNull(SalaryCalculationEngine.calculatePieceWorkAmount(0.0001, 0.0001))
    }

    @Test
    fun pieceInputFormattingPreservesFractionalPrecisionForUnchangedEdits() {
        assertEquals("1.25", SalaryCalculationEngine.formatPieceValue(1.25))
        assertEquals("12.345", SalaryCalculationEngine.formatPieceValue(12.345))
        assertEquals("1000", SalaryCalculationEngine.formatPieceValue(1000.0))
        assertEquals("", SalaryCalculationEngine.formatPieceValue(Double.NaN))
    }

    @Test
    fun structuredPieceWorkAlwaysCalculatesFromQuantityAndPriceSnapshot() {
        val day1 = dayAt(2026, Calendar.NOVEMBER, 1)
        val day2 = dayAt(2026, Calendar.NOVEMBER, 2)
        val settings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            monthlySalary = 0.0,
            startWorkDate = day1,
            currency = "ريال"
        )
        val tx = Transaction(
            id = 1,
            clientUuid = "stale-piece-amount",
            type = "PIECE_WORK",
            amount = 1.0,
            pieceQuantity = 2.0,
            pieceUnitPrice = 1500.0,
            timestamp = day1
        )
        assertEquals(3000.0, SalaryCalculationEngine.resolvePieceWorkAmount(tx), 0.001)

        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, listOf(tx), nowMs = day2)
        assertEquals(3000.0, metrics.accumulatedEarned, 0.001)
        assertEquals(3000.0, metrics.netBalance, 0.001)

        val breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = listOf(tx),
            salaryHistories = emptyList(),
            cutoffDateMs = day2,
            nowMs = day2
        )
        assertEquals(3000.0, breakdown.accumulatedEarned, 0.001)
        assertEquals(3000.0, breakdown.netBalance, 0.001)
    }

    @Test
    fun hasFinancialTransactionsAffectingCurrencyDetectsRealTransactionsOnly() {
        assertFalse(SalaryCalculationEngine.hasFinancialTransactionsAffectingCurrency(emptyList(), emptyList()))
        assertFalse(
            SalaryCalculationEngine.hasFinancialTransactionsAffectingCurrency(
                listOf(Transaction(type = "SPENDING", amount = 500.0, isDeleted = true)),
                emptyList()
            )
        )
        assertTrue(
            SalaryCalculationEngine.hasFinancialTransactionsAffectingCurrency(
                listOf(Transaction(type = "SPENDING", amount = 500.0, isDeleted = false)),
                emptyList()
            )
        )
        assertTrue(
            SalaryCalculationEngine.hasFinancialTransactionsAffectingCurrency(
                emptyList(),
                listOf(SalaryHistory(monthlySalary = 100_000.0, dailyRate = 3333.33, effectiveStartDate = 1000L))
            )
        )
    }
}
