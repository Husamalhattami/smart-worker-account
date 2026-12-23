package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.data.AppDatabase
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.SpendingHistory
import com.example.data.Transaction
import com.example.util.SalaryCalculationEngine
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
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
@Config(sdk = [34])
class Phase2SpendingAndSalaryTest {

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

    private fun locate(relPath: String): File {
        return listOf(File(relPath), File("../$relPath")).firstOrNull { it.exists() }
            ?: error("Could not locate $relPath")
    }

    @Test
    fun migration17To18_preservesExistingDataAndCreatesSpendingHistoriesTable() = runTest {
        val dbName = "test_v17_to_v18_phase2_db"
        context.deleteDatabase(dbName)
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `salary_settings` (`id` INTEGER NOT NULL, `monthlySalary` REAL NOT NULL, `startWorkDate` INTEGER NOT NULL, `stopWorkDate` INTEGER, `currency` TEXT NOT NULL, `standardSpendingAmount` REAL NOT NULL, `priorAbsenceCount` INTEGER NOT NULL, `priorSpendingsAmount` REAL NOT NULL, `priorDrawsAmount` REAL NOT NULL, `dailyReminderEnabled` INTEGER NOT NULL, `dailyReminderHour` INTEGER NOT NULL, `dailyReminderMinute` INTEGER NOT NULL, `employeeName` TEXT NOT NULL, `voiceEnabled` INTEGER NOT NULL, `openingBalance` REAL NOT NULL, `securityEnabled` INTEGER NOT NULL, `securityPin` TEXT NOT NULL, `biometricEnabled` INTEGER NOT NULL, `autoAddDailySpending` INTEGER NOT NULL, `isSpendingDeductedFromSalary` INTEGER NOT NULL, `isWorkPaused` INTEGER NOT NULL, `themeMode` TEXT NOT NULL, `appLanguage` TEXT NOT NULL, `workMode` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, PRIMARY KEY(`id`))"
        )
        sqlite.execSQL(
            "CREATE TABLE IF NOT EXISTS `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `amount` REAL NOT NULL, `timestamp` INTEGER NOT NULL, `voiceNotePath` TEXT, `voiceText` TEXT, `pieceName` TEXT, `pieceQuantity` REAL NOT NULL, `pieceUnitPrice` REAL NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL, `withSpending` INTEGER NOT NULL DEFAULT 1)"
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
            "INSERT INTO salary_settings VALUES (1, 120000.0, 1700000000000, NULL, 'ريال', 10000.0, 0, 0.0, 0.0, 1, 5, 0, 'أحمد', 1, 5000.0, 0, '', 0, 1, 1, 0, 'LIGHT', 'ar', 'MONTHLY', 1700000000000, 'SYNCED')"
        )
        sqlite.execSQL(
            "INSERT INTO transactions (type, amount, timestamp, voiceNotePath, voiceText, pieceName, pieceQuantity, pieceUnitPrice, clientUuid, updatedAt, syncState, isDeleted, withSpending) VALUES ('ABSENCE', 12.0, 1700001000000, NULL, 'غياب بدون صرفية', NULL, 0.0, 0.0, 'uuid-tx-1', 1700001000000, 'SYNCED', 0, 0)"
        )
        sqlite.execSQL(
            "INSERT INTO transactions (type, amount, timestamp, voiceNotePath, voiceText, pieceName, pieceQuantity, pieceUnitPrice, clientUuid, updatedAt, syncState, isDeleted, withSpending) VALUES ('SPENDING', 10000.0, 1700002000000, NULL, 'صرفة قديمة', NULL, 0.0, 0.0, 'uuid-tx-sp-old', 1700002000000, 'SYNCED', 0, 1)"
        )
        sqlite.execSQL(
            "INSERT INTO salary_histories (monthlySalary, dailyRate, effectiveStartDate, note, clientUuid, updatedAt, syncState, isDeleted) VALUES (120000.0, 4000.0, 1700000000000, 'راتب قديم', 'uuid-sh-1', 1700000000000, 'SYNCED', 0)"
        )
        sqlite.version = 17
        sqlite.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        // Existing rows preserved intact
        assertEquals(120000.0, upgraded.salaryDao().getSalarySettingsDirect()!!.monthlySalary, 0.001)
        assertEquals(10000.0, upgraded.salaryDao().getSalarySettingsDirect()!!.standardSpendingAmount, 0.001)
        assertEquals(2, upgraded.transactionDao().getAllTransactionsDirect().size)
        assertFalse(upgraded.transactionDao().getTransactionByClientUuid("uuid-tx-1")!!.withSpending)
        assertEquals(10000.0, upgraded.transactionDao().getTransactionByClientUuid("uuid-tx-sp-old")!!.amount, 0.001)
        assertEquals(1, upgraded.salaryHistoryDao().getAllSalaryHistoriesDirect().size)

