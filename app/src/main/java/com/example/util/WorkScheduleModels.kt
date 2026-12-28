package com.example.util

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

/**
 * Defines which account scope a local weekly work schedule belongs to.
 * Stored strictly locally inside the app (no Supabase tables/columns/SQL).
 */
enum class WorkScheduleScope {
    INDIVIDUAL,
    ENTERPRISE
}

/**
 * Defines a weekly work-hours schedule mapped to one or more days of the week.
 * Day numbers follow java.util.Calendar constants:
 *   SATURDAY=7, SUNDAY=1, MONDAY=2, TUESDAY=3, WEDNESDAY=4, THURSDAY=5, FRIDAY=6
 *
 * When [isActive] is false, the covered day(s) are explicitly treated as a weekly holiday
 * (no absence counted and no absence deduction charged).
 */
data class WeeklyWorkSchedule(
    val clientUuid: String = UUID.randomUUID().toString(),
    val name: String = "",
    val hoursPerDay: Double = 12.0,
    val daysOfWeek: Set<Int> = emptySet(),
    val isActive: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "LOCAL",
    val isDeleted: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("client_uuid", clientUuid)
        .put("name", name.trim())
        .put("hours_per_day", if (isActive) hoursPerDay.coerceIn(0.5, 24.0) else hoursPerDay.coerceIn(0.0, 24.0))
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
            val isActive = obj.optBoolean("is_active", obj.optBoolean("isActive", true))
            val rawHours = obj.optDouble("hours_per_day", obj.optDouble("hoursPerDay", if (isActive) 12.0 else 0.0))
            if (isActive && rawHours <= 0.0) return null
            return WeeklyWorkSchedule(
                clientUuid = uuid,
                name = obj.optString("name", "").trim(),
                hoursPerDay = if (isActive) rawHours.coerceIn(0.5, 24.0) else rawHours.coerceIn(0.0, 24.0),
                daysOfWeek = days,
                isActive = isActive,
                updatedAt = obj.optLong("updated_at_ms", obj.optLong("updatedAt", 0L)),
                syncState = obj.optString("sync_state", obj.optString("syncState", "LOCAL")).ifBlank { "LOCAL" },
                isDeleted = obj.optBoolean("is_deleted", obj.optBoolean("isDeleted", false))
            )
        }
    }
}

