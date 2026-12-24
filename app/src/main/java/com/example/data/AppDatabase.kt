package com.example.data

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SalarySettings::class,
        Transaction::class,
        CurrencyItem::class,
        SalaryHistory::class,
        SpendingHistory::class,
        LeaveRecord::class,
        PieceType::class,
        WeeklyWorkScheduleEntity::class,
        AccountClosureEntity::class
    ],
    version = 21,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun salaryDao(): SalaryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun currencyDao(): CurrencyDao
    abstract fun salaryHistoryDao(): SalaryHistoryDao
    abstract fun spendingHistoryDao(): SpendingHistoryDao
    abstract fun leaveDao(): LeaveDao
    abstract fun pieceTypeDao(): PieceTypeDao
    abstract fun weeklyWorkScheduleDao(): WeeklyWorkScheduleDao
    abstract fun accountClosureDao(): AccountClosureDao

    companion object {
        private const val TAG_ROOM_DB = "RoomDatabase"
        private val SQLITE_MAGIC_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        @Volatile
        private var INSTANCE: AppDatabase? = null

        data class SqliteWorkerPreview(
            val employeeName: String?,
            val currency: String,
            val workMode: String,
            val monthlySalary: Double,
            val transactionsCount: Int,
            val salaryHistoriesCount: Int,
            val leavesCount: Int,
            val pieceTypesCount: Int
        )

        private fun isIdempotentSchemaError(e: Exception): Boolean {
            val msg = e.message?.lowercase().orEmpty()
            return msg.contains("duplicate column name") ||
                (msg.contains("already exists") && (msg.contains("table") || msg.contains("index")))
        }

        private fun safeExecSQL(db: SupportSQLiteDatabase, sql: String) {
            try {
                db.execSQL(sql)
            } catch (e: Exception) {
                if (isIdempotentSchemaError(e)) {
                    Log.w(TAG_ROOM_DB, "Idempotent migration step skipped (already applied): $sql")
                } else {
                    Log.e(TAG_ROOM_DB, "Migration SQL failed unexpectedly: $sql", e)
                    throw e
                }
            }
        }

        private fun sqlRandomUuidExpr(): String =
            "lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)),2) || '-' || substr('89ab', abs(random()) % 4 + 1, 1) || substr(hex(randomblob(2)),2) || '-' || hex(randomblob(6)))"

        private val dbLifecycleLock = Any()

        private fun tableExists(db: SupportSQLiteDatabase, table: String): Boolean {
            return try {
                db.query(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name=? LIMIT 1",
                    arrayOf(table)
                ).use { it.moveToFirst() }
            } catch (_: Exception) {
                false
            }
        }

        private fun columnExists(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
            return try {
                db.query("PRAGMA table_info(`$table`)").use { c ->
                    val nameIdx = c.getColumnIndex("name")
                    while (c.moveToNext()) {
                        if (nameIdx >= 0 && c.getString(nameIdx).equals(column, ignoreCase = true)) {
                            return true
                        }
                    }
                }
                false
            } catch (_: Exception) {
                false
            }
        }

        private fun ensureUniqueClientUuids(db: SupportSQLiteDatabase, table: String) {
            if (!tableExists(db, table) || !columnExists(db, table, "clientUuid")) return
            val uuidExpr = sqlRandomUuidExpr()
            db.execSQL("UPDATE `$table` SET clientUuid = $uuidExpr WHERE clientUuid IS NULL OR trim(clientUuid) = ''")
            db.execSQL(
                "UPDATE `$table` SET clientUuid = $uuidExpr WHERE rowid NOT IN (" +
                    "SELECT MIN(rowid) FROM `$table` GROUP BY clientUuid" +
                    ")"
            )
        }

        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                Log.d(TAG_ROOM_DB, "Running MIGRATION_20_21")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN lockedClosureUuid TEXT")
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `account_closures` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`clientUuid` TEXT NOT NULL, " +
                        "`workerKey` TEXT NOT NULL, " +
                        "`periodStartMs` INTEGER NOT NULL, " +
                        "`periodEndMs` INTEGER NOT NULL, " +
                        "`netBalanceCarriedForward` REAL NOT NULL, " +
                        "`earnedTotal` REAL NOT NULL, " +
                        "`spendingTotal` REAL NOT NULL, " +
                        "`drawTotal` REAL NOT NULL, " +
                        "`depositTotal` REAL NOT NULL, " +
                        "`absenceDeductionTotal` REAL NOT NULL, " +
                        "`settlementTxUuid` TEXT NOT NULL, " +
                        "`note` TEXT NOT NULL, " +
                        "`closedByUserId` TEXT NOT NULL, " +
                        "`closedAtMs` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, " +
                        "`syncState` TEXT NOT NULL, " +
                        "`isLocked` INTEGER NOT NULL)"
                )
                safeExecSQL(
                    db,
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_account_closures_clientUuid` ON `account_closures` (`clientUuid`)"
                )
                safeExecSQL(
                    db,
                    "CREATE INDEX IF NOT EXISTS `index_account_closures_workerKey_periodEndMs` ON `account_closures` (`workerKey`, `periodEndMs`)"
                )
            }
        }

        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                Log.d(TAG_ROOM_DB, "Running MIGRATION_19_20")
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `weekly_work_schedules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `hoursPerDay` REAL NOT NULL, `daysOfWeekCsv` TEXT NOT NULL, `isActive` INTEGER NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
                )
                safeExecSQL(
                    db,
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_weekly_work_schedules_clientUuid` ON `weekly_work_schedules` (`clientUuid`)"
                )
            }
        }

        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                Log.d(TAG_ROOM_DB, "Running MIGRATION_18_19")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN employeeNumber INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN contactPhone TEXT NOT NULL DEFAULT ''")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN contactEmail TEXT NOT NULL DEFAULT ''")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN employeeNotes TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                Log.d(TAG_ROOM_DB, "Running MIGRATION_17_18")
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `spending_histories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `dailyAmount` REAL NOT NULL, `effectiveStartDate` INTEGER NOT NULL, `note` TEXT NOT NULL, `clientUuid` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `isDeleted` INTEGER NOT NULL)"
                )
                safeExecSQL(
                    db,
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_spending_histories_clientUuid` ON `spending_histories` (`clientUuid`)"
                )
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                Log.d(TAG_ROOM_DB, "Running MIGRATION_16_17")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN withSpending INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                Log.d(TAG_ROOM_DB, "Running MIGRATION_15_16")
                MIGRATION_14_15.migrate(db)
                ensureUniqueClientUuids(db, "transactions")
                ensureUniqueClientUuids(db, "salary_histories")
                ensureUniqueClientUuids(db, "leave_records")
                ensureUniqueClientUuids(db, "piece_types")

                safeExecSQL(db, "CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_clientUuid` ON `transactions` (`clientUuid`)")
                safeExecSQL(db, "CREATE UNIQUE INDEX IF NOT EXISTS `index_salary_histories_clientUuid` ON `salary_histories` (`clientUuid`)")
                safeExecSQL(db, "CREATE UNIQUE INDEX IF NOT EXISTS `index_leave_records_clientUuid` ON `leave_records` (`clientUuid`)")
                safeExecSQL(db, "CREATE UNIQUE INDEX IF NOT EXISTS `index_piece_types_clientUuid` ON `piece_types` (`clientUuid`)")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                Log.d(TAG_ROOM_DB, "Running MIGRATION_14_15")
                val uuidExpr = sqlRandomUuidExpr()

                // Ensure older optional tables & columns exist before altering them (guards partial/legacy v1..v14 backups)
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `currencies` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `symbol` TEXT NOT NULL, `flag` TEXT NOT NULL DEFAULT '', `isCustom` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))"
                )
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `salary_histories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `monthlySalary` REAL NOT NULL, `dailyRate` REAL NOT NULL, `effectiveStartDate` INTEGER NOT NULL, `note` TEXT NOT NULL DEFAULT '')"
                )
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `leave_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startDate` INTEGER NOT NULL, `endDate` INTEGER, `reason` TEXT NOT NULL DEFAULT 'إجازة', `createdAt` INTEGER NOT NULL)"
                )
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `piece_types` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `unitPrice` REAL NOT NULL, `createdAt` INTEGER NOT NULL)"
                )
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN isSpendingDeductedFromSalary INTEGER NOT NULL DEFAULT 1")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN isWorkPaused INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN workMode TEXT NOT NULL DEFAULT 'MONTHLY'")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN pieceName TEXT")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN pieceQuantity REAL NOT NULL DEFAULT 0.0")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN pieceUnitPrice REAL NOT NULL DEFAULT 0.0")

                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN syncState TEXT NOT NULL DEFAULT 'PENDING'")
                safeExecSQL(db, "UPDATE salary_settings SET updatedAt = (strftime('%s','now') * 1000) WHERE updatedAt = 0")

                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN clientUuid TEXT NOT NULL DEFAULT ''")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN syncState TEXT NOT NULL DEFAULT 'PENDING'")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "UPDATE transactions SET clientUuid = $uuidExpr WHERE clientUuid = '' OR clientUuid IS NULL")
                safeExecSQL(db, "UPDATE transactions SET updatedAt = CASE WHEN timestamp > 0 THEN timestamp ELSE (strftime('%s','now') * 1000) END WHERE updatedAt = 0")

                safeExecSQL(db, "ALTER TABLE salary_histories ADD COLUMN clientUuid TEXT NOT NULL DEFAULT ''")
                safeExecSQL(db, "ALTER TABLE salary_histories ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE salary_histories ADD COLUMN syncState TEXT NOT NULL DEFAULT 'PENDING'")
                safeExecSQL(db, "ALTER TABLE salary_histories ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "UPDATE salary_histories SET clientUuid = $uuidExpr WHERE clientUuid = '' OR clientUuid IS NULL")
                safeExecSQL(db, "UPDATE salary_histories SET updatedAt = CASE WHEN effectiveStartDate > 0 THEN effectiveStartDate ELSE (strftime('%s','now') * 1000) END WHERE updatedAt = 0")

                safeExecSQL(db, "ALTER TABLE leave_records ADD COLUMN clientUuid TEXT NOT NULL DEFAULT ''")
                safeExecSQL(db, "ALTER TABLE leave_records ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE leave_records ADD COLUMN syncState TEXT NOT NULL DEFAULT 'PENDING'")
                safeExecSQL(db, "ALTER TABLE leave_records ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "UPDATE leave_records SET clientUuid = $uuidExpr WHERE clientUuid = '' OR clientUuid IS NULL")
                safeExecSQL(db, "UPDATE leave_records SET updatedAt = CASE WHEN createdAt > 0 THEN createdAt ELSE (strftime('%s','now') * 1000) END WHERE updatedAt = 0")

                safeExecSQL(db, "ALTER TABLE piece_types ADD COLUMN clientUuid TEXT NOT NULL DEFAULT ''")
                safeExecSQL(db, "ALTER TABLE piece_types ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE piece_types ADD COLUMN syncState TEXT NOT NULL DEFAULT 'PENDING'")
                safeExecSQL(db, "ALTER TABLE piece_types ADD COLUMN isDeleted INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "UPDATE piece_types SET clientUuid = $uuidExpr WHERE clientUuid = '' OR clientUuid IS NULL")
                safeExecSQL(db, "UPDATE piece_types SET updatedAt = CASE WHEN createdAt > 0 THEN createdAt ELSE (strftime('%s','now') * 1000) END WHERE updatedAt = 0")
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN workMode TEXT NOT NULL DEFAULT 'MONTHLY'")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN pieceName TEXT")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN pieceQuantity REAL NOT NULL DEFAULT 0.0")
                safeExecSQL(db, "ALTER TABLE transactions ADD COLUMN pieceUnitPrice REAL NOT NULL DEFAULT 0.0")
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `piece_types` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `unitPrice` REAL NOT NULL, `createdAt` INTEGER NOT NULL)"
                )
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `leave_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `startDate` INTEGER NOT NULL, `endDate` INTEGER, `reason` TEXT NOT NULL DEFAULT 'إجازة', `createdAt` INTEGER NOT NULL)"
                )
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `salary_histories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `monthlySalary` REAL NOT NULL, `dailyRate` REAL NOT NULL, `effectiveStartDate` INTEGER NOT NULL, `note` TEXT NOT NULL DEFAULT '')"
                )
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN isWorkPaused INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN isSpendingDeductedFromSalary INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `currencies` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `symbol` TEXT NOT NULL, `flag` TEXT NOT NULL DEFAULT '', `isCustom` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))"
                )
            }
        }

        val MIGRATION_1_8 = object : Migration(1, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN openingBalance REAL NOT NULL DEFAULT 0.0")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN securityEnabled INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN securityPin TEXT NOT NULL DEFAULT ''")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN biometricEnabled INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN autoAddDailySpending INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN themeMode TEXT NOT NULL DEFAULT 'DARK'")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN appLanguage TEXT NOT NULL DEFAULT 'ar'")
                safeExecSQL(
                    db,
                    "CREATE TABLE IF NOT EXISTS `currencies` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `symbol` TEXT NOT NULL, `flag` TEXT NOT NULL DEFAULT '', `isCustom` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))"
                )
            }
        }

        val MIGRATION_2_8 = object : Migration(2, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = MIGRATION_1_8.migrate(db)
        }

        val MIGRATION_3_8 = object : Migration(3, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = MIGRATION_1_8.migrate(db)
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN openingBalance REAL NOT NULL DEFAULT 0.0")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN securityEnabled INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN securityPin TEXT NOT NULL DEFAULT ''")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN biometricEnabled INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN autoAddDailySpending INTEGER NOT NULL DEFAULT 0")
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN themeMode TEXT NOT NULL DEFAULT 'DARK'")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExecSQL(db, "ALTER TABLE salary_settings ADD COLUMN appLanguage TEXT NOT NULL DEFAULT 'ar'")
            }
        }

        val ALL_MIGRATIONS = arrayOf(
            MIGRATION_1_8,
            MIGRATION_2_8,
            MIGRATION_3_8,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11,
            MIGRATION_11_12,
            MIGRATION_12_13,
            MIGRATION_13_14,
            MIGRATION_14_15,
            MIGRATION_15_16,
            MIGRATION_16_17,
            MIGRATION_17_18,
            MIGRATION_18_19,
            MIGRATION_19_20,
            MIGRATION_20_21
        )

        private val instancesMap = java.util.concurrent.ConcurrentHashMap<String, AppDatabase>()

        fun getDatabaseNameForUser(userName: String?): String {
            return if (userName.isNullOrBlank()) "salary_friend_database" else "salary_db_${userName.trim().lowercase().replace("\\s+".toRegex(), "_")}"
        }

        fun hasValidSqliteHeader(file: java.io.File): Boolean {
            if (!file.exists() || file.length() < 100L) return false
            return try {
                val buf = ByteArray(16)
                java.io.FileInputStream(file).use { fis ->
                    val read = fis.read(buf)
                    read == 16 && buf.contentEquals(SQLITE_MAGIC_HEADER)
                }
            } catch (_: Exception) {
                false
            }
        }

        fun cleanupJournalSidecars(dbFile: java.io.File) {
            listOf("-wal", "-shm", "-journal").forEach { suffix ->
                val sidecar = java.io.File(dbFile.path + suffix)
                if (sidecar.exists()) {
                    val deleted = sidecar.delete()
                    Log.d(TAG_ROOM_DB, "Cleanup sidecar ${sidecar.name}: deleted=$deleted")
                }
            }
        }

        fun copyFileAtomic(source: java.io.File, destination: java.io.File, verifySqliteHeader: Boolean = true): Boolean {
            destination.parentFile?.mkdirs()
            val tempFile = java.io.File(destination.parentFile, "${destination.name}.tmp_${System.currentTimeMillis()}")
            return try {
                source.inputStream().use { input ->
                    java.io.FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                if (verifySqliteHeader && !hasValidSqliteHeader(tempFile)) {
                    tempFile.delete()
                    return false
                }
                if (destination.exists() && !destination.delete()) {
                    tempFile.delete()
                    return false
                }
                if (!tempFile.renameTo(destination)) {
                    tempFile.copyTo(destination, overwrite = true)
                    tempFile.delete()
                }
                !verifySqliteHeader || hasValidSqliteHeader(destination)
            } catch (e: Exception) {
                Log.e(TAG_ROOM_DB, "Atomic copy failed from ${source.name} to ${destination.name}", e)
                tempFile.delete()
                false
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
        }

        /**
         * Normalizes a temporary/staged SQLite file (e.g., copied while WAL journal flags were set)
         * to DELETE journal mode without relying on missing -wal/-shm sidecar files.
         */
        fun normalizeTempSqliteJournalMode(file: java.io.File) {
            if (!file.exists() || !hasValidSqliteHeader(file)) return
            var rwDb: android.database.sqlite.SQLiteDatabase? = null
            try {
                // If header bytes 18..19 are WAL (2, 2), switch them safely via SQLite PRAGMA
                val header = ByteArray(20)
                val readLen = java.io.FileInputStream(file).use { it.read(header) }
                if (readLen >= 20 && (header[18].toInt() == 2 || header[19].toInt() == 2)) {
                    cleanupJournalSidecars(file)
                    rwDb = android.database.sqlite.SQLiteDatabase.openDatabase(
                        file.path,
                        null,
                        android.database.sqlite.SQLiteDatabase.OPEN_READWRITE
                    )
                    rwDb.rawQuery("PRAGMA journal_mode=DELETE", null).use { c -> c.moveToFirst() }
                }
            } catch (t: Throwable) {
                Log.w(TAG_ROOM_DB, "Journal normalization skipped for ${file.name}: ${t.message}")
            } finally {
                try {
                    rwDb?.close()
                } catch (_: Throwable) {
                }
            }
        }

        fun verifySqliteFileIntegrity(file: java.io.File): Pair<Boolean, String?> {
            if (!file.exists()) {
                return false to "الملف غير موجود على الجهاز."
            }
            if (file.length() < 100L) {
                return false to "الملف فارغ أو غير مكتمل (${file.length()} بايت)."
            }
            if (!hasValidSqliteHeader(file)) {
                return false to "الملف المختار ليس ملف قاعدة بيانات SQLite صالحاً."
            }
            normalizeTempSqliteJournalMode(file)
            var sqlite: android.database.sqlite.SQLiteDatabase? = null
            return try {
                sqlite = android.database.sqlite.SQLiteDatabase.openDatabase(
                    file.path,
                    null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READONLY or android.database.sqlite.SQLiteDatabase.NO_LOCALIZED_COLLATORS
                )
                var integrityOk = false
                sqlite.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val res = cursor.getString(0)?.trim().orEmpty()
                        integrityOk = res.equals("ok", ignoreCase = true)
                    }
                }
                if (!integrityOk) {
                    return false to "ملف قاعدة البيانات تالف (فشل فحص SQLite integrity_check)."
                }
                var hasSalarySettings = false
                sqlite.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name='salary_settings' LIMIT 1",
                    null
                ).use { cursor ->
                    hasSalarySettings = cursor.moveToFirst()
                }
                if (!hasSalarySettings) {
                    return false to "ملف قاعدة البيانات لا يحتوي على جداول تطبيق حساب العامل الذكي (salary_settings)."
                }
                true to null
            } catch (t: Throwable) {
                Log.e(TAG_ROOM_DB, "SQLite integrity check failed for ${file.name}: ${t.message}", t)
                false to "تعذر فتح أو فحص ملف قاعدة البيانات: ${t.localizedMessage ?: "ملف غير صالح"}"
            } finally {
                try {
                    sqlite?.close()
                } catch (_: Throwable) {
                }
            }
        }

        fun readWorkerPreviewFromSqlite(file: java.io.File): SqliteWorkerPreview {
            var employeeName: String? = null
            var currency = "ريال يمني"
            var workMode = "MONTHLY"
            var monthlySalary = 0.0
            var txCount = 0
            var shCount = 0
            var lvCount = 0
            var ptCount = 0

            var sqlite: android.database.sqlite.SQLiteDatabase? = null
            try {
                sqlite = android.database.sqlite.SQLiteDatabase.openDatabase(
                    file.path,
                    null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READONLY or android.database.sqlite.SQLiteDatabase.NO_LOCALIZED_COLLATORS
                )
                fun sqliteColumns(table: String): Set<String> {
                    val cols = mutableSetOf<String>()
                    try {
                        sqlite.rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
                            val idx = c.getColumnIndex("name")
                            while (c.moveToNext()) {
                                if (idx >= 0) cols.add(c.getString(idx).orEmpty())
                            }
                        }
                    } catch (_: Throwable) {
                    }
                    return cols
                }

                val settingsCols = sqliteColumns("salary_settings")
                if (settingsCols.isNotEmpty()) {
                    val selectCols = listOf("employeeName", "currency", "workMode", "monthlySalary")
                        .filter { settingsCols.contains(it) }
                    if (selectCols.isNotEmpty()) {
                        sqlite.rawQuery(
                            "SELECT ${selectCols.joinToString(", ")} FROM salary_settings WHERE id = 1 LIMIT 1",
                            null
                        ).use { c ->
                            if (c.moveToFirst()) {
                                val nameIdx = c.getColumnIndex("employeeName")
                                val currIdx = c.getColumnIndex("currency")
                                val modeIdx = c.getColumnIndex("workMode")
                                val salIdx = c.getColumnIndex("monthlySalary")
                                if (nameIdx >= 0) employeeName = c.getString(nameIdx)?.trim()?.takeIf { it.isNotBlank() }
                                if (currIdx >= 0) currency = c.getString(currIdx)?.trim()?.ifBlank { currency } ?: currency
                                if (modeIdx >= 0) workMode = c.getString(modeIdx)?.trim()?.ifBlank { workMode } ?: workMode
                                if (salIdx >= 0) monthlySalary = c.getDouble(salIdx)
                            }
                        }
                    }
                }

                fun queryCount(table: String): Int {
                    return try {
                        val cols = sqliteColumns(table)
                        if (cols.isEmpty()) return 0
                        val sql = if (cols.contains("isDeleted")) {
                            "SELECT COUNT(*) FROM `$table` WHERE IFNULL(isDeleted, 0) = 0"
                        } else {
                            "SELECT COUNT(*) FROM `$table`"
                        }
                        sqlite.rawQuery(sql, null).use { c ->
                            if (c.moveToFirst()) c.getInt(0) else 0
                        }
                    } catch (_: Throwable) {
                        0
                    }
                }
                txCount = queryCount("transactions")
                shCount = queryCount("salary_histories")
                lvCount = queryCount("leave_records")
                ptCount = queryCount("piece_types")
            } catch (t: Throwable) {
                Log.w(TAG_ROOM_DB, "Could not inspect worker preview from ${file.name}: ${t.message}")
            } finally {
                try {
                    sqlite?.close()
                } catch (_: Throwable) {
                }
            }
            return SqliteWorkerPreview(
                employeeName = employeeName,
                currency = currency,
                workMode = workMode,
                monthlySalary = monthlySalary,
                transactionsCount = txCount,
                salaryHistoriesCount = shCount,
                leavesCount = lvCount,
                pieceTypesCount = ptCount
            )
        }

        fun getDatabaseForUser(context: Context, userName: String?): AppDatabase {
            synchronized(dbLifecycleLock) {
                val key = getDatabaseNameForUser(userName)
                if (!userName.isNullOrBlank()) {
                    try {
                        val targetDb = context.getDatabasePath(key)
                        if (!targetDb.exists()) {
                            val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
                            val legacyOwner = prefs.getString("legacy_db_owner", null)
                            val registeredUsers = prefs.getStringSet("registered_users", emptySet()) ?: emptySet()
                            val isFirstUser = legacyOwner == null && registeredUsers.size <= 1
                            if (isFirstUser || (legacyOwner != null && legacyOwner.trim().equals(userName.trim(), ignoreCase = true))) {
                                val defaultDb = context.getDatabasePath("salary_friend_database")
                                if (defaultDb.exists() && hasValidSqliteHeader(defaultDb)) {
                                    instancesMap["salary_friend_database"]?.let { openDefault ->
                                        if (openDefault.isOpen) {
                                            try {
                                                openDefault.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { c ->
                                                    c.moveToFirst()
                                                }
                                            } catch (_: Exception) {
                                            }
                                        }
                                    }
                                    val defaultPreview = readWorkerPreviewFromSqlite(defaultDb)
                                    val defaultOpsCount = defaultPreview.transactionsCount +
                                        defaultPreview.salaryHistoriesCount +
                                        defaultPreview.leavesCount +
                                        defaultPreview.pieceTypesCount
                                    val hasMeaningfulDefaultData = defaultOpsCount > 0 ||
                                        (!defaultPreview.employeeName.isNullOrBlank() && !defaultPreview.employeeName.equals("حساب_افتراضي", ignoreCase = true))
                                    if (hasMeaningfulDefaultData && copyFileAtomic(defaultDb, targetDb, verifySqliteHeader = true)) {
                                        val defaultWal = java.io.File(defaultDb.path + "-wal")
                                        if (defaultWal.exists() && defaultWal.length() > 0L) {
                                            copyFileAtomic(defaultWal, java.io.File(targetDb.path + "-wal"), verifySqliteHeader = false)
                                        }
                                        val defaultShm = java.io.File(defaultDb.path + "-shm")
                                        if (defaultShm.exists() && defaultShm.length() > 0L) {
                                            copyFileAtomic(defaultShm, java.io.File(targetDb.path + "-shm"), verifySqliteHeader = false)
                                        }
                                        prefs.edit().putString("legacy_db_owner", userName.trim()).apply()
                                        Log.d(TAG_ROOM_DB, "Migrated default salary_friend_database atomically to $key for legacy owner $userName")
                                    }
                                } else if (!defaultDb.exists()) {
                                    prefs.edit().putString("legacy_db_owner", userName.trim()).apply()
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG_ROOM_DB, "Error checking legacy database for $userName", e)
                    }
                }
                val existing = instancesMap[key]
                if (existing != null && existing.isOpen) {
                    return existing
                }
                val created = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    key
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            Log.d(TAG_ROOM_DB, "Created Room database: $key")
                        }

                        override fun onOpen(db: SupportSQLiteDatabase) {
                            super.onOpen(db)
                            Log.d(TAG_ROOM_DB, "Opened Room database: $key (version=${db.version})")
                        }
                    })
                    .build()
                instancesMap[key] = created
                return created
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return getDatabaseForUser(context, null)
        }

        fun closeDatabaseForUser(userName: String?) {
            synchronized(dbLifecycleLock) {
                val key = getDatabaseNameForUser(userName)
                instancesMap.remove(key)?.let { db ->
                    if (db.isOpen) {
                        try {
                            db.close()
                            Log.d(TAG_ROOM_DB, "Closed Room database for $key")
                        } catch (e: Exception) {
                            Log.e(TAG_ROOM_DB, "Error closing database for $key", e)
                        }
                    }
                }
            }
        }

        fun closeDatabase() {
            synchronized(dbLifecycleLock) {
                instancesMap.forEach { (key, db) ->
                    if (db.isOpen) {
                        try {
                            db.close()
                            Log.d(TAG_ROOM_DB, "Closed Room database: $key")
                        } catch (e: Exception) {
                            Log.e(TAG_ROOM_DB, "Error closing database $key", e)
                        }
                    }
                }
                instancesMap.clear()
                INSTANCE = null
            }
        }

        fun checkpointDatabase(context: Context, userName: String? = null) {
            synchronized(dbLifecycleLock) {
                val key = getDatabaseNameForUser(userName)
                try {
                    val db = getDatabaseForUser(context, userName)
                    if (db.isOpen) {
                        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
                            cursor.moveToFirst()
                        }
                        Log.d(TAG_ROOM_DB, "WAL checkpoint completed for $key")
                    }
                } catch (e: Exception) {
                    Log.w(TAG_ROOM_DB, "Checkpoint failed or not needed for $key", e)
                }
            }
        }

        fun checkpointAndCloseForUser(context: Context, userName: String?) {
            synchronized(dbLifecycleLock) {
                val key = getDatabaseNameForUser(userName)
                val existing = instancesMap[key]
                if (existing != null) {
                    if (existing.isOpen) {
                        try {
                            existing.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
                                cursor.moveToFirst()
                            }
                            Log.d(TAG_ROOM_DB, "Checkpoint before close completed for $key")
                        } catch (e: Exception) {
                            Log.w(TAG_ROOM_DB, "Checkpoint before close warning for $key", e)
                        }
                    }
                    closeDatabaseForUser(userName)
                }
            }
        }

        fun checkpointAndCloseAll(context: Context) {
            synchronized(dbLifecycleLock) {
                val openKeys = instancesMap.keys.toList()
                for (key in openKeys) {
                    val db = instancesMap[key] ?: continue
                    if (db.isOpen) {
                        try {
                            db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
                                cursor.moveToFirst()
                            }
                            Log.d(TAG_ROOM_DB, "Checkpoint before closeAll completed for $key")
                        } catch (e: Exception) {
                            Log.w(TAG_ROOM_DB, "Checkpoint warning during closeAll for $key", e)
                        }
                    }
                }
                closeDatabase()
            }
        }

        fun exportDatabaseSnapshotAtomic(
            context: Context,
            userName: String?,
            targetFile: java.io.File
        ): Boolean {
            synchronized(dbLifecycleLock) {
                val dbName = getDatabaseNameForUser(userName)
                val dbFile = context.getDatabasePath(dbName)
                if (!dbFile.exists()) {
                    // Ensure database is initialized if user exists in memory or newly created
                    getDatabaseForUser(context, userName).openHelper.writableDatabase
                }
                checkpointDatabase(context, userName)
                closeDatabaseForUser(userName)
                if (!dbFile.exists() || !hasValidSqliteHeader(dbFile)) {
                    Log.e(TAG_ROOM_DB, "exportDatabaseSnapshotAtomic failed: missing or invalid SQLite file $dbName")
                    return false
                }
                val copied = copyFileAtomic(dbFile, targetFile, verifySqliteHeader = true)
                Log.d(TAG_ROOM_DB, "exportDatabaseSnapshotAtomic($dbName) -> ${targetFile.name}: success=$copied, size=${targetFile.length()}")
                return copied
            }
        }
    }
}
