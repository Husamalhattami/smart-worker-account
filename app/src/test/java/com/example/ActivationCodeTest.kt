package com.example

import com.example.sync.SupabaseClient
import com.example.ui.PRIVACY_POLICY_URL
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
    fun parseActivationCodeRedeemResponse_successIncludesSeatsDurationAndTotal() {
        val json = JSONObject()
            .put("ok", true)
            .put("code", "SW-ABC123")
            .put("seats_added", 3)
            .put("new_max_workers", 4)
            .put("duration_days", 120)
            .put("access_until", "2027-05-01T00:00:00Z")

        val result = SupabaseClient.parseActivationCodeRedeemResponse(json, "SW-ABC123")

        assertTrue(result.ok)
        assertEquals("SW-ABC123", result.code)
        assertEquals(3, result.seatsAdded)
        assertEquals(4, result.newMaxWorkers)
        assertEquals(120, result.durationDays)
        assertEquals("2027-05-01T00:00:00Z", result.accessUntil)
        assertTrue(result.messageAr.contains("+3 مقاعد"))
        assertTrue(result.messageAr.contains("120 يوماً"))
        assertTrue(result.messageAr.contains("4 مقاعد"))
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
    fun activationCodesMigration_hasZeroTrustRlsAuditAndAtomicRowLock() {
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
            "WHERE auth_user_id = v_uid"
        )
        for (fragment in requiredFragments) {
            assertTrue("Missing SQL contract fragment: $fragment", sql.contains(fragment))
        }
    }

    @Test
    fun storeReadiness_noFakePrivacyPolicyUrlAndNoAiStudioAssets() {
        assertTrue("PRIVACY_POLICY_URL must remain blank until owner provides real URL", PRIVACY_POLICY_URL.isBlank())
        assertFalse(File("public/assets/aistudio").exists())
        assertFalse(File("../public/assets/aistudio").exists())
    }
}
