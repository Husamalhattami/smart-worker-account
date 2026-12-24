package com.example

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.MutableContextWrapper
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.backup.CloudBackupManager
import com.example.backup.CloudBackupStatus
import com.example.backup.RestoreOutcome
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.AuthActionResult
import com.example.sync.CloudRecoveryOutcome
import com.example.sync.DeviceMetadata
import com.example.sync.LocalAccountEntity
import com.example.sync.LocalInstallEventEntity
import com.example.sync.RecoveredCloudData
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.ui.AccountSyncDialog
import com.example.ui.BackupDialog
import com.example.ui.CloudAuthDialog
import com.example.ui.WelcomeSection
import com.example.util.GoogleSignInHelper
import com.example.util.SalaryCalculationEngine
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FiveBugsRegressionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val createdViewModels = mutableListOf<SalaryViewModel>()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.deleteDatabase("core_sync_database")
        context.databaseList()?.filter { it.startsWith("salary_") || it.startsWith("core_sync") }?.forEach {
            context.deleteDatabase(it)
        }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("app_security_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        com.example.sync.LicenseSecurityManager.clearForTests(context)
        com.example.data.SalaryRepository.setWriteAccessCheckerForTests(null)
        CloudBackupManager.resetStatusForTests(context)
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        createdViewModels.forEach { it.clearForTests() }
        createdViewModels.clear()
        try {
            WorkManager.getInstance(context).cancelAllWork()
        } catch (_: Exception) {
        }
        com.example.data.SalaryRepository.setWriteAccessCheckerForTests(null)
        com.example.sync.LicenseSecurityManager.clearForTests(context)
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    // Bug 1: Credential Manager context unwrapping & GSI status 16 technical cancellation detection
    @Test
    fun googleSignInHelperUnwrapsActivityDirectlyAndClassifiesStatus16AsTechnical() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val wrapped = ContextWrapper(ContextWrapper(activity))
        val resolved = GoogleSignInHelper.resolveCredentialContext(wrapped)
        assertSame("CredentialManager must receive raw Activity, not a wrapper", activity, resolved)
        assertFalse(resolved is MutableContextWrapper)

        assertTrue(
            GoogleSignInHelper.isLikelyTechnicalCancellation(
                "androidx.credentials.TYPE_USER_CANCELED",
                "[16] Account reauth failed."
            )
        )
        assertTrue(
            GoogleSignInHelper.isLikelyTechnicalCancellation(
                "androidx.credentials.TYPE_USER_CANCELED",
                "Developer error statusCode=16"
            )
        )
        assertFalse(
            GoogleSignInHelper.isLikelyTechnicalCancellation(
                "androidx.credentials.TYPE_USER_CANCELED",
                "User dismissed the selector"
            )
        )
    }

    // Bug 2: App Preferences save and settlement repairs must NOT inflate openingBalance or netBalance
    @Test
    fun savingAppPreferencesAndRepairingSettlementDoesNotInflateTotals() {
        val nowMs = 1_765_000_000_000L
        val workerName = "عامل_الاعدادات"
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putStringSet("registered_users", linkedSetOf(workerName))
            .putString("active_user", workerName)
            .commit()

        runBlocking(Dispatchers.IO) {
            val db = AppDatabase.getDatabaseForUser(context, workerName)
            db.salaryDao().insertOrUpdateSalarySettings(
                SalarySettings(
                    id = 1,
                    employeeName = workerName,
                    workMode = "PIECE",
                    monthlySalary = 0.0,
                    openingBalance = 5000.0,
                    startWorkDate = nowMs - (10L * 86_400_000L)
                )
            )
            // A prior settlement occurred, carried forward 5000 into settings.openingBalance, WITHOUT an OPENING_BALANCE row
            db.transactionDao().insertTransaction(
                Transaction(
                    type = "SETTLEMENT",
                    amount = 5000.0,
                    timestamp = nowMs - (5L * 86_400_000L)
                )
            )
            val settingsVal = db.salaryDao().getSalarySettingsDirect()!!
            val txList = db.transactionDao().getAllTransactionsDirect()
            val repair = SalaryCalculationEngine.computeSettlementRepairs(settingsVal, txList, emptyList(), emptyList())
            // Without an OPENING_BALANCE tx, initialOpening starts at 0.0 -> must NOT double to 10000
            assertEquals(0.0, repair.updatedOpeningBalance ?: 0.0, 0.01)

            db.salaryDao().insertOrUpdateSalarySettings(settingsVal.copy(openingBalance = 5000.0))
        }

        // Now verify SalaryViewModel.updateAppPreferences keeps financial balances untouched across repeated saves
        SyncManager.setTestHooks(testTransport = FakeSupabaseTransport(), isOnline = { false }, wallClock = { nowMs })
        val vm = SalaryViewModel(context.applicationContext as Application).also { createdViewModels.add(it) }
        val initDeadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < initDeadline &&
            (vm.settings.value?.employeeName != workerName || (vm.settings.value?.openingBalance ?: -1.0) != 0.0)
        ) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        val initialNet = vm.metrics.value.netBalance
        val initialOpening = vm.settings.value?.openingBalance ?: -1.0

        repeat(3) { idx ->
            vm.updateAppPreferences(
                voiceEnabled = idx % 2 == 0,
                dailyReminderEnabled = true,
                dailyReminderHour = 8 + idx,
                dailyReminderMinute = 15,
                themeMode = if (idx % 2 == 0) "DARK" else "LIGHT",
                appLanguage = "ar"
            )
            Thread.sleep(60)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }

        assertEquals(initialOpening, vm.settings.value?.openingBalance ?: -1.0, 0.01)
        assertEquals(initialNet, vm.metrics.value.netBalance, 0.01)
    }

    // Bug 3: Switching authenticated cloud accounts isolates local workers and drops untouched default placeholder
    @Test
    fun switchingCloudAccountIsolatesWorkersAndUnifiesRestoreResults() = runBlocking(Dispatchers.IO) {
        val nowMs = 1_765_500_000_000L
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putStringSet("registered_users", linkedSetOf("حساب_افتراضي"))
            .putString("active_user", "حساب_افتراضي")
            .commit()

        var activeEmail = "alpha@example.com"
        val transport = object : FakeSupabaseTransport() {
            private fun sessionForEmail(): SupabaseSession = if (activeEmail == "alpha@example.com") {
                SupabaseSession("tok-a", "ref-a", "uid-alpha", nowMs + 3_600_000L, false, "alpha@example.com")
            } else {
                SupabaseSession("tok-b", "ref-b", "uid-beta", nowMs + 3_600_000L, false, "beta@example.com")
            }

            override fun getSavedSession(context: Context): SupabaseSession? = sessionForEmail()
            override suspend fun ensureSession(context: Context) = TransportCallResult.Success(sessionForEmail())

            override suspend fun signInWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String
            ): TransportCallResult<SupabaseSession> {
                activeEmail = emailOrPhone.trim().lowercase()
                return TransportCallResult.Success(sessionForEmail())
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    found = true,
                    profileId = "prof-${session.userId}",
                    localUserId = "loc-${session.userId}",
                    email = session.email,
                    accountStatus = AccountStatus.ACTIVE,
                    accountTier = AccountTier.ENTERPRISE,
                    maxWorkers = 5,
                    canWrite = true,
                    serverNow = nowMs
                )
            )

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> {
                val workerName = if (session.userId == "uid-alpha") "عامل_ألف" else "عامل_باء"
                val wJson = JSONObject()
                    .put("local_worker_key", workerName)
                    .put("employee_name", workerName)
                    .put("work_mode", "MONTHLY")
                    .put("monthly_salary", if (session.userId == "uid-alpha") 1200.0 else 2500.0)
                    .put("currency", "ريال سعودي")
                    .put("updated_at_ms", nowMs)
                return TransportCallResult.Success(RecoveredCloudData(found = true, workers = listOf(wJson)))
            }
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })

        // 1. Sign into Account A -> replaces untouched حساب_افتراضي with عامل_ألف
        val resA = SyncManager.signInCloudCredentials(context, "alpha@example.com", "secret123")
        assertTrue(resA is AuthActionResult.Success)
        assertEquals("عامل_ألف", prefs.getString("active_user", null))
        assertFalse(prefs.getStringSet("registered_users", emptySet()).orEmpty().contains("حساب_افتراضي"))

        // 2. Switch to Account B -> isolates workspace, removes عامل_ألف, restores عامل_باء
        val resB = SyncManager.signInCloudCredentials(context, "beta@example.com", "secret123")
        assertTrue(resB is AuthActionResult.Success)
        val usersAfterB = prefs.getStringSet("registered_users", emptySet()).orEmpty()
        assertTrue(usersAfterB.contains("عامل_باء"))
        assertFalse("Old account worker must not leak after switching account", usersAfterB.contains("عامل_ألف"))
        assertEquals("عامل_باء", prefs.getString("active_user", null))

        // 3. Both recoverCloudDataNow and CloudBackupManager.restoreLatestCloudBackup restore identical workers
        val recOutcome = SyncManager.recoverCloudDataNow(context)
        assertTrue(recOutcome is CloudRecoveryOutcome.Success)
        val bkpOutcome = CloudBackupManager.restoreLatestCloudBackup(context)
        assertTrue(bkpOutcome is RestoreOutcome.Success)
        assertEquals(
            (recOutcome as CloudRecoveryOutcome.Success).summary.recoveredWorkers,
            (bkpOutcome as RestoreOutcome.Success).restoredWorkers
        )
    }

    // Bug 4: Phone signup/validation handles Arabic/Persian numerals & rejects invalid phones cleanly
    @Test
    fun phoneNumberNormalizationHandlesArabicNumeralsAndRejectsInvalidInputs() {
        val (norm1, phone1) = SupabaseClient.normalizeAuthEmail("\u200F٧٧٠٣١٥١٧٣")
        assertEquals("Arabic local phone digits should normalize to the Yemeni synthetic email", "user_967770315173@phone.smartworker.app", norm1)
        assertEquals("Arabic local phone digits should normalize to +967 E.164", "+967770315173", phone1)
        assertTrue("Valid local Yemeni number should be recognized", SupabaseClient.isValidAuthContact("٧٧٠٣١٥١٧٣"))

        val (norm2, phone2) = SupabaseClient.normalizeAuthEmail("+٩٦٧ ٧٧٠ ٣١٥ ١٧٣")
        assertEquals("Arabic international phone should normalize consistently", "user_967770315173@phone.smartworker.app", norm2)
        assertEquals("Arabic international phone should remain E.164", "+967770315173", phone2)
        assertTrue("Valid Yemeni E.164 number should be accepted", SupabaseClient.isValidAuthContact("+٩٦٧٧٧٠٣١٥١٧٣"))

        assertFalse("Short phone number must be rejected", SupabaseClient.isValidAuthContact("١٢٣"))
        assertFalse("Alphabetic contact must be rejected", SupabaseClient.isValidAuthContact("abc"))

        runBlocking(Dispatchers.IO) {
            val fakeSignUpErr = SupabaseClient.signUpWithCredentialsWithReferral(
                context = context,
                emailOrPhone = "١٢٣",
                password = "password123",
                displayName = "حسام",
                phone = "١٢٣"
            )
            if (fakeSignUpErr is TransportCallResult.HttpError) {
                assertTrue("Signup transport must reject invalid phone format", fakeSignUpErr.message.contains("INVALID_PHONE_FORMAT"))
            }
        }
        val mapped = SyncManager.friendlyAuthError("INVALID_PHONE_FORMAT")
        assertTrue("Invalid phone error must map to a stable user-facing code", mapped.contains("AUTH-PHONE-INVALID"))

        // Compose UI validation in CloudAuthDialog for short Arabic numeral phone
        var registerCalled = false
        composeRule.setContent {
            CloudAuthDialog(
                account = null,
                isBusy = false,
                errorMessage = null,
                onRegister = { _, _, _ -> registerCalled = true },
                onSignIn = { _, _ -> },
                onDismiss = {}
            )
        }
        composeRule.onNodeWithTag("auth_mode_signup").performClick()
        composeRule.onNodeWithTag("auth_name_input").performScrollTo().performTextInput("حسام")
        composeRule.onNodeWithTag("auth_contact_input").performScrollTo().performTextInput("١٢٣")
        composeRule.onNodeWithTag("auth_password_input").performScrollTo().performTextInput("123456")
        composeRule.onNodeWithTag("auth_submit_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse("Short phone number must fail validation before hitting backend", registerCalled)

        composeRule.onNodeWithTag("auth_contact_input").performScrollTo().performTextReplacement("770315173")
        composeRule.onNodeWithTag("auth_submit_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse("Phone numbers must use the dedicated Yemeni OTP flow, not email registration", registerCalled)

        composeRule.onNodeWithTag("auth_contact_input").performScrollTo().performTextReplacement("worker@example.com")
        composeRule.onNodeWithTag("auth_submit_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue("A valid email should submit through the email registration form", registerCalled)
    }

    // Bug 5: Deduplicated UI buttons across AccountSyncDialog, BackupDialog, and WelcomeSection
    @Test
    fun deduplicatedUiButtonsDoNotRenderDuplicateActions() {
        val uiStage = androidx.compose.runtime.mutableStateOf("SYNC")
        composeRule.setContent {
            when (uiStage.value) {
                "SYNC" -> AccountSyncDialog(
                    account = LocalAccountEntity(
                        localUserId = "u1",
                        deviceId = "d1",
                        accountStatus = AccountStatus.ACTIVE,
                        trialStartedAt = 1L,
                        trialEndsAt = 2L,
                        accessUntil = Long.MAX_VALUE,
                        isAuthenticatedUser = true,
                        appVersion = "1.0",
                        createdAt = 1L
                    ),
                    pendingCount = 0,
                    isSyncing = false,
                    cloudBackupStatus = CloudBackupStatus(status = "SUCCESS", lastBackupAtMs = 1000L),
                    onSyncNow = {},
                    onSaveProfile = { _, _ -> },
                    onOpenAuth = {},
                    onOpenPlans = {},
                    onDismiss = {}
                )
                "BACKUP" -> BackupDialog(
                    isBusy = false,
                    savedBackups = emptyList(),
                    lastBackupInfo = null,
                    cloudBackupStatus = CloudBackupStatus(status = "SUCCESS", lastBackupAtMs = 1000L),
                    canCreateBackup = true,
                    onSaveToPhone = {},
                    onExportSafBackup = {},
                    onShareBackup = {},
                    onRestoreFromFile = {},
                    onBrowseExternalFile = {},
                    onDismiss = {}
                )
                else -> WelcomeSection(settings = SalarySettings(employeeName = "عامل"))
            }
        }

        // AccountSyncDialog: single restore_cloud_backup_storage_button, NO recover_cloud_accounts_button
        composeRule.onNodeWithTag("restore_cloud_backup_storage_button").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("recover_cloud_accounts_button").fetchSemanticsNodes().size)

        // BackupDialog: summary card shown, NO duplicate cloud backup/restore buttons inside BackupDialog
        composeRule.runOnUiThread { uiStage.value = "BACKUP" }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("backup_dialog_cloud_status_card").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("نسخ سحابي الآن", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("استعادة من السحابة", substring = true).fetchSemanticsNodes().size)

        // WelcomeSection: leaves button kept, NO duplicate print button
        composeRule.runOnUiThread { uiStage.value = "WELCOME" }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("manage_leaves_button").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("طباعة الكشف", substring = true).fetchSemanticsNodes().size)
    }
}
