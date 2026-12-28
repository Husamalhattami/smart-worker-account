package com.example.util

import android.content.SharedPreferences
import com.example.data.Transaction
import com.example.sync.MoneyUtils
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID

/**
 * Defines how daily salary and daily spending are allocated across a day's active shifts.
 * Default is BY_HOURS (actual shift duration including overnight shifts).
 */
enum class ShiftDistributionMode {
    BY_HOURS,
    EQUAL_SPLIT;

    fun labelAr(): String = when (this) {
        BY_HOURS -> "حسب الساعات الفعلية"
        EQUAL_SPLIT -> "توزيع متساوٍ بين الورديات"
    }

    companion object {
        fun fromString(raw: String?): ShiftDistributionMode = when (raw?.trim()?.uppercase(Locale.US)) {
            EQUAL_SPLIT.name -> EQUAL_SPLIT
            else -> BY_HOURS
        }
    }
}

/**
 * User-defined work shift (no hardcoded names, times, or count).
 * Supports overnight shifts where endTime <= startTime (e.g., 22:00 -> 06:00 = 8 hours).
 * Stored strictly locally in SharedPreferences (no Room v21 or Supabase SQL changes).
 */
data class WorkShift(
    val shiftUuid: String = UUID.randomUUID().toString(),
    val name: String,
    val startTime: String, // "HH:mm"
    val endTime: String,   // "HH:mm"
    val daysOfWeek: Set<Int> = WorkScheduleResolver.ARABIC_WEEK_DAYS.map { it.first }.toSet(),
    val isActive: Boolean = true,
    val isDeleted: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val crossesMidnight: Boolean
        get() {
            val s = ShiftCalculator.parseTimeMinutes(startTime) ?: return false
            val e = ShiftCalculator.parseTimeMinutes(endTime) ?: return false
            return e <= s
        }

    val durationHours: Double
        get() = ShiftCalculator.computeDurationHours(startTime, endTime)

    val timeRangeLabel: String
        get() = if (crossesMidnight) "$startTime - $endTime (+1 يوم)" else "$startTime - $endTime"

    fun toJson(): JSONObject = JSONObject()
        .put("shift_uuid", shiftUuid)
        .put("name", name.trim())
        .put("start_time", startTime.trim())
        .put("end_time", endTime.trim())
        .put("days_of_week", JSONArray(daysOfWeek.filter { it in 1..7 }.sorted()))
        .put("is_active", isActive)
        .put("is_deleted", isDeleted)
        .put("updated_at_ms", updatedAt)

    companion object {
        fun fromJson(obj: JSONObject?): WorkShift? {
            if (obj == null) return null
            val name = obj.optString("name", "").trim()
            val start = obj.optString("start_time", obj.optString("startTime", "")).trim()
            val end = obj.optString("end_time", obj.optString("endTime", "")).trim()
            if (name.isBlank() || ShiftCalculator.parseTimeMinutes(start) == null || ShiftCalculator.parseTimeMinutes(end) == null) {
                return null
            }
            val days = mutableSetOf<Int>()
            val arr = obj.optJSONArray("days_of_week") ?: obj.optJSONArray("daysOfWeek")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val d = arr.optInt(i, -1)
                    if (d in 1..7) days.add(d)
                }
            }
            if (days.isEmpty()) return null
            val uuid = obj.optString("shift_uuid", obj.optString("shiftUuid", "")).trim()
                .ifBlank { UUID.randomUUID().toString() }
            return WorkShift(
                shiftUuid = uuid,
                name = name,
                startTime = start,
                endTime = end,
                daysOfWeek = days,
                isActive = obj.optBoolean("is_active", obj.optBoolean("isActive", true)),
                isDeleted = obj.optBoolean("is_deleted", obj.optBoolean("isDeleted", false)),
                updatedAt = obj.optLong("updated_at_ms", obj.optLong("updatedAt", 0L))
            )
        }
    }
}

/**
 * Immutable historical snapshot stored per ABSENCE transaction (keyed by txClientUuid).
 * Guarantees that renaming, editing, disabling, deleting, or changing shift count later
 * NEVER alters any past calculation, report, or settled balance.
 */
