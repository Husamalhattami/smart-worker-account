package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.Transaction
import com.example.util.SalaryCalculationEngine
import kotlinx.coroutines.test.runTest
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
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DailyReportClosureSafetyTest {
    private lateinit var context: Context
    private val workerName = "daily_report_closure_safety_test"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AppDatabase.closeDatabaseForUser(workerName)
        context.deleteDatabase(AppDatabase.getDatabaseNameForUser(workerName))
    }

    @After
    fun tearDown() {
        AppDatabase.closeDatabaseForUser(workerName)
    }

    private fun dayAt(year: Int, month: Int, day: Int, hour: Int = 0): Long =
        Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun periodClosureOnlyAllowsCompletedDays() {
        val today = dayAt(2026, Calendar.DECEMBER, 24, 14)
        val yesterday = dayAt(2026, Calendar.DECEMBER, 23, 14)
        val tomorrow = dayAt(2026, Calendar.DECEMBER, 25, 14)

        assertTrue(SalaryCalculationEngine.canClosePeriodThrough(yesterday, today))
        assertFalse(SalaryCalculationEngine.canClosePeriodThrough(today, today))
        assertFalse(SalaryCalculationEngine.canClosePeriodThrough(tomorrow, today))
    }

    @Test
    fun settlementClosureIdentityIsStableAndScopedByWorkerAndDay() {
        val day = dayAt(2026, Calendar.DECEMBER, 23)
        val sameDayDifferentTime = dayAt(2026, Calendar.DECEMBER, 23, 19)
        val first = SalaryCalculationEngine.settlementClosureClientUuid("worker-a", day)

        assertEquals(first, SalaryCalculationEngine.settlementClosureClientUuid("worker-a", sameDayDifferentTime))
        assertNotEquals(first, SalaryCalculationEngine.settlementClosureClientUuid("worker-b", day))
        assertNotEquals(first, SalaryCalculationEngine.settlementClosureClientUuid("worker-a", dayAt(2026, Calendar.DECEMBER, 22)))
    }

    @Test
    fun duplicateClosureMarkerIsIgnoredAtomically() = runTest {
        val dao = AppDatabase.getDatabaseForUser(context, workerName).transactionDao()
        val marker = Transaction(
            type = "SETTLEMENT",
            amount = 1250.0,
            timestamp = dayAt(2026, Calendar.DECEMBER, 23),
            clientUuid = SalaryCalculationEngine.settlementClosureClientUuid(workerName, dayAt(2026, Calendar.DECEMBER, 23))
        )

        val firstInsert = dao.insertTransactionIfAbsent(marker)
        val duplicateInsert = dao.insertTransactionIfAbsent(marker.copy(amount = 9999.0))

        assertTrue(firstInsert > 0L)
        assertEquals(-1L, duplicateInsert)
        val stored = dao.getTransactionByClientUuid(marker.clientUuid)
        assertEquals(1250.0, stored?.amount ?: 0.0, 0.001)
        assertEquals(1, dao.getAllTransactionsIncludingDeletedDirect().count { it.clientUuid == marker.clientUuid })
    }
}