        // New spending_histories table works and persists rows
        upgraded.spendingHistoryDao().insertSpendingHistory(
            SpendingHistory(
                dailyAmount = 10000.0,
                effectiveStartDate = timeAt(2026, Calendar.DECEMBER, 1),
                note = "صرفية ديسمبر",
                clientUuid = "uuid-sph-1",
                updatedAt = 100L
            )
        )
        upgraded.spendingHistoryDao().insertSpendingHistory(
            SpendingHistory(
                dailyAmount = 15000.0,
                effectiveStartDate = timeAt(2027, Calendar.JANUARY, 1),
                note = "صرفية يناير",
                clientUuid = "uuid-sph-2",
                updatedAt = 200L
            )
        )

        val rows = upgraded.spendingHistoryDao().getAllSpendingHistoriesDirect()
        assertEquals(2, rows.size)
        assertEquals(10000.0, rows.first { it.clientUuid == "uuid-sph-1" }.dailyAmount, 0.001)
        assertEquals(15000.0, rows.first { it.clientUuid == "uuid-sph-2" }.dailyAmount, 0.001)

        upgraded.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun salaryChangesAcrossMonths_preservePriorPeriodsAndOptionARollover() {
        val dec1 = timeAt(2026, Calendar.DECEMBER, 1)
        val dec29 = timeAt(2026, Calendar.DECEMBER, 29)
        val dec30 = timeAt(2026, Calendar.DECEMBER, 30)
        val dec31 = timeAt(2026, Calendar.DECEMBER, 31)
        val jan1 = timeAt(2027, Calendar.JANUARY, 1)
        val jan2 = timeAt(2027, Calendar.JANUARY, 2)

        val settings = SalarySettings(
            id = 1,
            workMode = "MONTHLY",
            monthlySalary = 120_000.0,
            startWorkDate = dec29,
            currency = "ريال",
            employeeName = "سعيد",
            isSpendingDeductedFromSalary = true
        )
        val histories = listOf(
            SalaryHistory(id = 1, clientUuid = "sh-1", monthlySalary = 120_000.0, dailyRate = 4_000.0, effectiveStartDate = dec1, updatedAt = 100L),
            SalaryHistory(id = 2, clientUuid = "sh-2", monthlySalary = 150_000.0, dailyRate = 5_000.0, effectiveStartDate = jan1, updatedAt = 200L)
        )

        // Prior days resolved individually remain 120,000 (4,000/day) even after Jan 1 entry exists
        assertEquals(120_000.0, SalaryCalculationEngine.resolveMonthlySalaryForDay(dec29, settings, histories), 0.001)
        assertEquals(4_000.0, SalaryCalculationEngine.resolveDailyRateForDay(dec31, settings, histories), 0.001)
        assertEquals(150_000.0, SalaryCalculationEngine.resolveMonthlySalaryForDay(jan1, settings, histories), 0.001)
        assertEquals(5_000.0, SalaryCalculationEngine.resolveDailyRateForDay(jan2, settings, histories), 0.001)

        // On Jan 1 midday: accumulated = Dec 29, 30, 31 (3 * 4,000 = 12,000); today pending = Jan 1 (5,000)
        val drawTx = Transaction(
            id = 1,
            clientUuid = "draw-1",
            type = "DRAW",
            amount = 2_000.0,
            timestamp = timeAt(2026, Calendar.DECEMBER, 30, hour = 12)
        )
        val metricsJan1 = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = listOf(drawTx),
            salaryHistories = histories,
            nowMs = timeAt(2027, Calendar.JANUARY, 1, hour = 14)
        )
        assertEquals(12_000.0, metricsJan1.accumulatedEarned, 0.01)
        assertEquals(5_000.0, metricsJan1.todayPendingEarned, 0.01)
        assertEquals(10_000.0, metricsJan1.netBalance, 0.01) // Option A: 12,000 - 2,000 (pending excluded)