data class ShiftAbsenceSnapshot(
    val txClientUuid: String,
    val shiftUuid: String,
    val shiftName: String,
    val startTime: String,
    val endTime: String,
    val shiftHours: Double,
    val dayTotalHours: Double,
    val activeShiftsCountForDay: Int,
    val distributionMode: ShiftDistributionMode,
    val withSpending: Boolean,
    val isSpendingDeductedFromSalary: Boolean,
    val salaryDeductionAmount: Double,
    val shiftSpendingAmount: Double,
    val externalSpendingCharge: Double,
    val isFullDayFromShifts: Boolean = false,
    val dayMidnightMs: Long,
    val recordedAtMs: Long = System.currentTimeMillis()
) {
    /**
     * Exact fraction of the accounting day represented by this missed shift snapshot.
     */
    val dayFraction: Double
        get() = when {
            activeShiftsCountForDay <= 0 -> 1.0
            distributionMode == ShiftDistributionMode.EQUAL_SPLIT ->
                (1.0 / activeShiftsCountForDay.toDouble()).coerceIn(0.0, 1.0)
            dayTotalHours > 0.0 -> (shiftHours / dayTotalHours).coerceIn(0.0, 1.0)
            else -> (1.0 / activeShiftsCountForDay.toDouble()).coerceIn(0.0, 1.0)
        }

    fun toJson(): JSONObject = JSONObject()
        .put("tx_client_uuid", txClientUuid)
        .put("shift_uuid", shiftUuid)
        .put("shift_name", shiftName)
        .put("start_time", startTime)
        .put("end_time", endTime)
        .put("shift_hours", shiftHours)
        .put("day_total_hours", dayTotalHours)
        .put("active_shifts_count_for_day", activeShiftsCountForDay)
        .put("distribution_mode", distributionMode.name)
        .put("with_spending", withSpending)
        .put("is_spending_deducted_from_salary", isSpendingDeductedFromSalary)
        .put("salary_deduction_amount", salaryDeductionAmount)
        .put("shift_spending_amount", shiftSpendingAmount)
        .put("external_spending_charge", externalSpendingCharge)
        .put("is_full_day_from_shifts", isFullDayFromShifts)
        .put("day_midnight_ms", dayMidnightMs)
        .put("recorded_at_ms", recordedAtMs)

    companion object {
        fun fromJson(obj: JSONObject?): ShiftAbsenceSnapshot? {
            if (obj == null) return null
            val txUuid = obj.optString("tx_client_uuid", obj.optString("txClientUuid", "")).trim()
            val shiftUuid = obj.optString("shift_uuid", obj.optString("shiftUuid", "")).trim()
            if (txUuid.isBlank() || shiftUuid.isBlank()) return null
            return ShiftAbsenceSnapshot(
                txClientUuid = txUuid,
                shiftUuid = shiftUuid,
                shiftName = obj.optString("shift_name", obj.optString("shiftName", "وردية")).trim().ifBlank { "وردية" },
                startTime = obj.optString("start_time", obj.optString("startTime", "00:00")).trim(),
                endTime = obj.optString("end_time", obj.optString("endTime", "00:00")).trim(),
                shiftHours = obj.optDouble("shift_hours", obj.optDouble("shiftHours", 0.0)).coerceAtLeast(0.0),
                dayTotalHours = obj.optDouble("day_total_hours", obj.optDouble("dayTotalHours", 0.0)).coerceAtLeast(0.0),
                activeShiftsCountForDay = obj.optInt("active_shifts_count_for_day", obj.optInt("activeShiftsCountForDay", 1)).coerceAtLeast(1),
                distributionMode = ShiftDistributionMode.fromString(
                    obj.optString("distribution_mode", obj.optString("distributionMode", ShiftDistributionMode.BY_HOURS.name))
                ),
                withSpending = obj.optBoolean("with_spending", obj.optBoolean("withSpending", true)),
                isSpendingDeductedFromSalary = obj.optBoolean("is_spending_deducted_from_salary", obj.optBoolean("isSpendingDeductedFromSalary", true)),
                salaryDeductionAmount = obj.optDouble("salary_deduction_amount", obj.optDouble("salaryDeductionAmount", 0.0)).coerceAtLeast(0.0),
                shiftSpendingAmount = obj.optDouble("shift_spending_amount", obj.optDouble("shiftSpendingAmount", 0.0)).coerceAtLeast(0.0),
                externalSpendingCharge = obj.optDouble("external_spending_charge", obj.optDouble("externalSpendingCharge", 0.0)).coerceAtLeast(0.0),
                isFullDayFromShifts = obj.optBoolean("is_full_day_from_shifts", obj.optBoolean("isFullDayFromShifts", false)),
                dayMidnightMs = obj.optLong("day_midnight_ms", obj.optLong("dayMidnightMs", 0L)),
                recordedAtMs = obj.optLong("recorded_at_ms", obj.optLong("recordedAtMs", System.currentTimeMillis()))
            )
        }
    }
}

