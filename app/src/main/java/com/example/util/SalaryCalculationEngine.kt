package com.example.util

import com.example.data.DailyReportApproval
import com.example.data.LeaveRecord
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.SpendingHistory
import com.example.data.Transaction
import com.example.sync.MoneyUtils
import com.example.viewmodel.PieceProductionSummary
import com.example.viewmodel.SalaryMetrics
import java.util.Calendar
import java.util.UUID

data class WorkerBalanceBreakdownResult(
    val netBalance: Double,
    val totalEarned: Double,
    val totalDeductions: Double,
    val totalPieces: Double,
    val accumulatedEarned: Double = totalEarned,
    val todayPendingEarned: Double = 0.0
)

private data class DailyApprovalAwareEarnings(
    val grossEarned: Double,
    val absenceDeductions: Double,
    val netEarned: Double
)

data class SettlementComputation(
    val effectiveCutoffMs: Long,
    val nextPeriodStartMs: Long,
    val openingBaselineTxToInsert: Transaction?,
    val settlementAmount: Double,
    val priorStartMidnightMs: Long
)

data class SettlementRepairResult(
    val updatedSettlements: List<Transaction>,
    val updatedOpeningBalance: Double?,
    val changed: Boolean
)

object SalaryCalculationEngine {

    /**
     * Validates and calculates one piece-work transaction at the ledger's two-decimal precision.
     * Returns null for non-finite, non-positive, under-cent, or overflowing inputs.
     */
    fun calculatePieceWorkAmount(quantity: Double, unitPrice: Double): Double? {
        if (!quantity.isFinite() || quantity <= 0.0 || !unitPrice.isFinite()) return null
        val normalizedPrice = MoneyUtils.roundMoney2(unitPrice)
        if (normalizedPrice <= 0.0) return null
        // Decimal multiplication avoids binary floating-point drift at half-cent boundaries
        // (for example 1.5 × 823.05 must round HALF_UP to 1234.58).
        val decimalAmount = java.math.BigDecimal.valueOf(quantity)
            .multiply(java.math.BigDecimal.valueOf(normalizedPrice))
            .setScale(2, java.math.RoundingMode.HALF_UP)
        val amount = decimalAmount.toDouble()
        if (!amount.isFinite() || amount <= 0.0) return null
        return amount
    }

    private fun safeSignedAmount(value: Double): Double = value.takeIf { it.isFinite() } ?: 0.0
    private fun safeNonNegativeAmount(value: Double): Double = value.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