sealed class DayScheduleResolution(
    val effectiveHours: Double,
    val isExplicitlyScheduled: Boolean,
    val isHoliday: Boolean = false,
    val blocksAbsenceDeduction: Boolean = false
) {
    /** Active working day with configured hours (0.5..24.0). */
    data class Scheduled(val hours: Double, val scheduleName: String) :
        DayScheduleResolution(effectiveHours = hours, isExplicitlyScheduled = true, isHoliday = false, blocksAbsenceDeduction = false)

    /** Explicitly disabled weekly holiday: never counted as absence and never deducted. */
    data class Holiday(val dayOfWeek: Int, val scheduleName: String = "") :
        DayScheduleResolution(effectiveHours = 0.0, isExplicitlyScheduled = true, isHoliday = true, blocksAbsenceDeduction = true)

    /** Legacy untouched state: no weekly schedule has ever been configured at all. */
    data class NoSchedulesConfigured(val fallbackHours: Double = DEFAULT_LEGACY_HOURS) :
        DayScheduleResolution(effectiveHours = fallbackHours, isExplicitlyScheduled = false, isHoliday = false, blocksAbsenceDeduction = false)

    /**
     * Other days are configured, but this day was omitted.
     * Never silently falls back to 12 hours or causes an erroneous absence deduction.
     */
    data class UnscheduledDay(val dayOfWeek: Int, val fallbackHours: Double = 0.0) :
        DayScheduleResolution(effectiveHours = fallbackHours, isExplicitlyScheduled = false, isHoliday = false, blocksAbsenceDeduction = true)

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
     * Resolves work hours for a given day:
     * - If NO schedules exist at all -> NoSchedulesConfigured(12.0) (preserves untouched legacy accounts).
     * - If a non-deleted schedule covers this day with isActive=false -> Holiday(dow) (0h, no absence deduction).
     * - If a non-deleted schedule covers this day with isActive=true -> Scheduled(hours, name).
     * - If schedules exist for other days but this day is omitted -> UnscheduledDay(dow, 0.0) (no wrong 12h deduction).
     */
    fun resolveForDay(
        dayMs: Long,
        schedules: List<WeeklyWorkSchedule>,
        legacyFallbackHours: Double = DEFAULT_LEGACY_DAY_HOURS
    ): DayScheduleResolution {
        val nonDeleted = schedules.filter { !it.isDeleted && it.daysOfWeek.isNotEmpty() }
        if (nonDeleted.isEmpty()) {
            return DayScheduleResolution.NoSchedulesConfigured(legacyFallbackHours.coerceAtLeast(0.5))
        }
        val dow = dayOfWeekForMs(dayMs)
        val matched = nonDeleted
            .sortedWith(compareByDescending<WeeklyWorkSchedule> { it.updatedAt }.thenBy { it.clientUuid })
            .firstOrNull { dow in it.daysOfWeek }
        return when {
            matched == null -> DayScheduleResolution.UnscheduledDay(dow, 0.0)
            !matched.isActive -> DayScheduleResolution.Holiday(dow, matched.name)
            matched.hoursPerDay > 0.0 -> DayScheduleResolution.Scheduled(matched.hoursPerDay, matched.name)
            else -> DayScheduleResolution.Holiday(dow, matched.name)
        }
    }

    fun resolveScheduledHoursForDay(
        dayMs: Long,
        schedules: List<WeeklyWorkSchedule>,
        legacyFallbackHours: Double = DEFAULT_LEGACY_DAY_HOURS
    ): Double = resolveForDay(dayMs, schedules, legacyFallbackHours).effectiveHours

    /**
     * Returns days of the week not explicitly covered by any schedule (working or holiday).
     * Empty when no schedules are configured at all.
     */
    fun findUnscheduledDays(schedules: List<WeeklyWorkSchedule>): List<Int> {
        val nonDeleted = schedules.filter { !it.isDeleted && it.daysOfWeek.isNotEmpty() }
        if (nonDeleted.isEmpty()) return emptyList()
        val covered = nonDeleted.flatMap { it.daysOfWeek }.toSet()
        return ARABIC_WEEK_DAYS.map { it.first }.filter { it !in covered }
    }

    /**
     * Builds a normalized 7-day editor list (Saturday..Friday), one independent entry per day.
     * - Preserves existing per-day hours and active/disabled state from group or per-day schedules.
     * - If [existing] is empty: defaults all 7 days to enabled (12h Sat–Thu, 6h Fri) so the user can tweak freely.
     * - If [existing] is partial (some days omitted): marks omitted days as disabled (holiday) rather than guessing 12h.
     */
    fun expandToSevenDayEntries(
        existing: List<WeeklyWorkSchedule>,
        defaultWorkingHours: Double = DEFAULT_LEGACY_DAY_HOURS,
        defaultFridayHours: Double = 6.0
    ): List<WeeklyWorkSchedule> {
        val nonDeleted = existing.filter { !it.isDeleted && it.daysOfWeek.isNotEmpty() }
        val hasExisting = nonDeleted.isNotEmpty()
        val now = System.currentTimeMillis()
        return ARABIC_WEEK_DAYS.map { (dow, label) ->
            val matched = nonDeleted
                .sortedWith(compareByDescending<WeeklyWorkSchedule> { it.updatedAt }.thenBy { it.clientUuid })
                .firstOrNull { dow in it.daysOfWeek }
            if (matched != null) {
                WeeklyWorkSchedule(
                    clientUuid = "day-$dow",
                    name = label,
                    hoursPerDay = if (matched.hoursPerDay > 0.0) matched.hoursPerDay.coerceIn(0.5, 24.0) else defaultWorkingHours,
                    daysOfWeek = setOf(dow),
                    isActive = matched.isActive && matched.hoursPerDay > 0.0,
                    updatedAt = matched.updatedAt.takeIf { it > 0L } ?: now,
                    syncState = "LOCAL",
                    isDeleted = false
                )
            } else {
                val defaultHrs = if (dow == Calendar.FRIDAY) defaultFridayHours else defaultWorkingHours
                WeeklyWorkSchedule(
                    clientUuid = "day-$dow",
                    name = label,
                    hoursPerDay = defaultHrs.coerceIn(0.5, 24.0),
                    daysOfWeek = setOf(dow),
                    isActive = !hasExisting,
                    updatedAt = now,
                    syncState = "LOCAL",
                    isDeleted = false
                )
            }
        }
    }

    /**
     * Compact Arabic summary for a set of days (e.g., "السبت - الخميس" or "الجمعة").
     */
    fun daysSummaryAr(daysOfWeek: Set<Int>): String {
        val ordered = ARABIC_WEEK_DAYS.map { it.first }
        val indices = daysOfWeek.mapNotNull { dow -> ordered.indexOf(dow).takeIf { it >= 0 } }.sorted()
        if (indices.isEmpty()) return ""
        if (indices.size == 7) return "جميع أيام الأسبوع (السبت - الجمعة)"
        val isContiguous = indices.zipWithNext().all { (a, b) -> b == a + 1 }
        return if (isContiguous && indices.size >= 3) {
            "${ARABIC_WEEK_DAYS[indices.first()].second} - ${ARABIC_WEEK_DAYS[indices.last()].second}"
        } else {
            indices.joinToString("، ") { ARABIC_WEEK_DAYS[it].second }
        }
    }

    /**
     * Groups saved per-day or multi-day schedules into clean schedule cards sharing
     * the same (isActive, hoursPerDay) so the multi-group Add UI stays concise and
     * backward-compatible with earlier 7-day entries.
     */
    fun groupSchedulesByHoursAndState(schedules: List<WeeklyWorkSchedule>): List<WeeklyWorkSchedule> {
        val nonDeleted = schedules.filter { !it.isDeleted && it.daysOfWeek.isNotEmpty() }
        if (nonDeleted.isEmpty()) return emptyList()
        // If entries are already multi-day groups (any entry covers >1 day), preserve them cleanly
        if (nonDeleted.any { it.daysOfWeek.size > 1 }) {
            return nonDeleted.sortedBy { s ->
                val ordered = ARABIC_WEEK_DAYS.map { it.first }
                s.daysOfWeek.minOfOrNull { ordered.indexOf(it).let { idx -> if (idx >= 0) idx else 99 } } ?: 99
            }
        }
        val ordered = ARABIC_WEEK_DAYS.map { it.first }
        val byKey = linkedMapOf<Pair<Boolean, Double>, MutableSet<Int>>()
        nonDeleted
            .sortedBy { s -> s.daysOfWeek.minOfOrNull { ordered.indexOf(it).let { idx -> if (idx >= 0) idx else 99 } } ?: 99 }
            .forEach { s ->
                val active = s.isActive && s.hoursPerDay > 0.0
                val hrs = if (active) s.hoursPerDay else 0.0
                val key = active to hrs
                byKey.getOrPut(key) { linkedSetOf() }.addAll(s.daysOfWeek)
            }
        return byKey.entries.mapIndexed { idx, (key, days) ->
            val (active, hrs) = key
            val hrLabel = if (hrs % 1.0 == 0.0) "${hrs.toInt()}" else String.format(java.util.Locale.US, "%.1f", hrs)
            val name = if (active) "دوام $hrLabel ساعة" else "عطلة أسبوعية"
            WeeklyWorkSchedule(
                clientUuid = "grp-${idx + 1}-${if (active) hrLabel else "off"}",
                name = name,
                hoursPerDay = hrs,
                daysOfWeek = days,
                isActive = active,
                updatedAt = System.currentTimeMillis(),
                syncState = "LOCAL",
                isDeleted = false
            )
        }
    }

    /**
     * Validates an entire schedule list (e.g., 7-day editor save) preventing duplicate days
     * across active/holiday entries and ensuring working days have hours in 0.5..24.0.
     */
    fun validateScheduleList(schedules: List<WeeklyWorkSchedule>): Result<List<WeeklyWorkSchedule>> {
        val nonDeleted = schedules.filter { !it.isDeleted }
        val seenDays = mutableSetOf<Int>()
        for (sched in nonDeleted) {
            if (sched.daysOfWeek.isEmpty() || sched.daysOfWeek.any { it !in 1..7 }) {
                return Result.failure(IllegalArgumentException("يرجى اختيار يوم واحد على الأقل من أيام الأسبوع."))
            }
            if (sched.isActive && (sched.hoursPerDay < 0.5 || sched.hoursPerDay > 24.0)) {
                val names = ARABIC_WEEK_DAYS.filter { it.first in sched.daysOfWeek }.joinToString("، ") { it.second }
                return Result.failure(
                    IllegalArgumentException("ساعات العمل لليوم ($names) يجب أن تكون بين 0.5 و 24 ساعة.")
                )
            }
            val dupes = seenDays.intersect(sched.daysOfWeek)
            if (dupes.isNotEmpty()) {
                val names = ARABIC_WEEK_DAYS.filter { it.first in dupes }.joinToString("، ") { it.second }
                return Result.failure(
                    IllegalStateException("يوجد تكرار أو تعارض في جدول الدوام للأيام التالية: $names.")
                )
            }
            seenDays.addAll(sched.daysOfWeek)
        }
        return Result.success(nonDeleted)
    }

    /**
     * Validates that the candidate schedule does not collide with another active schedule on the same day.
     */
    fun validateSchedule(
        existing: List<WeeklyWorkSchedule>,
        candidate: WeeklyWorkSchedule
    ): Result<WeeklyWorkSchedule> {
        if (candidate.isActive && (candidate.hoursPerDay <= 0.0 || candidate.hoursPerDay > 24.0)) {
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
     * - If scheduledHoursForDay <= 0.0 (holiday / disabled / unscheduled day): returns 0.0 (never falls back to 12h!).
     * - Full-day absence (absenceHours <= 0 or >= scheduledHoursForDay) deducts exactly one full day rate.
     * - Partial absence deducts (absenceHours / scheduledHoursForDay) * dailyRate.
     */
    fun calculateHourlyAbsenceDeduction(
        dailyRateForDay: Double,
        absenceHours: Double,
        scheduledHoursForDay: Double
    ): Double {
        if (dailyRateForDay <= 0.0 || scheduledHoursForDay <= 0.0) return 0.0
        val effectiveAbsenceHours = if (absenceHours <= 0.0) scheduledHoursForDay else absenceHours
        val hourlyRate = dailyRateForDay / scheduledHoursForDay
        return minOf(dailyRateForDay, effectiveAbsenceHours * hourlyRate)
    }

    fun calculateHourlyAbsenceDeductionForResolution(
        dailyRateForDay: Double,
        absenceHours: Double,
        resolution: DayScheduleResolution
    ): Double {
        if (resolution.blocksAbsenceDeduction || resolution.effectiveHours <= 0.0) return 0.0
        return calculateHourlyAbsenceDeduction(dailyRateForDay, absenceHours, resolution.effectiveHours)
    }

    fun summaryArabic(schedules: List<WeeklyWorkSchedule>): String {
        val nonDeleted = schedules.filter { !it.isDeleted && it.daysOfWeek.isNotEmpty() }
        if (nonDeleted.isEmpty()) return "غير مضبوط (الافتراضي 12 ساعة حتى التخصيص)"
        val expanded = expandToSevenDayEntries(nonDeleted)
        val workingDays = expanded.filter { it.isActive }
        val holidays = expanded.count { !it.isActive }
        val totalHours = workingDays.sumOf { it.hoursPerDay }
        val totalLabel = if (totalHours % 1.0 == 0.0) "${totalHours.toInt()}" else String.format(java.util.Locale.US, "%.1f", totalHours)
        return "${workingDays.size} أيام دوام • $holidays عطلة • $totalLabel ساعة/أسبوع"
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
 * Strictly local SharedPreferences store for Individual and Enterprise weekly work schedules.
 * - Never synced to Supabase (no remote tables, columns, or SQL required).
 * - Never cleared on logout, login, or account-tier switch.
 * - Included in local/GZIP backups and restored cleanly on another device.
 */
object LocalWorkScheduleStore {
    const val KEY_INDIVIDUAL_SCHEDULES = "weekly_work_schedules_individual_json"
    const val KEY_ENTERPRISE_SCHEDULES = "weekly_work_schedules_enterprise_json"

    private fun keyFor(scope: WorkScheduleScope): String = when (scope) {
        WorkScheduleScope.INDIVIDUAL -> KEY_INDIVIDUAL_SCHEDULES
        WorkScheduleScope.ENTERPRISE -> KEY_ENTERPRISE_SCHEDULES
    }

    fun load(
        prefs: SharedPreferences,
        scope: WorkScheduleScope,
        includeDeleted: Boolean = false
    ): List<WeeklyWorkSchedule> {
        val raw = prefs.getString(keyFor(scope), null)
        if (!raw.isNullOrBlank()) {
            val all = WorkScheduleResolver.fromJsonArrayString(raw)
            return if (includeDeleted) all else all.filter { !it.isDeleted }
        }
        // Safe one-time read fallback for existing Enterprise users who stored schedules inside company_settings_json
        if (scope == WorkScheduleScope.ENTERPRISE) {
            val legacy = CompanySettingsStore.load(prefs).workSchedules
            return if (includeDeleted) legacy else legacy.filter { !it.isDeleted }
        }
        return emptyList()
    }

    fun exportJsonString(prefs: SharedPreferences, scope: WorkScheduleScope): String {
        val list = load(prefs, scope, includeDeleted = true)
        return if (list.isEmpty()) "" else WorkScheduleResolver.toJsonArrayString(list)
    }

    fun mergeSchedules(
        existing: List<WeeklyWorkSchedule>,
        incoming: List<WeeklyWorkSchedule>
    ): List<WeeklyWorkSchedule> {
        val merged = linkedMapOf<String, WeeklyWorkSchedule>()
        existing.forEach { item ->
            val prev = merged[item.clientUuid]
            if (prev == null || shouldReplaceSchedule(prev, item)) {
                merged[item.clientUuid] = item
            }
        }
        incoming.forEach { item ->
            val prev = merged[item.clientUuid]
            if (prev == null || shouldReplaceSchedule(prev, item)) {
                merged[item.clientUuid] = item
            }
        }
        return merged.values.toList()
    }

    private fun shouldReplaceSchedule(existing: WeeklyWorkSchedule, incoming: WeeklyWorkSchedule): Boolean {
        return when {
            incoming.updatedAt > existing.updatedAt -> true
            incoming.updatedAt == existing.updatedAt && incoming.isDeleted && !existing.isDeleted -> true
            else -> false
        }
    }

    fun save(
        prefs: SharedPreferences,
        scope: WorkScheduleScope,
        schedules: List<WeeklyWorkSchedule>
    ): List<WeeklyWorkSchedule> {
        val now = System.currentTimeMillis()
        val previousAll = load(prefs, scope, includeDeleted = true)
        val previousByUuid = previousAll.associateBy { it.clientUuid }
        val normalizedIncoming = schedules.map { item ->
            val prev = previousByUuid[item.clientUuid]
            val contentChanged = prev != null && (
                prev.name != item.name ||
                    prev.hoursPerDay != item.hoursPerDay ||
                    prev.daysOfWeek != item.daysOfWeek ||
                    prev.isActive != item.isActive ||
                    prev.isDeleted != item.isDeleted
                )
            val resolvedUpdatedAt = when {
                contentChanged && item.updatedAt <= (prev?.updatedAt ?: 0L) -> maxOf(now, (prev?.updatedAt ?: 0L) + 1L)
                item.updatedAt <= 0L -> now
                else -> item.updatedAt
            }
            item.copy(updatedAt = resolvedUpdatedAt)
        }
        val incomingUuids = normalizedIncoming.map { it.clientUuid }.toSet()
        val tombstones = previousAll.mapNotNull { prev ->
            if (prev.clientUuid in incomingUuids) null
            else if (prev.isDeleted) prev
            else prev.copy(
                isActive = false,
                isDeleted = true,
                updatedAt = maxOf(now, prev.updatedAt + 1L)
            )
        }
        val persistedAll = normalizedIncoming + tombstones
        val activeOnly = normalizedIncoming.filter { !it.isDeleted }
        prefs.edit().putString(keyFor(scope), WorkScheduleResolver.toJsonArrayString(persistedAll)).commit()
        // Keep Enterprise legacy company_settings_json mirrored locally ONLY (never pushed to Supabase)
        if (scope == WorkScheduleScope.ENTERPRISE) {
            val currentCompany = CompanySettingsStore.load(prefs)
            CompanySettingsStore.save(
                prefs,
                currentCompany.copy(
                    workSchedulesJson = WorkScheduleResolver.toJsonArrayString(activeOnly),
                    updatedAt = currentCompany.updatedAt
                )
            )
        }
        return activeOnly
    }

    fun clear(prefs: SharedPreferences, scope: WorkScheduleScope) {
        prefs.edit().remove(keyFor(scope)).commit()
    }

    fun restoreFromBackup(
        prefs: SharedPreferences,
        individualJson: String?,
        enterpriseJson: String?,
        legacyCompanySettingsJson: String?
    ) {
        val editor = prefs.edit()
        individualJson?.trim()?.takeIf { it.isNotBlank() }?.let { raw ->
            val parsed = WorkScheduleResolver.fromJsonArrayString(raw)
            if (parsed.isNotEmpty()) {
                val existing = load(prefs, WorkScheduleScope.INDIVIDUAL, includeDeleted = true)
                val merged = mergeSchedules(existing, parsed)
                editor.putString(KEY_INDIVIDUAL_SCHEDULES, WorkScheduleResolver.toJsonArrayString(merged))
            }
        }
        val entSource = enterpriseJson?.trim()?.takeIf { it.isNotBlank() }
            ?: legacyCompanySettingsJson?.trim()?.takeIf { it.isNotBlank() }?.let { rawCompany ->
                try {
                    CompanySettings.fromJson(JSONObject(rawCompany)).workSchedulesJson.takeIf { it.isNotBlank() && it != "[]" }
                } catch (_: Exception) {
                    null
                }
            }
        entSource?.let { raw ->
            val parsed = WorkScheduleResolver.fromJsonArrayString(raw)
            if (parsed.isNotEmpty()) {
                val existing = load(prefs, WorkScheduleScope.ENTERPRISE, includeDeleted = true)
                val merged = mergeSchedules(existing, parsed)
                editor.putString(KEY_ENTERPRISE_SCHEDULES, WorkScheduleResolver.toJsonArrayString(merged))
            }
        }
        editor.commit()
    }
}

/**
 * Tracks explicit daily-report approvals idempotently per worker + day.
 * Strictly separate from Phase 8 Financial Period Closures (AccountClosure).
 */
object DailyReportApprovalStore {
    private const val KEY_APPROVED_DAYS = "daily_report_approved_days"

    private fun normalizeWorkerKey(workerKey: String): String =
        workerKey.trim().lowercase().ifBlank { "default" }

    private fun keyFor(workerKey: String, dayMs: Long): String {
        val normWorker = normalizeWorkerKey(workerKey)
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

    /**
     * Exports sorted, deduplicated approved day-midnight timestamps for [workerKey]
     * so they travel cleanly inside GZIP JSON V2 backups without altering balance logic.
     */
    fun exportApprovedDaysForWorker(prefs: SharedPreferences, workerKey: String): List<Long> {
        val prefix = "${normalizeWorkerKey(workerKey)}::"
        return prefs.getStringSet(KEY_APPROVED_DAYS, emptySet()).orEmpty()
            .filter { it.startsWith(prefix) }
            .mapNotNull { it.removePrefix(prefix).toLongOrNull() }
            .filter { it > 0L }
            .map { SalaryCalculationEngine.startOfDayMs(it) }
            .distinct()
            .sorted()
    }

    /**
     * Idempotently merges (unions) approved days from backup into local storage.
     * Never removes existing local approvals and never creates duplicates.
     */
    fun restoreApprovedDaysForWorker(
        prefs: SharedPreferences,
        workerKey: String,
        approvedDaysMs: List<Long>
    ) {
        if (approvedDaysMs.isEmpty()) return
        val existing = prefs.getStringSet(KEY_APPROVED_DAYS, emptySet()).orEmpty().toMutableSet()
        var changed = false
        approvedDaysMs.forEach { rawDay ->
            if (rawDay > 0L) {
                val key = keyFor(workerKey, rawDay)
                if (existing.add(key)) changed = true
            }
        }
        if (changed) {
            prefs.edit().putStringSet(KEY_APPROVED_DAYS, existing).commit()
        }
    }
}