sealed class ShiftAbsenceConflict {
    object None : ShiftAbsenceConflict()
    data class DuplicateShift(val shiftName: String) : ShiftAbsenceConflict()
    data class FullDayAlreadyRecorded(val shiftName: String) : ShiftAbsenceConflict()
    data class ShiftAlreadyRecordedOnFullDay(val existingShiftNames: List<String>) : ShiftAbsenceConflict()
}

object ShiftCalculator {
    private val TIME_REGEX = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")

    fun parseTimeMinutes(raw: String): Int? {
        val normalized = raw.trim()
            .replace('٠', '0').replace('١', '1').replace('٢', '2')
            .replace('٣', '3').replace('٤', '4').replace('٥', '5')
            .replace('٦', '6').replace('٧', '7').replace('٨', '8').replace('٩', '9')
        val match = TIME_REGEX.matchEntire(normalized) ?: return null
        val h = match.groupValues[1].toIntOrNull() ?: return null
        val m = match.groupValues[2].toIntOrNull() ?: return null
        return h * 60 + m
    }

    fun normalizeTime(raw: String): String? {
        val mins = parseTimeMinutes(raw) ?: return null
        return String.format(Locale.US, "%02d:%02d", mins / 60, mins % 60)
    }

    /**
     * Computes shift duration in hours, supporting overnight shifts cleanly:
     * - "08:00" -> "16:00" = 8.0 hours
     * - "22:00" -> "06:00" = 8.0 hours (crosses midnight)
     * - "08:00" -> "08:00" = 24.0 hours
     */
    fun computeDurationHours(startTime: String, endTime: String): Double {
        val startMin = parseTimeMinutes(startTime) ?: return 0.0
        val endMin = parseTimeMinutes(endTime) ?: return 0.0
        val diffMin = if (endMin <= startMin) (1440 - startMin) + endMin else endMin - startMin
        return diffMin / 60.0
    }

