package com.example

import com.example.sync.SupabaseClient
import com.example.sync.TransportCallResult
import com.example.util.AppErrorFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RestoreProfileLinkingMigrationTest {

    private fun workspaceRoot(): File = listOf(File("."), File(".."))
        .firstOrNull { File(it, "supabase/migrations/20261221_restore_profile_linking_schema.sql").exists() }
        ?: error("Could not locate restore migration SQL from ${File(".").absolutePath}")

    @Test
    fun resolveEnsureProfileFallbackErrorSurfacesRealRest403OverPriorRpc404() {
        val priorRpcError = TransportCallResult.HttpError(
            code = 404,
            message = """{"code":"PGRST202","message":"Could not find the function public.ensure_current_profile(p_display_name, p_email, p_phone) in the schema cache"}""",
            isRetryable = false
        )
        val realRestBody = """{"code":"42501","message":"new row violates row-level security policy for table \"profiles\""}"""

        val result = SupabaseClient.resolveEnsureProfileFallbackError(
            rpcRes = priorRpcError,
            restStatusCode = 403,
            restBody = realRestBody
        )

        assertEquals(403, result.code)
        assertEquals(realRestBody, result.message)
        assertFalse(result.isRetryable)
        assertEquals(
            "AUTH-PROFILE-CREATE-HTTP-403-42501",
            AppErrorFormatter.httpCode("AUTH-PROFILE-CREATE", result.code, result.message)
        )
    }

    @Test
    fun resolveEnsureProfileFallbackErrorSurfacesRealRestPgrst204AndRetryability() {
        val priorRpcError = TransportCallResult.HttpError(
            code = 404,
            message = """{"code":"PGRST202","message":"Could not find the function public.ensure_current_profile"}""",
            isRetryable = false
        )
        val missingColumnBody = """{"code":"PGRST204","message":"Could not find the 'trial_ends_at' column of 'profiles' in the schema cache"}"""

        val colResult = SupabaseClient.resolveEnsureProfileFallbackError(
            rpcRes = priorRpcError,
            restStatusCode = 400,
            restBody = missingColumnBody
        )
        assertEquals(400, colResult.code)
        assertEquals(
            "AUTH-PROFILE-CREATE-HTTP-400-PGRST204",
            AppErrorFormatter.httpCode("AUTH-PROFILE-CREATE", colResult.code, colResult.message)
        )
        assertFalse(colResult.isRetryable)

        val serverErrorResult = SupabaseClient.resolveEnsureProfileFallbackError(
            rpcRes = priorRpcError,
            restStatusCode = 503,
            restBody = ""
        )
        assertEquals(503, serverErrorResult.code)
        assertTrue(serverErrorResult.isRetryable)
        assertTrue(serverErrorResult.message.contains("HTTP 503"))
        assertTrue(serverErrorResult.message.contains("RPC 404/PGRST202"))
    }

    @Test
    fun restoreMigrationDefinesAllMissingObjectsInDependencyOrder() {
        val sql = File(workspaceRoot(), "supabase/migrations/20261221_restore_profile_linking_schema.sql").readText()

        val orderedMarkers = listOf(
            "CREATE TABLE IF NOT EXISTS public.profiles",
            "CREATE TABLE IF NOT EXISTS public.access_grants",
            "CREATE TABLE IF NOT EXISTS public.trial_config",
            "CREATE TABLE IF NOT EXISTS public.subscription_plans",
            "CREATE TABLE IF NOT EXISTS public.subscriptions",
            "CREATE TABLE IF NOT EXISTS public.payments",
            "CREATE TABLE IF NOT EXISTS public.profile_auth_identities",
            "CREATE TABLE IF NOT EXISTS public.profile_link_challenges",
            "CREATE OR REPLACE FUNCTION public.resolve_currency_metadata(",
            "CREATE OR REPLACE FUNCTION public.compute_effective_profile_access(",
            "CREATE OR REPLACE FUNCTION public.normalize_phone_digits(",
            "CREATE OR REPLACE FUNCTION public.extract_verified_auth_phone_digits(",
            "CREATE OR REPLACE FUNCTION public.is_profile_owned_by_auth_uid(",
            "CREATE OR REPLACE FUNCTION public.is_current_admin(",
            "CREATE OR REPLACE FUNCTION public.require_admin_uid(",
            "CREATE OR REPLACE FUNCTION public.prevent_client_access_tampering(",
            "CREATE OR REPLACE FUNCTION public.resolve_current_profile(",
            "CREATE OR REPLACE FUNCTION public.build_account_status_payload(",
            "CREATE OR REPLACE FUNCTION public.ensure_current_profile(",
            "CREATE OR REPLACE FUNCTION public.handle_new_auth_user(",
            "CREATE TRIGGER trg_on_auth_user_created",
            "NOTIFY pgrst, 'reload schema';"
        )

        var previousIndex = -1
        orderedMarkers.forEach { marker ->
            val idx = sql.indexOf(marker)
            assertTrue("Missing required marker in migration: $marker", idx >= 0)
            assertTrue("Out-of-order marker in migration: $marker (idx=$idx, prev=$previousIndex)", idx > previousIndex)
            previousIndex = idx
        }

        // Exact parameter names expected by SupabaseClient.kt ensure_current_profile call
        assertTrue(sql.contains("p_display_name text DEFAULT ''"))
        assertTrue(sql.contains("p_phone text DEFAULT ''"))
        assertTrue(sql.contains("p_email text DEFAULT ''"))
    }

    @Test
    fun restoreMigrationIsNonDestructiveAndLocksDownSecurityDefinerPrivileges() {
        val sql = File(workspaceRoot(), "supabase/migrations/20261221_restore_profile_linking_schema.sql").readText()
        // Strip SQL line comments before scanning executable DDL/DML
        val executableSql = sql.lines()
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")
        val upperSql = executableSql.uppercase()

        assertFalse("Migration must not DROP TABLE", upperSql.contains("DROP TABLE"))
        assertFalse("Migration must not DELETE FROM any table", upperSql.contains("DELETE FROM"))
        assertFalse(
            "Migration must not execute TRUNCATE statements",
            Regex("""\bTRUNCATE\s+(?!ON\b)(?:TABLE\s+)?(?:ONLY\s+)?(?:PUBLIC\.)?[A-Z_]+""").containsMatchIn(upperSql)
        )
        assertFalse("Migration must not redefine OTP or sms_requests", upperSql.contains("SMS_REQUESTS"))

        // Security hardening checks
        assertTrue(sql.contains("SET search_path = public, pg_temp"))
        assertTrue(sql.contains("NEW.auth_user_id IS DISTINCT FROM OLD.auth_user_id"))
        assertTrue(sql.contains("p_auth_uid IS DISTINCT FROM auth.uid()"))
        assertTrue(sql.contains("REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE public.profile_auth_identities FROM authenticated;"))
        assertTrue(sql.contains("REVOKE ALL ON TABLE public.profile_link_challenges FROM PUBLIC, anon, authenticated;"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.ensure_current_profile(text, text, text) FROM PUBLIC, anon;"))
        assertTrue(sql.contains("GRANT EXECUTE ON FUNCTION public.ensure_current_profile(text, text, text) TO authenticated;"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.resolve_current_profile(boolean) FROM PUBLIC, anon;"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.build_account_status_payload(public.profiles) FROM PUBLIC, anon, authenticated;"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.compute_effective_profile_access(public.profiles) FROM PUBLIC, anon, authenticated;"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.extract_verified_auth_phone_digits(text, text, timestamptz, timestamptz, boolean) FROM PUBLIC, anon, authenticated;"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.handle_new_auth_user() FROM PUBLIC, anon, authenticated;"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.prevent_client_access_tampering() FROM PUBLIC, anon, authenticated;"))
    }
}
