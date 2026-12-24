package com.example.util

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

/**
 * Defines a weekly work-hours schedule mapped to one or more days of the week.
 * Day numbers follow java.util.Calendar constants:
 *   SATURDAY=7, SUNDAY=1, MONDAY=2, TUESDAY=3, WEDNESDAY=4, THURSDAY=5, FRIDAY=6
 */
data class WeeklyWorkSchedule(
    val clientUuid: String = UUID.randomUUID().toString(),
    val name: String = "",
    val hoursPerDay: Double = 12.0,
    val daysOfWeek: Set<Int> = emptySet(),
    val isActive: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING",
    val isDeleted: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("client_uuid", clientUuid)
        .put("name", name.trim())
        .put("hours_per_day", hoursPerDay.coerceIn(0.5, 24.0))
        .put("days_of_week", JSONArray(daysOfWeek.filter { it in 1..7 }.sorted()))
        .put("is_active", isActive)
        .put("updated_at_ms", updatedAt)
        .put("sync_state", syncState)
        .put("is_deleted", isDeleted)

    companion object {
        fun fromJson(obj: JSONObject?): WeeklyWorkSchedule? {
            if (obj == null) return null
            val days = mutableSetOf<Int>()
            val arr = obj.optJSONArray("days_of_week") ?: obj.optJSONArray("daysOfWeek")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val d = arr.optInt(i, -1)
                    if (d in 1..7) days.add(d)
                }
            } else {
                val csv = obj.optString("daysOfWeekCsv", obj.optString("days_of_week_csv", ""))
                csv.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..7 }.forEach { days.add(it) }
            }
            val uuid = obj.optString("client_uuid", obj.optString("clientUuid", "")).trim()
                .ifBlank { UUID.randomUUID().toString() }
            val hours = obj.optDouble("hours_per_day", obj.optDouble("hoursPerDay", 12.0))
            if (hours <= 0.0) return null
            return WeeklyWorkSchedule(
                clientUuid = uuid,
                name = obj.optString("name", "").trim(),
                hoursPerDay = hours.coerceIn(0.5, 24.0),
                daysOfWeek = days,
                isActive = obj.optBoolean("is_active", obj.optBoolean("isActive", true)),
                updatedAt = obj.optLong("updated_at_ms", obj.optLong("updatedAt", System.currentTimeMillis())),
                syncState = obj.optString("sync_state", obj.optString("syncState", "PENDING")).ifBlank { "PENDING" },
                isDeleted = obj.optBoolean("is_deleted", obj.optBoolean("isDeleted", false))
            )
        }
    }
}

sealed class DayScheduleResolution(val effectiveHours: Double, val isExplicitlyScheduled: Boolean) {
    data class Scheduled(val hours: Double, val scheduleName: String) : DayScheduleResolution(hours, true)
    data class NoSchedulesConfigured(val fallbackHours: Double = DEFAULT_LEGACY_HOURS) : DayScheduleResolution(fallbackHours, false)
    data class UnscheduledDay(val dayOfWeek: Int, val fallbackHours: Double = DEFAULT_LEGACY_HOURS) : DayScheduleResolution(fallbackHours, false)

    companion object {
        const val DEFAULT_LEGACY_HOURS = 12.0
    }
}

object WorkScheduleResolver {
    const val DEFAULT_LEGACY_DAY_HOURS = 12.0

    /** Ordered Arabic week starting Saturday -> Friday */
    val ARABIC_WEEK_DAYS: List<Pair<Int, String>> = listOf(
        Calendar.SATURDAY to "السبت",
        Calendar.SUNDAY to "الأحد",
        Calendar.MONDAY to "الإثنين",
        Calendar.TUESDAY to "الثلاثاء",
        Calendar.WEDNESDAY to "الأربعاء",
        Calendar.THURSDAY to "الخميس",
        Calendar.FRIDAY to "الجمعة"
    )

    fun dayLabelAr(dayOfWeek: Int): String =
        ARABIC_WEEK_DAYS.firstOrNull { it.first == dayOfWeek }?.second ?: ""

    fun dayOfWeekForMs(timestampMs: Long): Int {
        return Calendar.getInstance().apply { timeInMillis = timestampMs }.get(Calendar.DAY_OF_WEEK)
    }

    /**
     * Resolves work hours for a given day without silently assuming unscheduled days are holidays.
     * - If the organization has NO active schedules: returns NoSchedulesConfigured(12.0) (legacy behavior).
     * - If the day matches an active schedule: returns Scheduled(schedule.hoursPerDay, schedule.name).
     * - If other days are scheduled but this day is NOT covered: returns UnscheduledDay(dayOfWeek, 12.0)
     *   so callers can display an explicit warning and let the owner decide rather than guessing.
     */
    fun resolveForDay(
        dayMs: Long,
        schedules: List<WeeklyWorkSchedule>,
        legacyFallbackHours: Double = DEFAULT_LEGACY_DAY_HOURS
    ): DayScheduleResolution {
        val active = schedules.filter { !it.isDeleted && it.isActive && it.hoursPerDay > 0.0 && it.daysOfWeek.isNotEmpty() }
        if (active.isEmpty()) {
            return DayScheduleResolution.NoSchedulesConfigured(legacyFallbackHours.coerceAtLeast(0.5))
        }
        val dow = dayOfWeekForMs(dayMs)
        val matched = active
            .sortedWith(compareByDescending<WeeklyWorkSchedule> { it.updatedAt }.thenBy { it.clientUuid })
            .firstOrNull { dow in it.daysOfWeek }
        return if (matched != null) {
            DayScheduleResolution.Scheduled(matched.hoursPerDay, matched.name)
        } else {
            DayScheduleResolution.UnscheduledDay(dow, legacyFallbackHours.coerceAtLeast(0.5))
        }
    }

