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
    version = 4,
    exportSchema = false
)
abstract class SyncDatabase : RoomDatabase() {
    abstract fun syncDao(): SyncDao

    companion object {
        @Volatile
        private var INSTANCE: SyncDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                fun safeExec(sql: String) {
                    try {
                        db.execSQL(sql)
                    } catch (_: Exception) {
                    }
                }
                safeExec("ALTER TABLE local_account ADD COLUMN email TEXT NOT NULL DEFAULT ''")
                safeExec("ALTER TABLE local_account ADD COLUMN phone TEXT NOT NULL DEFAULT ''")
                safeExec("ALTER TABLE local_account ADD COLUMN trialEndsAt INTEGER NOT NULL DEFAULT 0")
                safeExec("ALTER TABLE local_account ADD COLUMN trialOperationsLimit INTEGER NOT NULL DEFAULT 150")
                safeExec("ALTER TABLE local_account ADD COLUMN trialOperationsUsed INTEGER NOT NULL DEFAULT 0")
                safeExec("ALTER TABLE local_account ADD COLUMN graceDays INTEGER NOT NULL DEFAULT 3")
                safeExec("ALTER TABLE local_account ADD COLUMN graceUntil INTEGER")
                safeExec("ALTER TABLE local_account ADD COLUMN adminNote TEXT NOT NULL DEFAULT ''")
                safeExec("ALTER TABLE local_account ADD COLUMN supportContact TEXT NOT NULL DEFAULT ''")
                safeExec("ALTER TABLE local_account ADD COLUMN activePlanName TEXT NOT NULL DEFAULT ''")
                safeExec("ALTER TABLE local_account ADD COLUMN canWrite INTEGER NOT NULL DEFAULT 1")
                safeExec("ALTER TABLE local_account ADD COLUMN serverTimeOffsetMs INTEGER NOT NULL DEFAULT 0")
                safeExec("ALTER TABLE local_account ADD COLUMN isAuthenticatedUser INTEGER NOT NULL DEFAULT 0")
                safeExec("UPDATE local_account SET trialEndsAt = accessUntil WHERE trialEndsAt = 0")

                safeExec(
                    "CREATE TABLE IF NOT EXISTS `cached_subscription_plans` (`id` TEXT NOT NULL, `code` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `billingPeriod` TEXT NOT NULL, `price` REAL NOT NULL, `currency` TEXT NOT NULL, `durationDays` INTEGER NOT NULL, `discountPercent` REAL NOT NULL, PRIMARY KEY(`id`))"
                )
                safeExec(
                    "CREATE TABLE IF NOT EXISTS `cached_payments` (`id` TEXT NOT NULL, `amount` REAL NOT NULL, `currency` TEXT NOT NULL, `status` TEXT NOT NULL, `provider` TEXT NOT NULL, `paidAt` INTEGER, `createdAt` INTEGER NOT NULL, `failureReason` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                fun safeExec(sql: String) {
                    try {
                        db.execSQL(sql)
                    } catch (_: Exception) {
                    }
                }
                safeExec("ALTER TABLE local_account ADD COLUMN adminWhatsappNumber TEXT NOT NULL DEFAULT '967778383570'")
                safeExec("ALTER TABLE local_account ADD COLUMN transferInstructions TEXT NOT NULL DEFAULT 'التحويل البنكي / الحوالة: يرجى التحويل وإرسال صورة إيصال الدفع عبر واتساب لإتمام التفعيل بعد مراجعة الأدمن.'")
                safeExec("ALTER TABLE cached_payments ADD COLUMN clientUuid TEXT NOT NULL DEFAULT ''")
                safeExec("ALTER TABLE cached_payments ADD COLUMN planName TEXT NOT NULL DEFAULT ''")
                safeExec("ALTER TABLE cached_payments ADD COLUMN billingPeriod TEXT NOT NULL DEFAULT 'MONTHLY'")
                safeExec("ALTER TABLE cached_payments ADD COLUMN transferReference TEXT NOT NULL DEFAULT ''")
                safeExec("ALTER TABLE cached_payments ADD COLUMN userNote TEXT NOT NULL DEFAULT ''")
                safeExec("ALTER TABLE cached_payments ADD COLUMN isSyncedToServer INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                fun safeExec(sql: String) {
                    try {
                        db.execSQL(sql)
                    } catch (_: Exception) {
                    }
                }
                safeExec("ALTER TABLE local_account ADD COLUMN isAdmin INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): SyncDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SyncDatabase::class.java,
                    "core_sync_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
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
