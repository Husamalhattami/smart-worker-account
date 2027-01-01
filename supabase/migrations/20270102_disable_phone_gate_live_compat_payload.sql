-- ============================================================================
-- Migration: 20270102_disable_phone_gate_live_compat_payload.sql
-- Purpose: This is the REAL phone-verification gate on the live production
--          database. It is the only function `fetch_account_status` returns to
--          the app through, and it sets:
--              'requires_phone_verification', NOT v_verified
--
--          On the live project (uhltmyilhsjusssvughr) the functions
--          build_account_status_payload and process_sync_batch (as written in
--          20270101_disable_phone_verification_gate.sql) do NOT exist:
--              * public.build_account_status_payload  -> not present
--              * public.process_sync_batch            -> present but contains no
--                                                        phone gate at all
--          so that migration is a no-op on production and must not be treated
--          as the fix. Applying it would also CREATE an unused function and
--          would overwrite the live 34,525-char process_sync_batch — avoid it.
--
-- Applied to production on 2026-12-30 and verified:
--   prosrc LIKE '%''requires_phone_verification'', false%'  ->  true
-- Rollback: db-backup/2026-12-30_compat_account_status_payload_BEFORE.sql
-- ============================================================================

CREATE OR REPLACE FUNCTION public.compat_account_status_payload(p_profile profiles)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
  v_verified boolean;
BEGIN
  v_verified := COALESCE(p_profile.phone_verified, false)
    AND public.normalize_phone_digits(p_profile.phone) ~ '^967(70|71|73|77|78)[0-9]{7}$';

  RETURN public.compat_account_status_payload_base(p_profile)
    || jsonb_build_object(
      'phone_verified', v_verified,
      'phone_verified_at', CASE
        WHEN v_verified AND p_profile.phone_verified_at IS NOT NULL
        THEN (EXTRACT(EPOCH FROM p_profile.phone_verified_at) * 1000)::bigint
        ELSE NULL
      END,
      -- بوابة التحقق بالهاتف معطّلة بقرار المالك (2026-12-30) — الأعمدة والبيانات محفوظة
      'requires_phone_verification', false
    );
END;
$function$;
