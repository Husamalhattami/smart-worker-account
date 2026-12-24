package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import com.example.backup.CloudBackupStatus
import com.example.sync.*
import com.example.ui.AccountSyncDialog
import com.example.ui.AdminDashboardDialog
import com.example.ui.AppColors
import com.example.ui.LocalAppColors
import com.example.ui.theme.AppDarkColorScheme
import com.example.ui.theme.AppLightColorScheme
import com.example.ui.theme.DarkSlateBackground
import com.example.ui.theme.DarkSlateSurface
import com.example.ui.theme.MyApplicationTheme
import com.example.util.InviteReferralHelper
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComprehensiveAuditAndRedesignTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
    }

    private val darkAppColors = AppColors(
        bg = DarkSlateBackground,
        surface = DarkSlateSurface,
        text = Color(0xFFF8FAFC),
        textSub = Color(0xFFCBD5E1),
        textMuted = Color(0xFF94A3B8),
        border = Color(0xFF475569).copy(alpha = 0.55f)
    )

    @Test
    fun darkAndLightColorSchemesHaveCompleteHighContrastRoles() {
        assertNotEquals(AppDarkColorScheme.surface, AppDarkColorScheme.surfaceVariant)
        assertNotEquals(AppDarkColorScheme.surface, AppDarkColorScheme.outline)
        assertNotEquals(AppDarkColorScheme.background, AppDarkColorScheme.onBackground)
        assertNotEquals(AppDarkColorScheme.surfaceContainer, AppDarkColorScheme.surfaceContainerHighest)

        assertNotEquals(AppLightColorScheme.surface, AppLightColorScheme.surfaceVariant)
        assertNotEquals(AppLightColorScheme.surface, AppLightColorScheme.outline)
        assertNotEquals(AppLightColorScheme.background, AppLightColorScheme.onBackground)
        assertNotEquals(AppLightColorScheme.surface, AppDarkColorScheme.surface)
    }

    @Test
    fun sanitizeRealEmailFiltersSyntheticPhoneAliases() {
        assertEquals("", InviteReferralHelper.sanitizeRealEmail("967770123456@phone.smartworker.app"))
        assertEquals("", InviteReferralHelper.sanitizeRealEmail("967770123456@smartworker.local"))
        assertEquals("", InviteReferralHelper.sanitizeRealEmail("  "))
        assertEquals("owner@example.com", InviteReferralHelper.sanitizeRealEmail("owner@example.com"))
    }

    @Test
    fun retryEligibilityStrictlyBlocksProcessingSendingUnauthorizedWrongSourceAndExhausted() {
        val src = InviteReferralHelper.SOURCE_APP_SMART_WORKER
        val validPhone = "+967770315173"
        // Allowed ONLY when FAILED + authorized + approved source + valid Yemeni phone + under max_retries
        assertTrue(InviteReferralHelper.canRetrySms("FAILED", true, src, validPhone, 0, 3))
        assertTrue(InviteReferralHelper.canRetrySms("FAILED", true, src, validPhone, 2, 3))

        // Strictly blocked in all other states
        assertFalse(InviteReferralHelper.canRetrySms("PROCESSING", true, src, validPhone, 0, 3))
        assertFalse(InviteReferralHelper.canRetrySms("SENDING", true, src, validPhone, 0, 3))
        assertFalse(InviteReferralHelper.canRetrySms("SENT", true, src, validPhone, 0, 3))
        assertFalse(InviteReferralHelper.canRetrySms("PENDING", true, src, validPhone, 0, 3))
        assertFalse(InviteReferralHelper.canRetrySms("RETRY", true, src, validPhone, 1, 3))
        assertFalse(InviteReferralHelper.canRetrySms("REJECTED", true, src, validPhone, 0, 3))
        assertFalse(InviteReferralHelper.canRetrySms("CANCELLED", true, src, validPhone, 0, 3))

        // Strictly blocked if unauthorized, wrong source_app, invalid phone, or max retries reached
        assertFalse(InviteReferralHelper.canRetrySms("FAILED", false, src, validPhone, 0, 3))
        assertFalse(InviteReferralHelper.canRetrySms("FAILED", true, "OTHER_APP", validPhone, 0, 3))
        assertFalse(InviteReferralHelper.canRetrySms("FAILED", true, "", validPhone, 0, 3))
        assertFalse(InviteReferralHelper.canRetrySms("FAILED", true, src, "user@example.com", 0, 3))
        assertFalse(InviteReferralHelper.canRetrySms("FAILED", true, src, validPhone, 3, 3))
    }

    @Test
    fun parseAdminSnapshotParsesUnifiedRewardSmsGatewaySchemaAndFailClosedAuthDefault() {
        val payload = JSONObject()
            .put("referrals", JSONArray().put(
                JSONObject()
                    .put("id", "ref-uuid-1")
                    .put("referrer_profile_id", "u-ref")
                    .put("invited_profile_id", "u-inv")
                    .put("invite_code", "SW-112233")
                    .put("status", "GRANTED")
                    .put("reward_type", "PLAN")
                    .put("reward_value", "باقة التميز (15 يوم)")
                    .put("reward_days", 15)
                    .put("reward_plan_name", "باقة التميز")
                    .put("reward_target", "INVITED")
                    .put("sms_request_id", "sms-uuid-1")
                    .put("sms_request_key", "reward-ref-ref-uuid-1")
                    .put("sms_status", "SENDING")
                    .put("sms_recipient_phone", "+967771112233")
                    .put("sms_is_authorized", true)
                    .put("sms_source_app", "SMART_WORKER_ACCOUNT")
                    .put("sms_retry_count", 1)
                    .put("sms_max_retries", 3)
                    .put("sms_gateway_id", "gw-ye-01")
                    .put("sms_sim_info", "SIM1-YM")
                    .put("sms_external_message_id", "ext-778")
            ))
            .put("reward_sms_requests", JSONArray()
                .put(
                    JSONObject()
                        .put("id", "sms-uuid-1")
                        .put("request_id", "reward-ref-ref-uuid-1")
                        .put("phone", "+967771112233")
                        .put("recipient_name", "أحمد")
                        .put("reward_type", "PLAN")
                        .put("reward_value", "باقة التميز (15 يوم)")
                        .put("reward_reason", "مكافأة دعوة")
                        .put("reward_details", JSONObject().put("reward_days", 15))
                        .put("message", "مبروك")
                        .put("source_app", "SMART_WORKER_ACCOUNT")
                        .put("is_authorized", true)
                        .put("status", "SENDING")
                        .put("retry_count", 1)
                        .put("max_retries", 3)
                        .put("error_message", "")
                        .put("external_message_id", "ext-778")
                        .put("gateway_id", "gw-ye-01")
                        .put("sim_info", "SIM1-YM")
                        .put("referral_id", "ref-uuid-1")
                        .put("beneficiary_profile_id", "u-inv")
                        .put("requested_by", "admin-uid")
                )
                .put(
                    // Missing is_authorized must default to false (fail-closed!)
                    JSONObject()
                        .put("id", "sms-uuid-unauth")
                        .put("request_id", "unauth-1")
                        .put("phone", "+967770000000")
                        .put("message", "غير مصرح")
                        .put("source_app", "SMART_WORKER_ACCOUNT")
                        .put("status", "FAILED")
                )
            )

        val snap = SupabaseClient.parseAdminSnapshot(payload)
        assertEquals(1, snap.referrals.size)
        val ref = snap.referrals.first()
        assertEquals("reward-ref-ref-uuid-1", ref.smsRequestKey)
        assertTrue(ref.smsIsAuthorized)
        assertEquals("SMART_WORKER_ACCOUNT", ref.smsSourceApp)
        assertEquals("SENDING", ref.smsStatus)
        assertEquals(1, ref.smsAttempts)
        assertEquals(3, ref.smsMaxRetries)
        assertEquals("gw-ye-01", ref.smsGatewayId)
        assertEquals("SIM1-YM", ref.smsSimInfo)

        assertEquals(2, snap.rewardSmsRequests.size)
        val req1 = snap.rewardSmsRequests[0]
        assertEquals("reward-ref-ref-uuid-1", req1.requestId)
        assertEquals("+967771112233", req1.phone)
        assertEquals("أحمد", req1.recipientName)
        assertTrue(req1.isAuthorized)
        assertEquals("gw-ye-01", req1.gatewayId)
        assertEquals("SIM1-YM", req1.simInfo)

        val reqUnauth = snap.rewardSmsRequests[1]
        assertFalse("Missing is_authorized must fail closed to false", reqUnauth.isAuthorized)
    }

    @Test
    fun accountSyncDialogShowsManualReferralPolicyWithoutFixed30DaysAndConfirmsRestore() {
        var restoreCalls = 0
        val account = LocalAccountEntity(
            localUserId = "abcdef123456",
            deviceId = "dev-99887766",
            displayName = "حسام",
            email = "967770123456@phone.smartworker.app",
            phone = "+967770123456",
            contactInfo = "967770123456@phone.smartworker.app",
            accountStatus = AccountStatus.ACTIVE,
            isAuthenticatedUser = true,
            accountLinked = true,
            trialStartedAt = System.currentTimeMillis() - 3 * 86_400_000L,
            accessUntil = System.currentTimeMillis() + 20 * 86_400_000L,
            appVersion = "1.0",
            createdAt = System.currentTimeMillis() - 3 * 86_400_000L
        )
        val backupStatus = CloudBackupStatus(
            lastBackupAtMs = System.currentTimeMillis() - 3_600_000L,
            status = "SUCCESS"
        )

        composeRule.setContent {
            MyApplicationTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalAppColors provides darkAppColors,
                    LocalLayoutDirection provides LayoutDirection.Rtl
                ) {
                    AccountSyncDialog(
                        account = account,
                        pendingCount = 2,
                        isSyncing = false,
                        onSyncNow = {},
                        onSaveProfile = { _, _ -> },
                        cloudBackupStatus = backupStatus,
                        onRestoreCloudBackup = { restoreCalls++ },
                        onDismiss = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("account_sync_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("sync_queue", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(".json.gz", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("@phone.smartworker.app", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("cloud_profile_contact_input").assertDoesNotExist()

        composeRule.onNodeWithTag("sync_backup_guide_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("المزامنة السحابية:", substring = true).assertIsDisplayed()

        // Manual review policy shown — NO fixed +30 days reward text
        composeRule.onNodeWithTag("user_invite_code_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("+30 يوم", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(InviteReferralHelper.REWARD_VALUE_LABEL, substring = true).assertIsDisplayed()

        // Restore requires confirmation before invoking callback
        composeRule.onNodeWithTag("restore_cloud_backup_storage_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, restoreCalls)
        composeRule.onNodeWithTag("confirm_cloud_restore_dialog_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, restoreCalls)
    }

    @Test
    fun adminDashboardSupportsManualReferralRewardsSmsRetryGuardsAndUserReferralsModal() {
        SyncManager.setTestHooks(isOnline = { true })
        val grantedRequests = mutableListOf<GrantReferralRewardRequest>()
        val retriedSmsIds = mutableListOf<String>()
        val nowMs = System.currentTimeMillis()

        val referrer = AdminUserDto(
            id = "ref-1",
            localUserId = "ABCDEF123456",
            displayName = "أحمد الداعي",
            email = "967771112233@phone.smartworker.app",
            phone = "+967771112233",
            accountStatus = AccountStatus.ACTIVE,
            createdAtMs = nowMs - 20 * 86_400_000L,
            accessUntilMs = nowMs + 30 * 86_400_000L,
            latestPlanName = "باقة التميز"
        )
        val inviteCode = InviteReferralHelper.codeForUser(referrer.localUserId)
        val invitedPending = AdminUserDto(
            id = "inv-1",
            localUserId = "ZZZ999888",
            displayName = "خالد المدعو [ref:$inviteCode]",
            email = "khaled@example.com",
            phone = "+967772223344",
            accountStatus = AccountStatus.ACTIVE,
            accountTier = AccountTier.ENTERPRISE,
            createdAtMs = nowMs - 5 * 86_400_000L,
            accessUntilMs = nowMs + 25 * 86_400_000L,
            latestPlanName = "باقة المؤسسات"
        )
        val invitedGrantedFailedSms = AdminReferralDto(
            id = "srv-ref-2",
            referrerProfileId = referrer.id,
            referrerName = "أحمد الداعي",
            referrerPhone = "+967771112233",
            invitedProfileId = "inv-2",
            invitedName = "علي الممنوح",
            invitedPhone = "+967773334455",
            invitedStatus = AccountStatus.ACTIVE,
            invitedTier = AccountTier.INDIVIDUAL,
            invitedPlanName = "الباقة الشهرية",
            invitedCreatedAtMs = nowMs - 10 * 86_400_000L,
            invitedAccessUntilMs = nowMs + 12 * 86_400_000L,
            inviteCode = inviteCode,
            status = InviteReferralHelper.ReferralStatus.GRANTED,
            rewardType = InviteReferralHelper.RewardType.POINTS,
            rewardValue = "50 نقطة",
            pointsGranted = 50,
            rewardTarget = InviteReferralHelper.RewardTarget.REFERRER,
            beneficiaryProfileId = referrer.id,
            beneficiaryName = "أحمد الداعي",
            rewardReason = "مكافأة نقاط معتمدة",
            rewardedAtMs = nowMs - 86_400_000L,
            smsRequestId = "sms-req-2",
            smsRequestKey = "reward-ref-srv-ref-2",
            smsStatus = InviteReferralHelper.SmsRequestStatus.FAILED,
            smsRecipientPhone = "+967771112233",
            smsIsAuthorized = true,
            smsSourceApp = InviteReferralHelper.SOURCE_APP_SMART_WORKER,
            smsAttempts = 1,
            smsMaxRetries = 3,
            smsLastError = "GATEWAY_TIMEOUT"
        )
        val invitedGrantedUnauthorizedSms = AdminReferralDto(
            id = "srv-ref-3",
            referrerProfileId = referrer.id,
            referrerName = "أحمد الداعي",
            referrerPhone = "+967771112233",
            invitedProfileId = "inv-3",
            invitedName = "سعيد غير مصرح",
            inviteCode = inviteCode,
            status = InviteReferralHelper.ReferralStatus.GRANTED,
            rewardType = InviteReferralHelper.RewardType.OTHER,
            rewardValue = "قسيمة خاصة",
            rewardTarget = InviteReferralHelper.RewardTarget.REFERRER,
            rewardReason = "مكافأة خاصة",
            smsRequestId = "sms-req-unauth",
            smsRequestKey = "reward-ref-srv-ref-3",
            smsStatus = InviteReferralHelper.SmsRequestStatus.FAILED,
            smsRecipientPhone = "+967771112233",
            smsIsAuthorized = false,
            smsSourceApp = InviteReferralHelper.SOURCE_APP_SMART_WORKER,
            smsAttempts = 0,
            smsMaxRetries = 3,
            smsLastError = "UNAUTHORIZED"
        )
        val invitedGrantedSendingSms = AdminReferralDto(
            id = "srv-ref-4",
            referrerProfileId = referrer.id,
            referrerName = "أحمد الداعي",
            referrerPhone = "+967771112233",
            invitedProfileId = "inv-4",
            invitedName = "ياسر قيد الإرسال",
            inviteCode = inviteCode,
            status = InviteReferralHelper.ReferralStatus.GRANTED,
            rewardType = InviteReferralHelper.RewardType.DAYS,
            rewardDays = 7,
            rewardTarget = InviteReferralHelper.RewardTarget.REFERRER,
            rewardReason = "أيام إضافية",
            smsRequestId = "sms-req-sending",
            smsRequestKey = "reward-ref-srv-ref-4",
            smsStatus = InviteReferralHelper.SmsRequestStatus.SENDING,
            smsRecipientPhone = "+967771112233",
            smsIsAuthorized = true,
            smsSourceApp = InviteReferralHelper.SOURCE_APP_SMART_WORKER,
            smsAttempts = 1,
            smsMaxRetries = 3
        )
        val adminAccount = LocalAccountEntity(
            localUserId = "admin-local",
            deviceId = "admin-dev",
            isAuthenticatedUser = true,
            isAdmin = true,
            accountStatus = AccountStatus.ACTIVE,
            appVersion = "1.0",
            createdAt = nowMs - 30 * 86_400_000L,
            trialStartedAt = nowMs - 30 * 86_400_000L,
            accessUntil = nowMs + 30 * 86_400_000L
        )
        val worker = AdminWorkerAccountDto(
            id = "w-1",
            userId = "ref-1",
            ownerDisplayName = "أحمد الداعي",
            ownerEmail = "967771112233@phone.smartworker.app",
            ownerPhone = "+967771112233",
            employeeName = "سالم العامل",
            monthlySalary = 120000.0,
            currency = "ريال يمني"
        )
        val plan = AdminPlanDto(
            id = "11111111-1111-1111-1111-111111111111",
            code = "PRO_MONTH",
            name = "باقة التميز",
            description = "باقة شهرية",
            billingPeriod = "MONTHLY",
            price = 5000.0,
            currency = "YER",
            durationDays = 30,
            discountPercent = 0.0,
            isActive = true
        )
        val snapshot = AdminDashboardSnapshot(
            users = listOf(referrer, invitedPending),
            plans = listOf(plan),
            referrals = listOf(invitedGrantedFailedSms, invitedGrantedUnauthorizedSms, invitedGrantedSendingSms),
            workerAccounts = listOf(worker)
        )

        composeRule.setContent {
            MyApplicationTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalAppColors provides darkAppColors,
                    LocalLayoutDirection provides LayoutDirection.Rtl
                ) {
                    AdminDashboardDialog(
                        account = adminAccount,
                        snapshot = snapshot,
                        isLoading = false,
                        errorMessage = null,
                        isOfflineError = false,
                        onRefresh = {},
                        onUpdateUserAccess = { _, _, _, _, _, _, _, _ -> },
                        onManualActivate = { _, _, _, _, _ -> },
                        onManagePlan = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                        onUpdateTrialConfig = { _, _, _, _, _, _, _, _, _ -> },
                        onReviewPayment = { _, _, _, _, _, _ -> },
                        onGrantReferralReward = { req, onOk ->
                            grantedRequests.add(req)
                            onOk()
                        },
                        onRetryRewardSms = { smsId, _, onOk ->
                            retriedSmsIds.add(smsId)
                            onOk()
                        },
                        onDismiss = {}
                    )
                }
            }
        }

        // 1. Open Referrals tab and verify manual review policy + NO fixed +30 days button
        composeRule.onNodeWithTag("admin_tabs_row")
            .performScrollToNode(hasTestTag("admin_tab_referrals"))
        composeRule.onNodeWithTag("admin_tab_referrals").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_referral_policy_card").assertIsDisplayed()
        composeRule.onNodeWithText("منح +30 يوم", substring = true).assertDoesNotExist()

        // 2. Grant manual POINTS reward to INVITED user via modal
        composeRule.onNodeWithTag("admin_referrals_list")
            .performScrollToNode(hasTestTag("admin_grant_referral_btn_inv-1"))
        composeRule.onNodeWithTag("admin_grant_referral_btn_inv-1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_grant_reward_modal").assertIsDisplayed()
        composeRule.onNodeWithTag("reward_target_chip_invited").performScrollTo().performClick()
        composeRule.onNodeWithTag("reward_type_chip_points").performScrollTo().performClick()
        composeRule.onNodeWithTag("reward_points_input").performScrollTo().performTextInput("150")
        composeRule.onNodeWithTag("reward_reason_input").performScrollTo().performTextInput("مكافأة تجريبية للمدعو")
        composeRule.onNodeWithTag("admin_confirm_grant_reward_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(1, grantedRequests.size)
        val captured = grantedRequests.first()
        assertEquals("inv-1", captured.invitedProfileId)
        assertEquals(InviteReferralHelper.RewardType.POINTS, captured.rewardType)
        assertEquals(InviteReferralHelper.RewardTarget.INVITED, captured.rewardTarget)
        assertEquals(150, captured.rewardPoints)
        assertEquals("مكافأة تجريبية للمدعو", captured.reason)
        assertTrue(captured.queueSms)

        // After granting, grant button disappears and granted badge is shown (no duplicate reward!)
        composeRule.onNodeWithTag("admin_grant_referral_btn_inv-1").assertDoesNotExist()
        composeRule.onNodeWithTag("admin_referrals_list")
            .performScrollToNode(hasTestTag("admin_referral_granted_badge_inv-1"))
        composeRule.onNodeWithTag("admin_referral_granted_badge_inv-1").assertExists()

        // 3. Authorized FAILED SMS shows retry button and NEVER re-grants reward
        composeRule.onNodeWithTag("admin_referrals_list")
            .performScrollToNode(hasTestTag("admin_retry_sms_btn_sms-req-2"))
        composeRule.onNodeWithTag("admin_referral_sms_badge_inv-2").assertExists()
        composeRule.onNodeWithTag("admin_retry_sms_btn_sms-req-2").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("sms-req-2"), retriedSmsIds)
        assertEquals(1, grantedRequests.size)

        // 4. Unauthorized FAILED SMS and SENDING SMS must NEVER expose retry button
        composeRule.onNodeWithTag("admin_referrals_list")
            .performScrollToNode(hasTestTag("admin_referral_card_inv-3"))
        composeRule.onNodeWithTag("admin_retry_sms_btn_sms-req-unauth").assertDoesNotExist()
        composeRule.onNodeWithTag("admin_sms_unauthorized_note_inv-3").assertExists()
        composeRule.onNodeWithTag("admin_referrals_list")
            .performScrollToNode(hasTestTag("admin_referral_card_inv-4"))
        composeRule.onNodeWithTag("admin_retry_sms_btn_sms-req-sending").assertDoesNotExist()

        // 5. Open referrer invites drill-down modal and verify invitee details
        composeRule.onNodeWithTag("admin_referrals_list")
            .performScrollToNode(hasTestTag("admin_view_referrer_invites_inv-1"))
        composeRule.onNodeWithTag("admin_view_referrer_invites_inv-1").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_user_referrals_modal").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_user_referrals_list")
            .performScrollToNode(hasTestTag("admin_user_referral_item_inv-1"))
        composeRule.onNode(
            hasText("باقة المؤسسات", substring = true) and hasAnyAncestor(hasTestTag("admin_user_referrals_modal"))
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("admin_user_referrals_close_button").performClick()
        composeRule.waitForIdle()

        // 6. Verify Worker Accounts tab filters synthetic email
        composeRule.onNodeWithTag("admin_tabs_row")
            .performScrollToNode(hasTestTag("admin_tab_worker_accounts"))
        composeRule.onNodeWithTag("admin_tab_worker_accounts").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_worker_accounts_list")
            .performScrollToNode(hasTestTag("admin_worker_card_w-1"))
        composeRule.onNodeWithText("@phone.smartworker.app", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("صاحب الحساب: أحمد الداعي", substring = true).assertExists()
    }

    @Test
    fun referralsSqlUpgradeEnforcesUnifiedGatewaySchemaMigrationAuthAndPermissions() {
        val candidates = listOf(
            File("supabase/audit_and_referrals_upgrade.sql"),
            File("../supabase/audit_and_referrals_upgrade.sql")
        )
        val sqlFile = candidates.firstOrNull { it.exists() }
            ?: error("Missing supabase/audit_and_referrals_upgrade.sql")
        val sql = sqlFile.readText()

        // 1. Unified public.reward_sms_requests columns + audit links
        val requiredColumns = listOf(
            "request_id", "phone", "recipient_name", "reward_type", "reward_value",
            "reward_reason", "reward_details", "message", "source_app", "is_authorized",
            "status", "retry_count", "max_retries", "next_retry_at", "error_message",
            "external_message_id", "gateway_id", "sim_info", "sent_at", "created_at",
            "updated_at", "referral_id", "beneficiary_profile_id", "requested_by"
        )
        requiredColumns.forEach { col ->
            assertTrue("Missing unified column '$col' in reward_sms_requests", sql.contains(col))
        }

        // 2. Non-destructive schema migration (ALTER TABLE + legacy column backfill)
        assertTrue(sql.contains("ALTER TABLE public.reward_sms_requests"))
        assertTrue(sql.contains("ADD COLUMN IF NOT EXISTS request_id"))
        assertTrue(sql.contains("recipient_phone"))
        assertTrue(sql.contains("message_body"))
        assertTrue(sql.contains("reward_summary"))
        assertTrue(sql.contains("last_error"))
        assertTrue(sql.contains("is_authorized boolean NOT NULL DEFAULT false"))
        assertTrue(sql.contains("ALTER COLUMN is_authorized SET DEFAULT false"))
        assertTrue(sql.contains("CHECK (source_app = 'SMART_WORKER_ACCOUNT')"))
        assertTrue(sql.contains("trg_reward_sms_security"))
        assertFalse(
            "SQL must NOT rely on spoofable session GUC app.trusted_reward_sms_rpc",
            sql.contains("app.trusted_reward_sms_rpc")
        )
        assertFalse(
            "SQL must NOT reference non-existent public.is_admin_uid()",
            sql.contains("is_admin_uid(")
        )
        assertTrue(sql.contains("public.is_current_admin()"))
        assertTrue(sql.contains("public.is_profile_owned_by_auth_uid(referrer_profile_id)"))
        assertTrue(sql.contains("public.is_profile_owned_by_auth_uid(invited_profile_id)"))

        // Trigger must be SECURITY INVOKER so current_user reflects the real DML caller role
        val triggerStart = sql.indexOf("CREATE OR REPLACE FUNCTION public.enforce_reward_sms_security()")
        val triggerEnd = sql.indexOf("$$;", triggerStart).coerceAtLeast(triggerStart)
        val triggerBody = sql.substring(triggerStart, triggerEnd)
        assertTrue(triggerBody.contains("SECURITY INVOKER"))
        assertFalse(triggerBody.contains("SECURITY DEFINER"))
        assertTrue(triggerBody.contains("current_user IN ('anon', 'authenticated', 'public')"))
        assertTrue(triggerBody.contains("current_user = 'service_role'"))
        assertTrue(triggerBody.contains("pg_get_userbyid(p.proowner)"))
        assertTrue(triggerBody.contains("r.status = 'GRANTED'"))
        assertTrue(triggerBody.contains("r.beneficiary_profile_id = NEW.beneficiary_profile_id"))
        assertTrue(triggerBody.contains("r.rewarded_by = NEW.requested_by"))
        assertTrue(triggerBody.contains("COALESCE(p.is_admin, false) = true"))
        assertTrue(triggerBody.contains("is_authorized is immutable"))
        assertTrue(triggerBody.contains("request_id is immutable"))
        assertFalse(triggerBody.contains("current_setting("))

        // 3. Explicit privilege lockdown on all 3 sensitive RPCs + column-level service_role gateway access
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) FROM PUBLIC;"))
        assertTrue(sql.contains("REVOKE EXECUTE ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) FROM anon;"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.admin_retry_reward_sms(uuid, text) FROM PUBLIC;"))
        assertTrue(sql.contains("REVOKE EXECUTE ON FUNCTION public.admin_retry_reward_sms(uuid, text) FROM anon;"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.admin_get_dashboard_snapshot(integer, integer, integer, integer) FROM PUBLIC;"))
        assertTrue(sql.contains("REVOKE EXECUTE ON FUNCTION public.admin_get_dashboard_snapshot(integer, integer, integer, integer) FROM anon;"))
        assertTrue(sql.contains("REVOKE ALL ON TABLE public.reward_sms_requests FROM PUBLIC, anon, authenticated, service_role;"))
        assertTrue(sql.contains("GRANT SELECT ON TABLE public.reward_sms_requests TO service_role;"))
        assertFalse(
            "service_role must NOT receive table-wide UPDATE on reward_sms_requests",
            sql.contains("GRANT SELECT, UPDATE ON TABLE public.reward_sms_requests TO service_role;")
        )
        assertTrue(sql.contains("GRANT UPDATE ("))
        assertTrue(sql.contains(") ON TABLE public.reward_sms_requests TO service_role;"))

        // 4. Strict retry state guard (FAILED only, blocks PROCESSING/SENDING/SENT, checks auth & max_retries, preserves request_id)
        val retryStart = sql.indexOf("CREATE OR REPLACE FUNCTION public.admin_retry_reward_sms")
        val retryEnd = sql.indexOf("$$;", retryStart).coerceAtLeast(retryStart)
        val retryBody = sql.substring(retryStart, retryEnd)
        assertTrue(retryBody.contains("v_sms.is_authorized IS DISTINCT FROM true"))
        assertTrue(retryBody.contains("v_sms.source_app IS DISTINCT FROM 'SMART_WORKER_ACCOUNT'"))
        assertTrue(retryBody.contains("IN ('PROCESSING', 'SENDING')"))
        assertTrue(retryBody.contains("v_sms.status <> 'FAILED'"))
        assertTrue(retryBody.contains("COALESCE(v_sms.retry_count, 0) >= v_sms.max_retries"))
        assertTrue(retryBody.contains("status = 'RETRY'"))
        assertFalse(retryBody.contains("UPDATE public.referrals"))
        assertFalse(retryBody.contains("UPDATE public.profiles"))
        assertFalse(retryBody.contains("SET request_id"))

        // 5. No hardcoded +30 fallback in grant_referral_reward & no destructive DDL or OTP mutations
        val grantStart = sql.indexOf("CREATE OR REPLACE FUNCTION public.grant_referral_reward")
        val grantEnd = sql.indexOf("$$;", grantStart).coerceAtLeast(grantStart)
        val grantBody = sql.substring(grantStart, grantEnd)
        assertFalse("grant_referral_reward must not contain magic 30 fallback", grantBody.contains("duration_days, 30"))
        assertFalse(
            "grant_referral_reward must not set app.trusted_reward_sms_rpc",
            grantBody.contains("app.trusted_reward_sms_rpc")
        )
        assertTrue(grantBody.contains("reward_type"))
        assertTrue(grantBody.contains("reward_target"))
        assertTrue(grantBody.contains("'reward-ref-' || v_ref.id::text"))
        assertTrue(grantBody.contains("FOR UPDATE"))
        assertTrue(grantBody.contains("ON CONFLICT (referral_id) DO NOTHING"))
        assertTrue(grantBody.contains("SET search_path = public, pg_temp"))

        assertFalse(sql.uppercase().contains("DROP TABLE"))
        assertFalse(sql.uppercase().contains("DELETE FROM PUBLIC.PROFILES"))
        assertFalse(sql.uppercase().contains("TRUNCATE "))
        assertFalse("SQL must NOT alter otp_requests", sql.contains("ALTER TABLE public.otp_requests"))
        assertFalse("SQL must NOT create otp_requests", sql.contains("CREATE TABLE IF NOT EXISTS public.otp_requests"))
        assertTrue(
            "SQL must reload PostgREST schema cache to avoid PGRST202 on grant_referral_reward",
            sql.contains("NOTIFY pgrst, 'reload schema';")
        )
    }

    @Test
    fun buildDebugApkWorkflowRunsTestsBeforeKeystoreAndGuardsReleasePublish() {
        val fixedReleaseGuard = Regex("""if:\s*github\.event_name\s*==\s*['"]push['"]\s*&&\s*github\.ref\s*==\s*['"]refs/heads/main['"]\s*&&\s*success\(\)\s*&&\s*steps\.build\.outcome\s*==\s*['"]success['"]\s*&&\s*steps\.keystore\.outputs\.mode\s*==\s*['"]fixed['"]""")
        val workflowFile = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .map { File(it, ".github/workflows/build-debug-apk.yml") }
            .firstOrNull { candidate ->
                candidate.isFile && candidate.readText().let { content ->
                    content.contains("name: Build debug APK") &&
                        content.contains("testDebugUnitTest") &&
                        fixedReleaseGuard.containsMatchIn(content)
                }
            } ?: error("Could not locate the build workflow containing the test step and fixed-keystore release guard")
        val yml = workflowFile.readText()

        val testIdx = yml.indexOf("run: ./gradlew :app:testDebugUnitTest")
        val keystoreIdx = yml.indexOf("- name: Restore fixed debug keystore")
        val assembleIdx = yml.indexOf("run: ./gradlew :app:assembleDebug")
        assertTrue("Unit test step must exist", testIdx > 0)
        assertTrue("Keystore step must exist", keystoreIdx > 0)
        assertTrue("Assemble step must exist", assembleIdx > 0)
        assertTrue("Unit tests must run before keystore restore", testIdx < keystoreIdx)
        assertTrue("Assemble must run after keystore restore", keystoreIdx < assembleIdx)

        assertTrue(yml.contains("tr -d '[:space:]'"))
        assertTrue(
            "Direct APK publication must be guarded by a fixed keystore in $workflowFile",
            fixedReleaseGuard.containsMatchIn(yml)
        )
        assertTrue(yml.contains("smart-worker-account-debug-apk-${'$'}{{ steps.keystore.outputs.mode }}"))
        assertTrue(yml.contains("rm -f debug.keystore"))
        assertTrue(yml.contains("KEYSTORE_SOURCE: ${'$'}{{ steps.keystore.outputs.source }}"))
        assertFalse("Workflow must not echo raw DEBUG_KEYSTORE_BASE64 secret", yml.contains("echo \"${'$'}DEBUG_KEYSTORE_BASE64\""))
    }
}
