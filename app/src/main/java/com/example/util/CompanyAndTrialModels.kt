package com.example.util

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import com.example.sync.AccountTier
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/**
 * Organization/Company settings — strictly separate from individual employee SalarySettings.
 */
data class CompanySettings(
    val companyName: String = "",
    val workStartTime: String = "08:00",
    val workEndTime: String = "17:00",
    val workDaysPerWeek: Int = 6,
    val dailyShiftHours: Int = 8,
    val address: String = "",
    val phone: String = "",
    val email: String = "",
    val notes: String = "",
    val workSchedulesJson: String = "[]",
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING"
) {
    val workSchedules: List<WeeklyWorkSchedule>
        get() = WorkScheduleResolver.fromJsonArrayString(workSchedulesJson)

    fun withWorkSchedules(schedules: List<WeeklyWorkSchedule>): CompanySettings {
        return copy(workSchedulesJson = WorkScheduleResolver.toJsonArrayString(schedules))
    }

    fun toJson(): JSONObject = JSONObject()
        .put("companyName", companyName.trim())
        .put("workStartTime", workStartTime.trim().ifBlank { "08:00" })
        .put("workEndTime", workEndTime.trim().ifBlank { "17:00" })
        .put("workDaysPerWeek", workDaysPerWeek.coerceIn(1, 7))
        .put("dailyShiftHours", dailyShiftHours.coerceIn(1, 24))
        .put("address", address.trim())
        .put("phone", phone.trim())
        .put("email", email.trim())
        .put("notes", notes.trim())
        .put("workSchedulesJson", workSchedulesJson.ifBlank { "[]" })
        .put("updatedAt", updatedAt)
        .put("syncState", syncState)

    fun toSyncPayloadJson(): JSONObject = JSONObject()
        .put("company_name", companyName.trim())
        .put("work_start_time", workStartTime.trim().ifBlank { "08:00" })
        .put("work_end_time", workEndTime.trim().ifBlank { "17:00" })
        .put("work_days_per_week", workDaysPerWeek.coerceIn(1, 7))
        .put("daily_shift_hours", dailyShiftHours.coerceIn(1, 24))
        .put("address", address.trim())
        .put("phone", phone.trim())
        .put("email", email.trim())
        .put("notes", notes.trim())
        .put("updated_at_ms", updatedAt)

    companion object {
        fun fromJson(obj: JSONObject?): CompanySettings {
            if (obj == null) return CompanySettings()
            val rawSchedules = when {
                obj.has("workSchedulesJson") -> obj.optString("workSchedulesJson", "[]")
                obj.has("work_schedules_json") -> obj.optString("work_schedules_json", "[]")
                obj.optJSONArray("work_schedules") != null -> obj.optJSONArray("work_schedules")?.toString() ?: "[]"
                else -> "[]"
            }.ifBlank { "[]" }
            return CompanySettings(
                companyName = obj.optString("companyName", obj.optString("company_name", "")).trim(),
                workStartTime = obj.optString("workStartTime", obj.optString("work_start_time", "08:00")).trim().ifBlank { "08:00" },
                workEndTime = obj.optString("workEndTime", obj.optString("work_end_time", "17:00")).trim().ifBlank { "17:00" },
                workDaysPerWeek = obj.optInt("workDaysPerWeek", obj.optInt("work_days_per_week", 6)).coerceIn(1, 7),
                dailyShiftHours = obj.optInt("dailyShiftHours", obj.optInt("daily_shift_hours", 8)).coerceIn(1, 24),
                address = obj.optString("address", "").trim(),
                phone = obj.optString("phone", "").trim(),
                email = obj.optString("email", "").trim(),
                notes = obj.optString("notes", "").trim(),
                workSchedulesJson = rawSchedules,
                updatedAt = obj.optLong("updatedAt", obj.optLong("updated_at_ms", System.currentTimeMillis())),
                syncState = obj.optString("syncState", "PENDING").ifBlank { "PENDING" }
            )
        }
    }
}

/**
 * Configurable trial limits loaded from preferences / server trial_config (not hardcoded in UI).
 */
