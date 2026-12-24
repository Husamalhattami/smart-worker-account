package com.example

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.sync.SyncManager
import com.example.util.InMemoryMessageDeduplicationStore
import com.example.util.InviteReferralHelper
import com.example.util.MessageChannel
import com.example.util.MessageDeliveryStatus
import com.example.util.MessageDispatchOutcome
import com.example.util.MessageEventDispatcher
import com.example.util.MessageRenderResult
import com.example.util.MessageTemplateCatalog
import com.example.util.MessageTemplateId
import com.example.util.SubscriptionExpiryAction
import com.example.util.SubscriptionExpiryReminderCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class MessageTemplateAndReferralTest {

    @Test
    fun allRequestedTemplatesPreviewCleanlyWithChannelHeaderAndUnifiedSignature() {
        val requiredIds = listOf(
            // التسجيل والتحقق
            "OTP_ACTIVATION", "OTP_PASSWORD_RESET", "OTP_PHONE_VERIFICATION", "WELCOME",
            // الدعوات
            "REFERRAL_INVITATION", "REFERRAL_REGISTERED", "REFERRAL_REWARD_PENDING",
            "REFERRAL_REWARD_GRANTED", "REFERRAL_REWARD_REJECTED",
            // المكافآت
            "ADMIN_REWARD_DAYS", "ADMIN_REWARD_PLAN", "ADMIN_REWARD_POINTS",
            "ADMIN_REWARD_CUSTOM", "ADMIN_GRANT_NOTIFICATION",
            // الاشتراكات
            "SUBSCRIPTION_ACTIVATED", "SUBSCRIPTION_EXPIRING_3_DAYS",
            "SUBSCRIPTION_EXPIRED", "SUBSCRIPTION_RENEWED", "PAYMENT_FAILED",
            // الحساب والإدارة
            "ADMIN_NOTIFICATION", "NEW_DEVICE_LOGIN", "ACCOUNT_UPDATED",
            // المزامنة والنسخ الاحتياطي
            "SYNC_SUCCESS", "SYNC_FAILED", "BACKUP_CREATED",
            "BACKUP_RESTORED", "BACKUP_RESTORE_FAILED", "DEVICE_LINKED", "DEVICE_UNLINKED"
        )

        assertEquals(requiredIds.toSet(), MessageTemplateId.entries.map { it.name }.toSet())

        MessageTemplateId.entries.forEach { id ->
            val result = MessageTemplateCatalog.preview(id)
            assertTrue("Preview failed for $id: $result", result is MessageRenderResult.Success)
            val msg = (result as MessageRenderResult.Success).message
            assertTrue("Missing channel header for $id", msg.previewHeader.contains("القناة:"))
            assertTrue("Missing template ID in header for $id", msg.previewHeader.contains(id.name))
            assertTrue("Missing unified signature for $id", msg.body.endsWith(MessageTemplateCatalog.SIGNATURE))
            assertFalse(
                "Unresolved placeholder found in $id: ${msg.body}",
                MessageTemplateCatalog.containsUnresolvedPlaceholder(msg.body)
            )
            assertFalse(
                "Unresolved placeholder found in title of $id: ${msg.title}",
                MessageTemplateCatalog.containsUnresolvedPlaceholder(msg.title)
            )
        }
    }

    @Test
    fun missingOrPlaceholderVariablesAreStrictlyRejected() {
        val missingOtp = MessageTemplateCatalog.render(MessageTemplateId.OTP_ACTIVATION, emptyMap())
        assertTrue(missingOtp is MessageRenderResult.MissingVariables)
        assertEquals(listOf("OTP_CODE"), (missingOtp as MessageRenderResult.MissingVariables).missingKeys)

        val rawPlaceholder = MessageTemplateCatalog.render(
            MessageTemplateId.ADMIN_REWARD_DAYS,
            mapOf("DAYS" to "{DAYS}", "REASON" to "مكافأة")
        )
        assertTrue(rawPlaceholder is MessageRenderResult.MissingVariables)

        val optionalPlaceholder = MessageTemplateCatalog.render(
            MessageTemplateId.REFERRAL_INVITATION,
            mapOf("REFERRAL_CODE" to "SW-ABC123", "APP_LINK" to "{APP_LINK}")
        )
        assertTrue(optionalPlaceholder is MessageRenderResult.ValidationError)

        val badUrl = MessageTemplateCatalog.render(
            MessageTemplateId.REFERRAL_INVITATION,
            mapOf("REFERRAL_CODE" to "SW-ABC123", "APP_LINK" to "not-a-valid-url")
        )
        assertTrue(badUrl is MessageRenderResult.ValidationError)
    }

    @Test
    fun noFakeFallbackReferralCodeAndOwnCodeOwnershipEnforced() {
        assertEquals("", InviteReferralHelper.codeForUser(null))
        assertEquals("", InviteReferralHelper.codeForUser(""))
        assertEquals("", InviteReferralHelper.codeForUser("   "))
        assertEquals("", InviteReferralHelper.codeForUser("ab"))
        assertNotEquals("SW-000001", InviteReferralHelper.codeForUser(""))

        val userACode = InviteReferralHelper.codeForUser("user-alpha-123")
        val userBCode = InviteReferralHelper.codeForUser("user-beta-456")
        assertTrue(InviteReferralHelper.isOwnValidInviteCode(userACode, "user-alpha-123"))
        assertFalse(InviteReferralHelper.isOwnValidInviteCode(userBCode, "user-alpha-123"))
        assertFalse(InviteReferralHelper.isOwnValidInviteCode("SW-000001", ""))
        assertFalse(InviteReferralHelper.isOwnValidInviteCode("SW-000001", "user-alpha-123"))
    }

    @Test
    fun referralInvitationShareIntentIsStrictlyLocalAndOmitsMissingAppLink() {
        val myCode = InviteReferralHelper.codeForUser("worker-7890-xyz")

        // Without official app link yet: must NOT show fake link or {APP_LINK}
        val withoutLink = InviteReferralHelper.buildInvitationMessage(myCode, appLink = "")
        assertTrue(withoutLink is MessageRenderResult.Success)
        val bodyNoLink = (withoutLink as MessageRenderResult.Success).message.body
        assertTrue(bodyNoLink.contains(myCode))
        assertTrue(bodyNoLink.contains(MessageTemplateCatalog.SIGNATURE))
        assertFalse(bodyNoLink.contains("{APP_LINK}"))
        assertFalse(bodyNoLink.contains("رابط تحميل التطبيق:"))

        // With official app link configured later: includes exact link cleanly
        val officialLink = "https://example.com/smart-worker-app"
        val withLink = InviteReferralHelper.buildInvitationMessage(myCode, appLink = officialLink)
        assertTrue(withLink is MessageRenderResult.Success)
        val bodyWithLink = (withLink as MessageRenderResult.Success).message.body
        assertTrue(bodyWithLink.contains(officialLink))
        assertTrue(bodyWithLink.contains(myCode))
        assertEquals(MessageChannel.EXTERNAL_SHARE, withLink.message.channel)

        // Sharesheet intent is local ACTION_SEND text/plain (zero Gateway / zero SmsManager)
        val intent = InviteReferralHelper.buildLocalShareIntent(bodyNoLink)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals(bodyNoLink, intent.getStringExtra(Intent.EXTRA_TEXT))

        // Blank code must fail with clear Arabic message
        val blankCode = InviteReferralHelper.buildInvitationMessage("", appLink = officialLink)
        assertTrue(blankCode is MessageRenderResult.ValidationError)
        assertEquals(
            InviteReferralHelper.MISSING_REFERRAL_CODE_MESSAGE,
            (blankCode as MessageRenderResult.ValidationError).reason
        )
    }

    @Test
    fun rewardGuardsBlockPendingAndDuplicateAndValidatePhoneRejectsEmail() {
        val store = InMemoryMessageDeduplicationStore()
        val dispatcher = MessageEventDispatcher(store)

        // Pending / eligible / rejected / already granted must never dispatch
        assertFalse(dispatcher.canDispatchRewardGranted("PENDING", alreadyGranted = false))
        assertFalse(dispatcher.canDispatchRewardGranted("ELIGIBLE", alreadyGranted = false))
        assertFalse(dispatcher.canDispatchRewardGranted("REJECTED", alreadyGranted = false))
        assertFalse(dispatcher.canDispatchRewardGranted("GRANTED", alreadyGranted = true))
        assertTrue(dispatcher.canDispatchRewardGranted("GRANTED", alreadyGranted = false))

        // Email must NEVER be treated as a phone number for SMS
        assertFalse(MessageTemplateCatalog.validatePhoneForSms("user@example.com"))
        assertFalse(MessageTemplateCatalog.validatePhoneForSms("967770000000@phone.smartworker.app"))
        assertFalse(MessageTemplateCatalog.validatePhoneForSms(""))
        assertFalse(MessageTemplateCatalog.validatePhoneForSms("123"))
        assertTrue(MessageTemplateCatalog.validatePhoneForSms("+967770315173"))
        assertTrue(MessageTemplateCatalog.validatePhoneForSms("٧٧٠٣١٥١٧٣"))

        val blockedEmailSms = dispatcher.dispatchOnce(
            eventKey = "OTP:test-email",
            templateId = MessageTemplateId.OTP_PHONE_VERIFICATION,
            vars = mapOf("OTP_CODE" to "654321"),
            recipientPhoneForSms = "husam@example.com",
            deliver = { Result.success(Unit) }
        )
        assertTrue(blockedEmailSms is MessageDispatchOutcome.Blocked)

        // Pending reward dispatch is deferred
        val deferred = dispatcher.dispatchOnce(
            eventKey = "REF_REWARD:ref-1",
            templateId = MessageTemplateId.REFERRAL_REWARD_GRANTED,
            vars = mapOf("REWARD_SUMMARY" to "15 يوم", "REASON" to "دعوة"),
            isApprovedEvent = false,
            deliver = { Result.success(Unit) }
        )
        assertTrue(deferred is MessageDispatchOutcome.Deferred)

        // Approved grant dispatches once and skips duplicate
        var sendCount = 0
        val first = dispatcher.dispatchOnce(
            eventKey = "REF_REWARD:ref-1",
            templateId = MessageTemplateId.REFERRAL_REWARD_GRANTED,
            vars = mapOf("REWARD_SUMMARY" to "15 يوم", "REASON" to "دعوة"),
            isApprovedEvent = true,
            deliver = {
                sendCount++
                Result.success(Unit)
            }
        )
        val second = dispatcher.dispatchOnce(
            eventKey = "REF_REWARD:ref-1",
            templateId = MessageTemplateId.REFERRAL_REWARD_GRANTED,
            vars = mapOf("REWARD_SUMMARY" to "15 يوم", "REASON" to "دعوة"),
            isApprovedEvent = true,
            deliver = {
                sendCount++
                Result.success(Unit)
            }
        )
        assertTrue(first is MessageDispatchOutcome.Dispatched)
        assertTrue(second is MessageDispatchOutcome.SkippedDuplicate)
        assertEquals(1, sendCount)

        // Delivery failure is logged and sanitized (no OTP/token leak)
        val failed = dispatcher.dispatchOnce(
            eventKey = "OTP:fail-log-test",
            templateId = MessageTemplateId.OTP_ACTIVATION,
            vars = mapOf("OTP_CODE" to "987654"),
            recipientPhoneForSms = "+967770315173",
            deliver = { Result.failure(IllegalStateException("Gateway error with 987654 Bearer secretToken123")) }
        )
        assertTrue(failed is MessageDispatchOutcome.Failed)
        val logEntry = dispatcher.logs.last()
        assertEquals(MessageDeliveryStatus.FAILED, logEntry.status)
        assertFalse(logEntry.failureReason.contains("987654"))
        assertFalse(logEntry.failureReason.contains("secretToken123"))
    }

    @Test
    fun rewardSmsRetryRequiresAuthorizedSourceValidYemeniPhoneAndRemainingAttempts() {
        assertTrue(InviteReferralHelper.isValidYemeniSmsPhone("+967770315173"))
        assertFalse(InviteReferralHelper.isValidYemeniSmsPhone("٧٧٠٣١٥١٧٣")) // DB RPC requires canonical ASCII digits
        assertFalse(InviteReferralHelper.isValidYemeniSmsPhone("husam@example.com"))
        assertFalse(InviteReferralHelper.isValidYemeniSmsPhone("77031517"))
        assertFalse(InviteReferralHelper.isValidYemeniSmsPhone("00967770315173"))

        fun canRetry(status: String = "FAILED", authorized: Boolean = true, source: String = "SMART_WORKER_ACCOUNT",
                     phone: String = "+967770315173", attempts: Int = 0, max: Int = 3) =
            InviteReferralHelper.canRetrySms(status, authorized, source, phone, attempts, max)

        assertTrue(canRetry())
        assertFalse(canRetry(phone = "husam@example.com"))
        assertFalse(canRetry(phone = ""))
        assertFalse(canRetry(authorized = false))
        assertFalse(canRetry(source = "OTHER_APP"))
        assertFalse(canRetry(status = "RETRY"))
        assertFalse(canRetry(attempts = 3, max = 3))
        assertTrue(canRetry(max = 0))
    }

    @Test
    fun rewardSmsRetryUsesCurrentBeneficiaryPhoneWhenStoredRequestPhoneIsStale() {
        assertEquals(
            "+967770000001",
            InviteReferralHelper.resolveSmsRetryPhone(
                storedPhone = "user@example.com",
                rewardTarget = "INVITED",
                referrerPhone = "+967770000002",
                invitedPhone = "+967770000001"
            )
        )
        assertEquals(
            "770000002",
            InviteReferralHelper.resolveSmsRetryPhone(
                storedPhone = "not-a-phone",
                rewardTarget = "REFERRER",
                referrerPhone = "770000002",
                invitedPhone = "+967770000001"
            )
        )
        assertEquals(
            "",
            InviteReferralHelper.resolveSmsRetryPhone(
                storedPhone = "user@example.com",
                rewardTarget = "INVITED",
                referrerPhone = "",
                invitedPhone = "not-a-phone"
            )
        )
        assertEquals(
            "770000003",
            InviteReferralHelper.resolveSmsRetryPhone(
                storedPhone = "770000003",
                rewardTarget = "INVITED",
                referrerPhone = "+967770000002",
                invitedPhone = "+967770000001"
            )
        )
    }

    @Test
    fun rewardSmsQueueStatusDoesNotTreatSkippedRequestsAsQueued() {
        assertTrue(InviteReferralHelper.isRewardSmsRequestQueued("PENDING"))
        assertTrue(InviteReferralHelper.isRewardSmsRequestQueued("FAILED"))
        assertTrue(InviteReferralHelper.isRewardSmsRequestQueued("SENT"))
        assertFalse(InviteReferralHelper.isRewardSmsRequestQueued(""))
        assertFalse(InviteReferralHelper.isRewardSmsRequestQueued("SKIPPED_INVALID_PHONE"))
        assertFalse(InviteReferralHelper.isRewardSmsRequestQueued("SKIPPED_NO_PHONE"))
    }

    @Test
    fun pendingReferralCodeCanBeClearedAfterProfileBootstrapOrSignOut() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = context.getSharedPreferences("salary_app_prefs", android.content.Context.MODE_PRIVATE)
        prefs.edit().remove("pending_referred_by_code").commit()

        SyncManager.setPendingReferralCode(context, "sw-abcdef")
        assertEquals("SW-ABCDEF", SyncManager.getPendingReferralCode(context))

        SyncManager.setPendingReferralCode(context, null)
        assertEquals(null, SyncManager.getPendingReferralCode(context))
    }

    @Test
    fun subscriptionExpiryReminderDeduplicatesCancelsAndReschedulesOnRenewal() {
        val store = InMemoryMessageDeduplicationStore()
        val dispatcher = MessageEventDispatcher(store)
        val coordinator = SubscriptionExpiryReminderCoordinator(store)

        // Payment submission alone must never trigger activation/renewal
        assertFalse(dispatcher.canDispatchSubscriptionActive("ACTIVE", isPaymentSubmissionOnly = true))
        assertFalse(dispatcher.canDispatchSubscriptionActive("PENDING_PAYMENT", isPaymentSubmissionOnly = false))
        assertTrue(dispatcher.canDispatchSubscriptionActive("ACTIVE", isPaymentSubmissionOnly = false))

        val dayMs = SubscriptionExpiryReminderCoordinator.DAY_MS
        val now = 1_700_000_000_000L
        val expirySoon = now + (2L * dayMs) // 2 days left

        // 1) Fires 3-day warning once
        val a1 = coordinator.evaluate("acc-1", "ACTIVE", expirySoon, now)
        assertTrue(a1 is SubscriptionExpiryAction.SendExpiringIn3Days)
        assertEquals(2, (a1 as SubscriptionExpiryAction.SendExpiringIn3Days).daysLeft)
        coordinator.markSent(a1.eventKey, now)

        // 2) Same expiry date -> no duplicate
        val a2 = coordinator.evaluate("acc-1", "ACTIVE", expirySoon, now + 60_000L)
        assertTrue(a2 is SubscriptionExpiryAction.None)

        // 3) Subscription renewed (+30 days) -> cancels previous & reschedules
        val renewedExpiry = now + (30L * dayMs)
        val a3 = coordinator.evaluate("acc-1", "ACTIVE", renewedExpiry, now + 120_000L)
        assertTrue(a3 is SubscriptionExpiryAction.Reschedule)
        assertEquals(renewedExpiry - (3L * dayMs), (a3 as SubscriptionExpiryAction.Reschedule).newTriggerAtMs)

        // 4) When approaching renewed expiry (2 days before) -> sends ONCE for new cycle
        val nearRenewedNow = renewedExpiry - (2L * dayMs)
        val a4 = coordinator.evaluate("acc-1", "ACTIVE", renewedExpiry, nearRenewedNow)
        assertTrue(a4 is SubscriptionExpiryAction.SendExpiringIn3Days)
        coordinator.markSent((a4 as SubscriptionExpiryAction.SendExpiringIn3Days).eventKey, nearRenewedNow)
        assertTrue(coordinator.evaluate("acc-1", "ACTIVE", renewedExpiry, nearRenewedNow + 1000L) is SubscriptionExpiryAction.None)

        // 5) Account suspended -> cancels tracked reminder
        val a5 = coordinator.evaluate("acc-1", "SUSPENDED", renewedExpiry, nearRenewedNow + 2000L)
        assertTrue(a5 is SubscriptionExpiryAction.CancelPrevious)

        // 6) Subscription expired -> sends expired once
        val a6 = coordinator.evaluate("acc-1", "EXPIRED", expirySoon, now + (5L * dayMs))
        assertTrue(a6 is SubscriptionExpiryAction.SendExpired)
        coordinator.markSent((a6 as SubscriptionExpiryAction.SendExpired).eventKey, now + (5L * dayMs))
        assertTrue(coordinator.evaluate("acc-1", "EXPIRED", expirySoon, now + (6L * dayMs)) is SubscriptionExpiryAction.None)
    }

    @Test
    fun invitationSharingDoesNotReferenceSmsGatewayOrSmsManager() {
        val root = listOf(File("."), File(".."))
            .firstOrNull { File(it, "app/src/main/java/com/example/util/InviteReferralHelper.kt").exists() }
            ?: error("Could not locate project root")

        val inviteHelperCode = File(root, "app/src/main/java/com/example/util/InviteReferralHelper.kt").readText()
        assertFalse(inviteHelperCode.contains("SmsManager"))
        assertFalse(inviteHelperCode.contains("sendTextMessage"))
        assertFalse(inviteHelperCode.contains("reward_sms_requests"))
        assertFalse(inviteHelperCode.contains("SW-000001"))

        val gatewayCode = File(root, "supabase/functions/smart-sms-gateway/index.ts").readText()
        assertTrue(gatewayCode.contains("رمز التحقق الخاص بتطبيق حساب العامل الذكي هو:"))
    }
}
