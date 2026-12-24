package com.example.util

import com.example.data.LeaveRecord
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.SpendingHistory
import com.example.data.Transaction
import com.example.sync.MoneyUtils
import com.example.viewmodel.PieceProductionSummary
import com.example.viewmodel.SalaryMetrics
import java.math.BigDecimal
import java.util.Calendar

data class WorkerBalanceBreakdownResult(
    val netBalance: Double,
    val totalEarned: Double,
    val totalDeductions: Double,
    val totalPieces: Double,
    val accumulatedEarned: Double = totalEarned,
    val todayPendingEarned: Double = 0.0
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
     * Returns a safe two-decimal amount for piece production.
     * Invalid values and multiplication overflow are rejected before rounding.
     */
    fun calculatePieceWorkAmount(quantity: Double, unitPrice: Double): Double? {
        if (!quantity.isFinite() || quantity <= 0.0) return null
        if (!unitPrice.isFinite() || unitPrice <= 0.0) return null
        val rawAmount = quantity * unitPrice
        if (!rawAmount.isFinite() || rawAmount <= 0.0) return null
        return MoneyUtils.roundMoney2(rawAmount).takeIf { it.isFinite() && it > 0.0 }
    }

    /** Resolves a piece-work amount from its immutable quantity/price snapshot when available. */
    fun resolvePieceWorkAmount(transaction: Transaction): Double {
        if (transaction.type != "PIECE_WORK") return 0.0
        // Legacy rows may have quantity without a unit-price snapshot. Preserve their
        // persisted amount unless the complete quantity × price snapshot is valid.
        val structuredAmount = calculatePieceWorkAmount(
            transaction.pieceQuantity,
            transaction.pieceUnitPrice
        )
        return structuredAmount
            ?: transaction.amount.takeIf { it.isFinite() && it > 0.0 }
                ?.let(MoneyUtils::roundMoney2)
                ?: 0.0
    }

    /** Preserves the complete entered decimal value when displaying/editing quantities and prices. */
    fun formatPieceValue(value: Double): String {
        if (!value.isFinite()) return ""
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
    }

    fun startOfDayMs(timestampMs: Long): Long {
        return Calendar.getInstance().apply {
            timeInMillis = timestampMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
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

    fun resolveDailyRateForDay(
        dayMidnightMs: Long,
        settings: SalarySettings,
        salaryHistories: List<SalaryHistory>
    ): Double {
        val activeHist = salaryHistories.asSequence()
            .filter { !it.isDeleted && startOfDayMs(it.effectiveStartDate) <= dayMidnightMs }
            .maxWithOrNull(
                compareBy<SalaryHistory>(
                    { startOfDayMs(it.effectiveStartDate) },
                    { it.updatedAt },
                    { it.id }
                )
            )
        return activeHist?.dailyRate ?: if (settings.monthlySalary > 0) settings.monthlySalary / 30.0 else 0.0
    }

    fun resolveMonthlySalaryForDay(
        dayMidnightMs: Long,
        settings: SalarySettings,
        salaryHistories: List<SalaryHistory>
    ): Double {
        val activeHist = salaryHistories.asSequence()
            .filter { !it.isDeleted && startOfDayMs(it.effectiveStartDate) <= dayMidnightMs }
            .maxWithOrNull(
                compareBy<SalaryHistory>(
                    { startOfDayMs(it.effectiveStartDate) },
                    { it.updatedAt },
                    { it.id }
                )
            )
        return activeHist?.monthlySalary ?: settings.monthlySalary
    }

    fun resolveSpendingAmountForDay(
        dayMidnightMs: Long,
        settings: SalarySettings,
        spendingHistories: List<SpendingHistory>
    ): Double {
        val targetDay = startOfDayMs(dayMidnightMs)
        val activeHist = spendingHistories.asSequence()
            .filter { !it.isDeleted && startOfDayMs(it.effectiveStartDate) <= targetDay }
            .maxWithOrNull(
                compareBy<SpendingHistory>(
                    { startOfDayMs(it.effectiveStartDate) },
                    { it.updatedAt },
                    { it.id }
                )
            )
        return activeHist?.dailyAmount ?: settings.standardSpendingAmount
    }

    fun resolveDailyRateAtTimestamp(
        timestampMs: Long,
        settings: SalarySettings,
        salaryHistories: List<SalaryHistory>
    ): Double {
        val activeHist = salaryHistories.asSequence()
            .filter { !it.isDeleted && it.effectiveStartDate <= timestampMs }
            .maxByOrNull { it.effectiveStartDate }
        return activeHist?.dailyRate ?: if (settings.monthlySalary > 0) settings.monthlySalary / 30.0 else 0.0
    }

    fun calculateSalaryMetrics(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory> = emptyList(),
        leaves: List<LeaveRecord> = emptyList(),
        nowMs: Long = System.currentTimeMillis()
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
            !it.isDeleted &&
                it.timestamp >= activePeriodStart &&
                it.timestamp <= effectiveEndMs &&
                it.type != "SETTLEMENT" &&
                it.type != "OPENING_BALANCE" &&
                !(it.type == "ABSENCE" && !it.withSpending)
        }

        val pieceWorkTxs = activeTxList.filter {
            it.type == "PIECE_WORK" && resolvePieceWorkAmount(it) > 0.0
        }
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
                if (it.amount <= 0.0) 12.0 else it.amount
            } + (settings.priorAbsenceCount * 12.0)

            for (tx in validAbsenceTxs) {
                val txDayMs = startOfDayMs(tx.timestamp)
                val txHours = if (tx.amount <= 0.0) 12.0 else tx.amount
                val txRate = resolveDailyRateForDay(txDayMs, settings, activeHistories)
                val ded = txHours * (txRate / 12.0)
                if (txDayMs < todayMidnightMs) {
                    priorAbsenceDeduction += ded
                } else if (txDayMs == todayMidnightMs) {
                    todayAbsenceDeduction += ded
                }
            }
            // Prior absence count always belongs to accumulated prior days
            priorAbsenceDeduction += settings.priorAbsenceCount * 12.0 * currentHourlyRate

            absenceCount = totalAbsenceHours / 12.0
        }

        val totalSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount } + settings.priorSpendingsAmount
        val totalDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount } + settings.priorDrawsAmount
        val totalDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

        val workedDays = if (isPieceMode) {
            pieceWorkTxs.map { startOfDayMs(it.timestamp) }.distinct().size.toDouble()
        } else {
            maxOf(0.0, elapsedDays.toDouble() - totalLeaveDays.toDouble() - absenceCount)
        }

        // Strict automatic day-rollover separation (Option A):
        // - Prior days (< todayMidnightMs) are accumulated and included in netBalance.
        // - Today's earnings (== todayMidnightMs) remain pending and are NOT added to accumulatedEarned
        //   or netBalance until the date automatically transitions to the next day.
        val accumulatedEarned = if (isPieceMode) {
            priorPieceWorkTxs.sumOf(::resolvePieceWorkAmount)
        } else {
            maxOf(0.0, priorGrossEarned - priorAbsenceDeduction)
        }
        val todayPendingEarned = if (isPieceMode) {
            todayPieceWorkTxs.sumOf(::resolvePieceWorkAmount)
        } else {
            maxOf(0.0, todayGrossEarned - todayAbsenceDeduction)
        }

        val netBalance = if (settings.isSpendingDeductedFromSalary) {
            accumulatedEarned + settings.openingBalance + totalDeposits - totalSpendings - totalDraws
        } else {
            accumulatedEarned + settings.openingBalance + totalDeposits - totalDraws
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
            openingBalance = MoneyUtils.roundMoney2(settings.openingBalance),
            totalPiecesProduced = totalPiecesProduced,
            workMode = settings.workMode,
            pieceTypeSummaries = pieceTypeSummaries,
            accumulatedEarned = MoneyUtils.roundMoney2(accumulatedEarned),
            todayPendingEarned = MoneyUtils.roundMoney2(todayPendingEarned),
            todayPiecesProduced = todayPiecesProduced,
            todayAbsenceDeduction = MoneyUtils.roundMoney2(todayAbsenceDeduction)
        )
    }

    fun calculateWorkerBalanceBreakdownAtCutoff(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory>,
        leaves: List<LeaveRecord> = emptyList(),
        cutoffDateMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): WorkerBalanceBreakdownResult {
        val activeTxsAll = txList.filter { !it.isDeleted }
        val activeLeaves = leaves.filter { !it.isDeleted }
        val activeHistories = salaryHistories.filter { !it.isDeleted }

        val effectiveCutoffEnd = minOf(
            endOfDayMs(cutoffDateMs),
            endOfDayMs(nowMs),
            settings.stopWorkDate?.let(::endOfDayMs) ?: Long.MAX_VALUE
        )
        val cutoffMidnightMs = startOfDayMs(effectiveCutoffEnd)

        val openingTx = activeTxsAll.firstOrNull { it.type == "OPENING_BALANCE" }
        val priorSettlement = activeTxsAll
            .filter { it.type == "SETTLEMENT" && it.timestamp <= effectiveCutoffEnd }
            .maxByOrNull { it.timestamp }

        // Never treat post-settlement settings.openingBalance as the pre-first-settlement opening amount
        val hasAnySettlement = activeTxsAll.any { it.type == "SETTLEMENT" }
        val initialOpeningAmount = when {
            openingTx != null -> openingTx.amount
            !hasAnySettlement -> settings.openingBalance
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
            val pieceTxs = activeTxs.filter {
                it.type == "PIECE_WORK" && resolvePieceWorkAmount(it) > 0.0
            }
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
                        val absHours = if (tx.amount <= 0.0) 12.0 else tx.amount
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

            if (priorSettlement == null && settings.priorAbsenceCount > 0) {
                val currentDailyRate = resolveDailyRateForDay(cutoffMidnightMs, settings, activeHistories)
                priorAbsenceDeduction += settings.priorAbsenceCount * 12.0 * (currentDailyRate / 12.0)
            }
        }

        val priorSpendings = if (priorSettlement == null) settings.priorSpendingsAmount else 0.0
        val priorDraws = if (priorSettlement == null) settings.priorDrawsAmount else 0.0

        val totalSpendings = activeTxs.filter { it.type == "SPENDING" }.sumOf { it.amount } + priorSpendings
        val totalDraws = activeTxs.filter { it.type == "DRAW" }.sumOf { it.amount } + priorDraws
        val totalDeposits = activeTxs.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

        val accumulatedEarned = maxOf(0.0, priorEarned - priorAbsenceDeduction)
        val todayPendingEarned = if (settings.workMode == "PIECE") {
            todayEarned
        } else {
            maxOf(0.0, todayEarned - todayAbsenceDeduction)
        }
        val effectiveSpendings = if (settings.isSpendingDeductedFromSalary) totalSpendings else 0.0
        val netBalance = baseOpening + accumulatedEarned + totalDeposits - effectiveSpendings - totalDraws
        val totalCreditSide = priorEarned + totalDeposits + (if (baseOpening > 0) baseOpening else 0.0)
        val effectiveAbsenceDed = minOf(priorAbsenceDeduction, priorEarned)
        val totalDebitSide = effectiveSpendings + totalDraws + effectiveAbsenceDed +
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
        cutOffDateMs: Long
    ): SettlementComputation {
        val activeTxsAll = txList.filter { !it.isDeleted }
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
                amount = settings.openingBalance,
                timestamp = startMidnightMs,
                voiceText = if (settings.openingBalance >= 0) "رصيد افتتاحي أول المدة (له)" else "رصيد افتتاحي أول المدة (عليه)"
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
                        val absHours = if (tx.amount <= 0.0) 12.0 else tx.amount
                        absenceDeduction += absHours * (dayRate / 12.0)
                    }
                }
                calcCal.add(Calendar.DAY_OF_YEAR, 1)
            }

            if (settings.priorAbsenceCount > 0) {
                val currentDailyRate = resolveDailyRateForDay(cutoffMidnightMs, settings, activeHistories)
                absenceDeduction += settings.priorAbsenceCount * 12.0 * (currentDailyRate / 12.0)
            }
        }

        val totalSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount } + settings.priorSpendingsAmount
        val totalDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount } + settings.priorDrawsAmount
        val totalDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

        val netEarnedAfterAbsence = maxOf(0.0, totalEarnedSalary - absenceDeduction)
        val netSettlementBalance = if (settings.isSpendingDeductedFromSalary) {
            settings.openingBalance + netEarnedAfterAbsence + totalDeposits - totalSpendings - totalDraws
        } else {
            settings.openingBalance + netEarnedAfterAbsence + totalDeposits - totalDraws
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
        leaves: List<LeaveRecord> = emptyList()
    ): SettlementRepairResult {
        val activeAll = txList.filter { !it.isDeleted }
        val settlementTxs = activeAll.filter { it.type == "SETTLEMENT" }.sortedBy { it.timestamp }
        if (settlementTxs.isEmpty()) {
            return SettlementRepairResult(emptyList(), null, changed = false)
        }

        val activeLeaves = leaves.filter { !it.isDeleted }
        val activeHistories = salaryHistories.filter { !it.isDeleted }
        val openingTx = activeAll.firstOrNull { it.type == "OPENING_BALANCE" }
        val firstSettlementMs = settlementTxs.first().timestamp

        val initialOpening = openingTx?.amount ?: 0.0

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
                            val absHours = if (tx.amount <= 0.0) 12.0 else tx.amount
                            periodAbsenceDeduction += absHours * (dayRate / 12.0)
                        }
                    }
                    calcCal.add(Calendar.DAY_OF_YEAR, 1)
                }

                if (isFirstPeriod && settings.priorAbsenceCount > 0) {
                    val rate = resolveDailyRateForDay(cutoffMidnightMs, settings, activeHistories)
                    periodAbsenceDeduction += settings.priorAbsenceCount * 12.0 * (rate / 12.0)
                }
            }

            val priorSpend = if (isFirstPeriod) settings.priorSpendingsAmount else 0.0
            val priorDraw = if (isFirstPeriod) settings.priorDrawsAmount else 0.0

            val periodSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount } + priorSpend
            val periodDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount } + priorDraw
            val periodDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

            val netEarned = maxOf(0.0, periodEarned - periodAbsenceDeduction)
            val calculatedNetBalance = MoneyUtils.roundMoney2(
                if (settings.isSpendingDeductedFromSalary) {
                    prevOpening + netEarned + periodDeposits - periodSpendings - periodDraws
                } else {
                    prevOpening + netEarned + periodDeposits - periodDraws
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

        val openingChanged = kotlin.math.abs(settings.openingBalance - finalSettlementNet) > 0.01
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
