package com.example.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface SalaryDao {
    @Query("SELECT * FROM salary_settings WHERE id = 1 LIMIT 1")
    fun getSalarySettings(): Flow<SalarySettings?>

    @Query("SELECT * FROM salary_settings WHERE id = 1 LIMIT 1")
    suspend fun getSalarySettingsDirect(): SalarySettings?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateSalarySettings(settings: SalarySettings)
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions WHERE isDeleted = 0 ORDER BY timestamp DESC")
    fun getAllTransactions(): Flow<List<Transaction>>

    @Query("SELECT * FROM transactions WHERE isDeleted = 0 ORDER BY timestamp DESC")
    suspend fun getAllTransactionsDirect(): List<Transaction>

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    suspend fun getAllTransactionsIncludingDeletedDirect(): List<Transaction>

    @Query("SELECT * FROM transactions WHERE syncState != 'SYNCED'")
    suspend fun getUnsyncedTransactions(): List<Transaction>

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getTransactionByIdDirect(id: Int): Transaction?

    @Query("SELECT * FROM transactions WHERE clientUuid = :clientUuid LIMIT 1")
    suspend fun getTransactionByClientUuid(clientUuid: String): Transaction?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(transaction: Transaction): Long

    @Query("UPDATE transactions SET isDeleted = 1, updatedAt = :updatedAt, syncState = 'PENDING' WHERE id = :id")
    suspend fun softDeleteTransactionById(id: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE transactions SET syncState = 'SYNCED' WHERE clientUuid IN (:clientUuids)")
    suspend fun markTransactionsSynced(clientUuids: List<String>)

    @Query("UPDATE transactions SET lockedClosureUuid = NULL WHERE lockedClosureUuid = :closureUuid")
    suspend fun clearLockedClosureUuid(closureUuid: String)

    @Delete
    suspend fun deleteTransaction(transaction: Transaction)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteTransactionById(id: Int)

    @Query("DELETE FROM transactions")
    suspend fun deleteAllTransactions()
}

@Dao
interface CurrencyDao {
    @Query("SELECT * FROM currencies ORDER BY name ASC")
    fun getAllCurrencies(): Flow<List<CurrencyItem>>

    @Query("SELECT * FROM currencies ORDER BY name ASC")
    suspend fun getAllCurrenciesDirect(): List<CurrencyItem>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCurrencies(currencies: List<CurrencyItem>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCurrency(currency: CurrencyItem)

    @Delete
    suspend fun deleteCurrency(currency: CurrencyItem)

    @Query("DELETE FROM currencies WHERE id = :id")
    suspend fun deleteCurrencyById(id: String)

    @Query("SELECT COUNT(*) FROM currencies")
    suspend fun getCurrencyCount(): Int
}

@Dao
interface SalaryHistoryDao {
    @Query("SELECT * FROM salary_histories WHERE isDeleted = 0 ORDER BY effectiveStartDate ASC")
    fun getAllSalaryHistories(): Flow<List<SalaryHistory>>

    @Query("SELECT * FROM salary_histories WHERE isDeleted = 0 ORDER BY effectiveStartDate ASC")
    suspend fun getAllSalaryHistoriesDirect(): List<SalaryHistory>

    @Query("SELECT * FROM salary_histories ORDER BY effectiveStartDate ASC")
    suspend fun getAllSalaryHistoriesIncludingDeletedDirect(): List<SalaryHistory>

    @Query("SELECT * FROM salary_histories WHERE id = :id LIMIT 1")
    suspend fun getSalaryHistoryByIdDirect(id: Int): SalaryHistory?

    @Query("SELECT * FROM salary_histories WHERE clientUuid = :clientUuid LIMIT 1")
    suspend fun getSalaryHistoryByClientUuid(clientUuid: String): SalaryHistory?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSalaryHistory(history: SalaryHistory): Long

    @Query("UPDATE salary_histories SET isDeleted = 1, updatedAt = :updatedAt, syncState = 'PENDING' WHERE id = :id")
    suspend fun softDeleteSalaryHistoryById(id: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM salary_histories WHERE id = :id")
    suspend fun deleteSalaryHistoryById(id: Int)

    @Query("DELETE FROM salary_histories")
    suspend fun deleteAllSalaryHistories()
}

@Dao
interface SpendingHistoryDao {
    @Query("SELECT * FROM spending_histories WHERE isDeleted = 0 ORDER BY effectiveStartDate ASC")
    fun getAllSpendingHistories(): Flow<List<SpendingHistory>>

    @Query("SELECT * FROM spending_histories WHERE isDeleted = 0 ORDER BY effectiveStartDate ASC")
    suspend fun getAllSpendingHistoriesDirect(): List<SpendingHistory>

    @Query("SELECT * FROM spending_histories ORDER BY effectiveStartDate ASC")
    suspend fun getAllSpendingHistoriesIncludingDeletedDirect(): List<SpendingHistory>

    @Query("SELECT * FROM spending_histories WHERE id = :id LIMIT 1")
    suspend fun getSpendingHistoryByIdDirect(id: Int): SpendingHistory?

    @Query("SELECT * FROM spending_histories WHERE clientUuid = :clientUuid LIMIT 1")
    suspend fun getSpendingHistoryByClientUuid(clientUuid: String): SpendingHistory?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSpendingHistory(history: SpendingHistory): Long

    @Query("UPDATE spending_histories SET isDeleted = 1, updatedAt = :updatedAt, syncState = 'PENDING' WHERE id = :id")
    suspend fun softDeleteSpendingHistoryById(id: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM spending_histories WHERE id = :id")
    suspend fun deleteSpendingHistoryById(id: Int)

    @Query("DELETE FROM spending_histories")
    suspend fun deleteAllSpendingHistories()
}

@Dao
interface LeaveDao {
    @Query("SELECT * FROM leave_records WHERE isDeleted = 0 ORDER BY startDate DESC")
    fun getAllLeaves(): Flow<List<LeaveRecord>>

    @Query("SELECT * FROM leave_records WHERE isDeleted = 0 ORDER BY startDate DESC")
    suspend fun getAllLeavesDirect(): List<LeaveRecord>

    @Query("SELECT * FROM leave_records ORDER BY startDate DESC")
    suspend fun getAllLeavesIncludingDeletedDirect(): List<LeaveRecord>

    @Query("SELECT * FROM leave_records WHERE id = :id LIMIT 1")
    suspend fun getLeaveByIdDirect(id: Int): LeaveRecord?

    @Query("SELECT * FROM leave_records WHERE clientUuid = :clientUuid LIMIT 1")
    suspend fun getLeaveByClientUuid(clientUuid: String): LeaveRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLeave(leave: LeaveRecord): Long

    @Update
    suspend fun updateLeave(leave: LeaveRecord)

    @Query("UPDATE leave_records SET isDeleted = 1, updatedAt = :updatedAt, syncState = 'PENDING' WHERE id = :id")
    suspend fun softDeleteLeaveById(id: Int, updatedAt: Long = System.currentTimeMillis())

    @Delete
    suspend fun deleteLeave(leave: LeaveRecord)

    @Query("DELETE FROM leave_records WHERE id = :id")
    suspend fun deleteLeaveById(id: Int)

    @Query("DELETE FROM leave_records")
    suspend fun deleteAllLeaves()
}

@Dao
interface PieceTypeDao {
    @Query("SELECT * FROM piece_types WHERE isDeleted = 0 ORDER BY createdAt ASC")
    fun getAllPieceTypes(): Flow<List<PieceType>>

    @Query("SELECT * FROM piece_types WHERE isDeleted = 0 ORDER BY createdAt ASC")
    suspend fun getAllPieceTypesDirect(): List<PieceType>

    @Query("SELECT * FROM piece_types ORDER BY createdAt ASC")
    suspend fun getAllPieceTypesIncludingDeletedDirect(): List<PieceType>

    @Query("SELECT * FROM piece_types WHERE id = :id LIMIT 1")
    suspend fun getPieceTypeByIdDirect(id: Int): PieceType?

    @Query("SELECT * FROM piece_types WHERE clientUuid = :clientUuid LIMIT 1")
    suspend fun getPieceTypeByClientUuid(clientUuid: String): PieceType?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPieceType(pieceType: PieceType): Long

    @Update
    suspend fun updatePieceType(pieceType: PieceType)

    @Query("UPDATE piece_types SET isDeleted = 1, updatedAt = :updatedAt, syncState = 'PENDING' WHERE id = :id")
    suspend fun softDeletePieceTypeById(id: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM piece_types WHERE id = :id")
    suspend fun deletePieceTypeById(id: Int)

    @Query("DELETE FROM piece_types")
    suspend fun deleteAllPieceTypes()
}

@Dao
interface WeeklyWorkScheduleDao {
    @Query("SELECT * FROM weekly_work_schedules WHERE isDeleted = 0 ORDER BY updatedAt DESC")
    fun getAllSchedules(): Flow<List<WeeklyWorkScheduleEntity>>

    @Query("SELECT * FROM weekly_work_schedules WHERE isDeleted = 0 ORDER BY updatedAt DESC")
    suspend fun getAllSchedulesDirect(): List<WeeklyWorkScheduleEntity>

    @Query("SELECT * FROM weekly_work_schedules WHERE clientUuid = :clientUuid LIMIT 1")
    suspend fun getByClientUuid(clientUuid: String): WeeklyWorkScheduleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(schedule: WeeklyWorkScheduleEntity): Long

    @Query("UPDATE weekly_work_schedules SET isDeleted = 1, isActive = 0, updatedAt = :updatedAt, syncState = 'PENDING' WHERE clientUuid = :clientUuid")
    suspend fun softDeleteByClientUuid(clientUuid: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM weekly_work_schedules")
    suspend fun deleteAll()
}

@Dao
interface AccountClosureDao {
    @Query("SELECT * FROM account_closures ORDER BY periodEndMs DESC")
    fun getAllClosures(): Flow<List<AccountClosureEntity>>

    @Query("SELECT * FROM account_closures ORDER BY periodEndMs DESC")
    suspend fun getAllClosuresDirect(): List<AccountClosureEntity>

    @Query("SELECT * FROM account_closures WHERE clientUuid = :clientUuid LIMIT 1")
    suspend fun getByClientUuid(clientUuid: String): AccountClosureEntity?

    @Query("SELECT MAX(periodEndMs) FROM account_closures WHERE isLocked = 1")
    suspend fun getLatestClosedCutoffMs(): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(closure: AccountClosureEntity): Long

    @Query("UPDATE account_closures SET syncState = :syncState WHERE clientUuid = :clientUuid")
    suspend fun updateSyncState(clientUuid: String, syncState: String)

    @Query("UPDATE account_closures SET isLocked = 0 WHERE clientUuid = :clientUuid")
    suspend fun markClosureReopened(clientUuid: String)

    @Query("DELETE FROM account_closures")
    suspend fun deleteAll()
}
