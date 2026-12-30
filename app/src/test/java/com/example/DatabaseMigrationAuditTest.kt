package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.backup.BackupManager
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.backup.LegacyImportOutcome
import com.example.data.AccountClosureEntity
import com.example.data.AppDatabase
import com.example.data.CurrencyItem
import com.example.data.LeaveRecord
import com.example.data.PieceType
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.SpendingHistory
import com.example.data.Transaction
import com.example.data.WeeklyWorkScheduleEntity
import com.example.sync.AccountTier
import com.example.sync.CachedPlanEntity
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.util.AccountClosure
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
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
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseMigrationAuditTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.databaseList()
            .filterNot { it.startsWith("androidx.work") }
            .forEach { context.deleteDatabase(it) }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.databaseList()
            .filterNot { it.startsWith("androidx.work") }
            .forEach { context.deleteDatabase(it) }
    }

    private fun resolveSchemaFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: throw IllegalStateException("Schema file not found: $relativePath (cwd=${File(".").absolutePath})")
    }

    private fun loadSchemaJson(dbClassName: String, version: Int): JSONObject {
        val file = resolveSchemaFile("schemas/$dbClassName/$version.json")
        return JSONObject(file.readText(Charsets.UTF_8))
    }

    private fun createSqliteFromExportedSchema(dbFile: File, schemaJson: JSONObject): SQLiteDatabase {
        if (dbFile.exists()) dbFile.delete()
        dbFile.parentFile?.mkdirs()
        val sqlite = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        val dbObj = schemaJson.getJSONObject("database")
        val entities = dbObj.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val tableName = entity.getString("tableName")
            val createSql = entity.getString("createSql").replace("\${TABLE_NAME}", tableName)
            sqlite.execSQL(createSql)
            val indices = entity.optJSONArray("indices")
            if (indices != null) {
                for (j in 0 until indices.length()) {
                    val idxSql = indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", tableName)
                    sqlite.execSQL(idxSql)
                }
            }
        }
        val setupQueries = dbObj.optJSONArray("setupQueries")
        if (setupQueries != null) {
            for (i in 0 until setupQueries.length()) {
                sqlite.execSQL(setupQueries.getString(i))
            }
        }
        sqlite.version = dbObj.getInt("version")
        return sqlite
    }

    private fun assertIntegrityOk(sqlite: android.database.sqlite.SQLiteDatabase) {
        sqlite.rawQuery("PRAGMA integrity_check", null).use { c ->
            assertTrue("integrity_check should return a row", c.moveToFirst())
            assertEquals("ok", c.getString(0))
        }
    }

    private fun readIdentityHash(dbFile: File): String {
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { sqlite ->
            sqlite.rawQuery("SELECT identity_hash FROM room_master_table WHERE id = 42 LIMIT 1", null).use { c ->
                assertTrue("room_master_table hash should exist", c.moveToFirst())
                return c.getString(0)
            }
        }
    }

    private fun tableIndexNames(sqlite: android.database.sqlite.SQLiteDatabase, table: String): Set<String> {
        val names = mutableSetOf<String>()
        sqlite.rawQuery("PRAGMA index_list(`$table`)", null).use { c ->
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) {
                if (nameIdx >= 0) names.add(c.getString(nameIdx))
            }
        }
        return names
    }

    @Test
    fun appDatabase_migratesDirectlyFrom20To21_preservingAllTablesAndBalances() = runTest {
        val dbName = "audit_app_v20_to_v21.db"
        val dbFile = context.getDatabasePath(dbName)
        val schema20 = loadSchemaJson("com.example.data.AppDatabase", 20)
        val sqlite = createSqliteFromExportedSchema(dbFile, schema20)

        // Seed realistic records across ALL 8 tables in v20
        sqlite.execSQL(
            """
            INSERT INTO salary_settings (
                id, monthlySalary, startWorkDate, stopWorkDate, currency, standardSpendingAmount,
                priorAbsenceCount, priorSpendingsAmount, priorDrawsAmount, dailyReminderEnabled,
                dailyReminderHour, dailyReminderMinute, employeeName, voiceEnabled, openingBalance,
                securityEnabled, securityPin, biometricEnabled, autoAddDailySpending,
                isSpendingDeductedFromSalary, isWorkPaused, themeMode, appLanguage, workMode,
                employeeNumber, contactPhone, contactEmail, employeeNotes, updatedAt, syncState
            ) VALUES (
                1, 180000.0, 1759276800000, NULL, 'ريال يمني', 2500.0,
                1, 5000.0, 10000.0, 1,
                6, 30, 'خالد المعمري', 0, 25000.0,
                0, '', 0, 0,
                1, 0, 'SYSTEM', 'ar', 'MONTHLY',
                105, '777555444', 'khaled@example.com', 'موظف وردية أولى', 1760000000000, 'SYNCED'
            )
            """.trimIndent()
        )
        sqlite.execSQL("INSERT INTO currencies VALUES ('YER', 'ريال يمني', 'ر.ي', '🇾🇪', 0)")
        sqlite.execSQL("INSERT INTO currencies VALUES ('SAR', 'ريال سعودي', 'ر.س', '🇸🇦', 0)")

        sqlite.execSQL(
            """
            INSERT INTO transactions (
                id, type, amount, timestamp, voiceNotePath, voiceText, pieceName, pieceQuantity,
                pieceUnitPrice, clientUuid, updatedAt, syncState, isDeleted, withSpending
            ) VALUES
                (1, 'SPENDING', 2500.0, 1759363200000, NULL, 'صرفة يومية', NULL, 0.0, 0.0, 'tx-sp-1', 1759363200000, 'SYNCED', 0, 1),
                (2, 'DRAW', 15000.0, 1759449600000, NULL, 'سحبية نقدية', NULL, 0.0, 0.0, 'tx-dr-1', 1759449600000, 'SYNCED', 0, 1),
                (3, 'DEPOSIT', 8000.0, 1759536000000, NULL, 'دفعة للحساب', NULL, 0.0, 0.0, 'tx-dp-1', 1759536000000, 'SYNCED', 0, 1),
                (4, 'ABSENCE', 1.0, 1759622400000, NULL, 'غياب بدون صرفة', NULL, 0.0, 0.0, 'tx-ab-1', 1759622400000, 'PENDING', 0, 0),
                (5, 'ABSENCE', 0.5, 1759708800000, NULL, 'نصف يوم مع صرفة', NULL, 0.0, 0.0, 'tx-ab-2', 1759708800000, 'PENDING', 0, 1),
                (6, 'PIECE_WORK', 12000.0, 1759795200000, NULL, 'إنتاج قطع', 'قطعة أ', 6.0, 2000.0, 'tx-pw-1', 1759795200000, 'SYNCED', 0, 1)
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO salary_histories (id, monthlySalary, dailyRate, effectiveStartDate, note, clientUuid, updatedAt, syncState, isDeleted)
            VALUES (1, 150000.0, 5000.0, 1759276800000, 'راتب ابتدائي', 'sh-1', 1759276800000, 'SYNCED', 0),
                   (2, 180000.0, 6000.0, 1759881600000, 'زيادة سنوية', 'sh-2', 1759881600000, 'PENDING', 0)
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO spending_histories (id, dailyAmount, effectiveStartDate, note, clientUuid, updatedAt, syncState, isDeleted)
            VALUES (1, 2000.0, 1759276800000, 'صرفة سابقة', 'sph-1', 1759276800000, 'SYNCED', 0),
                   (2, 2500.0, 1759881600000, 'صرفة محدثة', 'sph-2', 1759881600000, 'PENDING', 0)
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO leave_records (id, startDate, endDate, reason, createdAt, clientUuid, updatedAt, syncState, isDeleted)
            VALUES (1, 1759968000000, 1760054400000, 'إجازة عائلية', 1759968000000, 'lv-1', 1759968000000, 'SYNCED', 0)
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO piece_types (id, name, unitPrice, createdAt, clientUuid, updatedAt, syncState, isDeleted)
            VALUES (1, 'قطعة أ', 2000.0, 1759276800000, 'pt-1', 1759276800000, 'SYNCED', 0)
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO weekly_work_schedules (id, name, hoursPerDay, daysOfWeekCsv, isActive, clientUuid, updatedAt, syncState, isDeleted)
            VALUES (1, 'دوام المصنع', 10.0, '7,1,2,3,4', 1, 'ws-1', 1759276800000, 'PENDING', 0)
            """.trimIndent()
        )
        sqlite.close()

        val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()

        // Trigger migration and Room schema validation
        assertEquals(21, upgraded.openHelper.readableDatabase.version)

        val settings = upgraded.salaryDao().getSalarySettingsDirect()!!
        assertEquals("خالد المعمري", settings.employeeName)
        assertEquals(180000.0, settings.monthlySalary, 0.001)
        assertEquals(25000.0, settings.openingBalance, 0.001)
        assertEquals(105, settings.employeeNumber)
        assertEquals("777555444", settings.contactPhone)
        assertEquals("khaled@example.com", settings.contactEmail)
        assertEquals("موظف وردية أولى", settings.employeeNotes)
        assertEquals(1, settings.priorAbsenceCount)
        assertEquals(5000.0, settings.priorSpendingsAmount, 0.001)
        assertEquals(10000.0, settings.priorDrawsAmount, 0.001)

        val txs = upgraded.transactionDao().getAllTransactionsDirect()
        assertEquals(6, txs.size)
        txs.forEach { assertNull("Existing v20 tx must keep lockedClosureUuid=null", it.lockedClosureUuid) }
        val absNoSp = txs.first { it.clientUuid == "tx-ab-1" }
        assertFalse(absNoSp.withSpending)
        assertEquals(1.0, absNoSp.amount, 0.001)
        val absWithSp = txs.first { it.clientUuid == "tx-ab-2" }
        assertTrue(absWithSp.withSpending)
        assertEquals(0.5, absWithSp.amount, 0.001)
        val pieceTx = txs.first { it.clientUuid == "tx-pw-1" }
        assertEquals(12000.0, pieceTx.amount, 0.001)
        assertEquals("قطعة أ", pieceTx.pieceName)
        assertEquals(6.0, pieceTx.pieceQuantity, 0.001)

        assertEquals(2, upgraded.currencyDao().getAllCurrenciesDirect().size)
        assertEquals(2, upgraded.salaryHistoryDao().getAllSalaryHistoriesDirect().size)
        assertEquals(2, upgraded.spendingHistoryDao().getAllSpendingHistoriesDirect().size)
        assertEquals(1, upgraded.leaveDao().getAllLeavesDirect().size)
        assertEquals(1, upgraded.pieceTypeDao().getAllPieceTypesDirect().size)
        assertEquals(1, upgraded.weeklyWorkScheduleDao().getAllSchedulesDirect().size)
        assertEquals("دوام المصنع", upgraded.weeklyWorkScheduleDao().getAllSchedulesDirect().first().name)

        // Verify new account_closures table & both indices work cleanly
        assertTrue(upgraded.accountClosureDao().getAllClosuresDirect().isEmpty())
        val insertedClosure = AccountClosureEntity(
            clientUuid = "closure-audit-1",
            workerKey = "خالد المعمري",
            periodStartMs = 1759276800000L,
            periodEndMs = 1761868800000L,
            netBalanceCarriedForward = 192500.0,
            earnedTotal = 180000.0,
            spendingTotal = 2500.0,
            drawTotal = 15000.0,
            depositTotal = 8000.0,
            absenceDeductionTotal = 6000.0,
            settlementTxUuid = "closure-audit-1",
            note = "إقفال اختبار",
            closedByUserId = "uid-1",
            closedAtMs = 1761868900000L,
            updatedAt = 1761868900000L,
            syncState = "PENDING",
            isLocked = true
        )
        upgraded.accountClosureDao().insertIfAbsent(insertedClosure)
        val closures = upgraded.accountClosureDao().getAllClosuresDirect()
        assertEquals(1, closures.size)
        assertEquals(192500.0, closures.first().netBalanceCarriedForward, 0.001)

        upgraded.close()
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { raw ->
            assertIntegrityOk(raw)
            val idxNames = tableIndexNames(raw, "account_closures")
            assertTrue("Missing unique index on clientUuid: $idxNames", idxNames.contains("index_account_closures_clientUuid"))
            assertTrue("Missing composite index on (workerKey, periodEndMs): $idxNames", idxNames.contains("index_account_closures_workerKey_periodEndMs"))
        }
        val schema21Hash = loadSchemaJson("com.example.data.AppDatabase", 21).getJSONObject("database").getString("identityHash")
        assertEquals(schema21Hash, readIdentityHash(dbFile))
    }

    @Test
    fun syncDatabase_migratesDirectlyFrom5To6_preservingAccountSyncAndPayments() = runTest {
        val dbName = "audit_sync_v5_to_v6.db"
        val dbFile = context.getDatabasePath(dbName)
        val schema5 = loadSchemaJson("com.example.sync.SyncDatabase", 5)
        val sqlite = createSqliteFromExportedSchema(dbFile, schema5)

        sqlite.execSQL(
            """
            INSERT INTO local_account (
                id, localUserId, supabaseUserId, deviceId, displayName, contactInfo, email, phone,
                accountStatus, trialStartedAt, trialEndsAt, accessUntil, trialOperationsLimit,
                trialOperationsUsed, graceDays, graceUntil, adminNote, supportContact,
                adminWhatsappNumber, transferInstructions, activePlanName, canWrite,
                serverTimeOffsetMs, isAuthenticatedUser, isAdmin, lastSyncAt, lastServerVerifiedAt,
                lastElapsedRealtimeMs, appVersion, accountLinked, initialBackfillDone, createdAt
            ) VALUES (
                1, 'loc-v5', 'sb-v5-uid', 'dev-v5', 'أحمد الحداد', 'ahmed@example.com', 'ahmed@example.com', '777123456',
                'ACTIVE', 1759000000000, 1760296000000, 1765000000000, 20,
                14, 3, 1765259200000, 'ملاحظة', '777000111',
                '967778383570', 'تعليمات التحويل', 'باقة شهرية', 1,
                1500, 1, 0, 1760100000000, 1760100000000,
                99000, '1.4.0', 1, 1, 1759000000000
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO install_events_local VALUES (
                'inst-1', 'loc-v5', 'dev-v5', '1.4.0', 14, 1, 1759000000000, 1, 1759000050000
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO sync_queue (
                id, eventId, entityType, operation, localEntityKey, payloadJson, status,
                retryCount, nextRetryAt, lastError, createdAt, syncedAt
            ) VALUES (
                1, 'evt-pending-1', 'TRANSACTION', 'UPSERT', 'tx-99', '{"amount":5000}', 'PENDING',
                2, 1760200000000, 'timeout', 1760190000000, NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO cached_subscription_plans VALUES (
                'plan-1', 'monthly_ind', 'خطة فردية', 'وصف قديم', 'MONTHLY', 5000.0, 'YER',
                'ريال يمني', 'ر.ي', 30, 0.0
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO cached_payments VALUES (
                'pay-1', 'pay-uuid-1', 'خطة فردية', 'MONTHLY', 5000.0, 'YER',
                'ريال يمني', 'ر.ي', 'PENDING_REVIEW', 'BANK_TRANSFER', 'REF-7788',
                'حوالة عبر الكريمي', NULL, 1760150000000, '', 0
            )
            """.trimIndent()
        )
        sqlite.close()

        val upgraded = Room.databaseBuilder(context, SyncDatabase::class.java, dbName)
            .addMigrations(
                SyncDatabase.MIGRATION_1_2,
                SyncDatabase.MIGRATION_2_3,
                SyncDatabase.MIGRATION_3_4,
                SyncDatabase.MIGRATION_4_5,
                SyncDatabase.MIGRATION_5_6,

                SyncDatabase.MIGRATION_6_7
            )
            .allowMainThreadQueries()
            .build()

        assertEquals(7, upgraded.openHelper.readableDatabase.version)

        val acc = upgraded.syncDao().getAccountDirect()!!
        assertEquals("sb-v5-uid", acc.supabaseUserId)
        assertEquals("أحمد الحداد", acc.displayName)
        assertEquals("ahmed@example.com", acc.email)
        assertEquals("777123456", acc.phone)
        assertEquals(14, acc.trialOperationsUsed)
        assertEquals("ACTIVE", acc.accountStatus)
        assertEquals(AccountTier.INDIVIDUAL, acc.accountTier)
        assertEquals(1, acc.maxWorkers)

        assertNotNull(upgraded.syncDao().getFirstInstallEvent())
        val pending = upgraded.syncDao().getAllQueueItemsDirect()
        assertEquals(1, pending.size)
        assertEquals("evt-pending-1", pending.first().eventId)
        assertEquals("{\"amount\":5000}", pending.first().payloadJson)

        val plans = upgraded.syncDao().getPlansDirect()
        assertEquals(1, plans.size)
        assertEquals(AccountTier.INDIVIDUAL, plans.first().accountTier)
        assertEquals(1, plans.first().maxWorkers)
        assertNull(plans.first().operationsLimit)
        assertEquals("", plans.first().features)

        // Verify new v6 columns are writable
        upgraded.syncDao().upsertPlans(
            listOf(
                CachedPlanEntity(
                    id = "plan-ent",
                    code = "ent_10",
                    name = "خطة المؤسسة",
                    description = "10 عمال",
                    billingPeriod = "MONTHLY",
                    price = 25000.0,
                    currency = "YER",
                    currencyName = "ريال يمني",
                    currencySymbol = "ر.ي",
                    durationDays = 30,
                    discountPercent = 10.0,
                    accountTier = AccountTier.ENTERPRISE,
                    maxWorkers = 10,
                    operationsLimit = 5000,
                    features = "shifts,reports"
                )
            )
        )
        assertEquals(2, upgraded.syncDao().getPlansDirect().size)

        val payments = upgraded.syncDao().getPaymentsDirect()
        assertEquals(1, payments.size)
        assertEquals("REF-7788", payments.first().transferReference)
        assertFalse(payments.first().isSyncedToServer)

        upgraded.close()
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { assertIntegrityOk(it) }
        val schema6Hash = loadSchemaJson("com.example.sync.SyncDatabase", 7).getJSONObject("database").getString("identityHash")
        assertEquals(schema6Hash, readIdentityHash(dbFile))
    }

    @Test
    fun exportedSchemas_matchLiveRoomVersionsEntitiesAndIdentityHashes() {
        val appSchema21 = loadSchemaJson("com.example.data.AppDatabase", 21).getJSONObject("database")
        assertEquals(21, appSchema21.getInt("version"))
        assertEquals(9, appSchema21.getJSONArray("entities").length())

        val syncSchema7 = loadSchemaJson("com.example.sync.SyncDatabase", 7).getJSONObject("database")
        assertEquals(7, syncSchema7.getInt("version"))
        assertEquals(5, syncSchema7.getJSONArray("entities").length())

        val appDbName = "audit_fresh_app_v21.db"
        val appDb = Room.databaseBuilder(context, AppDatabase::class.java, appDbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        assertEquals(21, appDb.openHelper.readableDatabase.version)
        appDb.close()
        assertEquals(appSchema21.getString("identityHash"), readIdentityHash(context.getDatabasePath(appDbName)))

        val syncDbName = "audit_fresh_sync_v6.db"
        val syncDb = Room.databaseBuilder(context, SyncDatabase::class.java, syncDbName)
            .addMigrations(
                SyncDatabase.MIGRATION_1_2,
                SyncDatabase.MIGRATION_2_3,
                SyncDatabase.MIGRATION_3_4,
                SyncDatabase.MIGRATION_4_5,
                SyncDatabase.MIGRATION_5_6,

                SyncDatabase.MIGRATION_6_7
            )
            .allowMainThreadQueries()
            .build()
        assertEquals(7, syncDb.openHelper.readableDatabase.version)
        syncDb.close()
        assertEquals(syncSchema7.getString("identityHash"), readIdentityHash(context.getDatabasePath(syncDbName)))
    }

    @Test
    fun migrations_20to21_and_5to6_areIdempotentOnAlreadyUpgradedDatabases() = runTest {
        val appDbName = "audit_idemp_app.db"
        val appDb = Room.databaseBuilder(context, AppDatabase::class.java, appDbName)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        appDb.transactionDao().insertTransaction(
            Transaction(type = "DRAW", amount = 4500.0, clientUuid = "idemp-tx-1", lockedClosureUuid = "cl-1")
        )
        val rawApp = appDb.openHelper.writableDatabase
        AppDatabase.MIGRATION_20_21.migrate(rawApp)
        AppDatabase.MIGRATION_20_21.migrate(rawApp)
        val txs = appDb.transactionDao().getAllTransactionsDirect()
        assertEquals(1, txs.size)
        assertEquals("cl-1", txs.first().lockedClosureUuid)
        appDb.close()

        val syncDbName = "audit_idemp_sync.db"
        val syncDb = Room.databaseBuilder(context, SyncDatabase::class.java, syncDbName)
            .addMigrations(
                SyncDatabase.MIGRATION_1_2,
                SyncDatabase.MIGRATION_2_3,
                SyncDatabase.MIGRATION_3_4,
                SyncDatabase.MIGRATION_4_5,
                SyncDatabase.MIGRATION_5_6,

                SyncDatabase.MIGRATION_6_7
            )
            .allowMainThreadQueries()
            .build()
        val rawSync = syncDb.openHelper.writableDatabase
        SyncDatabase.MIGRATION_5_6.migrate(rawSync)
        SyncDatabase.MIGRATION_5_6.migrate(rawSync)
        SyncDatabase.MIGRATION_6_7.migrate(rawSync)
        SyncDatabase.MIGRATION_6_7.migrate(rawSync)
        assertEquals(7, rawSync.version)
        syncDb.close()
    }

    @Test
    fun appDatabase_migratesLegacyV16AndV17SchemasAllTheWayToV21() = runTest {
        for (sourceVersion in listOf(16, 17)) {
            val dbName = "audit_app_v${sourceVersion}_to_v21.db"
            val dbFile = context.getDatabasePath(dbName)
            val schema = loadSchemaJson("com.example.data.AppDatabase", sourceVersion)
            val sqlite = createSqliteFromExportedSchema(dbFile, schema)

            sqlite.execSQL(
                """
                INSERT INTO salary_settings (
                    id, monthlySalary, startWorkDate, stopWorkDate, currency, standardSpendingAmount,
                    priorAbsenceCount, priorSpendingsAmount, priorDrawsAmount, dailyReminderEnabled,
                    dailyReminderHour, dailyReminderMinute, employeeName, voiceEnabled, openingBalance,
                    securityEnabled, securityPin, biometricEnabled, autoAddDailySpending,
                    isSpendingDeductedFromSalary, isWorkPaused, themeMode, appLanguage, workMode,
                    updatedAt, syncState
                ) VALUES (
                    1, 160000.0, 1750000000000, NULL, 'ريال يمني', 2000.0,
                    2, 4000.0, 8000.0, 1, 5, 0, 'عامل_نسخة_$sourceVersion', 0, 12000.0,
                    0, '', 0, 0, 1, 0, 'SYSTEM', 'ar', 'MONTHLY', 1750000000000, 'SYNCED'
                )
                """.trimIndent()
            )
            if (sourceVersion == 16) {
                sqlite.execSQL(
                    "INSERT INTO transactions (id, type, amount, timestamp, voiceNotePath, voiceText, pieceName, pieceQuantity, pieceUnitPrice, clientUuid, updatedAt, syncState, isDeleted) " +
                        "VALUES (1, 'ABSENCE', 1.0, 1750100000000, NULL, 'غياب قديم', NULL, 0.0, 0.0, 'legacy-tx-$sourceVersion', 1750100000000, 'SYNCED', 0)"
                )
            } else {
                sqlite.execSQL(
                    "INSERT INTO transactions (id, type, amount, timestamp, voiceNotePath, voiceText, pieceName, pieceQuantity, pieceUnitPrice, clientUuid, updatedAt, syncState, isDeleted, withSpending) " +
                        "VALUES (1, 'ABSENCE', 1.0, 1750100000000, NULL, 'غياب قديم', NULL, 0.0, 0.0, 'legacy-tx-$sourceVersion', 1750100000000, 'SYNCED', 0, 0)"
                )
            }
            sqlite.execSQL(
                "INSERT INTO salary_histories VALUES (1, 160000.0, 5333.33, 1750000000000, 'راتب قديم', 'legacy-sh-$sourceVersion', 1750000000000, 'SYNCED', 0)"
            )
            sqlite.execSQL(
                "INSERT INTO leave_records VALUES (1, 1750200000000, 1750286400000, 'إجازة', 1750200000000, 'legacy-lv-$sourceVersion', 1750200000000, 'SYNCED', 0)"
            )
            sqlite.close()

            val upgraded = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
                .addMigrations(*AppDatabase.ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()

            assertEquals(21, upgraded.openHelper.readableDatabase.version)
            val settings = upgraded.salaryDao().getSalarySettingsDirect()!!
            assertEquals("عامل_نسخة_$sourceVersion", settings.employeeName)
            assertEquals(160000.0, settings.monthlySalary, 0.001)
            assertEquals(12000.0, settings.openingBalance, 0.001)
            assertEquals(0, settings.employeeNumber)
            assertEquals("", settings.contactPhone)

            val txs = upgraded.transactionDao().getAllTransactionsDirect()
            assertEquals(1, txs.size)
            assertEquals(if (sourceVersion == 16) true else false, txs.first().withSpending)
            assertNull(txs.first().lockedClosureUuid)
            assertEquals(1, upgraded.salaryHistoryDao().getAllSalaryHistoriesDirect().size)
            assertEquals(1, upgraded.leaveDao().getAllLeavesDirect().size)
            assertTrue(upgraded.spendingHistoryDao().getAllSpendingHistoriesDirect().isEmpty())
            assertTrue(upgraded.weeklyWorkScheduleDao().getAllSchedulesDirect().isEmpty())
            assertTrue(upgraded.accountClosureDao().getAllClosuresDirect().isEmpty())
            upgraded.close()
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { assertIntegrityOk(it) }
        }
    }

    @Test
    fun backupCodec_v2RoundtripAndIdempotentReRestore_preservesClosuresLockedTxAndHistories() = runTest {
        val closure = AccountClosure(
            clientUuid = "cl-roundtrip-1",
            workerKey = "يوسف الحمادي",
            periodStartMs = 1759276800000L,
            periodEndMs = 1761868800000L,
            netBalanceCarriedForward = 145000.0,
            earnedTotal = 180000.0,
            spendingTotal = 20000.0,
            drawTotal = 15000.0,
            depositTotal = 0.0,
            absenceDeductionTotal = 0.0,
            settlementTxUuid = "cl-roundtrip-1",
            note = "إقفال أكتوبر",
            closedByUserId = "owner-1",
            closedAtMs = 1761868900000L,
            updatedAt = 1761868900000L,
            syncState = "SYNCED",
            isLocked = true
        )
        val payload = GzipJsonBackupPayload(
            createdAtMs = 1761900000000L,
            appVersion = "1.4.0",
            activeUser = "يوسف الحمادي",
            alwaysOpenDefaultAccount = false,
            defaultAccountName = null,
            registeredUsers = listOf("يوسف الحمادي"),
            ownerUserId = "owner-1",
            ownerEmail = "owner@example.com",
            usedEmployeeNumbers = listOf(109),
            nextEmployeeNumber = 110,
            workers = listOf(
                GzipJsonWorkerPayload(
                    workerName = "يوسف الحمادي",
                    employeeName = "يوسف الحمادي",
                    settings = SalarySettings(
                        id = 1,
                        employeeName = "يوسف الحمادي",
                        monthlySalary = 180000.0,
                        openingBalance = 5000.0,
                        employeeNumber = 109,
                        contactPhone = "777999888",
                        contactEmail = "yousef@example.com",
                        employeeNotes = "ملاحظات الموظف",
                        updatedAt = 1761900000000L
                    ),
                    currencies = listOf(CurrencyItem(id = "YER", name = "ريال يمني", symbol = "ر.ي")),
                    transactions = listOf(
                        Transaction(type = "DRAW", amount = 15000.0, timestamp = 1760000000000L, clientUuid = "tx-locked-1", lockedClosureUuid = "cl-roundtrip-1"),
                        Transaction(type = "SETTLEMENT", amount = 145000.0, timestamp = 1761868800000L, clientUuid = "cl-roundtrip-1", lockedClosureUuid = "cl-roundtrip-1"),
                        Transaction(type = "SPENDING", amount = 2500.0, timestamp = 1761955200000L, clientUuid = "tx-open-1", lockedClosureUuid = null)
                    ),
                    salaryHistories = listOf(SalaryHistory(monthlySalary = 180000.0, effectiveStartDate = 1759276800000L, clientUuid = "sh-rt-1")),
                    spendingHistories = listOf(SpendingHistory(dailyAmount = 2500.0, effectiveStartDate = 1759276800000L, clientUuid = "sph-rt-1")),
                    leaves = listOf(LeaveRecord(startDate = 1761000000000L, endDate = 1761086400000L, reason = "سنوية", clientUuid = "lv-rt-1")),
                    pieceTypes = listOf(PieceType(name = "قطعة ب", unitPrice = 500.0, clientUuid = "pt-rt-1")),
                    accountClosures = listOf(closure)
                )
            )
        )

        val encodedBytes = CompressedJsonBackupCodec.encodeToGzipBytes(payload)
        val decodedJson = CompressedJsonBackupCodec.decompressGzipToJson(encodedBytes)
        val decoded = CompressedJsonBackupCodec.decodeFromJson(decodedJson)
        val worker = decoded.workers.single()

        val roomDb = AppDatabase.getDatabaseForUser(context, "يوسف الحمادي")
        // First restore
        CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
            roomDb = roomDb,
            workerName = worker.workerName,
            incomingSettings = worker.settings,
            incomingCurrencies = worker.currencies,
            incomingTransactions = worker.transactions,
            incomingHistories = worker.salaryHistories,
            incomingLeaves = worker.leaves,
            incomingPieceTypes = worker.pieceTypes,
            incomingSpendingHistories = worker.spendingHistories,
            incomingAccountClosures = worker.accountClosures
        )
        // Second identical restore (idempotency check)
        CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
            roomDb = roomDb,
            workerName = worker.workerName,
            incomingSettings = worker.settings,
            incomingCurrencies = worker.currencies,
            incomingTransactions = worker.transactions,
            incomingHistories = worker.salaryHistories,
            incomingLeaves = worker.leaves,
            incomingPieceTypes = worker.pieceTypes,
            incomingSpendingHistories = worker.spendingHistories,
            incomingAccountClosures = worker.accountClosures
        )

        val settings = roomDb.salaryDao().getSalarySettingsDirect()!!
        assertEquals(109, settings.employeeNumber)
        assertEquals("777999888", settings.contactPhone)
        assertEquals("yousef@example.com", settings.contactEmail)
        assertEquals("ملاحظات الموظف", settings.employeeNotes)

        val closures = roomDb.accountClosureDao().getAllClosuresDirect()
        assertEquals(1, closures.size)
        assertEquals("cl-roundtrip-1", closures.first().clientUuid)
        assertEquals(145000.0, closures.first().netBalanceCarriedForward, 0.001)

        val txs = roomDb.transactionDao().getAllTransactionsDirect()
        assertEquals(3, txs.size)
        assertEquals("cl-roundtrip-1", txs.first { it.clientUuid == "tx-locked-1" }.lockedClosureUuid)
        assertNull(txs.first { it.clientUuid == "tx-open-1" }.lockedClosureUuid)
        assertEquals(1, roomDb.salaryHistoryDao().getAllSalaryHistoriesDirect().size)
        assertEquals(1, roomDb.spendingHistoryDao().getAllSpendingHistoriesDirect().size)
        assertEquals(1, roomDb.leaveDao().getAllLeavesDirect().size)
        assertEquals(1, roomDb.pieceTypeDao().getAllPieceTypesDirect().size)
    }

    @Test
    fun legacySqliteImport_preservesV19ToV21FieldsAndAccountClosuresWithoutDuplicates() = runTest {
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString(SyncManager.KEY_CLOUD_OWNER_USER_ID, "owner-import-1")
            .putString(SyncManager.KEY_CLOUD_OWNER_EMAIL, "owner@example.com")
            .putString("active_user", "عامل_مستورد")
            .putStringSet("registered_users", setOf("عامل_مستورد"))
            .commit()

        val sourceFile = File(context.cacheDir, "v21_single_worker.db")
        if (sourceFile.exists()) sourceFile.delete()
        val srcDb = Room.databaseBuilder(context, AppDatabase::class.java, sourceFile.absolutePath)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        srcDb.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(
                id = 1,
                employeeName = "عامل_مستورد",
                monthlySalary = 200000.0,
                employeeNumber = 112,
                contactPhone = "771112223",
                contactEmail = "worker112@example.com",
                employeeNotes = "سجل مستورد"
            )
        )
        srcDb.accountClosureDao().insertIfAbsent(
            AccountClosureEntity(
                clientUuid = "imp-closure-1",
                workerKey = "عامل_مستورد",
                periodStartMs = 1759276800000L,
                periodEndMs = 1761868800000L,
                netBalanceCarriedForward = 95000.0,
                settlementTxUuid = "imp-closure-1",
                note = "إقفال سابق"
            )
        )
        srcDb.transactionDao().insertTransaction(
            Transaction(type = "DRAW", amount = 7000.0, timestamp = 1760000000000L, clientUuid = "imp-locked-tx", lockedClosureUuid = "imp-closure-1")
        )
        srcDb.transactionDao().insertTransaction(
            Transaction(type = "SPENDING", amount = 3000.0, timestamp = 1762000000000L, clientUuid = "imp-open-tx", lockedClosureUuid = null)
        )
        srcDb.close()

        val (inspected1, err1) = BackupManager.inspectBackupFromFile(context, sourceFile)
        assertNull("Inspect failed: $err1", err1)
        val out1 = BackupManager.importLegacyLocalBackup(
            context = context,
            inspected = inspected1!!,
            targetWorkerName = "عامل_مستورد",
            userConfirmed = true,
            expectedOwnerUserId = "owner-import-1"
        )
        assertTrue("Expected success on first import: $out1", out1 is LegacyImportOutcome.Success)

        // Second import must be idempotent (0 new duplicates)
        val (inspected2, err2) = BackupManager.inspectBackupFromFile(context, sourceFile)
        assertNull("Inspect2 failed: $err2", err2)
        val out2 = BackupManager.importLegacyLocalBackup(
            context = context,
            inspected = inspected2!!,
            targetWorkerName = "عامل_مستورد",
            userConfirmed = true,
            expectedOwnerUserId = "owner-import-1"
        )
        assertTrue("Expected success on second import: $out2", out2 is LegacyImportOutcome.Success)

        val destDb = AppDatabase.getDatabaseForUser(context, "عامل_مستورد")
        val settings = destDb.salaryDao().getSalarySettingsDirect()!!
        assertEquals(112, settings.employeeNumber)
        assertEquals("771112223", settings.contactPhone)
        assertEquals("worker112@example.com", settings.contactEmail)
        assertEquals("سجل مستورد", settings.employeeNotes)

        val closures = destDb.accountClosureDao().getAllClosuresDirect()
        assertEquals(1, closures.size)
        assertEquals("imp-closure-1", closures.first().clientUuid)
        assertEquals(95000.0, closures.first().netBalanceCarriedForward, 0.001)

        val txs = destDb.transactionDao().getAllTransactionsDirect()
        assertEquals(2, txs.size)
        assertEquals("imp-closure-1", txs.first { it.clientUuid == "imp-locked-tx" }.lockedClosureUuid)
        assertNull(txs.first { it.clientUuid == "imp-open-tx" }.lockedClosureUuid)
        sourceFile.delete()
    }
}
