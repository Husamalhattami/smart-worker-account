package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.data.AppDatabase
import com.example.data.LockedPeriodWriteException
import com.example.data.SalaryRepository
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.AccountClosure
import com.example.util.AccountClosureGuard
import com.example.util.ClosureGuardResult
import com.example.util.DailyReportApprovalStore
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Phase8AccountClosureTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun dateMs(year: Int, month1Based: Int, day: Int, hour: Int = 12, minute: Int = 0): Long {
        return Calendar.getInstance().apply {
            set(year, month1Based - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    @Test
    fun arbitraryMidMonthClosure_blocksInsertEditDeleteAndMoveIntoClosedPeriod() {
        val startMs = dateMs(2026, 12, 1, 0, 0)
        val midMonthCutoffMs = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 17, 15, 0))
        val closureUuid = AccountClosureGuard.deterministicClosureUuid("worker_101", midMonthCutoffMs)

        // Deterministic UUID must be a valid PostgreSQL UUID string and idempotent
        val parsed = UUID.fromString(closureUuid)
        assertEquals(closureUuid, parsed.toString())
        assertEquals(closureUuid, AccountClosureGuard.deterministicClosureUuid("WORKER_101", midMonthCutoffMs))

        val closure = AccountClosure(
            clientUuid = closureUuid,
            workerKey = "worker_101",
            periodStartMs = startMs,
            periodEndMs = midMonthCutoffMs,
            netBalanceCarriedForward = 45_000.0,
            isLocked = true
        )
        val closures = listOf(closure)

        // Insert before/at cutoff blocked; insert after cutoff allowed
        assertTrue(AccountClosureGuard.canInsertTransactionAt(dateMs(2026, 12, 10), "SPENDING", closures) is ClosureGuardResult.Blocked)
        assertTrue(AccountClosureGuard.canInsertTransactionAt(midMonthCutoffMs, "DRAW", closures) is ClosureGuardResult.Blocked)
        assertTrue(AccountClosureGuard.canInsertTransactionAt(dateMs(2026, 12, 18, 8, 0), "SPENDING", closures).isAllowed)

        // Edit/Delete inside closed period blocked
        val oldTx = Transaction(type = "SPENDING", amount = 2_000.0, timestamp = dateMs(2026, 12, 12))
        assertTrue(AccountClosureGuard.canMutateTransaction(oldTx, null, closures) is ClosureGuardResult.Blocked)

        // Moving an open-period tx BACK into the closed period blocked
        val openTx = Transaction(type = "DRAW", amount = 5_000.0, timestamp = dateMs(2026, 12, 20))
        assertTrue(AccountClosureGuard.canMutateTransaction(openTx, dateMs(2026, 12, 15), closures) is ClosureGuardResult.Blocked)
        assertTrue(AccountClosureGuard.canMutateTransaction(openTx, dateMs(2026, 12, 21), closures).isAllowed)

        // Locked settlement tx blocked even without cutoff comparison
        val lockedSettlement = Transaction(
            type = "SETTLEMENT",
            amount = 45_000.0,
            timestamp = dateMs(2026, 12, 25),
            lockedClosureUuid = closureUuid
        )
        assertTrue(AccountClosureGuard.canMutateTransaction(lockedSettlement, null, emptyList()) is ClosureGuardResult.Blocked)
    }

    @Test
    fun validateNewClosure_rejectsDuplicatesOverlapsReadOnlyAndUnauthorized() {
        val cutoff1 = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 17))
        val existing = listOf(
            AccountClosure(
                workerKey = "ali",
                periodStartMs = dateMs(2026, 12, 1),
                periodEndMs = cutoff1,
                netBalanceCarriedForward = 20_000.0,
                isLocked = true
            )
        )

        // Read-only blocked
        assertTrue(AccountClosureGuard.validateNewClosure(dateMs(2026, 12, 25), existing, canWrite = false, hasOwnerPermission = true, workerKey = "ali") is ClosureGuardResult.Blocked)
        // Unauthorized blocked
        assertTrue(AccountClosureGuard.validateNewClosure(dateMs(2026, 12, 25), existing, canWrite = true, hasOwnerPermission = false, workerKey = "ali") is ClosureGuardResult.Blocked)
        // Duplicate / overlapping cutoff blocked
        assertTrue(AccountClosureGuard.validateNewClosure(cutoff1, existing, canWrite = true, hasOwnerPermission = true, workerKey = "ali") is ClosureGuardResult.Blocked)
        assertTrue(AccountClosureGuard.validateNewClosure(dateMs(2026, 12, 10), existing, canWrite = true, hasOwnerPermission = true, workerKey = "ali") is ClosureGuardResult.Blocked)
        // Later cutoff allowed
        assertTrue(AccountClosureGuard.validateNewClosure(dateMs(2026, 12, 25), existing, canWrite = true, hasOwnerPermission = true, workerKey = "ali").isAllowed)
        // Different worker is independent
        assertTrue(AccountClosureGuard.validateNewClosure(dateMs(2026, 12, 10), existing, canWrite = true, hasOwnerPermission = true, workerKey = "omar").isAllowed)
    }

    @Test
    fun dailyReportApproval_isStrictlySeparateFromFinancialPeriodClosure() {
        val prefs = context.getSharedPreferences("phase8_sep_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val dayMs = dateMs(2026, 12, 15)

        assertTrue(DailyReportApprovalStore.approveDayOnce(prefs, "worker_a", dayMs))
        assertTrue(DailyReportApprovalStore.isDayApproved(prefs, "worker_a", dayMs))
        // Approving a daily report does NOT create an AccountClosure lock!
        assertFalse(AccountClosureGuard.isTimestampLocked(dayMs, emptyList()))
        assertTrue(AccountClosureGuard.canInsertTransactionAt(dayMs, "SPENDING", emptyList()).isAllowed)
    }

    @Test
    fun computeSettlementRepairs_neverMutatesLockedSettlements() {
        val startMs = dateMs(2026, 12, 1, 0, 0)
        val cutoffMs = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 10))
        val closureUuid = AccountClosureGuard.deterministicClosureUuid("w1", cutoffMs)
        val lockedSettlement = Transaction(
            id = 1,
            type = "SETTLEMENT",
            amount = 99_999.0, // Intentionally different from recomputed amount to verify immutability!
            timestamp = cutoffMs,
            clientUuid = "00000000-0000-0000-0000-000000000099",
            lockedClosureUuid = closureUuid
        )
        val settings = SalarySettings(
            employeeName = "خالد",
            workMode = "MONTHLY",
            monthlySalary = 300_000.0,
            startWorkDate = startMs,
            openingBalance = 99_999.0
        )
        val closure = AccountClosure(
            clientUuid = closureUuid,
            workerKey = "w1",
            periodStartMs = startMs,
            periodEndMs = cutoffMs,
            netBalanceCarriedForward = 99_999.0,
            isLocked = true
        )

        val repair = SalaryCalculationEngine.computeSettlementRepairs(
            settings = settings,
            txList = listOf(lockedSettlement),
            salaryHistories = emptyList(),
            lockedClosures = listOf(closure)
        )
        assertFalse("Locked settlement must NEVER be rewritten by repair", repair.changed)
        assertTrue(repair.updatedSettlements.isEmpty())
        assertEquals(null, repair.updatedOpeningBalance)
    }

    @Test
    fun repository_enforcesLockedPeriodWriteException_onInsertDeleteAndDeleteAll() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = SalaryRepository(
                db.salaryDao(), db.transactionDao(), db.currencyDao(),
                db.salaryHistoryDao(), db.leaveDao(), db.pieceTypeDao(),
                db.spendingHistoryDao(), db.accountClosureDao()
            )
            SalaryRepository.setWriteAccessCheckerForTests { null }

            val cutoffMs = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 15))
            val oldTx = Transaction(type = "SPENDING", amount = 1_500.0, timestamp = dateMs(2026, 12, 10))
            repo.insertTransaction(oldTx)
            val savedOld = repo.getAllTransactionsDirect().first()

            val closure = AccountClosure(
                workerKey = "default",
                periodStartMs = dateMs(2026, 12, 1),
                periodEndMs = cutoffMs,
                netBalanceCarriedForward = 10_000.0,
                isLocked = true
            )
            repo.insertClosureIfAbsent(closure.toEntity())

            // Attempt insert inside closed period -> MUST throw LockedPeriodWriteException
            var insertBlocked = false
            try {
                repo.insertTransaction(Transaction(type = "DRAW", amount = 500.0, timestamp = dateMs(2026, 12, 12)))
            } catch (_: LockedPeriodWriteException) {
                insertBlocked = true
            }
            assertTrue("Insert inside locked period must throw", insertBlocked)

            // Attempt edit of old tx -> MUST throw
            var editBlocked = false
            try {
                repo.insertTransaction(savedOld.copy(amount = 9_999.0))
            } catch (_: LockedPeriodWriteException) {
                editBlocked = true
            }
            assertTrue("Edit inside locked period must throw", editBlocked)

            // Attempt delete of old tx -> MUST throw
            var deleteBlocked = false
            try {
                repo.deleteTransaction(savedOld)
            } catch (_: LockedPeriodWriteException) {
                deleteBlocked = true
            }
            assertTrue("Delete inside locked period must throw", deleteBlocked)

            // Attempt deleteAllTransactions -> MUST throw
            var deleteAllBlocked = false
            try {
                repo.deleteAllTransactions()
            } catch (_: LockedPeriodWriteException) {
                deleteAllBlocked = true
            }
            assertTrue("deleteAllTransactions must be blocked when locked closures exist", deleteAllBlocked)

            // Insert AFTER closed cutoff MUST succeed
            repo.insertTransaction(Transaction(type = "SPENDING", amount = 1_000.0, timestamp = dateMs(2026, 12, 18)))
            assertEquals(2, repo.getAllTransactionsDirect().size)
        } finally {
            SalaryRepository.setWriteAccessCheckerForTests(null)
            db.close()
        }
    }

    @Test
    fun backupCodec_roundTripsAccountClosuresAndLockedUuid_andProtectsLockedMerge() = runBlocking {
        val startMs = dateMs(2026, 12, 1, 0, 0)
        val cutoffMs = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 15))
        val closureUuid = AccountClosureGuard.deterministicClosureUuid("worker_1", cutoffMs)
        val closure = AccountClosure(
            clientUuid = closureUuid,
            workerKey = "worker_1",
            periodStartMs = startMs,
            periodEndMs = cutoffMs,
            netBalanceCarriedForward = 25_000.0,
            note = "إقفال منتصف الشهر",
            isLocked = true
        )
        val lockedTx = Transaction(
            type = "SETTLEMENT",
            amount = 25_000.0,
            timestamp = cutoffMs,
            voiceText = "إقفال منتصف الشهر",
            clientUuid = "11111111-2222-3333-4444-555555555555",
            lockedClosureUuid = closureUuid
        )
        val payload = GzipJsonBackupPayload(
            createdAtMs = cutoffMs + 1000L,
            activeUser = "worker_1",
            registeredUsers = listOf("worker_1"),
            workers = listOf(
                GzipJsonWorkerPayload(
                    workerName = "worker_1",
                    employeeName = "worker_1",
                    settings = SalarySettings(employeeName = "worker_1", monthlySalary = 300_000.0, startWorkDate = dateMs(2026, 12, 16)),
                    transactions = listOf(lockedTx),
                    salaryHistories = emptyList(),
                    leaves = emptyList(),
                    pieceTypes = emptyList(),
                    currencies = emptyList(),
                    accountClosures = listOf(closure)
                )
            )
        )

        val encoded = CompressedJsonBackupCodec.encodeToJson(payload)
        val decoded = CompressedJsonBackupCodec.decodeFromJson(encoded)
        val w = decoded.workers.first()
        assertEquals(1, w.accountClosures.size)
        assertEquals(closureUuid, w.accountClosures.first().clientUuid)
        assertEquals(closureUuid, w.transactions.first().lockedClosureUuid)

        // Merge into Room DB, then verify a conflicting unlocked tx inside closed period is ignored!
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
                roomDb = db,
                workerName = "worker_1",
                incomingSettings = w.settings,
                incomingCurrencies = emptyList(),
                incomingTransactions = w.transactions,
                incomingHistories = emptyList(),
                incomingLeaves = emptyList(),
                incomingPieceTypes = emptyList(),
                incomingAccountClosures = w.accountClosures
            )
            assertEquals(1, db.accountClosureDao().getAllClosuresDirect().size)
            assertEquals(1, db.transactionDao().getAllTransactionsDirect().size)

            // Attempt injecting unlocked tx inside already-locked period via merge
            CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
                roomDb = db,
                workerName = "worker_1",
                incomingSettings = null,
                incomingCurrencies = emptyList(),
                incomingTransactions = listOf(
                    Transaction(type = "DRAW", amount = 5_000.0, timestamp = dateMs(2026, 12, 10), clientUuid = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
                ),
                incomingHistories = emptyList(),
                incomingLeaves = emptyList(),
                incomingPieceTypes = emptyList()
            )
            assertEquals("Unlocked tx inside locked period must NOT be injected during merge", 1, db.transactionDao().getAllTransactionsDirect().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun pdfStatementHtml_keepsFullHistoryAcrossClosedPeriods() {
        val cutoffMs = SalaryCalculationEngine.endOfDayMs(dateMs(2026, 12, 15))
        val settings = SalarySettings(
            employeeName = "طارق حسن",
            employeeNumber = 102,
            workMode = "MONTHLY",
            monthlySalary = 300_000.0,
            startWorkDate = dateMs(2026, 12, 1)
        )
        val txs = listOf(
            Transaction(type = "DRAW", amount = 10_000.0, timestamp = dateMs(2026, 12, 5), voiceText = "سحب قبل الإقفال"),
            Transaction(type = "SETTLEMENT", amount = 140_000.0, timestamp = cutoffMs, voiceText = "🔒 إقفال منتصف الشهر", lockedClosureUuid = "cl-1"),
            Transaction(type = "SPENDING", amount = 2_000.0, timestamp = dateMs(2026, 12, 18), voiceText = "صرفية بعد الإقفال")
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(settings, txs, nowMs = dateMs(2026, 12, 20))
        val html = PdfPrintHelper.buildSalaryReportHtml(settings, txs, metrics, nowMs = dateMs(2026, 12, 20))

        assertTrue(html.contains("dir=\"rtl\"") || html.contains("dir='rtl'"))
        assertTrue(html.contains("سحب قبل الإقفال"))
        assertTrue(html.contains("إقفال منتصف الشهر"))
        assertTrue(html.contains("صرفية بعد الإقفال"))
    }

    @Test
    fun migration20to21_addsLockedClosureUuidAndAccountClosuresTable() {
        val dbName = "test_mig_20_21_${System.currentTimeMillis()}.db"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(20) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `amount` REAL NOT NULL, `timestamp` INTEGER NOT NULL, `voiceNotePath` TEXT, `voiceText` TEXT, `pieceName` TEXT, `pieceQuantity` REAL NOT NULL, `pieceUnitPrice` REAL NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL, `withSpending` INTEGER NOT NULL)"
                        )
                        db.execSQL(
                            "INSERT INTO `transactions` (`type`, `amount`, `timestamp`, `pieceQuantity`, `pieceUnitPrice`, `clientUuid`, `updatedAt`, `syncState`, `isDeleted`, `withSpending`) VALUES ('SPENDING', 2000.0, 1700000000000, 0.0, 0.0, 'tx-old-1', 1700000000000, 'SYNCED', 0, 1)"
                        )
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val db = helper.writableDatabase
        AppDatabase.MIGRATION_20_21.migrate(db)

        db.query("SELECT clientUuid, lockedClosureUuid FROM transactions WHERE clientUuid = 'tx-old-1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("tx-old-1", c.getString(0))
            assertTrue(c.isNull(1))
        }
        db.execSQL(
            "INSERT INTO `account_closures` (`clientUuid`, `workerKey`, `periodStartMs`, `periodEndMs`, `netBalanceCarriedForward`, `earnedTotal`, `spendingTotal`, `drawTotal`, `depositTotal`, `absenceDeductionTotal`, `settlementTxUuid`, `note`, `closedByUserId`, `closedAtMs`, `updatedAt`, `syncState`, `isLocked`) " +
                "VALUES ('cl-1', 'default', 1000, 2000, 5000.0, 10000.0, 2000.0, 3000.0, 0.0, 0.0, 'st-1', 'test', 'u1', 2500, 2500, 'PENDING', 1)"
        )
        db.query("SELECT clientUuid, isLocked FROM account_closures WHERE clientUuid = 'cl-1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("cl-1", c.getString(0))
            assertEquals(1, c.getInt(1))
        }
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun phase8_sqlMigration_preservesAllSecurityChecks_andAddsImmutabilityTrigger() {
        val candidates = listOf(
            File("supabase/migrations/20261227_phase8_account_closures.sql"),
            File("../supabase/migrations/20261227_phase8_account_closures.sql")
        )
        val sqlFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Phase 8 SQL migration must exist", sqlFile)
        val executableSql = sqlFile!!.readText().lineSequence()
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")

        val dollarCount = executableSql.split("$$").size - 1
        assertEquals("Dollar-quote delimiters ($$) must be balanced", 0, dollarCount % 2)
        assertFalse("Must NOT reference missing is_profile_owned_by_auth_uid", executableSql.contains("is_profile_owned_by_auth_uid"))
        assertTrue(executableSql.contains("submit_manual_payment_request"))
        assertTrue(executableSql.contains("SPENDING_HISTORY"))
        assertTrue(executableSql.contains("with_spending"))
        assertTrue(executableSql.contains("v_tx_existed"))
        assertTrue(executableSql.contains("work_schedules_json"))
        assertTrue(executableSql.contains("ACCOUNT_CLOSURE"))
        assertTrue(executableSql.contains("locked_closure_uuid"))
        assertTrue(executableSql.contains("trg_prevent_locked_period_tx_mutation"))
        assertTrue(executableSql.contains("close_account_period"))
        assertTrue(executableSql.contains("account_closures ENABLE ROW LEVEL SECURITY"))
    }
}
