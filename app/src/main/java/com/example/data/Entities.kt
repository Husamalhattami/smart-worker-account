package com.example.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(tableName = "salary_settings")
data class SalarySettings(
    @PrimaryKey val id: Int = 1,
    val monthlySalary: Double = 150000.0,
    val startWorkDate: Long = System.currentTimeMillis(),
    val stopWorkDate: Long? = null,
    val currency: String = "ريال يمني",
    val standardSpendingAmount: Double = 2000.0,
    val priorAbsenceCount: Int = 0,
    val priorSpendingsAmount: Double = 0.0,
    val priorDrawsAmount: Double = 0.0,
    val dailyReminderEnabled: Boolean = true,
    val dailyReminderHour: Int = 5,
    val dailyReminderMinute: Int = 0,
    val employeeName: String = "",
    val voiceEnabled: Boolean = false,
    val openingBalance: Double = 0.0,
    val securityEnabled: Boolean = false,
    val securityPin: String = "",
    val biometricEnabled: Boolean = false,
    val autoAddDailySpending: Boolean = false,
    val isSpendingDeductedFromSalary: Boolean = true,
    val isWorkPaused: Boolean = false,
    val themeMode: String = "SYSTEM",
    val appLanguage: String = "ar",
    val workMode: String = "MONTHLY", // "MONTHLY" (بالشهر) or "PIECE" (بالقطعة)
    val employeeNumber: Int = 0, // 0 = legacy unassigned, >=101 = immutable locked employee number
    val contactPhone: String = "",
    val contactEmail: String = "",
    val employeeNotes: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING"
)

@Entity(
    tableName = "transactions",
    indices = [Index(value = ["clientUuid"], unique = true)]
)
data class Transaction(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val type: String, // "SPENDING" (صرفة), "DRAW" (سحبية), "ABSENCE" (غياب), "DEPOSIT" (إيداع/دفعة للحساب), "PIECE_WORK" (إنتاج بالقطعة)
    val amount: Double,
    val timestamp: Long = System.currentTimeMillis(),
    val voiceNotePath: String? = null,
    val voiceText: String? = null,
    val pieceName: String? = null,
    val pieceQuantity: Double = 0.0,
    val pieceUnitPrice: Double = 0.0,
    val clientUuid: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING",
    val isDeleted: Boolean = false,
    val withSpending: Boolean = true,
    val lockedClosureUuid: String? = null
)

@Entity(tableName = "currencies")
data class CurrencyItem(
    @PrimaryKey val id: String,
    val name: String,
    val symbol: String,
    val flag: String = "",
    val isCustom: Boolean = false
)

@Entity(
    tableName = "salary_histories",
    indices = [Index(value = ["clientUuid"], unique = true)]
)
data class SalaryHistory(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val monthlySalary: Double,
    val dailyRate: Double = monthlySalary / 30.0,
    val effectiveStartDate: Long,
    val note: String = "",
    val clientUuid: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING",
    val isDeleted: Boolean = false
)

@Entity(
    tableName = "spending_histories",
    indices = [Index(value = ["clientUuid"], unique = true)]
)
data class SpendingHistory(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val dailyAmount: Double,
    val effectiveStartDate: Long,
    val note: String = "",
    val clientUuid: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING",
    val isDeleted: Boolean = false
)

@Entity(
    tableName = "leave_records",
    indices = [Index(value = ["clientUuid"], unique = true)]
)
data class LeaveRecord(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val startDate: Long,
    val endDate: Long? = null, // null means ongoing/open leave (عدها لم تنتهي)
    val reason: String = "إجازة",
    val createdAt: Long = System.currentTimeMillis(),
    val clientUuid: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING",
    val isDeleted: Boolean = false
)

@Entity(
    tableName = "piece_types",
    indices = [Index(value = ["clientUuid"], unique = true)]
)
data class PieceType(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val unitPrice: Double,
    val createdAt: Long = System.currentTimeMillis(),
    val clientUuid: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING",
    val isDeleted: Boolean = false
)

@Entity(
    tableName = "weekly_work_schedules",
    indices = [Index(value = ["clientUuid"], unique = true)]
)
data class WeeklyWorkScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String = "",
    val hoursPerDay: Double = 12.0,
    val daysOfWeekCsv: String = "", // Comma-separated java.util.Calendar DAY_OF_WEEK ints (1..7)
    val isActive: Boolean = true,
    val clientUuid: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING",
    val isDeleted: Boolean = false
)

@Entity(
    tableName = "account_closures",
    indices = [
        Index(value = ["clientUuid"], unique = true),
        Index(value = ["workerKey", "periodEndMs"])
    ]
)
data class AccountClosureEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val clientUuid: String = UUID.randomUUID().toString(),
    val workerKey: String = "default",
    val periodStartMs: Long,
    val periodEndMs: Long,
    val netBalanceCarriedForward: Double,
    val earnedTotal: Double = 0.0,
    val spendingTotal: Double = 0.0,
    val drawTotal: Double = 0.0,
    val depositTotal: Double = 0.0,
    val absenceDeductionTotal: Double = 0.0,
    val settlementTxUuid: String = "",
    val note: String = "",
    val closedByUserId: String = "",
    val closedAtMs: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING",
    val isLocked: Boolean = true
)
