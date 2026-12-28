package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.util.AppPreferencesStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppGlobalPreferencesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(AppPreferencesStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun freshInstallDefaults_areArabicSystemVoiceOff_andFailClosedBeforeInit() {
        // Before initialization: fail-closed voice check & safe defaults without mutating prefs
        assertFalse(AppPreferencesStore.isInitialized(context))
        assertFalse(AppPreferencesStore.isVoiceEnabled(context))
        val preInit = AppPreferencesStore.load(context)
        assertEquals("ar", preInit.appLanguage)
        assertEquals("SYSTEM", preInit.themeMode)
        assertFalse(preInit.voiceEnabled)

        // Fresh SalarySettings entity also defaults voiceEnabled to false
        val newWorker = SalarySettings(employeeName = "عامل جديد")
        assertEquals("ar", newWorker.appLanguage)
        assertEquals("SYSTEM", newWorker.themeMode)
        assertFalse(newWorker.voiceEnabled)

        // Brand-new install initialization
        val initialized = AppPreferencesStore.initializeDefaultsIfNeeded(context)
        assertTrue(AppPreferencesStore.isInitialized(context))
        assertEquals("ar", initialized.appLanguage)
        assertEquals("SYSTEM", initialized.themeMode)
        assertFalse(initialized.voiceEnabled)
        assertFalse(AppPreferencesStore.isVoiceEnabled(context))
    }

    @Test
    fun legacyMigration_preservesExistingManualChoices_andNeverResetsOnSubsequentLaunches() {
        val migrated = AppPreferencesStore.migrateOnceFromLegacy(
            context = context,
            legacyAppLanguage = "en",
            legacyThemeMode = "DARK",
            legacyVoiceEnabled = true
        )
        assertEquals("en", migrated.appLanguage)
        assertEquals("DARK", migrated.themeMode)
        assertTrue(migrated.voiceEnabled)
        assertTrue(AppPreferencesStore.isVoiceEnabled(context))

        // Subsequent calls to initializeDefaultsIfNeeded or migrateOnceFromLegacy must NOT reset
        val afterDefaultCall = AppPreferencesStore.initializeDefaultsIfNeeded(context)
        assertEquals("en", afterDefaultCall.appLanguage)
        assertEquals("DARK", afterDefaultCall.themeMode)
        assertTrue(afterDefaultCall.voiceEnabled)

        val afterSecondMigration = AppPreferencesStore.migrateOnceFromLegacy(
            context = context,
            legacyAppLanguage = "ar",
            legacyThemeMode = "LIGHT",
            legacyVoiceEnabled = false
        )
        assertEquals("en", afterSecondMigration.appLanguage)
        assertEquals("DARK", afterSecondMigration.themeMode)
        assertTrue(afterSecondMigration.voiceEnabled)
    }

    @Test
    fun manualChanges_persistAcrossWorkerCreation_andVoiceToggleIsExplicit() {
        AppPreferencesStore.initializeDefaultsIfNeeded(context)
        assertFalse(AppPreferencesStore.isVoiceEnabled(context))

        // User manually picks LIGHT + French + keeps voice OFF
        AppPreferencesStore.save(
            context = context,
            appLanguage = "fr",
            themeMode = "LIGHT",
            voiceEnabled = false
        )

        // Simulate creating a brand-new worker with default SalarySettings()
        val freshPrefs = AppPreferencesStore.load(context)
        val createdWorkerSettings = SalarySettings(
            id = 1,
            employeeName = "موظف ثاني",
            themeMode = freshPrefs.themeMode,
            appLanguage = freshPrefs.appLanguage,
            voiceEnabled = freshPrefs.voiceEnabled
        )
        assertEquals("fr", createdWorkerSettings.appLanguage)
        assertEquals("LIGHT", createdWorkerSettings.themeMode)
        assertFalse(createdWorkerSettings.voiceEnabled)
        assertFalse(AppPreferencesStore.isVoiceEnabled(context))

        // User manually enables voice
        AppPreferencesStore.save(
            context = context,
            appLanguage = "fr",
            themeMode = "LIGHT",
            voiceEnabled = true
        )
        assertTrue(AppPreferencesStore.isVoiceEnabled(context))
    }

    @Test
    fun backupDecodeDefaultsVoiceOff_andMergeDoesNotOverwriteLocalPreferences() = runBlocking {
        // User has local preferences saved on this device
        AppPreferencesStore.save(
            context = context,
            appLanguage = "ar",
            themeMode = "LIGHT",
            voiceEnabled = false
        )

        // Incoming backup JSON with MISSING voiceEnabled must decode as false
        val legacyJsonWithoutVoice = """
            {
              "format": "${CompressedJsonBackupCodec.FORMAT_V2}",
              "version": 2,
              "createdAtMs": 1765000000000,
              "activeUser": "علي",
              "registeredUsers": ["علي"],
              "workers": [
                {
                  "workerName": "علي",
                  "employeeName": "علي",
                  "settings": {
                    "monthlySalary": 200000,
                    "currency": "ريال يمني",
                    "themeMode": "DARK",
                    "appLanguage": "en"
                  },
                  "transactions": [],
                  "salaryHistories": [],
                  "leaves": [],
                  "pieceTypes": [],
                  "currencies": []
                }
              ]
            }
        """.trimIndent()
        val decodedLegacy = CompressedJsonBackupCodec.decodeFromJson(legacyJsonWithoutVoice)
        assertFalse(decodedLegacy.workers.first().settings.voiceEnabled)

        // Incoming backup with EXPLICIT voiceEnabled=true, theme=DARK, lang=en MUST NOT overwrite existing local settings
        val db = AppDatabase.getDatabaseForUser(context, "pref_restore_test_worker")
        db.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(
                id = 1,
                employeeName = "علي",
                monthlySalary = 100000.0,
                themeMode = "LIGHT",
                appLanguage = "ar",
                voiceEnabled = false,
                updatedAt = 1000L
            )
        )
        val backupPayload = GzipJsonBackupPayload(
            createdAtMs = 2_000_000L,
            activeUser = "علي",
            registeredUsers = listOf("علي"),
            workers = listOf(
                GzipJsonWorkerPayload(
                    workerName = "علي",
                    employeeName = "علي",
                    settings = SalarySettings(
                        id = 1,
                        employeeName = "علي",
                        monthlySalary = 250000.0,
                        themeMode = "DARK",
                        appLanguage = "en",
                        voiceEnabled = true,
                        updatedAt = 2_000_000L
                    ),
                    transactions = emptyList(),
                    salaryHistories = emptyList(),
                    leaves = emptyList(),
                    pieceTypes = emptyList(),
                    currencies = emptyList()
                )
            )
        )
        val decoded = CompressedJsonBackupCodec.decodeFromJson(
            CompressedJsonBackupCodec.decompressGzipToJson(
                CompressedJsonBackupCodec.encodeToGzipBytes(backupPayload)
            )
        )
        CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
            roomDb = db,
            workerName = "علي",
            incomingSettings = decoded.workers.first().settings,
            incomingCurrencies = emptyList(),
            incomingTransactions = emptyList(),
            incomingHistories = emptyList(),
            incomingLeaves = emptyList(),
            incomingPieceTypes = emptyList()
        )

        val afterRestoreRoom = db.salaryDao().getSalarySettingsDirect()!!
        assertEquals(250000.0, afterRestoreRoom.monthlySalary, 0.01) // financial data restored
        assertEquals("LIGHT", afterRestoreRoom.themeMode)            // local pref preserved
        assertEquals("ar", afterRestoreRoom.appLanguage)             // local pref preserved
        assertFalse(afterRestoreRoom.voiceEnabled)                   // local pref preserved

        val afterRestoreGlobal = AppPreferencesStore.load(context)
        assertEquals("LIGHT", afterRestoreGlobal.themeMode)
        assertEquals("ar", afterRestoreGlobal.appLanguage)
        assertFalse(afterRestoreGlobal.voiceEnabled)
    }

    @Test
    fun cloudWorkerSyncCopyPattern_preservesAllLocalPreferences() {
        val existingLocal = SalarySettings(
            id = 1,
            employeeName = "يوسف",
            monthlySalary = 150000.0,
            themeMode = "LIGHT",
            appLanguage = "ur",
            voiceEnabled = false,
            dailyReminderEnabled = false,
            dailyReminderHour = 9,
            dailyReminderMinute = 30,
            updatedAt = 1000L
        )
        // Exact pattern used by SyncManager pull: existingSettings.copy(...)
        val mergedAfterCloudPull = existingLocal.copy(
            id = 1,
            employeeName = "يوسف",
            monthlySalary = 320000.0,
            currency = "ريال سعودي",
            updatedAt = 5000L,
            syncState = "SYNCED"
        )
        assertEquals(320000.0, mergedAfterCloudPull.monthlySalary, 0.01)
        assertEquals("LIGHT", mergedAfterCloudPull.themeMode)
        assertEquals("ur", mergedAfterCloudPull.appLanguage)
        assertFalse(mergedAfterCloudPull.voiceEnabled)
        assertFalse(mergedAfterCloudPull.dailyReminderEnabled)
        assertEquals(9, mergedAfterCloudPull.dailyReminderHour)
        assertEquals(30, mergedAfterCloudPull.dailyReminderMinute)
    }
}
