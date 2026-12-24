package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.backup.BackupManager
import com.example.backup.CloudBackupManager
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.RestoreOutcome
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AccountStatus
import com.example.sync.AuthActionResult
import com.example.sync.CloudRecoveryOutcome
import com.example.sync.DeviceMetadata
import com.example.sync.LocalAccountEntity
import com.example.sync.LocalInstallEventEntity
import com.example.sync.RecoveredCloudData
import com.example.sync.ResolvedOAuthSession
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.SyncRunResult
import com.example.sync.TransportCallResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProductionAuthAndIsolationRegressionTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.databaseList()?.filter { it.startsWith("salary_") || it.startsWith("core_sync") }?.forEach {
            context.deleteDatabase(it)
        }
        context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("sync_time_guard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("app_security_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        com.example.sync.LicenseSecurityManager.clearForTests(context)
        com.example.data.SalaryRepository.setWriteAccessCheckerForTests(null)
        CloudBackupManager.resetStatusForTests(context)
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        com.example.data.SalaryRepository.setWriteAccessCheckerForTests(null)
        com.example.sync.LicenseSecurityManager.clearForTests(context)
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
    }

    @Test
    fun yemeniPhoneVariantsCanonicalizeConsistentlyWithValidRfcDomain() {
        val variants = listOf(
            "778383570",
            "0778383570",
            "967778383570",
            "+967778383570",
            "00967778383570",
            "٧٧٨٣٨٣٥٧٠",
            "٠٧٧٨٣٨٣٥٧٠",
            "+٩٦٧ ٧٧٨-٣٨٣-٥٧٠"
        )
        variants.forEach { raw ->
            assertTrue("Should accept $raw", SupabaseClient.isValidAuthContact(raw))
            val (email, canonicalPhone) = SupabaseClient.normalizeAuthEmail(raw)
            assertEquals("user_967778383570@phone.smartworker.app", email)
            assertEquals("+967778383570", canonicalPhone)
            assertFalse("Must never use .local reserved TLD", email.endsWith(".local"))
            assertTrue(SupabaseClient.isSyntheticPhoneEmail(email))
        }

        assertTrue(SupabaseClient.isValidEmailAddress("worker@example.com"))
        assertFalse("Phone numbers must not pass the email registration validator", SupabaseClient.isValidEmailAddress("778383570"))
        assertFalse("Synthetic phone aliases are not user-entered email addresses", SupabaseClient.isValidEmailAddress("user_967778383570@phone.smartworker.app"))

        val legacyAliases = SupabaseClient.buildLegacyPhoneSignInAliases(
            "778383570",
            "user_967778383570@phone.smartworker.app"
        )
        assertTrue(legacyAliases.contains("user_778383570@smartworker.local"))
        assertTrue(legacyAliases.contains("user_plus967778383570@smartworker.local"))
    }

    @Test
    fun newAccountCreationDoesNotUploadUntouchedDefaultOrOtherUserDataAndEmptyRestoreReturnsEmpty() = runBlocking {
        val nowMs = 1_766_000_000_000L

        // Pre-populate untouched default worker & stale legacy DB + prior user's worker
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putStringSet("registered_users", setOf("حساب_افتراضي", "عامل_مستخدم_قديم"))
            .putString("active_user", "عامل_مستخدم_قديم")
            .putString(SyncManager.KEY_CLOUD_OWNER_USER_ID, "old-user-uid")
            .commit()

        val oldWorkerDb = AppDatabase.getDatabaseForUser(context, "عامل_مستخدم_قديم")
        oldWorkerDb.salaryDao().insertOrUpdateSalarySettings(
            SalarySettings(id = 1, employeeName = "عامل_مستخدم_قديم", monthlySalary = 250_000.0)
        )
        oldWorkerDb.transactionDao().insertTransaction(
            Transaction(type = "SPENDING", amount = 5000.0, timestamp = nowMs, clientUuid = UUID.randomUUID().toString())
        )
        val untouchedDb = AppDatabase.getDatabaseForUser(context, "حساب_افتراضي")
        untouchedDb.salaryDao().insertOrUpdateSalarySettings(SalarySettings(id = 1, employeeName = "حساب_افتراضي"))

        var uploadedEvents = mutableListOf<String>()
        val newUserSession = SupabaseSession(
            accessToken = "tok-new-user",
            refreshToken = "ref-new-user",
            userId = "new-user-uid",
            expiresAtMs = nowMs + 3_600_000L,
            isAnonymous = false,
            email = "user_967778383570@phone.smartworker.app"
        )

        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession = newUserSession

            override suspend fun signUpWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String,
                displayName: String,
                phone: String
            ): TransportCallResult<SupabaseSession> = TransportCallResult.Success(newUserSession)

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    found = true,
                    localUserId = account.localUserId,
                    displayName = "Husam Alhattami",
                    phone = "+967778383570",
                    accountStatus = AccountStatus.TRIAL,
                    canWrite = true,
                    serverNow = nowMs
                )
            )

            override suspend fun processSyncBatch(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                events: List<com.example.sync.SyncQueueItemEntity>
            ): TransportCallResult<ServerAccountStatus> {
                uploadedEvents.addAll(events.map { "${it.entityType}:${it.localEntityKey}" })
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        found = true,
                        localUserId = account.localUserId,
                        accountStatus = AccountStatus.TRIAL,
                        canWrite = true,
                        serverNow = nowMs,
                        ackedEventIds = events.map { it.eventId }.toSet()
                    )
                )
            }

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> = TransportCallResult.Success(
                RecoveredCloudData(found = true)
            )

            override suspend fun listCloudBackupObjects(
                context: Context,
                session: SupabaseSession,
                folderPrefix: String
            ): TransportCallResult<List<String>> = TransportCallResult.Success(emptyList())

            override suspend fun downloadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String
            ): TransportCallResult<ByteArray> = TransportCallResult.HttpError(404, "Not found", false)
        }

        SyncManager.setTestHooks(testTransport = transport, wallClock = { nowMs }, isOnline = { true })

        val regRes = SyncManager.registerCloudCredentials(
            context = context,
            displayName = "Husam Alhattami",
            emailOrPhone = "778383570",
            password = "password123",
            referredByCode = "SW-3DF707"
        )
        assertTrue(regRes is AuthActionResult.Success)
        assertTrue("New user registration must NEVER upload previous user or untouched placeholder data: $uploadedEvents", uploadedEvents.isEmpty())
        assertTrue("Previous user's workers must be wiped", prefs.getStringSet("registered_users", emptySet()).orEmpty().isEmpty())

        // Sync after registration must also upload zero leaked operations
        val syncRes = SyncManager.syncNow(context)
        assertTrue(syncRes is SyncRunResult.Success)
        assertTrue(uploadedEvents.isEmpty())

        // Explicit restore on this brand-new empty account must return Error(RECOVER-EMPTY) and ZERO phantom workers
        val recoverRes = SyncManager.recoverCloudDataNow(context)
        assertTrue("Empty brand-new cloud account should report RECOVER-EMPTY instead of leaking local workers", recoverRes is CloudRecoveryOutcome.Error)
        assertTrue((recoverRes as CloudRecoveryOutcome.Error).message.contains("RECOVER-EMPTY"))
        assertTrue(prefs.getStringSet("registered_users", emptySet()).orEmpty().isEmpty())
    }

    @Test
    fun storageRestoreRejectsForeignOwnerBackupPayload() = runBlocking {
        val foreignPayload = GzipJsonBackupPayload(
            createdAtMs = 1_766_000_000_000L,
            activeUser = "عامل_أجنبي",
            registeredUsers = listOf("عامل_أجنبي"),
            workers = listOf(
                com.example.backup.GzipJsonWorkerPayload(
                    workerName = "عامل_أجنبي",
                    employeeName = "عامل_أجنبي",
                    settings = SalarySettings(id = 1, employeeName = "عامل_أجنبي"),
                    transactions = emptyList(),
                    salaryHistories = emptyList(),
                    leaves = emptyList(),
                    pieceTypes = emptyList(),
                    currencies = emptyList()
                )
            ),
            ownerUserId = "owner-A-uid",
            ownerEmail = "ownerA@gmail.com"
        )
        val foreignBytes = CompressedJsonBackupCodec.encodeToGzipBytes(foreignPayload)

        val sessionB = SupabaseSession(
            accessToken = "tok-b",
            refreshToken = "ref-b",
            userId = "owner-B-uid",
            expiresAtMs = System.currentTimeMillis() + 3_600_000L,
            isAnonymous = false,
            email = "ownerB@gmail.com"
        )
        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession = sessionB
            override suspend fun listCloudBackupObjects(
                context: Context,
                session: SupabaseSession,
                folderPrefix: String
            ): TransportCallResult<List<String>> = TransportCallResult.Success(listOf("${session.userId}/latest_backup.json.gz"))

            override suspend fun downloadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String
            ): TransportCallResult<ByteArray> = TransportCallResult.Success(foreignBytes)
        }
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true })

        val outcome = CloudBackupManager.downloadAndRestoreStorageOnly(context, sessionB)
        assertTrue(outcome is RestoreOutcome.Error)
        assertTrue((outcome as RestoreOutcome.Error).reason.contains("CLOUDBKP-OWNER-MISMATCH"))
    }

    @Test
    fun googleOAuthPkceCallbackExchangesAuthCodeForSessionCleanly() = runBlocking {
        val nowMs = 1_766_000_000_000L
        val authUrl = SupabaseClient.buildGoogleOAuthAuthorizeUrl(context)
        assertTrue(authUrl.contains("code_challenge="))
        assertTrue(authUrl.contains("code_challenge_method=s256"))
        assertTrue(authUrl.contains("prompt=select_account"))

        var exchangedVerifier = ""
        val oauthSession = SupabaseSession(
            accessToken = "oauth-pkce-access",
            refreshToken = "oauth-pkce-refresh",
            userId = "google-pkce-uid",
            expiresAtMs = nowMs + 3_600_000L,
            isAnonymous = false,
            email = "user.google@gmail.com"
        )
        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession = oauthSession
            override suspend fun exchangeOAuthCodeForSession(
                context: Context,
                authCode: String,
                codeVerifier: String
            ): TransportCallResult<ResolvedOAuthSession> {
                exchangedVerifier = codeVerifier
                return TransportCallResult.Success(ResolvedOAuthSession(oauthSession, "Google User"))
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    found = true,
                    localUserId = account.localUserId,
                    displayName = "Google User",
                    email = session.email,
                    accountStatus = AccountStatus.TRIAL,
                    canWrite = true,
                    serverNow = nowMs
                )
            )

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> = TransportCallResult.Success(
                RecoveredCloudData(found = true)
            )
        }
        SyncManager.setTestHooks(testTransport = transport, wallClock = { nowMs }, isOnline = { true })

        val callbackUri = Uri.parse("smartworker://auth/callback?code=pkce_code_abc123")
        val res = SyncManager.completeGoogleSignIn(context, callbackUri)
        assertTrue("PKCE callback should succeed: $res", res is AuthActionResult.Success)
        assertTrue("PKCE code_verifier must be sent cleanly", exchangedVerifier.length >= 40)
        assertEquals("google-pkce-uid", (res as AuthActionResult.Success).account.supabaseUserId)
    }
}