        // On Jan 2 midday: Jan 1 (5,000) rolled into accumulated => 12,000 + 5,000 = 17,000; today pending = Jan 2 (5,000)
        val metricsJan2 = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = listOf(drawTx),
            salaryHistories = histories,
            nowMs = timeAt(2027, Calendar.JANUARY, 2, hour = 10)
        )
        assertEquals(17_000.0, metricsJan2.accumulatedEarned, 0.01)
        assertEquals(5_000.0, metricsJan2.todayPendingEarned, 0.01)
        assertEquals(15_000.0, metricsJan2.netBalance, 0.01) // 17,000 - 2,000, no double counting

        // Verify Dec 31 cutoff strictly excludes Jan 1 rate
        val dec31Breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = listOf(drawTx),
            salaryHistories = histories,
            cutoffDateMs = dec31,
            nowMs = jan2
        )
        // Dec 29, 30, 31 = 12,000 earned - 2,000 draw = 10,000
        assertEquals(12_000.0, dec31Breakdown.totalEarned, 0.01)
        assertEquals(10_000.0, dec31Breakdown.netBalance, 0.01)
    }

    @Test
    fun spendingChangesAcrossMonths_preservePriorPeriodsAndResolveTieBreaking() {
        val nov15 = timeAt(2026, Calendar.NOVEMBER, 15)
        val dec1 = timeAt(2026, Calendar.DECEMBER, 1)
        val dec20 = timeAt(2026, Calendar.DECEMBER, 20)
        val dec31 = timeAt(2026, Calendar.DECEMBER, 31)
        val jan1 = timeAt(2027, Calendar.JANUARY, 1)
        val jan15 = timeAt(2027, Calendar.JANUARY, 15)
        val feb1 = timeAt(2027, Calendar.FEBRUARY, 1)
        val feb10 = timeAt(2027, Calendar.FEBRUARY, 10)

        val settings = SalarySettings(id = 1, standardSpendingAmount = 10_000.0)
        val histories = listOf(
            SpendingHistory(id = 1, clientUuid = "sp-1", dailyAmount = 10_000.0, effectiveStartDate = dec1, updatedAt = 100L),
            // Same-day override for Jan 1: later updatedAt wins deterministically
            SpendingHistory(id = 2, clientUuid = "sp-2a", dailyAmount = 12_000.0, effectiveStartDate = jan1, updatedAt = 200L),
            SpendingHistory(id = 3, clientUuid = "sp-2b", dailyAmount = 15_000.0, effectiveStartDate = jan1, updatedAt = 300L),
            // Deleted future entry must be ignored
            SpendingHistory(id = 4, clientUuid = "sp-del", dailyAmount = 99_000.0, effectiveStartDate = jan15, updatedAt = 400L, isDeleted = true),
            SpendingHistory(id = 5, clientUuid = "sp-3", dailyAmount = 18_000.0, effectiveStartDate = feb1, updatedAt = 500L)
        )

        // Before first record falls back to settings.standardSpendingAmount
        assertEquals(10_000.0, SalaryCalculationEngine.resolveSpendingAmountForDay(nov15, settings, histories), 0.001)
        // December stays strictly at 10,000
        assertEquals(10_000.0, SalaryCalculationEngine.resolveSpendingAmountForDay(dec20, settings, histories), 0.001)
        assertEquals(10_000.0, SalaryCalculationEngine.resolveSpendingAmountForDay(dec31, settings, histories), 0.001)
        // January resolves to winning same-day entry (15,000), ignoring deleted 99,000
        assertEquals(15_000.0, SalaryCalculationEngine.resolveSpendingAmountForDay(jan1, settings, histories), 0.001)
        assertEquals(15_000.0, SalaryCalculationEngine.resolveSpendingAmountForDay(jan15, settings, histories), 0.001)
        // February uses 18,000
        assertEquals(18_000.0, SalaryCalculationEngine.resolveSpendingAmountForDay(feb1, settings, histories), 0.001)
        assertEquals(18_000.0, SalaryCalculationEngine.resolveSpendingAmountForDay(feb10, settings, histories), 0.001)

        // Pre-existing December spending transactions keep their exact recorded amounts untouched
        val decTx = Transaction(id = 1, clientUuid = "tx-dec-sp", type = "SPENDING", amount = 10_000.0, timestamp = dec20)
        val janTx = Transaction(
            id = 2,
            clientUuid = "tx-jan-sp",
            type = "SPENDING",
            amount = SalaryCalculationEngine.resolveSpendingAmountForDay(jan15, settings, histories),
            timestamp = jan15
        )
        assertEquals(10_000.0, decTx.amount, 0.001)
        assertEquals(15_000.0, janTx.amount, 0.001)
    }

    @Test
    fun backupCodecAndMerge_preserveSpendingAndSalaryHistoriesIdempotently() = runTest {
        val dbName = "test_backup_merge_phase2_db"
        context.deleteDatabase(dbName)
        val roomDb = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        val dec1 = timeAt(2026, Calendar.DECEMBER, 1)
        val jan1 = timeAt(2027, Calendar.JANUARY, 1)
        val settings = SalarySettings(
            id = 1,
            monthlySalary = 150_000.0,
            standardSpendingAmount = 15_000.0,
            startWorkDate = dec1,
            employeeName = "سعيد"
        )
        val salaryHistories = listOf(
            SalaryHistory(clientUuid = "sh-dec", monthlySalary = 120_000.0, dailyRate = 4_000.0, effectiveStartDate = dec1, note = "ديسمبر", updatedAt = 100L),
            SalaryHistory(clientUuid = "sh-jan", monthlySalary = 150_000.0, dailyRate = 5_000.0, effectiveStartDate = jan1, note = "يناير", updatedAt = 200L)
        )
        val spendingHistories = listOf(
            SpendingHistory(clientUuid = "sph-dec", dailyAmount = 10_000.0, effectiveStartDate = dec1, note = "صرفية ديسمبر", updatedAt = 110L),
            SpendingHistory(clientUuid = "sph-jan", dailyAmount = 15_000.0, effectiveStartDate = jan1, note = "صرفية يناير", updatedAt = 210L)
        )
        val tx = Transaction(clientUuid = "tx-dec-1", type = "SPENDING", amount = 10_000.0, timestamp = dec1, updatedAt = 120L)

        // Natural key stability
        assertEquals(
            CompressedJsonBackupCodec.spendingHistoryNaturalKey(spendingHistories[0]),
            CompressedJsonBackupCodec.spendingHistoryNaturalKey(spendingHistories[0].copy(id = 99, clientUuid = "other-uuid"))
        )

        val payload = GzipJsonBackupPayload(
            createdAtMs = jan1,
            activeUser = "سعيد",
            registeredUsers = listOf("سعيد"),
            workers = listOf(
                GzipJsonWorkerPayload(
                    workerName = "سعيد",
                    employeeName = "سعيد",
                    settings = settings,
                    transactions = listOf(tx),
                    salaryHistories = salaryHistories,
                    leaves = emptyList(),
                    pieceTypes = emptyList(),
                    currencies = emptyList(),
                    spendingHistories = spendingHistories
                )
            )
        )

        val encoded = CompressedJsonBackupCodec.encodeToJson(payload)
        val decoded = CompressedJsonBackupCodec.decodeFromJson(encoded)
        val w = decoded.workers.single()
        assertEquals(2, w.salaryHistories.size)
        assertEquals(2, w.spendingHistories.size)
        assertEquals(10_000.0, w.spendingHistories.first { it.clientUuid == "sph-dec" }.dailyAmount, 0.001)
        assertEquals(15_000.0, w.spendingHistories.first { it.clientUuid == "sph-jan" }.dailyAmount, 0.001)

        // Legacy backup JSON omitting `spendingHistories` decodes cleanly as emptyList
        val legacyObj = JSONObject(encoded)
        legacyObj.getJSONArray("workers").getJSONObject(0).remove("spendingHistories")
        val legacyDecoded = CompressedJsonBackupCodec.decodeFromJson(legacyObj.toString())
        assertTrue(legacyDecoded.workers.single().spendingHistories.isEmpty())

        // Merge twice into Room DB -> zero duplicates across all tables
        repeat(2) {
            CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
                roomDb = roomDb,
                workerName = "سعيد",
                incomingSettings = settings,
                incomingCurrencies = emptyList(),
                incomingTransactions = w.transactions,
                incomingHistories = w.salaryHistories,
                incomingLeaves = emptyList(),
                incomingPieceTypes = emptyList(),
                incomingSpendingHistories = w.spendingHistories
            )
        }
        // Also merge a duplicate with a DIFFERENT clientUuid but identical natural key -> still zero duplicates
        CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
            roomDb = roomDb,
            workerName = "سعيد",
            incomingSettings = settings,
            incomingCurrencies = emptyList(),
            incomingTransactions = listOf(tx.copy(clientUuid = "tx-dec-1-dup")),
            incomingHistories = listOf(salaryHistories[0].copy(clientUuid = "sh-dec-dup")),
            incomingLeaves = emptyList(),
            incomingPieceTypes = emptyList(),
            incomingSpendingHistories = listOf(spendingHistories[0].copy(clientUuid = "sph-dec-dup"))
        )

        assertEquals(1, roomDb.transactionDao().getAllTransactionsDirect().size)
        assertEquals(2, roomDb.salaryHistoryDao().getAllSalaryHistoriesDirect().size)
        assertEquals(2, roomDb.spendingHistoryDao().getAllSpendingHistoriesDirect().size)

        // LWW update: newer updatedAt replaces amount cleanly without creating a duplicate row
        CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
            roomDb = roomDb,
            workerName = "سعيد",
            incomingSettings = settings,
            incomingCurrencies = emptyList(),
            incomingTransactions = emptyList(),
            incomingHistories = emptyList(),
            incomingLeaves = emptyList(),
            incomingPieceTypes = emptyList(),
            incomingSpendingHistories = listOf(
                spendingHistories[1].copy(dailyAmount = 16_000.0, updatedAt = 999L, note = "تعديل لاحق")
            )
        )
        val afterLww = roomDb.spendingHistoryDao().getAllSpendingHistoriesDirect()
        assertEquals(2, afterLww.size)
        assertEquals(16_000.0, afterLww.first { it.clientUuid == "sph-jan" }.dailyAmount, 0.001)

        roomDb.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun syncPayloadAndSupabasePhase2Migration_supportSpendingHistoriesWithoutBreakingPhase1() {
        val syncSource = locate("app/src/main/java/com/example/sync/SyncManager.kt").readText()
        val supaSource = locate("app/src/main/java/com/example/sync/SupabaseClient.kt").readText()
        val sql = locate("supabase/migrations/20261224_phase2_spending_histories.sql").readText()
        val verifySql = locate("supabase/verify_phase2_spending_histories.sql").readText()

        // Client sync wiring
        assertTrue(syncSource.contains("suspend fun enqueueSpendingHistory("))
        assertTrue(syncSource.contains("private fun spendingHistoryPayload("))
        assertTrue(syncSource.contains("\"SPENDING_HISTORY\""))
        assertTrue(supaSource.contains("val spendingHistories: List<JSONObject> = emptyList()"))
        assertTrue(supaSource.contains("jsonList(\"spending_histories\")"))

        // Table + indexes + RLS without missing helper function
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS public.worker_spending_histories"))
        assertTrue(sql.contains("idx_worker_spending_histories_user_worker"))
        assertTrue(sql.contains("idx_worker_spending_histories_user_updated"))
        assertTrue(sql.contains("idx_worker_spending_histories_user_worker_effective"))
        assertTrue(sql.contains("ENABLE ROW LEVEL SECURITY"))
        assertTrue(sql.contains("worker_spending_histories_rw_own"))
        assertTrue(sql.contains("p.auth_user_id = auth.uid()"))
        assertFalse(
            "Migration must NOT depend on missing is_profile_owned_by_auth_uid helper",
            sql.contains("is_profile_owned_by_auth_uid")
        )
        assertTrue(sql.contains("REVOKE ALL ON TABLE public.worker_spending_histories FROM PUBLIC, anon;"))

        // process_sync_batch security guards
        assertTrue(sql.contains("v_profile.local_user_id IS DISTINCT FROM p_local_user_id"))
        assertTrue(sql.contains("Device is not registered to this account"))
        assertTrue(sql.contains("Unsupported entity_type"))
        assertTrue(sql.contains("Unsupported operation"))
        assertTrue(sql.contains("event_id already belongs to another account or device"))
        assertTrue(sql.contains("WHEN 'SPENDING_HISTORY' THEN"))
        assertTrue(sql.contains("SPENDING_HISTORY client_uuid belongs to another account"))
        assertTrue(sql.contains("public.worker_spending_histories.user_id = v_profile.id"))
        assertTrue(sql.contains("public.worker_transactions.user_id = v_profile.id"))
        assertTrue(sql.contains("public.worker_salary_histories.user_id = v_profile.id"))
        assertTrue(sql.contains("public.worker_leaves.user_id = v_profile.id"))
        assertTrue(sql.contains("public.worker_piece_types.user_id = v_profile.id"))
        assertTrue(sql.contains("v_eval.can_write"))

        // Phase 1 preservation & pull_user_cloud_data keys
        assertTrue(
            "Phase 2 migration must preserve Phase 1 with_spending support",
            sql.contains("with_spending")
        )
        listOf(
            "'found'",
            "'workers'",
            "'transactions'",
            "'salary_histories'",
            "'spending_histories'",
            "'leaves'",
            "'piece_types'",
            "'currencies'"
        ).forEach { key ->
            assertTrue("pull_user_cloud_data must preserve key $key", sql.contains(key))
        }
        assertTrue(sql.contains("BEGIN;"))
        assertTrue(sql.contains("COMMIT;"))

        // Verification script is strictly transactional and rolled back
        assertTrue(verifySql.contains("BEGIN;"))
        assertTrue(verifySql.contains("ROLLBACK;"))
        assertTrue(verifySql.contains("SPENDING_HISTORY"))
        assertTrue(verifySql.contains("with_spending"))
        assertTrue(verifySql.contains("submit_manual_payment_request"))
    }

    @Test
    fun paymentRequestInPhase2Migration_delegatesToSubmitManualPaymentRequest() {
        val sql = locate("supabase/migrations/20261224_phase2_spending_histories.sql").readText()

        val paymentBranchStart = sql.indexOf("WHEN 'PAYMENT_REQUEST' THEN")
        assertTrue("PAYMENT_REQUEST branch must exist in process_sync_batch", paymentBranchStart > 0)
        val paymentBranchEnd = sql.indexOf("END CASE;", paymentBranchStart)
        assertTrue("PAYMENT_REQUEST branch must end with END CASE;", paymentBranchEnd > paymentBranchStart)
        val paymentBranch = sql.substring(paymentBranchStart, paymentBranchEnd)

        assertTrue(
            "PAYMENT_REQUEST must delegate to public.submit_manual_payment_request",
            paymentBranch.contains("PERFORM public.submit_manual_payment_request(")
        )
        listOf(
            "p_client_uuid =>",
            "p_plan_id =>",
            "p_plan_code =>",
            "p_billing_period =>",
            "p_transfer_reference =>",
            "p_user_note =>"
        ).forEach { param ->
            assertTrue("PAYMENT_REQUEST must pass $param to submit_manual_payment_request", paymentBranch.contains(param))
        }
        assertTrue(
            "PAYMENT_REQUEST must only submit when operation is UPSERT",
            paymentBranch.contains("IF v_operation = 'UPSERT' THEN")
        )
        assertFalse(
            "process_sync_batch must NOT insert directly into public.payments",
            sql.contains("INSERT INTO public.payments", ignoreCase = true)
        )
    }

    @Test
    fun phase2UiAndViewModelContract_exposesSpendingHistoryAndSalaryUpdateLog() {
        val uiSource = locate("app/src/main/java/com/example/ui/SalaryApp.kt").readText()
        val vmSource = locate("app/src/main/java/com/example/viewmodel/SalaryViewModel.kt").readText()

        // UI components & test tags
        assertTrue(uiSource.contains("fun SpendingHistoryDialog("))
        assertTrue(uiSource.contains("سجل التحديثات - الصرفيات"))
        assertTrue(uiSource.contains("سجل التحديثات - الراتب الشهري الأساسي"))
        assertTrue(uiSource.contains("open_spending_history_button"))
        assertTrue(uiSource.contains("open_salary_history_button"))
        assertTrue(uiSource.contains("salary_history_next_month_chip"))
        assertTrue(uiSource.contains("spending_history_next_month_chip"))
        assertTrue(uiSource.contains("resolveSpendingAmountForDay"))

        // ViewModel period-safe handling
        assertTrue(vmSource.contains("val spendingHistoriesState"))
        assertTrue(vmSource.contains("fun addSpendingHistory("))
        assertTrue(vmSource.contains("fun deleteSpendingHistory("))
        assertTrue(vmSource.contains("SalaryCalculationEngine.resolveSpendingAmountForDay("))
        assertTrue(vmSource.contains("SalaryCalculationEngine.resolveMonthlySalaryForDay("))
    }
}
