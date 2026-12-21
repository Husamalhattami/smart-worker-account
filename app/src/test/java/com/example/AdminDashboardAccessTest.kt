package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.data.Transaction
import com.example.sync.*
import com.example.ui.AccountSyncDialog
import com.example.ui.MainMenuDialog
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdminDashboardAccessTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        context.deleteDatabase("core_sync_database")
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().apply()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun regularUserLoginHidesAdminUiAndRejectsAdminOperations() = runTest {
        val transport = InMemoryAdminSupabaseTransport(defaultIsAdmin = false)
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true })

        val login = SyncManager.signInCloudCredentials(context, "worker@example.com", "pass123456")
        assertTrue(login is AuthActionResult.Success)
        val account = (login as AuthActionResult.Success).account
        assertTrue(account.isAuthenticatedUser)
        assertFalse(account.isAdmin)

        // Regular user calling admin dashboard must be rejected
        val snapRes = SyncManager.adminLoadDashboardSnapshot(context)
        assertTrue(snapRes is AdminActionResult.Error)
        assertTrue((snapRes as AdminActionResult.Error).isForbidden)

        // Admin entry button must not exist in UI for regular user
        composeRule.setContent {
            AccountSyncDialog(
                account = account,
                pendingCount = 0,
                isSyncing = false,
                onSyncNow = {},
                onSaveProfile = { _, _ -> },
                onDismiss = {}
            )
        }
        assertEquals(0, composeRule.onAllNodesWithText("إدارة النظام").fetchSemanticsNodes().size)
    }

    @Test
    fun mainMenuShowsAdminSystemButtonOnlyWhenAdminAuthenticated() {
        composeRule.setContent {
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
        composeRule.onNodeWithTag("open_admin_dashboard_button", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("إدارة النظام").assertIsDisplayed()
    }

    @Test
    fun mainMenuHidesAdminSystemButtonForRegularUser() {
        composeRule.setContent {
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
        assertEquals(0, composeRule.onAllNodesWithText("إدارة النظام").fetchSemanticsNodes().size)
    }

    @Test
    fun adminLoginAndFullAdminOperationsWorkOnlineAndEnforceOfflineCheck() = runTest {
        var online = true
        val transport = InMemoryAdminSupabaseTransport(defaultIsAdmin = true)
        SyncManager.setTestHooks(testTransport = transport, isOnline = { online })

        // 1. Admin logs in -> verified via profiles + is_current_admin
        val login = SyncManager.signInCloudCredentials(context, "admin@example.com", "adminpass123")
        assertTrue(login is AuthActionResult.Success)
        val adminAcc = (login as AuthActionResult.Success).account
        assertTrue(adminAcc.isAuthenticatedUser)
        assertTrue(adminAcc.isAdmin)

        // 2. Offline blocks admin actions cleanly while normal worker ops stay functional offline
        online = false
        val offlineAdminRes = SyncManager.adminLoadDashboardSnapshot(context)
        assertTrue(offlineAdminRes is AdminActionResult.Error)
        assertTrue((offlineAdminRes as AdminActionResult.Error).isOffline)

        // Normal worker operation continues offline
        SyncManager.enqueueTransaction(context, "عامل_1", Transaction(type = "SPENDING", amount = 1000.0))
        assertEquals(1, SyncDatabase.getInstance(context).syncDao().getPendingCountDirect())

        // 3. Online: Load snapshot
        online = true
        val snapRes = SyncManager.adminLoadDashboardSnapshot(context)
        assertTrue(snapRes is AdminActionResult.Success)
        val snap = (snapRes as AdminActionResult.Success).data
        assertEquals(1, snap.users.size)
        assertEquals(2, snap.plans.size)
        assertEquals(2, snap.payments.size)

        // 4. Suspend, Block, then Reopen user
        val suspendRes = SyncManager.adminUpdateUserAccess(
            context, "u-1", AccountStatus.SUSPENDED, System.currentTimeMillis() + 86_400_000L, 100, 3, "موقوف للمراجعة", "إيقاف مؤقت"
        )
        assertTrue(suspendRes is AdminActionResult.Success)
        assertEquals(AccountStatus.SUSPENDED, (suspendRes as AdminActionResult.Success).data.users.first().accountStatus)

        val blockRes = SyncManager.adminUpdateUserAccess(
            context, "u-1", AccountStatus.BLOCKED, System.currentTimeMillis(), 100, 0, "محظور", "حظر"
        )
        assertEquals(AccountStatus.BLOCKED, (blockRes as AdminActionResult.Success).data.users.first().accountStatus)

        val activateRes = SyncManager.adminManualActivateSubscription(context, "u-1", null, 365, "تفعيل سنوي يدوي")
        assertTrue(activateRes is AdminActionResult.Success)
        assertEquals(AccountStatus.ACTIVE, (activateRes as AdminActionResult.Success).data.users.first().accountStatus)

        // 5. Manage Plans (create & update/disable)
        val newPlanRes = SyncManager.adminManagePlan(
            context, null, "quarterly_pro", "اشتراك ربع سنوي", "90 يوم", "CUSTOM", 12.99, "USD", 90, 10.0, true
        )
        assertTrue(newPlanRes is AdminActionResult.Success)
        val quarterly = (newPlanRes as AdminActionResult.Success).data.plans.first { it.code == "quarterly_pro" }
        assertEquals(12.99, quarterly.price, 0.01)

        val disablePlanRes = SyncManager.adminManagePlan(
            context, quarterly.id, quarterly.code, quarterly.name, quarterly.description, quarterly.billingPeriod, 14.99, "SAR", 90, 0.0, false
        )
        val updatedQuarterly = (disablePlanRes as AdminActionResult.Success).data.plans.first { it.code == "quarterly_pro" }
        assertFalse(updatedQuarterly.isActive)
        assertEquals("SAR", updatedQuarterly.currency)

        // 6. Update trial config & WhatsApp instructions
        val trialRes = SyncManager.adminUpdateTrialConfig(
            context, "DAYS", 14, 50, "FIRST_USAGE", 2, "support@example.com", "967778383570", "تعليمات محدثة"
        )
        val cfg = (trialRes as AdminActionResult.Success).data.trialConfig
        assertEquals("DAYS", cfg.trialMode)
        assertEquals(14, cfg.defaultTrialDays)
        assertEquals(50, cfg.defaultOperationsLimit)

        // 7. Approve payment #1 & Reject payment #2 with reason
        val approveRes = SyncManager.adminReviewPayment(context, "pay-pending-1", "APPROVE", 30, null, "")
        assertEquals(PaymentStatus.APPROVED, (approveRes as AdminActionResult.Success).data.payments.first { it.id == "pay-pending-1" }.status)

        val rejectRes = SyncManager.adminReviewPayment(context, "pay-pending-2", "REJECT", null, null, "رقم الحوالة غير مطابق")
        val rejectedPay = (rejectRes as AdminActionResult.Success).data.payments.first { it.id == "pay-pending-2" }
        assertEquals(PaymentStatus.REJECTED, rejectedPay.status)
        assertEquals("رقم الحوالة غير مطابق", rejectedPay.adminRejectionReason)

        // 8. Audit log recorded all operations
        assertTrue(rejectRes.data.adminActions.size >= 7)

        // 9. Signing out resets admin privilege locally while keeping local worker data intact
        val signedOut = SyncManager.signOutCloudAccount(context)
        assertFalse(signedOut.isAdmin)
        assertFalse(signedOut.isAuthenticatedUser)
        assertEquals(1, SyncDatabase.getInstance(context).syncDao().getPendingCountDirect())
    }

    @Test
    fun grantReferralRewardPgrst202ShowsActionableArabicMessage() = runTest {
        val transport = InMemoryAdminSupabaseTransport(defaultIsAdmin = true)
        transport.nextGrantReferralResult = TransportCallResult.HttpError(
            code = 404,
            message = "{\"code\":\"PGRST202\",\"message\":\"Could not find the function public.grant_referral_reward in the schema cache\"}",
            isRetryable = false
        )
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true })

        val login = SyncManager.signInCloudCredentials(context, "admin@example.com", "AdminPass123!")
        assertTrue(login is AuthActionResult.Success)

        val res = SyncManager.adminGrantReferralReward(
            context,
            GrantReferralRewardRequest(
                invitedProfileId = "invited-1",
                rewardType = "DAYS",
                rewardValue = "10 أيام",
                rewardDays = 10,
                rewardTarget = "REFERRER",
                reason = "مكافأة تجريبية"
            )
        )
        assertTrue(res is AdminActionResult.Error)
        val msg = (res as AdminActionResult.Error).message
        assertTrue("Expected PGRST202 mention in Arabic error, got: $msg", msg.contains("PGRST202"))
        assertTrue("Expected SQL file mention in Arabic error, got: $msg", msg.contains("audit_and_referrals_upgrade.sql"))
        assertTrue("Expected Arabic reload schema guidance, got: $msg", msg.contains("grant_referral_reward"))
    }

    @Test
    fun grantReferralRewardDuplicateOrFalseResultIsRejected() = runTest {
        val transport = InMemoryAdminSupabaseTransport(defaultIsAdmin = true)
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true })

        val login = SyncManager.signInCloudCredentials(context, "admin@example.com", "AdminPass123!")
        assertTrue(login is AuthActionResult.Success)

        val req = GrantReferralRewardRequest(
            invitedProfileId = "invited-dup-1",
            rewardType = "DAYS",
            rewardValue = "7 أيام",
            rewardDays = 7,
            rewardTarget = "REFERRER",
            reason = "اختبار منع التكرار"
        )

        // 1) Transport returns Success(false) -> must NOT be reported as Success
        transport.nextGrantReferralResult = TransportCallResult.Success(false)
        val falseRes = SyncManager.adminGrantReferralReward(context, req)
        assertTrue("Success(false) must become AdminActionResult.Error", falseRes is AdminActionResult.Error)
        assertTrue((falseRes as AdminActionResult.Error).message.contains("مسبقاً"))

        // 2) Transport returns HttpError(409, already_granted) -> clear duplicate message
        transport.nextGrantReferralResult = TransportCallResult.HttpError(
            code = 409,
            message = "تم منح مكافأة هذه الدعوة مسبقاً ولا يمكن تكرارها.",
            isRetryable = false
        )
        val dupRes = SyncManager.adminGrantReferralReward(context, req)
        assertTrue(dupRes is AdminActionResult.Error)
        assertTrue((dupRes as AdminActionResult.Error).message.contains("مسبقاً"))
    }
}

