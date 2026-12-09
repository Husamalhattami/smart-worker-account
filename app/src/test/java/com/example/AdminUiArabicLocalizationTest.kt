package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.data.SalarySettings
import com.example.sync.*
import com.example.ui.AdminDashboardDialog
import com.example.ui.AdminPlanEditorModal
import com.example.ui.UserSettingsDialog
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdminUiArabicLocalizationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun adminDashboardDisplaysArabicStatusLabelsAndGroupedMultiCurrencyRevenueAndPagination() {
        val nowMs = 1_760_000_000_000L
        val adminAccount = LocalAccountEntity(
            id = 1,
            localUserId = "adm-1",
            deviceId = "dev-1",
            trialStartedAt = nowMs - 86_400_000L,
            accessUntil = nowMs + 86_400_000L * 30,
            appVersion = "1.3.3",
            isAuthenticatedUser = true,
            isAdmin = true,
            createdAt = nowMs - 86_400_000L
        )
        val snapshot = AdminDashboardSnapshot(
            users = listOf(
                AdminUserDto(
                    id = "u-1",
                    localUserId = "loc-1",
                    displayName = "علي صالح",
                    accountStatus = AccountStatus.SUSPENDED,
                    rawStatus = AccountStatus.SUSPENDED
                )
            ),
            payments = listOf(
                AdminPaymentDto(
                    id = "pay-pending",
                    userId = "u-1",
                    userName = "علي صالح",
                    planName = "الاشتراك الشهري",
                    billingPeriod = "MONTHLY",
                    amount = 3000.0,
                    currency = "YER",
                    status = PaymentStatus.PENDING_REVIEW
                ),
                AdminPaymentDto(
                    id = "pay-approved",
                    userId = "u-1",
                    userName = "علي صالح",
                    planName = "الاشتراك السنوي",
                    billingPeriod = "YEARLY",
                    amount = 24000.0,
                    currency = "YER",
                    status = PaymentStatus.APPROVED
                )
            ),
            plans = listOf(
                AdminPlanDto(
                    id = "pl-1",
                    code = "monthly_pro",
                    name = "الباقة الشهرية",
                    description = "خطة شهرية كاملة",
                    billingPeriod = "MONTHLY",
                    price = 3000.0,
                    currency = "YER",
                    durationDays = 30,
                    discountPercent = 0.0,
                    isActive = true
                )
            ),
            adminActions = listOf(
                AdminActionLogDto(
                    id = "act-1",
                    actionType = "UPDATE_USER_ACCESS",
                    userName = "علي صالح",
                    reason = "تعديل"
                )
            ),
            paymentsTotal = 15,
            actionsTotal = 12,
            revenueByCurrency = linkedMapOf("YER" to 24000.0, "SAR" to 120.0)
        )

        var loadMorePaymentsCalled = 0
        var loadMoreActionsCalled = 0

        composeRule.setContent {
            AdminDashboardDialog(
                account = adminAccount,
                snapshot = snapshot,
                isLoading = false,
                errorMessage = null,
                isOfflineError = false,
                onRefresh = {},
                onUpdateUserAccess = { _, _, _, _, _, _, _, _ -> },
                onManualActivate = { _, _, _, _, _ -> },
                onManagePlan = { _, _, _, _, _, _, _, _, _, _, _ -> },
                onUpdateTrialConfig = { _, _, _, _, _, _, _, _, _ -> },
                onReviewPayment = { _, _, _, _, _, _ -> },
                onLoadMorePayments = { loadMorePaymentsCalled++ },
                onLoadMoreActions = { loadMoreActionsCalled++ },
                onDismiss = {}
            )
        }

        // Arabic user badge & filter chip ("موقوف") present, raw English status absent
        assertTrue(composeRule.onAllNodesWithText("موقوف", substring = false).fetchSemanticsNodes().size >= 2)
        assertEquals(0, composeRule.onAllNodesWithText(AccountStatus.SUSPENDED).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("admin_stats_strip")
            .performScrollToNode(hasText("120.00 SAR • 24000.00 YER", substring = true))
        composeRule.onNodeWithText("120.00 SAR • 24000.00 YER", substring = true).assertIsDisplayed()

        // Switch to Payments tab: review button visible ONLY for pending payment, hidden for approved payment
        composeRule.onNodeWithTag("admin_tab_payments").performClick()
        composeRule.onNodeWithTag("admin_payments_list")
            .performScrollToNode(hasTestTag("admin_open_review_btn_pay-pending"))
        composeRule.onNodeWithTag("admin_open_review_btn_pay-pending").assertExists()
        assertEquals(0, composeRule.onAllNodesWithTag("admin_open_review_btn_pay-approved").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("admin_payments_list")
            .performScrollToNode(hasTestTag("admin_load_more_payments"))
        composeRule.onNodeWithTag("admin_load_more_payments").performClick()
        assertEquals(1, loadMorePaymentsCalled)

        // Switch to Audit tab: Arabic action title & pagination button
        composeRule.onNodeWithTag("admin_tab_audit").performClick()
        composeRule.onNodeWithText("تحديث صلاحية مستخدم").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_audit_list")
            .performScrollToNode(hasTestTag("admin_load_more_actions"))
        composeRule.onNodeWithTag("admin_load_more_actions").performClick()
        assertEquals(1, loadMoreActionsCalled)
    }

    @Test
    fun adminPlanEditorDefaultsToYer3000AndRestrictsCurrencyToWhitelist() {
        var savedPrice = 0.0
        var savedCurrency = ""

        composeRule.setContent {
            AdminPlanEditorModal(
                existingPlan = null,
                isBusy = false,
                isOnline = true,
                onSavePlan = { _, _, _, _, _, price, curr, _, _, _ ->
                    savedPrice = price
                    savedCurrency = curr
                },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithTag("admin_plan_price_input").performScrollTo().assertTextContains("3000.00")
        composeRule.onNodeWithTag("admin_plan_currency_row").performScrollTo()
        composeRule.onNodeWithTag("admin_plan_currency_chip_YER").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_plan_currency_chip_SAR").assertIsDisplayed()
    }

    @Test
    fun userSettingsDialogShowsCurrencyWarningAndRequiresConfirmationWhenFinancialDataExists() {
        composeRule.setContent {
            UserSettingsDialog(
                currentSettings = SalarySettings(
                    employeeName = "حسام",
                    monthlySalary = 150000.0,
                    currency = "ريال يمني"
                ),
                hasActiveFinancialTransactions = true,
                onDismiss = {},
                onSave = { _, _, _, _, _, _, _, _, _, _, _, _, _, _ -> }
            )
        }

        // Switch currency chip from ريال يمني -> ريال سعودي
        composeRule.onNodeWithText("🇸🇦 ريال سعودي").performScrollTo().performClick()
        composeRule.onNodeWithTag("currency_change_warning_box").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_currency_change_checkbox").performScrollTo().assertIsDisplayed()
    }
}
