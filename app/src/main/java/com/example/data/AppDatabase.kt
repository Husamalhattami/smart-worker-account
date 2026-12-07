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
    version = 15,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun salaryDao(): SalaryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun currencyDao(): CurrencyDao
    abstract fun salaryHistoryDao(): SalaryHistoryDao
    abstract fun leaveDao(): LeaveDao
    abstract fun pieceTypeDao(): PieceTypeDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private fun safeExecSQL(db: SupportSQLiteDatabase, sql: String) {
            try {
                db.execSQL(sql)
            } catch (e: Exception) {
                Log.w("AppDatabase", "SQL execution skipped or column already exists: $sql", e)
            }
        }

        private fun sqlRandomUuidExpr(): String =
            "lower(hex(randomblob(4)) || '-' || hex(randomblob(2)) || '-4' || substr(hex(randomblob(2)),2) || '-' || substr('89ab', abs(random()) % 4 + 1, 1) || substr(hex(randomblob(2)),2) || '-' || hex(randomblob(6)))"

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
            MIGRATION_14_15
        )

        private val instancesMap = java.util.concurrent.ConcurrentHashMap<String, AppDatabase>()

        fun getDatabaseNameForUser(userName: String?): String {
            return if (userName.isNullOrBlank()) "salary_friend_database" else "salary_db_${userName.trim().lowercase().replace("\\s+".toRegex(), "_")}"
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
                            if (defaultDb.exists()) {
                                defaultDb.copyTo(targetDb, overwrite = false)
                                val defaultWal = java.io.File(defaultDb.path + "-wal")
                                if (defaultWal.exists()) defaultWal.copyTo(java.io.File(targetDb.path + "-wal"), overwrite = false)
                                val defaultShm = java.io.File(defaultDb.path + "-shm")
                                if (defaultShm.exists()) defaultShm.copyTo(java.io.File(targetDb.path + "-shm"), overwrite = false)
                                prefs.edit().putString("legacy_db_owner", userName.trim()).apply()
                                Log.d("AppDatabase", "Migrated default salary_friend_database to $key for legacy owner $userName")
                            } else {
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
    }
}
