package com.example.util

import android.content.Context
import android.content.SharedPreferences

/**
 * App-wide (device-local) user preferences for language, theme mode, and voice output.
 *
 * Stored in dedicated SharedPreferences completely isolated from:
 * - per-worker Room databases (switching/adding workers or tiers never changes them),
 * - Supabase cloud sync (never pushed or overwritten on pull),
 * - backup/restore payloads (restoring a backup never replaces the device's choices).
 *
 * First-install defaults ONLY:
 * - Language: "ar"
 * - Theme:    "SYSTEM"
 * - Voice:    false (strictly disabled until manually enabled by the user)
 */
data class AppGlobalPreferences(
    val appLanguage: String = AppPreferencesStore.DEFAULT_LANGUAGE,
    val themeMode: String = AppPreferencesStore.DEFAULT_THEME_MODE,
    val voiceEnabled: Boolean = AppPreferencesStore.DEFAULT_VOICE_ENABLED,
    val payRestDay: Boolean = AppPreferencesStore.DEFAULT_PAY_REST_DAY
)

object AppPreferencesStore {
    const val PREFS_NAME = "app_global_prefs"

    const val DEFAULT_LANGUAGE = "ar"
    const val DEFAULT_THEME_MODE = "SYSTEM"
    const val DEFAULT_VOICE_ENABLED = false
    const val DEFAULT_PAY_REST_DAY = true

    private const val KEY_INITIALIZED = "global_prefs_initialized_v1"
    private const val KEY_APP_LANGUAGE = "app_language"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_VOICE_ENABLED = "voice_enabled"
    private const val KEY_PAY_REST_DAY = "pay_rest_day"

    fun prefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun normalizeLanguage(raw: String?): String {
        val code = raw?.trim()?.lowercase().orEmpty()
        return when (code) {
            "ar", "en", "fr", "ur" -> code
            else -> DEFAULT_LANGUAGE
        }
    }

    fun normalizeThemeMode(raw: String?): String {
        val mode = raw?.trim()?.uppercase().orEmpty()
        return when (mode) {
            "SYSTEM", "LIGHT", "DARK" -> mode
            else -> DEFAULT_THEME_MODE
        }
    }

    /**
     * Loads the current global preferences.
     * Before initialization runs, returns safe new-install defaults without mutating prefs,
     * so legacy migration still has a chance to preserve existing users' choices.
     */
    fun load(prefs: SharedPreferences): AppGlobalPreferences {
        if (!prefs.getBoolean(KEY_INITIALIZED, false)) {
            return AppGlobalPreferences(
                appLanguage = DEFAULT_LANGUAGE,
                themeMode = DEFAULT_THEME_MODE,
                voiceEnabled = DEFAULT_VOICE_ENABLED,
                payRestDay = prefs.getBoolean(KEY_PAY_REST_DAY, DEFAULT_PAY_REST_DAY)
            )
        }
        return AppGlobalPreferences(
            appLanguage = normalizeLanguage(prefs.getString(KEY_APP_LANGUAGE, DEFAULT_LANGUAGE)),
            themeMode = normalizeThemeMode(prefs.getString(KEY_THEME_MODE, DEFAULT_THEME_MODE)),
            voiceEnabled = prefs.getBoolean(KEY_VOICE_ENABLED, DEFAULT_VOICE_ENABLED),
            payRestDay = prefs.getBoolean(KEY_PAY_REST_DAY, DEFAULT_PAY_REST_DAY)
        )
    }

    fun load(context: Context): AppGlobalPreferences = load(prefs(context))

    fun isInitialized(prefs: SharedPreferences): Boolean = prefs.getBoolean(KEY_INITIALIZED, false)

    fun isInitialized(context: Context): Boolean = isInitialized(prefs(context))

    /**
     * Strict fail-closed voice check used by all speech paths (UI, ViewModel, reminders).
     * Always returns false unless initialized AND explicitly enabled by the user (or migrated
     * as enabled from a legacy user's saved settings).
     */
    fun isVoiceEnabled(prefs: SharedPreferences): Boolean {
        if (!prefs.getBoolean(KEY_INITIALIZED, false)) return false
        return prefs.getBoolean(KEY_VOICE_ENABLED, false)
    }

