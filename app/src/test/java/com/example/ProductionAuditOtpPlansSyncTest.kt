package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.sync.DeviceMetadata
import com.example.sync.LocalAccountEntity
import com.example.sync.LocalInstallEventEntity
import com.example.sync.PlansRefreshOutcome
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SupabaseTransport
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.SyncRunResult
import com.example.sync.TransportCallResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File
import java.lang.reflect.Proxy
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProductionAuditOtpPlansSyncTest {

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
        context.getSharedPreferences("app_security_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        try {
            WorkManager.getInstance(context).cancelAllWork()
        } catch (_: Exception) {
        }
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun parsePlanFeaturesHandlesJsonbArrayObjectRawStringAndNullCleanly() {
        val jsonArray = JSONArray(listOf("نسخ احتياطي سحابي", "تقارير PDF احترافية", "", null))
        assertEquals(
            "نسخ احتياطي سحابي • تقارير PDF احترافية",
            SupabaseClient.parsePlanFeatures(jsonArray)
        )

        val jsonObjectWithItems = JSONObject("""{"items":["ميزة أ","ميزة ب"]}""")
        assertEquals("ميزة أ • ميزة ب", SupabaseClient.parsePlanFeatures(jsonObjectWithItems))

        val encodedArrayString = """["ميزة 1","ميزة 2"]"""
        assertEquals(
            listOf("ميزة 1", "ميزة 2"),
            SupabaseClient.parsePlanFeatureBullets(encodedArrayString)
        )

        assertEquals("", SupabaseClient.parsePlanFeatures(JSONObject.NULL))
        assertEquals("", SupabaseClient.parsePlanFeatures("null"))
        assertEquals("", SupabaseClient.parsePlanFeatures("[]"))
        assertTrue(SupabaseClient.parsePlanFeatureBullets("null").isEmpty())
    }

    @Test
    fun parsePublicPlansAndConfigJsonParsesJsonbFeaturesAndNumericStringsSafely() {
        val plansJson = """
            [
              {
                "id": "plan-1",
                "code": "IND-M",
                "name": "الباقة الشهرية",
                "description": "وصف",
                "billing_period": "MONTHLY",
                "price": "1500.50",
                "currency": "YER",
                "duration_days": "30",
                "discount_percent": "10",
                "account_tier": "individual",
                "max_workers": "1",
                "operations_limit": null,
                "features": ["دعم فني", "تصدير PDF", null]
              }
            ]
        """.trimIndent()

        val parsed = SupabaseClient.parsePublicPlansAndConfigJson(plansJson, "[]")
        assertEquals(1, parsed.plans.size)
        val plan = parsed.plans.first()
        assertEquals(1500.50, plan.price, 0.001)
        assertEquals(30, plan.durationDays)
        assertEquals(10.0, plan.discountPercent, 0.001)
        assertEquals(1, plan.maxWorkers)
        assertNull(plan.operationsLimit)
        assertEquals("دعم فني • تصدير PDF", plan.features)
        assertEquals(listOf("دعم فني", "تصدير PDF"), SupabaseClient.parsePlanFeatureBullets(plan.features))
    }

    @Test(expected = IllegalArgumentException::class)
    fun parsePublicPlansAndConfigJsonRejectsNonArrayResponseClearly() {
        SupabaseClient.parsePublicPlansAndConfigJson("""{"message":"error"}""", "[]")
    }

    @Test
    fun smartSmsGatewayEdgeFunctionSupportsNewPhoneForPhoneChangeVerification() {
        val candidates = listOf(
            File("supabase/functions/smart-sms-gateway/index.ts"),
            File("../supabase/functions/smart-sms-gateway/index.ts")
        )
        val fnFile = candidates.firstOrNull { it.exists() }
        assertTrue("smart-sms-gateway/index.ts must exist", fnFile != null)
        val content = fnFile!!.readText()
        assertTrue("Must read payload.user.new_phone for phone_change", content.contains("payload?.user?.new_phone"))
        assertTrue("Must preserve payload.user.phone fallback for recovery OTP", content.contains("payload?.user?.phone"))
        assertTrue("Must forward otpType to gateway", content.contains("type: otpType"))
        assertTrue("Must normalize 00 international prefix", content.contains("cleaned.startsWith(\"00\")"))
    }

    @Test
    fun friendlyAuthErrorExplainsSmsHookMissingPhonePayload() {
        val msg = SyncManager.friendlyAuthError(
            """{"error":{"http_code":400,"message":"Missing phone or otp payload"}}"""
        )
        assertTrue("Expected unified Arabic SMS error, got: $msg", msg.contains("تعذر إرسال رمز التحقق"))
        assertTrue("Expected AUTH-SMS-GATEWAY code, got: $msg", msg.contains("AUTH-SMS-GATEWAY"))
        assertFalse("Must not leak internal function name", msg.contains("smart-sms-gateway", ignoreCase = true))
        assertFalse("Must not leak raw JSON", msg.contains("{"))
    }

    @Test
    fun friendlySyncErrorTranslatesMissingRpcRlsUuidAndAuthErrorsIntoClearArabic() {
        val missingRpc = SyncManager.friendlySyncError(
            stage = "تهيئة الحساب",
            httpCode = 404,
            rawMessage = """{"code":"PGRST202","message":"Could not find the function public.bootstrap_offline_account in the schema cache"}"""
        )
        assertTrue(missingRpc.contains("bootstrap_offline_account"))
        assertTrue(missingRpc.contains("Migration"))

        val rlsErr = SyncManager.friendlySyncError(
            stage = "إرسال دفعة المزامنة",
            httpCode = 403,
            rawMessage = """{"code":"42501","message":"new row violates row-level security policy"}"""
        )
        assertTrue(rlsErr.contains("RLS"))

        val uuidErr = SyncManager.friendlySyncError(
            stage = "إرسال دفعة المزامنة",
            httpCode = 400,
            rawMessage = """{"code":"22P02","message":"invalid input syntax for type uuid"}"""
        )
        assertTrue(uuidErr.contains("UUID"))

        val authErr = SyncManager.friendlySyncError(
            stage = "التحقق من الجلسة",
            httpCode = 401,
            rawMessage = "REAUTH_REQUIRED: انتهت جلسة الحساب"
        )
        assertTrue(authErr.contains("إعادة تسجيل الدخول"))
    }

    @Test
    fun syncNowRepairsMalformedLocalUserIdAndUsesConsistentUuidAcrossBootstrapAndStatus() = runBlocking(Dispatchers.IO) {
        val session = SupabaseSession(
            accessToken = "tok",
            refreshToken = "ref",
            userId = UUID.randomUUID().toString(),
            expiresAtMs = System.currentTimeMillis() + 3_600_000L,
            isAnonymous = false,
            email = "husam770315173@gmail.com"
        )
        val seenBootstrapIds = mutableListOf<String>()
        val fakeTransport = Proxy.newProxyInstance(
            SupabaseTransport::class.java.classLoader,
            arrayOf(SupabaseTransport::class.java)
        ) { _, method, args ->
            when (method.name) {
                "isConfigured" -> true
                "ensureSession" -> TransportCallResult.Success(session)
                "bootstrapOfflineAccount" -> {
                    val acc = args!![2] as LocalAccountEntity
                    seenBootstrapIds.add(acc.localUserId)
                    TransportCallResult.Success(
                        ServerAccountStatus(
                            found = true,
                            profileId = UUID.randomUUID().toString(),
                            localUserId = acc.localUserId,
                            displayName = acc.displayName,
                            email = session.email,
                            accountStatus = "TRIAL",
                            canWrite = true,
                            serverNow = System.currentTimeMillis()
                        )
                    )
                }
                "processSyncBatch" -> TransportCallResult.Success(
                    ServerAccountStatus(
                        found = true,
                        localUserId = (args!![2] as LocalAccountEntity).localUserId,
                        accountStatus = "TRIAL",
                        canWrite = true,
                        serverNow = System.currentTimeMillis()
                    )
                )
                "verifyAdminAccess" -> TransportCallResult.Success(false)
                else -> TransportCallResult.NotConfigured
            }
        } as SupabaseTransport

        val dao = SyncDatabase.getInstance(context).syncDao()
        val seeded = SyncManager.ensureInitializedOffline(context).copy(
            localUserId = "NOT-A-VALID-UUID",
            email = "husam770315173@gmail.com",
            isAuthenticatedUser = true,
            supabaseUserId = session.userId
        )
        dao.upsertAccount(seeded)
        SyncManager.setTestHooks(testTransport = fakeTransport, isOnline = { true })

        val result = SyncManager.syncNow(context)
        assertTrue("Expected SyncRunResult.Success, got $result", result is SyncRunResult.Success)
        assertEquals(1, seenBootstrapIds.size)
        assertTrue("Repaired localUserId must be a valid UUID", SupabaseClient.isValidUuid(seenBootstrapIds.first()))
        assertFalse(seenBootstrapIds.first() == "NOT-A-VALID-UUID")
    }

    @Test
    fun refreshStatusFromServerFallsBackToPublicPlansWhenAuthenticatedStatusReturnsEmptyPlans() = runBlocking(Dispatchers.IO) {
        val session = SupabaseSession(
            accessToken = "tok",
            refreshToken = "ref",
            userId = UUID.randomUUID().toString(),
            expiresAtMs = System.currentTimeMillis() + 3_600_000L,
            isAnonymous = false,
            email = "husam770315173@gmail.com"
        )
        var publicFetchCalled = false
        val fakeTransport = Proxy.newProxyInstance(
            SupabaseTransport::class.java.classLoader,
            arrayOf(SupabaseTransport::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "isConfigured" -> true
                "ensureSession" -> TransportCallResult.Success(session)
                "fetchAccountStatus" -> TransportCallResult.Success(
                    ServerAccountStatus(
                        found = true,
                        profileId = UUID.randomUUID().toString(),
                        localUserId = UUID.randomUUID().toString(),
                        email = session.email,
                        accountStatus = "TRIAL",
                        canWrite = true,
                        plans = emptyList(),
                        serverNow = System.currentTimeMillis()
                    )
                )
                "fetchPublicPlansAndConfig" -> {
                    publicFetchCalled = true
                    TransportCallResult.Success(
                        SupabaseClient.parsePublicPlansAndConfigJson(
                            """[{"id":"p1","code":"IND-Y","name":"السنوية","billing_period":"YEARLY","price":10000,"currency":"YER","duration_days":365,"account_tier":"INDIVIDUAL","max_workers":1,"features":["تقارير","دعم"]}]""",
                            "[]"
                        )
                    )
                }
                "verifyAdminAccess" -> TransportCallResult.Success(false)
                else -> TransportCallResult.NotConfigured
            }
        } as SupabaseTransport

        SyncManager.ensureInitializedOffline(context)
        SyncManager.setTestHooks(testTransport = fakeTransport, isOnline = { true })

        val outcome = SyncManager.refreshStatusFromServerWithOutcome(context)
        assertTrue("Expected Success outcome, got $outcome", outcome is PlansRefreshOutcome.Success)
        assertTrue("Should fall back to fetchPublicPlansAndConfig", publicFetchCalled)
        assertEquals(1, (outcome as PlansRefreshOutcome.Success).plansCount)
        val cached = SyncDatabase.getInstance(context).syncDao().getPlansDirect()
        assertEquals("تقارير • دعم", cached.first().features)
    }

    @Test
    fun syncNowSurfacesRealArabicDatabaseErrorWhenBootstrapAndFallbacksFail() = runBlocking(Dispatchers.IO) {
        val session = SupabaseSession(
            accessToken = "tok",
            refreshToken = "ref",
            userId = UUID.randomUUID().toString(),
            expiresAtMs = System.currentTimeMillis() + 3_600_000L,
            isAnonymous = false,
            email = "husam770315173@gmail.com"
        )
        val fakeTransport = Proxy.newProxyInstance(
            SupabaseTransport::class.java.classLoader,
            arrayOf(SupabaseTransport::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "isConfigured" -> true
                "ensureSession" -> TransportCallResult.Success(session)
                "bootstrapOfflineAccount" -> TransportCallResult.HttpError(
                    404,
                    """{"code":"PGRST202","message":"Could not find the function public.bootstrap_offline_account in the schema cache"}""",
                    false
                )
                "fetchAccountStatus" -> TransportCallResult.HttpError(404, """{"code":"PGRST202"}""", false)
                "fetchOwnProfileFallback" -> TransportCallResult.HttpError(403, """{"code":"42501","message":"permission denied"}""", false)
                else -> TransportCallResult.NotConfigured
            }
        } as SupabaseTransport

        SyncManager.ensureInitializedOffline(context)
        SyncManager.setTestHooks(testTransport = fakeTransport, isOnline = { true })

        val result = SyncManager.syncNow(context)
        assertTrue("Expected RetryLater, got $result", result is SyncRunResult.RetryLater)
        val msg = (result as SyncRunResult.RetryLater).message
        assertTrue("Must mention missing bootstrap_offline_account: $msg", msg.contains("bootstrap_offline_account"))
        assertTrue("Must include deterministic SYNC-BOOT code: $msg", msg.contains("SYNC-BOOT-HTTP-404-PGRST202"))
    }
}
