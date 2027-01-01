package com.example

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import android.util.Base64
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import com.example.sync.ResolvedOAuthSession
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.ui.CloudAuthDialog
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.test.runTest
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
class GoogleOAuthSignInTest {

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

    private fun buildJwtWithClaims(sub: String, email: String, fullName: String = "أحمد علي"): String {
        val header = Base64.encodeToString(
            """{"alg":"HS256","typ":"JWT"}""".toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val payloadObj = JSONObject()
            .put("sub", sub)
            .put("email", email)
            .put("user_metadata", JSONObject().put("full_name", fullName))
        val payload = Base64.encodeToString(
            payloadObj.toString().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "$header.$payload.testsig"
    }

    @Test
    fun supabaseSessionPersistsAndRestoresEmailInSharedPreferences() {
        val futureMs = System.currentTimeMillis() + 3_600_000L
        val original = SupabaseSession(
            accessToken = "access-tok-email-1",
            refreshToken = "refresh-tok-email-1",
            userId = "auth-uid-email-1",
            expiresAtMs = futureMs,
            isAnonymous = false,
            email = "worker.oauth@gmail.com"
        )
        SupabaseClient.saveSession(context, original)

        val restored = SupabaseClient.getSavedSession(context)
        assertNotNull(restored)
        assertEquals("access-tok-email-1", restored!!.accessToken)
        assertEquals("refresh-tok-email-1", restored.refreshToken)
        assertEquals("auth-uid-email-1", restored.userId)
        assertEquals(futureMs, restored.expiresAtMs)
        assertFalse(restored.isAnonymous)
        assertEquals("worker.oauth@gmail.com", restored.email)

        val authUrl = SupabaseClient.buildGoogleOAuthAuthorizeUrl()
        assertTrue(authUrl.contains("/auth/v1/authorize"))
        assertTrue(authUrl.contains("provider=google"))
        assertTrue(authUrl.contains("smartworker%3A%2F%2Fauth%2Fcallback"))
    }

    @Test
    fun completeGoogleSignInParsesTokensSavesSessionCallsBootstrapLinksAccountAndPullsCloudData() = runTest {
        val nowMs = 1_761_000_000_000L
        val oldLocalAcc = SyncManager.ensureInitializedOffline(context)
        val jwt = buildJwtWithClaims(
            sub = "google-auth-uid-99",
            email = "ahmed.google@gmail.com",
            fullName = "أحمد قحطان"
        )

        var bootstrapCalledWithEmail = ""
        var bootstrapCalledWithAuthUid = ""
        var pullCalledWithAuthUid = ""
        val pkceSession = SupabaseSession(
            accessToken = jwt,
            refreshToken = "google-refresh-99",
            userId = "google-auth-uid-99",
            expiresAtMs = nowMs + 3_600_000L,
            isAnonymous = false,
            email = "ahmed.google@gmail.com"
        )
        var exchangedCode = ""
        var exchangedVerifier = ""

        val oauthTransport = object : FakeSupabaseTransport() {
            override suspend fun exchangeOAuthCodeForSession(
                context: Context,
                authCode: String,
                codeVerifier: String
            ): TransportCallResult<ResolvedOAuthSession> {
                exchangedCode = authCode
                exchangedVerifier = codeVerifier
                SupabaseClient.saveSession(context, pkceSession)
                return TransportCallResult.Success(ResolvedOAuthSession(pkceSession, "أحمد قحطان"))
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> {
                bootstrapCalledWithEmail = account.email
                bootstrapCalledWithAuthUid = account.supabaseUserId.orEmpty()
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        found = true,
                        profileId = "prof-google-99",
                        localUserId = oldLocalAcc.localUserId,
                        displayName = account.displayName.ifBlank { "أحمد قحطان" },
                        email = session.email,
                        accountStatus = AccountStatus.TRIAL,
                        canWrite = true,
                        trialStartedAt = nowMs,
                        trialEndsAt = nowMs + 30L * 86_400_000L,
                        accessUntil = nowMs + 30L * 86_400_000L,
                        serverNow = nowMs
                    )
                )
            }

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> {
                pullCalledWithAuthUid = session.userId
                return TransportCallResult.Success(
                    RecoveredCloudData(
                        found = true,
                        workers = listOf(
                            JSONObject()
                                .put("local_worker_key", "أحمد قحطان")
                                .put("employee_name", "أحمد قحطان")
                                .put("work_mode", "MONTHLY")
                                .put("monthly_salary", 180_000.0)
                                .put("currency", "ريال قعيطي")
                                .put("updated_at_ms", nowMs)
                        ),
                        transactions = listOf(
                            JSONObject()
                                .put("client_uuid", "tx-google-1")
                                .put("local_worker_key", "أحمد قحطان")
                                .put("type", "SPENDING")
                                .put("amount", 4500.0)
                                .put("tx_timestamp", nowMs)
                                .put("voice_text", "مواصلات")
                                .put("updated_at_ms", nowMs)
                        ),
                        salaryHistories = listOf(
                            JSONObject()
                                .put("client_uuid", "sh-google-1")
                                .put("local_worker_key", "أحمد قحطان")
                                .put("monthly_salary", 180_000.0)
                                .put("daily_rate", 6000.0)
                                .put("effective_start_date", nowMs)
                                .put("note", "بداية العمل")
                                .put("updated_at_ms", nowMs)
                        ),
                        leaves = listOf(
                            JSONObject()
                                .put("client_uuid", "lv-google-1")
                                .put("local_worker_key", "أحمد قحطان")
                                .put("start_date", nowMs)
                                .put("reason", "إجازة سنوية")
                                .put("updated_at_ms", nowMs)
                        ),
                        pieceTypes = listOf(
                            JSONObject()
                                .put("client_uuid", "pt-google-1")
                                .put("local_worker_key", "أحمد قحطان")
                                .put("name", "قطعة مميزة")
                                .put("unit_price", 500.0)
                                .put("updated_at_ms", nowMs)
                        ),
                        currencies = listOf(
                            JSONObject()
                                .put("local_worker_key", "أحمد قحطان")
                                .put("local_currency_id", "CUR_QAYTI")
                                .put("name", "ريال قعيطي")
                                .put("symbol", "ر.ق")
                                .put("flag", "💱")
                                .put("is_custom", true)
                        )
                    )
                )
            }
        }

        SyncManager.setTestHooks(testTransport = oauthTransport, isOnline = { true }, wallClock = { nowMs })

        // Start PKCE flow so local encrypted code_verifier is stored
        SupabaseClient.buildGoogleOAuthAuthorizeUrl(context)
        val redirectUri = Uri.parse("smartworker://auth/callback?code=pkce-auth-code-99")
        val result = SyncManager.completeGoogleSignIn(context, redirectUri)

        assertEquals("pkce-auth-code-99", exchangedCode)
        assertTrue("PKCE verifier must be non-blank", exchangedVerifier.isNotBlank())
        assertTrue("Expected Success but got $result", result is AuthActionResult.Success)
        val ok = result as AuthActionResult.Success
        assertEquals(1, ok.recoveredWorkersCount)
        assertEquals(4, ok.recoveredOperationsCount)

        // Verify SupabaseSession saved with email
        val savedSession = SupabaseClient.getSavedSession(context)
        assertNotNull(savedSession)
        assertEquals(jwt, savedSession!!.accessToken)
        assertEquals("google-refresh-99", savedSession.refreshToken)
        assertEquals("google-auth-uid-99", savedSession.userId)
        assertEquals("ahmed.google@gmail.com", savedSession.email)
        assertFalse(savedSession.isAnonymous)

        // Verify bootstrap_offline_account and pull_user_cloud_data were linked by email + auth_user_id
        assertEquals("ahmed.google@gmail.com", bootstrapCalledWithEmail)
        assertEquals("google-auth-uid-99", bootstrapCalledWithAuthUid)
        assertEquals("google-auth-uid-99", pullCalledWithAuthUid)

        val localAcc = SyncManager.getAccountDirect(context)!!
        assertEquals("google-auth-uid-99", localAcc.supabaseUserId)
        assertEquals("ahmed.google@gmail.com", localAcc.email)
        assertTrue(localAcc.isAuthenticatedUser)
        assertTrue(localAcc.accountLinked)

        // Verify Room restored worker, transactions, salary history, leaves, piece types, and currency
        val workerDb = AppDatabase.getDatabaseForUser(context, "أحمد قحطان")
        val settings = workerDb.salaryDao().getSalarySettingsDirect()!!
        assertEquals("أحمد قحطان", settings.employeeName)
        assertEquals("ريال قعيطي", settings.currency)
        assertEquals(180_000.0, settings.monthlySalary, 0.01)
        assertEquals(1, workerDb.transactionDao().getAllTransactionsDirect().size)
        assertEquals(1, workerDb.salaryHistoryDao().getAllSalaryHistoriesDirect().size)
        assertEquals(1, workerDb.leaveDao().getAllLeavesDirect().size)
        assertEquals(1, workerDb.pieceTypeDao().getAllPieceTypesDirect().size)
        assertTrue(workerDb.currencyDao().getAllCurrenciesDirect().any { it.name == "ريال قعيطي" })
    }

    @Test
    fun completeGoogleSignInReturnsClearArabicErrorOnOAuthFailureOrMissingTokens() = runTest {
        SyncManager.setTestHooks(testTransport = FakeSupabaseTransport(), isOnline = { true })

        val denied = SyncManager.completeGoogleSignIn(
            context,
            Uri.parse("smartworker://auth/callback?error=access_denied&error_description=User+cancelled")
        )
        assertTrue(denied is AuthActionResult.Error)
        assertTrue((denied as AuthActionResult.Error).message.contains("إلغاء"))

        val serverErr = SyncManager.completeGoogleSignIn(
            context,
            Uri.parse("smartworker://auth/callback#error=server_error&error_description=Provider+not+configured")
        )
        assertTrue(serverErr is AuthActionResult.Error)
        assertTrue((serverErr as AuthActionResult.Error).message.contains("Provider+not+configured") ||
            serverErr.message.contains("Provider not configured"))

        val missingCode = SyncManager.completeGoogleSignIn(
            context,
            Uri.parse("smartworker://auth/callback#expires_in=3600")
        )
        assertTrue(missingCode is AuthActionResult.Error)
        assertTrue((missingCode as AuthActionResult.Error).message.contains("OAUTH-PKCE-CODE-MISSING"))

        val injectedToken = SyncManager.completeGoogleSignIn(
            context,
            Uri.parse("smartworker://auth/callback#access_token=evil&refresh_token=evil&expires_in=3600")
        )
        assertTrue(injectedToken is AuthActionResult.Error)
        assertTrue((injectedToken as AuthActionResult.Error).message.contains("OAUTH-TOKEN-IN-URI-BLOCKED"))
    }

    @Test
    fun salaryViewModelCompleteGoogleSignInUpdatesRegisteredUsersAndDialogButtonWorks() = runTest {
        val nowMs = 1_761_100_000_000L
        val jwt = buildJwtWithClaims(
            sub = "vm-google-uid-1",
            email = "vm.google@gmail.com",
            fullName = "سعيد العامري"
        )
        val vmSession = SupabaseSession(
            accessToken = jwt,
            refreshToken = "vm-refresh-1",
            userId = "vm-google-uid-1",
            expiresAtMs = nowMs + 3_600_000L,
            isAnonymous = false,
            email = "vm.google@gmail.com"
        )
        val transport = object : FakeSupabaseTransport() {
            override suspend fun exchangeOAuthCodeForSession(
                context: Context,
                authCode: String,
                codeVerifier: String
            ): TransportCallResult<ResolvedOAuthSession> {
                SupabaseClient.saveSession(context, vmSession)
                return TransportCallResult.Success(ResolvedOAuthSession(vmSession, "سعيد العامري"))
            }

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> {
                return TransportCallResult.Success(
                    RecoveredCloudData(
                        found = true,
                        workers = listOf(
                            JSONObject()
                                .put("local_worker_key", "سعيد العامري")
                                .put("employee_name", "سعيد العامري")
                                .put("work_mode", "MONTHLY")
                                .put("monthly_salary", 120_000.0)
                                .put("currency", "ريال سعودي")
                                .put("updated_at_ms", nowMs)
                        )
                    )
                )
            }
        }
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        SupabaseClient.buildGoogleOAuthAuthorizeUrl(context)

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SalaryViewModel(app).also { createdViewModels.add(it) }
        vm.completeGoogleSignIn(
            Uri.parse("smartworker://auth/callback?code=vm-pkce-code-1")
        )

        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (vm.registeredUsers.value.contains("سعيد العامري") && !vm.cloudAuthBusy.value) break
            Thread.sleep(25)
        }
        assertTrue("Expected recovered worker in registeredUsers", vm.registeredUsers.value.contains("سعيد العامري"))
        assertEquals("سعيد العامري", vm.activeUser.value)
        assertNull(vm.cloudAuthError.value)

        var googleClicked = false
        composeRule.setContent {
            CloudAuthDialog(
                account = null,
                isBusy = false,
                errorMessage = null,
                onRegister = { _, _, _ -> },
                onSignIn = { _, _ -> },
                onGoogleSignIn = { googleClicked = true },
                onDismiss = {}
            )
        }
        composeRule.onNodeWithTag("auth_method_google_card").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auth_google_signin_button").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(googleClicked)
    }
}
