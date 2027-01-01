package com.example

import com.example.sync.SupabaseClient
import com.example.ui.ADMIN_CODE_WHATSAPP_NUMBER
import com.example.ui.buildActivationCodeWhatsAppUrl
import com.example.ui.formatActivationCodeShareText
import com.example.ui.formatActivationCodeUsageStatus
import com.example.ui.issueActivationCodeWithRetry
import com.example.ui.validateAdminCodeParams
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AdminActivationCodesTest {

    @Test
    fun generateActivationCode_hasSwPrefix8CharsAndNoAmbiguousChars() {
        repeat(50) {
            val code = SupabaseClient.generateActivationCode()
            assertTrue("Must start with SW-: $code", code.startsWith("SW-"))
            assertEquals("Must be SW- + 8 chars: $code", 11, code.length)
            assertEquals(code, code.uppercase())
            val suffix = code.removePrefix("SW-")
            assertFalse("Must exclude O/0/I/1: $suffix", Regex("[O0I1]").containsMatchIn(suffix))
        }
    }

    @Test
    fun validateAdminCodeParams_rejectsInvalidSeatsDurationExpiryAndCode() {
        assertNull(validateAdminCodeParams("SW-ABCD2345", seatsCount = 1, durationDays = 30, expiryDays = 30))
        assertNull(validateAdminCodeParams("SW-ABCD2345", seatsCount = 50, durationDays = 365, expiryDays = 1))

        assertNotNull(validateAdminCodeParams("SW", seatsCount = 1, durationDays = 30, expiryDays = 30))
        assertNotNull(validateAdminCodeParams("SW-ABCD2345", seatsCount = 0, durationDays = 30, expiryDays = 30))
        assertNotNull(validateAdminCodeParams("SW-ABCD2345", seatsCount = 51, durationDays = 30, expiryDays = 30))
        assertNotNull(validateAdminCodeParams("SW-ABCD2345", seatsCount = 3, durationDays = 0, expiryDays = 30))
        assertNotNull(validateAdminCodeParams("SW-ABCD2345", seatsCount = 3, durationDays = 30, expiryDays = 0))
        assertNotNull(validateAdminCodeParams("SW-ABCD2345", seatsCount = 3, durationDays = 30, expiryDays = -5))
    }

    @Test
    fun issueActivationCodeWithRetry_retriesOnceOnlyOnCodeExists() = runBlocking {
        val attempts = mutableListOf<String>()
        val retrySuccess = issueActivationCodeWithRetry(
            initialCode = "SW-DUP00001",
            generateNextCode = { "SW-FRESH234" },
            issueCall = { code ->
                attempts.add(code)
                if (code == "SW-DUP00001") {
                    SupabaseClient.ActivationCodeIssueResult(ok = false, code = code, errorCode = "CODE_EXISTS", messageAr = "موجود")
                } else {
                    SupabaseClient.ActivationCodeIssueResult(ok = true, code = code, seatsCount = 3, durationDays = 90)
                }
            }
        )
        assertTrue(retrySuccess.ok)
        assertEquals("SW-FRESH234", retrySuccess.code)
        assertEquals(listOf("SW-DUP00001", "SW-FRESH234"), attempts)

        val doubleCollisionAttempts = mutableListOf<String>()
        val doubleCollision = issueActivationCodeWithRetry(
            initialCode = "SW-DUPA2345",
            generateNextCode = { "SW-DUPB2345" },
            issueCall = { code ->
                doubleCollisionAttempts.add(code)
                SupabaseClient.ActivationCodeIssueResult(ok = false, code = code, errorCode = "CODE_EXISTS", messageAr = "موجود")
            }
        )
        assertFalse(doubleCollision.ok)
        assertEquals(2, doubleCollisionAttempts.size)

        val nonRetryAttempts = mutableListOf<String>()
        val forbidden = issueActivationCodeWithRetry(
            initialCode = "SW-TEST2345",
            generateNextCode = { "SW-UNUSED23" },
            issueCall = { code ->
                nonRetryAttempts.add(code)
                SupabaseClient.ActivationCodeIssueResult(ok = false, code = code, errorCode = "FORBIDDEN", messageAr = "ممنوع")
            }
        )
        assertFalse(forbidden.ok)
        assertEquals(listOf("SW-TEST2345"), nonRetryAttempts)
    }

    @Test
    fun whatsappUrlAndShareText_includeCodeAndConfiguredAdminNumber() {
        val url = buildActivationCodeWhatsAppUrl("SW-ABCD2345", seatsCount = 5, durationDays = 180)
        assertTrue(url.startsWith("https://wa.me/$ADMIN_CODE_WHATSAPP_NUMBER?text="))
        assertTrue(url.contains("SW-ABCD2345"))

        val share = formatActivationCodeShareText("SW-ABCD2345", seatsCount = 5, durationDays = 180)
        assertTrue(share.contains("SW-ABCD2345"))
        assertTrue(share.contains("5"))
        assertTrue(share.contains("180"))
        assertTrue(share.contains("المؤسسة"))
    }

    @Test
    fun parseAdminActivationCodeListResponse_formatsUnusedAndUsedStatuses() {
        val payload = JSONObject()
            .put("ok", true)
            .put(
                "items",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("code", "SW-NEW23456")
                            .put("seats_count", 1)
                            .put("duration_days", 30)
                            .put("expires_at", "2027-02-01T00:00:00Z")
                            .put("redeemed_at", JSONObject.NULL)
                            .put("redeemed_by_email", "")
                            .put("note", "عميل تجريبي")
                            .put("created_at", "2027-01-01T06:00:00Z")
                    )
                    .put(
                        JSONObject()
                            .put("code", "SW-USED2345")
                            .put("seats_count", 3)
                            .put("duration_days", 90)
                            .put("expires_at", "2027-03-01T00:00:00Z")
                            .put("redeemed_at", "2027-01-01T08:15:00Z")
                            .put("redeemed_by_email", "worker@example.com")
                            .put("note", "مؤسسة")
                            .put("created_at", "2026-12-30T06:00:00Z")
                    )
            )

        val result = SupabaseClient.parseAdminActivationCodeListResponse(payload)
        assertTrue(result.ok)
        assertEquals(2, result.items.size)
        assertEquals("غير مستعمل", formatActivationCodeUsageStatus(result.items[0]))
        assertEquals(
            "مستعمل — بواسطة worker@example.com بتاريخ 01/01/2027",
            formatActivationCodeUsageStatus(result.items[1])
        )
    }

    @Test
    fun adminListActivationCodesMigration_hasAdminGuardAndRequiredFields() {
        val file = listOf(
            File("supabase/migrations/20270102_admin_list_activation_codes.sql"),
            File("../supabase/migrations/20270102_admin_list_activation_codes.sql")
        ).firstOrNull { it.exists() }
        assertTrue("20270102_admin_list_activation_codes.sql must exist", file != null)
        val sql = file!!.readText()
        val required = listOf(
            "BEGIN;",
            "COMMIT;",
            "CREATE OR REPLACE FUNCTION public.admin_list_activation_codes(",
            "SECURITY DEFINER",
            "public.is_current_admin()",
            "'code'",
            "'seats_count'",
            "'duration_days'",
            "'expires_at'",
            "'redeemed_at'",
            "'redeemed_by_email'",
            "'note'",
            "'created_at'",
            "ORDER BY ac.issued_at DESC",
            "REVOKE ALL ON FUNCTION public.admin_list_activation_codes(integer) FROM PUBLIC, anon;",
            "GRANT EXECUTE ON FUNCTION public.admin_list_activation_codes(integer) TO authenticated;"
        )
        for (fragment in required) {
            assertTrue("Missing SQL fragment: $fragment", sql.contains(fragment))
        }
    }
}