    fun resolveScheduledHoursForDay(
        dayMs: Long,
        schedules: List<WeeklyWorkSchedule>,
        legacyFallbackHours: Double = DEFAULT_LEGACY_DAY_HOURS
    ): Double = resolveForDay(dayMs, schedules, legacyFallbackHours).effectiveHours

    /**
     * Returns any days of week that have NO active schedule assigned (empty if no schedules configured at all).
     */
    fun findUnscheduledDays(schedules: List<WeeklyWorkSchedule>): List<Int> {
        val active = schedules.filter { !it.isDeleted && it.isActive && it.daysOfWeek.isNotEmpty() }
        if (active.isEmpty()) return emptyList()
        val covered = active.flatMap { it.daysOfWeek }.toSet()
        return ARABIC_WEEK_DAYS.map { it.first }.filter { it !in covered }
    }

    /**
     * Validates that the candidate schedule does not collide with another active schedule on the same day.
     */
    fun validateSchedule(
        existing: List<WeeklyWorkSchedule>,
        candidate: WeeklyWorkSchedule
    ): Result<WeeklyWorkSchedule> {
        if (candidate.hoursPerDay <= 0.0 || candidate.hoursPerDay > 24.0) {
            return Result.failure(IllegalArgumentException("عدد ساعات العمل اليومية يجب أن يكون بين 0.5 و 24 ساعة."))
        }
        if (candidate.daysOfWeek.isEmpty() || candidate.daysOfWeek.any { it !in 1..7 }) {
            return Result.failure(IllegalArgumentException("يرجى اختيار يوم واحد على الأقل من أيام الأسبوع."))
        }
        if (candidate.isActive && !candidate.isDeleted) {
            val overlappingDays = mutableSetOf<Int>()
            existing.filter { !it.isDeleted && it.isActive && it.clientUuid != candidate.clientUuid }
                .forEach { other ->
                    overlappingDays.addAll(other.daysOfWeek.intersect(candidate.daysOfWeek))
                }
            if (overlappingDays.isNotEmpty()) {
                val names = ARABIC_WEEK_DAYS.filter { it.first in overlappingDays }.joinToString("، ") { it.second }
                return Result.failure(
                    IllegalStateException("يوجد تعارض في جدول الدوام للأيام التالية: $names. عدّل الجدول السابق أو أزل هذه الأيام أولاً.")
                )
            }
        }
        return Result.success(candidate)
    }

    /**
     * Computes hourly absence deduction using the worker's actual daily rate for that day
     * divided by the scheduled work hours for that specific day of the week.
     * - Full-day absence (absenceHours <= 0 or >= scheduledHoursForDay) deducts exactly one full day rate.
     * - Partial absence deducts (absenceHours / scheduledHoursForDay) * dailyRate.
     */
    fun calculateHourlyAbsenceDeduction(
        dailyRateForDay: Double,
        absenceHours: Double,
        scheduledHoursForDay: Double
    ): Double {
        if (dailyRateForDay <= 0.0) return 0.0
        val effectiveScheduled = if (scheduledHoursForDay > 0.0) scheduledHoursForDay else DEFAULT_LEGACY_DAY_HOURS
        val effectiveAbsenceHours = if (absenceHours <= 0.0) effectiveScheduled else absenceHours
        val hourlyRate = dailyRateForDay / effectiveScheduled
        return minOf(dailyRateForDay, effectiveAbsenceHours * hourlyRate)
    }

    fun toJsonArrayString(schedules: List<WeeklyWorkSchedule>): String {
        val arr = JSONArray()
        schedules.forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    fun fromJsonArrayString(raw: String?): List<WeeklyWorkSchedule> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    WeeklyWorkSchedule.fromJson(arr.optJSONObject(i))?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * Tracks explicit daily-report approvals idempotently per worker + day.
 * Strictly separate from Phase 8 Financial Period Closures (AccountClosure).
 */
object DailyReportApprovalStore {
    private const val KEY_APPROVED_DAYS = "daily_report_approved_days"

    private fun keyFor(workerKey: String, dayMs: Long): String {
        val normWorker = workerKey.trim().lowercase().ifBlank { "default" }
        val dayMidnight = SalaryCalculationEngine.startOfDayMs(dayMs)
        return "$normWorker::$dayMidnight"
    }

    fun isDayApproved(prefs: SharedPreferences, workerKey: String, dayMs: Long): Boolean {
        val set = prefs.getStringSet(KEY_APPROVED_DAYS, emptySet()).orEmpty()
        return set.contains(keyFor(workerKey, dayMs))
    }

    /**
     * Marks a daily report as approved AT MOST ONCE.
     * Returns true if newly approved, false if already approved (prevents double posting).
     */
    fun approveDayOnce(prefs: SharedPreferences, workerKey: String, dayMs: Long): Boolean {
        val key = keyFor(workerKey, dayMs)
        val set = prefs.getStringSet(KEY_APPROVED_DAYS, emptySet()).orEmpty().toMutableSet()
        if (set.contains(key)) return false
        set.add(key)
        prefs.edit().putStringSet(KEY_APPROVED_DAYS, set).apply()
        return true
    }
}
