package com.example

import com.example.util.AppSettingsNormalizer
import org.junit.Assert.assertEquals
import org.junit.Test

class AppSettingsNormalizerTest {
    @Test
    fun normalizesUnknownThemeAndLanguageToSafeDefaults() {
        val result = AppSettingsNormalizer.normalize(" neon ", "xx", 7, 15)
        assertEquals("SYSTEM", result.themeMode)
        assertEquals("ar", result.appLanguage)
    }

    @Test
    fun normalizesThemeLanguageAndReminderBounds() {
        val result = AppSettingsNormalizer.normalize(" dark ", " EN ", 27, -3)
        assertEquals("DARK", result.themeMode)
        assertEquals("en", result.appLanguage)
        assertEquals(23, result.reminderHour)
        assertEquals(0, result.reminderMinute)
    }

    @Test
    fun acceptsSupportedLanguagesAndThemes() {
        val light = AppSettingsNormalizer.normalize("LIGHT", "fr", 0, 0)
        val urdu = AppSettingsNormalizer.normalize("SYSTEM", "ur", 0, 0)
        assertEquals("LIGHT", light.themeMode)
        assertEquals("fr", light.appLanguage)
        assertEquals("ur", urdu.appLanguage)
    }
}
