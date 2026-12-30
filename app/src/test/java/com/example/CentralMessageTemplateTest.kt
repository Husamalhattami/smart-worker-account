package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.sync.SupabaseSession
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.util.InMemoryMessageDeduplicationStore
import com.example.util.MessageChannel
import com.example.util.MessageDeliveryStatus
import com.example.util.MessageDispatchOutcome
import com.example.util.MessageEventDispatcher
import com.example.util.MessageRenderResult
import com.example.util.MessageTemplateCatalog
import com.example.util.MessageTemplateId
import com.example.util.MessageTemplateRepository
import com.example.util.TemplateSource
import com.example.util.TemplateSyncResult
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class CentralMessageTemplateTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        MessageTemplateRepository.clearCache(context)
    }

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
        MessageTemplateRepository.clearCache(context)
    }

    private fun buildSampleTemplatesJson(otpBodyOverride: String? = null): String {
        val arr = JSONArray()
        MessageTemplateId.entries.forEach { id ->
            val body = when (id) {
                MessageTemplateId.OTP_ACTIVATION -> otpBodyOverride ?: "كود تفعيل الحساب: {OTP_CODE}\nصالح لمدة {EXPIRY_MINUTES} دقائق.\nلا تشارك الرمز."
                MessageTemplateId.OTP_PASSWORD_RESET -> "استعادة كلمة المرور\nالرمز: {OTP_CODE}"
                MessageTemplateId.OTP_PHONE_VERIFICATION -> "تأكيد رقم هاتفك\nالرمز: {OTP_CODE}"
                MessageTemplateId.WELCOME -> "أهلاً {USER_NAME} بك معنا"
                MessageTemplateId.REFERRAL_INVITATION -> "دعوة برمز {REFERRAL_CODE}\nالرابط: {APP_LINK}"
                else -> {
                    val reqParts = id.requiredVars.joinToString(" | ") { "$it: {$it}" }
                    val optParts = id.optionalVars.joinToString("\n") { "اختياري {$it}" }
                    listOf(reqParts, optParts).filter { it.isNotBlank() }.joinToString("\n")
                }
            }
            arr.put(
                JSONObject()
                    .put("template_key", id.name)
                    .put("channel", id.channel.name)
                    .put("title", "عنوان مركزي: ${id.name}")
                    .put("body", body)
                    .put("required_vars", JSONArray(id.requiredVars.toList()))
                    .put("optional_vars", JSONArray(id.optionalVars.toList()))
                    .put("is_active", true)
                    .put("version", 2)
            )
        }
        // Inactive template must be ignored
        arr.put(
            JSONObject()
                .put("template_key", "LEGACY_DISABLED")
                .put("channel", "SMS")
                .put("title", "معطل")
                .put("body", "لا يجب تحميله")
                .put("is_active", false)
        )
        // Unknown channel must be ignored (never coerced to SMS)
        arr.put(
            JSONObject()
                .put("template_key", "INVALID_CHANNEL_KEY")
                .put("channel", "CARRIER_PIGEON")
                .put("title", "قناة غير معروفة")
                .put("body", "لا يجب تحميله")
                .put("is_active", true)
        )
        return arr.toString()
    }

    @Test
    fun parsesAll29ActiveTemplatesAndIgnoresInactiveOrInvalidChannelRows() {
        val parsed = MessageTemplateCatalog.parseSupabaseTemplatesJson(buildSampleTemplatesJson())
        assertEquals(29, parsed.size)
        assertTrue(parsed.none { it.templateKey == "LEGACY_DISABLED" })
        assertTrue(parsed.none { it.templateKey == "INVALID_CHANNEL_KEY" })
        assertEquals(MessageTemplateId.entries.map { it.name }.toSet(), parsed.map { it.templateKey }.toSet())
    }

    @Test
    fun otpStrictRefusesHardcodedFallbackWhenCentralTemplateMissing() {
        assertEquals(0, MessageTemplateCatalog.loadedRemoteTemplatesCount())
        val result = MessageTemplateCatalog.renderOtpStrict(MessageTemplateId.OTP_ACTIVATION, "509504")
        assertTrue("Must refuse hardcoded OTP fallback, got: $result", result is MessageRenderResult.TemplateUnavailable)

        val dispatcher = MessageEventDispatcher(InMemoryMessageDeduplicationStore())
        var smsCalled = false
        val outcome = dispatcher.dispatchOnce(
            eventKey = "OTP:no-central",
            templateId = MessageTemplateId.OTP_ACTIVATION,
            vars = mapOf("OTP_CODE" to "509504"),
            recipientPhoneForSms = "+967770315173",
            targetChannel = MessageChannel.SMS,
            deliver = {
                smsCalled = true
                Result.success(Unit)
            }
        )
        assertTrue(outcome is MessageDispatchOutcome.Failed)
        assertFalse("SMS delivery must NOT execute without central OTP template", smsCalled)
    }

    @Test
    fun otpRendersVerbatimFromCentralTemplateWithoutAddingAppNameOrSignature() {
        val approvedDbTemplate = "سطر 1 مخصص من Supabase\nرمز التفعيل المعتمد هو: {OTP_CODE}\nسطر أخير كما هو في القاعدة."
        val count = MessageTemplateRepository.persistAndApplyRawJson(
            context = context,
            rawJson = buildSampleTemplatesJson(otpBodyOverride = approvedDbTemplate)
        )
        assertEquals(29, count)

        val rendered = MessageTemplateCatalog.renderOtpStrict(MessageTemplateId.OTP_ACTIVATION, "509504")
        assertTrue(rendered is MessageRenderResult.Success)
        val msg = (rendered as MessageRenderResult.Success).message

        val expectedExact = approvedDbTemplate.replace("{OTP_CODE}", "509504")
        assertEquals(expectedExact, msg.body)
        assertEquals(TemplateSource.SUPABASE_REMOTE, msg.templateSource)
        assertEquals("OTP_ACTIVATION", msg.templateKey)
        assertEquals(2, msg.templateVersion)
        assertFalse("Must NOT append local signature to central template", msg.body.contains(MessageTemplateCatalog.SIGNATURE))
        assertFalse("Must NOT prepend app name outside DB template", msg.body.startsWith("حساب العامل الذكي"))
    }

    @Test
    fun optionalLineIsDroppedWhenBlankAndConditionalBlockWorksCleanly() {
        val json = JSONArray().put(
            JSONObject()
                .put("template_key", "REFERRAL_REWARD_GRANTED")
                .put("channel", "IN_APP_AND_OPTIONAL_SMS")
                .put("title", "مكافأة")
                .put("body", "مبروك!\nالقيمة: {REWARD_SUMMARY}\nالسبب: {REASON}\nالمدة: {DURATION_LABEL}{{#EXPIRY_DATE}}\nصالحة حتى: {EXPIRY_DATE}{{/EXPIRY_DATE}}")
                .put("required_vars", JSONArray(listOf("REWARD_SUMMARY", "REASON")))
                .put("optional_vars", JSONArray(listOf("DURATION_LABEL", "EXPIRY_DATE")))
                .put("is_active", true)
        ).toString()

        MessageTemplateRepository.persistAndApplyRawJson(context, json)

        val withoutOptionals = MessageTemplateCatalog.render(
            MessageTemplateId.REFERRAL_REWARD_GRANTED,
            mapOf("REWARD_SUMMARY" to "15 يوم", "REASON" to "دعوة معتمدة")
        ) as MessageRenderResult.Success
        assertEquals("مبروك!\nالقيمة: 15 يوم\nالسبب: دعوة معتمدة", withoutOptionals.message.body)

        val withOptionals = MessageTemplateCatalog.render(
            MessageTemplateId.REFERRAL_REWARD_GRANTED,
            mapOf(
                "REWARD_SUMMARY" to "15 يوم",
                "REASON" to "دعوة معتمدة",
                "DURATION_LABEL" to "15 يومًا",
                "EXPIRY_DATE" to "2026/12/31"
            )
        ) as MessageRenderResult.Success
        assertEquals(
            "مبروك!\nالقيمة: 15 يوم\nالسبب: دعوة معتمدة\nالمدة: 15 يومًا\nصالحة حتى: 2026/12/31",
            withOptionals.message.body
        )
    }

    @Test
    fun channelEnforcementBlocksInAppAndExternalShareFromSmsGatewayAndRespectsOptionalSms() {
        MessageTemplateRepository.persistAndApplyRawJson(context, buildSampleTemplatesJson())
        val dispatcher = MessageEventDispatcher(InMemoryMessageDeduplicationStore())
        var sentCount = 0

        // 1) IN_APP template must NEVER be sent to SMS gateway
        val blockedInApp = dispatcher.dispatchOnce(
            eventKey = "CHAN:in-app-to-sms",
            templateId = MessageTemplateId.SYNC_SUCCESS,
            vars = mapOf("OPERATIONS_COUNT" to "5"),
            recipientPhoneForSms = "+967770315173",
            targetChannel = MessageChannel.SMS,
            deliver = { sentCount++; Result.success(Unit) }
        )
        assertTrue(blockedInApp is MessageDispatchOutcome.Blocked)
        assertEquals(MessageDeliveryStatus.BLOCKED_CHANNEL_MISMATCH, dispatcher.logs.last().status)

        // 2) EXTERNAL_SHARE template must NEVER be sent to SMS gateway
        val blockedShare = dispatcher.dispatchOnce(
            eventKey = "CHAN:share-to-sms",
            templateId = MessageTemplateId.REFERRAL_INVITATION,
            vars = mapOf("REFERRAL_CODE" to "SW-ABC123"),
            recipientPhoneForSms = "+967770315173",
            targetChannel = MessageChannel.SMS,
            deliver = { sentCount++; Result.success(Unit) }
        )
        assertTrue(blockedShare is MessageDispatchOutcome.Blocked)
        assertEquals(MessageDeliveryStatus.BLOCKED_CHANNEL_MISMATCH, dispatcher.logs.last().status)

        // 3) SMS-only template must NOT be dispatched as IN_APP notification
        val blockedSmsToInApp = dispatcher.dispatchOnce(
            eventKey = "CHAN:sms-to-in-app",
            templateId = MessageTemplateId.OTP_ACTIVATION,
            vars = mapOf("OTP_CODE" to "123456"),
            targetChannel = MessageChannel.IN_APP,
            deliver = { sentCount++; Result.success(Unit) }
        )
        assertTrue(blockedSmsToInApp is MessageDispatchOutcome.Blocked)

        // 4) IN_APP_AND_OPTIONAL_SMS blocked on SMS unless allowOptionalSms=true
        val blockedOptSms = dispatcher.dispatchOnce(
            eventKey = "CHAN:opt-sms-blocked",
            templateId = MessageTemplateId.REFERRAL_REWARD_GRANTED,
            vars = mapOf("REWARD_SUMMARY" to "15 يوم", "REASON" to "دعوة"),
            recipientPhoneForSms = "+967770315173",
            targetChannel = MessageChannel.SMS,
            allowOptionalSms = false,
            deliver = { sentCount++; Result.success(Unit) }
        )
        assertTrue(blockedOptSms is MessageDispatchOutcome.Blocked)

        val allowedOptSms = dispatcher.dispatchOnce(
            eventKey = "CHAN:opt-sms-allowed",
            templateId = MessageTemplateId.REFERRAL_REWARD_GRANTED,
            vars = mapOf("REWARD_SUMMARY" to "15 يوم", "REASON" to "دعوة"),
            recipientPhoneForSms = "+967770315173",
            targetChannel = MessageChannel.SMS,
            allowOptionalSms = true,
            deliver = { sentCount++; Result.success(Unit) }
        )
        assertTrue(allowedOptSms is MessageDispatchOutcome.Dispatched)

        // 5) IN_APP_AND_SMS allows both IN_APP and SMS
        val allowedBothInApp = dispatcher.dispatchOnce(
            eventKey = "CHAN:both-in-app",
            templateId = MessageTemplateId.SUBSCRIPTION_ACTIVATED,
            vars = mapOf("PLAN_NAME" to "الاحترافية"),
            targetChannel = MessageChannel.IN_APP,
            deliver = { sentCount++; Result.success(Unit) }
        )
        val allowedBothSms = dispatcher.dispatchOnce(
            eventKey = "CHAN:both-sms",
            templateId = MessageTemplateId.SUBSCRIPTION_ACTIVATED,
            vars = mapOf("PLAN_NAME" to "الاحترافية"),
            recipientPhoneForSms = "+967770315173",
            targetChannel = MessageChannel.SMS,
            deliver = { sentCount++; Result.success(Unit) }
        )
        assertTrue(allowedBothInApp is MessageDispatchOutcome.Dispatched)
        assertTrue(allowedBothSms is MessageDispatchOutcome.Dispatched)
        assertEquals(3, sentCount)
    }

    @Test
    fun repositoryRefreshesTemplatesDynamicallyCachesAndReports42501Clearly() = runTest {
        var fetchCalls = 0
        var payloadToReturn: TransportCallResult<String> = TransportCallResult.Success(
            buildSampleTemplatesJson(otpBodyOverride = "نسخة 1: {OTP_CODE}")
        )
        val sentOtpKeys = mutableListOf<String>()

        SyncManager.setTestHooks(
            testTransport = object : FakeSupabaseTransport() {
                override fun isConfigured(): Boolean = true
                override suspend fun fetchMessageTemplates(
                    context: Context,
                    session: SupabaseSession?
                ): TransportCallResult<String> {
                    fetchCalls++
                    return payloadToReturn
                }

                override suspend fun sendPhoneOtp(
                    context: Context,
                    phoneE164: String,
                    createUser: Boolean,
                    templateKey: String
                ): TransportCallResult<Boolean> {
                    sentOtpKeys.add(templateKey)
                    return TransportCallResult.Success(true)
                }
            },
            isOnline = { true }
        )

        val t0 = 1_700_000_000_000L
        val firstSync = MessageTemplateRepository.refreshTemplates(context, nowMs = t0)
        assertTrue(firstSync is TemplateSyncResult.Updated)
        assertEquals(29, (firstSync as TemplateSyncResult.Updated).count)
        assertEquals("نسخة 1: 112233", (MessageTemplateCatalog.renderOtpStrict(MessageTemplateId.OTP_ACTIVATION, "112233") as MessageRenderResult.Success).message.body)

        // Within TTL: uses cache without calling Supabase again
        val cachedSync = MessageTemplateRepository.refreshTemplates(context, nowMs = t0 + 60_000L)
        assertTrue(cachedSync is TemplateSyncResult.FreshCache)
        assertEquals(1, fetchCalls)

        // Simulate memory clear (app restart) -> restores from SharedPreferences cache
        MessageTemplateCatalog.clearRemoteTemplates()
        assertEquals(29, MessageTemplateRepository.initialize(context))
        assertEquals(TemplateSource.SUPABASE_CACHE, MessageTemplateCatalog.currentSource())
        assertEquals("نسخة 1: 445566", (MessageTemplateCatalog.renderOtpStrict(MessageTemplateId.OTP_ACTIVATION, "445566") as MessageRenderResult.Success).message.body)

        // Template updated in Supabase -> forceRefresh picks it up without app update
        payloadToReturn = TransportCallResult.Success(
            buildSampleTemplatesJson(otpBodyOverride = "نسخة محدثة 2: {OTP_CODE}")
        )
        val secondSync = MessageTemplateRepository.refreshTemplates(context, forceRefresh = true, nowMs = t0 + 120_000L)
        assertTrue(secondSync is TemplateSyncResult.Updated)
        assertEquals(2, fetchCalls)
        assertEquals("نسخة محدثة 2: 778899", (MessageTemplateCatalog.renderOtpStrict(MessageTemplateId.OTP_ACTIVATION, "778899") as MessageRenderResult.Success).message.body)

        // Verify exact template_key passed by SyncManager for signup and password reset
        SyncManager.sendPhoneSignupOtp(context, "+967770315173")
        SyncManager.sendPhonePasswordResetOtp(context, "+967770315173")
        assertEquals(listOf("OTP_ACTIVATION", "OTP_PASSWORD_RESET"), sentOtpKeys)

        // Verify clear actionable message when anon SELECT grant is missing (HTTP 401 / 42501)
        payloadToReturn = TransportCallResult.HttpError(
            401,
            """{"code":"42501","message":"permission denied for table message_templates"}""",
            false
        )
        val permErr = MessageTemplateRepository.refreshTemplates(context, forceRefresh = true, nowMs = t0 + 180_000L)
        assertTrue(permErr is TemplateSyncResult.Error)
        assertTrue((permErr as TemplateSyncResult.Error).message.contains("20261229_message_templates_central_access.sql"))
    }

    @Test
    fun smartSmsGatewayUsesOnlyCentralTemplatesAndForwardsVerbatimWithoutOtpOrAppFields() {
        val root = listOf(File("."), File(".."))
            .firstOrNull { File(it, "supabase/functions/smart-sms-gateway/index.ts").exists() }
            ?: error("Could not locate project root")
        val code = File(root, "supabase/functions/smart-sms-gateway/index.ts").readText()

        assertFalse("Legacy hardcoded OTP message must be gone", code.contains("رمز التحقق الخاص بتطبيق حساب العامل الذكي هو:"))
        assertFalse("Must not contain second hardcoded OTP phrase", code.contains("يرجى عدم مشاركة هذا الرمز مع أي شخص حفاظًا على أمان حسابك."))
        assertTrue(code.contains("/rest/v1/message_templates"))
        assertTrue(code.contains("OTP_ACTIVATION"))
        assertTrue(code.contains("OTP_PASSWORD_RESET"))
        assertTrue(code.contains("OTP_PHONE_VERIFICATION"))
        assertTrue(code.contains("CHANNEL_NOT_ALLOWED_FOR_SMS"))
        assertTrue(code.contains("TEMPLATE_UNRESOLVED_PLACEHOLDER"))
        assertTrue(code.contains("TEMPLATE_NOT_FOUND"))
        assertTrue(code.contains("preserve_message: true"))
        assertTrue(code.contains("raw_message: true"))
        assertTrue(code.contains("skip_template: true"))

        // Outgoing SMS gateway payload must NOT send raw `otp` or `app` fields that let the gateway rewrite the text
        val gatewayPayloadSection = code.substringAfter("await fetch(gatewayUrl").substringBefore("if (!smsResp.ok)")
        assertFalse("Gateway payload must not pass standalone otp field", Regex("""\botp\s*[,:]""").containsMatchIn(gatewayPayloadSection))
        assertFalse("Gateway payload must not pass app name field", gatewayPayloadSection.contains("app:"))
    }
}
