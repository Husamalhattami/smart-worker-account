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
    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    fun getAllTransactions(): Flow<List<Transaction>>

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    suspend fun getAllTransactionsDirect(): List<Transaction>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(transaction: Transaction)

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

    @Query("SELECT COUNT(*) FROM currencies")
    suspend fun getCurrencyCount(): Int
}

@Dao
interface SalaryHistoryDao {
    @Query("SELECT * FROM salary_histories ORDER BY effectiveStartDate ASC")
    fun getAllSalaryHistories(): Flow<List<SalaryHistory>>

    @Query("SELECT * FROM salary_histories ORDER BY effectiveStartDate ASC")
    suspend fun getAllSalaryHistoriesDirect(): List<SalaryHistory>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSalaryHistory(history: SalaryHistory)

    @Query("DELETE FROM salary_histories WHERE id = :id")
    suspend fun deleteSalaryHistoryById(id: Int)

    @Query("DELETE FROM salary_histories")
    suspend fun deleteAllSalaryHistories()
}

@Dao
interface LeaveDao {
    @Query("SELECT * FROM leave_records ORDER BY startDate DESC")
    fun getAllLeaves(): Flow<List<LeaveRecord>>

    @Query("SELECT * FROM leave_records ORDER BY startDate DESC")
    suspend fun getAllLeavesDirect(): List<LeaveRecord>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLeave(leave: LeaveRecord)

    @Update
    suspend fun updateLeave(leave: LeaveRecord)

    @Delete
    suspend fun deleteLeave(leave: LeaveRecord)

    @Query("DELETE FROM leave_records WHERE id = :id")
    suspend fun deleteLeaveById(id: Int)

    @Query("DELETE FROM leave_records")
    suspend fun deleteAllLeaves()
}

@Dao
interface PieceTypeDao {
    @Query("SELECT * FROM piece_types ORDER BY createdAt ASC")
    fun getAllPieceTypes(): Flow<List<PieceType>>

    @Query("SELECT * FROM piece_types ORDER BY createdAt ASC")
    suspend fun getAllPieceTypesDirect(): List<PieceType>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPieceType(pieceType: PieceType)

    @Update
    suspend fun updatePieceType(pieceType: PieceType)

    @Query("DELETE FROM piece_types WHERE id = :id")
    suspend fun deletePieceTypeById(id: Int)

    @Query("DELETE FROM piece_types")
    suspend fun deleteAllPieceTypes()
}
