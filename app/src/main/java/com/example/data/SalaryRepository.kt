package com.example.data

import androidx.room.withTransaction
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

class SalaryRepository(
    private val salaryDao: SalaryDao,
    private val transactionDao: TransactionDao,
    private val currencyDao: CurrencyDao,
    private val salaryHistoryDao: SalaryHistoryDao,
    private val leaveDao: LeaveDao,
    private val pieceTypeDao: PieceTypeDao,
    private val spendingHistoryDao: SpendingHistoryDao? = null,
    private val database: AppDatabase? = null,
    private val dailyReportApprovalDao: DailyReportApprovalDao? = null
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
        val ctx = appContextRef.get()
            ?: throw WriteAccessBlockedException("تعذر التحقق من حالة الاشتراك. يرجى إعادة فتح التطبيق والمحاولة مجدداً.")
        val acc = SyncDatabase.getInstance(ctx).syncDao().getAccountDirect()
            ?: throw WriteAccessBlockedException("تعذر العثور على حساب الاشتراك المحلي. يرجى مزامنة الحساب قبل إجراء التعديلات.")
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

    /** Approved daily reports are stored separately from financial settlement transactions. */
    val dailyReportApprovals: Flow<List<DailyReportApproval>> =
        (dailyReportApprovalDao?.observeAllApprovals() ?: kotlinx.coroutines.flow.flowOf(emptyList()))
            .catch { e ->
                Log.e("SalaryRepository", "Error reading daily report approvals", e)
                emit(emptyList())
            }

    suspend fun getDailyReportApprovalForDate(reportDate: Long): DailyReportApproval? =
        dailyReportApprovalDao?.getApprovalForDate(reportDate)

    suspend fun getAllDailyReportApprovalsDirect(): List<DailyReportApproval> =
        dailyReportApprovalDao?.getAllApprovalsDirect() ?: emptyList()

    suspend fun hasDailyReportApprovalInRange(startDate: Long, endDate: Long?): Boolean =
        dailyReportApprovalDao?.hasApprovalInRange(startDate, endDate) ?: false

    /** Runs report snapshot reads and approval insertion in one Room transaction. */
    suspend fun <T> withDailyReportApprovalTransaction(block: suspend () -> T): T {
        val db = database ?: throw IllegalStateException("Room database is required for daily report approval.")
        return db.withTransaction { block() }
    }

    /** Inserts an approval inside an existing report transaction; callers must use the transaction wrapper. */
    suspend fun insertDailyReportApprovalWithinTransaction(approval: DailyReportApproval): Boolean {
        checkWriteAllowed()
        require(approval.reportDate > 0L) { "Invalid daily report date." }
        require(approval.approvedAt > 0L) { "Invalid daily report approval timestamp." }
        require(approval.reportSnapshotJson.isNotBlank()) { "Daily report snapshot is required." }
        val dao = dailyReportApprovalDao ?: throw IllegalStateException("Daily report approval storage is not available.")
        return dao.insertApprovalIfAbsent(approval.copy(id = 0, syncState = "PENDING")) != -1L
    }

    /** Saves an immutable daily-report snapshot once, with date check and insert in one Room transaction. */
    suspend fun insertDailyReportApprovalIfAbsent(approval: DailyReportApproval): Boolean {
        checkWriteAllowed()
        require(approval.reportDate > 0L) { "Invalid daily report date." }
        require(approval.approvedAt > 0L) { "Invalid daily report approval timestamp." }
        require(approval.reportSnapshotJson.isNotBlank()) { "Daily report snapshot is required." }
        val dao = dailyReportApprovalDao ?: throw IllegalStateException("Daily report approval storage is not available.")
        val db = database ?: throw IllegalStateException("Room database is required for daily report approval.")
        return db.withTransaction {
            if (dao.getApprovalForDate(approval.reportDate) != null) false
            else dao.insertApprovalIfAbsent(approval.copy(id = 0, syncState = "PENDING")) != -1L
        }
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

    suspend fun insertTransaction(transaction: Transaction) {
        checkWriteAllowed()
        transactionDao.insertTransaction(transaction)
    }

    /**
     * Inserts a financial closure marker exactly once across retries and concurrent taps.
     * Returns false when another request already created the same client UUID.
     */
    suspend fun insertTransactionIfAbsent(transaction: Transaction): Boolean {
        checkWriteAllowed()
        return transactionDao.insertTransactionIfAbsent(transaction) != -1L
    }

    /**
     * Commits the opening baseline, settlement marker, and next-period settings atomically.
     * The unique client UUID makes retries idempotent; sync is queued only after commit.
     */
    suspend fun saveFinancialSettlementAtomically(
        openingBaseline: Transaction?,
        settlement: Transaction,
        nextPeriodSettings: SalarySettings
    ): Transaction {
        checkWriteAllowed()
        val db = database ?: throw IllegalStateException("Room database is required for atomic financial settlement.")
        return db.withTransaction {
            openingBaseline?.let { transactionDao.insertTransaction(it) }
            val existingSettlement = transactionDao.getTransactionByClientUuid(settlement.clientUuid)
            val committedSettlement = when {
                existingSettlement == null -> settlement.also { transactionDao.insertTransaction(it) }
                existingSettlement.isDeleted -> existingSettlement.copy(
                    type = settlement.type,
                    amount = settlement.amount,
                    timestamp = settlement.timestamp,
                    voiceText = settlement.voiceText,
                    isDeleted = false,
                    updatedAt = System.currentTimeMillis(),
                    syncState = "PENDING"
                ).also { transactionDao.insertTransaction(it) }
                else -> existingSettlement
            }
            salaryDao.insertOrUpdateSalarySettings(
                nextPeriodSettings.copy(openingBalance = committedSettlement.amount)
            )
            committedSettlement
        }
    }

    /** Keep repaired settlement markers and their matching opening balance in one local commit. */
    suspend fun saveSettlementRepairsAtomically(
        settlements: List<Transaction>,
        updatedSettings: SalarySettings?
    ) {
        if (settlements.isEmpty() && updatedSettings == null) return
        checkWriteAllowed()
        val db = database ?: throw IllegalStateException("Room database is required for atomic settlement repair.")
        db.withTransaction {
            settlements.forEach { transactionDao.insertTransaction(it) }
            updatedSettings?.let { salaryDao.insertOrUpdateSalarySettings(it) }
        }
    }

    suspend fun getTransactionByClientUuid(clientUuid: String): Transaction? =
        transactionDao.getTransactionByClientUuid(clientUuid)

    suspend fun deleteTransaction(transaction: Transaction) {
        checkWriteAllowed()
        transactionDao.softDeleteTransactionById(transaction.id)
    }

    suspend fun deleteTransactionById(id: Int) {
        checkWriteAllowed()
        transactionDao.softDeleteTransactionById(id)
    }

    suspend fun deleteAllTransactions() {
        checkWriteAllowed()
        transactionDao.deleteAllTransactions()
    }
}