    fun formatHours(hours: Double): String {
        val rounded = Math.round(hours * 100.0) / 100.0
        return if (rounded % 1.0 == 0.0) "${rounded.toInt()}" else String.format(Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
    }

    fun validateShift(shift: WorkShift): Result<WorkShift> {
        val cleanName = shift.name.trim()
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("يرجى إدخال اسم الوردية."))
        }
        val normStart = normalizeTime(shift.startTime)
            ?: return Result.failure(IllegalArgumentException("صيغة وقت البداية غير صحيحة. استخدم HH:mm مثل 08:00."))
        val normEnd = normalizeTime(shift.endTime)
            ?: return Result.failure(IllegalArgumentException("صيغة وقت النهاية غير صحيحة. استخدم HH:mm مثل 16:00."))
        if (shift.daysOfWeek.isEmpty() || shift.daysOfWeek.any { it !in 1..7 }) {
            return Result.failure(IllegalArgumentException("يرجى اختيار يوم عمل واحد على الأقل للوردية."))
        }
        val duration = computeDurationHours(normStart, normEnd)
        if (duration <= 0.0 || duration > 24.0) {
            return Result.failure(IllegalArgumentException("مدة الوردية يجب أن تكون أكبر من 0 وحتى 24 ساعة."))
        }
        return Result.success(
            shift.copy(
                name = cleanName,
                startTime = normStart,
                endTime = normEnd,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * Returns ONLY enabled, non-deleted shifts assigned to the day-of-week of [dayMs].
     * Overnight shifts are assigned to their start day.
     */
    fun activeShiftsForDay(dayMs: Long, shifts: List<WorkShift>): List<WorkShift> {
        val dow = WorkScheduleResolver.dayOfWeekForMs(dayMs)
        return shifts
            .filter { !it.isDeleted && it.isActive && dow in it.daysOfWeek }
            .sortedBy { parseTimeMinutes(it.startTime) ?: Int.MAX_VALUE }
    }

    fun totalScheduledHoursForDay(dayMs: Long, shifts: List<WorkShift>): Double {
        return activeShiftsForDay(dayMs, shifts).sumOf { it.durationHours }
    }

    fun computeShiftShareRatio(
        shift: WorkShift,
        dayActiveShifts: List<WorkShift>,
        mode: ShiftDistributionMode
    ): Double {
        if (dayActiveShifts.isEmpty()) return 1.0
        return when (mode) {
            ShiftDistributionMode.EQUAL_SPLIT -> 1.0 / dayActiveShifts.size.toDouble()
            ShiftDistributionMode.BY_HOURS -> {
                val totalHours = dayActiveShifts.sumOf { it.durationHours }
                if (totalHours > 0.0) shift.durationHours / totalHours else 1.0 / dayActiveShifts.size.toDouble()
            }
        }
    }

    fun computeShiftValue(
        dailyAmount: Double,
        shift: WorkShift,
        dayActiveShifts: List<WorkShift>,
        mode: ShiftDistributionMode
    ): Double {
        if (dailyAmount <= 0.0) return 0.0
        return MoneyUtils.roundMoney2(dailyAmount * computeShiftShareRatio(shift, dayActiveShifts, mode))
    }

    /**
     * Builds the immutable historical snapshot for a shift absence:
     * - Salary deduction is ALWAYS computed and applied regardless of [withSpending].
     * - [withSpending] == false («بدون صرفة»): zero spending recorded or charged.
     * - [withSpending] == true («مع الصرفة»):
     *   - Outside salary (`isSpendingDeductedFromSalary == false`): records externalSpendingCharge separately (does NOT alter salary).
     *   - Inside salary (`isSpendingDeductedFromSalary == true`): externalSpendingCharge = 0.0 and NEVER records unreceived spending as received.
     */
    fun buildSnapshot(
        txClientUuid: String,
        dayMs: Long,
        shift: WorkShift,
        dayActiveShifts: List<WorkShift>,
        distributionMode: ShiftDistributionMode,
        dailyRateForDay: Double,
        dailySpendingForDay: Double,
        withSpending: Boolean,
        isSpendingDeductedFromSalary: Boolean,
        isFullDayFromShifts: Boolean = false,
        recordedAtMs: Long = System.currentTimeMillis()
    ): ShiftAbsenceSnapshot {
        val effectiveList = if (dayActiveShifts.any { it.shiftUuid == shift.shiftUuid }) dayActiveShifts else (dayActiveShifts + shift)
        val totalHours = effectiveList.sumOf { it.durationHours }
        val ratio = computeShiftShareRatio(shift, effectiveList, distributionMode)
        val salaryDeduction = MoneyUtils.roundMoney2(maxOf(0.0, dailyRateForDay * ratio))
        val shiftSpendingShare = MoneyUtils.roundMoney2(maxOf(0.0, dailySpendingForDay * ratio))
        val externalCharge = if (withSpending && !isSpendingDeductedFromSalary) shiftSpendingShare else 0.0
        return ShiftAbsenceSnapshot(
            txClientUuid = txClientUuid,
            shiftUuid = shift.shiftUuid,
            shiftName = shift.name.trim(),
            startTime = shift.startTime.trim(),
            endTime = shift.endTime.trim(),
            shiftHours = shift.durationHours,
            dayTotalHours = totalHours,
            activeShiftsCountForDay = effectiveList.size.coerceAtLeast(1),
            distributionMode = distributionMode,
            withSpending = withSpending,
            isSpendingDeductedFromSalary = isSpendingDeductedFromSalary,
            salaryDeductionAmount = salaryDeduction,
            shiftSpendingAmount = shiftSpendingShare,
            externalSpendingCharge = externalCharge,
            isFullDayFromShifts = isFullDayFromShifts,
            dayMidnightMs = SalaryCalculationEngine.startOfDayMs(dayMs),
            recordedAtMs = recordedAtMs
        )
    }

    /**
     * Prevents duplicate shift absences on the same calendar day:
     * - Blocks recording the same shiftUuid twice on the same day.
     * - Blocks recording an individual shift on a day that already has a full-day absence.
     */
    fun checkDuplicateShiftAbsence(
        dayMs: Long,
        shiftUuid: String,
        shiftName: String,
        existingTxs: List<Transaction>,
        snapshots: Map<String, ShiftAbsenceSnapshot>
    ): ShiftAbsenceConflict {
        val targetDay = SalaryCalculationEngine.startOfDayMs(dayMs)
        val activeAbsOnDay = existingTxs.filter {
            !it.isDeleted && it.type == "ABSENCE" && SalaryCalculationEngine.startOfDayMs(it.timestamp) == targetDay
        }
        for (tx in activeAbsOnDay) {
            val snap = snapshots[tx.clientUuid]
            if (snap == null) {
                // Legacy/full-day absence without shift snapshot
                if (tx.withSpending) {
                    return ShiftAbsenceConflict.FullDayAlreadyRecorded(shiftName)
                }
            } else if (snap.shiftUuid == shiftUuid) {
                return ShiftAbsenceConflict.DuplicateShift(snap.shiftName)
            }
        }
        return ShiftAbsenceConflict.None
    }

    fun checkFullDayAbsenceConflict(
        dayMs: Long,
        existingTxs: List<Transaction>,
        snapshots: Map<String, ShiftAbsenceSnapshot>
    ): ShiftAbsenceConflict {
        val targetDay = SalaryCalculationEngine.startOfDayMs(dayMs)
        val activeAbsOnDay = existingTxs.filter {
            !it.isDeleted && it.type == "ABSENCE" && SalaryCalculationEngine.startOfDayMs(it.timestamp) == targetDay
        }
        val shiftNames = activeAbsOnDay.mapNotNull { snapshots[it.clientUuid]?.shiftName }.distinct()
        return if (shiftNames.isNotEmpty()) {
            ShiftAbsenceConflict.ShiftAlreadyRecordedOnFullDay(shiftNames)
        } else {
            ShiftAbsenceConflict.None
        }
    }

    /**
     * Computes remaining spending share eligible for auto daily spending on a day
     * when shifts exist (inside-salary mode excludes missed shift spending shares).
     */
    fun adjustedAutoDailySpendingForDay(
        dayMidnightMs: Long,
        baseDailySpending: Double,
        isSpendingDeductedFromSalary: Boolean,
        dayAbsTxs: List<Transaction>,
        snapshots: Map<String, ShiftAbsenceSnapshot>
    ): Double {
        if (baseDailySpending <= 0.0) return 0.0
        val activeDayAbs = dayAbsTxs.filter {
            !it.isDeleted && it.type == "ABSENCE" && SalaryCalculationEngine.startOfDayMs(it.timestamp) == dayMidnightMs
        }
        if (activeDayAbs.isEmpty()) return MoneyUtils.roundMoney2(baseDailySpending)
        val shiftSnaps = activeDayAbs.mapNotNull { snapshots[it.clientUuid] }
        if (shiftSnaps.isEmpty()) return MoneyUtils.roundMoney2(baseDailySpending)
        val missedFraction = shiftSnaps.sumOf { it.dayFraction }.coerceIn(0.0, 1.0)
        // For inside-salary spending, NEVER auto-post spending for missed shifts!
        // For outside-salary spending, also exclude missed shifts whose policy is "بدون صرفة" or already charged via externalSpendingCharge.
        return if (isSpendingDeductedFromSalary) {
            MoneyUtils.roundMoney2(baseDailySpending * (1.0 - missedFraction))
        } else {
            val handledFraction = shiftSnaps.sumOf { it.dayFraction }.coerceIn(0.0, 1.0)
            MoneyUtils.roundMoney2(baseDailySpending * (1.0 - handledFraction))
        }
    }

    /**
     * Human-readable tag embedded into voiceText so shift context remains legible even on cloud-synced views.
     */
    fun formatShiftTag(snapshot: ShiftAbsenceSnapshot): String {
        val spendingLabel = when {
            !snapshot.withSpending -> "بدون صرفة"
            !snapshot.isSpendingDeductedFromSalary -> "مع الصرفة (خارج الراتب)"
            else -> "مع الصرفة (داخل الراتب - لا تُسجل كمستلمة)"
        }
        return "[وردية: ${snapshot.shiftName} | ${snapshot.startTime}-${snapshot.endTime} | $spendingLabel]"
    }

    /**
     * Checks whether a given shift UUID is referenced by any historical (non-deleted or deleted) snapshot.
     * Used to protect historical records and distinguish unused shifts (safe to hard-delete) from used ones.
     */
    fun isShiftReferencedInSnapshots(shiftUuid: String, snapshots: Map<String, ShiftAbsenceSnapshot>): Boolean {
        return snapshots.values.any { it.shiftUuid == shiftUuid }
    }

    fun toJsonArrayString(shifts: List<WorkShift>): String {
        val arr = JSONArray()
        shifts.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    fun fromJsonArrayString(raw: String?): List<WorkShift> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    WorkShift.fromJson(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * Strictly local SharedPreferences store for Work Shifts & Distribution Mode
 * scoped separately per account type (INDIVIDUAL vs ENTERPRISE).
 * Note: Never synced directly to Supabase; included in local GZIP JSON backups.
 */
object LocalShiftStore {
    const val KEY_INDIVIDUAL_SHIFTS = "work_shifts_individual_json"
    const val KEY_ENTERPRISE_SHIFTS = "work_shifts_enterprise_json"
    const val KEY_INDIVIDUAL_DIST_MODE = "work_shift_dist_mode_individual"
    const val KEY_ENTERPRISE_DIST_MODE = "work_shift_dist_mode_enterprise"
    const val KEY_INDIVIDUAL_DIST_MODE_UPDATED_AT = "work_shift_dist_mode_individual_updated_at"
    const val KEY_ENTERPRISE_DIST_MODE_UPDATED_AT = "work_shift_dist_mode_enterprise_updated_at"

    private fun shiftsKey(scope: WorkScheduleScope): String = when (scope) {
        WorkScheduleScope.INDIVIDUAL -> KEY_INDIVIDUAL_SHIFTS
        WorkScheduleScope.ENTERPRISE -> KEY_ENTERPRISE_SHIFTS
    }

    private fun modeKey(scope: WorkScheduleScope): String = when (scope) {
        WorkScheduleScope.INDIVIDUAL -> KEY_INDIVIDUAL_DIST_MODE
        WorkScheduleScope.ENTERPRISE -> KEY_ENTERPRISE_DIST_MODE
    }

    private fun modeUpdatedAtKey(scope: WorkScheduleScope): String = when (scope) {
        WorkScheduleScope.INDIVIDUAL -> KEY_INDIVIDUAL_DIST_MODE_UPDATED_AT
        WorkScheduleScope.ENTERPRISE -> KEY_ENTERPRISE_DIST_MODE_UPDATED_AT
    }

    fun loadShifts(prefs: SharedPreferences, scope: WorkScheduleScope, includeDeleted: Boolean = false): List<WorkShift> {
        val raw = prefs.getString(shiftsKey(scope), null)
        val parsed = ShiftCalculator.fromJsonArrayString(raw)
        return if (includeDeleted) parsed else parsed.filter { !it.isDeleted }
    }

    fun saveShifts(prefs: SharedPreferences, scope: WorkScheduleScope, shifts: List<WorkShift>): List<WorkShift> {
        val json = ShiftCalculator.toJsonArrayString(shifts)
        prefs.edit().putString(shiftsKey(scope), json).commit()
        return shifts.filter { !it.isDeleted }
    }

    fun mergeShifts(existing: List<WorkShift>, incoming: List<WorkShift>): List<WorkShift> {
        val merged = linkedMapOf<String, WorkShift>()
        existing.forEach { shift ->
            val prev = merged[shift.shiftUuid]
            if (prev == null || shouldReplaceShift(prev, shift)) {
                merged[shift.shiftUuid] = shift
            }
        }
        incoming.forEach { shift ->
            val prev = merged[shift.shiftUuid]
            if (prev == null || shouldReplaceShift(prev, shift)) {
                merged[shift.shiftUuid] = shift
            }
        }
        return merged.values.toList()
    }

    private fun shouldReplaceShift(existing: WorkShift, incoming: WorkShift): Boolean {
        return when {
            incoming.updatedAt > existing.updatedAt -> true
            incoming.updatedAt == existing.updatedAt && incoming.isDeleted && !existing.isDeleted -> true
            else -> false
        }
    }

    fun loadDistributionMode(prefs: SharedPreferences, scope: WorkScheduleScope): ShiftDistributionMode {
        return ShiftDistributionMode.fromString(prefs.getString(modeKey(scope), ShiftDistributionMode.BY_HOURS.name))
    }

    fun loadDistributionModeUpdatedAt(prefs: SharedPreferences, scope: WorkScheduleScope): Long {
        return prefs.getLong(modeUpdatedAtKey(scope), 0L).coerceAtLeast(0L)
    }

    fun saveDistributionMode(
        prefs: SharedPreferences,
        scope: WorkScheduleScope,
        mode: ShiftDistributionMode,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        prefs.edit()
            .putString(modeKey(scope), mode.name)
            .putLong(modeUpdatedAtKey(scope), updatedAt.coerceAtLeast(0L))
            .commit()
    }

    fun exportShiftsJson(prefs: SharedPreferences, scope: WorkScheduleScope): String {
        val all = loadShifts(prefs, scope, includeDeleted = true)
        return if (all.isEmpty()) "" else ShiftCalculator.toJsonArrayString(all)
    }

    fun restoreFromBackup(
        prefs: SharedPreferences,
        individualShiftsJson: String?,
        enterpriseShiftsJson: String?,
        individualMode: String?,
        enterpriseMode: String?,
        individualModeUpdatedAt: Long = 0L,
        enterpriseModeUpdatedAt: Long = 0L
    ) {
        val editor = prefs.edit()
        individualShiftsJson?.trim()?.takeIf { it.isNotBlank() }?.let { raw ->
            val parsed = ShiftCalculator.fromJsonArrayString(raw)
            if (parsed.isNotEmpty()) {
                val existing = loadShifts(prefs, WorkScheduleScope.INDIVIDUAL, includeDeleted = true)
                val merged = mergeShifts(existing, parsed)
                editor.putString(KEY_INDIVIDUAL_SHIFTS, ShiftCalculator.toJsonArrayString(merged))
            }
        }
        enterpriseShiftsJson?.trim()?.takeIf { it.isNotBlank() }?.let { raw ->
            val parsed = ShiftCalculator.fromJsonArrayString(raw)
            if (parsed.isNotEmpty()) {
                val existing = loadShifts(prefs, WorkScheduleScope.ENTERPRISE, includeDeleted = true)
                val merged = mergeShifts(existing, parsed)
                editor.putString(KEY_ENTERPRISE_SHIFTS, ShiftCalculator.toJsonArrayString(merged))
            }
        }
        individualMode?.trim()?.takeIf { it.isNotBlank() }?.let { modeStr ->
            val localAt = loadDistributionModeUpdatedAt(prefs, WorkScheduleScope.INDIVIDUAL)
            val shouldApply = individualModeUpdatedAt > localAt ||
                (localAt == 0L && !prefs.contains(KEY_INDIVIDUAL_DIST_MODE))
            if (shouldApply) {
                editor.putString(KEY_INDIVIDUAL_DIST_MODE, ShiftDistributionMode.fromString(modeStr).name)
                if (individualModeUpdatedAt > 0L) {
                    editor.putLong(KEY_INDIVIDUAL_DIST_MODE_UPDATED_AT, individualModeUpdatedAt)
                }
            }
        }
        enterpriseMode?.trim()?.takeIf { it.isNotBlank() }?.let { modeStr ->
            val localAt = loadDistributionModeUpdatedAt(prefs, WorkScheduleScope.ENTERPRISE)
            val shouldApply = enterpriseModeUpdatedAt > localAt ||
                (localAt == 0L && !prefs.contains(KEY_ENTERPRISE_DIST_MODE))
            if (shouldApply) {
                editor.putString(KEY_ENTERPRISE_DIST_MODE, ShiftDistributionMode.fromString(modeStr).name)
                if (enterpriseModeUpdatedAt > 0L) {
                    editor.putLong(KEY_ENTERPRISE_DIST_MODE_UPDATED_AT, enterpriseModeUpdatedAt)
                }
            }
        }
        editor.commit()
    }
}

/**
 * Strictly local SharedPreferences sidecar storing immutable [ShiftAbsenceSnapshot] records
 * per worker (keyed by tx.clientUuid). Never modifies Room v21 or Supabase SQL.
 */
object LocalShiftSnapshotStore {
    private const val KEY_PREFIX = "shift_absence_snapshots_json_"

    private fun keyForWorker(workerKey: String?): String {
        val normalized = workerKey?.trim()?.lowercase(Locale.US)?.ifBlank { "default" } ?: "default"
        return "$KEY_PREFIX$normalized"
    }

    fun loadAll(prefs: SharedPreferences, workerKey: String?): Map<String, ShiftAbsenceSnapshot> {
        val raw = prefs.getString(keyForWorker(workerKey), null) ?: return emptyMap()
        return parseJsonMap(raw)
    }

    fun saveAll(prefs: SharedPreferences, workerKey: String?, map: Map<String, ShiftAbsenceSnapshot>) {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v.toJson()) }
        prefs.edit().putString(keyForWorker(workerKey), obj.toString()).commit()
    }

    fun put(prefs: SharedPreferences, workerKey: String?, snapshot: ShiftAbsenceSnapshot) {
        val updated = loadAll(prefs, workerKey).toMutableMap()
        updated[snapshot.txClientUuid] = snapshot
        saveAll(prefs, workerKey, updated)
    }

    fun remove(prefs: SharedPreferences, workerKey: String?, txClientUuid: String) {
        val current = loadAll(prefs, workerKey)
        if (!current.containsKey(txClientUuid)) return
        val updated = current.toMutableMap()
        updated.remove(txClientUuid)
        saveAll(prefs, workerKey, updated)
    }

    fun renameWorkerKey(prefs: SharedPreferences, oldWorkerKey: String, newWorkerKey: String) {
        val oldKey = keyForWorker(oldWorkerKey)
        val newKey = keyForWorker(newWorkerKey)
        if (oldKey == newKey) return
        val oldRaw = prefs.getString(oldKey, null) ?: return
        val existingNew = loadAll(prefs, newWorkerKey).toMutableMap()
        parseJsonMap(oldRaw).forEach { (uuid, snap) -> existingNew.putIfAbsent(uuid, snap) }
        saveAll(prefs, newWorkerKey, existingNew)
        prefs.edit().remove(oldKey).commit()
    }

    fun exportJsonString(prefs: SharedPreferences, workerKey: String?): String {
        val map = loadAll(prefs, workerKey)
        if (map.isEmpty()) return ""
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v.toJson()) }
        return obj.toString()
    }

    fun restoreFromBackup(prefs: SharedPreferences, workerKey: String?, rawJson: String?) {
        if (rawJson.isNullOrBlank()) return
        val incoming = parseJsonMap(rawJson)
        if (incoming.isEmpty()) return
        val merged = loadAll(prefs, workerKey).toMutableMap()
        incoming.forEach { (uuid, snap) -> merged.putIfAbsent(uuid, snap) }
        saveAll(prefs, workerKey, merged)
    }

    fun isShiftUsedAcrossWorkers(prefs: SharedPreferences, workerKeys: List<String>, shiftUuid: String): Boolean {
        return workerKeys.any { wk -> ShiftCalculator.isShiftReferencedInSnapshots(shiftUuid, loadAll(prefs, wk)) }
    }

    fun parseJsonMap(raw: String): Map<String, ShiftAbsenceSnapshot> {
        return try {
            val obj = JSONObject(raw)
            val result = linkedMapOf<String, ShiftAbsenceSnapshot>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val snap = ShiftAbsenceSnapshot.fromJson(obj.optJSONObject(k))
                if (snap != null) result[k] = snap
            }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }
}
