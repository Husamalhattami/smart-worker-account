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
    fun accountSyncDialogIsCleanHasNoJargonAndConfirmsCloudRestoreInDarkMode() {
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
        // No raw technical jargon visible by default
        composeRule.onNodeWithText("sync_queue", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(".json.gz", substring = true).assertDoesNotExist()
        // No synthetic alias email shown
        composeRule.onNodeWithText("@phone.smartworker.app", substring = true).assertDoesNotExist()
        // No duplicate contact input box
        composeRule.onNodeWithTag("cloud_profile_contact_input").assertDoesNotExist()

        // Guide explains Sync vs Backup vs Restore
        composeRule.onNodeWithTag("sync_backup_guide_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("المزامنة السحابية:", substring = true).assertIsDisplayed()

        // Referral policy rules are clearly displayed
        composeRule.onNodeWithTag("user_invite_code_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("+30 يوم اشتراك مجاني", substring = true).assertIsDisplayed()

        // Restore requires confirmation before invoking callback
        composeRule.onNodeWithTag("restore_cloud_backup_storage_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, restoreCalls)
        composeRule.onNodeWithTag("confirm_cloud_restore_dialog_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, restoreCalls)
    }

    @Test
    fun adminDashboardShowsReferralsTabBlocksDoubleRewardAndDeduplicatesContact() {
        SyncManager.setTestHooks(isOnline = { true })
        var rewardCalls = 0
        val referrer = AdminUserDto(
            id = "ref-1",
            localUserId = "ABCDEF123456",
            displayName = "أحمد الداعي",
            email = "967771112233@phone.smartworker.app",
            phone = "+967771112233",
            accountStatus = AccountStatus.ACTIVE,
            trialStartedAt = System.currentTimeMillis() - 10 * 86_400_000L,
            accessUntil = System.currentTimeMillis() + 30 * 86_400_000L,
            appVersion = "1.0",
            createdAt = System.currentTimeMillis() - 10 * 86_400_000L
        )
        val inviteCode = InviteReferralHelper.codeForUser(referrer.localUserId)
        val invited = AdminUserDto(
            id = "inv-1",
            localUserId = "ZZZ999888",
            displayName = "خالد المدعو [ref:$inviteCode]",
            email = "khaled@example.com",
            phone = "+967772223344",
            accountStatus = AccountStatus.ACTIVE
        )
        val adminAccount = LocalAccountEntity(
            localUserId = "admin-local",
            deviceId = "admin-dev",
            isAuthenticatedUser = true,
            isAdmin = true,
            accountStatus = AccountStatus.ACTIVE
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
        val snapshot = AdminDashboardSnapshot(
            users = listOf(referrer, invited),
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
                        onManualActivate = { _, _, _, _, onOk ->
                            rewardCalls++
                            onOk()
                        },
                        onManagePlan = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                        onUpdateTrialConfig = { _, _, _, _, _, _, _, _, _ -> },
                        onReviewPayment = { _, _, _, _, _, _ -> },
                        onDismiss = {}
                    )
                }
            }
        }

        // Verify new Referrals tab works and blocks duplicate reward grant
        composeRule.onNodeWithTag("admin_tabs_row")
            .performScrollToNode(hasTestTag("admin_tab_referrals"))
        composeRule.onNodeWithTag("admin_tab_referrals").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("admin_referral_policy_card").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_referrals_list")
            .performScrollToNode(hasTestTag("admin_grant_referral_btn_inv-1"))
        composeRule.onNodeWithTag("admin_grant_referral_btn_inv-1").performClick()
        composeRule.waitForIdle()
        assertEquals(1, rewardCalls)
        // After granting, grant button disappears and granted badge is shown (no duplicate reward!)
        composeRule.onNodeWithTag("admin_grant_referral_btn_inv-1").assertDoesNotExist()
        composeRule.onNodeWithTag("admin_referral_granted_badge_inv-1").assertIsDisplayed()

        // Verify Worker Accounts tab filters synthetic email and avoids duplicate contact string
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
    fun referralsSqlUpgradeIsNonDestructiveAndEnforcesAntiAbuse() {
        val candidates = listOf(
            File("supabase/audit_and_referrals_upgrade.sql"),
            File("../supabase/audit_and_referrals_upgrade.sql")
        )
        val sqlFile = candidates.firstOrNull { it.exists() }
            ?: error("Missing supabase/audit_and_referrals_upgrade.sql")
        val sql = sqlFile.readText()

        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS public.referrals"))
        assertTrue(sql.contains("referrals_no_self_referral"))
        assertTrue(sql.contains("referrals_unique_invited"))
        assertTrue(sql.contains("ENABLE ROW LEVEL SECURITY"))
        assertTrue(sql.contains("CREATE OR REPLACE FUNCTION public.grant_referral_reward"))
        assertTrue(sql.contains("FOR UPDATE"))
        assertTrue(sql.contains("sanitize_real_email"))
        assertTrue(sql.contains("'referrals'"))
        // Must NEVER destructively drop tables or delete profiles
        assertFalse(sql.uppercase().contains("DROP TABLE"))
        assertFalse(sql.uppercase().contains("DELETE FROM PUBLIC.PROFILES"))
    }
}