    fun startOfDayMs(timestampMs: Long): Long {
        return Calendar.getInstance().apply {
            timeInMillis = timestampMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun canClosePeriodThrough(cutoffDateMs: Long, nowMs: Long): Boolean {
        return startOfDayMs(cutoffDateMs) < startOfDayMs(nowMs)
    }

    fun settlementClosureClientUuid(workerKey: String, cutoffDateMs: Long): String {
        val normalizedWorkerKey = workerKey.trim().ifBlank { "default" }
        val normalizedDay = startOfDayMs(cutoffDateMs)
        return UUID.nameUUIDFromBytes(
            "settlement:$normalizedWorkerKey:$normalizedDay".toByteArray(Charsets.UTF_8)
        ).toString()
    }

    fun endOfDayMs(timestampMs: Long): Long {
        return Calendar.getInstance().apply {
            timeInMillis = timestampMs
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
    }

    fun effectiveCutoffEndMs(nowMs: Long, stopWorkDate: Long?): Long {
        val todayEnd = endOfDayMs(nowMs)
        val stopEnd = stopWorkDate?.let(::endOfDayMs) ?: Long.MAX_VALUE
        return minOf(todayEnd, stopEnd)
    }

    fun isSameLocalDay(ms1: Long, ms2: Long): Boolean {
        return startOfDayMs(ms1) == startOfDayMs(ms2)
    }

    /** A settlement timestamp is the immutable end boundary for all earlier financial rows. */
    fun isFinancialDateClosed(timestampMs: Long, txList: List<Transaction>): Boolean {
        return txList.any { !it.isDeleted && it.type == "SETTLEMENT" && it.amount.isFinite() && timestampMs <= it.timestamp }
    }

    fun isSystemManagedFinancialTransaction(transaction: Transaction): Boolean =
        transaction.type == "OPENING_BALANCE" || transaction.type == "SETTLEMENT"

    fun isValidManualTransaction(type: String, amount: Double): Boolean {
        if (!amount.isFinite()) return false
        return when (type) {
            "SPENDING", "DRAW", "DEPOSIT", "BONUS", "DEDUCTION" ->
                amount > 0.0 && MoneyUtils.roundMoney2(amount) > 0.0
            "ABSENCE" -> amount == 0.0 || (amount in 0.0..12.0 && MoneyUtils.roundMoney2(amount) > 0.0)
            else -> false
        }
    }

    fun isValidEditableFinancialTransaction(transaction: Transaction): Boolean {
        if (isSystemManagedFinancialTransaction(transaction)) return false
        if (!isValidFinancialTransaction(transaction)) return false
        return when (transaction.type) {
            "SPENDING", "DRAW", "DEPOSIT", "BONUS", "DEDUCTION" ->
                transaction.amount > 0.0 && MoneyUtils.roundMoney2(transaction.amount) > 0.0
            "ABSENCE" -> transaction.amount == 0.0 ||
                (transaction.amount in 0.0..12.0 && MoneyUtils.roundMoney2(transaction.amount) > 0.0)
            // Preserve legacy piece-work rows whose stored amount predates unit-price snapshots.
            "PIECE_WORK" -> if (transaction.pieceQuantity != 0.0 || transaction.pieceUnitPrice != 0.0) {
                hasValidPieceWorkSnapshot(transaction) && calculatePieceWorkAmount(transaction.pieceQuantity, transaction.pieceUnitPrice) != null
            } else {
                transaction.amount.isFinite() && MoneyUtils.roundMoney2(transaction.amount) > 0.0
            }
            else -> false
        }
    }

    fun canDeleteFinancialTransaction(transaction: Transaction, allTransactions: List<Transaction>): Boolean =
        !transaction.isDeleted &&
            !isSystemManagedFinancialTransaction(transaction) &&
            !isFinancialDateClosed(transaction.timestamp, allTransactions)

    fun canEditFinancialTransaction(
        existing: Transaction,
        updated: Transaction,
        allTransactions: List<Transaction>
    ): Boolean =
        !existing.isDeleted &&
            existing.clientUuid == updated.clientUuid &&
            existing.type == updated.type &&
            !isSystemManagedFinancialTransaction(existing) &&
            !isFinancialDateClosed(existing.timestamp, allTransactions) &&
            !isFinancialDateClosed(updated.timestamp, allTransactions) &&
            updated.timestamp > 0L &&
            isValidEditableFinancialTransaction(updated)

    fun hasValidPieceWorkSnapshot(transaction: Transaction): Boolean =
        transaction.type == "PIECE_WORK" &&
            calculatePieceWorkAmount(transaction.pieceQuantity, transaction.pieceUnitPrice) != null

    /** Authoritative two-decimal amount used in cloud sync payloads. */
    fun financialAmountForSync(transaction: Transaction): Double =
        if (hasValidPieceWorkSnapshot(transaction)) {
            calculatePieceWorkAmount(transaction.pieceQuantity, transaction.pieceUnitPrice) ?: 0.0
        } else {
            MoneyUtils.roundMoney2(transaction.amount)
        }

    /** Reject malformed ledger rows before they can poison financial totals. */
    fun isValidFinancialTransaction(tx: Transaction): Boolean {
        if (tx.isDeleted || !tx.amount.isFinite()) return false
        if (tx.type == "OPENING_BALANCE" || tx.type == "SETTLEMENT") return true
        if (tx.type == "ABSENCE") return tx.amount.isFinite() && (tx.amount == 0.0 || (tx.amount in 0.0..12.0 && MoneyUtils.roundMoney2(tx.amount) > 0.0))
        if (tx.type == "PIECE_WORK") {
            if (!tx.pieceQuantity.isFinite() || tx.pieceQuantity < 0.0 ||
                !tx.pieceUnitPrice.isFinite() || tx.pieceUnitPrice < 0.0
            ) return false
            if (hasValidPieceWorkSnapshot(tx)) return resolvePieceWorkAmount(tx) > 0.0
            // Legacy local rows may contain a stored amount without a complete unit-price snapshot.
            return MoneyUtils.roundMoney2(tx.amount) > 0.0
        }
        return tx.type in setOf("SPENDING", "DRAW", "DEPOSIT", "BONUS", "DEDUCTION") &&
            tx.amount.isFinite() && MoneyUtils.roundMoney2(tx.amount) > 0.0
    }

    /** Use quantity × unit price as the authoritative value for structured piece-work rows. */
    fun resolvePieceWorkAmount(tx: Transaction): Double {
        if (tx.type != "PIECE_WORK" || !tx.pieceQuantity.isFinite() || tx.pieceQuantity < 0.0 ||
            !tx.pieceUnitPrice.isFinite() || tx.pieceUnitPrice < 0.0
        ) return 0.0
        if (hasValidPieceWorkSnapshot(tx)) {
            return calculatePieceWorkAmount(tx.pieceQuantity, tx.pieceUnitPrice) ?: 0.0
        }
        // Legacy amount-only rows remain readable and are not reinterpreted as zero.
        return if (tx.amount.isFinite() && tx.amount > 0.0) MoneyUtils.roundMoney2(tx.amount) else 0.0
    }

    fun formatDecimalInput(value: Double): String {
        if (!value.isFinite()) return ""
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
    }

    fun resolveDailyRateForDay(
        dayMidnightMs: Long,
        settings: SalarySettings,
        salaryHistories: List<SalaryHistory>
    ): Double {
        val activeHist = salaryHistories.asSequence()
            .filter { !it.isDeleted && it.dailyRate.isFinite() && it.dailyRate >= 0.0 && startOfDayMs(it.effectiveStartDate) <= dayMidnightMs }
            .maxWithOrNull(
                compareBy<SalaryHistory>(
                    { startOfDayMs(it.effectiveStartDate) },
                    { it.updatedAt },
                    { it.id }
                )
            )
        return activeHist?.dailyRate ?: if (settings.monthlySalary.isFinite() && settings.monthlySalary > 0) settings.monthlySalary / 30.0 else 0.0
    }

    fun resolveMonthlySalaryForDay(
        dayMidnightMs: Long,
        settings: SalarySettings,
        salaryHistories: List<SalaryHistory>
    ): Double {
        val activeHist = salaryHistories.asSequence()
            .filter { !it.isDeleted && it.monthlySalary.isFinite() && it.monthlySalary >= 0.0 && startOfDayMs(it.effectiveStartDate) <= dayMidnightMs }
            .maxWithOrNull(
                compareBy<SalaryHistory>(
                    { startOfDayMs(it.effectiveStartDate) },
                    { it.updatedAt },
                    { it.id }
                )
            )
        return activeHist?.monthlySalary ?: settings.monthlySalary.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    }

    fun resolveSpendingAmountForDay(
        dayMidnightMs: Long,
        settings: SalarySettings,
        spendingHistories: List<SpendingHistory>
    ): Double {
        val targetDay = startOfDayMs(dayMidnightMs)
        val activeHist = spendingHistories.asSequence()
            .filter { !it.isDeleted && it.dailyAmount.isFinite() && it.dailyAmount >= 0.0 && startOfDayMs(it.effectiveStartDate) <= targetDay }
            .maxWithOrNull(
                compareBy<SpendingHistory>(
                    { startOfDayMs(it.effectiveStartDate) },
                    { it.updatedAt },
                    { it.id }
                )
            )
        return activeHist?.dailyAmount ?: settings.standardSpendingAmount.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    }

    fun resolveDailyRateAtTimestamp(
        timestampMs: Long,
        settings: SalarySettings,
        salaryHistories: List<SalaryHistory>
    ): Double {
        val activeHist = salaryHistories.asSequence()
            .filter { !it.isDeleted && it.dailyRate.isFinite() && it.dailyRate >= 0.0 && it.effectiveStartDate <= timestampMs }
            .maxByOrNull { it.effectiveStartDate }
        return activeHist?.dailyRate ?: if (settings.monthlySalary.isFinite() && settings.monthlySalary > 0) settings.monthlySalary / 30.0 else 0.0
    }

    /**
     * From the explicit per-worker activation date, only approved completed days accrue.
     * Earnings before that boundary retain the legacy calculation so existing balances are not
     * silently erased, even when the first report approval happens several days later.
     */
    private fun calculateDailyApprovalAwareEarnings(
        legacyAutoAccrued: Double,
        isPieceMode: Boolean,
        startDateMs: Long,
        accrualEndExclusiveMs: Long,
        dailyReportApprovals: List<DailyReportApproval>,
        settings: SalarySettings,
        salaryHistories: List<SalaryHistory>,
        leaves: List<LeaveRecord>,
        pieceWorkTransactions: List<Transaction>,
        absenceTransactions: List<Transaction>,
        priorGrossEarned: Double,
        priorAbsenceDeduction: Double
    ): DailyApprovalAwareEarnings {
        val activationDate = settings.dailyApprovalStartDate?.let(::startOfDayMs)
            ?: return DailyApprovalAwareEarnings(
                grossEarned = if (isPieceMode) legacyAutoAccrued else priorGrossEarned,
                absenceDeductions = if (isPieceMode) 0.0 else priorAbsenceDeduction,
                netEarned = legacyAutoAccrued
            )
        if (activationDate >= accrualEndExclusiveMs) {
            return DailyApprovalAwareEarnings(
                grossEarned = if (isPieceMode) legacyAutoAccrued else priorGrossEarned,
                absenceDeductions = if (isPieceMode) 0.0 else priorAbsenceDeduction,
                netEarned = legacyAutoAccrued
            )
        }
        val boundary = maxOf(startOfDayMs(startDateMs), activationDate)

        val legacyGrossBeforeBoundary: Double
        val legacyAbsenceBeforeBoundary: Double
        if (isPieceMode) {
            legacyGrossBeforeBoundary = pieceWorkTransactions.asSequence()
                .filter { startOfDayMs(it.timestamp) < boundary }
                .sumOf(::resolvePieceWorkAmount)
            legacyAbsenceBeforeBoundary = 0.0
        } else {
            var grossAfterBoundary = 0.0
            val dayCal = Calendar.getInstance().apply { timeInMillis = boundary }
            while (dayCal.timeInMillis < accrualEndExclusiveMs) {
                val dayMs = dayCal.timeInMillis
                if (!LeaveUtils.isDayInLeave(dayMs, leaves)) {
                    grossAfterBoundary += resolveDailyRateForDay(dayMs, settings, salaryHistories)
                }
                dayCal.add(Calendar.DAY_OF_YEAR, 1)
            }
            val absenceAfterBoundary = absenceTransactions.asSequence()
                .filter {
                    val day = startOfDayMs(it.timestamp)
                    day >= boundary && day < accrualEndExclusiveMs
                }
                .sumOf { tx ->
                    val day = startOfDayMs(tx.timestamp)
                    AbsenceHours.normalize(tx.amount) *
                        (resolveDailyRateForDay(day, settings, salaryHistories) / 12.0)
                }
            legacyGrossBeforeBoundary = maxOf(0.0, priorGrossEarned - grossAfterBoundary)
            legacyAbsenceBeforeBoundary = maxOf(0.0, priorAbsenceDeduction - absenceAfterBoundary)
        }

        val approved = dailyReportApprovals.filter {
            val day = startOfDayMs(it.reportDate)
            day >= boundary && day < accrualEndExclusiveMs
        }
        val approvedGross = approved.sumOf { safeNonNegativeAmount(it.grossEarned) }
        val approvedDeductions = approved.sumOf { safeNonNegativeAmount(it.deductions) }
        val approvedNet = approved.sumOf { safeNonNegativeAmount(it.netEarned) }
        val legacyNet = if (isPieceMode) legacyGrossBeforeBoundary
            else maxOf(0.0, legacyGrossBeforeBoundary - legacyAbsenceBeforeBoundary)

        return DailyApprovalAwareEarnings(
            grossEarned = MoneyUtils.roundMoney2(legacyGrossBeforeBoundary + approvedGross),
            absenceDeductions = MoneyUtils.roundMoney2(legacyAbsenceBeforeBoundary + approvedDeductions),
            netEarned = MoneyUtils.roundMoney2(legacyNet + approvedNet)
        )
    }

    private fun applyDailyApprovalGate(
        legacyAutoAccrued: Double,
        isPieceMode: Boolean,
        startDateMs: Long,
        accrualEndExclusiveMs: Long,
        dailyReportApprovals: List<DailyReportApproval>,
        settings: SalarySettings,
        salaryHistories: List<SalaryHistory>,
        leaves: List<LeaveRecord>,
        pieceWorkTransactions: List<Transaction>,
        absenceTransactions: List<Transaction>,
        priorGrossEarned: Double,
        priorAbsenceDeduction: Double
    ): Double = calculateDailyApprovalAwareEarnings(
        legacyAutoAccrued, isPieceMode, startDateMs, accrualEndExclusiveMs,
        dailyReportApprovals, settings, salaryHistories, leaves,
        pieceWorkTransactions, absenceTransactions, priorGrossEarned, priorAbsenceDeduction
    ).netEarned

    fun calculateSalaryMetrics(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory> = emptyList(),
        leaves: List<LeaveRecord> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        dailyReportApprovals: List<DailyReportApproval> = emptyList()
    ): SalaryMetrics {
        val calStartRaw = Calendar.getInstance().apply { timeInMillis = settings.startWorkDate }
        val isIntradayStart = calStartRaw.get(Calendar.HOUR_OF_DAY) != 0 ||
            calStartRaw.get(Calendar.MINUTE) != 0 ||
            calStartRaw.get(Calendar.SECOND) != 0

        val startMidnightMs = startOfDayMs(settings.startWorkDate)
        val activePeriodStart = if (isIntradayStart) settings.startWorkDate else startMidnightMs
        val todayMidnightMs = startOfDayMs(nowMs)

        val effectiveEndMs = effectiveCutoffEndMs(nowMs, settings.stopWorkDate)
        val endMidnightMs = startOfDayMs(effectiveEndMs)

        val diffInDays = ((endMidnightMs - startMidnightMs) / 86_400_000L).toInt()
        val elapsedDays = if (startMidnightMs > endMidnightMs) 0 else diffInDays + 1

        val activeLeaves = leaves.filter { !it.isDeleted }
        val activeHistories = salaryHistories.filter { !it.isDeleted }
        val isPieceMode = settings.workMode == "PIECE"

        // Only active transactions within [activePeriodStart, effectiveEndMs], never deleted, never future/post-stop
        val activeTxList = txList.filter {
            isValidFinancialTransaction(it) &&
                it.timestamp >= activePeriodStart &&
                it.timestamp <= effectiveEndMs &&
                it.type != "SETTLEMENT" &&
                it.type != "OPENING_BALANCE" &&
                !(it.type == "ABSENCE" && !it.withSpending)
        }

        val pieceWorkTxs = activeTxList.filter { it.type == "PIECE_WORK" }
        val priorPieceWorkTxs = pieceWorkTxs.filter { startOfDayMs(it.timestamp) < todayMidnightMs }
        val todayPieceWorkTxs = pieceWorkTxs.filter { startOfDayMs(it.timestamp) == todayMidnightMs }
        val totalPiecesProduced = pieceWorkTxs.sumOf { it.pieceQuantity }
        val todayPiecesProduced = todayPieceWorkTxs.sumOf { it.pieceQuantity }

        var priorGrossEarned = 0.0
        var todayGrossEarned = 0.0
        var totalLeaveDays = 0
        var currentDailyRate = 0.0
        var absenceCount = 0.0
        var priorAbsenceDeduction = 0.0
        var todayAbsenceDeduction = 0.0

        if (!isPieceMode) {
            val dayCal = Calendar.getInstance().apply { timeInMillis = startMidnightMs }
            for (d in 0 until elapsedDays) {
                val dayMs = dayCal.timeInMillis
                if (LeaveUtils.isDayInLeave(dayMs, activeLeaves)) {
                    totalLeaveDays++
                } else {
                    val dayRate = resolveDailyRateForDay(dayMs, settings, activeHistories)
                    if (dayMs < todayMidnightMs) {
                        priorGrossEarned += dayRate
                    } else if (dayMs == todayMidnightMs) {
                        todayGrossEarned += dayRate
                    }
                }
                dayCal.add(Calendar.DAY_OF_YEAR, 1)
            }

            currentDailyRate = resolveDailyRateForDay(startOfDayMs(minOf(nowMs, effectiveEndMs)), settings, activeHistories)
            val currentHourlyRate = currentDailyRate / 12.0

            // Skip ABSENCE deductions on any day covered by an official LeaveRecord
            val validAbsenceTxs = activeTxList.filter { tx ->
                tx.type == "ABSENCE" && !LeaveUtils.isDayInLeave(startOfDayMs(tx.timestamp), activeLeaves)
            }

            val totalAbsenceHours = validAbsenceTxs.sumOf {
                AbsenceHours.normalize(it.amount)
            } + (maxOf(0, settings.priorAbsenceCount) * 12.0)

            for (tx in validAbsenceTxs) {
                val txDayMs = startOfDayMs(tx.timestamp)
                val txHours = AbsenceHours.normalize(tx.amount)
                val txRate = resolveDailyRateForDay(txDayMs, settings, activeHistories)
                val ded = txHours * (txRate / 12.0)
                if (txDayMs < todayMidnightMs) {
                    priorAbsenceDeduction += ded
                } else if (txDayMs == todayMidnightMs) {
                    todayAbsenceDeduction += ded
                }
            }
            // Prior absence count always belongs to accumulated prior days
            priorAbsenceDeduction += maxOf(0, settings.priorAbsenceCount) * 12.0 * currentHourlyRate

            absenceCount = totalAbsenceHours / 12.0
        }

        val totalSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount } + safeNonNegativeAmount(settings.priorSpendingsAmount)
        val totalDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount } + safeNonNegativeAmount(settings.priorDrawsAmount)
        val totalDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }
        val totalBonuses = activeTxList.filter { it.type == "BONUS" }.sumOf { it.amount }
        val totalOtherDeductions = activeTxList.filter { it.type == "DEDUCTION" }.sumOf { it.amount }

        val workedDays = if (isPieceMode) {
            pieceWorkTxs.map { startOfDayMs(it.timestamp) }.distinct().size.toDouble()
        } else {
            maxOf(0.0, elapsedDays.toDouble() - totalLeaveDays.toDouble() - absenceCount)
        }

        // Strict automatic day-rollover separation (Option A):
        // - Prior days (< todayMidnightMs) are accumulated and included in netBalance.
        // - Today's earnings (== todayMidnightMs) remain pending and are NOT added to accumulatedEarned
        //   or netBalance until the date automatically transitions to the next day.
        val automaticPriorAccrued = if (isPieceMode) {
            priorPieceWorkTxs.sumOf(::resolvePieceWorkAmount)
        } else {
            maxOf(0.0, priorGrossEarned - priorAbsenceDeduction)
        }
        val validAbsenceTxsForApprovalGate = activeTxList.filter { tx ->
            tx.type == "ABSENCE" && !LeaveUtils.isDayInLeave(startOfDayMs(tx.timestamp), activeLeaves)
        }
        val priorPeriodEndExclusiveMs = Calendar.getInstance().apply {
            timeInMillis = endMidnightMs
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val priorAccrualEndExclusiveMs = minOf(todayMidnightMs, priorPeriodEndExclusiveMs)
        val accumulatedEarned = applyDailyApprovalGate(
            legacyAutoAccrued = automaticPriorAccrued,
            isPieceMode = isPieceMode,
            startDateMs = startMidnightMs,
            accrualEndExclusiveMs = priorAccrualEndExclusiveMs,
            dailyReportApprovals = dailyReportApprovals,
            settings = settings,
            salaryHistories = activeHistories,
            leaves = activeLeaves,
            pieceWorkTransactions = priorPieceWorkTxs,
            absenceTransactions = validAbsenceTxsForApprovalGate,
            priorGrossEarned = priorGrossEarned,
            priorAbsenceDeduction = priorAbsenceDeduction
        )
        val todayPendingEarned = if (isPieceMode) {
            todayPieceWorkTxs.sumOf(::resolvePieceWorkAmount)
        } else {
            maxOf(0.0, todayGrossEarned - todayAbsenceDeduction)
        }

        val netBalance = if (settings.isSpendingDeductedFromSalary) {
            accumulatedEarned + safeSignedAmount(settings.openingBalance) + totalDeposits + totalBonuses - totalSpendings - totalDraws - totalOtherDeductions
        } else {
            accumulatedEarned + safeSignedAmount(settings.openingBalance) + totalDeposits + totalBonuses - totalDraws - totalOtherDeductions
        }

        val pieceTypeSummaries = if (isPieceMode && pieceWorkTxs.isNotEmpty()) {
            pieceWorkTxs.groupBy { it.pieceName?.takeIf { n -> n.isNotBlank() } ?: "بالقطعة" }
                .map { (name, items) ->
                    PieceProductionSummary(
                        pieceName = name,
                        totalQuantity = items.sumOf { it.pieceQuantity },
                        unitPrice = items.lastOrNull()?.pieceUnitPrice ?: 0.0,
                        totalEarned = MoneyUtils.roundMoney2(items.sumOf(::resolvePieceWorkAmount))
                    )
                }
        } else {
            emptyList()
        }

        return SalaryMetrics(
            daysInMonth = 30,
            dailyRate = MoneyUtils.roundMoney2(currentDailyRate),
            elapsedDays = elapsedDays,
            absenceCount = absenceCount,
            workedDays = workedDays,
            totalSpendings = MoneyUtils.roundMoney2(totalSpendings),
            totalDraws = MoneyUtils.roundMoney2(totalDraws),
            totalDeposits = MoneyUtils.roundMoney2(totalDeposits),
            earnedSalary = MoneyUtils.roundMoney2(accumulatedEarned),
            netBalance = MoneyUtils.roundMoney2(netBalance),
            openingBalance = MoneyUtils.roundMoney2(safeSignedAmount(settings.openingBalance)),
            totalPiecesProduced = totalPiecesProduced,
            workMode = settings.workMode,
            pieceTypeSummaries = pieceTypeSummaries,
            accumulatedEarned = MoneyUtils.roundMoney2(accumulatedEarned),
            todayPendingEarned = MoneyUtils.roundMoney2(todayPendingEarned),
            todayPiecesProduced = todayPiecesProduced,
            todayAbsenceDeduction = MoneyUtils.roundMoney2(todayAbsenceDeduction),
            totalBonuses = MoneyUtils.roundMoney2(totalBonuses),
            totalOtherDeductions = MoneyUtils.roundMoney2(totalOtherDeductions)
        )
    }

    fun calculateWorkerBalanceBreakdownAtCutoff(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory>,
        leaves: List<LeaveRecord> = emptyList(),
        cutoffDateMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        dailyReportApprovals: List<DailyReportApproval> = emptyList()
    ): WorkerBalanceBreakdownResult {
        val activeTxsAll = txList.filter(::isValidFinancialTransaction)
        val activeLeaves = leaves.filter { !it.isDeleted }
        val activeHistories = salaryHistories.filter { !it.isDeleted }

        val effectiveCutoffEnd = minOf(
            endOfDayMs(cutoffDateMs),
            endOfDayMs(nowMs),
            settings.stopWorkDate?.let(::endOfDayMs) ?: Long.MAX_VALUE
        )
        val cutoffMidnightMs = startOfDayMs(effectiveCutoffEnd)

        val openingTx = activeTxsAll.filter { it.type == "OPENING_BALANCE" }.minByOrNull { it.timestamp }
        val priorSettlement = activeTxsAll
            .filter { it.type == "SETTLEMENT" && it.timestamp <= effectiveCutoffEnd }
            .maxByOrNull { it.timestamp }

        // Never treat post-settlement settings.openingBalance as the pre-first-settlement opening amount
        val hasAnySettlement = activeTxsAll.any { it.type == "SETTLEMENT" }
        val initialOpeningAmount = when {
            openingTx != null -> safeSignedAmount(openingTx.amount)
            !hasAnySettlement -> safeSignedAmount(settings.openingBalance)
            else -> 0.0
        }

        val (baseOpening, baseStartMs) = if (priorSettlement != null) {
            val nextDayMs = Calendar.getInstance().apply {
                timeInMillis = startOfDayMs(priorSettlement.timestamp)
                add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
            Pair(priorSettlement.amount, nextDayMs)
        } else {
            val inferredStart = minOf(
                settings.startWorkDate,
                openingTx?.timestamp ?: settings.startWorkDate
            )
            Pair(initialOpeningAmount, startOfDayMs(inferredStart))
        }

        if (baseStartMs > effectiveCutoffEnd) {
            return WorkerBalanceBreakdownResult(
                netBalance = MoneyUtils.roundMoney2(baseOpening),
                totalEarned = if (baseOpening > 0) MoneyUtils.roundMoney2(baseOpening) else 0.0,
                totalDeductions = if (baseOpening < 0) MoneyUtils.roundMoney2(kotlin.math.abs(baseOpening)) else 0.0,
                totalPieces = 0.0
            )
        }

        val activeTxs = activeTxsAll.filter {
            it.timestamp >= baseStartMs &&
                it.timestamp <= effectiveCutoffEnd &&
                it.type != "SETTLEMENT" &&
                it.type != "OPENING_BALANCE" &&
                !(it.type == "ABSENCE" && !it.withSpending)
        }

        val todayMidnightMs = startOfDayMs(nowMs)
        var priorEarned = 0.0
        var todayEarned = 0.0
        var totalPieces = 0.0
        var priorAbsenceDeduction = 0.0
        var todayAbsenceDeduction = 0.0

        if (settings.workMode == "PIECE") {
            val pieceTxs = activeTxs.filter { it.type == "PIECE_WORK" }
            priorEarned = pieceTxs.filter { startOfDayMs(it.timestamp) < todayMidnightMs }.sumOf(::resolvePieceWorkAmount)
            todayEarned = pieceTxs.filter { startOfDayMs(it.timestamp) == todayMidnightMs }.sumOf(::resolvePieceWorkAmount)
            totalPieces = pieceTxs.sumOf { it.pieceQuantity }
        } else {
            val calcCal = Calendar.getInstance().apply { timeInMillis = baseStartMs }
            while (calcCal.timeInMillis <= cutoffMidnightMs) {
                val dayMs = calcCal.timeInMillis
                val inLeave = LeaveUtils.isDayInLeave(dayMs, activeLeaves)
                if (!inLeave) {
                    val dayDailyRate = resolveDailyRateForDay(dayMs, settings, activeHistories)
                    if (dayMs < todayMidnightMs) {
                        priorEarned += dayDailyRate
                    } else if (dayMs == todayMidnightMs) {
                        todayEarned += dayDailyRate
                    }

                    val dayAbsTxs = activeTxs.filter { tx ->
                        tx.type == "ABSENCE" && startOfDayMs(tx.timestamp) == dayMs
                    }
                    for (tx in dayAbsTxs) {
                        val absHours = AbsenceHours.normalize(tx.amount)
                        val ded = absHours * (dayDailyRate / 12.0)
                        if (dayMs < todayMidnightMs) {
                            priorAbsenceDeduction += ded
                        } else if (dayMs == todayMidnightMs) {
                            todayAbsenceDeduction += ded
                        }
                    }
                }
                calcCal.add(Calendar.DAY_OF_YEAR, 1)
            }

            if (priorSettlement == null && maxOf(0, settings.priorAbsenceCount) > 0) {
                val currentDailyRate = resolveDailyRateForDay(cutoffMidnightMs, settings, activeHistories)
                priorAbsenceDeduction += maxOf(0, settings.priorAbsenceCount) * 12.0 * (currentDailyRate / 12.0)
            }
        }

        val priorSpendings = if (priorSettlement == null) safeNonNegativeAmount(settings.priorSpendingsAmount) else 0.0
        val priorDraws = if (priorSettlement == null) safeNonNegativeAmount(settings.priorDrawsAmount) else 0.0

        val totalSpendings = activeTxs.filter { it.type == "SPENDING" }.sumOf { it.amount } + priorSpendings
        val totalDraws = activeTxs.filter { it.type == "DRAW" }.sumOf { it.amount } + priorDraws
        val totalDeposits = activeTxs.filter { it.type == "DEPOSIT" }.sumOf { it.amount }
        val totalBonuses = activeTxs.filter { it.type == "BONUS" }.sumOf { it.amount }
        val totalOtherDeductions = activeTxs.filter { it.type == "DEDUCTION" }.sumOf { it.amount }

        val automaticPriorAccrued = maxOf(0.0, priorEarned - priorAbsenceDeduction)
        val cutoffNextDayMs = Calendar.getInstance().apply {
            timeInMillis = cutoffMidnightMs
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val accrualEndExclusiveMs = minOf(cutoffNextDayMs, todayMidnightMs)
        val isPieceMode = settings.workMode == "PIECE"
        val pieceWorkBeforeToday = activeTxs.filter {
            it.type == "PIECE_WORK" && startOfDayMs(it.timestamp) < todayMidnightMs
        }
        val absenceTransactions = activeTxs.filter { tx ->
            tx.type == "ABSENCE" && !LeaveUtils.isDayInLeave(startOfDayMs(tx.timestamp), activeLeaves)
        }
        val accrualBreakdown = calculateDailyApprovalAwareEarnings(
            legacyAutoAccrued = automaticPriorAccrued,
            isPieceMode = isPieceMode,
            startDateMs = baseStartMs,
            accrualEndExclusiveMs = accrualEndExclusiveMs,
            dailyReportApprovals = dailyReportApprovals,
            settings = settings,
            salaryHistories = activeHistories,
            leaves = activeLeaves,
            pieceWorkTransactions = pieceWorkBeforeToday,
            absenceTransactions = absenceTransactions,
            priorGrossEarned = priorEarned,
            priorAbsenceDeduction = priorAbsenceDeduction
        )
        val accumulatedEarned = accrualBreakdown.netEarned
        val todayPendingEarned = if (settings.workMode == "PIECE") {
            todayEarned
        } else {
            maxOf(0.0, todayEarned - todayAbsenceDeduction)
        }
        val effectiveSpendings = if (settings.isSpendingDeductedFromSalary) totalSpendings else 0.0
        val netBalance = baseOpening + accumulatedEarned + totalDeposits + totalBonuses - effectiveSpendings - totalDraws - totalOtherDeductions
        val totalCreditSide = accrualBreakdown.grossEarned + totalDeposits + totalBonuses +
            (if (baseOpening > 0) baseOpening else 0.0)
        val effectiveAbsenceDed = maxOf(0.0, accrualBreakdown.grossEarned - accrualBreakdown.netEarned)
        val totalDebitSide = effectiveSpendings + totalDraws + totalOtherDeductions + effectiveAbsenceDed +
            (if (baseOpening < 0) kotlin.math.abs(baseOpening) else 0.0)

        return WorkerBalanceBreakdownResult(
            netBalance = MoneyUtils.roundMoney2(netBalance),
            totalEarned = MoneyUtils.roundMoney2(totalCreditSide),
            totalDeductions = MoneyUtils.roundMoney2(totalDebitSide),
            totalPieces = totalPieces,
            accumulatedEarned = MoneyUtils.roundMoney2(accumulatedEarned),
            todayPendingEarned = MoneyUtils.roundMoney2(todayPendingEarned)
        )
    }

    fun computeSettlementPlan(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory>,
        leaves: List<LeaveRecord>,
        cutOffDateMs: Long,
        dailyReportApprovals: List<DailyReportApproval> = emptyList()
    ): SettlementComputation {
        val activeTxsAll = txList.filter(::isValidFinancialTransaction)
        val activeLeaves = leaves.filter { !it.isDeleted }
        val activeHistories = salaryHistories.filter { !it.isDeleted }

        val effectiveCutoffMs = endOfDayMs(cutOffDateMs)
        val startMidnightMs = startOfDayMs(settings.startWorkDate)
        val cutoffMidnightMs = startOfDayMs(cutOffDateMs)

        // Persist pre-settlement opening baseline when settling for the first time without an OPENING_BALANCE tx
        val hasBaselineTx = activeTxsAll.any { it.type == "OPENING_BALANCE" || it.type == "SETTLEMENT" }
        val openingBaselineTx = if (!hasBaselineTx) {
            Transaction(
                type = "OPENING_BALANCE",
                amount = safeSignedAmount(settings.openingBalance),
                timestamp = startMidnightMs,
                voiceText = if (safeSignedAmount(settings.openingBalance) >= 0) "رصيد افتتاحي أول المدة (له)" else "رصيد افتتاحي أول المدة (عليه)"
            )
        } else null

        val activeTxList = activeTxsAll.filter {
            it.timestamp >= startMidnightMs &&
                it.timestamp <= effectiveCutoffMs &&
                it.type != "SETTLEMENT" &&
                it.type != "OPENING_BALANCE" &&
                !(it.type == "ABSENCE" && !it.withSpending)
        }

        var totalEarnedSalary = 0.0
        var absenceDeduction = 0.0

        if (settings.workMode == "PIECE") {
            totalEarnedSalary = activeTxList.filter { it.type == "PIECE_WORK" }.sumOf(::resolvePieceWorkAmount)
        } else {
            val calcCal = Calendar.getInstance().apply { timeInMillis = startMidnightMs }
            while (calcCal.timeInMillis <= cutoffMidnightMs) {
                val dayMs = calcCal.timeInMillis
                if (!LeaveUtils.isDayInLeave(dayMs, activeLeaves)) {
                    val dayRate = resolveDailyRateForDay(dayMs, settings, activeHistories)
                    totalEarnedSalary += dayRate

                    val dayAbsTxs = activeTxList.filter { tx ->
                        tx.type == "ABSENCE" && startOfDayMs(tx.timestamp) == dayMs
                    }
                    for (tx in dayAbsTxs) {
                        val absHours = AbsenceHours.normalize(tx.amount)
                        absenceDeduction += absHours * (dayRate / 12.0)
                    }
                }
                calcCal.add(Calendar.DAY_OF_YEAR, 1)
            }

            if (maxOf(0, settings.priorAbsenceCount) > 0) {
                val currentDailyRate = resolveDailyRateForDay(cutoffMidnightMs, settings, activeHistories)
                absenceDeduction += maxOf(0, settings.priorAbsenceCount) * 12.0 * (currentDailyRate / 12.0)
            }
        }

        val totalSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount } + safeNonNegativeAmount(settings.priorSpendingsAmount)
        val totalDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount } + safeNonNegativeAmount(settings.priorDrawsAmount)
        val totalDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }
        val totalBonuses = activeTxList.filter { it.type == "BONUS" }.sumOf { it.amount }
        val totalOtherDeductions = activeTxList.filter { it.type == "DEDUCTION" }.sumOf { it.amount }

        val cutoffNextDayMs = Calendar.getInstance().apply {
            timeInMillis = cutoffMidnightMs
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val isPieceMode = settings.workMode == "PIECE"
        val approvedAwareEarned = applyDailyApprovalGate(
            legacyAutoAccrued = maxOf(0.0, totalEarnedSalary - absenceDeduction),
            isPieceMode = isPieceMode,
            startDateMs = startMidnightMs,
            accrualEndExclusiveMs = cutoffNextDayMs,
            dailyReportApprovals = dailyReportApprovals,
            settings = settings,
            salaryHistories = activeHistories,
            leaves = activeLeaves,
            pieceWorkTransactions = activeTxList.filter { it.type == "PIECE_WORK" },
            absenceTransactions = activeTxList.filter { tx ->
                tx.type == "ABSENCE" && !LeaveUtils.isDayInLeave(startOfDayMs(tx.timestamp), activeLeaves)
            },
            priorGrossEarned = totalEarnedSalary,
            priorAbsenceDeduction = absenceDeduction
        )
        val netEarnedAfterAbsence = approvedAwareEarned
        val netSettlementBalance = if (settings.isSpendingDeductedFromSalary) {
            safeSignedAmount(settings.openingBalance) + netEarnedAfterAbsence + totalDeposits + totalBonuses - totalSpendings - totalDraws - totalOtherDeductions
        } else {
            safeSignedAmount(settings.openingBalance) + netEarnedAfterAbsence + totalDeposits + totalBonuses - totalDraws - totalOtherDeductions
        }

        val nextPeriodStartMs = Calendar.getInstance().apply {
            timeInMillis = cutoffMidnightMs
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis

        return SettlementComputation(
            effectiveCutoffMs = effectiveCutoffMs,
            nextPeriodStartMs = nextPeriodStartMs,
            openingBaselineTxToInsert = openingBaselineTx,
            settlementAmount = MoneyUtils.roundMoney2(netSettlementBalance),
            priorStartMidnightMs = startMidnightMs
        )
    }

    /**
     * Recomputes historical SETTLEMENT transactions cleanly and idempotently.
     * Crucially: when OPENING_BALANCE is absent, we do NOT fall back to post-settlement
     * currentSettings.openingBalance (which holds the carried-forward settlement net and
     * previously doubled the balance every time repair ran).
     */
    fun computeSettlementRepairs(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory>,
        leaves: List<LeaveRecord> = emptyList(),
        dailyReportApprovals: List<DailyReportApproval> = emptyList()
    ): SettlementRepairResult {
        val activeAll = txList.filter(::isValidFinancialTransaction)
        val settlementTxs = activeAll.filter { it.type == "SETTLEMENT" }.sortedBy { it.timestamp }
        if (settlementTxs.isEmpty()) {
            return SettlementRepairResult(emptyList(), null, changed = false)
        }

        val activeLeaves = leaves.filter { !it.isDeleted }
        val activeHistories = salaryHistories.filter { !it.isDeleted }
        val openingTx = activeAll.filter { it.type == "OPENING_BALANCE" }.minByOrNull { it.timestamp }
        val firstSettlementMs = settlementTxs.first().timestamp

        val initialOpening = openingTx?.amount?.let(::safeSignedAmount) ?: 0.0

        val nonSettlementFirstMs = activeAll
            .filter { it.type != "SETTLEMENT" }
            .minOfOrNull { it.timestamp }
            ?: firstSettlementMs
        val initialStartMs = listOfNotNull(
            openingTx?.timestamp,
            nonSettlementFirstMs,
            settings.startWorkDate.takeIf { it <= firstSettlementMs }
        ).minOrNull() ?: firstSettlementMs

        var prevOpening = initialOpening
        var prevStartMs = initialStartMs

        val updatedSettlements = mutableListOf<Transaction>()
        var finalSettlementNet = initialOpening
        var isFirstPeriod = true

        for (sTx in settlementTxs) {
            val sCutoffMs = sTx.timestamp
            val startMidnightMs = startOfDayMs(prevStartMs)
            val cutoffMidnightMs = startOfDayMs(sCutoffMs)

            val activeTxList = activeAll.filter {
                it.timestamp >= startMidnightMs &&
                    it.timestamp <= sCutoffMs &&
                    it.type != "SETTLEMENT" &&
                    it.type != "OPENING_BALANCE" &&
                    it.clientUuid != sTx.clientUuid &&
                    !(it.type == "ABSENCE" && !it.withSpending)
            }

            var periodEarned = 0.0
            var periodAbsenceDeduction = 0.0

            if (settings.workMode == "PIECE") {
                periodEarned = activeTxList.filter { it.type == "PIECE_WORK" }.sumOf(::resolvePieceWorkAmount)
            } else {
                val calcCal = Calendar.getInstance().apply { timeInMillis = startMidnightMs }
                while (calcCal.timeInMillis <= cutoffMidnightMs) {
                    val dayMs = calcCal.timeInMillis
                    if (!LeaveUtils.isDayInLeave(dayMs, activeLeaves)) {
                        val dayRate = resolveDailyRateForDay(dayMs, settings, activeHistories)
                        periodEarned += dayRate

                        val dayAbsTxs = activeTxList.filter { tx ->
                            tx.type == "ABSENCE" && startOfDayMs(tx.timestamp) == dayMs
                        }
                        for (tx in dayAbsTxs) {
                            val absHours = AbsenceHours.normalize(tx.amount)
                            periodAbsenceDeduction += absHours * (dayRate / 12.0)
                        }
                    }
                    calcCal.add(Calendar.DAY_OF_YEAR, 1)
                }

                if (isFirstPeriod && maxOf(0, settings.priorAbsenceCount) > 0) {
                    val rate = resolveDailyRateForDay(cutoffMidnightMs, settings, activeHistories)
                    periodAbsenceDeduction += maxOf(0, settings.priorAbsenceCount) * 12.0 * (rate / 12.0)
                }
            }

            val priorSpend = if (isFirstPeriod) safeNonNegativeAmount(settings.priorSpendingsAmount) else 0.0
            val priorDraw = if (isFirstPeriod) safeNonNegativeAmount(settings.priorDrawsAmount) else 0.0

            val periodSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount } + priorSpend
            val periodDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount } + priorDraw
            val periodDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }
            val periodBonuses = activeTxList.filter { it.type == "BONUS" }.sumOf { it.amount }
            val periodOtherDeductions = activeTxList.filter { it.type == "DEDUCTION" }.sumOf { it.amount }

            val periodEndExclusiveMs = Calendar.getInstance().apply {
                timeInMillis = cutoffMidnightMs
                add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
            val isPieceMode = settings.workMode == "PIECE"
            val approvedAwarePeriodEarned = applyDailyApprovalGate(
                legacyAutoAccrued = maxOf(0.0, periodEarned - periodAbsenceDeduction),
                isPieceMode = isPieceMode,
                startDateMs = startMidnightMs,
                accrualEndExclusiveMs = periodEndExclusiveMs,
                dailyReportApprovals = dailyReportApprovals,
                settings = settings,
                salaryHistories = activeHistories,
                leaves = activeLeaves,
                pieceWorkTransactions = activeTxList.filter { it.type == "PIECE_WORK" },
                absenceTransactions = activeTxList.filter { tx ->
                    tx.type == "ABSENCE" && !LeaveUtils.isDayInLeave(startOfDayMs(tx.timestamp), activeLeaves)
                },
                priorGrossEarned = periodEarned,
                priorAbsenceDeduction = periodAbsenceDeduction
            )
            val netEarned = approvedAwarePeriodEarned
            val calculatedNetBalance = MoneyUtils.roundMoney2(
                if (settings.isSpendingDeductedFromSalary) {
                    prevOpening + netEarned + periodDeposits + periodBonuses - periodSpendings - periodDraws - periodOtherDeductions
                } else {
                    prevOpening + netEarned + periodDeposits + periodBonuses - periodDraws - periodOtherDeductions
                }
            )

            if (kotlin.math.abs(sTx.amount - calculatedNetBalance) > 0.01) {
                updatedSettlements.add(sTx.copy(amount = calculatedNetBalance))
            }

            finalSettlementNet = calculatedNetBalance
            prevOpening = calculatedNetBalance
            prevStartMs = Calendar.getInstance().apply {
                timeInMillis = cutoffMidnightMs
                add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
            isFirstPeriod = false
        }

        val openingChanged = kotlin.math.abs(safeSignedAmount(settings.openingBalance) - finalSettlementNet) > 0.01
        return SettlementRepairResult(
            updatedSettlements = updatedSettlements,
            updatedOpeningBalance = if (openingChanged) finalSettlementNet else null,
            changed = updatedSettlements.isNotEmpty() || openingChanged
        )
    }

    fun hasFinancialTransactionsAffectingCurrency(txList: List<Transaction>, histories: List<SalaryHistory>): Boolean {
        val hasRelevantTx = txList.any { !it.isDeleted && it.type != "OPENING_BALANCE" && it.type != "SETTLEMENT" }
        return hasRelevantTx || histories.any { !it.isDeleted }
    }
}
