package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.sync.AccountStatus
import com.example.sync.CloudRecoveryOutcome
import com.example.sync.PlansRefreshOutcome
import com.example.sync.ServerPlanDto
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.SyncRunResult
import com.example.sync.TransportCallResult
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AnonymousDisabledFallbackTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.deleteDatabase("core_sync_database")
        context.deleteDatabase("salary_friend_database")
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        SupabaseClient.resetAnonymousDisabledFlagForTests()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        SupabaseClient.resetAnonymousDisabledFlagForTests()
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun detectsExactSupabaseAnonymousDisabledErrorAndParsesPublicPlansJson() {
        val rawBody = """{"code":422,"error_code":"anonymous_provider_disabled","msg":"Anonymous sign-ins are disabled"}"""
        assertTrue(SupabaseClient.isAnonymousSignInDisabledError(422, rawBody))
        assertFalse(SupabaseClient.isAnonymousSignInDisabledError(401, "Invalid login credentials"))

        val plansJson = """
            [
              {
                "id": "plan-1",
                "code": "monthly_yer",
                "name": "الباقة الشهرية",
                "description": "مزامنة كاملة",
                "billing_period": "MONTHLY",
                "price": 3000,
                "currency": "YER",
                "currency_name": "ريال يمني",
                "currency_symbol": "ر.ي",
                "duration_days": 30,
                "discount_percent": 0
              }
            ]
        """.trimIndent()
        val cfgJson = """
            [
              {
                "support_contact": "support@example.com",
                "admin_whatsapp_number": "967770001122",
                "transfer_instructions": "أرسل الحوالة عبر الكريمي"
              }
            ]
        """.trimIndent()

        val parsed = SupabaseClient.parsePublicPlansAndConfigJson(plansJson, cfgJson)
        assertEquals(1, parsed.plans.size)
        assertEquals("الباقة الشهرية", parsed.plans.first().name)
        assertEquals("YER", parsed.plans.first().currency)
        assertEquals("ريال يمني", parsed.plans.first().currencyName)
        assertEquals("ر.ي", parsed.plans.first().currencySymbol)
        assertEquals("967770001122", parsed.adminWhatsappNumber)
        assertEquals("أرسل الحوالة عبر الكريمي", parsed.transferInstructions)
    }

    @Test
    fun whenAnonymousDisabledRefreshLoadsPublicPlansAndSyncDefersCleanly() = runTest {
        val nowMs = 1_762_000_000_000L
        val raw422 = """{"code":422,"error_code":"anonymous_provider_disabled","msg":"Anonymous sign-ins are disabled"}"""

        val transport = object : FakeSupabaseTransport() {
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> {
                return TransportCallResult.HttpError(422, raw422, isRetryable = false)
            }

            override suspend fun fetchPublicPlansAndConfig(context: Context): TransportCallResult<ServerAccountStatus> {
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        found = true,
                        adminWhatsappNumber = "967771234567",
                        transferInstructions = "التحويل المباشر",
                        plans = listOf(
                            ServerPlanDto(
                                id = "pub-plan-1",
                                code = "yearly_yer",
                                name = "الباقة السنوية",
                                description = "اشتراك سنوي",
                                billingPeriod = "YEARLY",
                                price = 25_000.0,
                                currency = "YER",
                                currencyName = "ريال يمني",
                                currencySymbol = "ر.ي",
                                durationDays = 365,
                                discountPercent = 15.0
                            )
                        ),
                        serverNow = nowMs
                    )
                )
            }
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        SyncManager.ensureInitializedOffline(context)

        // 1. refreshStatusFromServerWithOutcome MUST load public plans instead of failing with 422
        val refreshOutcome = SyncManager.refreshStatusFromServerWithOutcome(context)
        assertTrue("Expected PlansRefreshOutcome.Success but got $refreshOutcome", refreshOutcome is PlansRefreshOutcome.Success)
        val ok = refreshOutcome as PlansRefreshOutcome.Success
        assertEquals(1, ok.plansCount)
        assertEquals(AccountStatus.TRIAL, ok.account.accountStatus)
        assertFalse(ok.account.isAuthenticatedUser)
        assertNull(ok.account.supabaseUserId)
        assertEquals("967771234567", ok.account.adminWhatsappNumber)

        val cachedPlans = SyncDatabase.getInstance(context).syncDao().getPlansDirect()
        assertEquals(1, cachedPlans.size)
        assertEquals("الباقة السنوية", cachedPlans.first().name)
        assertEquals(25_000.0, cachedPlans.first().price, 0.01)

        // 2. syncNow MUST defer cleanly instead of triggering RetryLater loops
        val syncOutcome = SyncManager.syncNow(context)
        assertTrue("Expected DeferredConfigMissing but got $syncOutcome", syncOutcome is SyncRunResult.DeferredConfigMissing)

        // 3. recoverCloudDataNow MUST ask for login clearly
        val recOutcome = SyncManager.recoverCloudDataNow(context)
        assertTrue(recOutcome is CloudRecoveryOutcome.Error)
        val recErr = recOutcome as CloudRecoveryOutcome.Error
        assertTrue(recErr.isNotAuthenticated)
        assertTrue(recErr.message.contains("تسجيل الدخول"))
    }
}
