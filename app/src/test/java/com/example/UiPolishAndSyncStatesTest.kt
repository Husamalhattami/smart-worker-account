package com.example

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.sync.*
import com.example.ui.AccountSyncDialog
import com.example.ui.AdminDashboardDialog
import com.example.ui.CloudAuthDialog
import com.example.util.SimSubscriptionHelper
import com.example.viewmodel.SyncUiStatus
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class UiPolishAndSyncStatesTest {

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
    }

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleAccount(isAdmin: Boolean = false, isAuthenticated: Boolean = true): LocalAccountEntity {
        val now = System.currentTimeMillis()
        return LocalAccountEntity(
            localUserId = "local-u-1",
            deviceId = "dev-1234567890",
            displayName = "حسام",
            email = "husam@example.com",
            phone = "+967778383570",
            accountStatus = AccountStatus.ACTIVE,
            trialStartedAt = now - 5L * 86_400_000L,
            accessUntil = now + 25L * 86_400_000L,
            graceDays = 3,
            accountLinked = true,
            isAuthenticatedUser = isAuthenticated,
            isAdmin = isAdmin,
            appVersion = "1.0.0",
            createdAt = now - 5L * 86_400_000L
        )
    }

    @Test
    fun accountSyncDialogShowsExplicitSyncingSuccessAndFailedStates() {
        composeRule.setContent {
            AccountSyncDialog(
                account = sampleAccount(),
                pendingCount = 2,
                isSyncing = false,
                syncStatus = SyncUiStatus.Failed(reason = "انقطاع الإنترنت"),
                onSyncNow = {},
                onSaveProfile = { _, _ -> },
                onDismiss = {}
            )
        }
        composeRule.onNodeWithTag("account_sync_tab_sync").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sync_status_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("فشل المزامنة: انقطاع الإنترنت").assertIsDisplayed()
        composeRule.onNodeWithText("تبقى 2 عملية محفوظة محلياً ولن تُفقد.").assertIsDisplayed()
    }

    @Test
    fun accountSyncDialogShowsSuccessStateAndHidesUnusedDefaultSimCard() {
        val accountWithEmailInPhone = sampleAccount().copy(
            phone = "secondary@example.com"
        )
        composeRule.setContent {
            AccountSyncDialog(
                account = accountWithEmailInPhone,
                pendingCount = 0,
                isSyncing = false,
                syncStatus = SyncUiStatus.Success(syncedCount = 4),
                onSyncNow = {},
                onSaveProfile = { _, _ -> },
                onDismiss = {}
            )
        }
        composeRule.onNodeWithText("بريد إضافي مرتبط").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("secondary@example.com").assertIsDisplayed()
        assertEquals(
            "Default SIM selector card must be removed from AccountSyncDialog",
            0,
            composeRule.onAllNodesWithTag("sim_slot_selector_card").fetchSemanticsNodes().size
        )
        composeRule.onNodeWithTag("account_sync_tab_sync").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("تمت المزامنة بنجاح (4 عملية)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("account_sync_tab_referrals").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("copy_invite_code_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("share_invite_code_button").assertIsDisplayed()
    }

    @Test
    fun accountSyncDialogRequiresConfirmationBeforeSignOut() {
        var signedOut = false
        composeRule.setContent {
            AccountSyncDialog(
                account = sampleAccount(),
                pendingCount = 1,
                isSyncing = false,
                onSyncNow = {},
                onSaveProfile = { _, _ -> },
                onSignOut = { signedOut = true },
                onDismiss = {}
            )
        }
        composeRule.onNodeWithTag("sign_out_cloud_button").performScrollTo().performClick()
        assertFalse("Sign out must wait for confirmation dialog", signedOut)
        composeRule.onNodeWithTag("confirm_sign_out_dialog_button").assertIsDisplayed().performClick()
        assertTrue(signedOut)
    }

    @Test
    fun cloudAuthDialogSegmentedTabsSwitchSmoothlyWithoutExternalBrowserNotice() {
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
        composeRule.onNodeWithText("مباشرة داخل التطبيق بكلمة المرور — لا يفتح المتصفح").assertIsDisplayed()
        composeRule.onNodeWithTag("auth_method_phone_card").performClick()
        composeRule.onNodeWithTag("auth_phone_local_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("auth_method_google_card").performClick()
        composeRule.onNodeWithTag("auth_google_signin_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun adminDashboardQuickRevokeShowsConfirmationAndSearchHasClearButton() {
        SyncManager.setTestHooks(isOnline = { true })
        var statusChangedTo: String? = null
        val user = AdminUserDto(
            id = "u-1",
            localUserId = "local-u-1",
            displayName = "أحمد علي",
            phone = "+967778383570",
            accountStatus = AccountStatus.ACTIVE,
            accessUntilMs = System.currentTimeMillis() + 10L * 86_400_000L
        )
        val snap = AdminDashboardSnapshot(users = listOf(user))
        composeRule.setContent {
            AdminDashboardDialog(
                account = sampleAccount(isAdmin = true),
                snapshot = snap,
                isLoading = false,
                errorMessage = null,
                isOfflineError = false,
                onRefresh = {},
                onUpdateUserAccess = { _, st, _, _, _, _, _, _ -> statusChangedTo = st },
                onManualActivate = { _, _, _, _, _ -> },
                onManagePlan = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                onUpdateTrialConfig = { _, _, _, _, _, _, _, _, _ -> },
                onReviewPayment = { _, _, _, _, _, _ -> },
                onDismiss = {}
            )
        }
        composeRule.onNodeWithTag("admin_users_result_count").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_users_search").performTextInput("أحمد")
        composeRule.onNodeWithTag("admin_users_search_clear").assertIsDisplayed().performClick()

        composeRule.onNodeWithTag("admin_users_list")
            .onChildren()
            .filter(hasScrollAction())
        composeRule.onAllNodes(hasScrollToNodeAction()).onLast()
            .performScrollToNode(hasTestTag("admin_quick_revoke_u-1"))
        composeRule.onNodeWithTag("admin_quick_revoke_u-1").assertIsDisplayed().performClick()
        assertNull("Revoke must NOT execute before confirmation dialog", statusChangedTo)
        composeRule.onNodeWithTag("admin_confirm_quick_action_button").assertIsDisplayed().performClick()
        assertEquals(AccountStatus.EXPIRED, statusChangedTo)
    }
}
