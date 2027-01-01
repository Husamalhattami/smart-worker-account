package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.sync.*
import com.example.ui.SubscriptionPaywallDialog
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecurityAndPricingContractTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    private fun locateRepoFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("..", relativePath)
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from working directory ${File(".").absolutePath}")
    }

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        context.deleteDatabase("core_sync_database")
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
    }

    @Test
    fun sqlSchemaPhase2HardensPaymentRpcAndBootstrapOwnershipAndYemeniPricing() {
        val sql = locateRepoFile("supabase/schema_phase2_subscriptions.sql").readText()

        // 1. apply_verified_payment must revoke from anon/authenticated and enforce service_role claim check
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.apply_verified_payment", ignoreCase = true))
        assertTrue(sql.contains("FROM PUBLIC, anon, authenticated", ignoreCase = true))
        assertTrue(sql.contains("GRANT EXECUTE ON FUNCTION public.apply_verified_payment", ignoreCase = true))
        assertTrue(sql.contains("TO service_role", ignoreCase = true))
        assertTrue(sql.contains("current_setting('request.jwt.claim.role', true)"))
        assertTrue(sql.contains("v_jwt_role = 'service_role'"))

        // 2. bootstrap_offline_account must verify auth ownership / email_confirmed_at or phone_confirmed_at before linking
        assertTrue(sql.contains("u.email_confirmed_at", ignoreCase = true))
        assertTrue(sql.contains("u.phone_confirmed_at", ignoreCase = true))
        assertTrue(sql.contains("v_email_confirmed IS NOT NULL", ignoreCase = true))
        assertTrue(sql.contains("v_phone_confirmed IS NOT NULL", ignoreCase = true))
        assertFalse(
            "bootstrap_offline_account must not blindly link accounts solely by device_id",
            sql.contains("or d.device_id = p_device_id")
        )

        // 3. YER defaults & currency whitelist present
        assertTrue(sql.contains("'YER'"))
        assertTrue(sql.contains("3000.00"))
        assertTrue(sql.contains("24000.00"))
        assertTrue(sql.contains("'YER', 'SAR', 'USD', 'AED', 'EGP'"))
    }

    @Test
    fun moneyUtilsEnforcesTwoDecimalRoundingAndApprovedPlanCurrencies() {
        assertEquals("YER", MoneyUtils.DEFAULT_CURRENCY_CODE)
        assertEquals(3000.0, MoneyUtils.roundMoney2(2999.999), 0.0001)
        assertEquals("3000.00 YER", MoneyUtils.formatMoney2(3000.0, "yer"))
        assertTrue(MoneyUtils.isApprovedPlanCurrency("YER"))
        assertTrue(MoneyUtils.isApprovedPlanCurrency("SAR"))
        assertFalse(MoneyUtils.isApprovedPlanCurrency("FAKECOIN"))
    }

    @Test
    fun nonAnonymousSessionExpiredMarksReauthRequiredInsteadOfAnonymousDowngrade() = runTest {
        val nowMs = 1_760_000_000_000L
        val dao = SyncDatabase.getInstance(context).syncDao()
        dao.upsertAccount(
            LocalAccountEntity(
                id = 1,
                localUserId = "loc-verified-1",
                supabaseUserId = "sb-real-user-1",
                deviceId = "dev-1",
                displayName = "حسام",
                email = "hussam@example.com",
                accountStatus = AccountStatus.ACTIVE,
                trialStartedAt = nowMs - 10_000_000L,
                trialEndsAt = nowMs + 20_000_000L,
                accessUntil = nowMs + 86_400_000L * 30,
                canWrite = true,
                isAuthenticatedUser = true,
                appVersion = "1.3.3",
                accountLinked = true,
                createdAt = nowMs - 10_000_000L
            )
        )

        var bootstrapCalls = 0
        val reauthTransport = object : FakeSupabaseTransport() {
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> {
                return TransportCallResult.HttpError(
                    code = 401,
                    message = "REAUTH_REQUIRED: انتهت جلسة الحساب، يرجى إعادة تسجيل الدخول",
                    isRetryable = false
                )
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> {
                bootstrapCalls++
                return super.bootstrapOfflineAccount(context, session, account, device, firstInstall)
            }
        }
        SyncManager.setTestHooks(testTransport = reauthTransport, isOnline = { true }, wallClock = { nowMs })

        val outcome = SyncManager.syncNow(context)
        assertTrue(outcome is SyncRunResult.RetryLater)
        assertEquals(0, bootstrapCalls)
        val updated = SyncManager.getAccountDirect(context)!!
        assertTrue(updated.isAuthenticatedUser)
        assertEquals("sb-real-user-1", updated.supabaseUserId)

        // Verify real SupabaseClient.ensureSession preserves non-anonymous sessions and returns REAUTH_REQUIRED instead of anonymous fallback
        val clientSrc = locateRepoFile("app/src/main/java/com/example/sync/SupabaseClient.kt").readText()
        assertTrue(clientSrc.contains("if (!existing.isAnonymous)"))
        assertTrue(clientSrc.contains("REAUTH_REQUIRED:"))
    }

    @Test
    fun paywallDoesNotShowHardcodedFakeUsdFallbackPlansWhenPlansEmpty() {
        val nowMs = 1_760_000_000_000L
        composeRule.setContent {
            SubscriptionPaywallDialog(
                account = LocalAccountEntity(
                    id = 1,
                    localUserId = "loc-1",
                    deviceId = "dev-1",
                    accountStatus = AccountStatus.EXPIRED,
                    trialStartedAt = nowMs - 30L * 86_400_000L,
                    accessUntil = nowMs - 86_400_000L,
                    appVersion = "1.3.3",
                    canWrite = false,
                    createdAt = nowMs - 30L * 86_400_000L
                ),
                plans = emptyList(),
                payments = emptyList(),
                isBusy = false,
                onSubmitManualPayment = { _, _, _, _ -> },
                onRefreshStatus = {},
                onOpenAuth = {},
                onExportBackup = {},
                onDismiss = {}
            )
        }

        assertEquals(0, composeRule.onAllNodesWithText("4.99", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("39.99", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("7,500", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("14,000", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("25,000", substring = true).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("subscription_three_doors_row").assertIsDisplayed()
        composeRule.onNodeWithTag("subscription_door_0").assertIsDisplayed()
        composeRule.onNodeWithTag("subscription_door_1").assertIsDisplayed()
        composeRule.onNodeWithTag("subscription_door_2").assertIsDisplayed()
    }
}
