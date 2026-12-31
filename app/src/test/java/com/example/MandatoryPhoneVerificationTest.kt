package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.sync.AuthActionResult
import com.example.sync.DeviceMetadata
import com.example.sync.LocalAccountEntity
import com.example.sync.LocalInstallEventEntity
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.ui.MandatoryPhoneLinkScreen
import com.example.viewmodel.PhoneLinkStep
import com.example.viewmodel.PhoneLinkUiState
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class MandatoryPhoneVerificationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private val nowMs = 1_767_000_000_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TestKeystoreSupport.install()
        try {
            WorkManagerTestInitHelper.initializeTestWorkManager(
                context,
                Configuration.Builder().build()
            )
        } catch (_: IllegalStateException) {
        }
        clearState()
    }

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
        SyncManager.clearPendingPhoneLinkState()
        clearState()
        TestKeystoreSupport.uninstall()
    }

    private fun clearState() {
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.deleteDatabase("core_sync_database")
        context.deleteDatabase("salary_database")
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "worker_prefs").deleteRecursively()
    }

    // 1. التسجيل برقم الهاتف + التحقق بـ OTP -> الحساب موثق مباشرةً من الخادم
    @Test
    fun scenario1_phoneSignupWithOtpVerifiesAccountOnServer() = runBlocking {
        val phoneE164 = "+967771234567"
        val phoneUid = "uid-phone-1"
        val phoneSession = SupabaseSession("tok-phone", "ref-phone", phoneUid, nowMs + 3600_000L, false, phone = phoneE164)

        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = SupabaseClient.getSavedSession(context)
            override fun clearSession(context: Context) = SupabaseClient.clearSession(context)
            override suspend fun completePhoneOtpUserProfile(
                context: Context,
                session: SupabaseSession,
                phoneE164: String,
                password: String,
                displayName: String,
                referredByCode: String
            ): TransportCallResult<SupabaseSession> = TransportCallResult.Success(phoneSession)

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-phone-1",
                    localUserId = account.localUserId,
                    displayName = "أحمد",
                    phone = phoneE164,
                    phoneVerified = true,
                    phoneVerifiedAt = nowMs,
                    requiresPhoneVerification = false,
                    accountStatus = "TRIAL",
                    canWrite = true,
                    serverNow = nowMs,
                    ownerAuthUserId = phoneUid,
                    linkedAuthUserIds = listOf(phoneUid)
                )
            )
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val res = SyncManager.completePhoneOtpSignup(context, phoneSession, phoneE164, "أحمد", "Pass1234")
        assertTrue("Expected success: $res", res is AuthActionResult.Success)
        val acc = (res as AuthActionResult.Success).account
        assertTrue(acc.isAuthenticatedUser)
        assertTrue(acc.phoneVerified)
        assertEquals(phoneE164, acc.phone)
    }

    // 2. التسجيل بالبريد الإلكتروني -> غير موثق -> ربط الهاتف الإلزامي + OTP -> موثق على نفس الحساب
    @Test
    fun scenario2_emailSignupRequiresMandatoryPhoneLinkAndOtp() = runBlocking {
        val emailUid = "uid-email-2"
        val profileId = "prof-unified-2"
        val localUid = "11111111-1111-1111-1111-111111111111"
        val emailSession = SupabaseSession("tok-e2", "ref-e2", emailUid, nowMs + 3600_000L, false, email = "user2@example.com")
        var serverVerifiedPhone = ""
        var serverPhoneVerified = false

        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = SupabaseClient.getSavedSession(context)
            override fun clearSession(context: Context) = SupabaseClient.clearSession(context)
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
                SupabaseClient.getSavedSession(context)?.let { TransportCallResult.Success(it) }
                    ?: TransportCallResult.HttpError(401, "no session", false)

            override suspend fun signUpWithCredentialsWithReferral(
                context: Context,
                emailOrPhone: String,
                password: String,
                displayName: String,
                phone: String,
                referredByCode: String
            ): TransportCallResult<SupabaseSession> {
                SupabaseClient.saveSession(context, emailSession)
                return TransportCallResult.Success(emailSession)
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = profileId,
                    localUserId = localUid,
                    displayName = "سالم",
                    email = "user2@example.com",
                    phone = serverVerifiedPhone,
                    phoneVerified = serverPhoneVerified,
                    requiresPhoneVerification = !serverPhoneVerified,
                    accountStatus = "TRIAL",
                    canWrite = true,
                    serverNow = nowMs,
                    ownerAuthUserId = emailUid,
                    linkedAuthUserIds = listOf(emailUid)
                )
            )

            override suspend fun sendLinkPhoneOtp(
                context: Context,
                session: SupabaseSession,
                phoneE164: String
            ): TransportCallResult<Boolean> = TransportCallResult.Success(true)

            override suspend fun verifyPhoneChangeOtp(
                context: Context,
                phoneE164: String,
                otpCode: String
            ): TransportCallResult<SupabaseSession> {
                val updated = emailSession.copy(phone = phoneE164)
                SupabaseClient.saveSession(context, updated)
                return TransportCallResult.Success(updated)
            }

            override suspend fun linkCurrentAuthPhoneIdentity(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<ServerAccountStatus> {
                serverVerifiedPhone = session.phone
                serverPhoneVerified = true
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = profileId,
                        localUserId = localUid,
                        displayName = "سالم",
                        email = "user2@example.com",
                        phone = serverVerifiedPhone,
                        phoneVerified = true,
                        phoneVerifiedAt = nowMs,
                        requiresPhoneVerification = false,
                        accountStatus = "TRIAL",
                        canWrite = true,
                        serverNow = nowMs,
                        ownerAuthUserId = emailUid,
                        linkedAuthUserIds = listOf(emailUid)
                    )
                )
            }
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val signUp = SyncManager.registerCloudCredentials(context, "سالم", "user2@example.com", "Strong123")
        assertTrue(signUp is AuthActionResult.Success)
        val unverifiedAcc = (signUp as AuthActionResult.Success).account
        assertTrue(unverifiedAcc.isAuthenticatedUser)
        assertFalse("New email account MUST require phone verification", unverifiedAcc.phoneVerified)

        // غير مقبول رقم خارج اليمن
        val badCountry = SyncManager.startAuthenticatedPhoneLinkOtp(context, "+966501234567")
        assertTrue(badCountry is SyncManager.PhoneOtpSendResult.Error)
        assertTrue((badCountry as SyncManager.PhoneOtpSendResult.Error).message.contains("+967"))

        // رقم يمني صحيح
        val sendOk = SyncManager.startAuthenticatedPhoneLinkOtp(context, "+967731234567")
        assertTrue(sendOk is SyncManager.PhoneOtpSendResult.Sent)
        val linkOk = SyncManager.verifyAndCompletePhoneLinkOtp(context, "+967731234567", "123456")
        assertTrue(linkOk is AuthActionResult.Success)
        val verifiedAcc = (linkOk as AuthActionResult.Success).account
        assertTrue(verifiedAcc.phoneVerified)
        assertEquals("+967731234567", verifiedAcc.phone)
        assertEquals("Account must stay unified on same localUserId", localUid, verifiedAcc.localUserId)
    }

    // 3. تسجيل الدخول عبر Google -> غير موثق -> ربط الهاتف الإلزامي + OTP -> موثق على نفس الحساب
    @Test
    fun scenario3_googleSignInRequiresMandatoryPhoneLinkAndOtp() = runBlocking {
        val googleUid = "uid-google-3"
        val localUid = "22222222-2222-2222-2222-222222222222"
        val googleSession = SupabaseSession("tok-g3", "ref-g3", googleUid, nowMs + 3600_000L, false, email = "g3@gmail.com")

        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = SupabaseClient.getSavedSession(context)
            override fun clearSession(context: Context) = SupabaseClient.clearSession(context)
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
                SupabaseClient.getSavedSession(context)?.let { TransportCallResult.Success(it) }
                    ?: TransportCallResult.HttpError(401, "no session", false)

            override suspend fun signInWithGoogleIdToken(
                context: Context,
                idToken: String,
                rawNonce: String
            ): TransportCallResult<com.example.sync.ResolvedOAuthSession> {
                SupabaseClient.saveSession(context, googleSession)
                return TransportCallResult.Success(com.example.sync.ResolvedOAuthSession(googleSession, "خالد"))
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-g3",
                    localUserId = localUid,
                    displayName = "خالد",
                    email = "g3@gmail.com",
                    phone = "",
                    phoneVerified = false,
                    requiresPhoneVerification = true,
                    accountStatus = "TRIAL",
                    canWrite = true,
                    serverNow = nowMs,
                    ownerAuthUserId = googleUid,
                    linkedAuthUserIds = listOf(googleUid)
                )
            )

            override suspend fun sendLinkPhoneOtp(
                context: Context,
                session: SupabaseSession,
                phoneE164: String
            ): TransportCallResult<Boolean> = TransportCallResult.Success(true)

            override suspend fun verifyPhoneChangeOtp(
                context: Context,
                phoneE164: String,
                otpCode: String
            ): TransportCallResult<SupabaseSession> = TransportCallResult.Success(googleSession.copy(phone = phoneE164))

            override suspend fun linkCurrentAuthPhoneIdentity(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-g3",
                    localUserId = localUid,
                    displayName = "خالد",
                    email = "g3@gmail.com",
                    phone = session.phone,
                    phoneVerified = true,
                    phoneVerifiedAt = nowMs,
                    requiresPhoneVerification = false,
                    accountStatus = "TRIAL",
                    canWrite = true,
                    serverNow = nowMs,
                    ownerAuthUserId = googleUid,
                    linkedAuthUserIds = listOf(googleUid)
                )
            )
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val gRes = SyncManager.completeGoogleIdTokenSignIn(context, "fake-id-token", "nonce")
        assertTrue(gRes is AuthActionResult.Success)
        assertFalse((gRes as AuthActionResult.Success).account.phoneVerified)

        val sendOk = SyncManager.startAuthenticatedPhoneLinkOtp(context, "+967781234567")
        assertTrue(sendOk is SyncManager.PhoneOtpSendResult.Sent)
        val linkOk = SyncManager.verifyAndCompletePhoneLinkOtp(context, "+967781234567", "654321")
        assertTrue(linkOk is AuthActionResult.Success)
        assertTrue((linkOk as AuthActionResult.Success).account.phoneVerified)
        assertEquals("+967781234567", (linkOk as AuthActionResult.Success).account.phone)
    }

    // 4. محاولة تجاوز شاشة ربط الهاتف الإلزامية (زر الرجوع محجوب ولا يوجد زر تخطي)
    @Test
    fun scenario4_mandatoryPhoneLinkScreenBlocksBackAndHasNoSkip() {
        val unverified = LocalAccountEntity(
            localUserId = "loc-4",
            supabaseUserId = "uid-4",
            deviceId = "dev-4",
            displayName = "ياسر",
            email = "yaser@example.com",
            phone = "",
            phoneVerified = false,
            isAuthenticatedUser = true,
            trialStartedAt = nowMs,
            accessUntil = nowMs + 86_400_000L,
            appVersion = "1.3.3",
            createdAt = nowMs
        )

        composeRule.setContent {
            com.example.ui.theme.MyApplicationTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    MandatoryPhoneLinkScreen(
                        account = unverified,
                        phoneLinkState = PhoneLinkUiState(step = PhoneLinkStep.ENTER_PHONE, localDigits = ""),
                        isBusy = false,
                        errorMessage = null,
                        onStartPhoneLink = {},
                        onUpdatePhoneDigits = {},
                        onSendPhoneLinkOtp = {},
                        onConfirmPhoneLinkOtp = {},
                        onEditPhoneNumber = {},
                        onSignOut = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("mandatory_phone_link_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("mandatory_phone_send_otp_button").assertIsDisplayed()
        composeRule.onNodeWithTag("mandatory_phone_sign_out_button").assertIsDisplayed()
        // تأكيد عدم وجود زر تخطي أو إغلاق
        assertEquals(0, composeRule.onAllNodesWithTag("skip_phone_verification_button").fetchSemanticsNodes().size)

        // محاولة الضغط على زر الرجوع
        composeRule.runOnIdle {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mandatory_phone_back_blocked_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("mandatory_phone_link_screen").assertIsDisplayed()
    }

    // 5. إدخال رمز OTP خاطئ أو منتهي الصلاحية -> يبقى الحساب غير موثق مع رسالة خطأ عربية واضحة
    @Test
    fun scenario5_invalidOrExpiredOtpKeepsAccountUnverified() = runBlocking {
        val uid = "uid-5"
        val session = SupabaseSession("tok-5", "ref-5", uid, nowMs + 3600_000L, false, email = "u5@example.com")
        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = SupabaseClient.getSavedSession(context)
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> = TransportCallResult.Success(session)
            override suspend fun sendLinkPhoneOtp(context: Context, session: SupabaseSession, phoneE164: String) = TransportCallResult.Success(true)
            override suspend fun verifyPhoneChangeOtp(context: Context, phoneE164: String, otpCode: String) =
                TransportCallResult.HttpError(403, """{"error_code":"otp_expired","msg":"Token has expired or is invalid"}""", false)
        }

        SupabaseClient.saveSession(context, session)
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val acc0 = SyncManager.ensureInitializedOffline(context)
        SyncDatabase.getInstance(context).syncDao().upsertAccount(
            acc0.copy(supabaseUserId = uid, isAuthenticatedUser = true, phone = "", phoneVerified = false)
        )

        val sendOk = SyncManager.startAuthenticatedPhoneLinkOtp(context, "+967770001122")
        assertTrue(sendOk is SyncManager.PhoneOtpSendResult.Sent)
        val verifyFail = SyncManager.verifyAndCompletePhoneLinkOtp(context, "+967770001122", "000000")
        assertTrue(verifyFail is AuthActionResult.Error)
        assertTrue((verifyFail as AuthActionResult.Error).message.contains("رمز التحقق غير صحيح"))
        assertFalse(SyncDatabase.getInstance(context).syncDao().getAccountDirect()!!.phoneVerified)
    }

    // 6. محاولة ربط رقم هاتف موثق مسبقاً في حساب آخر -> يُرفض بـ PHONE_ALREADY_USED
    @Test
    fun scenario6_duplicateVerifiedPhoneIsRejected() = runBlocking {
        val uid = "uid-6"
        val session = SupabaseSession("tok-6", "ref-6", uid, nowMs + 3600_000L, false, email = "u6@example.com")
        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = SupabaseClient.getSavedSession(context)
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> = TransportCallResult.Success(session)
            override suspend fun sendLinkPhoneOtp(context: Context, session: SupabaseSession, phoneE164: String) =
                TransportCallResult.HttpError(422, """{"error_code":"phone_exists","msg":"Phone already registered"}""", false)
            override suspend fun createPhoneLinkChallenge(context: Context, session: SupabaseSession, phoneE164: String) =
                TransportCallResult.HttpError(409, "PHONE_ALREADY_USED: رقم الهاتف مستخدم وموثق في حساب آخر", false)
        }

        SupabaseClient.saveSession(context, session)
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val acc0 = SyncManager.ensureInitializedOffline(context)
        SyncDatabase.getInstance(context).syncDao().upsertAccount(
            acc0.copy(supabaseUserId = uid, isAuthenticatedUser = true, phone = "", phoneVerified = false)
        )

        val dupRes = SyncManager.startAuthenticatedPhoneLinkOtp(context, "+967770315173")
        assertTrue(dupRes is SyncManager.PhoneOtpSendResult.Error)
        val msg = (dupRes as SyncManager.PhoneOtpSendResult.Error).message
        assertTrue("Expected duplicate-phone message but got: $msg", msg.contains("مستخدم وموثق في حساب آخر"))
        assertTrue(msg.contains("AUTH-PHONE-ALREADY-USED"))
        assertFalse(SyncDatabase.getInstance(context).syncDao().getAccountDirect()!!.phoneVerified)
    }

    // 7. خروج المستخدم أثناء التحقق ثم العودة -> يحتفظ بنفس الحساب ويعود لخطوة ربط الهاتف دون حساب مكرر
    @Test
    fun scenario7_exitAndResumeKeepsSingleAccountAndUnverifiedState() = runBlocking {
        val uid = "uid-7"
        val localUid = "77777777-7777-7777-7777-777777777777"
        val session = SupabaseSession("tok-7", "ref-7", uid, nowMs + 3600_000L, false, email = "u7@example.com")
        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = SupabaseClient.getSavedSession(context)
            override fun clearSession(context: Context) = SupabaseClient.clearSession(context)
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> = TransportCallResult.Success(session)
            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-7",
                    localUserId = localUid,
                    displayName = "ماجد",
                    email = "u7@example.com",
                    phone = "",
                    phoneVerified = false,
                    requiresPhoneVerification = true,
                    accountStatus = "TRIAL",
                    canWrite = true,
                    serverNow = nowMs,
                    ownerAuthUserId = uid,
                    linkedAuthUserIds = listOf(uid)
                )
            )
        }

        SupabaseClient.saveSession(context, session)
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val acc0 = SyncManager.ensureInitializedOffline(context)
        SyncDatabase.getInstance(context).syncDao().upsertAccount(
            acc0.copy(localUserId = localUid, supabaseUserId = uid, email = "u7@example.com", isAuthenticatedUser = true, phone = "", phoneVerified = false)
        )

        // تسجيل الخروج قبل التوثيق ثم تسجيل الدخول مجدداً عبر استرجاع الحالة من الخادم
        SyncManager.signOutCloudAccount(context)
        assertFalse(SyncDatabase.getInstance(context).syncDao().getAccountDirect()!!.isAuthenticatedUser)

        SupabaseClient.saveSession(context, session)
        val refreshed = SyncManager.refreshStatusFromServer(context)
        assertNotNull(refreshed)
        assertEquals("Must resume exact same localUserId without duplicate", localUid, refreshed!!.localUserId)
        assertFalse("Account must remain unverified until OTP completes", refreshed.phoneVerified)

        // التأكد أن parseAccountStatus لا يستنتج phoneVerified=true لمجرد وجود حقل phone غير فارغ
        val parsedUnverified = SupabaseClient.parseAccountStatus(
            JSONObject()
                .put("found", true)
                .put("phone", "+967771234567")
                .put("phone_verified", false)
        )
        assertFalse(parsedUnverified.phoneVerified)
        assertTrue(parsedUnverified.requiresPhoneVerification)
    }

    // 8. تغيير رقم الهاتف -> يبقى الرقم القديم معتمداً حتى ينجح OTP وتأكيد الخادم للرقم الجديد
    @Test
    fun scenario8_changePhoneKeepsOldVerifiedNumberUntilNewOtpConfirmed() = runBlocking {
        val uid = "uid-8"
        val oldPhone = "+967771111111"
        val newPhone = "+967702222222"
        val session = SupabaseSession("tok-8", "ref-8", uid, nowMs + 3600_000L, false, email = "u8@example.com", phone = oldPhone)
        var failServerLink = true

        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = SupabaseClient.getSavedSession(context)
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> = TransportCallResult.Success(session)
            override suspend fun sendLinkPhoneOtp(context: Context, session: SupabaseSession, phoneE164: String) = TransportCallResult.Success(true)
            override suspend fun verifyPhoneChangeOtp(context: Context, phoneE164: String, otpCode: String) =
                TransportCallResult.Success(session.copy(phone = phoneE164))
            override suspend fun linkCurrentAuthPhoneIdentity(context: Context, session: SupabaseSession): TransportCallResult<ServerAccountStatus> {
                if (failServerLink) {
                    return TransportCallResult.HttpError(500, "Server confirmation failed", true)
                }
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-8",
                        localUserId = "88888888-8888-8888-8888-888888888888",
                        email = "u8@example.com",
                        phone = session.phone,
                        phoneVerified = true,
                        phoneVerifiedAt = nowMs + 5000L,
                        requiresPhoneVerification = false,
                        serverNow = nowMs + 5000L,
                        ownerAuthUserId = uid
                    )
                )
            }
        }

        SupabaseClient.saveSession(context, session)
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        val acc0 = SyncManager.ensureInitializedOffline(context)
        SyncDatabase.getInstance(context).syncDao().upsertAccount(
            acc0.copy(supabaseUserId = uid, isAuthenticatedUser = true, phone = oldPhone, phoneVerified = true, phoneVerifiedAt = nowMs)
        )

        // محاولة التغيير لنفس الرقم الموثق حالياً -> تُرفض
        val sameRes = SyncManager.startAuthenticatedPhoneLinkOtp(context, oldPhone)
        assertTrue(sameRes is SyncManager.PhoneOtpSendResult.Error)

        // فشل تأكيد الخادم -> يبقى الرقم القديم الموثق كما هو!
        assertTrue(SyncManager.startAuthenticatedPhoneLinkOtp(context, newPhone) is SyncManager.PhoneOtpSendResult.Sent)
        val failRes = SyncManager.verifyAndCompletePhoneLinkOtp(context, newPhone, "112233")
        assertTrue(failRes is AuthActionResult.Error)
        val afterFail = SyncDatabase.getInstance(context).syncDao().getAccountDirect()!!
        assertEquals(oldPhone, afterFail.phone)
        assertTrue(afterFail.phoneVerified)

        // نجاح تأكيد الخادم -> يُعتمد الرقم الجديد
        failServerLink = false
        assertTrue(SyncManager.startAuthenticatedPhoneLinkOtp(context, newPhone) is SyncManager.PhoneOtpSendResult.Sent)
        val okRes = SyncManager.verifyAndCompletePhoneLinkOtp(context, newPhone, "112233")
        assertTrue(okRes is AuthActionResult.Success)
        val afterOk = SyncDatabase.getInstance(context).syncDao().getAccountDirect()!!
        assertEquals(newPhone, afterOk.phone)
        assertTrue(afterOk.phoneVerified)
    }
}
