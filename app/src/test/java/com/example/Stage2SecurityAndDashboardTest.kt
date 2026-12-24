package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.util.SecurePrefsHelper
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Stage2SecurityAndDashboardTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.deleteDatabase("core_sync_database")
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("app_security_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    private fun locateRepoFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("..", relativePath),
            File("../..", relativePath)
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    @Test
    fun pinIsHashedWithSaltNeverStoredInPlaintextAndLegacyPinMigrates() = runBlocking(Dispatchers.IO) {
        val h1 = SecurePrefsHelper.hashPin("4829")
        val h2 = SecurePrefsHelper.hashPin("4829")
        assertNotEquals("Salted PIN hashes must use distinct random salts", h1, h2)
        assertFalse("Hash must never contain plaintext PIN", h1.contains("4829"))
        assertTrue(SecurePrefsHelper.verifyPin("4829", h1))
        assertFalse(SecurePrefsHelper.verifyPin("0000", h1))

        // Seed legacy plaintext SharedPreferences + worker DB PIN before ViewModel construction
        val secPrefs = context.getSharedPreferences("app_security_prefs", Context.MODE_PRIVATE)
        secPrefs.edit()
            .putBoolean("security_enabled", true)
            .putString("security_pin", "7391")
            .putBoolean("biometric_enabled", false)
            .commit()

        val workerName = "عامل_أمان_الرمز"
        val workerDb = AppDatabase.getDatabaseForUser(context, workerName)
        workerDb.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(id = 1, employeeName = workerName, securityEnabled = true, securityPin = "7391")
        )
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit()
            .putStringSet("registered_users", setOf(workerName))
            .putString("active_user", workerName)
            .commit()

        val vm = SalaryViewModel(context as Application)
        // Wait briefly for init coroutine to scrub worker SQLite securityPin
        delay(250)

        assertTrue(vm.appSecurityState.value.isEnabled)
        assertTrue(vm.appSecurityState.value.hasPinSet)
        assertTrue(vm.verifyAppPin("7391"))
        assertFalse(vm.verifyAppPin("1234"))

        // Plaintext PIN key must be scrubbed from prefs, worker SQLite, and JSON backup exports
        assertFalse("Legacy plaintext security_pin key must be removed", secPrefs.contains("security_pin"))
        val storedHash = secPrefs.getString("security_pin_hash", "").orEmpty()
        assertTrue(storedHash.startsWith("pbkdf2$") || storedHash.startsWith("sha256$"))
        assertFalse(storedHash.contains("7391"))

        val cleanedWorker = workerDb.salaryDao().getSalarySettingsDirect()!!
        assertEquals("Worker SQLite row must scrub plaintext PIN", "", cleanedWorker.securityPin)

        val exportedJson = vm.exportBackupJson()
        assertFalse("JSON backup must never export plaintext PIN", exportedJson.contains("7391"))

        // Updating PIN preserves protection without storing plaintext
        vm.updateAppSecurity(enabled = true, pin = "5512", biometricEnabled = false)
        assertTrue(vm.verifyAppPin("5512"))
        assertFalse(vm.verifyAppPin("7391"))
        assertFalse(secPrefs.contains("security_pin"))
    }

    @Test
    fun supabaseSessionTokensAreEncryptedAtRestAndLegacyPlaintextMigrates() {
        val rawAccess = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiJ1c2VyLTEyMyIsImVtYWlsIjoidGVzdEBleGFtcGxlLmNvbSJ9.sig"
        val rawRefresh = "rt_secret_refresh_token_9911"
        val session = SupabaseSession(
            accessToken = rawAccess,
            refreshToken = rawRefresh,
            userId = "user-123",
            expiresAtMs = System.currentTimeMillis() + 3_600_000L,
            isAnonymous = false,
            email = "test@example.com"
        )

        SupabaseClient.saveSession(context, session)
        val authPrefs = context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE)
        val persistedAccess = authPrefs.getString("access_token", "").orEmpty()
        val persistedRefresh = authPrefs.getString("refresh_token", "").orEmpty()

        assertTrue(SecurePrefsHelper.isEncryptedSecret(persistedAccess))
        assertTrue(SecurePrefsHelper.isEncryptedSecret(persistedRefresh))
        assertNotEquals("Access token must not be stored in plaintext", rawAccess, persistedAccess)
        assertNotEquals("Refresh token must not be stored in plaintext", rawRefresh, persistedRefresh)
        assertFalse(persistedRefresh.contains(rawRefresh))

        val loaded = SupabaseClient.getSavedSession(context)
        assertNotNull(loaded)
        assertEquals(rawAccess, loaded!!.accessToken)
        assertEquals(rawRefresh, loaded.refreshToken)

        // Legacy plaintext migration on read
        authPrefs.edit()
            .putString("access_token", rawAccess)
            .putString("refresh_token", rawRefresh)
            .commit()
        val migrated = SupabaseClient.getSavedSession(context)
        assertNotNull(migrated)
        assertEquals(rawAccess, migrated!!.accessToken)
        assertTrue(
            "Reading legacy plaintext tokens must transparently re-encrypt them",
            SecurePrefsHelper.isEncryptedSecret(authPrefs.getString("access_token", null))
        )
    }

    @Test
    fun backupRulesAndProguardHardenSensitiveStorageAndReleaseBuild() {
        val backupRules = locateRepoFile("app/src/main/res/xml/backup_rules.xml").readText()
        val dataExtraction = locateRepoFile("app/src/main/res/xml/data_extraction_rules.xml").readText()
        val proguard = locateRepoFile("app/proguard-rules.pro").readText()

        listOf(
            "supabase_auth_prefs.xml",
            "app_security_prefs.xml",
            "sync_identity_prefs.xml",
            "sync_time_guard_prefs.xml",
            "core_sync_database"
        ).forEach { sensitive ->
            assertTrue("backup_rules.xml must exclude $sensitive", backupRules.contains(sensitive))
            assertTrue("data_extraction_rules.xml must exclude $sensitive", dataExtraction.contains(sensitive))
        }

        assertTrue(proguard.contains("RoomDatabase"))
        assertTrue(proguard.contains("com.example.sync.**"))
        assertTrue(proguard.contains("androidx.credentials.**"))
    }

    @Test
    fun adminDashboardHtmlEscapesAllDynamicFieldsUsesDelegatedClicksAndGuardsDates() {
        val html = locateRepoFile("admin-dashboard/index.html").readText()

        assertTrue("escHtml helper must exist before renderStats", html.indexOf("function escHtml") < html.indexOf("function renderStats"))
        assertFalse("Inline onclick JSON.stringify in renderUsers must be removed", html.contains("openUserModal(\${JSON.stringify"))
        assertFalse("Inline onclick JSON.stringify in renderPlans must be removed", html.contains("openPlanModal(\${JSON.stringify"))
        assertFalse("Inline onclick JSON.stringify in renderPayments must be removed", html.contains("openReviewModal(\${JSON.stringify"))

        assertTrue(html.contains("safeBadgeClass"))
        assertTrue(html.contains("data-action=\"open-user\""))
        assertTrue(html.contains("data-action=\"open-plan\""))
        assertTrue(html.contains("data-action=\"open-review\""))
        assertTrue(html.contains("escHtml(p.plan_name || p.billing_period)"))
        assertTrue(html.contains("escHtml(a.reason || \"—\")"))
        assertTrue(html.contains("const accessRaw = document.getElementById(\"editAccessUntil\").value.trim()"))
        assertTrue(html.contains("Number.isNaN(parsedDate.getTime())"))

        // Preserve existing required dashboard tokens
        assertTrue(html.contains("حسابات العمال داخل المستخدمين"))
        assertTrue(html.contains("renderWorkerAccounts"))
        assertTrue(html.contains("revenue_by_currency"))
        assertTrue(html.contains("c.default_trial_days ?? 5"))
        assertTrue(html.contains("c.default_operations_limit ?? 20"))
        assertTrue(html.contains("c.start_trigger || \"FIRST_USAGE\""))
        assertTrue(html.contains("c.default_grace_days ?? 5"))
        assertFalse(html.contains("default_trial_days ?? 30"))
        assertFalse(html.contains("default_operations_limit ?? 150"))
        assertTrue(html.contains("Number.isSafeInteger(parsedGrace)"))
        assertTrue(html.contains("parsedGrace > 365"))
    }

    @Test
    fun adminTrialSnapshotFallbackMatchesCurrentServerPolicy() {
        val snapshot = SupabaseClient.parseAdminSnapshot(
            JSONObject().put("trial_config", JSONObject())
        )
        assertEquals(5, snapshot.trialConfig.defaultTrialDays)
        assertEquals(20, snapshot.trialConfig.defaultOperationsLimit)
        assertEquals("FIRST_USAGE", snapshot.trialConfig.startTrigger)
        assertEquals(5, snapshot.trialConfig.defaultGraceDays)
    }
}
