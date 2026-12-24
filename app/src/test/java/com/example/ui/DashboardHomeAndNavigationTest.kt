package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.SalaryMetrics
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.CompanySettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class DashboardHomeAndNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeStatsDisplayFractionalAmountsWithoutTruncation() {
        composeRule.setContent {
            MyApplicationTheme {
                StatsSection(
                    metrics = SalaryMetrics(
                        openingBalance = 12.75,
                        accumulatedEarned = 1234.50,
                        todayPendingEarned = 0.25,
                        totalSpendings = 10.75,
                        totalDraws = 2.50,
                        totalDeposits = 5.25,
                        workMode = "MONTHLY"
                    ),
                    currency = "ر.ي",
                    appLanguage = "en"
                )
            }
        }

        composeRule.onNodeWithText("12.75").assertIsDisplayed()
        composeRule.onNodeWithText("1,234.50").assertIsDisplayed()
        composeRule.onNodeWithText("0.25").assertIsDisplayed()
        composeRule.onNodeWithText("10.75").assertIsDisplayed()
        composeRule.onNodeWithText("2.50").assertIsDisplayed()
        composeRule.onNodeWithText("+5.25").assertIsDisplayed()
        composeRule.onNodeWithText("Accumulated dues").assertIsDisplayed()
        composeRule.onNodeWithText("Today's pending dues").assertIsDisplayed()
        composeRule.onNodeWithText("Daily expenses").assertIsDisplayed()
    }

    @Test
    fun adminNavigationEntryIsHiddenForNonAdminAndShownForAdmin() {
        val isAdmin = mutableStateOf(false)
        composeRule.setContent {
            MyApplicationTheme {
                MainMenuDialog(
                    isAdmin = isAdmin.value,
                    onDismiss = {},
                    onOpenAppSettings = {},
                    onOpenUserSettings = {},
                    onOpenBackup = {},
                    onCheckUpdate = {},
                    onOpenGuide = {},
                    onOpenDeveloperInfo = {}
                )
            }
        }
        assertEquals(0, composeRule.onAllNodesWithTag("open_admin_dashboard_button").fetchSemanticsNodes().size)
        composeRule.runOnIdle { isAdmin.value = true }
        composeRule.onNodeWithTag("open_admin_dashboard_button").assertIsDisplayed()
    }
    @Test
    fun backupMenuEntryRoutesToBackupCallbackExactlyOnce() {
        var backupOpenCount = 0
        composeRule.setContent {
            MyApplicationTheme {
                MainMenuDialog(
                    onDismiss = {},
                    onOpenAppSettings = {},
                    onOpenUserSettings = {},
                    onOpenBackup = { backupOpenCount++ },
                    onCheckUpdate = {},
                    onOpenGuide = {},
                    onOpenDeveloperInfo = {}
                )
            }
        }

        composeRule.onNodeWithText("النسخ الاحتياطي والاستعادة").performClick()
        assertEquals(1, backupOpenCount)
    }
    @Test
    fun mainMenuHeaderAndSectionsFollowSelectedLanguage() {
        composeRule.setContent {
            MyApplicationTheme {
                MainMenuDialog(
                    appLanguage = "en",
                    isAdmin = true,
                    onDismiss = {},
                    onOpenAppSettings = {},
                    onOpenUserSettings = {},
                    onOpenBackup = {},
                    onCheckUpdate = {},
                    onOpenGuide = {},
                    onOpenDeveloperInfo = {}
                )
            }
        }
        composeRule.onNodeWithText("Main Menu").assertIsDisplayed()
        composeRule.onNodeWithText("Cloud account, sync & subscription").assertIsDisplayed()
        composeRule.onNodeWithText("Data, reports & updates").assertIsDisplayed()
        composeRule.onNodeWithText("Help & information").assertIsDisplayed()
        composeRule.onNodeWithText("Backup & restore").assertIsDisplayed()
        composeRule.onNodeWithText("💳 Plans & subscription").assertExists()
        composeRule.onNodeWithText("System administration").assertExists()
    }

    @Test
    fun centralBalanceDialPreservesFractionalPositiveAndNegativeAmounts() {
        val netBalance = mutableStateOf(12.75)
        composeRule.setContent {
            MyApplicationTheme {
                BalanceDial(
                    metrics = SalaryMetrics(netBalance = netBalance.value, accumulatedEarned = 20.0),
                    currency = "ر.ي",
                    appLanguage = "en",
                    onSpeakClick = {}
                )
            }
        }
        composeRule.onNodeWithText("12.75").assertIsDisplayed()
        composeRule.onNodeWithText("Amount remaining to you").assertIsDisplayed()
        composeRule.runOnIdle { netBalance.value = -12.75 }
        composeRule.onNodeWithText("12.75-").assertIsDisplayed()
        composeRule.onNodeWithText("Amount owed (advances)").assertIsDisplayed()
    }
    @Test
    fun welcomeSectionQuickActionsFollowSelectedLanguageAndWorkMode() {
        composeRule.setContent {
            MyApplicationTheme {
                WelcomeSection(
                    settings = SalarySettings(appLanguage = "en", workMode = "PIECE"),
                    onAddPieceWorkClick = {},
                    onManagePiecesClick = {}
                )
            }
        }
        composeRule.onNodeWithText("🧵 Piece-work").assertIsDisplayed()
        composeRule.onNodeWithText("➕ Record today’s production").assertIsDisplayed()
        composeRule.onNodeWithText("✂️ Piece rates").assertIsDisplayed()
    }

    @Test
    fun quickSpendingActionDisplaysCentsAndRoutesExactAmount() {
        var receivedAmount: Double? = null
        composeRule.setContent {
            MyApplicationTheme {
                QuickActionsSection(
                    settings = SalarySettings(
                        standardSpendingAmount = 12.75,
                        currency = "ر.ي",
                        workMode = "MONTHLY",
                        appLanguage = "en"
                    ),
                    onSpendingClick = { receivedAmount = it },
                    onAbsenceClick = {}
                )
            }
        }
        composeRule.onNodeWithText("12.75 ر.ي").assertIsDisplayed()
        composeRule.onNodeWithText("Usual daily expense").performClick()
        assertEquals(12.75, receivedAmount!!, 0.001)
    }

    @Test
    fun recentTransactionFeedKeepsFractionalCurrencyAndSigns() {
        val transaction = mutableStateOf(Transaction(type = "SPENDING", amount = 12.75))
        composeRule.setContent {
            MyApplicationTheme {
                TransactionItem(
                    transaction = transaction.value,
                    currency = "ر.ي",
                    isPlaying = false,
                    onPlayVoice = {},
                    onStopAudio = {},
                    onCardClick = {},
                    appLanguage = "en"
                )
            }
        }
        composeRule.onNodeWithText("-12.75 ر.ي").assertIsDisplayed()
        composeRule.onNodeWithText("Expense").assertIsDisplayed()
        composeRule.runOnIdle { transaction.value = Transaction(type = "DEPOSIT", amount = 12.75) }
        composeRule.onNodeWithText("+12.75 ر.ي").assertIsDisplayed()
        composeRule.onNodeWithText("Deposit").assertIsDisplayed()
        composeRule.runOnIdle { transaction.value = Transaction(type = "OPENING_BALANCE", amount = -12.75) }
        composeRule.onNodeWithText("-12.75 ر.ي").assertIsDisplayed()
        composeRule.onNodeWithText("Opening balance (debt)").assertIsDisplayed()
    }
    @Test
    fun negativeOpeningBalanceUsesDebtLabelAndKeepsCents() {
        composeRule.setContent {
            MyApplicationTheme {
                StatsSection(
                    metrics = SalaryMetrics(openingBalance = -12.75),
                    currency = "ر.ي",
                    appLanguage = "en"
                )
            }
        }
        composeRule.onNodeWithText("Previous debt / advances owed").assertIsDisplayed()
        composeRule.onNodeWithText("-12.75").assertIsDisplayed()
    }

    @Test
    fun mainMenuPiecePriceEntryAppearsOnlyInPieceWorkMode() {
        val workMode = mutableStateOf("MONTHLY")
        composeRule.setContent {
            MyApplicationTheme {
                MainMenuDialog(
                    appLanguage = "en",
                    workMode = workMode.value,
                    onDismiss = {},
                    onOpenAppSettings = {},
                    onOpenUserSettings = {},
                    onOpenBackup = {},
                    onCheckUpdate = {},
                    onOpenGuide = {},
                    onOpenDeveloperInfo = {}
                )
            }
        }
        assertEquals(0, composeRule.onAllNodesWithText("✂️ Piece types & prices").fetchSemanticsNodes().size)
        composeRule.runOnIdle { workMode.value = "PIECE" }
        composeRule.onNodeWithText("✂️ Piece types & prices").assertExists()
    }
    @Test
    fun reportAndShareActionsFollowSelectedLanguageAndRouteCallbacks() {
        var printCount = 0
        var shareCount = 0
        composeRule.setContent {
            MyApplicationTheme {
                ReportActionSection(
                    onShareClick = { shareCount++ },
                    onPrintClick = { printCount++ },
                    appLanguage = "en"
                )
            }
        }
        composeRule.onNodeWithText("Print and export statement as PDF").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Share as text").assertIsDisplayed().performClick()
        assertEquals(1, printCount)
        assertEquals(1, shareCount)
    }

    @Test
    fun emptyRecentTransactionFeedShowsLocalizedHeaderAndState() {
        composeRule.setContent {
            MyApplicationTheme {
                TransactionsFeedSection(
                    transactions = emptyList(),
                    currency = "ر.ي",
                    isPlayingId = null,
                    onPlayVoice = {},
                    onStopAudio = {},
                    onCardClick = {},
                    appLanguage = "en"
                )
            }
        }
        composeRule.onNodeWithText("Recent transactions 📜").assertIsDisplayed()
        composeRule.onNodeWithText("No transactions recorded yet").assertIsDisplayed()
    }

    @Test
    fun enterpriseHomeHubShowsLocalizedEntriesAndRoutesEmployees() {
        var employeeOpenCount = 0
        composeRule.setContent {
            MyApplicationTheme {
                EnterpriseHubSection(
                    companySettings = CompanySettings(),
                    workersCount = 2,
                    maxWorkers = 3,
                    onOpenEmployees = { employeeOpenCount++ },
                    onOpenCompanySettings = {},
                    onOpenAccounts = {},
                    onOpenSystemSettings = {},
                    appLanguage = "en"
                )
            }
        }
        composeRule.onNodeWithText("Company dashboard").assertIsDisplayed()
        composeRule.onNodeWithText("2 / 3 employees").assertIsDisplayed()
        composeRule.onNodeWithText("Employees").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Company settings").assertExists()
        composeRule.onNodeWithText("Accounts").assertExists()
        composeRule.onNodeWithText("System settings").assertExists()
        assertEquals(1, employeeOpenCount)
    }

}
