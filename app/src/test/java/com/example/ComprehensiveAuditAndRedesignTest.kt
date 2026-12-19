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
    fun adminDashboardSupportsManualReferralRewardsSmsRetryWithoutReGrantAndUserReferralsModal() {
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
            smsStatus = InviteReferralHelper.SmsRequestStatus.FAILED,
            smsRecipientPhone = "+967771112233",
            smsAttempts = 2,
            smsLastError = "GATEWAY_TIMEOUT"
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
            referrals = listOf(invitedGrantedFailedSms),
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

        // 3. Failed SMS shows retry button that calls onRetryRewardSms WITHOUT re-granting reward
        composeRule.onNodeWithTag("admin_referrals_list")
            .performScrollToNode(hasTestTag("admin_retry_sms_btn_sms-req-2"))
        composeRule.onNodeWithTag("admin_referral_sms_badge_inv-2").assertExists()
        composeRule.onNodeWithTag("admin_retry_sms_btn_sms-req-2").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("sms-req-2"), retriedSmsIds)
        assertEquals(1, grantedRequests.size) // MUST NOT re-grant reward!

        // 4. Open referrer invites drill-down modal and verify invitee details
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

        // 5. Verify Worker Accounts tab filters synthetic email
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
    fun referralsSqlUpgradeIsNonDestructiveEnforcesSecurityAndSmsQueueRetryIsolation() {
        val candidates = listOf(
            File("supabase/audit_and_referrals_upgrade.sql"),
            File("../supabase/audit_and_referrals_upgrade.sql")
        )
        val sqlFile = candidates.firstOrNull { it.exists() }
            ?: error("Missing supabase/audit_and_referrals_upgrade.sql")
        val sql = sqlFile.readText()

        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS public.referrals"))
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS public.reward_sms_requests"))
        assertTrue(sql.contains("points_balance"))
        assertTrue(sql.contains("referrals_no_self_referral"))
        assertTrue(sql.contains("referrals_unique_invited"))
        assertTrue(sql.contains("ENABLE ROW LEVEL SECURITY"))
        assertTrue(sql.contains("CREATE OR REPLACE FUNCTION public.grant_referral_reward"))
        assertTrue(sql.contains("CREATE OR REPLACE FUNCTION public.admin_retry_reward_sms"))
        assertTrue(sql.contains("public.require_admin_uid()"))
        assertTrue(sql.contains("FOR UPDATE"))
        assertTrue(sql.contains("ON CONFLICT (referral_id) DO NOTHING"))
        assertTrue(sql.contains("sanitize_real_email"))
        assertTrue(sql.contains("'reward_sms_requests'"))

        // Verify admin_retry_reward_sms only updates reward_sms_requests status to RETRY and NEVER touches referrals/profiles
        val retryStart = sql.indexOf("CREATE OR REPLACE FUNCTION public.admin_retry_reward_sms")
        val retryEnd = sql.indexOf("$$;", retryStart).coerceAtLeast(retryStart)
        val retryBody = sql.substring(retryStart, retryEnd)
        assertTrue(retryBody.contains("status = 'RETRY'"))
        assertFalse(retryBody.contains("UPDATE public.referrals"))
        assertFalse(retryBody.contains("UPDATE public.profiles"))

        // Must NEVER destructively drop tables or delete profiles
        assertFalse(sql.uppercase().contains("DROP TABLE"))
        assertFalse(sql.uppercase().contains("DELETE FROM PUBLIC.PROFILES"))
    }
}
