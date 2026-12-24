package com.example.util

import java.util.Locale

data class NormalizedAppSettings(
    val themeMode: String,
    val appLanguage: String,
    val reminderHour: Int,
    val reminderMinute: Int
)

/** Validates preferences before they reach Room, alarms, or cloud sync. */
object AppSettingsNormalizer {
    private val supportedThemes = setOf("SYSTEM", "LIGHT", "DARK")

    fun normalize(
        themeMode: String,
        appLanguage: String,
        reminderHour: Int,
        reminderMinute: Int
    ): NormalizedAppSettings {
        val safeTheme = themeMode.trim().uppercase(Locale.ROOT)
            .takeIf { it in supportedThemes } ?: "SYSTEM"
        val safeLanguage = AppLanguage.fromCode(appLanguage.trim()).code
        return NormalizedAppSettings(
            themeMode = safeTheme,
            appLanguage = safeLanguage,
            reminderHour = reminderHour.coerceIn(0, 23),
            reminderMinute = reminderMinute.coerceIn(0, 59)
        )
    }
}
