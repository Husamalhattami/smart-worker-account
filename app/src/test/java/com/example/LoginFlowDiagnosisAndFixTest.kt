package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.sync.AccountStatus
import com.example.sync.AuthActionResult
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
import com.example.ui.CloudAuthDialog
import com.example.ui.WelcomeLoginScreen
import com.example.util.SecurePrefsHelper
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
class LoginFlowDiagnosisAndFixTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val createdViewModels = mutableListOf<SalaryViewModel>()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        TestKeystoreSupport.install()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.deleteDatabase("core_sync_database")
        context.deleteDatabase("salary_friend_database")
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("app_security_prefs", Context.MODE_PRIVATE).edit().clear().commit()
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
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        TestKeystoreSupport.uninstall()
    }

    @Test
    fun sessionRoundTripPersistsEncryptedTokensAndHandlesCorruptCiphertextGracefully() {
        val original = SupabaseSession(
            accessToken = "jwt-access-token-abc123",
            refreshToken = "jwt-refresh-token-xyz789",
            userId = "00000000-0000-0000-0000-000000000001",
            expiresAtMs = System.currentTimeMillis() + 3_600_000L,
            isAnonymous = false,
            email = "husam770315173@gmail.com"
        )
        SupabaseClient.saveSession(context, original)

        val prefs = context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE)
        val rawAccess = prefs.getString("access_token", "").orEmpty()
        assertTrue(SecurePrefsHelper.isEncryptedSecret(rawAccess))
        assertFalse(rawAccess.contains("jwt-access-token-abc123"))

        val loaded = SupabaseClient.getSavedSession(context)
        assertNotNull(loaded)
        assertEquals(original.accessToken, loaded?.accessToken)
        assertEquals(original.refreshToken, loaded?.refreshToken)
        assertEquals(original.userId, loaded?.userId)
        assertEquals("husam770315173@gmail.com", loaded?.email)

        // Corrupt encrypted access token -> getSavedSession returns null without throwing
        prefs.edit().putString("access_token", "v1_jvm:badiv:badciphertext").commit()
        assertNull(SupabaseClient.getSavedSession(context))
    }

    @Test
    fun friendlyAuthErrorMapsSupabaseJsonAndSchemaErrorsIntoClearArabicMessages() {
        val invalidCreds = SyncManager.friendlyAuthError("""{"code":400,"error_code":"invalid_credentials","msg":"Invalid login credentials"}""")
        assertTrue(invalidCreds.contains("غير صحيحة"))
        assertFalse(invalidCreds.contains("{"))

        val unconfirmed = SyncManager.friendlyAuthError("""{"code":400,"error_code":"email_not_confirmed","msg":"Email not confirmed"}""")
        assertTrue(unconfirmed.contains("لم يتم تأكيد البريد"))

        val pendingConfirm = SyncManager.friendlyAuthError("EMAIL_CONFIRMATION_REQUIRED: pending")
        assertTrue(pendingConfirm.contains("تأكيد البريد الإلكتروني"))

        val alreadyExists = SyncManager.friendlyAuthError("""{"error_code":"user_already_exists","msg":"User already registered"}""")
        assertTrue(alreadyExists.contains("لدي حساب مسبق"))

        val rateLimit = SyncManager.friendlyAuthError("""{"error_code":"over_request_rate_limit","msg":"For security purposes"}""")
        assertTrue(rateLimit.contains("تجاوز عدد المحاولات"))
    }

    @Test
    fun emailSignInSucceedsViaProfileFallbackAndPreservesAdminWhenSchemaIsPartiallyMigrated() = runBlocking(Dispatchers.IO) {
        val nowMs = 1_760_600_000_000L
        val partialDbTransport = object : FakeSupabaseTransport() {
            override suspend fun signInWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String
            ): TransportCallResult<SupabaseSession> {
                return TransportCallResult.Success(
                    SupabaseSession(
                        accessToken = "tok-admin",
                        refreshToken = "ref-admin",
                        userId = "auth-admin-uid",
                        expiresAtMs = nowMs + 3_600_000L,
                        isAnonymous = false,
                        email = "husam770315173@gmail.com"
                    )
                )
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.HttpError(
                    400,
                    """{"code":"42703","message":"column subscription_plans.account_tier does not exist"}""",
                    false
                )
            }

            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.HttpError(
                    400,
                    """{"code":"42703","message":"column subscription_plans.account_tier does not exist"}""",
                    false
                )
            }

            override suspend fun fetchOwnProfileFallback(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        found = true,
                        profileId = "prof-admin-1",
                        localUserId = "loc-admin-1",
                        displayName = "حسام",
                        email = "husam770315173@gmail.com",
                        accountStatus = AccountStatus.ACTIVE,
                        canWrite = true,
                        isAdmin = true,
                        serverNow = nowMs
                    )
                )
            }

            override suspend fun checkProfileIsAdmin(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<Boolean> = TransportCallResult.Success(true)

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> {
                return TransportCallResult.HttpError(
                    400,
                    """{"code":"42P01","message":"relation public.worker_currencies does not exist"}""",
                    false
                )
            }
        }

        SyncManager.setTestHooks(testTransport = partialDbTransport, isOnline = { true }, wallClock = { nowMs })

        val result = SyncManager.signInCloudCredentials(context, "husam770315173@gmail.com", "AdminPass123")
        assertTrue("Sign-in must succeed via profile fallback even if Phase 2 RPC columns fail", result is AuthActionResult.Success)
        val success = result as AuthActionResult.Success
        assertTrue(success.account.isAuthenticatedUser)
        assertTrue(success.account.isAdmin)
        assertEquals(AccountStatus.ACTIVE, success.account.accountStatus)
        assertTrue(success.account.canWrite)
        assertNotNull("Cloud schema mismatch should surface as a non-blocking warning", success.cloudSyncWarning)
    }

    @Test
    fun emailSignInReportsSpecificProfileMissingErrorWhenAuthSucceedsButProfilesRowMissing() = runBlocking(Dispatchers.IO) {
        val missingProfileTransport = object : FakeSupabaseTransport() {
            override suspend fun signInWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String
            ): TransportCallResult<SupabaseSession> {
                return TransportCallResult.Success(
                    SupabaseSession(
                        accessToken = "tok-u",
                        refreshToken = "ref-u",
                        userId = "auth-unlinked-uid",
                        expiresAtMs = System.currentTimeMillis() + 3_600_000L,
                        isAnonymous = false,
                        email = "user@example.com"
                    )
                )
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.HttpError(404, """{"code":"PGRST202"}""", false)
            }

            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> =
                TransportCallResult.HttpError(404, """{"code":"PGRST202"}""", false)

            override suspend fun fetchOwnProfileFallback(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<ServerAccountStatus> =
                TransportCallResult.Success(ServerAccountStatus(found = false))
        }

        SyncManager.setTestHooks(testTransport = missingProfileTransport, isOnline = { true })

        val res = SyncManager.signInCloudCredentials(context, "user@example.com", "pass123456")
        assertTrue(res is AuthActionResult.Error)
        val msg = (res as AuthActionResult.Error).message
        assertTrue("Error must explain missing/unlinked profile honestly: $msg", msg.contains("ملف الحساب") || msg.contains("profiles"))
    }

    @Test
    fun viewModelAdminSignInWithZeroCloudWorkersSurfacesAdminEntryOnWelcomeScreenAndDefaultsAuthDialogToSignIn() {
        val adminTransport = object : FakeSupabaseTransport() {
            override suspend fun signInWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String
            ): TransportCallResult<SupabaseSession> {
                return TransportCallResult.Success(
                    SupabaseSession(
                        accessToken = "tok-admin",
                        refreshToken = "ref-admin",
                        userId = "auth-admin-uid",
                        expiresAtMs = System.currentTimeMillis() + 3_600_000L,
                        isAnonymous = false,
                        email = "husam770315173@gmail.com"
                    )
                )
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        found = true,
                        profileId = "prof-admin",
                        localUserId = "loc-admin",
                        displayName = "حسام الأدمن",
                        email = "husam770315173@gmail.com",
                        accountStatus = AccountStatus.ACTIVE,
                        canWrite = true,
                        isAdmin = true
                    )
                )
            }

            override suspend fun checkProfileIsAdmin(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<Boolean> = TransportCallResult.Success(true)
        }
        SyncManager.setTestHooks(testTransport = adminTransport, isOnline = { true })

        val vm = SalaryViewModel(context.applicationContext as Application).also { createdViewModels.add(it) }
        var onSuccessInvoked = false
        vm.signInCloudAccount("husam770315173@gmail.com", "pass123456") {
            onSuccessInvoked = true
        }

        val deadline = System.currentTimeMillis() + 10_000L
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (onSuccessInvoked && vm.localAccountState.value?.isAdmin == true && !vm.cloudAuthBusy.value) break
            Thread.sleep(25)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue("onSuccess callback should fire after signInCloudAccount", onSuccessInvoked)
        val acc = vm.localAccountState.value
        assertNotNull(acc)
        assertTrue(acc!!.isAuthenticatedUser)
        assertTrue("Expected admin account after signInCloudAccount", acc.isAdmin)
        assertFalse(vm.requireSubscriptionPaywall.value)

        var adminClicked = false
        composeRule.setContent {
            WelcomeLoginScreen(
                registeredUsers = emptyList(),
                onLogin = { _, _ -> },
                onRegister = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
                onDeleteUser = {},
                cloudAccount = acc,
                onOpenAdminDashboard = { adminClicked = true }
            )
        }
        composeRule.onNodeWithTag("welcome_signed_in_card").assertIsDisplayed()
        composeRule.onNodeWithTag("welcome_admin_dashboard_button").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(adminClicked)
    }

    @Test
    fun cloudAuthDialogDefaultsToSignInMode() {
        composeRule.setContent {
            CloudAuthDialog(
                account = null,
                isBusy = false,
                errorMessage = null,
                onRegister = { _, _, _ -> },
                onSignIn = { _, _ -> },
                onDismiss = {}
            )
        }
        composeRule.onNodeWithText("دخول واستعادة بياناتي").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun googleIdTokenSignInSucceedsViaProfileFallbackEvenWithPartialSchemaAndClearSignOutWorks() = runBlocking(Dispatchers.IO) {
        val nowMs = 1_761_200_000_000L
        val partialGoogleTransport = object : FakeSupabaseTransport() {
            override suspend fun signInWithGoogleIdToken(
                context: Context,
                idToken: String,
                rawNonce: String
            ): TransportCallResult<com.example.sync.ResolvedOAuthSession> {
                val session = SupabaseSession(
                    accessToken = "google-access-jwt",
                    refreshToken = "google-refresh-jwt",
                    userId = "google-uid-fallback-1",
                    expiresAtMs = nowMs + 3_600_000L,
                    isAnonymous = false,
                    email = "husam770315173@gmail.com"
                )
                return TransportCallResult.Success(
                    com.example.sync.ResolvedOAuthSession(session = session, displayName = "حسام الأدمن")
                )
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> =
                TransportCallResult.HttpError(400, """{"code":"42703","message":"column account_tier does not exist"}""", false)

            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> =
                TransportCallResult.HttpError(400, """{"code":"42703","message":"column account_tier does not exist"}""", false)

            override suspend fun fetchOwnProfileFallback(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    found = true,
                    profileId = "prof-google-1",
                    localUserId = "loc-google-1",
                    displayName = "حسام الأدمن",
                    email = "husam770315173@gmail.com",
                    accountStatus = AccountStatus.ACTIVE,
                    canWrite = true,
                    isAdmin = true,
                    serverNow = nowMs
                )
            )

            override suspend fun checkProfileIsAdmin(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<Boolean> = TransportCallResult.Success(true)

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> =
                TransportCallResult.HttpError(404, """{"code":"42P01","message":"relation worker_currencies does not exist"}""", false)
        }

        SyncManager.setTestHooks(testTransport = partialGoogleTransport, isOnline = { true }, wallClock = { nowMs })
        val res = SyncManager.completeGoogleIdTokenSignIn(context, "fake-google-id-token", "raw-nonce-1")
        assertTrue("Expected Google ID token fallback to succeed, got $res", res is AuthActionResult.Success)
        val ok = res as AuthActionResult.Success
        assertTrue(ok.account.isAuthenticatedUser)
        assertTrue(ok.account.isAdmin)
        assertNotNull(ok.cloudSyncWarning)

        val signedOut = SyncManager.signOutCloudAccount(context)
        assertFalse(signedOut.isAuthenticatedUser)
        assertFalse(signedOut.isAdmin)
    }

    @Test
    fun syncNowPreservesAdminFlagWhenProcessSyncBatchOmitsIsAdmin() = runBlocking(Dispatchers.IO) {
        val nowMs = 1_761_300_000_000L
        val session = SupabaseSession(
            accessToken = "tok-admin-sync",
            refreshToken = "ref-admin-sync",
            userId = "auth-admin-sync",
            expiresAtMs = nowMs + 3_600_000L,
            isAnonymous = false,
            email = "husam770315173@gmail.com"
        )
        val transport = object : FakeSupabaseTransport() {
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
                TransportCallResult.Success(session)

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    found = true,
                    profileId = "prof-admin",
                    localUserId = account.localUserId,
                    email = "husam770315173@gmail.com",
                    accountStatus = AccountStatus.ACTIVE,
                    canWrite = true,
                    isAdmin = true,
                    serverNow = nowMs
                )
            )

            override suspend fun checkProfileIsAdmin(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<Boolean> = TransportCallResult.Success(true)
        }
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        SyncManager.ensureInitializedOffline(context)
        val dao = SyncDatabase.getInstance(context).syncDao()
        dao.upsertAccount(
            dao.getAccountDirect()!!.copy(
                supabaseUserId = session.userId,
                email = "husam770315173@gmail.com",
                isAuthenticatedUser = true,
                isAdmin = true
            )
        )
        SyncManager.enqueueTransaction(
            context,
            "عامل_1",
            com.example.data.Transaction(type = "SPENDING", amount = 500.0)
        )

        SyncManager.syncNow(context)
        val afterSync = SyncManager.getAccountDirect(context)!!
        assertTrue("syncNow must keep isAdmin=true when processSyncBatch omits is_admin", afterSync.isAdmin)
    }

    @Test
    fun cloudAuthDialogShowsBrowserFallbackButtonWhenNativeSignInSuggestsIt() {
        var fallbackClicked = false
        composeRule.setContent {
            CloudAuthDialog(
                account = null,
                isBusy = false,
                errorMessage = "تعذر إكمال التحقق من Google Play للأمان",
                onRegister = { _, _, _ -> },
                onSignIn = { _, _ -> },
                onGoogleSignIn = {},
                showGoogleBrowserFallback = true,
                onGoogleBrowserSignIn = { fallbackClicked = true },
                onDismiss = {}
            )
        }
        composeRule.onNodeWithTag("auth_method_google_card").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auth_google_browser_fallback_button").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(fallbackClicked)
    }

    @Test
    fun allErrorPathsIncludeTraceableErrorCodesWithoutLeakingRawJson() = runBlocking(Dispatchers.IO) {
        // 1. AppErrorFormatter Play Services & HTTP & replaceExisting behavior
        val gsiCode = com.example.util.AppErrorFormatter.playServicesCode(
            "GSI-NO-CRED",
            "NoCredentialException",
            "[28444] Developer console is not set up correctly."
        )
        assertTrue(gsiCode.contains("28444"))
        assertTrue(gsiCode.startsWith("GSI-NO-CRED"))

        val replaced = com.example.util.AppErrorFormatter.withCode(
            SyncManager.friendlyAuthError("""{"code":400,"error_code":"invalid_credentials","msg":"Invalid login credentials"}"""),
            com.example.util.AppErrorFormatter.httpCode("AUTH-LOGIN", 400, """{"error_code":"invalid_credentials"}"""),
            replaceExisting = true
        )
        assertTrue("Expected AUTH-LOGIN-HTTP-400 code, got: $replaced", replaced.contains("[كود الخطأ: AUTH-LOGIN-HTTP-400-INVALID_CREDENTIALS]"))
        assertFalse(replaced.contains("{"))
        assertEquals("البريد الإلكتروني/الهاتف أو كلمة المرور غير صحيحة.", com.example.util.AppErrorFormatter.stripCode(replaced))

        // 2. Email login HTTP 400 returns AUTH-LOGIN-HTTP-400-...
        val badCredsTransport = object : FakeSupabaseTransport() {
            override suspend fun signInWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String
            ): TransportCallResult<SupabaseSession> = TransportCallResult.HttpError(
                400,
                """{"code":400,"error_code":"invalid_credentials","msg":"Invalid login credentials"}""",
                false
            )
        }
        SyncManager.setTestHooks(testTransport = badCredsTransport, isOnline = { true })
        val loginErr = SyncManager.signInCloudCredentials(context, "user@example.com", "wrongpass")
        assertTrue(loginErr is AuthActionResult.Error)
        val loginMsg = (loginErr as AuthActionResult.Error).message
        assertTrue("Expected [كود الخطأ: AUTH-LOGIN-HTTP-400-INVALID_CREDENTIALS] in $loginMsg", loginMsg.contains("[كود الخطأ: AUTH-LOGIN-HTTP-400-INVALID_CREDENTIALS]"))

        // 3. Google Sign-In network error includes OAUTH-IDTOKEN-NET-TIMEOUT & Plans HTTP 400 schema error includes PLANS-SESS-HTTP-400-42703
        val netAndPlansErrTransport = object : FakeSupabaseTransport() {
            override suspend fun signInWithGoogleIdToken(
                context: Context,
                idToken: String,
                rawNonce: String
            ): TransportCallResult<com.example.sync.ResolvedOAuthSession> =
                TransportCallResult.NetworkError("connect timed out")

            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
                TransportCallResult.HttpError(400, """{"code":"42703","message":"column account_tier does not exist"}""", false)
        }
        SyncManager.setTestHooks(testTransport = netAndPlansErrTransport, isOnline = { false })
        val googleNetRes = SyncManager.completeGoogleIdTokenSignIn(context, "idtok", "nonce")
        assertTrue(googleNetRes is AuthActionResult.Error)
        assertTrue((googleNetRes as AuthActionResult.Error).message.contains("[كود الخطأ: OAUTH-IDTOKEN-NET-TIMEOUT]"))

        // 4. Plans refresh HTTP 400 error includes PLANS-SESS-HTTP-400-42703
        val plansErr = SyncManager.refreshStatusFromServerWithOutcome(context)
        assertTrue(plansErr is com.example.sync.PlansRefreshOutcome.Error)
        val plansMsg = (plansErr as com.example.sync.PlansRefreshOutcome.Error).message
        assertTrue("Expected [كود الخطأ: PLANS-SESS-HTTP-400-42703] in $plansMsg", plansMsg.contains("[كود الخطأ: PLANS-SESS-HTTP-400-42703]"))

        // 5. Cloud backup restore when not authenticated includes CLOUDBKP-AUTH-REQUIRED
        val bkpErr = com.example.backup.CloudBackupManager.restoreLatestCloudBackup(context)
        assertTrue(bkpErr is com.example.backup.RestoreOutcome.Error)
        assertTrue((bkpErr as com.example.backup.RestoreOutcome.Error).reason.contains("[كود الخطأ: CLOUDBKP-AUTH-REQUIRED]"))

        // 6. Admin offline check includes ADMIN-OFFLINE
        val adminErr = SyncManager.adminLoadDashboardSnapshot(context)
        assertTrue(adminErr is com.example.sync.AdminActionResult.Error)
        assertTrue((adminErr as com.example.sync.AdminActionResult.Error).message.contains("[كود الخطأ: ADMIN-OFFLINE]"))
    }
}
