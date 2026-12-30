package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.util.AccountClosure
import com.example.util.AccountClosureGuard
import com.example.util.SalaryCalculationEngine
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import android.os.Looper
import java.util.Calendar
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettlementClosureFixTest {

    private lateinit var context: Context
    private val viewModels = mutableListOf<SalaryViewModel>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @After
    fun tearDown() {
        viewModels.forEach { vm ->
            try {
                val clearMethod = vm.javaClass.superclass?.superclass?.getDeclaredMethod("onCleared")
                clearMethod?.isAccessible = true
                clearMethod?.invoke(vm)
            } catch (_: Exception) {
            }
        }
        viewModels.clear()
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    private fun dateMs(year: Int, month1Based: Int, day: Int, hour: Int = 0, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, month1Based - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun computeSettlementPlan_withStaleStartWorkDateAfterSettlement_doesNotDoubleCarryOrDoubleEarn() {
        val day1 = dateMs(2026, 12, 1, 0)
        val day10End = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 10, 12))
        val day12 = dateMs(2026, 12, 12, 10)
        val day15 = dateMs(2026, 12, 15, 12)

        // Worker has stale startWorkDate (Dec 1) and stale openingBalance (9999),
        // even though Dec 1..10 was already settled for 12,000.
        val settings = SalarySettings(
            id = 1,
            employeeName = "عامل اختبار",
            workMode = "MONTHLY",
            monthlySalary = 30_000.0, // 1,000 / day
            startWorkDate = day1,
            openingBalance = 9_999.0,
            priorAbsenceCount = 3,
            priorSpendingsAmount = 5_000.0,
            priorDrawsAmount = 2_000.0
        )
        val txs = listOf(
            Transaction(clientUuid = "s-dec10", type = "SETTLEMENT", amount = 12_000.0, timestamp = day10End),
            Transaction(clientUuid = "d-dec12", type = "DRAW", amount = 1_500.0, timestamp = day12)
        )

        val plan = SalaryCalculationEngine.computeSettlementPlan(
            settings = settings,
            txList = txs,
            salaryHistories = emptyList(),
            leaves = emptyList(),
            cutOffDateMs = day15
        )

        // Period 2 must ONLY cover Dec 11..Dec 15 (5 days * 1,000 = 5,000)
        // net = 12,000 (prior settlement) + 5,000 - 1,500 = 15,500
        assertEquals(dateMs(2026, 12, 11, 0), plan.priorStartMidnightMs)
        assertEquals(dateMs(2026, 12, 16, 0), plan.nextPeriodStartMs)
        assertNull("Must NOT emit a duplicate OPENING_BALANCE when a settlement exists", plan.openingBaselineTxToInsert)
        assertEquals(15_500.0, plan.settlementAmount, 0.01)
    }

    @Test
    fun computeSettlementPlan_withCutoffBeforePeriodStart_doesNotMoveStartDateBackwards() {
        val day10 = dateMs(2026, 12, 10, 0)
        val day5 = dateMs(2026, 12, 5, 12)
        val settings = SalarySettings(
            id = 1,
            workMode = "MONTHLY",
            monthlySalary = 30_000.0,
            startWorkDate = day10,
            openingBalance = 7_500.0
        )

        val plan = SalaryCalculationEngine.computeSettlementPlan(
            settings = settings,
            txList = emptyList(),
            salaryHistories = emptyList(),
            leaves = emptyList(),
            cutOffDateMs = day5
        )

        assertEquals(day10, plan.nextPeriodStartMs)
        assertEquals(7_500.0, plan.settlementAmount, 0.01)
    }

    @Test
    fun computeSettlementRepairs_protectsLockedClosureEvenWithoutLockedClosureUuidColumn() {
        val startMs = dateMs(2026, 12, 1, 0)
        val cutoff1 = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 10, 12))
        val closureUuid = AccountClosureGuard.deterministicClosureUuid("w-legacy", cutoff1)
        val legacySettlementMissingFk = Transaction(
            id = 1,
            type = "SETTLEMENT",
            amount = 88_888.0, // intentionally differs from recomputed value
            timestamp = cutoff1,
            clientUuid = closureUuid,
            lockedClosureUuid = null
        )
        val closure = AccountClosure(
            clientUuid = closureUuid,
            workerKey = "w-legacy",
            periodStartMs = startMs,
            periodEndMs = cutoff1,
            netBalanceCarriedForward = 88_888.0,
            settlementTxUuid = closureUuid,
            isLocked = true
        )
        val settings = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0,
            startWorkDate = dateMs(2026, 12, 11, 0),
            openingBalance = 88_888.0
        )

        val repair = SalaryCalculationEngine.computeSettlementRepairs(
            settings = settings,
            txList = listOf(legacySettlementMissingFk),
            salaryHistories = emptyList(),
            lockedClosures = listOf(closure)
        )

        assertFalse("Closure-referenced settlement must NEVER be rewritten", repair.changed)
        assertTrue(repair.updatedSettlements.isEmpty())
    }

    @Test
    fun computeSettlementRepairs_handlesUnlockedIntradaySettlementWithoutDroppingLaterSameDayTx() {
        val day1 = dateMs(2026, 12, 1, 0)
        val day5Intraday = dateMs(2026, 12, 5, 15, 0)
        val day5EveningDraw = dateMs(2026, 12, 5, 18, 0)
        val day8End = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 8, 12))

        val settings = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0, // 1,000 / day
            startWorkDate = dateMs(2026, 12, 9, 0),
            openingBalance = 0.0
        )
        // Period 1 (Dec 1..5): 5 days * 1,000 = 5,000
        // Period 2 (Dec 6..8): 3 days * 1,000 = 3,000 - 1,000 evening draw after intraday settlement = 2,000
        // Expected final balance = 5,000 + 2,000 = 7,000
        val txs = listOf(
            Transaction(id = 1, clientUuid = "op", type = "OPENING_BALANCE", amount = 0.0, timestamp = day1),
            Transaction(id = 2, clientUuid = "st-1", type = "SETTLEMENT", amount = 5_000.0, timestamp = day5Intraday),
            Transaction(id = 3, clientUuid = "dr-eve", type = "DRAW", amount = 1_000.0, timestamp = day5EveningDraw),
            Transaction(id = 4, clientUuid = "st-2", type = "SETTLEMENT", amount = 8_000.0, timestamp = day8End)
        )

        val repair = SalaryCalculationEngine.computeSettlementRepairs(settings, txs, emptyList())
        assertTrue(repair.changed)
        assertEquals(1, repair.updatedSettlements.size)
        assertEquals("st-2", repair.updatedSettlements.single().clientUuid)
        assertEquals(7_000.0, repair.updatedSettlements.single().amount, 0.01)
        assertEquals(7_000.0, repair.updatedOpeningBalance!!, 0.01)
    }

    @Test
    fun computeSettlementRepairs_selectsEarliestOpeningBalanceDeterministically() {
        val day1 = dateMs(2026, 12, 1, 0)
        val day3 = dateMs(2026, 12, 3, 0)
        val day5End = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 5, 12))
        val settings = SalarySettings(
            id = 1,
            monthlySalary = 30_000.0, // 1,000 / day
            startWorkDate = dateMs(2026, 12, 6, 0),
            openingBalance = 7_000.0
        )
        // Duplicate OPENING_BALANCE rows supplied out of order; earliest (2,000 on Dec 1) must win consistently.
        val txsOrderA = listOf(
            Transaction(id = 1, clientUuid = "op-later", type = "OPENING_BALANCE", amount = 9_999.0, timestamp = day3),
            Transaction(id = 2, clientUuid = "op-first", type = "OPENING_BALANCE", amount = 2_000.0, timestamp = day1),
            Transaction(id = 3, clientUuid = "st-1", type = "SETTLEMENT", amount = 7_000.0, timestamp = day5End)
        )
        val txsOrderB = txsOrderA.reversed()

        assertFalse(SalaryCalculationEngine.computeSettlementRepairs(settings, txsOrderA, emptyList()).changed)
        assertFalse(SalaryCalculationEngine.computeSettlementRepairs(settings, txsOrderB, emptyList()).changed)
    }

    @Test
    fun performAccountClosure_andMidPeriodSalaryChange_preventDuplicateOrUnlinkedSettlements() {
        val workerName = "عامل الإقفال"
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putStringSet("registered_users", setOf(workerName))
            .putString("active_user", workerName)
            .commit()

        val startMs = dateMs(2026, 12, 1, 0)
        val earlierCutoff = dateMs(2026, 11, 28, 12)
        val db = AppDatabase.getDatabaseForUser(context, workerName)
        runBlocking<Unit>(Dispatchers.IO) {
            SyncManager.ensureInitializedOffline(context)
            db.salaryDao().insertOrUpdateSalarySettings(
                SalarySettings(
                    id = 1,
                    employeeName = workerName,
                    workMode = "MONTHLY",
                    monthlySalary = 30_000.0,
                    startWorkDate = startMs,
                    openingBalance = 1_000.0
                )
            )
        }

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SalaryViewModel(app).also { viewModels.add(it) }
        val waitIdle: () -> Unit = {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
        repeat(10) { waitIdle() }

        // 1. Earlier cutoff before period start MUST be rejected cleanly
        var earlierResult: Boolean? = null
        vm.performAccountClosure(earlierCutoff, "إقفال خاطئ") { ok, _ -> earlierResult = ok }
        val deadline1 = System.currentTimeMillis() + 5_000L
        while (earlierResult == null && System.currentTimeMillis() < deadline1) {
            waitIdle()
            Thread.sleep(20)
        }
        assertEquals(false, earlierResult)

        // 2. Mid-period salary change creates ONE locked AccountClosure + linked SETTLEMENT (never unlinked raw tx)
        vm.updateSalarySettings(
            salary = 60_000.0,
            startDate = startMs,
            currency = "ريال يمني",
            standardSpending = 0.0,
            priorAbsences = 0,
            priorSpendings = 0.0,
            priorDraws = 0.0,
            dailyReminderEnabled = false,
            dailyReminderHour = 8,
            dailyReminderMinute = 0,
            employeeName = workerName,
            openingBalance = 1_000.0
        )
        val deadline2 = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline2) {
            waitIdle()
            val cnt = runBlocking(Dispatchers.IO) { db.accountClosureDao().getAllClosuresDirect().size }
            if (cnt >= 1) break
            Thread.sleep(20)
        }

        val closuresAfter1 = runBlocking(Dispatchers.IO) { db.accountClosureDao().getAllClosuresDirect() }
        val txsAfter1 = runBlocking(Dispatchers.IO) { db.transactionDao().getAllTransactionsDirect() }
        val settlementsAfter1 = txsAfter1.filter { it.type == "SETTLEMENT" }
        assertEquals("Mid-period salary change must create exactly 1 locked closure", 1, closuresAfter1.size)
        assertEquals("Mid-period salary change must create exactly 1 settlement", 1, settlementsAfter1.size)
        assertNotNull("Settlement must be linked to its AccountClosure UUID", settlementsAfter1.single().lockedClosureUuid)
        assertEquals(closuresAfter1.single().clientUuid, settlementsAfter1.single().lockedClosureUuid)
        assertEquals(closuresAfter1.single().clientUuid, settlementsAfter1.single().clientUuid)

        // 3. Changing salary a SECOND time on the same already-closed day must NOT duplicate settlements
        val currentSettingsAfter1 = runBlocking(Dispatchers.IO) { db.salaryDao().getSalarySettingsDirect()!! }
        vm.updateSalarySettings(
            salary = 90_000.0,
            startDate = currentSettingsAfter1.startWorkDate,
            currency = "ريال يمني",
            standardSpending = 0.0,
            priorAbsences = 0,
            priorSpendings = 0.0,
            priorDraws = 0.0,
            dailyReminderEnabled = false,
            dailyReminderHour = 8,
            dailyReminderMinute = 0,
            employeeName = workerName,
            openingBalance = currentSettingsAfter1.openingBalance
        )
        val deadline3 = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline3) {
            waitIdle()
            val sal = runBlocking(Dispatchers.IO) { db.salaryDao().getSalarySettingsDirect()?.monthlySalary }
            if (sal != null && kotlin.math.abs(sal - 90_000.0) < 0.01) break
            Thread.sleep(20)
        }

        val closuresAfter2 = runBlocking(Dispatchers.IO) { db.accountClosureDao().getAllClosuresDirect() }
        val settlementsAfter2 = runBlocking(Dispatchers.IO) { db.transactionDao().getAllTransactionsDirect().filter { it.type == "SETTLEMENT" } }
        assertEquals("Second salary change on same day must NOT duplicate closures", 1, closuresAfter2.size)
        assertEquals("Second salary change on same day must NOT duplicate settlements", 1, settlementsAfter2.size)
    }
}
