package com.example

import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.AbsenceHours
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class StatementFinancialConsistencyTest {

    private fun day(year: Int, month: Int, date: Int, hour: Int = 0): Long =
        Calendar.getInstance().apply {
            set(year, month, date, hour, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun zeroNegativeAndNonFiniteAbsenceHoursNeverBecomeFullDay() {
        assertEquals(0.0, AbsenceHours.normalize(0.0), 0.0)
        assertEquals(0.0, AbsenceHours.normalize(-2.0), 0.0)
        assertEquals(0.0, AbsenceHours.normalize(Double.NaN), 0.0)
        assertEquals(0.0, AbsenceHours.normalize(Double.POSITIVE_INFINITY), 0.0)
        assertEquals(12.0, AbsenceHours.normalize(20.0), 0.0)
        assertEquals(1.5, AbsenceHours.normalize(1.5), 0.0)
    }

    @Test
    fun zeroHourAbsenceDoesNotReduceWorkerBalanceOrPdfStatement() {
        val start = day(2026, Calendar.JANUARY, 1)
        val zeroAbsence = Transaction(
            id = 1,
            clientUuid = "zero-absence",
            type = "ABSENCE",
            amount = 0.0,
            timestamp = day(2026, Calendar.JANUARY, 2, 9),
            withSpending = true
        )
        val settings = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0,
            startWorkDate = start,
            employeeName = "عامل اختبار",
            currency = "ريال"
        )
        val now = day(2026, Calendar.JANUARY, 3, 10)

        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = listOf(zeroAbsence),
            nowMs = now
        )
        assertEquals(0.0, metrics.absenceCount, 0.001)
        assertEquals(2_000.0, metrics.netBalance, 0.01)

        val breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = listOf(zeroAbsence),
            salaryHistories = emptyList(),
            cutoffDateMs = now,
            nowMs = now
        )
        assertEquals(2_000.0, breakdown.netBalance, 0.01)

        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = listOf(zeroAbsence),
            metrics = metrics,
            nowMs = now
        )
        assertTrue(html.contains("غياب مسجل (0 ساعة)"))
        assertFalse(html.contains("خصم غياب (يوم كامل)"))
        assertTrue(html.contains("2,000"))
    }

    @Test
    fun earliestOpeningBalanceIsUsedWhenTransactionListIsNewestFirst() {
        val start = day(2026, Calendar.FEBRUARY, 1)
        val settings = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0,
            startWorkDate = start,
            openingBalance = 9_999.0,
            currency = "ريال"
        )
        val txsNewestFirst = listOf(
            Transaction(id = 2, clientUuid = "opening-new", type = "OPENING_BALANCE", amount = 5_000.0, timestamp = day(2026, Calendar.FEBRUARY, 2)),
            Transaction(id = 1, clientUuid = "opening-original", type = "OPENING_BALANCE", amount = 1_000.0, timestamp = start)
        )
        val result = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = txsNewestFirst,
            salaryHistories = emptyList(),
            cutoffDateMs = start,
            nowMs = start
        )
        assertEquals(1_000.0, result.netBalance, 0.01)
    }

    @Test
    fun reversedStatementDateRangeReturnsWarningInsteadOfFinancialTotals() {
        val settings = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0,
            startWorkDate = day(2026, Calendar.MARCH, 1),
            employeeName = "عامل اختبار"
        )
        val now = day(2026, Calendar.MARCH, 10, 12)
        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = emptyList(),
            metrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, emptyList(), nowMs = now),
            startDateFilter = day(2026, Calendar.MARCH, 8),
            endDateFilter = day(2026, Calendar.MARCH, 7),
            nowMs = now
        )
        assertTrue(html.contains("تاريخ البداية يجب ألا يتجاوز تاريخ النهاية"))
        assertFalse(html.contains("final-total-row"))
    }
}
