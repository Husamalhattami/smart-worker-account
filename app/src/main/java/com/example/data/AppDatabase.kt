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
        LeaveRecord::class,
        PieceType::class
    ],
    version = 16,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun salaryDao(): SalaryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun currencyDao(): CurrencyDao
    abstract fun salaryHistoryDao(): SalaryHistoryDao
    abstract fun leaveDao(): LeaveDao
    abstract fun pieceTypeDao(): PieceTypeDao

    companion object {
        private val SQLITE_MAGIC_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        @Volatile
        private var INSTANCE: AppDatabase? = null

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
                    Log.w("AppDatabase", "Idempotent migration step skipped (already applied): $sql")
                } else {
                    Log.e("AppDatabase", "Migration SQL failed unexpectedly: $sql", e)
                    throw e
                }
            }
        }

        private fun sqlRandomUuidExpr(): String =
            "lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)),2) || '-' || substr('89ab', abs(random()) % 4 + 1, 1) || substr(hex(randomblob(2)),2) || '-' || hex(randomblob(6)))"

        private fun ensureUniqueClientUuids(db: SupportSQLiteDatabase, table: String) {
            val uuidExpr = sqlRandomUuidExpr()
            db.execSQL("UPDATE `$table` SET clientUuid = $uuidExpr WHERE clientUuid IS NULL OR trim(clientUuid) = ''")
            db.execSQL(
                "UPDATE `$table` SET clientUuid = $uuidExpr WHERE rowid NOT IN (" +
                    "SELECT MIN(rowid) FROM `$table` GROUP BY clientUuid" +
                    ")"
            )
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                ensureUniqueClientUuids(db, "transactions")
                ensureUniqueClientUuids(db, "salary_histories")
                ensureUniqueClientUuids(db, "leave_records")
                ensureUniqueClientUuids(db, "piece_types")

                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_clientUuid` ON `transactions` (`clientUuid`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_salary_histories_clientUuid` ON `salary_histories` (`clientUuid`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_leave_records_clientUuid` ON `leave_records` (`clientUuid`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_piece_types_clientUuid` ON `piece_types` (`clientUuid`)")
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val uuidExpr = sqlRandomUuidExpr()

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
            MIGRATION_15_16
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

        private fun copyFileAtomic(source: java.io.File, destination: java.io.File, verifySqliteHeader: Boolean = true): Boolean {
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
                    // Fallback copy if across filesystems
                    tempFile.copyTo(destination, overwrite = true)
                    tempFile.delete()
                }
                !verifySqliteHeader || hasValidSqliteHeader(destination)
            } catch (e: Exception) {
                Log.e("AppDatabase", "Atomic copy failed from ${source.name} to ${destination.name}", e)
                tempFile.delete()
                false
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
        }

        fun getDatabaseForUser(context: Context, userName: String?): AppDatabase {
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
                                // Checkpoint default DB WAL before copying if currently open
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
                                if (copyFileAtomic(defaultDb, targetDb, verifySqliteHeader = true)) {
                                    val defaultWal = java.io.File(defaultDb.path + "-wal")
                                    if (defaultWal.exists() && defaultWal.length() > 0L) {
                                        copyFileAtomic(defaultWal, java.io.File(targetDb.path + "-wal"), verifySqliteHeader = false)
                                    }
                                    val defaultShm = java.io.File(defaultDb.path + "-shm")
                                    if (defaultShm.exists() && defaultShm.length() > 0L) {
                                        copyFileAtomic(defaultShm, java.io.File(targetDb.path + "-shm"), verifySqliteHeader = false)
                                    }
                                    prefs.edit().putString("legacy_db_owner", userName.trim()).apply()
                                    Log.d("AppDatabase", "Migrated default salary_friend_database atomically to $key for legacy owner $userName")
                                }
                            } else if (!defaultDb.exists()) {
                                prefs.edit().putString("legacy_db_owner", userName.trim()).apply()
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("AppDatabase", "Error checking legacy database for $userName", e)
                }
            }
            return instancesMap.getOrPut(key) {
                Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    key
                )
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return getDatabaseForUser(context, null)
        }

        fun closeDatabaseForUser(userName: String?) {
            val key = getDatabaseNameForUser(userName)
            instancesMap.remove(key)?.let { db ->
                if (db.isOpen) {
                    try {
                        db.close()
                    } catch (e: Exception) {
                        Log.e("AppDatabase", "Error closing database for $key", e)
                    }
                }
            }
        }

        fun closeDatabase() {
            instancesMap.forEach { (key, db) ->
                if (db.isOpen) {
                    try {
                        db.close()
                    } catch (e: Exception) {
                        Log.e("AppDatabase", "Error closing database $key", e)
                    }
                }
            }
            instancesMap.clear()
            synchronized(this) {
                INSTANCE = null
            }
        }

        fun checkpointDatabase(context: Context, userName: String? = null) {
            try {
                val db = getDatabaseForUser(context, userName)
                if (db.isOpen) {
                    db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
                        cursor.moveToFirst()
                    }
                }
            } catch (e: Exception) {
                Log.w("AppDatabase", "Checkpoint failed or not needed", e)
            }
        }

        fun exportDatabaseSnapshotAtomic(
            context: Context,
            userName: String?,
            targetFile: java.io.File
        ): Boolean {
            checkpointDatabase(context, userName)
            val dbName = getDatabaseNameForUser(userName)
            val dbFile = context.getDatabasePath(dbName)
            if (!dbFile.exists() || !hasValidSqliteHeader(dbFile)) {
                return false
            }
            return copyFileAtomic(dbFile, targetFile, verifySqliteHeader = true)
        }
    }
}