    fun isVoiceEnabled(context: Context): Boolean = isVoiceEnabled(prefs(context))

    fun isPayRestDay(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_PAY_REST_DAY, DEFAULT_PAY_REST_DAY)

    fun isPayRestDay(context: Context): Boolean = isPayRestDay(prefs(context))

    /**
     * Persists the user's explicit choices and marks global preferences as initialized.
     */
    fun save(
        prefs: SharedPreferences,
        appLanguage: String,
        themeMode: String,
        voiceEnabled: Boolean,
        payRestDay: Boolean = prefs.getBoolean(KEY_PAY_REST_DAY, DEFAULT_PAY_REST_DAY)
    ): AppGlobalPreferences {
        val normalized = AppGlobalPreferences(
            appLanguage = normalizeLanguage(appLanguage),
            themeMode = normalizeThemeMode(themeMode),
            voiceEnabled = voiceEnabled,
            payRestDay = payRestDay
        )
        prefs.edit()
            .putString(KEY_APP_LANGUAGE, normalized.appLanguage)
            .putString(KEY_THEME_MODE, normalized.themeMode)
            .putBoolean(KEY_VOICE_ENABLED, normalized.voiceEnabled)
            .putBoolean(KEY_PAY_REST_DAY, normalized.payRestDay)
            .putBoolean(KEY_INITIALIZED, true)
            .commit()
        return normalized
    }

    fun save(
        context: Context,
        appLanguage: String,
        themeMode: String,
        voiceEnabled: Boolean,
        payRestDay: Boolean = prefs(context).getBoolean(KEY_PAY_REST_DAY, DEFAULT_PAY_REST_DAY)
    ): AppGlobalPreferences = save(prefs(context), appLanguage, themeMode, voiceEnabled, payRestDay)

    fun setPayRestDay(context: Context, payRestDay: Boolean): AppGlobalPreferences {
        val p = prefs(context)
        p.edit().putBoolean(KEY_PAY_REST_DAY, payRestDay).commit()
        return load(p)
    }

    /**
     * One-time migration for existing users upgrading from per-worker Room settings.
     * - If already initialized, does NOTHING and keeps current user choices untouched.
     * - If not yet initialized and legacy settings are supplied, copies them verbatim
     *   (preserving manual theme/language/voice choices).
     * - Returns the resulting preferences.
     */
    fun migrateOnceFromLegacy(
        prefs: SharedPreferences,
        legacyAppLanguage: String,
        legacyThemeMode: String,
        legacyVoiceEnabled: Boolean
    ): AppGlobalPreferences {
        if (prefs.getBoolean(KEY_INITIALIZED, false)) {
            return load(prefs)
        }
        return save(
            prefs = prefs,
            appLanguage = legacyAppLanguage,
            themeMode = legacyThemeMode,
            voiceEnabled = legacyVoiceEnabled
        )
    }

    fun migrateOnceFromLegacy(
        context: Context,
        legacyAppLanguage: String,
        legacyThemeMode: String,
        legacyVoiceEnabled: Boolean
    ): AppGlobalPreferences = migrateOnceFromLegacy(
        prefs = prefs(context),
        legacyAppLanguage = legacyAppLanguage,
        legacyThemeMode = legacyThemeMode,
        legacyVoiceEnabled = legacyVoiceEnabled
    )

    /**
     * Applies first-install defaults ONLY if global preferences have never been initialized
     * and no legacy settings existed to migrate.
     */
    fun initializeDefaultsIfNeeded(prefs: SharedPreferences): AppGlobalPreferences {
        if (prefs.getBoolean(KEY_INITIALIZED, false)) {
            return load(prefs)
        }
        return save(
            prefs = prefs,
            appLanguage = DEFAULT_LANGUAGE,
            themeMode = DEFAULT_THEME_MODE,
            voiceEnabled = DEFAULT_VOICE_ENABLED
        )
    }

    fun initializeDefaultsIfNeeded(context: Context): AppGlobalPreferences =
        initializeDefaultsIfNeeded(prefs(context))
}
