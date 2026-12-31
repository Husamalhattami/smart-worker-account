package com.example

import android.content.Context
import android.net.Uri
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.*
import com.example.sync.*
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrialReadOnlyAndSecurityTest {

    private lateinit var context: Context
    private val oneDayMs = 86_400_000L

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        TestKeystoreSupport.install()
        SyncDatabase.resetInstanceForTests()
        context.deleteDatabase("core_sync_database")
        AppDatabase.closeDatabase()
        context.deleteDatabase("salary_database")
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        LicenseSecurityManager.clearForTests(context)
        SalaryRepository.setWriteAccessCheckerForTests(null)
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        WorkManager.getInstance(context).cancelAllWork()
        SalaryRepository.bindAppContext(context)
    }

    @After
    fun tearDown() {
        WorkManager.getInstance(context).cancelAllWork()
        SalaryRepository.setWriteAccessCheckerForTests(null)
        LicenseSecurityManager.clearForTests(context)
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        TestKeystoreSupport.uninstall()
    }

    @Test
    fun freshInstallDefaultsToSystemAutoThemeAndFiveDayTrial() = runTest {
        val defaultSettings = SalarySettings()
        assertEquals("SYSTEM", defaultSettings.themeMode)
        assertEquals(5L, SyncManager.DEFAULT_TRIAL_DAYS)
        assertEquals(20, SyncManager.DEFAULT_TRIAL_OPS_LIMIT)
        assertEquals(5, AdminTrialConfigDto().defaultTrialDays)
        assertEquals(20, AdminTrialConfigDto().defaultOperationsLimit)

        val fakeNow = 1_760_000_000_000L
        SyncManager.setTestHooks(wallClock = { fakeNow }, elapsedClock = { 10_000L })
        val account = SyncManager.ensureInitializedOffline(context)

        assertEquals(AccountStatus.TRIAL, account.accountStatus)
        assertEquals(5L * oneDayMs, account.trialEndsAt - account.trialStartedAt)
        assertEquals(5L, SyncManager.remainingTrialOrAccessDays(context, account))
        assertEquals(20, account.trialOperationsLimit)
        assertTrue(SyncManager.canPerformWriteOperation(context, account))
    }

    @Test
    fun readOnlyModeBlocksAllRepositoryWritesWhilePreservingReadsAfterExpiration() = runTest {
        var fakeWallMs = 1_760_000_000_000L
        var fakeElapsedMs = 5_000L
        SyncManager.setTestHooks(wallClock = { fakeWallMs }, elapsedClock = { fakeElapsedMs })

        val account = SyncManager.ensureInitializedOffline(context)
        assertTrue(SyncManager.canPerformWriteOperation(context, account))

        val db = AppDatabase.getDatabaseForUser(context, "عامل_اختبار_قراءة")
        val repo = SalaryRepository(
            salaryDao = db.salaryDao(),
            transactionDao = db.transactionDao(),
            currencyDao = db.currencyDao(),
            salaryHistoryDao = db.salaryHistoryDao(),
            leaveDao = db.leaveDao(),
            pieceTypeDao = db.pieceTypeDao()
        )

        // During active trial offline: writes succeed
        repo.insertOrUpdateSalarySettings(SalarySettings(employeeName = "عامل اختبار قراءة", monthlySalary = 90000.0))
        repo.insertTransaction(Transaction(type = "SPENDING", amount = 1500.0, voiceText = "غداء"))
        repo.insertPieceType(PieceType(name = "قطعة", unitPrice = 500.0))
        repo.insertLeave(LeaveRecord(startDate = fakeWallMs, reason = "إجازة"))
        repo.insertSalaryHistory(SalaryHistory(monthlySalary = 90000.0, dailyRate = 3000.0, effectiveStartDate = fakeWallMs))
        repo.insertCurrency(CurrencyItem(id = "TEST", name = "عملة اختبار", symbol = "T$", isCustom = true))

        assertEquals(1, repo.getAllTransactionsDirect().size)
        assertEquals(1, repo.getAllPieceTypesDirect().size)
        assertEquals(1, repo.getAllLeavesDirect().size)
        assertEquals(1, repo.getAllSalaryHistoriesDirect().size)

        val savedTx = repo.getAllTransactionsDirect().first()
        val savedPiece = repo.getAllPieceTypesDirect().first()
        val savedLeave = repo.getAllLeavesDirect().first()
        val savedHist = repo.getAllSalaryHistoriesDirect().first()

        // Advance past 15-day trial + 3 grace days -> expired
        fakeWallMs += 20L * oneDayMs
        fakeElapsedMs += 20L * oneDayMs
        val expiredNow = SyncManager.getAccountDirect(context)!!
        assertFalse(SyncManager.canPerformWriteOperation(context, expiredNow))

        // Reads MUST continue working in Read-Only mode
        assertEquals("عامل اختبار قراءة", repo.getSalarySettingsDirect()?.employeeName)
        assertEquals(1, repo.getAllTransactionsDirect().size)
        assertEquals(1, repo.getAllPieceTypesDirect().size)
        assertEquals(1, repo.getAllLeavesDirect().size)
        assertEquals(1, repo.getAllSalaryHistoriesDirect().size)

        // EVERY mutating method on SalaryRepository MUST throw WriteAccessBlockedException
        suspend fun assertBlocked(action: suspend () -> Unit) {
            try {
                action()
                fail("Expected WriteAccessBlockedException")
            } catch (e: WriteAccessBlockedException) {
                assertEquals(SyncManager.TRIAL_EXPIRED_MESSAGE, e.message)
            }
        }

        assertBlocked { repo.insertTransaction(Transaction(type = "DRAW", amount = 500.0)) }
        assertBlocked { repo.deleteTransaction(savedTx) }
        assertBlocked { repo.deleteTransactionById(savedTx.id) }
        assertBlocked { repo.deleteAllTransactions() }
        assertBlocked { repo.insertOrUpdateSalarySettings(SalarySettings(employeeName = "تعديل ممنوع")) }
        assertBlocked { repo.insertPieceType(PieceType(name = "ممنوع", unitPrice = 100.0)) }
        assertBlocked { repo.updatePieceType(savedPiece.copy(unitPrice = 999.0)) }
        assertBlocked { repo.deletePieceTypeById(savedPiece.id) }
        assertBlocked { repo.deleteAllPieceTypes() }
        assertBlocked { repo.insertLeave(LeaveRecord(startDate = fakeWallMs, reason = "ممنوع")) }
        assertBlocked { repo.updateLeave(savedLeave.copy(reason = "تعديل")) }
        assertBlocked { repo.deleteLeaveById(savedLeave.id) }
        assertBlocked { repo.deleteAllLeaves() }
        assertBlocked { repo.insertSalaryHistory(SalaryHistory(monthlySalary = 1.0, dailyRate = 1.0, effectiveStartDate = fakeWallMs)) }
        assertBlocked { repo.deleteSalaryHistoryById(savedHist.id) }
        assertBlocked { repo.deleteAllSalaryHistories() }
        assertBlocked { repo.insertCurrency(CurrencyItem(id = "BLK", name = "ممنوع", symbol = "X", isCustom = true)) }
        assertBlocked { repo.deleteCurrency(CurrencyItem(id = "TEST", name = "عملة اختبار", symbol = "T$", isCustom = true)) }

        // Existing rows remained untouched
        assertEquals(1, repo.getAllTransactionsDirect().size)
        assertEquals(1500.0, repo.getAllTransactionsDirect().first().amount, 0.01)

        // Admin activation from server unlocks writes even offline afterwards
        val activeStatus = ServerAccountStatus(
            profileId = "prof-active",
            localUserId = expiredNow.localUserId,
            accountStatus = AccountStatus.ACTIVE,
            canWrite = true,
            trialStartedAt = expiredNow.trialStartedAt,
            trialEndsAt = expiredNow.trialEndsAt,
            accessUntil = fakeWallMs + 30L * oneDayMs,
            activePlanName = "اشتراك شهري",
            serverNow = fakeWallMs
        )
        SyncManager.setTestHooks(
            testTransport = object : FakeSupabaseTransport() {
                override suspend fun fetchAccountStatus(
                    context: Context,
                    session: SupabaseSession,
                    account: LocalAccountEntity
                ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(activeStatus)
            },
            isOnline = { true },
            wallClock = { fakeWallMs },
            elapsedClock = { fakeElapsedMs }
        )
        val activated = SyncManager.refreshStatusFromServer(context)!!
        assertEquals(AccountStatus.ACTIVE, activated.accountStatus)

        SyncManager.setTestHooks(isOnline = { false }, wallClock = { fakeWallMs }, elapsedClock = { fakeElapsedMs })
        assertTrue(SyncManager.canPerformWriteOperation(context, activated))
        repo.insertTransaction(Transaction(type = "SPENDING", amount = 2200.0, voiceText = "بعد التفعيل"))
        assertEquals(2, repo.getAllTransactionsDirect().size)
    }

    @Test
    fun securityGuardsDetectLocalEscalationClockRewindAndAllowSideloadedApk() = runTest {
        var fakeWallMs = 1_760_000_000_000L
        var fakeElapsedMs = 10_000L
        SyncManager.setTestHooks(wallClock = { fakeWallMs }, elapsedClock = { fakeElapsedMs })

        val dao = SyncDatabase.getInstance(context).syncDao()
        val trialAcc = SyncManager.ensureInitializedOffline(context)

        // Simulate legitimate server lockdown -> seal updated to EXPIRED
        val expiredAcc = trialAcc.copy(
            accountStatus = AccountStatus.EXPIRED,
            trialEndsAt = fakeWallMs - oneDayMs,
            accessUntil = fakeWallMs - oneDayMs,
            graceDays = 0,
            graceUntil = null,
            canWrite = false
        )
        dao.upsertAccount(expiredAcc)
        LicenseSecurityManager.sealLicense(context, expiredAcc)
        assertFalse(LicenseSecurityManager.isLicenseTampered(context, expiredAcc))
        assertFalse(SyncManager.canPerformWriteOperation(context, expiredAcc))

        // Simulate attacker tampering Room SQLite directly (EXPIRED -> ACTIVE, +365 days)
        val tamperedSqlRow = expiredAcc.copy(
            accountStatus = AccountStatus.ACTIVE,
            accessUntil = fakeWallMs + 365L * oneDayMs,
            canWrite = true
        )
        dao.upsertAccount(tamperedSqlRow)
        assertTrue(LicenseSecurityManager.isLicenseTampered(context, tamperedSqlRow))
        assertEquals(AccountStatus.EXPIRED, SyncManager.evaluateEffectiveLocalAccess(context, tamperedSqlRow))
        assertFalse(SyncManager.canPerformWriteOperation(context, tamperedSqlRow))

        // Rewind device clock backwards by 20 days
        fakeWallMs -= 20L * oneDayMs
        val report = SyncManager.getAccountSecurityReport(context, expiredAcc)
        assertTrue(report.isClockRewindDetected)
        assertTrue(report.isSideloadAllowed)
        assertEquals(PlayIntegrityEvalState.SIDELOAD_ALLOWED, report.playIntegrityState)
    }

    @Test
    fun deterministicDeviceIdSurvivesPrefsClearWhenAndroidIdMatches() {
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "a1b2c3d4e5f60708")
        val idBeforeReinstall = DeviceIdentityProvider.getOrCreateDeviceId(context)
        assertTrue(idBeforeReinstall.startsWith("dev-"))

        // Clear preferences to simulate uninstall & reinstall on same physical device
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val idAfterReinstall = DeviceIdentityProvider.getOrCreateDeviceId(context)

        assertEquals(idBeforeReinstall, idAfterReinstall)
    }

    @Test
    fun formattedWhatsAppRequestContainsStructuredSectionsForIndividualAndEnterprise() {
        val now = 1_760_000_000_000L
        val account = LocalAccountEntity(
            localUserId = "usr-777",
            deviceId = "dev-777",
            displayName = "ياسر العامري",
            email = "yaser@example.com",
            phone = "777123456",
            trialStartedAt = now,
            trialEndsAt = now + 15L * oneDayMs,
            accessUntil = now + 15L * oneDayMs,
            adminWhatsappNumber = "967778383570",
            appVersion = "1.3.2",
            createdAt = now,
            accountTier = AccountTier.INDIVIDUAL,
            maxWorkers = 1
        )

        val indUrl = SyncManager.buildWhatsAppPaymentUrl(
            account = account,
            planName = "الباقة الشهرية",
            billingPeriod = "MONTHLY",
            amount = 4.99,
            currency = "USD",
            transferReference = "REF-100",
            userNote = "تحويل الكريمي",
            timestampMs = 1_760_000_000_000L
        )
        val indMsg = Uri.decode(indUrl.substringAfter("text="))
        assertTrue(indMsg.contains("طلب تفعيل اشتراك جديد"))
        assertTrue(indMsg.contains("بيانات المشترك:"))
        assertTrue(indMsg.contains("تفاصيل الباقة والاشتراك:"))
        assertTrue(indMsg.contains("تفاصيل الدفع والتحويل:"))
        assertTrue(indMsg.contains("فردي (عامل واحد)"))
        assertTrue(indMsg.contains("REF-100"))
        assertTrue(indMsg.contains("تحويل الكريمي"))
        assertTrue(indMsg.contains("4.99 USD"))

        val entUrl = SyncManager.buildWhatsAppPaymentUrl(
            account = account.copy(accountTier = AccountTier.ENTERPRISE, maxWorkers = 15),
            planName = "باقة المؤسسات",
            billingPeriod = "YEARLY",
            amount = 149.0,
            currency = "USD",
            transferReference = "REF-CORP",
            userNote = "",
            timestampMs = 1_760_000_000_000L,
            accountTier = AccountTier.ENTERPRISE,
            maxWorkers = 15
        )
        val entMsg = Uri.decode(entUrl.substringAfter("text="))
        assertTrue(entMsg.contains("مؤسسة (حتى 15 عمال)"))
        assertTrue(entMsg.contains("الباقة: باقة المؤسسات (سنوي)"))
        assertTrue(entMsg.contains("149.00 USD"))
    }
}
