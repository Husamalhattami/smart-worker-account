package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.data.AppDatabase
import com.example.data.DailyReportApproval
import com.example.data.CurrencyItem
import com.example.data.LeaveRecord
import com.example.data.PieceType
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.SpendingHistory
import com.example.data.Transaction
import com.example.sync.AccountTier
import com.example.util.CompanySettings
import com.example.util.CompanySettingsStore
import com.example.util.ConfigurableTrialPolicy
import com.example.util.EmployeeRegistryManager
import com.example.util.GuestTrialManager
import com.example.util.PdfPrintHelper
import com.example.viewmodel.SalaryMetrics
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
class Phase345ComprehensiveTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun dailyReportApprovalDao_detectsApprovedDaysInsideAndAfterRangeStart() = kotlinx.coroutines.runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.dailyReportApprovalDao().insertApprovalIfAbsent(
                DailyReportApproval(
                    reportDate = 1_700_000_000_000L,
                    approvedAt = 1_700_086_400_000L,
                    reportSnapshotJson = """{"schemaVersion":1}""",
                    grossEarned = 100.0,
                    deductions = 10.0,
                    netEarned = 90.0,
                    currency = "ريال",
                    workMode = "MONTHLY"
                )
            )
            assertTrue(db.dailyReportApprovalDao().hasApprovalInRange(1_699_900_000_000L, 1_700_100_000_000L))
            assertTrue(db.dailyReportApprovalDao().hasApprovalInRange(1_700_000_000_000L, null))
            assertFalse(db.dailyReportApprovalDao().hasApprovalInRange(1_700_100_000_000L, null))
        } finally {
            db.close()
        }
    }

    @Test
    fun employeeDeletionGuard_readsSoftDeletedRowsAcrossAllOperationalTables() = kotlinx.coroutines.runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            db.transactionDao().insertTransaction(
                Transaction(type = "SPENDING", amount = 10.0, isDeleted = true)
            )
            db.salaryHistoryDao().insertSalaryHistory(
                SalaryHistory(monthlySalary = 1000.0, effectiveStartDate = 1L, isDeleted = true)
            )
            db.spendingHistoryDao().insertSpendingHistory(
                SpendingHistory(dailyAmount = 10.0, effectiveStartDate = 1L, isDeleted = true)
            )
            db.leaveDao().insertLeave(
                LeaveRecord(startDate = 1L, endDate = 2L, isDeleted = true)
            )
            db.pieceTypeDao().insertPieceType(
                PieceType(name = "قطعة مؤرشفة", unitPrice = 5.0, isDeleted = true)
            )

            assertTrue(db.transactionDao().getAllTransactionsDirect().isEmpty())
            assertTrue(db.salaryHistoryDao().getAllSalaryHistoriesDirect().isEmpty())
            assertTrue(db.spendingHistoryDao().getAllSpendingHistoriesDirect().isEmpty())
            assertTrue(db.leaveDao().getAllLeavesDirect().isEmpty())
            assertTrue(db.pieceTypeDao().getAllPieceTypesDirect().isEmpty())

            val linkedCount =
                db.transactionDao().getAllTransactionsIncludingDeletedDirect().size +
                db.salaryHistoryDao().getAllSalaryHistoriesIncludingDeletedDirect().size +
                db.spendingHistoryDao().getAllSpendingHistoriesIncludingDeletedDirect().size +
                db.leaveDao().getAllLeavesIncludingDeletedDirect().size +
                db.pieceTypeDao().getAllPieceTypesIncludingDeletedDirect().size

            assertEquals(5, linkedCount)
            val decision = EmployeeRegistryManager.checkCanDeleteWorker(
                transactionCount = 1,
                salaryHistoryCount = 1,
                spendingHistoryCount = 1,
                leaveCount = 1,
                pieceTypeCount = 1
            )
            assertFalse("Soft-deleted audit records must still block physical worker deletion", decision.canDelete)
            assertEquals(5, decision.totalLinkedRecords)
        } finally {
            db.close()
        }
    }

    @Test
    fun offlineEmployeeNumberAllocation_isSerializedAcrossConcurrentRegistrations() {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val executor = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..24).map { index ->
                Callable {
                    EmployeeRegistryManager.allocateOrGetLockedNumber(
                        prefs = prefs,
                        workerName = "عامل متزامن $index"
                    ).getOrThrow()
                }
            }
            val allocated = executor.invokeAll(tasks).map { it.get() }
            assertEquals("Concurrent local allocations must never issue duplicate employee numbers", 24, allocated.toSet().size)
            assertEquals((101..124).toSet(), allocated.toSet())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun cloudWorkerRename_movesEmployeeNumberMappingWithoutReusingTheNumber() {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val oldNumber = EmployeeRegistryManager.allocateOrGetLockedNumber(
            prefs = prefs,
            workerName = "الاسم القديم"
        ).getOrThrow()
        assertEquals(101, oldNumber)

        EmployeeRegistryManager.mergeExternalRegistryState(
            prefs = prefs,
            externalUsedNumbers = listOf(oldNumber),
            externalNextCounter = oldNumber + 1,
            externalWorkerNumbers = mapOf("الاسم الجديد" to oldNumber)
        )

        val map = EmployeeRegistryManager.readWorkerNumberMap(prefs)
        assertEquals(mapOf("الاسم الجديد" to oldNumber), map)
        assertTrue(EmployeeRegistryManager.readUsedNumbers(prefs).contains(oldNumber))
    }

    @Test
    fun employeeAutoNumbering_startsAt101_preventsDuplicates_neverReusesDeletedOrArchived_andLocksAfterSave() {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)

        assertEquals(101, EmployeeRegistryManager.nextAvailableNumber(prefs))

        val n1 = EmployeeRegistryManager.allocateOrGetLockedNumber(prefs, "أحمد").getOrThrow()
        assertEquals(101, n1)

        // Custom unused number allowed BEFORE save
        val n2 = EmployeeRegistryManager.allocateOrGetLockedNumber(prefs, "علي", requestedNumber = 105).getOrThrow()
        assertEquals(105, n2)

        // Duplicate rejected
        val dupResult = EmployeeRegistryManager.allocateOrGetLockedNumber(prefs, "سالم", requestedNumber = 101)
        assertTrue(dupResult.isFailure)

        // Next auto number advances monotonically past max used (106)
        assertEquals(106, EmployeeRegistryManager.nextAvailableNumber(prefs))
        val n3 = EmployeeRegistryManager.allocateOrGetLockedNumber(prefs, "خالد").getOrThrow()
        assertEquals(106, n3)

        // Deleting/archiving keeps 105 reserved FOREVER
        EmployeeRegistryManager.releaseLiveMappingKeepReserved(prefs, "علي", employeeNumber = 105)
        val reuseResult = EmployeeRegistryManager.allocateOrGetLockedNumber(prefs, "موظف جديد", requestedNumber = 105)
        assertTrue("Deleted/archived employee number 105 must never be reused", reuseResult.isFailure)
        assertEquals(107, EmployeeRegistryManager.nextAvailableNumber(prefs))

        // Locked once saved: attempting to request another number for existing employee returns original locked number
        val lockedAgain = EmployeeRegistryManager.allocateOrGetLockedNumber(
            prefs = prefs,
            workerName = "أحمد",
            requestedNumber = 199,
            existingSavedNumber = 101
        ).getOrThrow()
        assertEquals(101, lockedAgain)
        assertTrue(EmployeeRegistryManager.isNumberLocked(SalarySettings(employeeNumber = 101)))
        assertFalse(EmployeeRegistryManager.isNumberLocked(SalarySettings(employeeNumber = 0)))
    }

    @Test
    fun renameWorker_preservesEmployeeNumberAndDeleteGuardrailBlocksLinkedRecords() {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val n1 = EmployeeRegistryManager.allocateOrGetLockedNumber(prefs, "محمد").getOrThrow()
        assertEquals(101, n1)

        EmployeeRegistryManager.transferNumberOnRename(prefs, "محمد", "محمد صالح", fallbackNumber = 101)
        assertNull(EmployeeRegistryManager.getAssignedNumber(prefs, "محمد"))
        assertEquals(101, EmployeeRegistryManager.getAssignedNumber(prefs, "محمد صالح"))

        // Deletion blocked when ANY operational or financial record exists
        val blockedTx = EmployeeRegistryManager.checkCanDeleteWorker(1, 0, 0, 0, 0)
        assertFalse(blockedTx.canDelete)
        assertTrue(blockedTx.reasonAr.contains("أرشفة"))

        val blockedLeave = EmployeeRegistryManager.checkCanDeleteWorker(0, 0, 0, 1, 0)
        assertFalse(blockedLeave.canDelete)

        val blockedSpendingHist = EmployeeRegistryManager.checkCanDeleteWorker(0, 0, 1, 0, 0)
        assertFalse(blockedSpendingHist.canDelete)

        // Deletion allowed ONLY when 0 linked records exist
        val allowed = EmployeeRegistryManager.checkCanDeleteWorker(0, 0, 0, 0, 0)
        assertTrue(allowed.canDelete)
    }

    @Test
    fun roomMigration_18_to_19_preservesExistingSettingsAndAddsPhase3Columns() {
        val dbName = "test_mig_18_19_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // Create a realistic v18 database
        val v18Helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(18) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `salary_settings` (" +
                                "`id` INTEGER NOT NULL PRIMARY KEY, " +
                                "`monthlySalary` REAL NOT NULL, " +
                                "`startWorkDate` INTEGER NOT NULL, " +
                                "`stopWorkDate` INTEGER, " +
                                "`currency` TEXT NOT NULL, " +
                                "`standardSpendingAmount` REAL NOT NULL, " +
                                "`priorAbsenceCount` INTEGER NOT NULL, " +
                                "`priorSpendingsAmount` REAL NOT NULL, " +
                                "`priorDrawsAmount` REAL NOT NULL, " +
                                "`dailyReminderEnabled` INTEGER NOT NULL, " +
                                "`dailyReminderHour` INTEGER NOT NULL, " +
                                "`dailyReminderMinute` INTEGER NOT NULL, " +
                                "`employeeName` TEXT NOT NULL, " +
                                "`voiceEnabled` INTEGER NOT NULL, " +
                                "`openingBalance` REAL NOT NULL, " +
                                "`securityEnabled` INTEGER NOT NULL, " +
                                "`securityPin` TEXT NOT NULL, " +
                                "`biometricEnabled` INTEGER NOT NULL, " +
                                "`autoAddDailySpending` INTEGER NOT NULL, " +
                                "`isSpendingDeductedFromSalary` INTEGER NOT NULL, " +
                                "`isWorkPaused` INTEGER NOT NULL, " +
                                "`themeMode` TEXT NOT NULL, " +
                                "`appLanguage` TEXT NOT NULL, " +
                                "`workMode` TEXT NOT NULL, " +
                                "`updatedAt` INTEGER NOT NULL, " +
                                "`syncState` TEXT NOT NULL)"
                        )
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `transactions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `amount` REAL NOT NULL, `timestamp` INTEGER NOT NULL, `voiceNotePath` TEXT, `voiceText` TEXT, `pieceName` TEXT, `pieceQuantity` REAL NOT NULL, `pieceUnitPrice` REAL NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL, `withSpending` INTEGER NOT NULL)"
                        )
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_clientUuid` ON `transactions` (`clientUuid`)")
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `currencies` (`id` TEXT NOT NULL PRIMARY KEY, `name` TEXT NOT NULL, `symbol` TEXT NOT NULL, `flag` TEXT NOT NULL, `isCustom` INTEGER NOT NULL)"
                        )
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `salary_histories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `monthlySalary` REAL NOT NULL, `dailyRate` REAL NOT NULL, `effectiveStartDate` INTEGER NOT NULL, `note` TEXT NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
                        )
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_salary_histories_clientUuid` ON `salary_histories` (`clientUuid`)")
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `spending_histories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `dailyAmount` REAL NOT NULL, `effectiveStartDate` INTEGER NOT NULL, `note` TEXT NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
                        )
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_spending_histories_clientUuid` ON `spending_histories` (`clientUuid`)")
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `leave_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startDate` INTEGER NOT NULL, `endDate` INTEGER, `reason` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
                        )
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_leave_records_clientUuid` ON `leave_records` (`clientUuid`)")
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `piece_types` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `unitPrice` REAL NOT NULL, `createdAt` INTEGER NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
                        )
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_piece_types_clientUuid` ON `piece_types` (`clientUuid`)")
                        db.execSQL(
                            "INSERT INTO salary_settings VALUES (1, 180000.0, 1700000000000, NULL, 'ريال يمني', 2500.0, 0, 0.0, 0.0, 1, 5, 0, 'عامل قديم', 1, 5000.0, 0, '', 0, 0, 1, 0, 'SYSTEM', 'ar', 'MONTHLY', 1700000000000, 'SYNCED')"
                        )
                    }

                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        v18Helper.writableDatabase.close()

        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_18_19, AppDatabase.MIGRATION_19_20, AppDatabase.MIGRATION_20_21)
            .allowMainThreadQueries()
            .build()
        try {
            val loaded = kotlinx.coroutines.runBlocking { migrated.salaryDao().getSalarySettingsDirect() }
            assertNotNull(loaded)
            assertEquals("عامل قديم", loaded!!.employeeName)
            assertEquals(180000.0, loaded.monthlySalary, 0.001)
            assertEquals(5000.0, loaded.openingBalance, 0.001)
            assertEquals(0, loaded.employeeNumber)
            assertEquals("", loaded.contactPhone)
            assertEquals("", loaded.contactEmail)
            assertNull(loaded.dailyApprovalStartDate)
            assertEquals("", loaded.employeeNotes)
        } finally {
            migrated.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun pdfStatement_showsFullHistoryBeforeAndAfterSettlement_employeeNumber_dedupesRows_andExcludesNoSpendingAbsence() {
        val day1 = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 1, 10, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val day5 = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 5, 10, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val day10 = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 10, 10, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val day12 = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 12, 10, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val nowMs = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 15, 12, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

        // Simulate settings whose startWorkDate was shifted forward by a settlement on Nov 10
        val settings = SalarySettings(
            employeeName = "سعيد أحمد",
            employeeNumber = 104,
            monthlySalary = 150000.0,
            startWorkDate = day10,
            currency = "ريال يمني"
        )
        val duplicateUuid = "tx-dup-uuid-001"
        val txs = listOf(
            Transaction(id = 1, type = "DRAW", amount = 3000.0, timestamp = day1, voiceText = "سلفة قبل التصفية", clientUuid = duplicateUuid),
            Transaction(id = 2, type = "DRAW", amount = 3000.0, timestamp = day1, voiceText = "سلفة قبل التصفية", clientUuid = duplicateUuid),
            Transaction(id = 3, type = "ABSENCE", amount = 12.0, timestamp = day5, voiceText = "غياب إداري بدون صرفية", withSpending = false, clientUuid = "tx-no-spend"),
            Transaction(id = 4, type = "SETTLEMENT", amount = 12000.0, timestamp = day10, voiceText = "تصفية منتصف الشهر", clientUuid = "tx-settle"),
            Transaction(id = 5, type = "SPENDING", amount = 2000.0, timestamp = day12, voiceText = "صرفية بعد التصفية", clientUuid = "tx-post-spend")
        )

        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = SalaryMetrics(),
            startDateFilter = null, // Full statement from very first day of work
            endDateFilter = nowMs,
            balanceDisplayMode = "AFTER_EACH_TX",
            transactionTypeFilter = "ALL",
            nowMs = nowMs,
            companyName = "مؤسسة الأفق للتجارة",
            companyContact = "777000111"
        )

        assertTrue("HTML must be RTL Arabic", html.contains("""dir="rtl""""))
        assertTrue("Must show employee number #104", html.contains("#104") && html.contains("104"))
        assertTrue("Must show company header in enterprise mode", html.contains("مؤسسة الأفق للتجارة"))
        assertTrue("Must include pre-settlement transaction", html.contains("سلفة قبل التصفية"))
        assertTrue("Must include settlement transaction", html.contains("تصفية منتصف الشهر"))
        assertTrue("Must include post-settlement transaction", html.contains("صرفية بعد التصفية"))
        assertFalse("Must exclude no-spending absence from financial statement", html.contains("غياب إداري بدون صرفية"))
        // Duplicate UUID must render ONLY ONCE
        val occurrences = Regex("سلفة قبل التصفية").findAll(html).count()
        assertEquals("Duplicate clientUuid transaction must appear only once", 1, occurrences)
        // First work day date must be Nov 1, NOT Nov 10 settlement date
        assertTrue("Full statement header must start from 2026/11/01", html.contains("2026/11/01"))
    }

    @Test
    fun backupCodec_roundTripsEmployeeMetadata_usedNumbers_andCompanySettings() {
        val company = CompanySettings(
            companyName = "شركة النخبة",
            workStartTime = "07:30",
            workEndTime = "16:30",
            workDaysPerWeek = 5,
            dailyShiftHours = 8,
            phone = "0123456",
            address = "صنعاء"
        )
        val payload = GzipJsonBackupPayload(
            createdAtMs = 1_700_000_000_000L,
            activeUser = "سالم",
            registeredUsers = listOf("سالم"),
            workers = listOf(
                GzipJsonWorkerPayload(
                    workerName = "سالم",
                    employeeName = "سالم",
                    settings = SalarySettings(
                        employeeName = "سالم",
                        employeeNumber = 108,
                        contactPhone = "771122334",
                        contactEmail = "salem@example.com",
                        employeeNotes = "موظف دوام كامل"
                    ),
                    transactions = emptyList(),
                    salaryHistories = emptyList(),
                    leaves = emptyList(),
                    pieceTypes = emptyList(),
                    currencies = listOf(CurrencyItem("YER", "ريال يمني", "ر.ي"))
                )
            ),
            usedEmployeeNumbers = listOf(101, 102, 108),
            nextEmployeeNumber = 109,
            companySettingsJson = company.toJson().toString()
        )

        val gz = CompressedJsonBackupCodec.encodeToGzipBytes(payload)
        val decoded = CompressedJsonBackupCodec.decodeFromJson(CompressedJsonBackupCodec.decompressGzipToJson(gz))

        assertEquals(108, decoded.workers.first().settings.employeeNumber)
        assertEquals("771122334", decoded.workers.first().settings.contactPhone)
        assertEquals("salem@example.com", decoded.workers.first().settings.contactEmail)
        assertEquals("موظف دوام كامل", decoded.workers.first().settings.employeeNotes)
        assertEquals(listOf(101, 102, 108), decoded.usedEmployeeNumbers)
        assertEquals(109, decoded.nextEmployeeNumber)
        val restoredCompany = CompanySettings.fromJson(org.json.JSONObject(decoded.companySettingsJson!!))
        assertEquals("شركة النخبة", restoredCompany.companyName)
        assertEquals("07:30", restoredCompany.workStartTime)
    }

    @Test
    fun guestTrial_supportsConfigurableLimits_individual1_enterprise3_expiration_antiReTrial_andIdempotentMigration() {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val customPolicy = ConfigurableTrialPolicy(
            individualMaxWorkers = 1,
            enterpriseMaxWorkers = 3,
            trialDurationDays = 5,
            trialOperationsLimit = 4
        )
        GuestTrialManager.savePolicy(prefs, customPolicy)

        // Start Enterprise guest trial without login
        val startMs = 1_700_000_000_000L
        val hash = GuestTrialManager.sha256Hex("device-test-1")
        val started = GuestTrialManager.startGuestTrial(prefs, AccountTier.ENTERPRISE, hash, startMs)
        assertTrue(started.isSuccess)
        assertTrue(GuestTrialManager.canCreateWorkerInTrial(prefs, 0))
        assertTrue(GuestTrialManager.canCreateWorkerInTrial(prefs, 2))
        assertFalse("Enterprise trial limit (3 workers) must block 4th worker", GuestTrialManager.canCreateWorkerInTrial(prefs, 3))

        // Record operations until configurable limit (4) is reached -> expired
        repeat(4) { GuestTrialManager.recordGuestOperation(prefs) }
        val stateAfterOps = GuestTrialManager.loadState(prefs)
        assertTrue(stateAfterOps.isExpired(startMs + 1000L, customPolicy))

        // Migrate guest trial once to authenticated user (idempotent!)
        assertTrue(GuestTrialManager.markMigratedToUser(prefs, "auth-uid-999"))
        assertFalse(GuestTrialManager.markMigratedToUser(prefs, "auth-uid-999"))

        // Re-trial attempt on the SAME install hash MUST be rejected
        val retry = GuestTrialManager.startGuestTrial(prefs, AccountTier.INDIVIDUAL, hash, startMs + 10_000L)
        assertTrue("Re-trial on consumed install hash must be blocked", retry.isFailure)

        // Individual limit check on separate install
        val indPrefs = context.getSharedPreferences("salary_ind_test", Context.MODE_PRIVATE)
        indPrefs.edit().clear().commit()
        GuestTrialManager.savePolicy(indPrefs, customPolicy)
        val indHash = GuestTrialManager.sha256Hex("device-test-2")
        assertTrue(GuestTrialManager.startGuestTrial(indPrefs, AccountTier.INDIVIDUAL, indHash, startMs).isSuccess)
        assertTrue(GuestTrialManager.canCreateWorkerInTrial(indPrefs, 0))
        assertFalse("Individual trial limit (1 worker) must block 2nd worker", GuestTrialManager.canCreateWorkerInTrial(indPrefs, 1))

        // Company settings are persisted independently
        CompanySettingsStore.save(prefs, CompanySettings(companyName = "مصنع النور", dailyShiftHours = 9))
        assertEquals("مصنع النور", CompanySettingsStore.load(prefs).companyName)
        assertEquals(9, CompanySettingsStore.load(prefs).dailyShiftHours)
    }

    @Test
    fun supabaseMigrations_preserveAllSecurityChecks_andAvoidMissingHelpers() {
        val phase2File = File("../supabase/migrations/20261224_phase2_spending_histories.sql")
            .takeIf { it.exists() } ?: File("supabase/migrations/20261224_phase2_spending_histories.sql")
        val phase345File = File("../supabase/migrations/20261225_phases3_4_5_employees_company_trial.sql")
            .takeIf { it.exists() } ?: File("supabase/migrations/20261225_phases3_4_5_employees_company_trial.sql")

        assertTrue("Phase 2 migration must exist", phase2File.exists())
        assertTrue("Phases 3-5 migration must exist", phase345File.exists())

        val phase2Sql = phase2File.readText()
        val phase345Sql = phase345File.readText()

        // Ensure Phase 2 preserves PAYMENT_REQUEST delegation and never calls missing helper
        assertTrue(phase2Sql.contains("submit_manual_payment_request"))
        assertFalse(phase2Sql.contains("INSERT INTO public.payments"))
        assertFalse(phase2Sql.contains("is_profile_owned_by_auth_uid"))
        assertTrue(phase2Sql.contains("SPENDING_HISTORY"))
        assertTrue(phase2Sql.contains("with_spending"))

        // Ensure Phases 3-5 SQL enforces unique employee numbers, company RLS, configurable trial & balanced $$
        assertTrue(phase345Sql.contains("idx_worker_accounts_unique_emp_number"))
        assertTrue(phase345Sql.contains("prevent_employee_number_change"))
        assertTrue(phase345Sql.contains("public.company_settings"))
        assertTrue(phase345Sql.contains("public.trial_install_registry"))
        assertTrue(phase345Sql.contains("individual_max_workers"))
        assertTrue(phase345Sql.contains("enterprise_max_workers"))
        assertFalse(phase345Sql.contains("is_profile_owned_by_auth_uid("))
        val dollarQuotesCount = Regex("\\$\\$").findAll(phase345Sql).count()
        assertEquals("Dollar-quote delimiters must be balanced", 0, dollarQuotesCount % 2)
    }
}
