package com.example.sync

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        LocalAccountEntity::class,
        LocalInstallEventEntity::class,
        SyncQueueItemEntity::class,
        CachedPlanEntity::class,
        CachedPaymentEntity::class
    ],
    version = 7,
    exportSchema = true
)
abstract class SyncDatabase : RoomDatabase() {
    abstract fun syncDao(): SyncDao

    companion object {
        @Volatile
        private var INSTANCE: SyncDatabase? = null

        private fun safeExec(db: SupportSQLiteDatabase, sql: String) {
            try {
                db.execSQL(sql)
            } catch (e: Exception) {
                val msg = e.message?.lowercase().orEmpty()
                val isIdempotent = msg.contains("duplicate column name") ||
                    (msg.contains("already exists") && (msg.contains("table") || msg.contains("index")))
                if (!isIdempotent) {
                    throw e
                }
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExec(db, "ALTER TABLE local_account ADD COLUMN email TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN phone TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN trialEndsAt INTEGER NOT NULL DEFAULT 0")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN trialOperationsLimit INTEGER NOT NULL DEFAULT 150")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN trialOperationsUsed INTEGER NOT NULL DEFAULT 0")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN graceDays INTEGER NOT NULL DEFAULT 3")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN graceUntil INTEGER")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN adminNote TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN supportContact TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN activePlanName TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN canWrite INTEGER NOT NULL DEFAULT 1")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN serverTimeOffsetMs INTEGER NOT NULL DEFAULT 0")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN isAuthenticatedUser INTEGER NOT NULL DEFAULT 0")
                safeExec(db, "UPDATE local_account SET trialEndsAt = accessUntil WHERE trialEndsAt = 0")

                safeExec(
                    db,
                    "CREATE TABLE IF NOT EXISTS `cached_subscription_plans` (`id` TEXT NOT NULL, `code` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `billingPeriod` TEXT NOT NULL, `price` REAL NOT NULL, `currency` TEXT NOT NULL, `durationDays` INTEGER NOT NULL, `discountPercent` REAL NOT NULL, PRIMARY KEY(`id`))"
                )
                safeExec(
                    db,
                    "CREATE TABLE IF NOT EXISTS `cached_payments` (`id` TEXT NOT NULL, `amount` REAL NOT NULL, `currency` TEXT NOT NULL, `status` TEXT NOT NULL, `provider` TEXT NOT NULL, `paidAt` INTEGER, `createdAt` INTEGER NOT NULL, `failureReason` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExec(db, "ALTER TABLE local_account ADD COLUMN adminWhatsappNumber TEXT NOT NULL DEFAULT '967778383570'")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN transferInstructions TEXT NOT NULL DEFAULT 'التحويل البنكي / الحوالة: يرجى التحويل وإرسال صورة إيصال الدفع عبر واتساب لإتمام التفعيل بعد مراجعة الأدمن.'")
                safeExec(db, "ALTER TABLE cached_payments ADD COLUMN clientUuid TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE cached_payments ADD COLUMN planName TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE cached_payments ADD COLUMN billingPeriod TEXT NOT NULL DEFAULT 'MONTHLY'")
                safeExec(db, "ALTER TABLE cached_payments ADD COLUMN transferReference TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE cached_payments ADD COLUMN userNote TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE cached_payments ADD COLUMN isSyncedToServer INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExec(db, "ALTER TABLE local_account ADD COLUMN isAdmin INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExec(db, "ALTER TABLE cached_subscription_plans ADD COLUMN currencyName TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE cached_subscription_plans ADD COLUMN currencySymbol TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE cached_payments ADD COLUMN currencyName TEXT NOT NULL DEFAULT ''")
                safeExec(db, "ALTER TABLE cached_payments ADD COLUMN currencySymbol TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExec(db, "ALTER TABLE local_account ADD COLUMN accountTier TEXT NOT NULL DEFAULT 'INDIVIDUAL'")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN maxWorkers INTEGER NOT NULL DEFAULT 1")
                safeExec(db, "ALTER TABLE cached_subscription_plans ADD COLUMN accountTier TEXT NOT NULL DEFAULT 'INDIVIDUAL'")
                safeExec(db, "ALTER TABLE cached_subscription_plans ADD COLUMN maxWorkers INTEGER NOT NULL DEFAULT 1")
                safeExec(db, "ALTER TABLE cached_subscription_plans ADD COLUMN operationsLimit INTEGER")
                safeExec(db, "ALTER TABLE cached_subscription_plans ADD COLUMN features TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                safeExec(db, "ALTER TABLE local_account ADD COLUMN phoneVerified INTEGER NOT NULL DEFAULT 0")
                safeExec(db, "ALTER TABLE local_account ADD COLUMN phoneVerifiedAt INTEGER")
            }
        }

        fun getInstance(context: Context): SyncDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SyncDatabase::class.java,
                    "core_sync_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                    .build()
                    .also { INSTANCE = it }
            }
        }

        internal fun resetInstanceForTests() {
            synchronized(this) {
                try {
                    INSTANCE?.close()
                } catch (_: Exception) {
                }
                INSTANCE = null
            }
        }
    }
}
