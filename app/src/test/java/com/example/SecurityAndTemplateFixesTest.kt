package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.backup.BackupCrypto
import com.example.backup.BackupManager
import com.example.backup.BackupWrongPasswordException
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncManager
import com.example.util.MessageTemplateCatalog
import com.example.util.MessageTemplateId
import com.example.util.SecurePrefsHelper
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecurityAndTemplateFixesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        SecurePrefsHelper.setTestKeyProviderForTests(null)
    }

    @After
    fun tearDown() {
        SecurePrefsHelper.setTestKeyProviderForTests(null)
        SyncManager.resetCloudNotificationBackoffForTests()
        SyncManager.resetTestHooks()
    }

    @Test
    fun item1_templateCatalogRendersQuestionMarkAndHashConditionalsCleanly() {
        val tpl = "تعذّر اعتماد مكافأة الدعوة{{?REFERRAL_CODE}} للرمز ({REFERRAL_CODE}){{/REFERRAL_CODE}}.{{#NOTE}} ملاحظة: {NOTE}{{/NOTE}}"
        val remote = com.example.util.CentralMessageTemplate(
            templateKey = MessageTemplateId.REFERRAL_REWARD_REJECTED.name,
            channel = MessageTemplateId.REFERRAL_REWARD_REJECTED.channel,
            title = "اختبار",
            bodyTemplate = tpl,
            requiredVars = emptySet(),
            optionalVars = setOf("REFERRAL_CODE", "NOTE")
        )
        MessageTemplateCatalog.applyRemoteTemplates(listOf(remote))
        try {
            val withBoth = MessageTemplateCatalog.render(
                MessageTemplateId.REFERRAL_REWARD_REJECTED,
                mapOf("REFERRAL_CODE" to "SW-123", "NOTE" to "راجع البيانات")
            )
            assertTrue("Expected Success, got: $withBoth", withBoth is com.example.util.MessageRenderResult.Success)
            val bothBody = (withBoth as com.example.util.MessageRenderResult.Success).message.body
            assertTrue("Expected rendered code SW-123, got: $bothBody", bothBody.contains("للرمز (SW-123)"))
            assertTrue("Expected rendered NOTE, got: $bothBody", bothBody.contains("ملاحظة: راجع البيانات"))
            assertFalse(bothBody.contains("{{"))
            assertFalse(bothBody.contains("}}"))
            assertFalse(bothBody.contains("{"))

            val withoutBoth = MessageTemplateCatalog.render(
                MessageTemplateId.REFERRAL_REWARD_REJECTED,
                emptyMap()
            )
            assertTrue("Expected Success, got: $withoutBoth", withoutBoth is com.example.util.MessageRenderResult.Success)
            val emptyBody = (withoutBoth as com.example.util.MessageRenderResult.Success).message.body
            assertEquals("تعذّر اعتماد مكافأة الدعوة.", emptyBody)
            assertFalse(emptyBody.contains("{{"))
            assertFalse(emptyBody.contains("}}"))
        } finally {
            MessageTemplateCatalog.clearRemoteTemplates()
        }
    }

    @Test
    fun item2And7_allTwelveBoundTemplatesExistAndUseConsistentBranding() {
        MessageTemplateCatalog.clearRemoteTemplates()
        val required = listOf(
            MessageTemplateId.NEW_DEVICE_LOGIN,
            MessageTemplateId.ACCOUNT_UPDATED,
            MessageTemplateId.DEVICE_LINKED,
            MessageTemplateId.DEVICE_UNLINKED,
            MessageTemplateId.ADMIN_NOTIFICATION,
            MessageTemplateId.ADMIN_GRANT_NOTIFICATION,
            MessageTemplateId.ADMIN_REWARD_POINTS,
            MessageTemplateId.ADMIN_REWARD_DAYS,
            MessageTemplateId.ADMIN_REWARD_PLAN,
            MessageTemplateId.ADMIN_REWARD_CUSTOM,
            MessageTemplateId.REFERRAL_REWARD_PENDING,
            MessageTemplateId.REFERRAL_REWARD_REJECTED
        )
        val vars = mapOf(
            "DEVICE_NAME" to "Galaxy A55",
            "DATE" to "2026-12-31",
            "TIME" to "10:00",
            "FIELD_NAME" to "الاسم",
            "CHANGE_SUMMARY" to "تحديث الاسم الكامل",
            "MESSAGE" to "تنبيه مهم",
            "MESSAGE_BODY" to "تنبيه مهم",
            "REWARD_VALUE" to "7 أيام",
            "REWARD_TYPE" to "DAYS",
            "REASON" to "مكافأة إحالة",
            "POINTS" to "50",
            "DAYS" to "7",
            "PLAN_NAME" to "الباقة الشهرية",
            "REFERRAL_CODE" to "SW-777"
        )
        required.forEach { id ->
            val result = MessageTemplateCatalog.render(id, vars)
            assertTrue("Expected Success for $id, got: $result", result is com.example.util.MessageRenderResult.Success)
            val body = (result as com.example.util.MessageRenderResult.Success).message.body
            assertFalse("Unresolved placeholder in $id: $body", body.contains("{{"))
            assertTrue("Missing unified signature in $id: $body", body.contains("فريق تطبيق حساب العامل الذكي"))
        }
    }

    @Test
    fun item3_backupCryptoSwbk1RoundTripRejectsWrongPasswordAndTampering() {
        val payload = """{"format":"smart_worker_backup","workers":[]}""".toByteArray(Charsets.UTF_8)
        val encrypted = BackupCrypto.encryptBytes(payload, "Str0ngPass!99".toCharArray())

        assertTrue(BackupCrypto.isEncryptedHeader(encrypted))
        assertEquals(String(payload, Charsets.UTF_8), String(BackupCrypto.decryptBytes(encrypted, "Str0ngPass!99".toCharArray()), Charsets.UTF_8))

        // Wrong password must fail with BackupWrongPasswordException
        var wrongPasswordFailed = false
        try {
            BackupCrypto.decryptBytes(encrypted, "WrongPass!00".toCharArray())
        } catch (_: BackupWrongPasswordException) {
            wrongPasswordFailed = true
        }
        assertTrue("Expected BackupWrongPasswordException on wrong password", wrongPasswordFailed)

        // Tampering with header byte (AAD-protected) must fail authentication
        val tampered = encrypted.copyOf()
        tampered[12] = (tampered[12].toInt() xor 0xFF).toByte()
        var tamperFailed = false
        try {
            BackupCrypto.decryptBytes(tampered, "Str0ngPass!99".toCharArray())
        } catch (_: Exception) {
            tamperFailed = true
        }
        assertTrue("Expected decryption failure on tampered SWBK1 header", tamperFailed)
    }

    @Test
    fun item3_backupManagerHandlesEncryptedAndLegacyUnencryptedBackups() {
        val json = """{"format_version":1,"app_name":"حساب العامل الذكي","workers":[{"employee_name":"خالد"}]}"""
        val gzipBytes = ByteArrayOutputStream().use { out ->
            GZIPOutputStream(out).use { it.write(json.toByteArray(Charsets.UTF_8)) }
            out.toByteArray()
        }

        val tempDir = File(context.cacheDir, "bk_test").apply { mkdirs() }
        try {
            // Encrypted .swbk archive
            val encFile = File(tempDir, "sample.json.gz.swbk")
            encFile.writeBytes(BackupCrypto.encryptBytes(gzipBytes, "MySecret2026".toCharArray()))

            val (noPwRes, noPwErr) = BackupManager.inspectBackupFromFile(context, encFile, password = null)
            assertNull(noPwRes)
            assertTrue("Expected RESTORE-PASSWORD-REQUIRED, got: $noPwErr", noPwErr?.contains("RESTORE-PASSWORD-REQUIRED") == true)

            val (badPwRes, badPwErr) = BackupManager.inspectBackupFromFile(context, encFile, password = "BadPassword")
            assertNull(badPwRes)
            assertTrue("Expected RESTORE-PASSWORD-INVALID, got: $badPwErr", badPwErr?.contains("RESTORE-PASSWORD-INVALID") == true)

            // Legacy unencrypted .json.gz archive must still be inspected without password
            val legacyFile = File(tempDir, "legacy.json.gz")
            legacyFile.writeBytes(gzipBytes)
            val (_, legacyErr) = BackupManager.inspectBackupFromFile(context, legacyFile, password = null)
            assertFalse(
                "Legacy backup must not ask for encryption password, got: $legacyErr",
                legacyErr?.contains("RESTORE-PASSWORD-REQUIRED") == true
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun item4_securePrefsFailsClosedWithoutKeystoreAndRejectsLegacyFallbackBlobs() {
        // Without AndroidKeyStore and without test key provider, encryption must fail closed.
        val encrypted = SecurePrefsHelper.encryptSecret("super-secret-jwt")
        assertEquals("", encrypted)
        assertEquals("", SecurePrefsHelper.decryptSecret("v1_jvm:ZmFrZQ==:ZmFrZQ=="))

        // saveSession must refuse to store plaintext or broken secrets when encryption fails closed.
        val session = SupabaseSession(
            accessToken = "jwt-must-not-be-stored-plaintext",
            refreshToken = "refresh-must-not-be-stored",
            userId = "u-1",
            expiresAtMs = System.currentTimeMillis() + 3_600_000L,
            isAnonymous = false,
            email = "test@example.com"
        )
        SupabaseClient.saveSession(context, session)
        assertNull(SupabaseClient.getSavedSession(context))
        val prefs = context.getSharedPreferences("supabase_auth_prefs", Context.MODE_PRIVATE)
        assertEquals("", prefs.getString("access_token", "").orEmpty())
    }

    @Test
    fun item6_friendlyAuthErrorRateLimitAndSuppression() {
        val wait429 = SyncManager.extractRateLimitWaitSeconds(429, "For security purposes, you can only request this after 45 seconds.")
        assertEquals(45, wait429)

        val msg429 = SyncManager.friendlyAuthError("Too many requests", httpCode = 429)
        assertTrue("Expected Arabic wait message, got: $msg429", msg429.contains("انتظر 60 ثانية"))
        assertTrue(msg429.contains("AUTH-RATE-LIMIT"))

        val pgrst = SyncManager.friendlyAuthError("""{"code":"PGRST202","message":"Could not find function"}""")
        assertFalse("Must not leak PGRST202", pgrst.contains("PGRST202"))
        assertTrue(pgrst.contains("AUTH-SRV"))

        val rls = SyncManager.friendlyAuthError("""{"code":"42501","message":"permission denied for table profiles"}""")
        assertFalse("Must not leak 42501", rls.contains("42501"))
        assertFalse("Must not leak raw English", rls.contains("permission denied", ignoreCase = true))
    }

    @Test
    fun item8_completeGoogleSignInRejectsImplicitUriTokens() = runBlocking {
        SyncManager.setTestHooks(testTransport = FakeSupabaseTransport(), isOnline = { true })
        val res = SyncManager.completeGoogleSignIn(
            context,
            Uri.parse("smartworker://auth/callback#access_token=attacker&refresh_token=attacker&expires_in=3600")
        )
        assertTrue(res is com.example.sync.AuthActionResult.Error)
        assertTrue((res as com.example.sync.AuthActionResult.Error).message.contains("OAUTH-TOKEN-IN-URI-BLOCKED"))
    }

    @Test
    fun pushUserNotificationEnforcesAllowlistDedupeSeedAndRateLimitBackoff() = runBlocking {
        // 1. Exactly 17 allowed templates; all ADMIN_*, REFERRAL_REWARD_*, OTP_* blocked.
        val allIds = MessageTemplateId.entries
        assertEquals(17, com.example.util.AppNotificationHelper.ALLOWED_CLOUD_TEMPLATE_KEYS.size)
        allIds.forEach { id ->
            val allowed = com.example.util.AppNotificationHelper.isAllowedForCloudPush(id.name)
            val expectedBlocked = id.name.startsWith("ADMIN_") ||
                id.name.startsWith("REFERRAL_REWARD_") ||
                id.name.startsWith("OTP_")
            assertEquals("Mismatch for template ${id.name}", !expectedBlocked, allowed)
        }

        val session = SupabaseSession(
            accessToken = "jwt-ok",
            refreshToken = "rt-ok",
            userId = "user-notif-1",
            expiresAtMs = System.currentTimeMillis() + 3_600_000L,
            isAnonymous = false,
            email = "u@example.com"
        )
        var calls = 0
        var lastSeed: String? = null
        var nextReturn = com.example.sync.PushUserNotificationResult(
            ok = true,
            deduped = true,
            notificationId = "n-1",
            templateVersion = 3
        )
        var currentNow = 1_767_000_000_000L
        val transport = object : FakeSupabaseTransport() {
            override fun getSavedSession(context: Context): SupabaseSession = session
            override suspend fun pushUserNotification(
                context: Context,
                session: SupabaseSession,
                templateKey: String,
                title: String,
                body: String,
                templateVars: Map<String, String>,
                dedupeSeed: String?
            ): com.example.sync.TransportCallResult<com.example.sync.PushUserNotificationResult> {
                calls++
                lastSeed = dedupeSeed
                return com.example.sync.TransportCallResult.Success(nextReturn)
            }
        }
        SyncManager.setTestHooks(testTransport = transport, isOnline = { true }, wallClock = { currentNow })

        // 2. Blocked template never hits RPC
        assertNull(SyncManager.pushUserNotificationToCloud(context, "ADMIN_NOTIFICATION", "t", "b", emptyMap(), "tx:1"))
        assertNull(SyncManager.pushUserNotificationToCloud(context, "REFERRAL_REWARD_GRANTED", "t", "b", emptyMap(), "tx:2"))
        assertNull(SyncManager.pushUserNotificationToCloud(context, "OTP_ACTIVATION", "t", "b", emptyMap(), "tx:3"))
        assertEquals(0, calls)

        // 3. Empty title/body never hits RPC (22023)
        assertNull(SyncManager.pushUserNotificationToCloud(context, "BACKUP_CREATED", "   ", "b", emptyMap(), "tx:4"))
        assertEquals(0, calls)

        // 4. Allowed template forwards dedupe seed and parses deduped + template_version
        val res1 = SyncManager.pushUserNotificationToCloud(
            context,
            "BACKUP_CREATED",
            "تم إنشاء نسخة",
            "تم حفظ النسخة الاحتياطية",
            mapOf("DATE" to "2026-12-31"),
            "tx:abc-123"
        )
        assertNotNull(res1)
        assertTrue(res1!!.ok)
        assertTrue(res1.deduped)
        assertEquals(3, res1.templateVersion)
        assertEquals("tx:abc-123", lastSeed)
        assertEquals(1, calls)

        // 5. RATE_LIMITED sets backoff for retry_after_seconds and blocks immediate retries
        nextReturn = com.example.sync.PushUserNotificationResult(ok = false, error = "RATE_LIMITED", retryAfterSeconds = 300)
        val rlRes = SyncManager.pushUserNotificationToCloud(context, "SYNC_SUCCESS", "تمت المزامنة", "اكتملت", emptyMap(), "tx:rl1")
        assertNotNull(rlRes)
        assertFalse(rlRes!!.ok)
        assertEquals("RATE_LIMITED", rlRes.error)
        assertEquals(2, calls)

        currentNow += 10_000L
        val deferred = SyncManager.pushUserNotificationToCloud(context, "SYNC_SUCCESS", "تمت المزامنة", "اكتملت", emptyMap(), "tx:rl2")
        assertNotNull(deferred)
        assertEquals("RATE_LIMITED", deferred!!.error)
        assertEquals("Must not hit server during backoff window", 2, calls)

        // 6. After backoff expires, calls resume cleanly
        currentNow += 300_000L
        nextReturn = com.example.sync.PushUserNotificationResult(ok = true, notificationId = "n-2", templateVersion = 3)
        val resumed = SyncManager.pushUserNotificationToCloud(context, "SYNC_SUCCESS", "تمت المزامنة", "اكتملت", emptyMap(), "tx:rl3")
        assertTrue(resumed?.ok == true)
        assertEquals(3, calls)
    }
}