data class ConfigurableTrialPolicy(
    val individualMaxWorkers: Int = 1,
    val enterpriseMaxWorkers: Int = 3,
    val trialDurationDays: Int = 5,
    val trialOperationsLimit: Int = 20
) {
    fun maxWorkersForTier(tier: String): Int {
        return if (tier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            enterpriseMaxWorkers.coerceAtLeast(1)
        } else {
            individualMaxWorkers.coerceAtLeast(1)
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("individualMaxWorkers", individualMaxWorkers.coerceAtLeast(1))
        .put("enterpriseMaxWorkers", enterpriseMaxWorkers.coerceAtLeast(1))
        .put("trialDurationDays", trialDurationDays.coerceAtLeast(1))
        .put("trialOperationsLimit", trialOperationsLimit.coerceAtLeast(1))

    companion object {
        fun fromJson(obj: JSONObject?): ConfigurableTrialPolicy {
            if (obj == null) return ConfigurableTrialPolicy()
            return ConfigurableTrialPolicy(
                individualMaxWorkers = obj.optInt("individualMaxWorkers", 1).coerceAtLeast(1),
                enterpriseMaxWorkers = obj.optInt("enterpriseMaxWorkers", 3).coerceAtLeast(1),
                trialDurationDays = obj.optInt("trialDurationDays", 5).coerceAtLeast(1),
                trialOperationsLimit = obj.optInt("trialOperationsLimit", 20).coerceAtLeast(1)
            )
        }
    }
}

object GuestMigrationStatus {
    const val NONE = "NONE"
    const val PENDING_SYNC = "PENDING_SYNC"
    const val MIGRATED = "MIGRATED"
    const val FAILED_RETRYABLE = "FAILED_RETRYABLE"
}

data class GuestTrialState(
    /** True ONLY after the user taps "ابدأ التجربة المجانية" or "تسجيل الدخول / إنشاء حساب". */
    val hasConfirmedOnboarding: Boolean = false,
    /** Backward-compatible alias for onboarding completion. */
    val hasSelectedAccountType: Boolean = hasConfirmedOnboarding,
    val selectedAccountTier: String = AccountTier.INDIVIDUAL,
    val isGuestTrialActive: Boolean = false,
    val isTrialTierLocked: Boolean = false,
    val installIdHash: String = "",
    val startedAtMs: Long = 0L,
    val endsAtMs: Long = 0L,
    val operationsUsed: Int = 0,
    val serverVerifiedTrial: Boolean = false,
    val serverTrialRejectedReason: String? = null,
    val migrationStatus: String = GuestMigrationStatus.NONE,
    val lastMigrationError: String? = null,
    val migratedToUserId: String? = null
) {
    fun isExpired(nowMs: Long, policy: ConfigurableTrialPolicy): Boolean {
        if (!isGuestTrialActive) return false
        if (!serverTrialRejectedReason.isNullOrBlank()) return true
        val effectiveEnd = if (endsAtMs > 0L) endsAtMs else startedAtMs + policy.trialDurationDays * ONE_DAY_MS
        val timeExpired = startedAtMs > 0L && nowMs > effectiveEnd
        val opsExpired = policy.trialOperationsLimit > 0 && operationsUsed >= policy.trialOperationsLimit
        return timeExpired || opsExpired
    }

    fun remainingDays(nowMs: Long, policy: ConfigurableTrialPolicy): Long {
        if (!isGuestTrialActive || startedAtMs <= 0L) return policy.trialDurationDays.toLong()
        val effectiveEnd = if (endsAtMs > 0L) endsAtMs else startedAtMs + policy.trialDurationDays * ONE_DAY_MS
        val rem = effectiveEnd - nowMs
        return if (rem <= 0L) 0L else (rem + ONE_DAY_MS - 1L) / ONE_DAY_MS
    }

    fun remainingOperations(policy: ConfigurableTrialPolicy): Int {
        return (policy.trialOperationsLimit - operationsUsed).coerceAtLeast(0)
    }

    companion object {
        const val ONE_DAY_MS = 24L * 60L * 60L * 1000L
    }
}

object CompanySettingsStore {
    private const val KEY_COMPANY_SETTINGS_JSON = "company_settings_json"

    fun load(prefs: SharedPreferences): CompanySettings {
        val raw = prefs.getString(KEY_COMPANY_SETTINGS_JSON, null).orEmpty()
        if (raw.isBlank()) return CompanySettings()
        return try {
            CompanySettings.fromJson(JSONObject(raw))
        } catch (_: Exception) {
            CompanySettings()
        }
    }

    fun save(prefs: SharedPreferences, settings: CompanySettings) {
        val saved = settings.copy(
            updatedAt = if (settings.updatedAt > 0L) settings.updatedAt else System.currentTimeMillis()
        )
        prefs.edit().putString(KEY_COMPANY_SETTINGS_JSON, saved.toJson().toString()).apply()
    }

    /**
     * Last-Write-Wins merge when pulling company_settings from cloud.
     * Never overwrites newer local PENDING edits or local-only weekly work schedules.
     */
    fun mergeFromCloud(prefs: SharedPreferences, incoming: CompanySettings): Boolean {
        val current = load(prefs)
        val shouldApply = current.companyName.isBlank() && current.phone.isBlank() && current.address.isBlank() ||
            incoming.updatedAt > current.updatedAt ||
            (incoming.updatedAt == current.updatedAt && current.syncState != "PENDING")
        if (shouldApply) {
            // Weekly work schedules are strictly local; never let cloud company_settings wipe them.
            val preservedSchedulesJson = current.workSchedulesJson.takeIf { it.isNotBlank() && it != "[]" }
                ?: incoming.workSchedulesJson.ifBlank { "[]" }
            save(prefs, incoming.copy(workSchedulesJson = preservedSchedulesJson, syncState = "SYNCED"))
        }
        return shouldApply
    }
}

object GuestTrialManager {
    private const val KEY_ONBOARDING_CONFIRMED = "phase5_onboarding_confirmed"
    private const val KEY_SELECTED_ACCOUNT_TIER = "phase5_selected_account_tier"
    private const val KEY_GUEST_TRIAL_ACTIVE = "phase5_guest_trial_active"
    private const val KEY_TRIAL_TIER_LOCKED = "phase5_trial_tier_locked"
    private const val KEY_GUEST_INSTALL_HASH = "phase5_guest_install_hash"
    private const val KEY_GUEST_TRIAL_STARTED_AT = "phase5_guest_trial_started_at"
    private const val KEY_GUEST_TRIAL_ENDS_AT = "phase5_guest_trial_ends_at"
    private const val KEY_GUEST_TRIAL_OPS_USED = "phase5_guest_trial_ops_used"
    private const val KEY_COUNTED_GUEST_OP_KEYS = "phase5_counted_guest_op_keys"
    private const val KEY_SERVER_VERIFIED_TRIAL = "phase5_server_verified_trial"
    private const val KEY_SERVER_TRIAL_REJECTED_REASON = "phase5_server_trial_rejected_reason"
    private const val KEY_MIGRATION_STATUS = "phase5_migration_status"
    private const val KEY_LAST_MIGRATION_ERROR = "phase5_last_migration_error"
    private const val KEY_GUEST_MIGRATED_UID = "phase5_guest_migrated_uid"
    private const val KEY_TRIAL_POLICY_JSON = "phase5_trial_policy_json"
    private const val KEY_CONSUMED_INSTALL_HASHES = "phase5_consumed_install_hashes"

    private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")

    fun isValidSha256Hex(hash: String): Boolean = SHA256_HEX_REGEX.matches(hash.trim().lowercase())

    fun normalizeTier(accountTier: String): String {
        return if (accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            AccountTier.ENTERPRISE
        } else {
            AccountTier.INDIVIDUAL
        }
    }

    fun computeInstallIdHash(context: Context, prefs: SharedPreferences): String {
        val existing = prefs.getString(KEY_GUEST_INSTALL_HASH, null).orEmpty().trim().lowercase()
        if (isValidSha256Hex(existing)) return existing
        val rawSeed = try {
            val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
            if (androidId.isNotBlank()) "aid:$androidId" else "uuid:${UUID.randomUUID()}"
        } catch (_: Exception) {
            "uuid:${UUID.randomUUID()}"
        }
        val hash = sha256Hex(rawSeed)
        prefs.edit().putString(KEY_GUEST_INSTALL_HASH, hash).apply()
        return hash
    }

    fun loadPolicy(prefs: SharedPreferences): ConfigurableTrialPolicy {
        val raw = prefs.getString(KEY_TRIAL_POLICY_JSON, null).orEmpty()
        if (raw.isBlank()) return ConfigurableTrialPolicy()
        return try {
            ConfigurableTrialPolicy.fromJson(JSONObject(raw))
        } catch (_: Exception) {
            ConfigurableTrialPolicy()
        }
    }

    fun savePolicy(prefs: SharedPreferences, policy: ConfigurableTrialPolicy) {
        prefs.edit().putString(KEY_TRIAL_POLICY_JSON, policy.toJson().toString()).apply()
    }

    fun loadState(prefs: SharedPreferences): GuestTrialState {
        val confirmed = prefs.getBoolean(KEY_ONBOARDING_CONFIRMED, false)
        val startedAt = prefs.getLong(KEY_GUEST_TRIAL_STARTED_AT, 0L)
        val isActive = prefs.getBoolean(KEY_GUEST_TRIAL_ACTIVE, false)
        val isLocked = prefs.getBoolean(KEY_TRIAL_TIER_LOCKED, isActive || startedAt > 0L)
        return GuestTrialState(
            hasConfirmedOnboarding = confirmed,
            hasSelectedAccountType = confirmed,
            selectedAccountTier = prefs.getString(KEY_SELECTED_ACCOUNT_TIER, AccountTier.INDIVIDUAL)
                ?.takeIf { it == AccountTier.ENTERPRISE || it == AccountTier.INDIVIDUAL }
                ?: AccountTier.INDIVIDUAL,
            isGuestTrialActive = isActive,
            isTrialTierLocked = isLocked,
            installIdHash = prefs.getString(KEY_GUEST_INSTALL_HASH, "").orEmpty(),
            startedAtMs = startedAt,
            endsAtMs = prefs.getLong(KEY_GUEST_TRIAL_ENDS_AT, 0L),
            operationsUsed = prefs.getInt(KEY_GUEST_TRIAL_OPS_USED, 0).coerceAtLeast(0),
            serverVerifiedTrial = prefs.getBoolean(KEY_SERVER_VERIFIED_TRIAL, false),
            serverTrialRejectedReason = prefs.getString(KEY_SERVER_TRIAL_REJECTED_REASON, null)?.takeIf { it.isNotBlank() },
            migrationStatus = prefs.getString(KEY_MIGRATION_STATUS, GuestMigrationStatus.NONE)
                .orEmpty().ifBlank { GuestMigrationStatus.NONE },
            lastMigrationError = prefs.getString(KEY_LAST_MIGRATION_ERROR, null)?.takeIf { it.isNotBlank() },
            migratedToUserId = prefs.getString(KEY_GUEST_MIGRATED_UID, null)?.takeIf { it.isNotBlank() }
        )
    }

    /**
     * Updates the draft selected account type on the onboarding screen WITHOUT closing onboarding.
     * STRICTLY blocked once a guest trial has been started (prevents tier switching to bypass limits).
     */
    fun selectAccountType(prefs: SharedPreferences, accountTier: String): Boolean {
        val current = loadState(prefs)
        val normalized = normalizeTier(accountTier)
        if (current.isTrialTierLocked && normalized != current.selectedAccountTier) {
            return false
        }
        prefs.edit()
            .putString(KEY_SELECTED_ACCOUNT_TIER, normalized)
            .apply()
        return true
    }

    /**
     * Confirms onboarding specifically when user taps "تسجيل الدخول / إنشاء حساب".
     */
    fun confirmOnboardingForAuth(prefs: SharedPreferences, accountTier: String): GuestTrialState {
        val current = loadState(prefs)
        val normalized = if (current.isTrialTierLocked) current.selectedAccountTier else normalizeTier(accountTier)
        prefs.edit()
            .putString(KEY_SELECTED_ACCOUNT_TIER, normalized)
            .putBoolean(KEY_ONBOARDING_CONFIRMED, true)
            .apply()
        return loadState(prefs)
    }

    fun startGuestTrial(
        prefs: SharedPreferences,
        accountTier: String,
        installIdHash: String,
        nowMs: Long = System.currentTimeMillis()
    ): Result<GuestTrialState> {
        val normalized = normalizeTier(accountTier)
        val policy = loadPolicy(prefs)
        val existingState = loadState(prefs)
        val consumedHashes = prefs.getStringSet(KEY_CONSUMED_INSTALL_HASHES, emptySet()).orEmpty().toMutableSet()

        // If a trial has already started on this device, NEVER allow switching its tier or resetting clock/ops!
        if (existingState.isGuestTrialActive && existingState.startedAtMs > 0L) {
            if (existingState.isTrialTierLocked && normalized != existingState.selectedAccountTier) {
                return Result.failure(
                    IllegalStateException("لا يمكن تغيير نوع الحساب أثناء التجربة المجانية النشطة. يمكنك الترقية عند الاشتراك.")
                )
            }
            prefs.edit().putBoolean(KEY_ONBOARDING_CONFIRMED, true).apply()
            return Result.success(loadState(prefs))
        }

        // Prevent restarting a new free trial after previous trial finished on the same install ID
        if (installIdHash.isNotBlank() && consumedHashes.contains(installIdHash)) {
            return Result.failure(
                IllegalStateException("تم استخدام الفترة التجريبية على هذا الجهاز مسبقاً. يرجى تسجيل الدخول أو إنشاء حساب والاشتراك للمتابعة.")
            )
        }

        val endsAt = nowMs + policy.trialDurationDays * GuestTrialState.ONE_DAY_MS
        if (installIdHash.isNotBlank()) {
            consumedHashes.add(installIdHash)
        }
        prefs.edit()
            .putBoolean(KEY_ONBOARDING_CONFIRMED, true)
            .putString(KEY_SELECTED_ACCOUNT_TIER, normalized)
            .putBoolean(KEY_GUEST_TRIAL_ACTIVE, true)
            .putBoolean(KEY_TRIAL_TIER_LOCKED, true)
            .putString(KEY_GUEST_INSTALL_HASH, installIdHash)
            .putLong(KEY_GUEST_TRIAL_STARTED_AT, nowMs)
            .putLong(KEY_GUEST_TRIAL_ENDS_AT, endsAt)
            .putInt(KEY_GUEST_TRIAL_OPS_USED, 0)
            .remove(KEY_COUNTED_GUEST_OP_KEYS)
            .remove(KEY_SERVER_TRIAL_REJECTED_REASON)
            .putStringSet(KEY_CONSUMED_INSTALL_HASHES, consumedHashes)
            .apply()
        return Result.success(loadState(prefs))
    }

    /**
     * Applies authoritative server-side trial verification result (from trial_install_registry RPC).
     * Blocks reinstall bypasses even if SharedPreferences were wiped on the device.
     */
    fun applyServerTrialVerification(
        prefs: SharedPreferences,
        allowed: Boolean,
        lockedTier: String,
        startedAtMs: Long,
        endsAtMs: Long,
        operationsUsed: Int,
        operationsLimit: Int,
        maxWorkers: Int,
        rejectedReason: String? = null
    ): GuestTrialState {
        val normalizedTier = normalizeTier(lockedTier)
        val policy = loadPolicy(prefs)
        val updatedPolicy = if (normalizedTier == AccountTier.ENTERPRISE) {
            policy.copy(enterpriseMaxWorkers = maxWorkers.coerceAtLeast(1), trialOperationsLimit = operationsLimit.coerceAtLeast(1))
        } else {
            policy.copy(individualMaxWorkers = maxWorkers.coerceAtLeast(1), trialOperationsLimit = operationsLimit.coerceAtLeast(1))
        }
        savePolicy(prefs, updatedPolicy)

        val editor = prefs.edit()
            .putBoolean(KEY_SERVER_VERIFIED_TRIAL, true)
            .putString(KEY_SELECTED_ACCOUNT_TIER, normalizedTier)
            .putBoolean(KEY_TRIAL_TIER_LOCKED, true)
        if (startedAtMs > 0L) editor.putLong(KEY_GUEST_TRIAL_STARTED_AT, startedAtMs)
        if (endsAtMs > 0L) editor.putLong(KEY_GUEST_TRIAL_ENDS_AT, endsAtMs)
        editor.putInt(KEY_GUEST_TRIAL_OPS_USED, maxOf(prefs.getInt(KEY_GUEST_TRIAL_OPS_USED, 0), operationsUsed.coerceAtLeast(0)))
        if (allowed) {
            editor.remove(KEY_SERVER_TRIAL_REJECTED_REASON)
        } else {
            editor.putString(
                KEY_SERVER_TRIAL_REJECTED_REASON,
                rejectedReason?.takeIf { it.isNotBlank() }
                    ?: "تم استهلاك الفترة التجريبية لهذا الجهاز على الخادم. يرجى تسجيل الدخول أو الاشتراك للمتابعة."
            )
        }
        editor.apply()
        return loadState(prefs)
    }

    /**
     * Counts each distinct guest operation EXACTLY ONCE by unique key (e.g., "tx:<clientUuid>").
     * Re-saving, retrying, or syncing the same key never increments operationsUsed twice.
     */
    fun recordGuestOperationOnce(prefs: SharedPreferences, operationUniqueKey: String): GuestTrialState {
        val state = loadState(prefs)
        if (!state.isGuestTrialActive) return state
        val key = operationUniqueKey.trim()
        if (key.isBlank()) return state
        val counted = prefs.getStringSet(KEY_COUNTED_GUEST_OP_KEYS, emptySet()).orEmpty().toMutableSet()
        if (counted.contains(key)) {
            return state // Already counted!
        }
        counted.add(key)
        val updatedOps = state.operationsUsed + 1
        prefs.edit()
            .putStringSet(KEY_COUNTED_GUEST_OP_KEYS, counted)
            .putInt(KEY_GUEST_TRIAL_OPS_USED, updatedOps)
            .apply()
        return state.copy(operationsUsed = updatedOps)
    }

    fun recordGuestOperation(prefs: SharedPreferences): GuestTrialState {
        return recordGuestOperationOnce(prefs, "op:${UUID.randomUUID()}")
    }

    /**
     * Step 1 of safe migration: mark PENDING_SYNC while keeping guest trial active & data untouched.
     */
    fun beginGuestMigration(prefs: SharedPreferences, authenticatedUserId: String): Boolean {
        val uid = authenticatedUserId.trim()
        if (uid.isBlank()) return false
        val state = loadState(prefs)
        if (state.migrationStatus == GuestMigrationStatus.MIGRATED && state.migratedToUserId == uid) {
            return false
        }
        prefs.edit()
            .putString(KEY_MIGRATION_STATUS, GuestMigrationStatus.PENDING_SYNC)
            .putString(KEY_GUEST_MIGRATED_UID, uid)
            .remove(KEY_LAST_MIGRATION_ERROR)
            .apply()
        return true
    }

    /**
     * Step 2a (failure/offline): keep guest trial active so no data or progress is lost; allow retry.
     */
    fun markGuestMigrationFailed(prefs: SharedPreferences, errorMessage: String) {
        prefs.edit()
            .putString(KEY_MIGRATION_STATUS, GuestMigrationStatus.FAILED_RETRYABLE)
            .putString(KEY_LAST_MIGRATION_ERROR, errorMessage.trim().ifBlank { "تعذرت المزامنة مؤقتاً" })
            .apply()
    }

    /**
     * Step 2b (confirmed sync success ONLY): safely mark migration complete & disable guest mode.
     */
    fun markMigratedToUser(prefs: SharedPreferences, authenticatedUserId: String): Boolean {
        val uid = authenticatedUserId.trim()
        if (uid.isBlank()) return false
        val state = loadState(prefs)
        if (state.migrationStatus == GuestMigrationStatus.MIGRATED && state.migratedToUserId == uid) {
            return false
        }
        prefs.edit()
            .putBoolean(KEY_GUEST_TRIAL_ACTIVE, false)
            .putString(KEY_MIGRATION_STATUS, GuestMigrationStatus.MIGRATED)
            .putString(KEY_GUEST_MIGRATED_UID, uid)
            .remove(KEY_LAST_MIGRATION_ERROR)
            .apply()
        return true
    }

    fun canCreateWorkerInTrial(prefs: SharedPreferences, currentActiveWorkersCount: Int): Boolean {
        val state = loadState(prefs)
        val policy = loadPolicy(prefs)
        return currentActiveWorkersCount < policy.maxWorkersForTier(state.selectedAccountTier)
    }

    fun maxWorkersForCurrentSelection(prefs: SharedPreferences): Int {
        val state = loadState(prefs)
        val policy = loadPolicy(prefs)
        return policy.maxWorkersForTier(state.selectedAccountTier)
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
