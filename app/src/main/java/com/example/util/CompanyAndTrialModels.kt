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
    val updatedAt: Long = System.currentTimeMillis()
) {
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
        .put("updatedAt", updatedAt)

    companion object {
        fun fromJson(obj: JSONObject?): CompanySettings {
            if (obj == null) return CompanySettings()
            return CompanySettings(
                companyName = obj.optString("companyName", "").trim(),
                workStartTime = obj.optString("workStartTime", "08:00").trim().ifBlank { "08:00" },
                workEndTime = obj.optString("workEndTime", "17:00").trim().ifBlank { "17:00" },
                workDaysPerWeek = obj.optInt("workDaysPerWeek", 6).coerceIn(1, 7),
                dailyShiftHours = obj.optInt("dailyShiftHours", 8).coerceIn(1, 24),
                address = obj.optString("address", "").trim(),
                phone = obj.optString("phone", "").trim(),
                email = obj.optString("email", "").trim(),
                notes = obj.optString("notes", "").trim(),
                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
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
    val trialDurationDays: Int = 7,
    val trialOperationsLimit: Int = 150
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
                trialDurationDays = obj.optInt("trialDurationDays", 7).coerceAtLeast(1),
                trialOperationsLimit = obj.optInt("trialOperationsLimit", 150).coerceAtLeast(1)
            )
        }
    }
}

data class GuestTrialState(
    val hasSelectedAccountType: Boolean = false,
    val selectedAccountTier: String = AccountTier.INDIVIDUAL,
    val isGuestTrialActive: Boolean = false,
    val installIdHash: String = "",
    val startedAtMs: Long = 0L,
    val endsAtMs: Long = 0L,
    val operationsUsed: Int = 0,
    val migratedToUserId: String? = null
) {
    fun isExpired(nowMs: Long, policy: ConfigurableTrialPolicy): Boolean {
        if (!isGuestTrialActive) return false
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
        prefs.edit().putString(KEY_COMPANY_SETTINGS_JSON, settings.copy(updatedAt = System.currentTimeMillis()).toJson().toString()).apply()
    }
}

object GuestTrialManager {
    private const val KEY_ACCOUNT_TYPE_SELECTED = "phase5_account_type_selected"
    private const val KEY_SELECTED_ACCOUNT_TIER = "phase5_selected_account_tier"
    private const val KEY_GUEST_TRIAL_ACTIVE = "phase5_guest_trial_active"
    private const val KEY_GUEST_INSTALL_HASH = "phase5_guest_install_hash"
    private const val KEY_GUEST_TRIAL_STARTED_AT = "phase5_guest_trial_started_at"
    private const val KEY_GUEST_TRIAL_ENDS_AT = "phase5_guest_trial_ends_at"
    private const val KEY_GUEST_TRIAL_OPS_USED = "phase5_guest_trial_ops_used"
    private const val KEY_GUEST_MIGRATED_UID = "phase5_guest_migrated_uid"
    private const val KEY_TRIAL_POLICY_JSON = "phase5_trial_policy_json"
    private const val KEY_CONSUMED_INSTALL_HASHES = "phase5_consumed_install_hashes"

    fun computeInstallIdHash(context: Context, prefs: SharedPreferences): String {
        val existing = prefs.getString(KEY_GUEST_INSTALL_HASH, null).orEmpty().trim()
        if (existing.isNotBlank()) return existing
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
        return GuestTrialState(
            hasSelectedAccountType = prefs.getBoolean(KEY_ACCOUNT_TYPE_SELECTED, false),
            selectedAccountTier = prefs.getString(KEY_SELECTED_ACCOUNT_TIER, AccountTier.INDIVIDUAL)
                ?.takeIf { it == AccountTier.ENTERPRISE || it == AccountTier.INDIVIDUAL }
                ?: AccountTier.INDIVIDUAL,
            isGuestTrialActive = prefs.getBoolean(KEY_GUEST_TRIAL_ACTIVE, false),
            installIdHash = prefs.getString(KEY_GUEST_INSTALL_HASH, "").orEmpty(),
            startedAtMs = prefs.getLong(KEY_GUEST_TRIAL_STARTED_AT, 0L),
            endsAtMs = prefs.getLong(KEY_GUEST_TRIAL_ENDS_AT, 0L),
            operationsUsed = prefs.getInt(KEY_GUEST_TRIAL_OPS_USED, 0).coerceAtLeast(0),
            migratedToUserId = prefs.getString(KEY_GUEST_MIGRATED_UID, null)?.takeIf { it.isNotBlank() }
        )
    }

    fun selectAccountType(prefs: SharedPreferences, accountTier: String) {
        val normalized = if (accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            AccountTier.ENTERPRISE
        } else {
            AccountTier.INDIVIDUAL
        }
        prefs.edit()
            .putBoolean(KEY_ACCOUNT_TYPE_SELECTED, true)
            .putString(KEY_SELECTED_ACCOUNT_TIER, normalized)
            .apply()
    }

    fun startGuestTrial(
        prefs: SharedPreferences,
        accountTier: String,
        installIdHash: String,
        nowMs: Long = System.currentTimeMillis()
    ): Result<GuestTrialState> {
        val normalized = if (accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
            AccountTier.ENTERPRISE
        } else {
            AccountTier.INDIVIDUAL
        }
        val policy = loadPolicy(prefs)
        val existingState = loadState(prefs)
        val consumedHashes = prefs.getStringSet(KEY_CONSUMED_INSTALL_HASHES, emptySet()).orEmpty().toMutableSet()

        // If already active on this install, resume existing trial (never reset clock/ops!).
        if (existingState.isGuestTrialActive && existingState.startedAtMs > 0L) {
            selectAccountType(prefs, normalized)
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
            .putBoolean(KEY_ACCOUNT_TYPE_SELECTED, true)
            .putString(KEY_SELECTED_ACCOUNT_TIER, normalized)
            .putBoolean(KEY_GUEST_TRIAL_ACTIVE, true)
            .putString(KEY_GUEST_INSTALL_HASH, installIdHash)
            .putLong(KEY_GUEST_TRIAL_STARTED_AT, nowMs)
            .putLong(KEY_GUEST_TRIAL_ENDS_AT, endsAt)
            .putInt(KEY_GUEST_TRIAL_OPS_USED, 0)
            .putStringSet(KEY_CONSUMED_INSTALL_HASHES, consumedHashes)
            .apply()
        return Result.success(loadState(prefs))
    }

    fun recordGuestOperation(prefs: SharedPreferences): GuestTrialState {
        val state = loadState(prefs)
        if (!state.isGuestTrialActive) return state
        val updatedOps = state.operationsUsed + 1
        prefs.edit().putInt(KEY_GUEST_TRIAL_OPS_USED, updatedOps).apply()
        return state.copy(operationsUsed = updatedOps)
    }

    fun markMigratedToUser(prefs: SharedPreferences, authenticatedUserId: String): Boolean {
        val uid = authenticatedUserId.trim()
        if (uid.isBlank()) return false
        val state = loadState(prefs)
        if (state.migratedToUserId == uid) return false // Already migrated (idempotent)
        prefs.edit()
            .putBoolean(KEY_GUEST_TRIAL_ACTIVE, false)
            .putString(KEY_GUEST_MIGRATED_UID, uid)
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
