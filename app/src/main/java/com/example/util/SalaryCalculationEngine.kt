package com.example.util

import com.example.data.LeaveRecord
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.SpendingHistory
import com.example.data.Transaction
import com.example.sync.MoneyUtils
import com.example.viewmodel.PieceProductionSummary
import com.example.viewmodel.SalaryMetrics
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
        nowMs: Long = System.currentTimeMillis(),
        weeklySchedules: List<WeeklyWorkSchedule> = emptyList(),
        shiftSnapshots: Map<String, ShiftAbsenceSnapshot> = emptyMap()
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
                !(it.type == "ABSENCE" && !it.withSpending && !shiftSnapshots.containsKey(it.clientUuid))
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
        var absentShiftCount = 0
        var externalShiftSpendingTotal = 0.0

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
            val currentDayRes = WorkScheduleResolver.resolveForDay(
                startOfDayMs(minOf(nowMs, effectiveEndMs)),
                weeklySchedules
            )
            val currentDayScheduledHours = if (currentDayRes.effectiveHours > 0.0) currentDayRes.effectiveHours else 0.0
            val currentHourlyRate = if (currentDayScheduledHours > 0.0) currentDailyRate / currentDayScheduledHours else 0.0

            // Skip ABSENCE deductions on any day covered by an official LeaveRecord or disabled weekly holiday / unscheduled day
            val validAbsenceTxs = activeTxList.filter { tx ->
                tx.type == "ABSENCE" && !LeaveUtils.isDayInLeave(startOfDayMs(tx.timestamp), activeLeaves)
            }

            var totalAbsenceDaysEquiv = settings.priorAbsenceCount.toDouble()

            for (tx in validAbsenceTxs) {
                val txDayMs = startOfDayMs(tx.timestamp)
                val snap = shiftSnapshots[tx.clientUuid]
                if (snap != null) {
                    // Use immutable historical snapshot: never recompute from changed/deleted shifts
                    val ded = snap.salaryDeductionAmount
                    totalAbsenceDaysEquiv += snap.dayFraction
                    absentShiftCount++
                    if (snap.externalSpendingCharge > 0.0) {
                        externalShiftSpendingTotal += snap.externalSpendingCharge
                    }
                    if (txDayMs < todayMidnightMs) {
                        priorAbsenceDeduction += ded
                    } else if (txDayMs == todayMidnightMs) {
                        todayAbsenceDeduction += ded
                    }
                    continue
                }
                val dayRes = WorkScheduleResolver.resolveForDay(txDayMs, weeklySchedules)
                if (dayRes.blocksAbsenceDeduction || dayRes.effectiveHours <= 0.0) {
                    continue
                }
                val dayScheduledHours = dayRes.effectiveHours
                val txHours = if (tx.amount <= 0.0) dayScheduledHours else tx.amount
                val txRate = resolveDailyRateForDay(txDayMs, settings, activeHistories)
                val ded = WorkScheduleResolver.calculateHourlyAbsenceDeductionForResolution(txRate, txHours, dayRes)
                totalAbsenceDaysEquiv += minOf(1.0, txHours / dayScheduledHours)
                if (txDayMs < todayMidnightMs) {
                    priorAbsenceDeduction += ded
                } else if (txDayMs == todayMidnightMs) {
                    todayAbsenceDeduction += ded
                }
            }
            // Prior absence count always belongs to accumulated prior days (safe when today is holiday)
            priorAbsenceDeduction += if (currentDayScheduledHours > 0.0) {
                settings.priorAbsenceCount * currentDayScheduledHours * currentHourlyRate
            } else {
                settings.priorAbsenceCount * currentDailyRate
            }

            absenceCount = totalAbsenceDaysEquiv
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
            priorPieceWorkTxs.sumOf { it.amount }
        } else {
            maxOf(0.0, priorGrossEarned - priorAbsenceDeduction)
        }
        val todayPendingEarned = if (isPieceMode) {
            todayPieceWorkTxs.sumOf { it.amount }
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
                        totalEarned = MoneyUtils.roundMoney2(items.sumOf { it.amount })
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
            todayAbsenceDeduction = MoneyUtils.roundMoney2(todayAbsenceDeduction),
            totalAbsenceDeduction = MoneyUtils.roundMoney2(priorAbsenceDeduction + todayAbsenceDeduction),
            absentShiftCount = absentShiftCount,
            externalShiftSpendingTotal = MoneyUtils.roundMoney2(externalShiftSpendingTotal),
            isSpendingDeductedFromSalary = settings.isSpendingDeductedFromSalary,
            grossEarnedBeforeAbsence = MoneyUtils.roundMoney2(priorGrossEarned)
        )
    }

    fun calculateWorkerBalanceBreakdownAtCutoff(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory>,
        leaves: List<LeaveRecord> = emptyList(),
        cutoffDateMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        weeklySchedules: List<WeeklyWorkSchedule> = emptyList(),
        shiftSnapshots: Map<String, ShiftAbsenceSnapshot> = emptyMap()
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

        val openingTx = activeTxsAll.filter { it.type == "OPENING_BALANCE" }.minByOrNull { it.timestamp }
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
                !(it.type == "ABSENCE" && !it.withSpending && !shiftSnapshots.containsKey(it.clientUuid))
        }

        val todayMidnightMs = startOfDayMs(nowMs)
        var priorEarned = 0.0
        var todayEarned = 0.0
        var totalPieces = 0.0
        var priorAbsenceDeduction = 0.0
        var todayAbsenceDeduction = 0.0

        if (settings.workMode == "PIECE") {
            val pieceTxs = activeTxs.filter { it.type == "PIECE_WORK" }
            priorEarned = pieceTxs.filter { startOfDayMs(it.timestamp) < todayMidnightMs }.sumOf { it.amount }
            todayEarned = pieceTxs.filter { startOfDayMs(it.timestamp) == todayMidnightMs }.sumOf { it.amount }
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
                    val dayRes = WorkScheduleResolver.resolveForDay(dayMs, weeklySchedules)
                    for (tx in dayAbsTxs) {
                        val snap = shiftSnapshots[tx.clientUuid]
                        if (snap != null) {
                            val ded = snap.salaryDeductionAmount
                            if (dayMs < todayMidnightMs) {
                                priorAbsenceDeduction += ded
                            } else if (dayMs == todayMidnightMs) {
                                todayAbsenceDeduction += ded
                            }
                        } else if (!dayRes.blocksAbsenceDeduction && dayRes.effectiveHours > 0.0) {
                            val absHours = if (tx.amount <= 0.0) dayRes.effectiveHours else tx.amount
                            val ded = WorkScheduleResolver.calculateHourlyAbsenceDeductionForResolution(dayDailyRate, absHours, dayRes)
                            if (dayMs < todayMidnightMs) {
                                priorAbsenceDeduction += ded
                            } else if (dayMs == todayMidnightMs) {
                                todayAbsenceDeduction += ded
                            }
                        }
                    }
                }
                calcCal.add(Calendar.DAY_OF_YEAR, 1)
            }

            if (priorSettlement == null && settings.priorAbsenceCount > 0) {
                val currentDailyRate = resolveDailyRateForDay(cutoffMidnightMs, settings, activeHistories)
                priorAbsenceDeduction += settings.priorAbsenceCount * currentDailyRate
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
        cutOffDateMs: Long,
        weeklySchedules: List<WeeklyWorkSchedule> = emptyList(),
        shiftSnapshots: Map<String, ShiftAbsenceSnapshot> = emptyMap()
    ): SettlementComputation {
        val activeTxsAll = txList.filter { !it.isDeleted }
        val activeLeaves = leaves.filter { !it.isDeleted }
        val activeHistories = salaryHistories.filter { !it.isDeleted }

        val effectiveCutoffMs = endOfDayMs(cutOffDateMs)
        val startMidnightMs = startOfDayMs(settings.startWorkDate)
        val cutoffMidnightMs = startOfDayMs(cutOffDateMs)

        // Guard against duplicate carry-forward if settings.startWorkDate was stale/unrolled relative to an existing SETTLEMENT
        val priorSettlement = activeTxsAll
            .filter { it.type == "SETTLEMENT" && it.timestamp <= effectiveCutoffMs }
            .maxByOrNull { it.timestamp }
        val priorSettlementDayMs = priorSettlement?.let { startOfDayMs(it.timestamp) }
        val usePriorSettlementBaseline = priorSettlement != null && priorSettlementDayMs != null && startMidnightMs <= priorSettlementDayMs
        val effectiveStartMidnightMs = if (usePriorSettlementBaseline) {
            Calendar.getInstance().apply {
                timeInMillis = priorSettlementDayMs!!
                add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
        } else {
            startMidnightMs
        }
        val txPeriodStartMs = if (usePriorSettlementBaseline && priorSettlement!!.timestamp < endOfDayMs(priorSettlementDayMs!!)) {
            priorSettlement.timestamp + 1L
        } else {
            effectiveStartMidnightMs
        }
        val effectiveOpeningBalance = if (usePriorSettlementBaseline) priorSettlement!!.amount else settings.openingBalance
        val effectivePriorAbsences = if (usePriorSettlementBaseline) 0 else settings.priorAbsenceCount
        val effectivePriorSpendings = if (usePriorSettlementBaseline) 0.0 else settings.priorSpendingsAmount
        val effectivePriorDraws = if (usePriorSettlementBaseline) 0.0 else settings.priorDrawsAmount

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
            it.timestamp >= txPeriodStartMs &&
                it.timestamp <= effectiveCutoffMs &&
                it.type != "SETTLEMENT" &&
                it.type != "OPENING_BALANCE" &&
                !(it.type == "ABSENCE" && !it.withSpending && !shiftSnapshots.containsKey(it.clientUuid))
        }

        var totalEarnedSalary = 0.0
        var absenceDeduction = 0.0

        if (settings.workMode == "PIECE") {
            totalEarnedSalary = activeTxList.filter { it.type == "PIECE_WORK" }.sumOf { it.amount }
        } else {
            val calcCal = Calendar.getInstance().apply { timeInMillis = effectiveStartMidnightMs }
            while (calcCal.timeInMillis <= cutoffMidnightMs) {
                val dayMs = calcCal.timeInMillis
                if (!LeaveUtils.isDayInLeave(dayMs, activeLeaves)) {
                    val dayRate = resolveDailyRateForDay(dayMs, settings, activeHistories)
                    totalEarnedSalary += dayRate

                    val dayAbsTxs = activeTxList.filter { tx ->
                        tx.type == "ABSENCE" && startOfDayMs(tx.timestamp) == dayMs
                    }
                    val dayRes = WorkScheduleResolver.resolveForDay(dayMs, weeklySchedules)
                    for (tx in dayAbsTxs) {
                        val snap = shiftSnapshots[tx.clientUuid]
                        if (snap != null) {
                            absenceDeduction += snap.salaryDeductionAmount
                        } else if (!dayRes.blocksAbsenceDeduction && dayRes.effectiveHours > 0.0) {
                            val absHours = if (tx.amount <= 0.0) dayRes.effectiveHours else tx.amount
                            absenceDeduction += WorkScheduleResolver.calculateHourlyAbsenceDeductionForResolution(dayRate, absHours, dayRes)
                        }
                    }
                }
                calcCal.add(Calendar.DAY_OF_YEAR, 1)
            }

            if (effectivePriorAbsences > 0) {
                val currentDailyRate = resolveDailyRateForDay(cutoffMidnightMs, settings, activeHistories)
                absenceDeduction += effectivePriorAbsences * currentDailyRate
            }
        }

        val totalSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount } + effectivePriorSpendings
        val totalDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount } + effectivePriorDraws
        val totalDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

        val netEarnedAfterAbsence = maxOf(0.0, totalEarnedSalary - absenceDeduction)
        val netSettlementBalance = if (settings.isSpendingDeductedFromSalary) {
            effectiveOpeningBalance + netEarnedAfterAbsence + totalDeposits - totalSpendings - totalDraws
        } else {
            effectiveOpeningBalance + netEarnedAfterAbsence + totalDeposits - totalDraws
        }

        val nextDayAfterCutoffMs = Calendar.getInstance().apply {
            timeInMillis = cutoffMidnightMs
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
        val nextPeriodStartMs = maxOf(effectiveStartMidnightMs, nextDayAfterCutoffMs)

        return SettlementComputation(
            effectiveCutoffMs = effectiveCutoffMs,
            nextPeriodStartMs = nextPeriodStartMs,
            openingBaselineTxToInsert = openingBaselineTx,
            settlementAmount = MoneyUtils.roundMoney2(netSettlementBalance),
            priorStartMidnightMs = effectiveStartMidnightMs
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
        weeklySchedules: List<WeeklyWorkSchedule> = emptyList(),
        lockedClosures: List<AccountClosure> = emptyList(),
        shiftSnapshots: Map<String, ShiftAbsenceSnapshot> = emptyMap()
    ): SettlementRepairResult {
        val activeAll = txList.filter { !it.isDeleted }
        val settlementTxs = activeAll.filter { it.type == "SETTLEMENT" }.sortedBy { it.timestamp }
        if (settlementTxs.isEmpty()) {
            return SettlementRepairResult(emptyList(), null, changed = false)
        }
        val latestLockedCutoffMs = AccountClosureGuard.latestClosedCutoffMs(lockedClosures)

        val activeLeaves = leaves.filter { !it.isDeleted }
        val activeHistories = salaryHistories.filter { !it.isDeleted }
        val openingTx = activeAll.filter { it.type == "OPENING_BALANCE" }.minByOrNull { it.timestamp }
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
        var prevSettlementEndMs: Long? = null

        val updatedSettlements = mutableListOf<Transaction>()
        var finalSettlementNet = initialOpening
        var latestSettlementWasLocked = false
        var isFirstPeriod = true

        for (sTx in settlementTxs) {
            val sCutoffMs = sTx.timestamp
            val isLockedSettlement = !sTx.lockedClosureUuid.isNullOrBlank() ||
                lockedClosures.any {
                    it.isLocked && (it.clientUuid == sTx.clientUuid || it.settlementTxUuid == sTx.clientUuid)
                } ||
                (latestLockedCutoffMs != null && sCutoffMs <= latestLockedCutoffMs)

            val cutoffMidnightMs = startOfDayMs(sCutoffMs)
            if (isLockedSettlement) {
                // Phase 8 immutability: NEVER recalculate or alter a settlement inside a closed period
                finalSettlementNet = sTx.amount
                prevOpening = sTx.amount
                prevSettlementEndMs = sCutoffMs
                prevStartMs = Calendar.getInstance().apply {
                    timeInMillis = cutoffMidnightMs
                    add(Calendar.DAY_OF_YEAR, 1)
                }.timeInMillis
                latestSettlementWasLocked = true
                isFirstPeriod = false
                continue
            }

            latestSettlementWasLocked = false
            val startMidnightMs = startOfDayMs(prevStartMs)
            val txStartMs = if (prevSettlementEndMs != null && prevSettlementEndMs!! < endOfDayMs(prevSettlementEndMs!!)) {
                prevSettlementEndMs!! + 1L
            } else {
                startMidnightMs
            }

            val activeTxList = activeAll.filter {
                it.timestamp >= txStartMs &&
                    it.timestamp <= sCutoffMs &&
                    it.type != "SETTLEMENT" &&
                    it.type != "OPENING_BALANCE" &&
                    it.clientUuid != sTx.clientUuid &&
                    !(it.type == "ABSENCE" && !it.withSpending && !shiftSnapshots.containsKey(it.clientUuid))
            }

            var periodEarned = 0.0
            var periodAbsenceDeduction = 0.0

            if (settings.workMode == "PIECE") {
                periodEarned = activeTxList.filter { it.type == "PIECE_WORK" }.sumOf { it.amount }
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
                        val dayRes = WorkScheduleResolver.resolveForDay(dayMs, weeklySchedules)
                        for (tx in dayAbsTxs) {
                            val snap = shiftSnapshots[tx.clientUuid]
                            if (snap != null) {
                                periodAbsenceDeduction += snap.salaryDeductionAmount
                            } else if (!dayRes.blocksAbsenceDeduction && dayRes.effectiveHours > 0.0) {
                                val absHours = if (tx.amount <= 0.0) dayRes.effectiveHours else tx.amount
                                periodAbsenceDeduction += WorkScheduleResolver.calculateHourlyAbsenceDeductionForResolution(dayRate, absHours, dayRes)
                            }
                        }
                    }
                    calcCal.add(Calendar.DAY_OF_YEAR, 1)
                }

                if (isFirstPeriod && settings.priorAbsenceCount > 0) {
                    val rate = resolveDailyRateForDay(cutoffMidnightMs, settings, activeHistories)
                    periodAbsenceDeduction += settings.priorAbsenceCount * rate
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
            prevSettlementEndMs = sCutoffMs
            prevStartMs = Calendar.getInstance().apply {
                timeInMillis = cutoffMidnightMs
                add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
            isFirstPeriod = false
        }

        val openingChanged = !latestSettlementWasLocked &&
            kotlin.math.abs(settings.openingBalance - finalSettlementNet) > 0.01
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
