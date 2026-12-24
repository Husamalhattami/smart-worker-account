package com.example

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.backup.CloudBackupManager
import com.example.backup.CloudBackupOutcome
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AuthActionResult
import com.example.sync.DeviceMetadata
import com.example.sync.LicenseSecurityManager
import com.example.sync.LocalAccountEntity
import com.example.sync.LocalInstallEventEntity
import com.example.sync.RecoveredCloudData
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.ui.CloudAuthDialog
import com.example.util.PhoneCountryAndCarrierHelper
import com.example.util.YemenTelecomCarrier
import com.example.viewmodel.PhoneOtpStep
import com.example.viewmodel.PhoneOtpUiState
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneOtpAuthAndCarrierTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val createdViewModels = mutableListOf<SalaryViewModel>()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.databaseList()?.filter { it.startsWith("salary_") || it.startsWith("core_sync") }?.forEach {
            context.deleteDatabase(it)
        }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("app_security_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        LicenseSecurityManager.clearForTests(context)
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
            androidx.work.WorkManager.getInstance(context).cancelAllWork()
        } catch (_: Exception) {
        }
        com.example.data.SalaryRepository.setWriteAccessCheckerForTests(null)
        LicenseSecurityManager.clearForTests(context)
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun otpVerificationRejectsCodesThatAreNotExactlySixDigitsBeforeNetworkCall() = runBlocking {
        var verifyCalls = 0
        val transport = object : FakeSupabaseTransport() {
            override fun isConfigured(): Boolean = true
            override suspend fun verifyPhoneOtp(
                context: Context,
                phoneE164: String,
                otpCode: String
            ): TransportCallResult<SupabaseSession> {
                verifyCalls++
                return TransportCallResult.HttpError(400, "should-not-be-called", false)
            }
        }
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true })

        val result = SyncManager.verifyPhoneSignupOtp(context, "+967778383570", "12345")

        assertTrue("Five-digit OTP must be rejected", result is SyncManager.PhoneOtpVerifyResult.Error)
        assertEquals("Invalid OTP must not reach Supabase", 0, verifyCalls)
    }

    @Test
    fun countryRestrictionAndYemenCarriersDetectedCorrectly() {
        // 1. Only Yemen (+967) is enabled
        val yemen = PhoneCountryAndCarrierHelper.SUPPORTED_COUNTRIES.first { it.isoCode == "YE" }
        assertTrue(yemen.isEnabled)
        assertEquals("+967", yemen.dialCode)

        val disabledCountries = PhoneCountryAndCarrierHelper.SUPPORTED_COUNTRIES.filter { it.isoCode != "YE" }
        assertTrue(disabledCountries.isNotEmpty())
        disabledCountries.forEach { country ->
            assertFalse("${country.nameEn} must be disabled", country.isEnabled)
            val err = PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(country, "778383570")
            assertNotNull(err)
            assertTrue(
                "Expected exact Arabic disabled country message, got: $err",
                err!!.contains(PhoneCountryAndCarrierHelper.UNSUPPORTED_COUNTRY_MESSAGE)
            )
        }

        // 2. Carrier auto-detection by prefix + strict 9 digits
        assertEquals(YemenTelecomCarrier.YEMEN_MOBILE, PhoneCountryAndCarrierHelper.detectYemenCarrier("778383570"))
        assertEquals(YemenTelecomCarrier.YEMEN_MOBILE, PhoneCountryAndCarrierHelper.detectYemenCarrier("781234567"))
        assertEquals(YemenTelecomCarrier.SABAFON, PhoneCountryAndCarrierHelper.detectYemenCarrier("711234567"))
        assertEquals(YemenTelecomCarrier.YOU, PhoneCountryAndCarrierHelper.detectYemenCarrier("731234567"))
        assertEquals(YemenTelecomCarrier.Y_TELECOM, PhoneCountryAndCarrierHelper.detectYemenCarrier("701234567"))

        // Neutral icon design: fake brand logoResId drawables were removed while prefix detection remains accurate
        assertEquals(listOf("77", "78"), YemenTelecomCarrier.YEMEN_MOBILE.prefixes)
        assertEquals(listOf("71"), YemenTelecomCarrier.SABAFON.prefixes)
        assertEquals(listOf("73"), YemenTelecomCarrier.YOU.prefixes)
        assertEquals(listOf("70"), YemenTelecomCarrier.Y_TELECOM.prefixes)

        // 3. Sanitation & length validation
        assertEquals("778383570", PhoneCountryAndCarrierHelper.sanitizeYemeniLocalInput("+967 ٧٧٨-٣٨٣-٥٧٠"))
        assertEquals("778383570", PhoneCountryAndCarrierHelper.sanitizeYemeniLocalInput("0778383570"))
        assertNull(PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(yemen, "778383570"))
        assertNotNull(PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(yemen, "77838357")) // 8 digits
        assertNotNull(PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(yemen, "798383570")) // invalid carrier prefix
    }

    @Test
    fun phoneOtpSignupAndMultiDevicePasswordRestoreWorksEndToEnd() = runBlocking {
        val nowMs = 1_766_500_000_000L
        var sentOtpPhone: String? = null
        val otpExpectedCode = "482910"
        var storedPassword: String? = null
        val phoneUid = "phone-uid-967778383570"
        val cloudObjects = mutableMapOf<String, ByteArray>()
        var currentSavedSession: SupabaseSession? = null

        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = currentSavedSession

            override fun clearSession(context: Context) {
                currentSavedSession = null
            }

            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> {
                val active = currentSavedSession
                    ?: return TransportCallResult.HttpError(401, "No active session", false)
                return TransportCallResult.Success(active)
            }

            override suspend fun sendPhoneOtp(
                context: Context,
                phoneE164: String,
                createUser: Boolean
            ): TransportCallResult<Boolean> {
                sentOtpPhone = phoneE164
                return TransportCallResult.Success(true)
            }

            override suspend fun verifyPhoneOtp(
                context: Context,
                phoneE164: String,
                otpCode: String
            ): TransportCallResult<SupabaseSession> {
                if (otpCode != otpExpectedCode) {
                    return TransportCallResult.HttpError(400, "otp_expired", false)
                }
                val sess = SupabaseSession(
                    accessToken = "otp-tok-$phoneUid",
                    refreshToken = "otp-ref-$phoneUid",
                    userId = phoneUid,
                    expiresAtMs = nowMs + 3_600_000L,
                    isAnonymous = false,
                    phone = phoneE164
                )
                currentSavedSession = sess
                return TransportCallResult.Success(sess)
            }

            override suspend fun completePhoneOtpUserProfile(
                context: Context,
                session: SupabaseSession,
                phoneE164: String,
                password: String,
                displayName: String,
                referredByCode: String
            ): TransportCallResult<SupabaseSession> {
                storedPassword = password
                val finalSession = session.copy(
                    accessToken = "pwd-tok-$phoneUid",
                    phone = phoneE164
                )
                currentSavedSession = finalSession
                SupabaseClient.saveSession(context, finalSession)
                return TransportCallResult.Success(finalSession)
            }

            override suspend fun signInWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String
            ): TransportCallResult<SupabaseSession> {
                if (emailOrPhone.contains("778383570") && password == storedPassword) {
                    val session = SupabaseSession(
                        accessToken = "signin-tok-$phoneUid",
                        refreshToken = "signin-ref-$phoneUid",
                        userId = phoneUid,
                        expiresAtMs = nowMs + 3_600_000L,
                        isAnonymous = false,
                        phone = "+967778383570"
                    )
                    currentSavedSession = session
                    SupabaseClient.saveSession(context, session)
                    return TransportCallResult.Success(session)
                }
                return TransportCallResult.HttpError(400, "invalid login credentials", false)
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-$phoneUid",
                    localUserId = account.localUserId,
                    displayName = "حسام العريفي",
                    phone = "+967778383570",
                    accountStatus = "TRIAL",
                    canWrite = true,
                    trialStartedAt = nowMs,
                    trialEndsAt = nowMs + 15L * 86_400_000L,
                    accessUntil = nowMs + 15L * 86_400_000L,
                    serverNow = nowMs
                )
            )

            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-$phoneUid",
                    localUserId = account.localUserId,
                    displayName = "حسام العريفي",
                    phone = "+967778383570",
                    accountStatus = "TRIAL",
                    canWrite = true,
                    trialStartedAt = nowMs,
                    trialEndsAt = nowMs + 15L * 86_400_000L,
                    accessUntil = nowMs + 15L * 86_400_000L,
                    serverNow = nowMs
                )
            )

            override suspend fun uploadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String,
                bytes: ByteArray
            ): TransportCallResult<String> {
                cloudObjects[objectPath] = bytes
                return TransportCallResult.Success(objectPath)
            }

            override suspend fun listCloudBackupObjects(
                context: Context,
                session: SupabaseSession,
                folderPrefix: String
            ): TransportCallResult<List<String>> {
                val matching = cloudObjects.keys
                    .filter { it.startsWith("${session.userId}/") }
                    .sorted()
                return TransportCallResult.Success(matching)
            }

            override suspend fun downloadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String
            ): TransportCallResult<ByteArray> {
                val bytes = cloudObjects[objectPath]
                    ?: return TransportCallResult.HttpError(404, "Not found", false)
                return TransportCallResult.Success(bytes)
            }

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> = TransportCallResult.Success(
                RecoveredCloudData(found = true)
            )
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })

        // Step 1: Send OTP
        val sendRes = SyncManager.sendPhoneSignupOtp(context, "+967778383570")
        assertTrue(sendRes is SyncManager.PhoneOtpSendResult.Sent)
        assertEquals("+967778383570", sentOtpPhone)

        // Step 2: Reject wrong OTP, accept valid OTP
        val badVerify = SyncManager.verifyPhoneSignupOtp(context, "+967778383570", "000000")
        assertTrue(badVerify is SyncManager.PhoneOtpVerifyResult.Error)
        val okVerify = SyncManager.verifyPhoneSignupOtp(context, "+967778383570", otpExpectedCode)
        assertTrue(okVerify is SyncManager.PhoneOtpVerifyResult.Verified)
        val verifiedSession = (okVerify as SyncManager.PhoneOtpVerifyResult.Verified).session

        // Step 3: Complete password + profile signup
        val signupRes = SyncManager.completePhoneOtpSignup(
            context = context,
            verifiedSession = verifiedSession,
            phoneE164 = "+967778383570",
            displayName = "حسام العريفي",
            password = "MyStrongPassword#9",
            referredByCode = ""
        )
        assertTrue("Expected OTP signup success, got $signupRes", signupRes is AuthActionResult.Success)

        // Create local worker data & sync backup to cloud storage
        val appPrefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        appPrefs.edit()
            .putStringSet("registered_users", setOf("علي اليمني"))
            .putString("active_user", "علي اليمني")
            .commit()
        val wDb = AppDatabase.getDatabaseForUser(context, "علي اليمني")
        wDb.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(id = 1, employeeName = "علي اليمني", currency = "ريال يمني", monthlySalary = 150000.0)
        )
        wDb.transactionDao().insertTransaction(
            Transaction(type = "SPENDING", amount = 5000.0, voiceText = "غداء", timestamp = nowMs)
        )

        val pushRes = CloudBackupManager.performCloudBackup(context, force = true)
        assertTrue("Cloud backup upload should succeed, got $pushRes", pushRes is CloudBackupOutcome.Success)
        assertTrue(cloudObjects.keys.any { it.startsWith("$phoneUid/") })

        // Wipe local device completely -> simulate a fresh phone
        currentSavedSession = null
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.databaseList()?.filter { it.startsWith("salary_") || it.startsWith("core_sync") }?.forEach {
            context.deleteDatabase(it)
        }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        LicenseSecurityManager.clearForTests(context)

        // Sign in via Phone Number + Password
        val signInRes = SyncManager.signInCloudCredentials(context, "778383570", "MyStrongPassword#9")
        assertTrue("Sign in by Yemen phone + password must succeed, got $signInRes", signInRes is AuthActionResult.Success)
        val success = signInRes as AuthActionResult.Success
        assertEquals(1, success.recoveredWorkersCount)
        assertTrue(
            context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
                .getStringSet("registered_users", emptySet())!!
                .contains("علي اليمني")
        )
    }

    @Test
    fun googleSignInTechnicalFallbackSuppressesErrorFlashAndTracksGoogleMethodState() {
        val nowMs = 1_766_500_000_000L
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SalaryViewModel(app).also { createdViewModels.add(it) }

        vm.signInWithGoogleNative(app)
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (vm.cloudAuthError.value != null && !vm.cloudAuthBusy.value) break
            Thread.sleep(20)
        }

        assertNotNull("Must show clear error inside app when Google Sign-In fails", vm.cloudAuthError.value)
        assertTrue(
            "Error message must include a diagnostic GSI code, got: ${vm.cloudAuthError.value}",
            vm.cloudAuthError.value!!.contains("GSI-")
        )
        assertTrue("Must offer explicit browser fallback button to the user", vm.offerGoogleBrowserFallback.value)
        assertNull(vm.activeAuthMethod.value)

        // Complete via simulated OAuth deep link callback
        val payloadB64 = android.util.Base64.encodeToString(
            JSONObject()
                .put("sub", "google-uid-ux")
                .put("email", "ux@example.com")
                .toString()
                .toByteArray(),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
        val jwt = "eyJhbGciOiJIUzI1NiJ9.$payloadB64.sig"

        val transport = object : FakeSupabaseTransport() {
            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-ux",
                        localUserId = account.localUserId,
                        displayName = "UX Test",
                        email = "ux@example.com",
                        accountStatus = "TRIAL",
                        canWrite = true,
                        serverNow = nowMs
                    )
                )
            }
        }
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })

        vm.completeGoogleSignIn(
            Uri.parse("smartworker://auth/callback#access_token=$jwt&refresh_token=g-ref&expires_in=3600")
        )
        val doneDeadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < doneDeadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (vm.cloudAuthError.value == null && !vm.cloudAuthBusy.value && vm.activeAuthMethod.value == null) break
            Thread.sleep(20)
        }
        assertFalse(vm.cloudAuthBusy.value)
        assertNull(vm.activeAuthMethod.value)
        assertNull(vm.cloudAuthError.value)
    }

    @Test
    fun composeAuthDialogShowsEmailTopPhoneBottomAndCarriersAndOtpSteps() {
        val stateHolder = androidx.compose.runtime.mutableStateOf(PhoneOtpUiState())

        composeRule.setContent {
            CloudAuthDialog(
                account = null,
                isBusy = false,
                activeAuthMethod = null,
                errorMessage = null,
                phoneOtpState = stateHolder.value,
                initialSignInMode = false,
                onRegister = { _, _, _ -> },
                onSignIn = { _, _ -> },
                onSelectPhoneCountry = { country ->
                    stateHolder.value = stateHolder.value.copy(selectedCountry = country)
                },
                onUpdatePhoneDigits = { raw ->
                    stateHolder.value = stateHolder.value.copy(
                        localDigits = PhoneCountryAndCarrierHelper.sanitizeYemeniLocalInput(raw)
                    )
                },
                onSendPhoneOtp = {
                    val e164 = PhoneCountryAndCarrierHelper.toE164YemenPhone(stateHolder.value.localDigits)
                    stateHolder.value = stateHolder.value.copy(
                        step = PhoneOtpStep.VERIFY_OTP,
                        verifiedPhoneE164 = e164
                    )
                },
                onVerifyPhoneOtp = { _ ->
                    stateHolder.value = stateHolder.value.copy(
                        step = PhoneOtpStep.CREATE_PASSWORD
                    )
                },
                onDismiss = {}
            )
        }

        // Dual methods rendered: Email on top, Phone on bottom
        composeRule.onNodeWithTag("auth_method_email_card").assertIsDisplayed()
        composeRule.onNodeWithTag("auth_method_phone_card").performScrollTo().assertIsDisplayed()

        // Switch to Phone method card
        composeRule.onNodeWithTag("auth_method_phone_card").performClick()
        composeRule.waitForIdle()

        // Select Saudi Arabia (+966) -> must show exact disabled Arabic message
        composeRule.onNodeWithTag("auth_phone_country_selector").performScrollTo().performClick()
        composeRule.onNodeWithTag("auth_country_option_sa").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(PhoneCountryAndCarrierHelper.UNSUPPORTED_COUNTRY_MESSAGE, substring = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Re-select Yemen (+967)
        composeRule.onNodeWithTag("auth_phone_country_selector").performScrollTo().performClick()
        composeRule.onNodeWithTag("auth_country_option_ye").performClick()
        composeRule.waitForIdle()

        // Test carrier auto-detection for 77, 71, 73, 70
        composeRule.onNodeWithTag("auth_phone_local_input").performScrollTo().performTextInput("778383570")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auth_phone_carrier_badge").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("يمن موبايل", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("auth_phone_local_input").performTextClearance()
        composeRule.onNodeWithTag("auth_phone_local_input").performTextInput("711234567")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("سبأفون", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("auth_phone_local_input").performTextClearance()
        composeRule.onNodeWithTag("auth_phone_local_input").performTextInput("731234567")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("شركة YOU", substring = true).assertIsDisplayed()

        composeRule.onNodeWithTag("auth_phone_local_input").performTextClearance()
        composeRule.onNodeWithTag("auth_phone_local_input").performTextInput("701234567")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("شركة Y", substring = true).assertIsDisplayed()

        // Send OTP -> transitions to Step 2
        composeRule.onNodeWithTag("auth_send_otp_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auth_otp_code_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("auth_otp_code_input").performTextInput("482910")
        composeRule.onNodeWithTag("auth_verify_otp_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Verify OTP -> transitions to Step 3 (Create Password & Confirm Password)
        composeRule.onNodeWithTag("auth_phone_new_password_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("auth_phone_confirm_password_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("auth_complete_phone_signup_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun googleActiveMethodSpinsGoogleButtonNotEmailButton() {
        composeRule.setContent {
            CloudAuthDialog(
                account = null,
                isBusy = true,
                activeAuthMethod = "GOOGLE",
                errorMessage = null,
                onRegister = { _, _, _ -> },
                onSignIn = { _, _ -> },
                onDismiss = {}
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("جاري المصادقة عبر Google...", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("auth_method_email_card")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
