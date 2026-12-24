package com.example

import com.example.data.LeaveRecord
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.LocalArabicParser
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
    fun settlementMarkerMakesAllEarlierFinancialDatesImmutable() {
        val cutoff = dayAt(2026, Calendar.MAY, 10, hour = 23)
        val marker = Transaction(type = "SETTLEMENT", amount = 2500.0, timestamp = cutoff)
        val txs = listOf(marker)
        assertTrue(SalaryCalculationEngine.isFinancialDateClosed(dayAt(2026, Calendar.MAY, 10), txs))
        assertTrue(SalaryCalculationEngine.isFinancialDateClosed(dayAt(2026, Calendar.MAY, 1), txs))
        assertFalse(SalaryCalculationEngine.isFinancialDateClosed(dayAt(2026, Calendar.MAY, 11), txs))
        assertFalse(SalaryCalculationEngine.isFinancialDateClosed(dayAt(2026, Calendar.MAY, 10), listOf(marker.copy(isDeleted = true))))
    }

    @Test
    fun financialLedgerRejectsInvalidAmountsAndIncompletePieceSnapshots() {
        assertFalse(SalaryCalculationEngine.isValidFinancialTransaction(
            Transaction(type = "DRAW", amount = Double.NaN)
        ))
        assertFalse(SalaryCalculationEngine.isValidFinancialTransaction(
            Transaction(type = "SPENDING", amount = 0.0)
        ))
        assertFalse(SalaryCalculationEngine.isValidFinancialTransaction(
            Transaction(type = "BONUS", amount = Double.POSITIVE_INFINITY)
        ))
        assertFalse(SalaryCalculationEngine.isValidFinancialTransaction(
            Transaction(type = "DEDUCTION", amount = -1.0)
        ))
        assertFalse(SalaryCalculationEngine.isValidFinancialTransaction(
            Transaction(type = "PIECE_WORK", amount = 100.0, pieceQuantity = -2.0, pieceUnitPrice = 10.0)
        ))
        assertFalse(SalaryCalculationEngine.isValidFinancialTransaction(
            Transaction(type = "PIECE_WORK", amount = Double.NaN, pieceQuantity = 2.0, pieceUnitPrice = 10.0)
        ))
        assertFalse(SalaryCalculationEngine.isValidFinancialTransaction(
            Transaction(type = "ABSENCE", amount = 13.0)
        ))
        val legacyPiece = Transaction(type = "PIECE_WORK", amount = 100.0, pieceQuantity = 2.0, pieceUnitPrice = 0.0)
        assertTrue(SalaryCalculationEngine.isValidFinancialTransaction(legacyPiece))
        assertEquals(100.0, SalaryCalculationEngine.resolvePieceWorkAmount(legacyPiece), 0.001)
        assertTrue(SalaryCalculationEngine.isValidFinancialTransaction(
            Transaction(type = "OPENING_BALANCE", amount = -250.0)
        ))
        assertTrue(SalaryCalculationEngine.isValidFinancialTransaction(
            Transaction(type = "SETTLEMENT", amount = -125.50)
        ))
    }

    @Test
    fun legacyPieceRowsKeepStoredAmountAndOnlyCompleteSnapshotsAreSyncedAsStructured() {
        val legacy = Transaction(
            type = "PIECE_WORK",
            amount = 125.0,
            pieceQuantity = 2.0,
            pieceUnitPrice = 0.0
        )
        assertFalse(SalaryCalculationEngine.hasValidPieceWorkSnapshot(legacy))
        assertTrue(SalaryCalculationEngine.isValidFinancialTransaction(legacy))
        assertEquals(125.0, SalaryCalculationEngine.resolvePieceWorkAmount(legacy), 0.001)

        val subCentPrice = legacy.copy(pieceQuantity = 1.0, pieceUnitPrice = 0.004)
        assertFalse(SalaryCalculationEngine.hasValidPieceWorkSnapshot(subCentPrice))
        assertEquals(125.0, SalaryCalculationEngine.resolvePieceWorkAmount(subCentPrice), 0.001)

        val structured = legacy.copy(pieceQuantity = 2.0, pieceUnitPrice = 1.005, amount = 2.02)
        assertTrue(SalaryCalculationEngine.hasValidPieceWorkSnapshot(structured))
        assertEquals(2.02, SalaryCalculationEngine.resolvePieceWorkAmount(structured), 0.001)
    }

    @Test
    fun financialSyncAmountRecomputesStructuredPieceWorkAndRoundsLegacyValues() {
        val structured = Transaction(
            type = "PIECE_WORK",
            amount = 1.0,
            pieceQuantity = 2.0,
            pieceUnitPrice = 1.005
        )
        assertEquals(2.02, SalaryCalculationEngine.financialAmountForSync(structured), 0.001)

        val legacy = Transaction(
            type = "PIECE_WORK",
            amount = 125.004,
            pieceQuantity = 2.0,
            pieceUnitPrice = 0.0
        )
        assertEquals(125.0, SalaryCalculationEngine.financialAmountForSync(legacy), 0.001)

        val regular = Transaction(type = "BONUS", amount = 25.006)
        assertEquals(25.01, SalaryCalculationEngine.financialAmountForSync(regular), 0.001)
    }

    @Test
    fun pieceWorkAmountRejectsInvalidInputsAndRoundsToLedgerPrecision() {
        assertEquals(1234.58, SalaryCalculationEngine.calculatePieceWorkAmount(1.5, 823.05)!!, 0.001)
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
        assertEquals("1.25", SalaryCalculationEngine.formatDecimalInput(1.25))
        assertEquals("12.345", SalaryCalculationEngine.formatDecimalInput(12.345))
        assertEquals("1000", SalaryCalculationEngine.formatDecimalInput(1000.0))
        assertEquals("", SalaryCalculationEngine.formatDecimalInput(Double.NaN))
    }

    @Test
    fun structuredPieceWorkUsesQuantityAndPriceInsteadOfStaleStoredAmount() {
        val tx = Transaction(
            type = "PIECE_WORK",
            amount = 1.0,
            pieceQuantity = 2.0,
            pieceUnitPrice = 1500.0
        )
        assertEquals(3000.0, SalaryCalculationEngine.resolvePieceWorkAmount(tx), 0.001)
        assertEquals("1.25", SalaryCalculationEngine.formatDecimalInput(1.25))
        assertEquals("1000", SalaryCalculationEngine.formatDecimalInput(1000.0))
    }

    @Test
    fun bonusesAndDirectDeductionsFlowIntoBalanceAndSettlement() {
        val day1 = dayAt(2026, Calendar.APRIL, 1)
        val day2 = dayAt(2026, Calendar.APRIL, 2, hour = 15)
        val settings = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0,
            startWorkDate = day1,
            currency = "ريال يمني"
        )
        val txs = listOf(
            Transaction(id = 1, clientUuid = "bonus-1", type = "BONUS", amount = 500.0, timestamp = day1),
            Transaction(id = 2, clientUuid = "deduction-1", type = "DEDUCTION", amount = 200.0, timestamp = day1),
            Transaction(id = 3, clientUuid = "future-bonus", type = "BONUS", amount = 900.0, timestamp = dayAt(2026, Calendar.APRIL, 3))
        )

        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            nowMs = day2
        )
        assertEquals(500.0, metrics.totalBonuses, 0.001)
        assertEquals(200.0, metrics.totalOtherDeductions, 0.001)
        assertEquals(1000.0, metrics.accumulatedEarned, 0.001)
        assertEquals(1300.0, metrics.netBalance, 0.001)

        val breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = txs,
            salaryHistories = emptyList(),
            cutoffDateMs = day2,
            nowMs = day2
        )
        assertEquals(1300.0, breakdown.netBalance, 0.001)
        assertEquals(200.0, breakdown.totalDeductions, 0.001) // direct deduction plus no other debit
        val settlement = SalaryCalculationEngine.computeSettlementPlan(
            settings = settings,
            txList = txs,
            salaryHistories = emptyList(),
            leaves = emptyList(),
            cutOffDateMs = day1
        )
        assertEquals(1300.0, settlement.settlementAmount, 0.001)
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
    fun pdfStatementPreservesTwoDecimalPieceQuantities() {
        val day = dayAt(2026, Calendar.APRIL, 1)
        val now = dayAt(2026, Calendar.APRIL, 1, hour = 18)
        val settings = SalarySettings(
            id = 1,
            workMode = "PIECE",
            startWorkDate = day,
            currency = "ريال يمني"
        )
        val pieceTx = Transaction(
            type = "PIECE_WORK",
            amount = 125.0,
            timestamp = dayAt(2026, Calendar.APRIL, 1, hour = 10),
            pieceName = "ثوب",
            pieceQuantity = 1.25,
            pieceUnitPrice = 100.0
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = listOf(pieceTx),
            nowMs = now
        )
        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = listOf(pieceTx),
            metrics = metrics,
            salaryHistories = emptyList(),
            leaves = emptyList(),
            nowMs = now
        )
        assertTrue(html.contains("1.25 قطعة"))
        assertFalse(html.contains("1.3 قطعة"))
    }

    @Test
    fun pdfSummarySeparatesBonusAndDeductionTotals() {
        val start = dayAt(2026, Calendar.APRIL, 1)
        val now = dayAt(2026, Calendar.APRIL, 2, hour = 18)
        val settings = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0,
            startWorkDate = start,
            currency = "ريال يمني"
        )
        val transactions = listOf(
            Transaction(type = "BONUS", amount = 500.0, timestamp = dayAt(2026, Calendar.APRIL, 1, hour = 10)),
            Transaction(type = "DEDUCTION", amount = 200.0, timestamp = dayAt(2026, Calendar.APRIL, 1, hour = 11))
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = transactions,
            nowMs = now
        )
        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = transactions,
            metrics = metrics,
            salaryHistories = emptyList(),
            leaves = emptyList(),
            nowMs = now
        )
        assertTrue(html.contains("إجمالي المكافآت"))
        assertTrue(html.contains("إجمالي الخصومات"))
        assertTrue(html.contains("+500"))
        assertTrue(html.contains("-200"))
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
    fun systemManagedLedgerRowsCannotBeEditedOrDeletedAndClosedDatesCannotBeTargeted() {
        val closedThrough = dayAt(2026, Calendar.MAY, 10, hour = 23)
        val settlement = Transaction(
            clientUuid = "closed-marker",
            type = "SETTLEMENT",
            amount = 500.0,
            timestamp = closedThrough
        )
        val opening = Transaction(
            clientUuid = "opening-marker",
            type = "OPENING_BALANCE",
            amount = 250.0,
            timestamp = dayAt(2026, Calendar.MAY, 1)
        )
        val openTransaction = Transaction(
            clientUuid = "open-draw",
            type = "DRAW",
            amount = 50.0,
            timestamp = dayAt(2026, Calendar.MAY, 12)
        )
        val all = listOf(settlement, opening, openTransaction)

        assertTrue(SalaryCalculationEngine.isSystemManagedFinancialTransaction(opening))
        assertTrue(SalaryCalculationEngine.isSystemManagedFinancialTransaction(settlement))
        assertFalse(SalaryCalculationEngine.canDeleteFinancialTransaction(opening, all))
        assertFalse(SalaryCalculationEngine.canDeleteFinancialTransaction(settlement, all))
        assertTrue(SalaryCalculationEngine.canDeleteFinancialTransaction(openTransaction, all))

        assertFalse(SalaryCalculationEngine.canEditFinancialTransaction(
            opening,
            opening.copy(amount = 300.0),
            all
        ))
        assertFalse(SalaryCalculationEngine.canEditFinancialTransaction(
            openTransaction,
            openTransaction.copy(timestamp = dayAt(2026, Calendar.MAY, 8)),
            all
        ))
        assertTrue(SalaryCalculationEngine.canEditFinancialTransaction(
            openTransaction,
            openTransaction.copy(amount = 75.25, timestamp = dayAt(2026, Calendar.MAY, 13)),
            all
        ))
        assertFalse(SalaryCalculationEngine.canEditFinancialTransaction(
            openTransaction,
            openTransaction.copy(amount = Double.NaN),
            all
        ))
    }

    @Test
    fun manualFinancialValidationRejectsRoundedZeroAndUnsupportedTypes() {
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("BONUS", 1.25))
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("ABSENCE", 0.0))
        assertTrue(SalaryCalculationEngine.isValidManualTransaction("ABSENCE", 12.0))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("SPENDING", 0.004))
        assertFalse(SalaryCalculationEngine.isValidManualTransaction("SETTLEMENT", 100.0))
        assertFalse(SalaryCalculationEngine.isValidEditableFinancialTransaction(
            Transaction(type = "SETTLEMENT", amount = 100.0)
        ))
    }

    @Test
    fun localVoiceParserRecognizesBonusDeductionAndFullDayAbsence() {
        val bonus = LocalArabicParser.parse("أعط العامل مكافأة 500 ريال لإنجاز الطلبية")
        assertEquals("BONUS", bonus.type)
        assertEquals(500.0, bonus.amount, 0.001)

        val deduction = LocalArabicParser.parse("خصم 200 ريال بسبب تلف الخامة")
        assertEquals("DEDUCTION", deduction.type)
        assertEquals(200.0, deduction.amount, 0.001)

        val absence = LocalArabicParser.parse("اليوم غايب بسبب المرض")
        assertEquals("ABSENCE", absence.type)
        assertTrue(SalaryCalculationEngine.isValidManualTransaction(absence.type, absence.amount))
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
