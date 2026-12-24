package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.*
import com.example.sync.*
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import com.example.viewmodel.SalaryMetrics
import com.example.viewmodel.WorkerBalanceItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Stage1RemediationTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.deleteDatabase("core_sync_database")
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("archived_workers", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    private fun dayAt(year: Int, monthZeroBased: Int, day: Int, hour: Int = 0, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, monthZeroBased)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun repositoryNeverSeedsFakeJulyAugustSalaryHistories() = runTest {
        val db = AppDatabase.getDatabaseForUser(context, "عامل_اختبار_سجلات")
        val repo = SalaryRepository(
            db.salaryDao(),
            db.transactionDao(),
            db.currencyDao(),
            db.salaryHistoryDao(),
            db.leaveDao(),
            db.pieceTypeDao()
        )
        repo.seedInitialSalaryHistoryIfEmpty()
        assertTrue(
            "Empty salary_histories table must stay empty without fabricated default rows",
            repo.getAllSalaryHistoriesDirect().isEmpty()
        )
    }

    @Test
    fun zeroMonthlySalaryDefaultsToZeroDailyRateNotFiveThousand() {
        val day1 = dayAt(2026, Calendar.MARCH, 1)
        val day3 = dayAt(2026, Calendar.MARCH, 3, hour = 14)
        val settings = SalarySettings(
            id = 1,
            monthlySalary = 0.0,
            startWorkDate = day1,
            workMode = "MONTHLY",
            currency = "ريال يمني"
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, emptyList(), nowMs = day3)
        val breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = emptyList(),
            salaryHistories = emptyList(),
            leaves = emptyList(),
            cutoffDateMs = day3,
            nowMs = day3
        )
        assertEquals(0.0, metrics.dailyRate, 0.001)
        assertEquals(0.0, metrics.earnedSalary, 0.001)
        assertEquals(0.0, metrics.netBalance, 0.001)
        assertEquals(0.0, breakdown.netBalance, 0.001)
    }

    @Test
    fun intradaySalaryHistoryAlignsAcrossEarningsAndAbsenceDeductionsAndPieceRounding() {
        val day1 = dayAt(2026, Calendar.JUNE, 1)
        val day2Midday = dayAt(2026, Calendar.JUNE, 2, hour = 14)
        val day2Now = dayAt(2026, Calendar.JUNE, 2, hour = 18)

        val settings = SalarySettings(
            id = 1,
            monthlySalary = 60_000.0,
            startWorkDate = day1,
            workMode = "MONTHLY"
        )
        val histories = listOf(
            SalaryHistory(id = 1, monthlySalary = 30_000.0, dailyRate = 1000.0, effectiveStartDate = day1),
            SalaryHistory(id = 2, monthlySalary = 60_000.0, dailyRate = 2000.0, effectiveStartDate = day2Midday)
        )
        // Absence on day 2 BEFORE midday (10:00) must still use day 2's resolved daily rate (2000.0), matching earned day 2
        val txs = listOf(
            Transaction(id = 1, clientUuid = "abs-day2", type = "ABSENCE", amount = 6.0, timestamp = dayAt(2026, Calendar.JUNE, 2, hour = 10))
        )

        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            salaryHistories = histories,
            nowMs = day2Now
        )

        // Under Option A: Day 1 earned 1000 is accumulated (net = 1000);
        // Day 2 earned 2000 minus half-day (6h -> 0.5 day) absence 1000 = 1000 remains pending today.
        assertEquals(2000.0, metrics.dailyRate, 0.01)
        assertEquals(0.5, metrics.absenceCount, 0.01)
        assertEquals(1000.0, metrics.accumulatedEarned, 0.01)
        assertEquals(1000.0, metrics.todayPendingEarned, 0.01)
        assertEquals(1000.0, metrics.todayAbsenceDeduction, 0.01)
        assertEquals(1000.0, metrics.netBalance, 0.01)

        // Piece rounding check with valid two-decimal price snapshots (10.33 + 20.34 = 30.67)
        val pieceSettings = settings.copy(workMode = "PIECE", monthlySalary = 0.0)
        val pieceTxs = listOf(
            Transaction(id = 2, clientUuid = "pw1", type = "PIECE_WORK", amount = 10.33, pieceName = "قميص", pieceQuantity = 1.0, pieceUnitPrice = 10.33, timestamp = day1),
            Transaction(id = 3, clientUuid = "pw2", type = "PIECE_WORK", amount = 20.34, pieceName = "قميص", pieceQuantity = 2.0, pieceUnitPrice = 10.17, timestamp = day1)
        )
        val pieceMetrics = SalaryCalculationEngine.calculateSalaryMetrics(pieceSettings, pieceTxs, nowMs = day2Now)
        assertEquals("piece summaries=${pieceMetrics.pieceTypeSummaries}; amounts=${pieceTxs.map { SalaryCalculationEngine.resolvePieceWorkAmount(it) }}", 30.67, pieceMetrics.pieceTypeSummaries.single().totalEarned, 0.001)
    }

    @Test
    fun syncBackfillPushesSoftDeleteTombstonesAndLwwProtectsPendingLocalEdits() = runBlocking(Dispatchers.IO) {
        val nowMs = 1_765_000_000_000L
        val workerKey = "سعيد المزامنة"
        val db = AppDatabase.getDatabaseForUser(context, workerKey)
        db.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(id = 1, employeeName = workerKey, monthlySalary = 45_000.0, currency = "ريال يمني", updatedAt = nowMs, syncState = "PENDING")
        )
        db.transactionDao().insertTransaction(
            Transaction(clientUuid = "deleted-tx-1", type = "DRAW", amount = 500.0, timestamp = nowMs - 1000L, isDeleted = true, updatedAt = nowMs, syncState = "SYNCED")
        )
        db.transactionDao().insertTransaction(
            Transaction(clientUuid = "local-pending-tx", type = "SPENDING", amount = 1200.0, timestamp = nowMs, isDeleted = false, updatedAt = nowMs, syncState = "PENDING")
        )
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit()
            .putStringSet("registered_users", setOf(workerKey))
            .putString("active_user", workerKey)
            .commit()

        val pushedEvents = mutableListOf<SyncQueueItemEntity>()
        val transport = object : FakeSupabaseTransport() {
            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-s1",
                    localUserId = account.localUserId,
                    accountStatus = AccountStatus.ACTIVE,
                    canWrite = true,
                    accessUntil = nowMs + 30L * 86_400_000L,
                    serverNow = nowMs
                )
            )

            override suspend fun processSyncBatch(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                events: List<SyncQueueItemEntity>
            ): TransportCallResult<ServerAccountStatus> {
                pushedEvents.addAll(events)
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-s1",
                        localUserId = account.localUserId,
                        accountStatus = AccountStatus.ACTIVE,
                        canWrite = true,
                        accessUntil = nowMs + 30L * 86_400_000L,
                        ackedEventIds = events.map { it.eventId }.toSet(),
                        serverNow = nowMs
                    )
                )
            }

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> = TransportCallResult.Success(
                RecoveredCloudData(
                    found = true,
                    workers = listOf(
                        JSONObject()
                            .put("local_worker_key", workerKey)
                            .put("employee_name", workerKey)
                            .put("monthly_salary", 45_000.0)
                            .put("currency", "ريال يمني")
                            .put("is_archived", true)
                            .put("updated_at_ms", nowMs)
                    ),
                    transactions = listOf(
                        // Server has same timestamp as local PENDING tx with stale amount -> must NOT overwrite local PENDING!
                        JSONObject()
                            .put("client_uuid", "local-pending-tx")
                            .put("local_worker_key", workerKey)
                            .put("type", "SPENDING")
                            .put("amount", 9999.0)
                            .put("tx_timestamp", nowMs)
                            .put("updated_at_ms", nowMs)
                    )
                )
            )
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        SyncManager.ensureInitializedOffline(context)
        SyncManager.syncNow(context)

        val deleteEvent = pushedEvents.firstOrNull {
            it.entityType == "TRANSACTION" && JSONObject(it.payloadJson).optString("client_uuid") == "deleted-tx-1"
        }
        assertNotNull("Soft-deleted record must be backfilled with DELETE event", deleteEvent)
        assertEquals("DELETE", deleteEvent!!.operation)

        // Reset local-pending-tx to PENDING at same timestamp to test LWW tie protection on cloud recovery
        val localPending = db.transactionDao().getTransactionByClientUuid("local-pending-tx")!!
        db.transactionDao().insertTransaction(localPending.copy(amount = 1200.0, updatedAt = nowMs, syncState = "PENDING"))

        val signIn = SyncManager.signInCloudCredentials(context, "lww@example.com", "pass123456")
        assertTrue(signIn is AuthActionResult.Success)

        val afterPull = db.transactionDao().getTransactionByClientUuid("local-pending-tx")!!
        assertEquals("PENDING local edit must not be overwritten on timestamp tie", 1200.0, afterPull.amount, 0.01)

        val archivedSet = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            .getStringSet("archived_workers", emptySet()) ?: emptySet()
        assertTrue("Cloud is_archived flag must sync to local archived_workers prefs", archivedSet.contains(workerKey))
    }

    @Test
    fun pdfReportCalculatesTruePeriodTotalsUnderFilterCapsAbsenceRoundsAndEscapesXss() {
        val day1 = dayAt(2026, Calendar.MARCH, 1)
        val day2 = dayAt(2026, Calendar.MARCH, 2, hour = 10)
        val nowMs = dayAt(2026, Calendar.MARCH, 2, hour = 20)

        // 2 days * 1000/day = 2000 earned; 36h absence (> 24h) capped to earned (2000) -> 0 net wage,
        // minus 250.75 spending - 500 draw => net = -750.75
        val settings = SalarySettings(
            id = 1,
            employeeName = "<script>alert('emp')</script>",
            monthlySalary = 30_000.0,
            startWorkDate = day1,
            currency = "ر<ي>\"ا'ل",
            isSpendingDeductedFromSalary = true
        )
        val txs = listOf(
            Transaction(id = 1, clientUuid = "sp1", type = "SPENDING", amount = 250.75, timestamp = day1, voiceText = "<img src=x onerror=alert(1)>"),
            Transaction(id = 2, clientUuid = "dr1", type = "DRAW", amount = 500.0, timestamp = day2, voiceText = "<svg onload=alert(2)>"),
            Transaction(id = 3, clientUuid = "ab1", type = "ABSENCE", amount = 36.0, timestamp = day2)
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, txs, nowMs = nowMs)

        // Build HTML with DRAW type filter active — summary & finalNetBalance must STILL include ALL transactions!
        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            transactionTypeFilter = "DRAW",
            nowMs = nowMs
        )

        assertFalse("Raw <script> tag must be escaped", html.contains("<script>"))
        assertFalse("Raw <img onerror> tag must be escaped", html.contains("<img src=x"))
        assertFalse("Raw <svg onload> tag must be escaped", html.contains("<svg onload"))
        assertTrue("Escaped employee script payload should appear safely", html.contains("&lt;script&gt;alert(&#39;emp&#39;)&lt;/script&gt;"))
        // Under Option A: Day 1 earned 1000 is accumulated; Day 2 wage (1000) & 36h absence (3000, capped -> 0 pending) stay isolated.
        // Net balance = 1000 - 250.75 spending - 500 draw = +249.25.
        assertTrue("Filtered DRAW report must still report true net balance +249.25", html.contains("له: 249.25"))
        assertTrue("Filtered DRAW report must include full period spendings", html.contains("250.75"))
        assertTrue("Prior accumulated absence deduction should remain 0 when 36h absence is on today", html.contains("-0 "))
        assertFalse("Excessive uncapped absence amount 3,000 must not appear", html.contains("-3,000"))

        // Zero monthly salary & blank employee fallback check
        val zeroSettings = SalarySettings(id = 1, employeeName = "", monthlySalary = 0.0, startWorkDate = day1, currency = "ريال")
        val zeroHtml = PdfPrintHelper.buildSalaryReportHtml(zeroSettings, emptyList(), SalaryMetrics(), nowMs = nowMs)
        assertFalse("Developer name must not be used as worker fallback", zeroHtml.contains("حسام الحطامي"))
        assertFalse("Hardcoded 5,000 daily wage fallback must not appear", zeroHtml.contains("5,000"))
        assertTrue(zeroHtml.contains("العامل"))

        // Multi-worker balance report XSS & rounding check
        val workersHtml = PdfPrintHelper.buildWorkerBalancesHtml(
            workerBalances = listOf(
                WorkerBalanceItem(
                    workerName = "<b><script>xss()</script></b>",
                    currency = "USD<\"",
                    monthlySalary = 1999.999,
                    startWorkDate = day1,
                    netBalance = 1234.6,
                    statusText = "له",
                    totalEarned = 2000.0,
                    totalDeductions = 765.4
                )
            ),
            nowMs = nowMs
        )
        assertFalse(workersHtml.contains("<script>"))
        assertTrue(workersHtml.contains("&lt;b&gt;&lt;script&gt;xss()&lt;/script&gt;&lt;/b&gt;"))
        assertTrue("Fractional netBalance 1234.60 must not be truncated to 1234", workersHtml.contains("1,234.6"))
        assertTrue("1999.999 must round to 2,000", workersHtml.contains("2,000"))
    }
}
