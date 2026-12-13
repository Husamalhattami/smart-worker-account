package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.backup.BackupManager
import com.example.backup.CloudBackupManager
import com.example.backup.CloudBackupStatus
import com.example.data.AppDatabase
import com.example.data.CurrencyItem
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.AdminUserDto
import com.example.sync.LocalAccountEntity
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.ui.AdminUserManageModal
import com.example.ui.BackupDialog
import com.example.util.SalaryCalculationEngine
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudBackupAndFinancialIntegrityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private val createdViewModels = mutableListOf<SalaryViewModel>()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        BackupManager.testAfterCopyBeforeVerifyHook = null
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        clearAllStorage()
        SyncManager.resetTestHooks()
        CloudBackupManager.resetStatusForTests(context)
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        createdViewModels.forEach { it.clearForTests() }
        createdViewModels.clear()
        try {
            WorkManager.getInstance(context).cancelAllWork()
        } catch (_: Exception) {
        }
        BackupManager.testAfterCopyBeforeVerifyHook = null
        SyncManager.resetTestHooks()
        CloudBackupManager.resetStatusForTests(context)
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    private fun clearAllStorage() {
        context.databaseList()
            .filterNot { it.startsWith("androidx.work") }
            .forEach { name ->
                context.deleteDatabase(name)
            }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "SmartWorker").deleteRecursively()
    }

    private suspend fun seedWorker(
        workerName: String,
        salary: Double,
        startWorkDate: Long,
        openingBalance: Double = 0.0,
        transactions: List<Transaction> = emptyList()
    ) {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val users = (prefs.getStringSet("registered_users", emptySet()) ?: emptySet()).toMutableSet()
        users.add(workerName)
        prefs.edit()
            .putStringSet("registered_users", users)
            .putString("active_user", workerName)
            .commit()

        val db = AppDatabase.getDatabaseForUser(context, workerName)
        db.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(
                id = 1,
                employeeName = workerName,
                workMode = "MONTHLY",
                monthlySalary = salary,
                startWorkDate = startWorkDate,
                currency = "ريال يمني",
                openingBalance = openingBalance
            )
        )
        db.currencyDao().insertCurrency(
            CurrencyItem(
                id = "CUR_YER",
                name = "ريال يمني",
                symbol = "ر.ي",
                flag = "🇾🇪",
                isCustom = false
            )
        )
        transactions.forEach { tx ->
            db.transactionDao().insertTransaction(tx)
        }
    }

    @Test
    fun viewModelUpdateAndDeleteBeforeSettlementRepairsBalancesAndEnqueuesSyncEvents() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.JANUARY, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val day1 = cal.timeInMillis
        val day3 = day1 + 2L * 86_400_000L
        val day5Cutoff = day1 + 4L * 86_400_000L + 23L * 3_600_000L
        val day6Start = day1 + 5L * 86_400_000L

        runBlocking(Dispatchers.IO) {
            seedWorker(
                workerName = "محمود المالي",
                salary = 30_000.0,
                startWorkDate = day6Start,
                openingBalance = 6000.0,
                transactions = listOf(
                    Transaction(
                        clientUuid = "fin-open-1",
                        type = "OPENING_BALANCE",
                        amount = 2000.0,
                        timestamp = day1
                    ),
                    Transaction(
                        clientUuid = "fin-draw-1",
                        type = "DRAW",
                        amount = 1000.0,
                        timestamp = day3
                    ),
                    Transaction(
                        clientUuid = "fin-settle-1",
                        type = "SETTLEMENT",
                        amount = 6000.0,
                        timestamp = day5Cutoff
                    )
                )
            )
            SyncManager.ensureInitializedOffline(context)
        }

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SalaryViewModel(app).also { createdViewModels.add(it) }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.activeUser.value == "محمود المالي" && vm.transactions.value.size == 3
        }

        // Update pre-settlement draw from 1000 to 2500 -> settlement must auto-repair from 6000 to 4500
        val drawTx = vm.transactions.value.first { it.clientUuid == "fin-draw-1" }
        vm.updateTransaction(drawTx.copy(amount = 2500.0))

        composeRule.waitUntil(timeoutMillis = 10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val settlementAmt = vm.transactions.value.firstOrNull { it.clientUuid == "fin-settle-1" }?.amount
            settlementAmt != null && kotlin.math.abs(settlementAmt - 4500.0) < 0.05 &&
                kotlin.math.abs((vm.settings.value?.openingBalance ?: 0.0) - 4500.0) < 0.05
        }

        // Verify repaired SETTLEMENT and WORKER settings were enqueued into sync_queue
        val queueAfterUpdate = runBlocking(Dispatchers.IO) {
            SyncDatabase.getInstance(context).syncDao().getAllQueueItemsDirect()
        }
        assertTrue(queueAfterUpdate.any { it.entityType == "TRANSACTION" && it.payloadJson.contains("fin-settle-1") })
        assertTrue(queueAfterUpdate.any { it.entityType == "WORKER" })

        // Now soft-delete that draw -> settlement must auto-repair back to 7000 (5000 earned + 2000 opening)
        val updatedDraw = vm.transactions.value.first { it.clientUuid == "fin-draw-1" }
        vm.deleteTransaction(updatedDraw)

        composeRule.waitUntil(timeoutMillis = 10_000) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val settlementAmt = vm.transactions.value.firstOrNull { it.clientUuid == "fin-settle-1" }?.amount
            settlementAmt != null && kotlin.math.abs(settlementAmt - 7000.0) < 0.05 &&
                kotlin.math.abs((vm.settings.value?.openingBalance ?: 0.0) - 7000.0) < 0.05
        }

        val checkRepair = runBlocking(Dispatchers.IO) {
            val db = AppDatabase.getDatabaseForUser(context, "محمود المالي")
            SalaryCalculationEngine.computeSettlementRepairs(
                settings = db.salaryDao().getSalarySettingsDirect()!!,
                txList = db.transactionDao().getAllTransactionsDirect(),
                salaryHistories = db.salaryHistoryDao().getAllSalaryHistoriesDirect(),
                leaves = db.leaveDao().getAllLeavesDirect()
            )
        }
        assertFalse("After automatic repair, computeSettlementRepairs should be idempotent", checkRepair.changed)
    }

    @Test
    @Config(qualifiers = "w411dp-h915dp")
    fun expiringSoonThresholdBackupCloudCardAndAdminTierModalWork() {
        val nowMs = 1_762_800_000_000L
        SyncManager.setTestHooks(wallClock = { nowMs }, elapsedClock = { 1000L })

        val expiringSoonAcc = LocalAccountEntity(
            localUserId = "loc-exp-soon",
            deviceId = "dev-exp-soon",
            accountStatus = AccountStatus.ACTIVE,
            trialStartedAt = nowMs - 28L * 86_400_000L,
            trialEndsAt = nowMs + 2L * 86_400_000L,
            accessUntil = nowMs + 2L * 86_400_000L,
            appVersion = "1.3.3",
            createdAt = nowMs - 28L * 86_400_000L
        )
        assertTrue(SyncManager.isExpiringSoon(context, expiringSoonAcc))

        val plentyLeftAcc = expiringSoonAcc.copy(
            accessUntil = nowMs + 10L * 86_400_000L
        )
        assertFalse(SyncManager.isExpiringSoon(context, plentyLeftAcc))

        var cloudBackupNowClicked = false
        val showBackupState = androidx.compose.runtime.mutableStateOf(true)
        var capturedTierArgs: Triple<String, String, Int>? = null

        val targetAdminUser = AdminUserDto(
            id = "u-tier-edit",
            localUserId = "loc-tier",
            displayName = "مؤسسة الأفق",
            accountStatus = AccountStatus.ACTIVE,
            rawStatus = AccountStatus.ACTIVE,
            accountTier = AccountTier.INDIVIDUAL,
            maxWorkers = 1,
            workersCount = 1
        )

        composeRule.setContent {
            if (showBackupState.value) {
                BackupDialog(
                    cloudBackupStatus = CloudBackupStatus(
                        lastBackupAtMs = nowMs - 3_600_000L,
                        status = "SUCCESS",
                        lastObjectPath = "u1/latest_backup.zip",
                        lastSizeBytes = 2048L,
                        workersCount = 2
                    ),
                    onCloudBackupNow = { cloudBackupNowClicked = true },
                    onRestoreCloudBackup = {},
                    onDismiss = {},
                    onSaveToPhone = {},
                    onShareBackup = {},
                    onRestoreFromFile = {},
                    onBrowseExternalFile = {}
                )
            } else {
                AdminUserManageModal(
                    user = targetAdminUser,
                    plans = emptyList(),
                    isBusy = false,
                    isOnline = true,
                    onUpdateUserAccess = { _, _, _, _, _, _, _ -> },
                    onManualActivate = { _, _, _, _ -> },
                    onUpdateUserTier = { userId, tier, maxWorkers, _ ->
                        capturedTierArgs = Triple(userId, tier, maxWorkers)
                    },
                    onDismiss = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("backup_dialog_cloud_status_card").assertIsDisplayed()

        composeRule.runOnUiThread { showBackupState.value = false }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("admin_user_manage_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_user_tier_enterprise").performScrollTo().performClick()
        composeRule.onNodeWithTag("admin_user_max_workers_input").performScrollTo().performTextReplacement("7")
        composeRule.onNodeWithTag("admin_save_user_tier_button").performScrollTo().performClick()

        assertNotNull(capturedTierArgs)
        assertEquals("u-tier-edit", capturedTierArgs!!.first)
        assertEquals(AccountTier.ENTERPRISE, capturedTierArgs!!.second)
        assertEquals(7, capturedTierArgs!!.third)
        assertFalse(cloudBackupNowClicked)
    }
}
