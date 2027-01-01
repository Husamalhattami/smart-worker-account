package com.example

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.backup.CloudBackupManager
import com.example.backup.CloudBackupOutcome
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.RestoreOutcome
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AuthActionResult
import com.example.sync.DeviceMetadata
import com.example.sync.LicenseSecurityManager
import com.example.sync.LocalAccountEntity
import com.example.sync.LocalInstallEventEntity
import com.example.sync.RecoveredCloudData
import com.example.sync.ServerAccountStatus
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncDatabase
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.ui.AccountSyncDialog
import com.example.ui.CloudAuthDialog
import com.example.ui.PhoneWithCarrierBadge
import com.example.util.PhoneCountryAndCarrierHelper
import com.example.util.YemenTelecomCarrier
import com.example.viewmodel.PasswordResetStep
import com.example.viewmodel.PasswordResetUiState
import com.example.viewmodel.PhoneLinkStep
import com.example.viewmodel.PhoneLinkUiState
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneProfileLinkingAndRecoveryTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        TestKeystoreSupport.install()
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
        LicenseSecurityManager.clearForTests(context)
        com.example.data.SalaryRepository.setWriteAccessCheckerForTests(null)
        CloudBackupManager.resetStatusForTests(context)
        SyncManager.resetTestHooks()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
    }

    @After
    fun tearDown() {
        try {
            androidx.work.WorkManager.getInstance(context).cancelAllWork()
        } catch (_: Exception) {
        }
        com.example.data.SalaryRepository.setWriteAccessCheckerForTests(null)
        LicenseSecurityManager.clearForTests(context)
        SyncManager.resetTestHooks()
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        TestKeystoreSupport.uninstall()
    }

    @Test
    fun emailAndPhoneLoginsResolveToSameCanonicalAdminProfileWithoutWipingLocalData() = runBlocking {
        val nowMs = 1_766_500_000_000L
        val emailUid = "uid-email-admin"
        val phoneUid = "uid-phone-admin"
        val canonicalProfileId = "prof-admin-1"
        val linkedUids = listOf(emailUid, phoneUid)
        val cloudObjects = mutableMapOf<String, ByteArray>()
        var currentSession: SupabaseSession? = null

        fun buildStatus(localUserId: String): ServerAccountStatus = ServerAccountStatus(
            profileId = canonicalProfileId,
            localUserId = localUserId,
            displayName = "حسام الحطامي",
            email = "husam770315173@gmail.com",
            phone = "+967770315173",
            accountStatus = "ACTIVE",
            canWrite = true,
            isAdmin = true,
            trialStartedAt = nowMs - 86_400_000L,
            trialEndsAt = nowMs + 14L * 86_400_000L,
            accessUntil = nowMs + 365L * 86_400_000L,
            serverNow = nowMs,
            ownerAuthUserId = emailUid,
            linkedAuthUserIds = linkedUids
        )

        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = currentSession
            override fun clearSession(context: Context) { currentSession = null }
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
                currentSession?.let { TransportCallResult.Success(it) }
                    ?: TransportCallResult.HttpError(401, "No session", false)

            override suspend fun signInWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String
            ): TransportCallResult<SupabaseSession> {
                val sess = if (emailOrPhone.contains("@")) {
                    SupabaseSession("tok-email", "ref-email", emailUid, nowMs + 3600_000L, false, email = emailOrPhone)
                } else {
                    SupabaseSession("tok-phone", "ref-phone", phoneUid, nowMs + 3600_000L, false, phone = "+967770315173")
                }
                currentSession = sess
                SupabaseClient.saveSession(context, sess)
                return TransportCallResult.Success(sess)
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(buildStatus(account.localUserId))

            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(buildStatus(account.localUserId))

            override suspend fun checkProfileIsAdmin(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<Boolean> = TransportCallResult.Success(true)

            override suspend fun pullUserCloudData(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<RecoveredCloudData> = TransportCallResult.Success(RecoveredCloudData(found = true))

            override suspend fun uploadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String,
                bytes: ByteArray
            ): TransportCallResult<String> {
                cloudObjects[objectPath] = bytes
                return TransportCallResult.Success(objectPath)
            }

            override suspend fun listCloudBackupObjects(
                context: Context,
                session: SupabaseSession,
                folderPrefix: String
            ): TransportCallResult<List<String>> {
                return TransportCallResult.Success(
                    cloudObjects.keys.filter { it.startsWith("$folderPrefix/") }.sorted()
                )
            }

            override suspend fun downloadCloudBackupBytes(
                context: Context,
                session: SupabaseSession,
                objectPath: String
            ): TransportCallResult<ByteArray> {
                val data = cloudObjects[objectPath]
                    ?: return TransportCallResult.HttpError(404, "Not found", false)
                return TransportCallResult.Success(data)
            }
        }

        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })

        // 1. Sign in with Email admin account
        val emailRes = SyncManager.signInCloudCredentials(context, "husam770315173@gmail.com", "AdminPass#1")
        assertTrue(emailRes is AuthActionResult.Success)
        val emailAcc = (emailRes as AuthActionResult.Success).account
        assertTrue(emailAcc.isAdmin)
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        assertEquals(canonicalProfileId, prefs.getString(SyncManager.KEY_CANONICAL_PROFILE_ID, ""))

        // Create local worker and upload cloud backup
        prefs.edit().putStringSet("registered_users", setOf("عامل الخادم")).putString("active_user", "عامل الخادم").commit()
        val wDb = AppDatabase.getDatabaseForUser(context, "عامل الخادم")
        wDb.salaryDao().insertOrUpdateSalarySettings(SalarySettings(id = 1, employeeName = "عامل الخادم", monthlySalary = 120000.0))
        wDb.transactionDao().insertTransaction(Transaction(type = "SPENDING", amount = 2500.0, voiceText = "فطور", timestamp = nowMs))

        val backupOutcome = CloudBackupManager.performCloudBackup(context, force = true)
        assertTrue("Expected backup success, got $backupOutcome", backupOutcome is CloudBackupOutcome.Success)
        assertTrue(
            "Backup must be saved under canonical owner folder $emailUid",
            cloudObjects.keys.any { it.startsWith("$emailUid/") }
        )

        // 2. Switch directly to linked Phone identity -> MUST NOT wipe local worker data!
        val phoneSameDeviceRes = SyncManager.signInCloudCredentials(context, "+967770315173", "AdminPass#1")
        assertTrue(phoneSameDeviceRes is AuthActionResult.Success)
        val phoneSameAcc = (phoneSameDeviceRes as AuthActionResult.Success).account
        assertTrue(phoneSameAcc.isAdmin)
        assertEquals(canonicalProfileId, prefs.getString(SyncManager.KEY_CANONICAL_PROFILE_ID, ""))
        assertTrue(
            "Switching between linked auth identities must preserve existing local worker DBs",
            prefs.getStringSet("registered_users", emptySet())!!.contains("عامل الخادم")
        )

        // 3. Fresh device login ONLY with Phone (secondary UID) -> must find canonical backup under emailUid!
        currentSession = null
        SyncDatabase.resetInstanceForTests()
        AppDatabase.closeDatabase()
        context.databaseList()?.filter { it.startsWith("salary_") || it.startsWith("core_sync") }?.forEach {
            context.deleteDatabase(it)
        }
        prefs.edit().clear().commit()
        context.getSharedPreferences("sync_identity_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        LicenseSecurityManager.clearForTests(context)

        val freshPhoneRes = SyncManager.signInCloudCredentials(context, "770315173", "AdminPass#1")
        assertTrue("Fresh phone login must succeed: $freshPhoneRes", freshPhoneRes is AuthActionResult.Success)
        val freshSuccess = freshPhoneRes as AuthActionResult.Success
        assertTrue(freshSuccess.account.isAdmin)
        assertEquals(canonicalProfileId, prefs.getString(SyncManager.KEY_CANONICAL_PROFILE_ID, ""))
        assertEquals(1, freshSuccess.recoveredWorkersCount)
        assertTrue(
            prefs.getStringSet("registered_users", emptySet())!!.contains("عامل الخادم")
        )

        // 4. Security check: foreign unlinked owner payload is still rejected with CLOUDBKP-OWNER-MISMATCH
        val foreignPayload = CompressedJsonBackupCodec.encodeToGzipBytes(
            GzipJsonBackupPayload(
                createdAtMs = nowMs,
                activeUser = "عامل_أجنبي",
                registeredUsers = listOf("عامل_أجنبي"),
                workers = listOf(
                    com.example.backup.GzipJsonWorkerPayload(
                        workerName = "عامل_أجنبي",
                        employeeName = "عامل_أجنبي",
                        settings = SalarySettings(id = 1, employeeName = "عامل_أجنبي", monthlySalary = 90000.0),
                        transactions = emptyList(),
                        salaryHistories = emptyList(),
                        leaves = emptyList(),
                        pieceTypes = emptyList(),
                        currencies = emptyList()
                    )
                ),
                ownerUserId = "uid-attacker-foreign",
                ownerEmail = "attacker@example.com"
            )
        )
        cloudObjects["$emailUid/latest_backup.json.gz"] = foreignPayload
        val mismatchRes = CloudBackupManager.restoreLatestCloudBackup(context)
        assertTrue(mismatchRes is RestoreOutcome.Error)
        assertTrue((mismatchRes as RestoreOutcome.Error).reason.contains("CLOUDBKP-OWNER-MISMATCH"))
    }

    @Test
    fun inAppPhoneLinkingSupportsDirectChangeAnd422ChallengeFallbackWithSessionRestore() = runBlocking {
        val nowMs = 1_766_500_000_000L
        val emailUid = "uid-email-main"
        val existingPhoneUid = "uid-phone-stray"
        val emailSession = SupabaseSession("tok-email", "ref-email", emailUid, nowMs + 3600_000L, false, email = "admin@example.com")
        var activeSession: SupabaseSession? = emailSession
        var linkedPhoneOnServer = ""
        var simulate422PhoneExists = false
        var failChallengeRpc = false

        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession? = SupabaseClient.getSavedSession(context)
            override fun clearSession(context: Context) { SupabaseClient.clearSession(context) }
            override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> =
                SupabaseClient.getSavedSession(context)?.let { TransportCallResult.Success(it) }
                    ?: TransportCallResult.HttpError(401, "No session", false)

            override suspend fun sendLinkPhoneOtp(
                context: Context,
                session: SupabaseSession,
                phoneE164: String
            ): TransportCallResult<Boolean> {
                if (simulate422PhoneExists) {
                    return TransportCallResult.HttpError(422, """{"error_code":"phone_exists","msg":"Phone number already registered"}""", false)
                }
                return TransportCallResult.Success(true)
            }

            override suspend fun verifyPhoneChangeOtp(
                context: Context,
                phoneE164: String,
                otpCode: String
            ): TransportCallResult<SupabaseSession> {
                val updated = SupabaseClient.getSavedSession(context)!!.copy(phone = phoneE164)
                SupabaseClient.saveSession(context, updated)
                return TransportCallResult.Success(updated)
            }

            override suspend fun linkCurrentAuthPhoneIdentity(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<ServerAccountStatus> {
                linkedPhoneOnServer = session.phone
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-admin-1",
                        localUserId = "loc-admin-1",
                        displayName = "حسام",
                        email = "admin@example.com",
                        phone = linkedPhoneOnServer,
                        phoneVerified = true,
                        phoneVerifiedAt = nowMs,
                        accountStatus = "ACTIVE",
                        canWrite = true,
                        isAdmin = true,
                        accessUntil = nowMs + 365L * 86_400_000L,
                        serverNow = nowMs,
                        ownerAuthUserId = emailUid,
                        linkedAuthUserIds = listOf(emailUid)
                    )
                )
            }

            override suspend fun createPhoneLinkChallenge(
                context: Context,
                session: SupabaseSession,
                phoneE164: String
            ): TransportCallResult<String> {
                return TransportCallResult.Success("secret-challenge-xyz")
            }

            override suspend fun sendPhoneOtp(
                context: Context,
                phoneE164: String,
                createUser: Boolean,
                templateKey: String
            ): TransportCallResult<Boolean> {
                assertEquals("OTP_PHONE_VERIFICATION", templateKey)
                return TransportCallResult.Success(true)
            }

            override suspend fun verifyPhoneOtp(
                context: Context,
                phoneE164: String,
                otpCode: String
            ): TransportCallResult<SupabaseSession> {
                val straySession = SupabaseSession("tok-stray", "ref-stray", existingPhoneUid, nowMs + 3600_000L, false, phone = phoneE164)
                SupabaseClient.saveSession(context, straySession)
                return TransportCallResult.Success(straySession)
            }

            override suspend fun completePhoneLinkChallenge(
                context: Context,
                session: SupabaseSession,
                challengeSecret: String
            ): TransportCallResult<ServerAccountStatus> {
                if (failChallengeRpc) {
                    return TransportCallResult.HttpError(400, "challenge_expired", false)
                }
                linkedPhoneOnServer = session.phone
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        profileId = "prof-admin-1",
                        localUserId = "loc-admin-1",
                        displayName = "حسام",
                        email = "admin@example.com",
                        phone = linkedPhoneOnServer,
                        phoneVerified = true,
                        phoneVerifiedAt = nowMs,
                        accountStatus = "ACTIVE",
                        canWrite = true,
                        isAdmin = true,
                        accessUntil = nowMs + 365L * 86_400_000L,
                        serverNow = nowMs,
                        ownerAuthUserId = emailUid,
                        linkedAuthUserIds = listOf(emailUid, existingPhoneUid)
                    )
                )
            }

            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(
                ServerAccountStatus(
                    profileId = "prof-admin-1",
                    localUserId = account.localUserId,
                    displayName = "حسام",
                    email = "admin@example.com",
                    phone = linkedPhoneOnServer,
                    phoneVerified = linkedPhoneOnServer.isNotBlank(),
                    phoneVerifiedAt = if (linkedPhoneOnServer.isNotBlank()) nowMs else null,
                    accountStatus = "ACTIVE",
                    canWrite = true,
                    isAdmin = true,
                    accessUntil = nowMs + 365L * 86_400_000L,
                    serverNow = nowMs,
                    ownerAuthUserId = emailUid,
                    linkedAuthUserIds = if (linkedPhoneOnServer.isNotBlank()) listOf(emailUid, existingPhoneUid) else listOf(emailUid)
                )
            )
        }

        SupabaseClient.saveSession(context, emailSession)
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })
        SyncManager.ensureInitializedOffline(context)

        // Scenario A: Direct phone_change flow succeeds
        val sendDirect = SyncManager.startAuthenticatedPhoneLinkOtp(context, "+967770315173")
        assertTrue(sendDirect is SyncManager.PhoneOtpSendResult.Sent)
        val verifyDirect = SyncManager.verifyAndCompletePhoneLinkOtp(context, "+967770315173", "123456")
        assertTrue("Direct phone_change link must succeed: $verifyDirect", verifyDirect is AuthActionResult.Success)
        assertEquals("+967770315173", (verifyDirect as AuthActionResult.Success).account.phone)

        // Scenario B: 422 phone_exists challenge fallback — failure restores original Email session!
        simulate422PhoneExists = true
        failChallengeRpc = true
        activeSession = emailSession
        SupabaseClient.saveSession(context, emailSession)
        val sendChallenge = SyncManager.startAuthenticatedPhoneLinkOtp(context, "+967711223344")
        assertTrue(sendChallenge is SyncManager.PhoneOtpSendResult.Sent)
        val failComplete = SyncManager.verifyAndCompletePhoneLinkOtp(context, "+967711223344", "654321")
        assertTrue(failComplete is AuthActionResult.Error)
        assertEquals(
            "On challenge failure, original email session userId must be restored",
            emailUid,
            SupabaseClient.getSavedSession(context)?.userId
        )

        // Scenario C: 422 phone_exists challenge fallback succeeds and links both UIDs!
        failChallengeRpc = false
        val sendChallengeOk = SyncManager.startAuthenticatedPhoneLinkOtp(context, "+967711223344")
        assertTrue(sendChallengeOk is SyncManager.PhoneOtpSendResult.Sent)
        val okChallenge = SyncManager.verifyAndCompletePhoneLinkOtp(context, "+967711223344", "654321")
        assertTrue("422 challenge link must succeed: $okChallenge", okChallenge is AuthActionResult.Success)
        assertTrue(SyncManager.getKnownLinkedAuthUserIds(context).containsAll(listOf(emailUid, existingPhoneUid)))
    }

    @Test
    fun emailAndPhoneOtpPasswordRecoveryFlowsWorkEndToEnd() = runBlocking {
        val nowMs = 1_766_500_000_000L
        var emailResetTarget: String? = null
        var updatedPassword: String? = null

        val transport = object : FakeSupabaseTransport() {
            override suspend fun sendPasswordResetEmail(
                context: Context,
                email: String
            ): TransportCallResult<Boolean> {
                emailResetTarget = email
                return TransportCallResult.Success(true)
            }

            override suspend fun sendPhoneOtp(
                context: Context,
                phoneE164: String,
                createUser: Boolean,
                templateKey: String
            ): TransportCallResult<Boolean> {
                assertFalse("Password recovery OTP must set createUser=false", createUser)
                assertEquals("OTP_PASSWORD_RESET", templateKey)
                return TransportCallResult.Success(true)
            }

            override suspend fun updateUserPassword(
                context: Context,
                session: SupabaseSession,
                newPassword: String
            ): TransportCallResult<SupabaseSession> {
                updatedPassword = newPassword
                return TransportCallResult.Success(session)
            }
        }
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { nowMs })

        val badEmail = SyncManager.sendEmailPasswordReset(context, "not-an-email")
        assertTrue(badEmail is SyncManager.PasswordResetSendResult.Error)

        val okEmail = SyncManager.sendEmailPasswordReset(context, "husam770315173@gmail.com")
        assertTrue(okEmail is SyncManager.PasswordResetSendResult.Sent)
        assertEquals("husam770315173@gmail.com", emailResetTarget)

        val sendOtp = SyncManager.sendPhonePasswordResetOtp(context, "+967770315173")
        assertTrue(sendOtp is SyncManager.PhoneOtpSendResult.Sent)
        val verifiedSession = SupabaseSession("tok-r", "ref-r", "auth-uid-1", nowMs + 3600_000L, false, phone = "+967770315173")
        val resetRes = SyncManager.completePhonePasswordReset(context, verifiedSession, "+967770315173", "NewSecurePass#2026")
        assertTrue("Phone password reset must succeed: $resetRes", resetRes is AuthActionResult.Success)
        assertEquals("NewSecurePass#2026", updatedPassword)
    }

    @Test
    fun sqlMigrationsAndSchemaPreserveUnifiedProfileLinkingAndSecurityContracts() {
        val workspaceRoot = listOf(File("."), File(".."))
            .firstOrNull { File(it, "supabase/fix_phone_profile_linking.sql").exists() }
            ?: error("Could not locate supabase/ directory from working dir ${File(".").absolutePath}")

        val migrationSql = File(workspaceRoot, "supabase/fix_phone_profile_linking.sql").readText()
        val canonicalSql = File(workspaceRoot, "supabase/schema_phase2_subscriptions.sql").readText()

        listOf(
            "profile_auth_identities",
            "profile_link_challenges",
            "normalize_phone_digits",
            "extract_verified_auth_phone_digits",
            "is_profile_owned_by_auth_uid",
            "resolve_current_profile",
            "link_current_auth_phone_identity",
            "create_phone_link_challenge",
            "complete_phone_link_challenge",
            "is_current_admin",
            "worker-backups"
        ).forEach { token ->
            assertTrue("fix_phone_profile_linking.sql must contain $token", migrationSql.contains(token))
            assertTrue("schema_phase2_subscriptions.sql must contain $token", canonicalSql.contains(token))
        }
    }

    @Test
    fun strictCarrierDetectionAndAuthenticDrawablesAreAccurate() {
        assertEquals(YemenTelecomCarrier.YEMEN_MOBILE, PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("+967770315173"))
        assertEquals(YemenTelecomCarrier.YEMEN_MOBILE, PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("00967 781 234 567"))
        assertEquals(YemenTelecomCarrier.SABAFON, PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("0711234567"))
        assertEquals(YemenTelecomCarrier.YOU, PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("٧٣١٢٣٤٥٦٧"))
        assertEquals(YemenTelecomCarrier.Y_TELECOM, PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("701234567"))

        // Reject invalid/empty/foreign/email values
        assertNull(PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone(""))
        assertNull(PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("7"))
        assertNull(PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("791234567"))
        assertNull(PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("721234567"))
        assertNull(PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("+966501234567"))
        assertNull(PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone("husam770315173@gmail.com"))

        // Verify fake hand-drawn carrier XML drawables are removed and generic SIM fallback labels are used
        val resDir = listOf(File("src/main/res/drawable"), File("app/src/main/res/drawable"))
            .first { it.exists() }
        assertTrue(!File(resDir, "ic_carrier_you.xml").exists())
        assertTrue(!File(resDir, "ic_carrier_sabafon.xml").exists())
        assertTrue(!File(resDir, "ic_carrier_yemen_mobile.xml").exists())
        assertTrue(!File(resDir, "ic_carrier_y.xml").exists())

        val fallbackSlots = com.example.util.SimSubscriptionHelper.GENERIC_FALLBACK_SLOTS
        assertEquals(2, fallbackSlots.size)
        assertEquals("الشريحة 1", fallbackSlots[0].displayLabel)
        assertEquals("الشريحة 2", fallbackSlots[1].displayLabel)
    }

    @Test
    fun composeCloudAuthForgotPasswordFlowWorks() {
        val resetState = mutableStateOf(PasswordResetUiState())
        var openedAuthReset = false

        composeRule.setContent {
            CloudAuthDialog(
                account = null,
                isBusy = false,
                errorMessage = null,
                onRegister = { _, _, _ -> },
                onSignIn = { _, _ -> },
                passwordResetState = resetState.value,
                onOpenPasswordReset = { isPhone, _, _ ->
                    openedAuthReset = true
                    resetState.value = PasswordResetUiState(
                        step = if (isPhone) PasswordResetStep.PHONE_ENTER else PasswordResetStep.EMAIL_INPUT
                    )
                },
                onCancelPasswordReset = {
                    resetState.value = PasswordResetUiState(step = PasswordResetStep.IDLE)
                },
                onDismiss = {}
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("forgot_password_email_button").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(openedAuthReset)
        composeRule.onNodeWithTag("password_recovery_section").assertIsDisplayed()
        composeRule.onNodeWithTag("password_reset_email_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("password_reset_mode_phone").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("password_reset_send_otp_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun composeAccountSyncShowsCarrierBadgeAndPhoneLinking() {
        val linkState = mutableStateOf(PhoneLinkUiState())
        val nowUiMs = 1_766_500_000_000L

        composeRule.setContent {
            AccountSyncDialog(
                account = LocalAccountEntity(
                    localUserId = "loc-1",
                    deviceId = "dev-1",
                    displayName = "حسام",
                    email = "husam770315173@gmail.com",
                    phone = "+967731234567",
                    accountStatus = "ACTIVE",
                    trialStartedAt = nowUiMs,
                    accessUntil = nowUiMs + 365L * 86_400_000L,
                    isAuthenticatedUser = true,
                    isAdmin = true,
                    appVersion = "1.3.3",
                    createdAt = nowUiMs
                ),
                pendingCount = 0,
                isSyncing = false,
                onSyncNow = {},
                onSaveProfile = { _, _ -> },
                phoneLinkState = linkState.value,
                onStartPhoneLink = {
                    linkState.value = PhoneLinkUiState(step = PhoneLinkStep.ENTER_PHONE, localDigits = "770315173")
                },
                onDismiss = {}
            )
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("carrier_badge_you")[0].performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("account_sync_start_phone_link_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("phone_link_send_otp_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun composePhoneBadgeHidesUnknownPrefix() {
        composeRule.setContent {
            PhoneWithCarrierBadge(rawPhone = "791234567")
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("791234567").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("carrier_badge_yemen_mobile").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("carrier_badge_you").fetchSemanticsNodes().size)
    }

    @Test
    fun phoneSignInRecoversFromLocalUuidCollisionAndMissingProfileWithoutAuthProfileMissingError() = runBlocking {
        val nowMs = 1_766_500_000_000L
        val phoneUid = "uid-phone-orphan-1"

        // Scenario A: bootstrap returns 409 unique_violation on local_user_id, retry with fresh UUID succeeds
        var bootstrapAttempts = 0
        val seenLocalUserIds = mutableListOf<String>()
        val collisionTransport = object : FakeSupabaseTransport() {
            override suspend fun signInWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String
            ): TransportCallResult<SupabaseSession> {
                val s = SupabaseSession("tok-p1", "ref-p1", phoneUid, nowMs + 3600_000L, false, email = "user_967778383570@phone.smartworker.app", phone = "+967778383570")
                SupabaseClient.saveSession(context, s)
                return TransportCallResult.Success(s)
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> {
                bootstrapAttempts++
                seenLocalUserIds.add(account.localUserId)
                return if (bootstrapAttempts == 1) {
                    TransportCallResult.HttpError(409, "duplicate key value violates unique constraint (23505) local_user_id", false)
                } else {
                    TransportCallResult.Success(
                        ServerAccountStatus(
                            found = true,
                            profileId = "prof-recovered-1",
                            localUserId = account.localUserId,
                            displayName = "مستخدم هاتف",
                            phone = "+967778383570",
                            accountStatus = "TRIAL",
                            canWrite = true,
                            serverNow = nowMs,
                            ownerAuthUserId = phoneUid,
                            linkedAuthUserIds = listOf(phoneUid)
                        )
                    )
                }
            }
        }
        SyncManager.setTestHooks(testTransport = collisionTransport, isOnline = { true }, wallClock = { nowMs })
        val collisionRes = SyncManager.signInCloudCredentials(context, "+967778383570", "Secret#123")
        assertTrue("Phone sign-in must recover from 409 local_user_id collision: $collisionRes", collisionRes is AuthActionResult.Success)
        assertEquals(2, bootstrapAttempts)
        assertTrue("Retry must use a fresh local_user_id UUID", seenLocalUserIds[0] != seenLocalUserIds[1])

        // Scenario B: bootstrap & fetch return no profile yet -> ensureOwnProfileFallback creates profile safely
        var ensureCalls = 0
        val orphanTransport = object : FakeSupabaseTransport() {
            override suspend fun signInWithCredentials(
                context: Context,
                emailOrPhone: String,
                password: String
            ): TransportCallResult<SupabaseSession> {
                val s = SupabaseSession("tok-p2", "ref-p2", "uid-phone-orphan-2", nowMs + 3600_000L, false, email = "user_967778383570@phone.smartworker.app", phone = "+967778383570")
                SupabaseClient.saveSession(context, s)
                return TransportCallResult.Success(s)
            }

            override suspend fun bootstrapOfflineAccount(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity,
                device: DeviceMetadata,
                firstInstall: LocalInstallEventEntity?
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.HttpError(400, "function missing", false)

            override suspend fun fetchAccountStatus(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(ServerAccountStatus(found = false))

            override suspend fun fetchOwnProfileFallback(
                context: Context,
                session: SupabaseSession
            ): TransportCallResult<ServerAccountStatus> = TransportCallResult.Success(ServerAccountStatus(found = false))

            override suspend fun ensureOwnProfileFallback(
                context: Context,
                session: SupabaseSession,
                account: LocalAccountEntity
            ): TransportCallResult<ServerAccountStatus> {
                ensureCalls++
                return TransportCallResult.Success(
                    ServerAccountStatus(
                        found = true,
                        profileId = "prof-ensured-2",
                        localUserId = "loc-ensured-2",
                        displayName = "حساب جديد",
                        phone = "+967778383570",
                        accountStatus = "TRIAL",
                        canWrite = true,
                        serverNow = nowMs,
                        ownerAuthUserId = session.userId,
                        linkedAuthUserIds = listOf(session.userId)
                    )
                )
            }
        }
        SyncManager.setTestHooks(testTransport = orphanTransport, isOnline = { true }, wallClock = { nowMs })
        val orphanRes = SyncManager.signInCloudCredentials(context, "+967778383570", "Secret#123")
        assertTrue("Phone sign-in must auto-create missing profile via ensureOwnProfileFallback: $orphanRes", orphanRes is AuthActionResult.Success)
        assertEquals(1, ensureCalls)
    }

    @Test
    fun emailRegistrationAndSignInWorkDirectlyWithoutGoogleOrBrowserFallback() {
        var registeredName = ""
        var registeredEmail = ""
        var signedInEmail = ""
        var googleCalled = false
        var browserCalled = false

        composeRule.setContent {
            CloudAuthDialog(
                account = null,
                isBusy = false,
                errorMessage = null,
                onRegister = { name, contact, _ ->
                    registeredName = name
                    registeredEmail = contact
                },
                onSignIn = { contact, _ ->
                    signedInEmail = contact
                },
                onGoogleSignIn = { googleCalled = true },
                showGoogleBrowserFallback = true,
                onGoogleBrowserSignIn = { browserCalled = true },
                onDismiss = {}
            )
        }
        composeRule.waitForIdle()

        // Default email card has NO Google button rendered inside it
        composeRule.onNodeWithTag("auth_method_email_card").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("auth_google_signin_button").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("auth_google_browser_fallback_button").fetchSemanticsNodes().size)

        // Direct Email Sign-In works without invoking Google/browser
        composeRule.onNodeWithTag("auth_contact_input").performScrollTo().performTextInput("worker@example.com")
        composeRule.onNodeWithTag("auth_password_input").performScrollTo().performTextInput("StrongPass1")
        composeRule.onNodeWithTag("auth_submit_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("worker@example.com", signedInEmail)
        assertFalse(googleCalled)
        assertFalse(browserCalled)

        // Direct Email Sign-Up works without invoking Google/browser
        composeRule.onNodeWithTag("auth_mode_signup").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auth_name_input").performScrollTo().performTextInput("أحمد")
        composeRule.onNodeWithTag("auth_submit_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("أحمد", registeredName)
        assertEquals("worker@example.com", registeredEmail)
        assertFalse(googleCalled)
        assertFalse(browserCalled)
    }

    @Test
    fun cloudAuthDialogShowsSeparateGoogleCardAndKeepsPhoneCardIntact() {
        var googleCalled = false
        var browserCalled = false

        composeRule.setContent {
            CloudAuthDialog(
                account = null,
                isBusy = false,
                errorMessage = null,
                onRegister = { _, _, _ -> },
                onSignIn = { _, _ -> },
                onGoogleSignIn = { googleCalled = true },
                showGoogleBrowserFallback = true,
                onGoogleBrowserSignIn = { browserCalled = true },
                onDismiss = {}
            )
        }
        composeRule.waitForIdle()

        // Email and Google cards exist; Phone card removed (Batch 2 Section 4.1)
        composeRule.onNodeWithTag("auth_method_email_card").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("auth_method_phone_card").fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("auth_method_google_card").performScrollTo().assertIsDisplayed()

        // Selecting Google reveals Google Sign-In & optional browser fallback ONLY inside Google card
        composeRule.onNodeWithTag("auth_method_google_card").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("auth_google_signin_button").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(googleCalled)
        assertFalse(browserCalled)

        composeRule.onNodeWithTag("auth_google_browser_fallback_button").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(browserCalled)
    }

    @Test
    fun sqlMigrationsIncludeHandleNewAuthUserEnsureCurrentProfileAndBackfill() {
        val workspaceRoot = listOf(File("."), File(".."))
            .firstOrNull { File(it, "supabase/fix_phone_profile_linking.sql").exists() }
            ?: error("Could not locate supabase/ directory from working dir ${File(".").absolutePath}")

        val migrationSql = File(workspaceRoot, "supabase/fix_phone_profile_linking.sql").readText()
        val canonicalSql = File(workspaceRoot, "supabase/schema_phase2_subscriptions.sql").readText()

        listOf(
            "ensure_current_profile",
            "handle_new_auth_user",
            "trg_on_auth_user_created",
            "profiles_insert_own",
            "@smartworker.local"
        ).forEach { token ->
            assertTrue("fix_phone_profile_linking.sql must contain $token", migrationSql.contains(token))
            assertTrue("schema_phase2_subscriptions.sql must contain $token", canonicalSql.contains(token))
        }
        assertTrue(
            "link_auth_identities_by_contact must match user_<digits>@phone.smartworker.app",
            migrationSql.contains("'user_' || v_phone_digits || '@phone.smartworker.app'")
        )
    }

    @Test
    fun viewModelGoogleNativeErrorDoesNotSilentlyLaunchBrowserFallback() {
        val workspaceRoot = listOf(File("."), File(".."))
            .firstOrNull { File(it, "app/src/main/java/com/example/viewmodel/SalaryViewModel.kt").exists() }
            ?: error("Could not locate app/src/main from ${File(".").absolutePath}")
        val vmSrc = File(workspaceRoot, "app/src/main/java/com/example/viewmodel/SalaryViewModel.kt").readText()
        assertFalse(
            "signInWithGoogleNative must not silently auto-invoke onTechnicalFallback",
            vmSrc.contains("onTechnicalFallback(tokenRes.message)")
        )
        val appSrc = File(workspaceRoot, "app/src/main/java/com/example/ui/SalaryApp.kt").readText()
        assertTrue(
            "SalaryApp must invoke signInWithGoogleNative without silent browser fallback block",
            appSrc.contains("viewModel.signInWithGoogleNative(activity ?: context)")
        )
        assertFalse(
            "SalaryApp must not pass silent launchGoogleOAuthSheet lambda to signInWithGoogleNative",
            appSrc.contains("viewModel.signInWithGoogleNative(activity ?: context) {")
        )
    }
}
