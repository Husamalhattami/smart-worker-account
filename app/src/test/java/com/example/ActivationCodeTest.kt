package com.example

import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.LocalAccountEntity
import com.example.sync.SupabaseClient
import com.example.sync.SyncManager
import com.example.ui.PRIVACY_POLICY_URL
import com.example.ui.SPLASH_FULL_INTRO_DURATION_MS
import com.example.ui.SPLASH_RETURNING_DURATION_MS
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivationCodeTest {

    @Test
    fun parseActivationCodeRedeemResponse_successIncludesSeatsTierDurationAndTotal() {
        val json = JSONObject()
            .put("ok", true)
            .put("code", "SW-ABC123")
            .put("seats_added", 3)
            .put("new_max_workers", 4)
            .put("account_tier", "ENTERPRISE")
            .put("duration_days", 120)
            .put("access_until", "2027-05-01T00:00:00Z")

        val result = SupabaseClient.parseActivationCodeRedeemResponse(json, "SW-ABC123")

        assertTrue(result.ok)
        assertEquals("SW-ABC123", result.code)
        assertEquals(3, result.seatsAdded)
        assertEquals(4, result.newMaxWorkers)
        assertEquals(AccountTier.ENTERPRISE, result.accountTier)
        assertEquals(120, result.durationDays)
        assertEquals("2027-05-01T00:00:00Z", result.accessUntil)
        assertTrue(result.messageAr.contains("+3 مقاعد"))
        assertTrue(result.messageAr.contains("120 يوماً"))
        assertTrue(result.messageAr.contains("4 مقاعد"))
    }

    @Test
    fun redeemMultiSeatCode_upgradesEffectiveWorkerLimitAboveOne() {
        val beforeAccount = LocalAccountEntity(
            localUserId = "loc-seat-1",
            supabaseUserId = "uid-seat-1",
            deviceId = "dev-seat-1",
            displayName = "عامل فردي",
            accountTier = AccountTier.INDIVIDUAL,
            maxWorkers = 1,
            accountStatus = AccountStatus.TRIAL,
            trialStartedAt = 1_700_000_000_000L,
            accessUntil = 1_800_000_000_000L,
            appVersion = "1.3.3",
            createdAt = 1_700_000_000_000L
        )
        assertEquals(1, SyncManager.getMaxAllowedWorkers(beforeAccount))

        val rpcJson = JSONObject()
            .put("ok", true)
            .put("code", "SW-SEATS3")
            .put("seats_added", 3)
            .put("new_max_workers", 4)
            .put("account_tier", "ENTERPRISE")
            .put("duration_days", 90)
            .put("access_until", "2027-04-01T00:00:00Z")

        val parsed = SupabaseClient.parseActivationCodeRedeemResponse(rpcJson, "SW-SEATS3")
        val afterAccount = beforeAccount.copy(
            accountTier = parsed.accountTier,
            maxWorkers = parsed.newMaxWorkers,
            accountStatus = AccountStatus.ACTIVE
        )

        assertTrue(
            "Effective allowed workers must exceed 1 after redeeming a 3-seat code",
            SyncManager.getMaxAllowedWorkers(afterAccount) > 1
        )
        assertEquals(4, SyncManager.getMaxAllowedWorkers(afterAccount))
    }

    @Test
    fun parseActivationCodeRedeemResponse_rejectsUsedExpiredMissingInvalidAndSignedOut() {
        val cases = listOf(
            "CODE_ALREADY_USED" to "مستهلك",
            "CODE_EXPIRED" to "انتهت صلاحية",
            "CODE_NOT_FOUND" to "غير موجود",
            "INVALID_CODE" to "غير صحيحة",
            "NOT_SIGNED_IN" to "تسجيل الدخول",
            "PROFILE_NOT_FOUND" to "ملف حسابك",
            "NETWORK_ERROR" to "الاتصال بالخادم",
            "NOT_CONFIGURED" to "غير متصلة"
        )
        for ((errorCode, expectedArabicSnippet) in cases) {
            val json = JSONObject().put("ok", false).put("error", errorCode)
            val result = SupabaseClient.parseActivationCodeRedeemResponse(json, "SW-TEST")
            assertFalse("Expected failure for $errorCode", result.ok)
            assertEquals(errorCode, result.errorCode)
            assertTrue(
                "Expected Arabic message for $errorCode to contain '$expectedArabicSnippet', got '${result.messageAr}'",
                result.messageAr.contains(expectedArabicSnippet)
            )
        }
    }

    @Test
    fun generateAndParseIssueActivationCode_worksForSuccessAndErrors() {
        val generated = SupabaseClient.generateActivationCode()
        assertTrue("Generated code must start with SW-", generated.startsWith("SW-"))
        assertTrue("Generated code length must be >= 11", generated.length >= 11)

        val okJson = JSONObject()
            .put("ok", true)
            .put("code", generated)
            .put("seats_count", 3)
            .put("duration_days", 90)
            .put("expires_at", "2027-06-01T00:00:00Z")
            .put("issued_by", "admin-uid")
            .put("issued_at", "2027-01-01T00:00:00Z")
        val okRes = SupabaseClient.parseActivationCodeIssueResponse(okJson, generated)
        assertTrue(okRes.ok)
        assertEquals(3, okRes.seatsCount)
        assertEquals(90, okRes.durationDays)
        assertTrue(okRes.messageAr.contains("ENTERPRISE"))

        val errCases = listOf(
            "CODE_EXISTS" to "موجود مسبقاً",
            "FORBIDDEN" to "الأدمن",
            "INVALID_EXPIRY" to "المستقبل",
            "INVALID_PARAMETERS" to "1 على الأقل",
            "NOT_SIGNED_IN" to "تسجيل الدخول"
        )
        for ((err, expectedSnippet) in errCases) {
            val res = SupabaseClient.parseActivationCodeIssueResponse(
                JSONObject().put("ok", false).put("error", err),
                generated
            )
            assertFalse(res.ok)
            assertTrue(res.messageAr.contains(expectedSnippet))
        }
    }

    @Test
    fun activationCodesMigration_hasZeroTrustRlsAuditAtomicRowLockAndEnterpriseUpgrade() {
        val migrationFile = listOf(
            File("supabase/migrations/20270101_activation_codes.sql"),
            File("../supabase/migrations/20270101_activation_codes.sql")
        ).firstOrNull { it.exists() }

        assertTrue("Migration 20270101_activation_codes.sql must exist", migrationFile != null)
        val sql = migrationFile!!.readText()

        val requiredFragments = listOf(
            "CREATE TABLE IF NOT EXISTS public.activation_codes",
            "seats_count integer NOT NULL CHECK (seats_count >= 1)",
            "duration_days integer NOT NULL CHECK (duration_days >= 1)",
            "expires_at timestamptz NOT NULL",
            "issued_by uuid NOT NULL",
            "issued_at timestamptz NOT NULL",
            "ENABLE ROW LEVEL SECURITY",
            "REVOKE ALL ON TABLE public.activation_codes FROM PUBLIC, anon, authenticated",
            "CREATE OR REPLACE FUNCTION public.issue_activation_code",
            "public.is_current_admin()",
            "CREATE OR REPLACE FUNCTION public.redeem_activation_code",
            "FOR UPDATE",
            "CODE_ALREADY_USED",
            "CODE_EXPIRED",
            "CODE_NOT_FOUND",
            "WHERE auth_user_id = v_uid",
            "WHEN v_code_row.seats_count > 1 THEN 'ENTERPRISE'",
            "account_tier = v_new_account_tier",
            "'account_tier', v_new_account_tier"
        )
        for (fragment in requiredFragments) {
            assertTrue("Missing SQL contract fragment: $fragment", sql.contains(fragment))
        }
    }

    @Test
    fun unsafeDisablePhoneGateMigration_removedAndRecordCloudBackupMigrationStandalone() {
        assertFalse(
            "Unsafe migration overwriting process_sync_batch must be removed",
            File("supabase/migrations/20270101_disable_phone_verification_gate.sql").exists()
        )
        assertFalse(
            "Unsafe migration overwriting process_sync_batch must be removed",
            File("../supabase/migrations/20270101_disable_phone_verification_gate.sql").exists()
        )

        val backupMigration = listOf(
            File("supabase/migrations/20270101_record_cloud_backup_metadata.sql"),
            File("../supabase/migrations/20270101_record_cloud_backup_metadata.sql")
        ).firstOrNull { it.exists() }
        assertTrue("20270101_record_cloud_backup_metadata.sql must exist", backupMigration != null)
        val sql = backupMigration!!.readText()
        assertTrue(sql.contains("BEGIN;"))
        assertTrue(sql.contains("COMMIT;"))
        assertTrue(sql.contains("CREATE OR REPLACE FUNCTION public.record_cloud_backup_metadata("))
        assertTrue(sql.contains("WHERE auth_user_id = v_auth_uid"))
        assertFalse("Must not depend on missing resolve_current_profile", sql.contains("resolve_current_profile"))
        assertFalse("Must not touch compat_account_status_payload", sql.contains("compat_account_status_payload"))
    }

    @Test
    fun splashDurations_fullIntroOnceAndReturningUnder1200ms() {
        assertEquals(5000L, SPLASH_FULL_INTRO_DURATION_MS)
        assertTrue("Returning splash must be <= 1200ms", SPLASH_RETURNING_DURATION_MS <= 1200L)
        assertEquals("hasSeenIntro", MainActivity.KEY_HAS_SEEN_INTRO)
    }

    @Test
    fun storeReadiness_validHttpsPrivacyPolicyUrlAndNoAiStudioAssets() {
        assertTrue("PRIVACY_POLICY_URL must not be blank", PRIVACY_POLICY_URL.isNotBlank())
        assertTrue("PRIVACY_POLICY_URL must start with https://", PRIVACY_POLICY_URL.startsWith("https://"))
        assertEquals(
            "https://husamalhattami.github.io/smart-worker-account/privacy/",
            PRIVACY_POLICY_URL
        )
        assertFalse(File("public/assets/aistudio").exists())
        assertFalse(File("../public/assets/aistudio").exists())
    }
}
