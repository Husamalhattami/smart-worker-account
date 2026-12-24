package com.example

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.sync.AccountStatus
import com.example.sync.DeviceMetadata
import com.example.sync.LocalAccountEntity
import com.example.sync.LocalInstallEventEntity
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.util.AdMobManager
import com.example.util.GeminiClient
import com.example.util.LocalArabicParser
import com.example.util.PdfPrintHelper
import com.example.util.ReminderAlarmReceiver
import com.example.viewmodel.SalaryViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppAuditRegressionTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        AdMobManager.resetInitializationForTesting()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.databaseList().forEach { context.deleteDatabase(it) }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        AdMobManager.resetInitializationForTesting()
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun adMobInitGuardPreventsDuplicateInitialization() {
        assertFalse(AdMobManager.isInitializedForTesting())
        AdMobManager.init(context)
        assertTrue(AdMobManager.isInitializedForTesting())

        // Subsequent call must remain idempotent and never throw
        AdMobManager.init(context)
        assertTrue(AdMobManager.isInitializedForTesting())
    }

    @Test
    fun reminderAlarmReceiverResolvesActiveWorkerDatabaseAndHandlesMissingNotificationPermission() = runTest {
        val workerName = "علي الحداد"
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            .edit()
            .putStringSet("registered_users", setOf(workerName))
            .putString("active_user", workerName)
            .commit()

        val workerDb = AppDatabase.getDatabaseForUser(context, workerName)
        workerDb.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(
                id = 1,
                employeeName = workerName,
                dailyReminderEnabled = true,
                dailyReminderHour = 9,
                dailyReminderMinute = 15
            )
        )

        val receiver = ReminderAlarmReceiver()
        val resolvedDb = receiver.resolveActiveWorkerDatabase(context)
        val loaded = resolvedDb.salaryDao().getSalarySettingsDirect()
        assertNotNull(loaded)
        assertEquals(workerName, loaded?.employeeName)
        assertEquals(9, loaded?.dailyReminderHour)
        assertEquals(15, loaded?.dailyReminderMinute)

        // Should safely skip notification on SDK 34 without POST_NOTIFICATIONS instead of crashing
        receiver.showNotification(context, loaded!!)
    }

    @Test
    fun geminiClientSkipsPlaceholderOrBlankKeyAndLocalParserHandlesArabic() = runTest {
        assertFalse(GeminiClient.hasUsableApiKey(""))
        assertFalse(GeminiClient.hasUsableApiKey("   "))
        assertFalse(GeminiClient.hasUsableApiKey("MY_GEMINI_API_KEY"))
        assertFalse(GeminiClient.hasUsableApiKey("YOUR_API_KEY_HERE"))
        assertTrue(GeminiClient.hasUsableApiKey("AIzaSyRealLookingTestToken12345"))

        if (!GeminiClient.hasUsableApiKey()) {
            assertNull(GeminiClient.parseArabicVoiceText("صرفت 500 غداء"))
        }

        val parsed = LocalArabicParser.parse("صرفت 500 حق الغداء")
        assertEquals("SPENDING", parsed.type)
        assertEquals(500.0, parsed.amount, 0.01)
    }

    @Test
    fun pdfPrintHelperUnwrapsNestedContextWrapperToFindActivity() {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        val wrappedOnce = ContextWrapper(activity)
        val wrappedTwice = ContextWrapper(wrappedOnce)

        assertSame(activity, PdfPrintHelper.findActivity(wrappedTwice))
        assertNull(PdfPrintHelper.findActivity(context))
    }

    @Test
    fun toggleWorkPauseEnforcesWriteAccessAndEnqueuesWorkerSync() = runTest {
        val workerName = "فهد السالم"
        val now = System.currentTimeMillis()
        var serverCanWrite = true
        SyncManager.setTestHooks(
            testTransport = object : FakeSupabaseTransport() {
                override suspend fun bootstrapOfflineAccount(
                    context: Context,
                    session: SupabaseSession,
                    account: LocalAccountEntity,
                    device: DeviceMetadata,
                    firstInstall: LocalInstallEventEntity?
                ) = TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-1",
                        localUserId = account.localUserId,
                        accountStatus = if (serverCanWrite) AccountStatus.TRIAL else AccountStatus.EXPIRED,
                        canWrite = serverCanWrite,
                        trialStartedAt = account.trialStartedAt,
                        trialEndsAt = if (serverCanWrite) now + 86_400_000L * 10 else now - 60_000L,
                        accessUntil = if (serverCanWrite) now + 86_400_000L * 10 else now - 60_000L,
                        serverNow = now
                    )
                )

                override suspend fun fetchAccountStatus(
                    context: Context,
                    session: SupabaseSession,
                    account: LocalAccountEntity
                ) = TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-1",
                        localUserId = account.localUserId,
                        accountStatus = if (serverCanWrite) AccountStatus.TRIAL else AccountStatus.EXPIRED,
                        canWrite = serverCanWrite,
                        trialStartedAt = account.trialStartedAt,
                        trialEndsAt = if (serverCanWrite) now + 86_400_000L * 10 else now - 60_000L,
                        accessUntil = if (serverCanWrite) now + 86_400_000L * 10 else now - 60_000L,
                        serverNow = now
                    )
                )
            },
            isOnline = { true },
            wallClock = { now }
        )
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
            .edit()
            .putStringSet("registered_users", setOf(workerName))
            .putString("active_user", workerName)
            .commit()

        val workerDb = AppDatabase.getDatabaseForUser(context, workerName)
        workerDb.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(
                id = 1,
                employeeName = workerName,
                monthlySalary = 120000.0,
                startWorkDate = now - 86_400_000L * 5,
                isWorkPaused = false
            )
        )

        val syncDb = SyncDatabase.getInstance(context)
        syncDb.syncDao().upsertAccount(
            LocalAccountEntity(
                localUserId = "test-user-1",
                deviceId = "device-test-1",
                email = "test@example.com",
                trialStartedAt = now - 86_400_000L * 2,
                trialEndsAt = now + 86_400_000L * 10,
                accountStatus = AccountStatus.TRIAL,
                accessUntil = now + 86_400_000L * 10,
                canWrite = true,
                lastServerVerifiedAt = now,
                appVersion = "1.3.3",
                createdAt = now - 86_400_000L * 2
            )
        )

        val store = ViewModelStore()
        try {
            val vm = ViewModelProvider(
                store,
                ViewModelProvider.AndroidViewModelFactory.getInstance(context as Application)
            )[SalaryViewModel::class.java]
            delay(150)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            vm.toggleWorkPause(true)
            var pausedSettings: SalarySettings? = null
            repeat(20) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                pausedSettings = AppDatabase.getDatabaseForUser(context, workerName)
                    .salaryDao()
                    .getSalarySettingsDirect()
                if (pausedSettings?.isWorkPaused == true) return@repeat
                delay(50)
            }
            assertTrue("Pause action did not persist work-paused state", pausedSettings?.isWorkPaused == true)
            assertNotNull(pausedSettings?.stopWorkDate)
            assertEquals("PENDING", pausedSettings?.syncState)

            val queued = syncDb.syncDao().getAllQueueItemsDirect()
            assertTrue(
                "Expected a WORKER sync item queued after toggleWorkPause; queued=${queued.map { it.entityType + "/" + it.operation }}",
                queued.any { item -> item.entityType == "WORKER" && item.operation == "UPSERT" }
            )

            // Now mark account expired/read-only and verify toggleWorkPause enforces write access
            serverCanWrite = false
            syncDb.syncDao().upsertAccount(
                syncDb.syncDao().getAccountDirect()!!.copy(
                    accountStatus = AccountStatus.EXPIRED,
                    canWrite = false,
                    accessUntil = now - 60_000L,
                    trialEndsAt = now - 60_000L
                )
            )
            delay(150)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            vm.toggleWorkPause(false)
            delay(250)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            val stillPausedSettings = AppDatabase.getDatabaseForUser(context, workerName)
                .salaryDao()
                .getSalarySettingsDirect()
            assertTrue(
                "Expired/read-only account must not unpause work; state=${stillPausedSettings?.isWorkPaused}",
                stillPausedSettings?.isWorkPaused == true
            )
        } finally {
            store.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
