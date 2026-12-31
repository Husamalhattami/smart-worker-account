package com.example.data

import android.content.Context
import android.util.Log
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

class WriteAccessBlockedException(
    message: String = SyncManager.TRIAL_EXPIRED_MESSAGE
) : IllegalStateException(message)

class LockedPeriodWriteException(
    message: String = com.example.util.AccountClosureGuard.LOCKED_PERIOD_MESSAGE_AR
) : IllegalStateException(message)

class SalaryRepository(
    private val salaryDao: SalaryDao,
    private val transactionDao: TransactionDao,
    private val currencyDao: CurrencyDao,
    private val salaryHistoryDao: SalaryHistoryDao,
    private val leaveDao: LeaveDao,
    private val pieceTypeDao: PieceTypeDao,
    private val spendingHistoryDao: SpendingHistoryDao? = null,
    private val accountClosureDao: AccountClosureDao? = null
) {
    private object SystemWriteElement : AbstractCoroutineContextElement(Key) {
        object Key : CoroutineContext.Key<SystemWriteElement>
    }

    companion object {
        private val appContextRef = AtomicReference<Context?>(null)
        private val writeAccessCheckerRef = AtomicReference<(suspend () -> String?)?>(null)

        fun bindAppContext(context: Context) {
            appContextRef.set(context.applicationContext)
        }

        internal fun setWriteAccessCheckerForTests(checker: (suspend () -> String?)?) {
            writeAccessCheckerRef.set(checker)
        }

        suspend fun <T> withSystemWriteAccess(block: suspend () -> T): T {
            return withContext(SystemWriteElement) {
                block()
            }
        }

        val DEFAULT_CURRENCIES: List<CurrencyItem> = listOf(
            CurrencyItem("YER", "ريال يمني", "ر.ي", "🇾🇪"),
            CurrencyItem("SAR", "ريال سعودي", "ر.س", "🇸🇦"),
            CurrencyItem("USD", "دولار أمريكي", "$", "💵"),
            CurrencyItem("EGP", "جنيه مصري", "ج.م", "🇪🇬"),
            CurrencyItem("AED", "درهم إماراتي", "د.إ", "🇦🇪"),
            CurrencyItem("KWD", "دينار كويتي", "د.ك", "🇰🇼"),
            CurrencyItem("QAR", "ريال قطري", "ر.ق", "🇶🇦"),
            CurrencyItem("OMR", "ريال عماني", "ر.ع", "🇴🇲"),
            CurrencyItem("BHD", "دينار بحريني", "د.ب", "🇧🇭"),
            CurrencyItem("JOD", "دينار أردني", "د.أ", "🇯🇴"),
            CurrencyItem("IQD", "دينار عراقي", "د.ع", "🇮🇶"),
            CurrencyItem("SDG", "جنيه سوداني", "ج.س", "🇸🇩"),
            CurrencyItem("SYP", "ليرة سورية", "ل.س", "🇸🇾"),
            CurrencyItem("LBP", "ليرة لبنانية", "ل.ل", "🇱🇧"),
            CurrencyItem("EUR", "يورو", "€", "🇪🇺")
        )
    }

    private suspend fun checkWriteAllowed() {
        if (coroutineContext[SystemWriteElement.Key] != null) return
        val customChecker = writeAccessCheckerRef.get()
        if (customChecker != null) {
            val blockedMsg = customChecker()
            if (blockedMsg != null) {
                throw WriteAccessBlockedException(blockedMsg)
            }
            return
        }
        val ctx = appContextRef.get() ?: return
        val acc = SyncDatabase.getInstance(ctx).syncDao().getAccountDirect() ?: return
        if (!SyncManager.canPerformWriteOperation(ctx, acc)) {
            throw WriteAccessBlockedException(SyncManager.TRIAL_EXPIRED_MESSAGE)
        }
    }

    val salarySettings: Flow<SalarySettings?> = salaryDao.getSalarySettings()
        .catch { e ->
            Log.e("SalaryRepository", "Error reading salary settings", e)
            emit(SalarySettings())
        }

    val allTransactions: Flow<List<Transaction>> = transactionDao.getAllTransactions()
        .catch { e ->
            Log.e("SalaryRepository", "Error reading transactions", e)
            emit(emptyList())
        }

    val allCurrencies: Flow<List<CurrencyItem>> = currencyDao.getAllCurrencies()
        .catch { e ->
            Log.e("SalaryRepository", "Error reading currencies", e)
            emit(emptyList())
        }

    val salaryHistories: Flow<List<SalaryHistory>> = salaryHistoryDao.getAllSalaryHistories()
        .catch { e ->
            Log.e("SalaryRepository", "Error reading salary histories", e)
            emit(emptyList())
        }

    val spendingHistories: Flow<List<SpendingHistory>> =
        (spendingHistoryDao?.getAllSpendingHistories() ?: kotlinx.coroutines.flow.flowOf(emptyList()))
            .catch { e ->
                Log.e("SalaryRepository", "Error reading spending histories", e)
                emit(emptyList())
            }

    val allLeaves: Flow<List<LeaveRecord>> = leaveDao.getAllLeaves()
        .catch { e ->
            Log.e("SalaryRepository", "Error reading leaves", e)
            emit(emptyList())
        }

    val allPieceTypes: Flow<List<PieceType>> = pieceTypeDao.getAllPieceTypes()
        .catch { e ->
            Log.e("SalaryRepository", "Error reading piece types", e)
            emit(emptyList())
        }

    val accountClosures: Flow<List<AccountClosureEntity>> =
        (accountClosureDao?.getAllClosures() ?: kotlinx.coroutines.flow.flowOf(emptyList()))
            .catch { e ->
                Log.e("SalaryRepository", "Error reading account closures", e)
                emit(emptyList())
            }

    suspend fun getAllClosuresDirect(): List<AccountClosureEntity> =
        accountClosureDao?.getAllClosuresDirect() ?: emptyList()

    suspend fun getLatestClosedCutoffMs(): Long? =
        accountClosureDao?.getLatestClosedCutoffMs()

    suspend fun insertClosureIfAbsent(closure: AccountClosureEntity): Long {
        checkWriteAllowed()
        return accountClosureDao?.insertIfAbsent(closure) ?: -1L
    }

    suspend fun updateClosureSyncState(clientUuid: String, syncState: String) {
        accountClosureDao?.updateSyncState(clientUuid, syncState)
    }

    suspend fun reopenClosureLocally(closureUuid: String) {
        checkWriteAllowed()
        accountClosureDao?.markClosureReopened(closureUuid)
        transactionDao.clearLockedClosureUuid(closureUuid)
    }

    suspend fun getAllPieceTypesDirect(): List<PieceType> {
        return try {
            pieceTypeDao.getAllPieceTypesDirect()
        } catch (e: Exception) {
            Log.e("SalaryRepository", "Error getting piece types direct", e)
            emptyList()
        }
    }

    suspend fun insertPieceType(pieceType: PieceType) {
        checkWriteAllowed()
        pieceTypeDao.insertPieceType(pieceType)
    }

    suspend fun updatePieceType(pieceType: PieceType) {
        checkWriteAllowed()
        pieceTypeDao.updatePieceType(pieceType)
    }

    suspend fun getPieceTypeByIdDirect(id: Int): PieceType? =
        pieceTypeDao.getPieceTypeByIdDirect(id)

    suspend fun deletePieceTypeById(id: Int) {
        checkWriteAllowed()
        pieceTypeDao.softDeletePieceTypeById(id)
    }

    suspend fun deleteAllPieceTypes() {
        checkWriteAllowed()
        pieceTypeDao.deleteAllPieceTypes()
    }

    suspend fun getAllLeavesDirect(): List<LeaveRecord> {
        return try {
            leaveDao.getAllLeavesDirect()
        } catch (e: Exception) {
            Log.e("SalaryRepository", "Error getting leaves direct", e)
            emptyList()
        }
    }

    suspend fun insertLeave(leave: LeaveRecord) {
        checkWriteAllowed()
        leaveDao.insertLeave(leave)
    }

    suspend fun updateLeave(leave: LeaveRecord) {
        checkWriteAllowed()
        leaveDao.updateLeave(leave)
    }

    suspend fun getLeaveByIdDirect(id: Int): LeaveRecord? =
        leaveDao.getLeaveByIdDirect(id)

    suspend fun deleteLeaveById(id: Int) {
        checkWriteAllowed()
        leaveDao.softDeleteLeaveById(id)
    }

    suspend fun deleteAllLeaves() {
        checkWriteAllowed()
        leaveDao.deleteAllLeaves()
    }

    suspend fun getAllSalaryHistoriesDirect(): List<SalaryHistory> =
        salaryHistoryDao.getAllSalaryHistoriesDirect()

    suspend fun insertSalaryHistory(history: SalaryHistory) {
        checkWriteAllowed()
        salaryHistoryDao.insertSalaryHistory(history)
    }

    suspend fun getSalaryHistoryByIdDirect(id: Int): SalaryHistory? =
        salaryHistoryDao.getSalaryHistoryByIdDirect(id)

    suspend fun deleteSalaryHistoryById(id: Int) {
        checkWriteAllowed()
        salaryHistoryDao.softDeleteSalaryHistoryById(id)
    }

    suspend fun deleteAllSalaryHistories() {
        checkWriteAllowed()
        salaryHistoryDao.deleteAllSalaryHistories()
    }

    suspend fun getAllSpendingHistoriesDirect(): List<SpendingHistory> =
        spendingHistoryDao?.getAllSpendingHistoriesDirect() ?: emptyList()

    suspend fun insertSpendingHistory(history: SpendingHistory) {
        checkWriteAllowed()
        spendingHistoryDao?.insertSpendingHistory(history)
    }

    suspend fun getSpendingHistoryByIdDirect(id: Int): SpendingHistory? =
        spendingHistoryDao?.getSpendingHistoryByIdDirect(id)

    suspend fun deleteSpendingHistoryById(id: Int) {
        checkWriteAllowed()
        spendingHistoryDao?.softDeleteSpendingHistoryById(id)
    }

    suspend fun deleteAllSpendingHistories() {
        checkWriteAllowed()
        spendingHistoryDao?.deleteAllSpendingHistories()
    }

    suspend fun seedInitialSalaryHistoryIfEmpty() {
        // Removed hardcoded July/August 2026 default salary history seeding to avoid corrupting user calculations.
    }

    suspend fun seedDefaultCurrenciesIfEmpty() {
        try {
            if (currencyDao.getCurrencyCount() == 0) {
                currencyDao.insertCurrencies(DEFAULT_CURRENCIES)
            }
        } catch (e: Exception) {
            Log.e("SalaryRepository", "Error seeding currencies", e)
        }
    }

    suspend fun insertCurrency(currency: CurrencyItem) {
        checkWriteAllowed()
        currencyDao.insertCurrency(currency)
    }

    suspend fun deleteCurrency(currency: CurrencyItem) {
        checkWriteAllowed()
        currencyDao.deleteCurrency(currency)
    }

    suspend fun getSalarySettingsDirect(): SalarySettings? {
        return salaryDao.getSalarySettingsDirect()
    }

    suspend fun getAllTransactionsDirect(): List<Transaction> {
        return transactionDao.getAllTransactionsDirect()
    }

    suspend fun insertOrUpdateSalarySettings(settings: SalarySettings) {
        checkWriteAllowed()
        salaryDao.insertOrUpdateSalarySettings(settings)
    }

    suspend fun insertTransaction(
        transaction: Transaction,
        allowInternalClosureSettlement: Boolean = false
    ) {
        checkWriteAllowed()
        val closures = getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
        if (closures.isNotEmpty() && !allowInternalClosureSettlement) {
            val existing = if (transaction.id > 0) {
                transactionDao.getTransactionByIdDirect(transaction.id)
            } else {
                transactionDao.getTransactionByClientUuid(transaction.clientUuid)
            }
            val check = if (existing != null) {
                com.example.util.AccountClosureGuard.canMutateTransaction(existing, transaction.timestamp, closures)
            } else {
                com.example.util.AccountClosureGuard.canInsertTransactionAt(
                    timestampMs = transaction.timestamp,
                    type = transaction.type,
                    closures = closures,
                    allowInternalSettlementCreation = false
                )
            }
            if (check is com.example.util.ClosureGuardResult.Blocked) {
                throw LockedPeriodWriteException(check.messageAr)
            }
        }
        transactionDao.insertTransaction(transaction)
    }

    suspend fun deleteTransaction(transaction: Transaction) {
        checkWriteAllowed()
        val closures = getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
        if (closures.isNotEmpty() || !transaction.lockedClosureUuid.isNullOrBlank()) {
            val existing = if (transaction.id > 0) {
                transactionDao.getTransactionByIdDirect(transaction.id) ?: transaction
            } else {
                transaction
            }
            val check = com.example.util.AccountClosureGuard.canMutateTransaction(existing, null, closures)
            if (check is com.example.util.ClosureGuardResult.Blocked) {
                throw LockedPeriodWriteException(check.messageAr)
            }
        }
        transactionDao.softDeleteTransactionById(transaction.id)
    }

    suspend fun deleteTransactionById(id: Int) {
        checkWriteAllowed()
        val closures = getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
        if (closures.isNotEmpty()) {
            val existing = transactionDao.getTransactionByIdDirect(id)
            if (existing != null) {
                val check = com.example.util.AccountClosureGuard.canMutateTransaction(existing, null, closures)
                if (check is com.example.util.ClosureGuardResult.Blocked) {
                    throw LockedPeriodWriteException(check.messageAr)
                }
            }
        }
        transactionDao.softDeleteTransactionById(id)
    }

    suspend fun deleteAllTransactions() {
        checkWriteAllowed()
        val latestLocked = getLatestClosedCutoffMs()
        if (latestLocked != null && latestLocked > 0L) {
            throw LockedPeriodWriteException(com.example.util.AccountClosureGuard.LOCKED_PERIOD_MESSAGE_AR)
        }
        transactionDao.deleteAllTransactions()
    }
}
