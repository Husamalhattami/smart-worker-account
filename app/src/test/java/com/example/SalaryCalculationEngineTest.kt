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
    fun localVoiceParserRecognizesBonusAndDeductionOperations() {
        val bonus = com.example.util.LocalArabicParser.parse("أعط العامل مكافأة 500 ريال لإنجاز الطلبية")
        assertEquals("BONUS", bonus.type)
        assertEquals(500.0, bonus.amount, 0.001)

        val deduction = com.example.util.LocalArabicParser.parse("خصم 200 ريال بسبب تلف الخامة")
        assertEquals("DEDUCTION", deduction.type)
        assertEquals(200.0, deduction.amount, 0.001)
    }

    @Test
    fun bonusesAndManualDeductionsFlowThroughMetricsBreakdownAndSettlement() {
        val day1 = dayAt(2026, Calendar.NOVEMBER, 1)
        val day2 = dayAt(2026, Calendar.NOVEMBER, 2)
        val settings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            monthlySalary = 0.0,
            startWorkDate = day1,
            openingBalance = 40.0,
            isSpendingDeductedFromSalary = true
        )
        val txs = listOf(
            Transaction(id = 1, clientUuid = "bonus-piece", type = "PIECE_WORK", amount = 100.0, pieceQuantity = 2.0, pieceUnitPrice = 50.0, timestamp = day1),
            Transaction(id = 2, clientUuid = "bonus-credit", type = "BONUS", amount = 30.0, timestamp = day1),
            Transaction(id = 3, clientUuid = "bonus-deduction", type = "DEDUCTION", amount = 10.0, timestamp = day1),
            Transaction(id = 4, clientUuid = "bonus-deposit", type = "DEPOSIT", amount = 20.0, timestamp = day1),
            Transaction(id = 5, clientUuid = "bonus-spending", type = "SPENDING", amount = 5.0, timestamp = day1),
            Transaction(id = 6, clientUuid = "bonus-draw", type = "DRAW", amount = 15.0, timestamp = day1)
        )

        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, txs, nowMs = day2)
        assertEquals(30.0, metrics.totalBonuses, 0.001)
        assertEquals(10.0, metrics.totalManualDeductions, 0.001)
        assertEquals(160.0, metrics.netBalance, 0.001)

        val breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = txs,
            salaryHistories = emptyList(),
            cutoffDateMs = day2,
            nowMs = day2
        )
        assertEquals(160.0, breakdown.netBalance, 0.001)
        assertEquals(190.0, breakdown.totalEarned, 0.001)
        assertEquals(30.0, breakdown.totalDeductions, 0.001)

        val settlement = SalaryCalculationEngine.computeSettlementPlan(
            settings = settings,
            txList = txs,
            salaryHistories = emptyList(),
            leaves = emptyList(),
            cutOffDateMs = day1
        )
        assertEquals(160.0, settlement.settlementAmount, 0.001)
    }

    @Test
    fun financialTransactionValidationRejectsInvalidAndSystemManagedOperations() {
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("SPENDING", 1.0))
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("DRAW", 1.0))
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("DEPOSIT", 1.0))
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("BONUS", 1.0))
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("DEDUCTION", 1.0))
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("ABSENCE", 0.0))
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("ABSENCE", 12.0))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("SPENDING", 0.0))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("SPENDING", 0.001))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("DRAW", -1.0))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("DEPOSIT", Double.NaN))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("BONUS", 0.0))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("DEDUCTION", Double.NEGATIVE_INFINITY))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("SPENDING", Double.POSITIVE_INFINITY))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("ABSENCE", -0.1))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("ABSENCE", 12.1))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("SETTLEMENT", 100.0))

        val settlement = Transaction(type = "SETTLEMENT", amount = 500.0)
        val opening = Transaction(type = "OPENING_BALANCE", amount = -500.0)
        assertTrue(SalaryCalculationEngine.isSystemManagedFinancialTransaction(settlement))
        assertFalse(SalaryCalculationEngine.isValidEditableFinancialTransaction(settlement))
        assertFalse(SalaryCalculationEngine.isValidEditableFinancialTransaction(opening))

        assertTrue(SalaryCalculationEngine.isValidEditableFinancialTransaction(
            Transaction(type = "SPENDING", amount = 25.75)
        ))
        assertFalse(SalaryCalculationEngine.isValidEditableFinancialTransaction(
            Transaction(type = "SPENDING", amount = Double.NaN)
        ))
        assertTrue(SalaryCalculationEngine.isValidEditableFinancialTransaction(
            Transaction(type = "PIECE_WORK", amount = 300.0, pieceQuantity = 2.0, pieceUnitPrice = 150.0)
        ))
        assertFalse(SalaryCalculationEngine.isValidEditableFinancialTransaction(
            Transaction(type = "PIECE_WORK", amount = 300.0, pieceQuantity = Double.POSITIVE_INFINITY, pieceUnitPrice = 150.0)
        ))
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