private class InMemoryAdminSupabaseTransport(
    private val defaultIsAdmin: Boolean
) : FakeSupabaseTransport() {
    var nextGrantReferralResult: TransportCallResult<Boolean>? = null

    private var trialCfg = AdminTrialConfigDto()
    private val plans = mutableListOf(
        AdminPlanDto("plan-m", "monthly_pro", "الاشتراك الشهري", "شهري", "MONTHLY", 4.99, "USD", 30, 0.0, true, 1),
        AdminPlanDto("plan-y", "yearly_pro", "الاشتراك السنوي", "سنوي", "YEARLY", 39.99, "USD", 365, 33.0, true, 2)
    )
    private val users = mutableListOf(
        AdminUserDto(
            id = "u-1",
            localUserId = "loc-1",
            displayName = "محمد الصالح",
            phone = "777123456",
            accountStatus = AccountStatus.TRIAL,
            rawStatus = AccountStatus.TRIAL,
            accessUntilMs = System.currentTimeMillis() + 86_400_000L * 15,
            trialOperationsLimit = 150,
            trialOperationsUsed = 12
        )
    )
    private val payments = mutableListOf(
        AdminPaymentDto(
            id = "pay-pending-1",
            userId = "u-1",
            userName = "محمد الصالح",
            planName = "الاشتراك الشهري",
            billingPeriod = "MONTHLY",
            amount = 4.99,
            currency = "USD",
            status = PaymentStatus.PENDING_REVIEW,
            transferReference = "HW-101"
        ),
        AdminPaymentDto(
            id = "pay-pending-2",
            userId = "u-1",
            userName = "محمد الصالح",
            planName = "الاشتراك السنوي",
            billingPeriod = "YEARLY",
            amount = 39.99,
            currency = "USD",
            status = PaymentStatus.PENDING_REVIEW,
            transferReference = "HW-202"
        )
    )
    private val auditLog = mutableListOf<AdminActionLogDto>()

    private fun logAction(type: String, userId: String?, reason: String) {
        auditLog.add(
            0,
            AdminActionLogDto(
                id = "act-${auditLog.size + 1}",
                userId = userId,
                userName = users.firstOrNull { it.id == userId }?.displayName.orEmpty(),
                actionType = type,
                reason = reason,
                createdAtMs = System.currentTimeMillis()
            )
        )
    }

    override suspend fun fetchAccountStatus(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity
    ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
        ServerAccountStatus(
            profileId = "prof-1",
            localUserId = account.localUserId,
            accountStatus = AccountStatus.ACTIVE,
            canWrite = true,
            isAdmin = defaultIsAdmin,
            accessUntil = System.currentTimeMillis() + 86_400_000L * 30
        )
    )

    override suspend fun bootstrapOfflineAccount(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        firstInstall: LocalInstallEventEntity?
    ): TransportCallResult<ServerAccountStatus> = fetchAccountStatus(context, session, account)

    override suspend fun checkProfileIsAdmin(context: Context, session: SupabaseSession): TransportCallResult<Boolean> =
        TransportCallResult.Success(defaultIsAdmin)

    override suspend fun adminGetDashboardSnapshot(
        context: Context,
        session: SupabaseSession,
        paymentsLimit: Int,
        paymentsOffset: Int,
        actionsLimit: Int,
        actionsOffset: Int
    ): TransportCallResult<AdminDashboardSnapshot> {
        if (!defaultIsAdmin) return TransportCallResult.HttpError(403, "Forbidden: admin privilege required", false)
        val safePayOff = paymentsOffset.coerceIn(0, payments.size)
        val safePayEnd = (safePayOff + paymentsLimit).coerceIn(safePayOff, payments.size)
        val safeActOff = actionsOffset.coerceIn(0, auditLog.size)
        val safeActEnd = (safeActOff + actionsLimit).coerceIn(safeActOff, auditLog.size)
        val revByCurr = payments
            .filter { it.status == PaymentStatus.APPROVED || it.status == PaymentStatus.PAID }
            .groupBy { MoneyUtils.normalizePlanCurrency(it.currency) }
            .mapValues { (_, list) -> MoneyUtils.roundMoney2(list.sumOf { it.amount }) }
        return TransportCallResult.Success(
            AdminDashboardSnapshot(
                trialConfig = trialCfg,
                plans = plans.toList(),
                users = users.toList(),
                payments = payments.subList(safePayOff, safePayEnd).toList(),
                adminActions = auditLog.subList(safeActOff, safeActEnd).toList(),
                paymentsTotal = payments.size,
                actionsTotal = auditLog.size,
                revenueByCurrency = revByCurr
            )
        )
    }

    override suspend fun adminUpdateUserAccess(
        context: Context,
        session: SupabaseSession,
        userId: String,
        accountStatus: String,
        accessUntilMs: Long?,
        trialOperationsLimit: Int?,
        graceDays: Int,
        adminNote: String,
        reason: String
    ): TransportCallResult<Boolean> {
        if (!defaultIsAdmin) return TransportCallResult.HttpError(403, "Forbidden", false)
        val idx = users.indexOfFirst { it.id == userId }
        if (idx >= 0) {
            users[idx] = users[idx].copy(
                accountStatus = accountStatus,
                rawStatus = accountStatus,
                accessUntilMs = accessUntilMs,
                trialOperationsLimit = trialOperationsLimit,
                graceDays = graceDays,
                adminNote = adminNote
            )
            logAction("UPDATE_USER_ACCESS", userId, reason)
        }
        return TransportCallResult.Success(true)
    }

    override suspend fun adminManualActivateSubscription(
        context: Context,
        session: SupabaseSession,
        userId: String,
        planId: String?,
        customDays: Int?,
        reason: String
    ): TransportCallResult<Boolean> {
        if (!defaultIsAdmin) return TransportCallResult.HttpError(403, "Forbidden", false)
        val idx = users.indexOfFirst { it.id == userId }
        if (idx >= 0) {
            users[idx] = users[idx].copy(
                accountStatus = AccountStatus.ACTIVE,
                rawStatus = AccountStatus.ACTIVE,
                accessUntilMs = System.currentTimeMillis() + (customDays ?: 30) * 86_400_000L
            )
            logAction("MANUAL_ACTIVATE_SUBSCRIPTION", userId, reason)
        }
        return TransportCallResult.Success(true)
    }

    override suspend fun adminManagePlan(
        context: Context,
        session: SupabaseSession,
        id: String?,
        code: String,
        name: String,
        description: String,
        billingPeriod: String,
        price: Double,
        currency: String,
        durationDays: Int,
        discountPercent: Double,
        isActive: Boolean,
        currencyName: String,
        currencySymbol: String
    ): TransportCallResult<Boolean> {
        if (!defaultIsAdmin) return TransportCallResult.HttpError(403, "Forbidden", false)
        val idx = plans.indexOfFirst { (id != null && it.id == id) || it.code == code }
        val meta = MoneyUtils.getCurrencyMetadata(currency, currencyName, currencySymbol)
        val dto = AdminPlanDto(
            id = id ?: "plan-${plans.size + 1}",
            code = code,
            name = name,
            description = description,
            billingPeriod = billingPeriod,
            price = price,
            currency = currency,
            durationDays = durationDays,
            discountPercent = discountPercent,
            isActive = isActive,
            currencyName = meta.name,
            currencySymbol = meta.symbol
        )
        if (idx >= 0) plans[idx] = dto else plans.add(dto)
        logAction("MANAGE_PLAN", null, "حفظ باقة $name")
        return TransportCallResult.Success(true)
    }

    override suspend fun adminUpdateTrialConfig(
        context: Context,
        session: SupabaseSession,
        trialMode: String,
        defaultTrialDays: Int,
        defaultOperationsLimit: Int,
        startTrigger: String,
        defaultGraceDays: Int,
        supportContact: String,
        adminWhatsappNumber: String,
        transferInstructions: String
    ): TransportCallResult<Boolean> {
        if (!defaultIsAdmin) return TransportCallResult.HttpError(403, "Forbidden", false)
        trialCfg = AdminTrialConfigDto(
            trialMode, defaultTrialDays, defaultOperationsLimit, startTrigger, defaultGraceDays,
            supportContact, adminWhatsappNumber, transferInstructions
        )
        logAction("UPDATE_TRIAL_CONFIG", null, "تحديث التجربة والدفع")
        return TransportCallResult.Success(true)
    }

    override suspend fun adminReviewPayment(
        context: Context,
        session: SupabaseSession,
        paymentId: String,
        decision: String,
        customDays: Int?,
        customExpiresAtMs: Long?,
        rejectionReason: String
    ): TransportCallResult<Boolean> {
        if (!defaultIsAdmin) return TransportCallResult.HttpError(403, "Forbidden", false)
        val idx = payments.indexOfFirst { it.id == paymentId }
        if (idx >= 0) {
            val pay = payments[idx]
            if (decision.uppercase() == "APPROVE") {
                payments[idx] = pay.copy(status = PaymentStatus.APPROVED, paidAtMs = System.currentTimeMillis())
                logAction("APPROVE_PAYMENT", pay.userId, "موافقة على ${pay.transferReference}")
            } else {
                payments[idx] = pay.copy(status = PaymentStatus.REJECTED, adminRejectionReason = rejectionReason)
                logAction("REJECT_PAYMENT", pay.userId, rejectionReason)
            }
        }
        return TransportCallResult.Success(true)
    }

    override suspend fun adminGrantReferralReward(
        context: Context,
        session: SupabaseSession,
        request: GrantReferralRewardRequest
    ): TransportCallResult<Boolean> {
        if (!defaultIsAdmin) return TransportCallResult.HttpError(403, "Forbidden", false)
        return nextGrantReferralResult ?: TransportCallResult.Success(true)
    }
}
