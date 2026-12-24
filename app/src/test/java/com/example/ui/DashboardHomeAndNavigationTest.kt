package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.SalaryMetrics
import com.example.data.SalarySettings
import com.example.data.Transaction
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
        composeRule.onNodeWithText("Amount remaining to you").assertIsDisplayed()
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
        composeRule.setContent {
            MyApplicationTheme {
                MainMenuDialog(
                    isAdmin = false,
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

        composeRule.setContent {
            MyApplicationTheme {
                MainMenuDialog(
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
        composeRule.onNodeWithText("Plans & subscription").assertIsDisplayed()
        composeRule.onNodeWithText("System administration").assertIsDisplayed()
    }

    @Test
    fun centralBalanceDialPreservesFractionalPositiveAndNegativeAmounts() {
        composeRule.setContent {
            MyApplicationTheme {
                BalanceDial(
                    metrics = SalaryMetrics(netBalance = 12.75, accumulatedEarned = 20.0),
                    currency = "ر.ي",
                    appLanguage = "en",
                    onSpeakClick = {}
                )
            }
        }
        composeRule.onNodeWithText("12.75").assertIsDisplayed()

        composeRule.setContent {
            MyApplicationTheme {
                BalanceDial(
                    metrics = SalaryMetrics(netBalance = -12.75, accumulatedEarned = 20.0),
                    currency = "ر.ي",
                    appLanguage = "en",
                    onSpeakClick = {}
                )
            }
        }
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
                        workMode = "MONTHLY"
                    ),
                    onSpendingClick = { receivedAmount = it },
                    onAbsenceClick = {}
                )
            }
        }
        composeRule.onNodeWithText("12.75 ر.ي").assertIsDisplayed()
        composeRule.onNodeWithText("صرفة اليوم المعتادة").performClick()
        assertEquals(12.75, receivedAmount!!, 0.001)
    }

    @Test
    fun recentTransactionFeedKeepsFractionalCurrencyAndSigns() {
        composeRule.setContent {
            MyApplicationTheme {
                TransactionItem(
                    transaction = Transaction(type = "SPENDING", amount = 12.75),
                    currency = "ر.ي",
                    isPlaying = false,
                    onPlayVoice = {},
                    onStopAudio = {},
                    onCardClick = {}
                )
            }
        }
        composeRule.onNodeWithText("-12.75 ر.ي").assertIsDisplayed()

        composeRule.setContent {
            MyApplicationTheme {
                TransactionItem(
                    transaction = Transaction(type = "DEPOSIT", amount = 12.75),
                    currency = "ر.ي",
                    isPlaying = false,
                    onPlayVoice = {},
                    onStopAudio = {},
                    onCardClick = {}
                )
            }
        }
        composeRule.onNodeWithText("+12.75 ر.ي").assertIsDisplayed()

        composeRule.setContent {
            MyApplicationTheme {
                TransactionItem(
                    transaction = Transaction(type = "OPENING_BALANCE", amount = -12.75),
                    currency = "ر.ي",
                    isPlaying = false,
                    onPlayVoice = {},
                    onStopAudio = {},
                    onCardClick = {}
                )
            }
        }
        composeRule.onNodeWithText("-12.75 ر.ي").assertIsDisplayed()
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
        composeRule.setContent {
            MyApplicationTheme {
                MainMenuDialog(
                    appLanguage = "en",
                    workMode = "MONTHLY",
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

        composeRule.setContent {
            MyApplicationTheme {
                MainMenuDialog(
                    appLanguage = "en",
                    workMode = "PIECE",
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
        composeRule.onNodeWithText("✂️ Piece types & prices").assertIsDisplayed()
    }

}
