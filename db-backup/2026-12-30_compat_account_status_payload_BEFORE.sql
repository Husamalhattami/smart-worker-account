-- ============================================================================
-- ROLLBACK / BACKUP — الحالة الأصلية للدالة على قاعدة الإنتاج قبل تعطيل بوابة الهاتف
-- قاعدة البيانات: uhltmyilhsjusssvughr (smart-worker-account)
-- تاريخ النسخ: 2026-12-30
-- الاستخدام: نفّذ هذا الملف لإعادة بوابة التحقق بالهاتف كما كانت (NOT v_verified).
-- ملاحظة: قاعدة الإنتاج لا تحتوي build_account_status_payload ولا process_sync_batch
--          بنفس نسخة المستودع؛ الدالة الفعلية التي يقرأها التطبيق هي compat_account_status_payload.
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
      'requires_phone_verification', NOT v_verified
    );
END;
$function$;
