-- ============================================================================
-- 20261230_mandatory_yemen_phone_verification.sql
-- التعديل الأمني: إلزامية ربط وتوثيق رقم الهاتف اليمني (+967) لجميع طرق التسجيل
-- والدخول (الهاتف، البريد الإلكتروني، Google) مع منع التكرار وتوحيد الحساب
--
-- ملاحظات السلامة:
-- 1) إضافة آمنة ومتكررة التنفيذ (Idempotent) لا تحذف أي حساب أو اشتراك أو بيانات.
-- 2) يملأ حالة التوثيق (phone_verified) للحسابات القديمة التي لديها هوية هاتف موثقة
--    فعلياً في auth.users وضمن نطاق اليمن (+967).
-- 3) يمنع التعديل المباشر من العميل على حقول phone / phone_verified / phone_verified_at.
-- 4) يرفض أي رقم هاتف موثق مسبقاً في حساب آخر (PHONE_ALREADY_USED).
-- 5) يدعم تغيير رقم الهاتف بأمان: لا يُعتمد الرقم الجديد إلا بعد توثيقه برمز OTP.
-- ============================================================================

BEGIN;

-- ----------------------------------------------------------------------------
-- 1. إضافة أعمدة التوثيق الصريحة على public.profiles
-- ----------------------------------------------------------------------------
ALTER TABLE public.profiles
    ADD COLUMN IF NOT EXISTS phone_verified boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS phone_verified_at timestamptz;

-- ----------------------------------------------------------------------------
-- 2. دالة التحقق الصارم من أرقام اليمن (+967 + 9 أرقام تبدأ بـ 70/71/73/77/78)
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.is_valid_yemen_phone_digits(p_digits text)
RETURNS boolean
LANGUAGE sql
IMMUTABLE
AS $$
    SELECT COALESCE(p_digits, '') ~ '^967(70|71|73|77|78)[0-9]{7}$';
$$;

REVOKE ALL ON FUNCTION public.is_valid_yemen_phone_digits(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.is_valid_yemen_phone_digits(text) TO authenticated, service_role;

-- ----------------------------------------------------------------------------
-- 3. تعبئة آمنة للحسابات القديمة الموثقة فعلياً في auth.users (دون فقدان أي بيانات)
--    عند وجود تكرار تاريخي لنفس الرقم، نُوثق الأقدم اشتراكاً/فعالية فقط لمنع التعارض.
-- ----------------------------------------------------------------------------
DO $$
BEGIN
    PERFORM set_config('app.trusted_rpc', 'on', true);

    WITH candidate_verified AS (
        SELECT
            p.id AS profile_id,
            public.normalize_phone_digits(p.phone) AS phone_digits,
            COALESCE(u.phone_confirmed_at, u.email_confirmed_at, p.created_at, now()) AS verified_at,
            ROW_NUMBER() OVER (
                PARTITION BY public.normalize_phone_digits(p.phone)
                ORDER BY
                    COALESCE(p.is_admin, false) DESC,
                    (COALESCE(p.account_status::text, '') = 'ACTIVE') DESC,
                    (u.phone_confirmed_at IS NOT NULL) DESC,
                    p.created_at ASC,
                    p.id ASC
            ) AS rn
        FROM public.profiles p
        LEFT JOIN public.profile_auth_identities pai ON pai.profile_id = p.id
        LEFT JOIN auth.users u ON u.id = COALESCE(pai.auth_user_id, p.auth_user_id)
        WHERE public.is_valid_yemen_phone_digits(public.normalize_phone_digits(p.phone))
          AND (
              (u.phone_confirmed_at IS NOT NULL AND public.normalize_phone_digits(u.phone) = public.normalize_phone_digits(p.phone))
              OR (
                  u.email_confirmed_at IS NOT NULL
                  AND (
                      lower(trim(COALESCE(u.email, ''))) LIKE '%@phone.smartworker.app'
                      OR lower(trim(COALESCE(u.email, ''))) LIKE '%@smartworker.local'
                  )
                  AND public.normalize_phone_digits(split_part(lower(trim(u.email)), '@', 1)) = public.normalize_phone_digits(p.phone)
              )
          )
    )
    UPDATE public.profiles p
    SET phone = '+' || cv.phone_digits,
        phone_verified = true,
        phone_verified_at = COALESCE(p.phone_verified_at, cv.verified_at)
    FROM candidate_verified cv
    WHERE p.id = cv.profile_id
      AND cv.rn = 1
      AND p.phone_verified = false
      AND NOT EXISTS (
          SELECT 1
          FROM public.profiles other_p
          WHERE other_p.id <> p.id
            AND other_p.phone_verified = true
            AND public.normalize_phone_digits(other_p.phone) = cv.phone_digits
      );
END;
$$;

-- ----------------------------------------------------------------------------
-- 4. فهرس فريد جزئي يمنع استخدام نفس الرقم اليمني الموثق في أكثر من حساب
-- ----------------------------------------------------------------------------
DO $$
DECLARE
    v_dup_count integer := 0;
BEGIN
    SELECT COUNT(*) INTO v_dup_count
    FROM (
        SELECT public.normalize_phone_digits(phone) AS norm_digits
        FROM public.profiles
        WHERE phone_verified = true
          AND length(public.normalize_phone_digits(phone)) = 12
        GROUP BY public.normalize_phone_digits(phone)
        HAVING COUNT(*) > 1
    ) d;

    IF v_dup_count = 0 THEN
        CREATE UNIQUE INDEX IF NOT EXISTS uq_profiles_verified_phone_digits
            ON public.profiles ((public.normalize_phone_digits(phone)))
            WHERE phone_verified = true
              AND length(public.normalize_phone_digits(phone)) = 12;
    ELSE
        RAISE WARNING 'Skipped uq_profiles_verified_phone_digits because % duplicate verified numbers exist. Resolve manually before re-running.', v_dup_count;
    END IF;
END;
$$;

-- ----------------------------------------------------------------------------
-- 5. تشديد Trigger الحماية لمنع تعديل phone / phone_verified / phone_verified_at عبر REST
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.prevent_client_access_tampering()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF current_user IN ('authenticated', 'anon') AND COALESCE(current_setting('app.trusted_rpc', true), '') <> 'on' THEN
        IF NEW.id IS DISTINCT FROM OLD.id
           OR NEW.auth_user_id IS DISTINCT FROM OLD.auth_user_id
           OR NEW.account_status IS DISTINCT FROM OLD.account_status
           OR NEW.access_until IS DISTINCT FROM OLD.access_until
           OR NEW.trial_started_at IS DISTINCT FROM OLD.trial_started_at
           OR NEW.trial_ends_at IS DISTINCT FROM OLD.trial_ends_at
           OR NEW.trial_operations_limit IS DISTINCT FROM OLD.trial_operations_limit
           OR NEW.trial_operations_used IS DISTINCT FROM OLD.trial_operations_used
           OR NEW.grace_days IS DISTINCT FROM OLD.grace_days
           OR NEW.grace_until IS DISTINCT FROM OLD.grace_until
           OR NEW.is_admin IS DISTINCT FROM OLD.is_admin
           OR NEW.account_tier IS DISTINCT FROM OLD.account_tier
           OR NEW.max_workers IS DISTINCT FROM OLD.max_workers
           OR NEW.local_user_id IS DISTINCT FROM OLD.local_user_id
           OR NEW.phone IS DISTINCT FROM OLD.phone
           OR NEW.phone_verified IS DISTINCT FROM OLD.phone_verified
           OR NEW.phone_verified_at IS DISTINCT FROM OLD.phone_verified_at THEN
            RAISE EXCEPTION 'Unauthorized modification of protected subscription/trial/admin/phone fields';
        END IF;
    END IF;
    NEW.updated_at := now();
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_protect_profile_access ON public.profiles;
CREATE TRIGGER trg_protect_profile_access
BEFORE UPDATE ON public.profiles
FOR EACH ROW
EXECUTE FUNCTION public.prevent_client_access_tampering();

-- ----------------------------------------------------------------------------
-- 6. تحديث build_account_status_payload لإرجاع حالة توثيق الهاتف من الخادم
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.build_account_status_payload(p_profile public.profiles)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_eval record;
    v_plans jsonb;
    v_payments jsonb;
    v_active_sub jsonb;
    v_support text;
    v_whatsapp text;
    v_transfer_info text;
    v_linked_uids jsonb;
    v_phone_digits text;
    v_is_phone_verified boolean;
BEGIN
    SELECT * INTO v_eval FROM public.compute_effective_profile_access(p_profile);

    v_phone_digits := public.normalize_phone_digits(COALESCE(p_profile.phone, ''));
    v_is_phone_verified := COALESCE(p_profile.phone_verified, false)
        AND public.is_valid_yemen_phone_digits(v_phone_digits);

    SELECT COALESCE(jsonb_agg(jsonb_build_object(
        'id', sp.id,
        'code', sp.code,
        'name', sp.name,
        'description', COALESCE(sp.description, ''),
        'billing_period', sp.billing_period::text,
        'price', sp.price,
        'currency', sp.currency::text,
        'currency_name', COALESCE(NULLIF(trim(COALESCE(sp.currency_name::text, '')), ''), (SELECT currency_name FROM public.resolve_currency_metadata(sp.currency::text, NULL, NULL))),
        'currency_symbol', COALESCE(NULLIF(trim(COALESCE(sp.currency_symbol::text, '')), ''), (SELECT currency_symbol FROM public.resolve_currency_metadata(sp.currency::text, NULL, NULL))),
        'duration_days', sp.duration_days,
        'discount_percent', COALESCE(sp.discount_percent, 0),
        'account_tier', COALESCE(NULLIF(upper(trim(COALESCE(sp.account_tier::text, ''))), ''), 'INDIVIDUAL'),
        'max_workers', GREATEST(1, COALESCE(sp.max_workers, 1)),
        'operations_limit', sp.operations_limit,
        'features', CASE
            WHEN (to_jsonb(sp)->'features') IS NULL OR jsonb_typeof(to_jsonb(sp)->'features') = 'null' THEN ''
            WHEN jsonb_typeof(to_jsonb(sp)->'features') = 'string' THEN to_jsonb(sp)->>'features'
            WHEN jsonb_typeof(to_jsonb(sp)->'features') = 'array' THEN COALESCE((
                SELECT string_agg(
                    CASE
                        WHEN jsonb_typeof(elem) = 'string' THEN NULLIF(trim(elem #>> '{}'), '')
                        WHEN jsonb_typeof(elem) = 'null' THEN NULL
                        ELSE elem::text
                    END,
                    ' • '
                )
                FROM jsonb_array_elements(to_jsonb(sp)->'features') AS elem
            ), '')
            ELSE (to_jsonb(sp)->'features')::text
        END
    ) ORDER BY COALESCE(sp.sort_order, 0) ASC, sp.price ASC), '[]'::jsonb)
    INTO v_plans
    FROM public.subscription_plans sp
    WHERE COALESCE(sp.is_active, false) = true;

    SELECT COALESCE(jsonb_agg(jsonb_build_object(
        'id', py.id,
        'client_uuid', COALESCE(py.client_uuid::text, py.id::text),
        'plan_name', COALESCE(NULLIF(py.plan_name, ''), ''),
        'billing_period', py.billing_period::text,
        'amount', py.amount,
        'currency', py.currency::text,
        'currency_name', COALESCE(NULLIF(trim(COALESCE(py.currency_name::text, '')), ''), (SELECT currency_name FROM public.resolve_currency_metadata(py.currency::text, NULL, NULL))),
        'currency_symbol', COALESCE(NULLIF(trim(COALESCE(py.currency_symbol::text, '')), ''), (SELECT currency_symbol FROM public.resolve_currency_metadata(py.currency::text, NULL, NULL))),
        'status', py.status::text,
        'provider', py.provider::text,
        'transfer_reference', COALESCE(py.transfer_reference, ''),
        'user_note', COALESCE(py.user_note, ''),
        'admin_rejection_reason', COALESCE(NULLIF(py.admin_rejection_reason, ''), COALESCE(py.failure_reason, '')),
        'paid_at', CASE WHEN py.paid_at IS NOT NULL THEN (EXTRACT(EPOCH FROM py.paid_at) * 1000)::bigint ELSE NULL END,
        'created_at', (EXTRACT(EPOCH FROM py.created_at) * 1000)::bigint,
        'failure_reason', COALESCE(NULLIF(py.admin_rejection_reason, ''), COALESCE(py.failure_reason, ''))
    ) ORDER BY py.created_at DESC), '[]'::jsonb)
    INTO v_payments
    FROM (
        SELECT * FROM public.payments WHERE user_id = p_profile.id ORDER BY created_at DESC LIMIT 15
    ) py;

    SELECT jsonb_build_object(
        'id', s.id,
        'plan_id', s.plan_id,
        'plan_name', COALESCE(sp.name, ''),
        'status', s.status::text,
        'expires_at', (EXTRACT(EPOCH FROM s.expires_at) * 1000)::bigint
    )
    INTO v_active_sub
    FROM public.subscriptions s
    LEFT JOIN public.subscription_plans sp ON sp.id = s.plan_id
    WHERE s.user_id = p_profile.id
    ORDER BY s.expires_at DESC
    LIMIT 1;

    SELECT
        tc.support_contact::text,
        tc.admin_whatsapp_number::text,
        tc.transfer_instructions::text
    INTO v_support, v_whatsapp, v_transfer_info
    FROM public.trial_config tc
    ORDER BY
        CASE WHEN lower(tc.id::text) IN ('true', 't', '1') THEN 0 ELSE 1 END,
        tc.id::text ASC
    LIMIT 1;

    SELECT COALESCE(jsonb_agg(DISTINCT uid_txt), '[]'::jsonb)
    INTO v_linked_uids
    FROM (
        SELECT p_profile.auth_user_id::text AS uid_txt
        WHERE p_profile.auth_user_id IS NOT NULL
        UNION
        SELECT pai.auth_user_id::text AS uid_txt
        FROM public.profile_auth_identities pai
        WHERE pai.profile_id = p_profile.id
    ) ids;

    RETURN jsonb_build_object(
        'found', true,
        'profile_id', p_profile.id,
        'owner_auth_user_id', COALESCE(p_profile.auth_user_id::text, ''),
        'linked_auth_user_ids', v_linked_uids,
        'local_user_id', p_profile.local_user_id,
        'display_name', p_profile.display_name,
        'phone', p_profile.phone,
        'phone_verified', v_is_phone_verified,
        'phone_verified_at', CASE WHEN v_is_phone_verified AND p_profile.phone_verified_at IS NOT NULL THEN (EXTRACT(EPOCH FROM p_profile.phone_verified_at) * 1000)::bigint ELSE NULL END,
        'requires_phone_verification', NOT v_is_phone_verified,
        'email', p_profile.email,
        'is_admin', COALESCE(p_profile.is_admin, false),
        'account_status', v_eval.effective_status,
        'can_write', v_eval.can_write,
        'trial_started_at', (EXTRACT(EPOCH FROM p_profile.trial_started_at) * 1000)::bigint,
        'trial_ends_at', (EXTRACT(EPOCH FROM COALESCE(p_profile.trial_ends_at, p_profile.access_until)) * 1000)::bigint,
        'access_until', (EXTRACT(EPOCH FROM p_profile.access_until) * 1000)::bigint,
        'grace_days', p_profile.grace_days,
        'grace_until', CASE WHEN v_eval.calculated_grace_until IS NOT NULL THEN (EXTRACT(EPOCH FROM v_eval.calculated_grace_until) * 1000)::bigint ELSE NULL END,
        'trial_operations_limit', p_profile.trial_operations_limit,
        'trial_operations_used', p_profile.trial_operations_used,
        'admin_note', p_profile.admin_note,
        'support_contact', COALESCE(v_support, ''),
        'admin_whatsapp_number', COALESCE(NULLIF(v_whatsapp, ''), '967778383570'),
        'transfer_instructions', COALESCE(v_transfer_info, ''),
        'active_subscription', v_active_sub,
        'account_tier', COALESCE(NULLIF(upper(trim(COALESCE(p_profile.account_tier::text, ''))), ''), 'INDIVIDUAL'),
        'max_workers', GREATEST(1, COALESCE(p_profile.max_workers, 1)),
        'last_backup_at', CASE WHEN p_profile.last_backup_at IS NOT NULL THEN (EXTRACT(EPOCH FROM p_profile.last_backup_at) * 1000)::bigint ELSE NULL END,
        'last_backup_status', COALESCE(p_profile.last_backup_status, ''),
        'last_backup_error', COALESCE(p_profile.last_backup_error, ''),
        'available_plans', v_plans,
        'recent_payments', v_payments,
        'server_now', (EXTRACT(EPOCH FROM now()) * 1000)::bigint
    );
END;
$$;

-- ----------------------------------------------------------------------------
-- 7. تحديث resolve_current_profile لتفضيل الحسابات الموثقة ومنع ربط أرقام غير موثقة
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.resolve_current_profile(
    p_allow_verified_link boolean DEFAULT true
)
RETURNS public.profiles
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_auth_email text := '';
    v_auth_phone text := '';
    v_email_confirmed timestamptz;
    v_phone_confirmed timestamptz;
    v_is_anon boolean := true;
    v_verified_email text := '';
    v_verified_phone_digits text := '';
    v_identity_type text := 'PRIMARY';
    v_verified_contact text := '';
BEGIN
    IF v_auth_uid IS NULL THEN
        RETURN NULL;
    END IF;

    SELECT * INTO v_profile
    FROM public.profiles
    WHERE auth_user_id = v_auth_uid
    LIMIT 1;

    IF v_profile.id IS NOT NULL THEN
        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (
            v_auth_uid,
            v_profile.id,
            'PRIMARY',
            COALESCE(NULLIF(trim(v_profile.email), ''), COALESCE(trim(v_profile.phone), ''))
        )
        ON CONFLICT (auth_user_id) DO UPDATE
        SET profile_id = EXCLUDED.profile_id;

        RETURN v_profile;
    END IF;

    SELECT p.* INTO v_profile
    FROM public.profile_auth_identities pai
    JOIN public.profiles p ON p.id = pai.profile_id
    WHERE pai.auth_user_id = v_auth_uid
    LIMIT 1;

    IF v_profile.id IS NOT NULL THEN
        RETURN v_profile;
    END IF;

    IF NOT COALESCE(p_allow_verified_link, true) THEN
        RETURN NULL;
    END IF;

    SELECT
        u.email,
        u.phone,
        u.email_confirmed_at,
        u.phone_confirmed_at,
        COALESCE(u.is_anonymous, false)
    INTO
        v_auth_email,
        v_auth_phone,
        v_email_confirmed,
        v_phone_confirmed,
        v_is_anon
    FROM auth.users u
    WHERE u.id = v_auth_uid
    LIMIT 1;

    IF v_is_anon THEN
        RETURN NULL;
    END IF;

    IF v_email_confirmed IS NOT NULL
       AND length(trim(COALESCE(v_auth_email, ''))) > 0
       AND lower(trim(v_auth_email)) NOT LIKE '%@phone.smartworker.app'
       AND lower(trim(v_auth_email)) NOT LIKE '%@smartworker.local' THEN
        v_verified_email := lower(trim(v_auth_email));
    END IF;

    v_verified_phone_digits := public.extract_verified_auth_phone_digits(
        v_auth_phone,
        v_auth_email,
        v_phone_confirmed,
        v_email_confirmed,
        v_is_anon
    );

    -- مطابقة بالبريد المؤكد
    IF v_email_confirmed IS NOT NULL AND length(v_verified_email) > 0 THEN
        SELECT p.* INTO v_profile
        FROM public.profiles p
        WHERE lower(trim(p.email)) = v_verified_email
        ORDER BY p.is_admin DESC, (p.account_status::text = 'ACTIVE') DESC, p.created_at ASC
        LIMIT 1;

        IF v_profile.id IS NOT NULL THEN
            v_identity_type := 'EMAIL';
            v_verified_contact := v_verified_email;
        END IF;
    END IF;

    -- مطابقة برقم الهاتف اليمني المؤكد فقط (تُعطى الأولوية للملف الموثق phone_verified = true)
    IF v_profile.id IS NULL
       AND (v_phone_confirmed IS NOT NULL OR v_email_confirmed IS NOT NULL)
       AND public.is_valid_yemen_phone_digits(v_verified_phone_digits) THEN
        SELECT p.* INTO v_profile
        FROM public.profiles p
        WHERE public.normalize_phone_digits(p.phone) = v_verified_phone_digits
        ORDER BY
            COALESCE(p.phone_verified, false) DESC,
            p.is_admin DESC,
            (p.account_status::text = 'ACTIVE') DESC,
            p.created_at ASC
        LIMIT 1;

        IF v_profile.id IS NOT NULL THEN
            v_identity_type := 'PHONE';
            v_verified_contact := '+' || v_verified_phone_digits;
        END IF;
    END IF;

    IF v_profile.id IS NOT NULL THEN
        PERFORM set_config('app.trusted_rpc', 'on', true);

        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (v_auth_uid, v_profile.id, v_identity_type, v_verified_contact)
        ON CONFLICT (auth_user_id) DO UPDATE
        SET profile_id = EXCLUDED.profile_id,
            identity_type = EXCLUDED.identity_type,
            verified_contact = CASE
                WHEN length(EXCLUDED.verified_contact) > 0 THEN EXCLUDED.verified_contact
                ELSE public.profile_auth_identities.verified_contact
            END;

        UPDATE public.profiles
        SET auth_user_id = COALESCE(auth_user_id, v_auth_uid),
            email = CASE WHEN length(v_verified_email) > 0 AND length(trim(email)) = 0 THEN v_verified_email ELSE email END,
            phone = CASE
                WHEN public.is_valid_yemen_phone_digits(v_verified_phone_digits)
                     AND length(trim(phone)) = 0
                     AND NOT EXISTS (
                         SELECT 1 FROM public.profiles op
                         WHERE op.id <> v_profile.id
                           AND op.phone_verified = true
                           AND public.normalize_phone_digits(op.phone) = v_verified_phone_digits
                     )
                    THEN ('+' || v_verified_phone_digits)
                ELSE phone
            END,
            phone_verified = CASE
                WHEN public.is_valid_yemen_phone_digits(v_verified_phone_digits)
                     AND public.normalize_phone_digits(COALESCE(NULLIF(trim(phone), ''), '+' || v_verified_phone_digits)) = v_verified_phone_digits
                     AND NOT EXISTS (
                         SELECT 1 FROM public.profiles op
                         WHERE op.id <> v_profile.id
                           AND op.phone_verified = true
                           AND public.normalize_phone_digits(op.phone) = v_verified_phone_digits
                     )
                    THEN true
                ELSE phone_verified
            END,
            phone_verified_at = CASE
                WHEN public.is_valid_yemen_phone_digits(v_verified_phone_digits)
                     AND public.normalize_phone_digits(COALESCE(NULLIF(trim(phone), ''), '+' || v_verified_phone_digits)) = v_verified_phone_digits
                     AND phone_verified_at IS NULL
                     AND NOT EXISTS (
                         SELECT 1 FROM public.profiles op
                         WHERE op.id <> v_profile.id
                           AND op.phone_verified = true
                           AND public.normalize_phone_digits(op.phone) = v_verified_phone_digits
                     )
                    THEN now()
                ELSE phone_verified_at
            END,
            updated_at = now()
        WHERE id = v_profile.id
        RETURNING * INTO v_profile;
    END IF;

    RETURN v_profile;
END;
$$;

-- ----------------------------------------------------------------------------
-- 8. تحديث bootstrap_offline_account لعدم الوثوق بـ p_phone غير الموثق من العميل
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.bootstrap_offline_account(
    p_local_user_id uuid,
    p_device_id text,
    p_install_id uuid,
    p_installed_at timestamptz,
    p_account_created_at timestamptz,
    p_app_version text,
    p_version_code integer DEFAULT 0,
    p_device_model text DEFAULT '',
    p_os_version text DEFAULT '',
    p_display_name text DEFAULT '',
    p_phone text DEFAULT '',
    p_email text DEFAULT '',
    p_is_upgraded_install boolean DEFAULT false
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_auth_email text;
    v_auth_phone text;
    v_email_confirmed timestamptz;
    v_phone_confirmed timestamptz;
    v_is_anon boolean := true;
    v_profile public.profiles%ROWTYPE;
    v_cfg public.trial_config%ROWTYPE;
    v_eval record;
    v_trial_start timestamptz;
    v_access_until timestamptz;
    v_grace_until timestamptz;
    v_verified_email text := '';
    v_verified_phone text := '';
    v_verified_phone_digits text := '';
    v_is_new_phone_verified boolean := false;
    v_candidate_local_user_id uuid;
    v_raw_email_fallback text := '';
    v_phone_owned_by_other boolean := false;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF p_device_id IS NULL OR length(trim(p_device_id)) = 0 THEN
        RAISE EXCEPTION 'device_id is required';
    END IF;

    SELECT tc.* INTO v_cfg
    FROM public.trial_config tc
    ORDER BY
        CASE WHEN lower(tc.id::text) IN ('true', 't', '1') THEN 0 ELSE 1 END,
        tc.id::text ASC
    LIMIT 1;

    SELECT
        u.email,
        u.phone,
        u.email_confirmed_at,
        u.phone_confirmed_at,
        COALESCE(u.is_anonymous, false)
    INTO
        v_auth_email,
        v_auth_phone,
        v_email_confirmed,
        v_phone_confirmed,
        v_is_anon
    FROM auth.users u
    WHERE u.id = v_auth_uid
    LIMIT 1;

    v_verified_email := CASE
        WHEN NOT v_is_anon AND v_email_confirmed IS NOT NULL
             AND lower(trim(COALESCE(v_auth_email, ''))) NOT LIKE '%@phone.smartworker.app'
             AND lower(trim(COALESCE(v_auth_email, ''))) NOT LIKE '%@smartworker.local'
            THEN lower(trim(COALESCE(v_auth_email, '')))
        ELSE ''
    END;

    v_verified_phone_digits := public.extract_verified_auth_phone_digits(
        v_auth_phone,
        v_auth_email,
        v_phone_confirmed,
        v_email_confirmed,
        v_is_anon
    );

    IF public.is_valid_yemen_phone_digits(v_verified_phone_digits) THEN
        v_verified_phone := '+' || v_verified_phone_digits;
        v_is_new_phone_verified := true;
    END IF;

    IF length(trim(COALESCE(v_auth_email, ''))) > 0
       AND lower(trim(v_auth_email)) NOT LIKE '%@phone.smartworker.app'
       AND lower(trim(v_auth_email)) NOT LIKE '%@smartworker.local' THEN
        v_raw_email_fallback := lower(trim(v_auth_email));
    ELSE
        v_raw_email_fallback := COALESCE(trim(p_email), '');
    END IF;

    -- 1) البحث الموحد عبر auth_user_id أو profile_auth_identities أو البريد/الهاتف الموثق
    SELECT * INTO v_profile FROM public.resolve_current_profile(true);

    IF v_profile.id IS NULL THEN
        -- منع إنشاء ملف جديد يحمل رقم هاتف موثق مسبقاً في حساب آخر
        IF v_is_new_phone_verified THEN
            SELECT EXISTS (
                SELECT 1 FROM public.profiles op
                WHERE op.phone_verified = true
                  AND public.normalize_phone_digits(op.phone) = v_verified_phone_digits
            ) INTO v_phone_owned_by_other;

            IF v_phone_owned_by_other THEN
                v_verified_phone := '';
                v_is_new_phone_verified := false;
            END IF;
        END IF;

        v_trial_start := LEAST(COALESCE(p_account_created_at, now()), now());
        v_access_until := v_trial_start + (COALESCE(v_cfg.default_trial_days, 5) || ' days')::interval;
        v_grace_until := CASE
            WHEN COALESCE(v_cfg.default_grace_days, 3) > 0 THEN v_access_until + (v_cfg.default_grace_days || ' days')::interval
            ELSE NULL
        END;

        v_candidate_local_user_id := COALESCE(p_local_user_id, gen_random_uuid());
        IF EXISTS (
            SELECT 1 FROM public.profiles p
            WHERE p.local_user_id = v_candidate_local_user_id
              AND p.auth_user_id IS DISTINCT FROM v_auth_uid
        ) THEN
            v_candidate_local_user_id := gen_random_uuid();
        END IF;

        BEGIN
            INSERT INTO public.profiles (
                auth_user_id, local_user_id, display_name, phone, phone_verified, phone_verified_at, email,
                account_status, trial_started_at, trial_ends_at, access_until,
                trial_operations_limit, trial_operations_used, grace_days, grace_until,
                first_active_at, app_version, first_sync_at, last_sync_at, last_login_at, created_at, updated_at
            )
            VALUES (
                v_auth_uid, v_candidate_local_user_id, COALESCE(trim(p_display_name), ''),
                -- لا نعتمد أبداً على p_phone المرسل من العميل كرقم موثق!
                CASE WHEN v_is_new_phone_verified THEN v_verified_phone ELSE '' END,
                v_is_new_phone_verified,
                CASE WHEN v_is_new_phone_verified THEN now() ELSE NULL END,
                COALESCE(NULLIF(v_verified_email, ''), NULLIF(v_raw_email_fallback, ''), ''),
                'TRIAL', v_trial_start, v_access_until, v_access_until,
                CASE WHEN COALESCE(v_cfg.trial_mode::text, 'BOTH_FIRST_EXPIRES') IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN COALESCE(v_cfg.default_operations_limit, 20) ELSE NULL END,
                0, COALESCE(v_cfg.default_grace_days, 3), v_grace_until,
                v_trial_start, COALESCE(p_app_version, '1.3.3'), now(), now(), now(), v_trial_start, now()
            )
            RETURNING * INTO v_profile;
        EXCEPTION WHEN unique_violation THEN
            SELECT * INTO v_profile FROM public.resolve_current_profile(true);
            IF v_profile.id IS NULL THEN
                v_candidate_local_user_id := gen_random_uuid();
                INSERT INTO public.profiles (
                    auth_user_id, local_user_id, display_name, phone, phone_verified, phone_verified_at, email,
                    account_status, trial_started_at, trial_ends_at, access_until,
                    trial_operations_limit, trial_operations_used, grace_days, grace_until,
                    first_active_at, app_version, first_sync_at, last_sync_at, last_login_at, created_at, updated_at
                )
                VALUES (
                    v_auth_uid, v_candidate_local_user_id, COALESCE(trim(p_display_name), ''),
                    CASE WHEN v_is_new_phone_verified THEN v_verified_phone ELSE '' END,
                    v_is_new_phone_verified,
                    CASE WHEN v_is_new_phone_verified THEN now() ELSE NULL END,
                    COALESCE(NULLIF(v_verified_email, ''), NULLIF(v_raw_email_fallback, ''), ''),
                    'TRIAL', v_trial_start, v_access_until, v_access_until,
                    CASE WHEN COALESCE(v_cfg.trial_mode::text, 'BOTH_FIRST_EXPIRES') IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN COALESCE(v_cfg.default_operations_limit, 20) ELSE NULL END,
                    0, COALESCE(v_cfg.default_grace_days, 3), v_grace_until,
                    v_trial_start, COALESCE(p_app_version, '1.3.3'), now(), now(), now(), v_trial_start, now()
                )
                RETURNING * INTO v_profile;
            END IF;
        END;

        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (
            v_auth_uid,
            v_profile.id,
            CASE WHEN v_is_new_phone_verified THEN 'PHONE' WHEN length(v_verified_email) > 0 THEN 'EMAIL' ELSE 'PRIMARY' END,
            COALESCE(NULLIF(v_verified_email, ''), NULLIF(v_verified_phone, ''), v_raw_email_fallback)
        )
        ON CONFLICT (auth_user_id) DO UPDATE
        SET profile_id = EXCLUDED.profile_id;

        IF NOT EXISTS (
            SELECT 1 FROM public.access_grants ag
            WHERE ag.user_id = v_profile.id AND ag.grant_type = 'INITIAL_TRIAL'
        ) THEN
            INSERT INTO public.access_grants (
                user_id, grant_type, status, starts_at, expires_at, reason
            )
            VALUES (
                v_profile.id, 'INITIAL_TRIAL', 'TRIAL', v_trial_start, v_access_until,
                'فترة تجريبية مجانية (' || COALESCE(v_cfg.default_trial_days, 5) || ' يوماً)'
            );
        END IF;
    ELSE
        IF v_is_new_phone_verified THEN
            SELECT EXISTS (
                SELECT 1 FROM public.profiles op
                WHERE op.id <> v_profile.id
                  AND op.phone_verified = true
                  AND public.normalize_phone_digits(op.phone) = v_verified_phone_digits
            ) INTO v_phone_owned_by_other;
        END IF;

        UPDATE public.profiles
        SET auth_user_id = COALESCE(auth_user_id, v_auth_uid),
            display_name = CASE WHEN length(trim(COALESCE(p_display_name, ''))) > 0 AND length(trim(display_name)) = 0 THEN trim(p_display_name) ELSE display_name END,
            phone = CASE
                WHEN v_is_new_phone_verified AND NOT v_phone_owned_by_other AND length(trim(phone)) = 0 THEN v_verified_phone
                ELSE phone
            END,
            phone_verified = CASE
                WHEN v_is_new_phone_verified AND NOT v_phone_owned_by_other
                     AND (length(trim(phone)) = 0 OR public.normalize_phone_digits(phone) = v_verified_phone_digits)
                    THEN true
                ELSE phone_verified
            END,
            phone_verified_at = CASE
                WHEN v_is_new_phone_verified AND NOT v_phone_owned_by_other
                     AND (length(trim(phone)) = 0 OR public.normalize_phone_digits(phone) = v_verified_phone_digits)
                     AND phone_verified_at IS NULL
                    THEN now()
                ELSE phone_verified_at
            END,
            email = CASE WHEN length(v_verified_email) > 0 AND length(trim(email)) = 0 THEN v_verified_email ELSE email END,
            app_version = COALESCE(NULLIF(p_app_version, ''), app_version),
            last_sync_at = now(),
            last_login_at = now(),
            updated_at = now()
        WHERE id = v_profile.id
        RETURNING * INTO v_profile;

        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (
            v_auth_uid,
            v_profile.id,
            CASE WHEN v_is_new_phone_verified AND NOT v_phone_owned_by_other THEN 'PHONE' WHEN length(v_verified_email) > 0 THEN 'EMAIL' ELSE 'PRIMARY' END,
            COALESCE(NULLIF(v_verified_email, ''), CASE WHEN v_is_new_phone_verified AND NOT v_phone_owned_by_other THEN v_verified_phone ELSE '' END)
        )
        ON CONFLICT (auth_user_id) DO UPDATE
        SET profile_id = EXCLUDED.profile_id;
    END IF;

    SELECT * INTO v_eval FROM public.compute_effective_profile_access(v_profile);
    IF v_eval.effective_status IS DISTINCT FROM v_profile.account_status THEN
        UPDATE public.profiles
        SET account_status = v_eval.effective_status, updated_at = now()
        WHERE id = v_profile.id
        RETURNING * INTO v_profile;
    END IF;

    INSERT INTO public.devices (
        device_id, user_id, local_user_id, device_model, os_version, app_version,
        first_seen_at, last_seen_at, last_sync_at
    )
    VALUES (
        p_device_id, v_profile.id, v_profile.local_user_id,
        COALESCE(p_device_model, ''), COALESCE(p_os_version, ''), COALESCE(p_app_version, '1.3.3'),
        COALESCE(p_installed_at, now()), now(), now()
    )
    ON CONFLICT (device_id) DO UPDATE
    SET user_id = EXCLUDED.user_id,
        app_version = EXCLUDED.app_version,
        device_model = CASE WHEN length(EXCLUDED.device_model) > 0 THEN EXCLUDED.device_model ELSE public.devices.device_model END,
        os_version = CASE WHEN length(EXCLUDED.os_version) > 0 THEN EXCLUDED.os_version ELSE public.devices.os_version END,
        last_seen_at = now(),
        last_sync_at = now();

    INSERT INTO public.install_events (
        install_id, user_id, local_user_id, device_id, app_version, version_code, is_upgraded_install, installed_at
    )
    VALUES (
        p_install_id, v_profile.id, v_profile.local_user_id, p_device_id,
        COALESCE(p_app_version, '1.3.3'), COALESCE(p_version_code, 0),
        COALESCE(p_is_upgraded_install, false), COALESCE(p_installed_at, now())
    )
    ON CONFLICT (install_id) DO NOTHING;

    RETURN public.build_account_status_payload(v_profile);
END;
$$;

-- ----------------------------------------------------------------------------
-- 9. تشديد ربط وتغيير الهاتف: يمني فقط (+967) + منع التكرار + التحقق الإلزامي بـ OTP
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.link_current_auth_phone_identity()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_auth_email text := '';
    v_auth_phone text := '';
    v_email_confirmed timestamptz;
    v_phone_confirmed timestamptz;
    v_is_anon boolean := true;
    v_phone_digits text := '';
    v_formatted_phone text := '';
    v_conflict_exists boolean := false;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT
        u.email,
        u.phone,
        u.email_confirmed_at,
        u.phone_confirmed_at,
        COALESCE(u.is_anonymous, false)
    INTO
        v_auth_email,
        v_auth_phone,
        v_email_confirmed,
        v_phone_confirmed,
        v_is_anon
    FROM auth.users u
    WHERE u.id = v_auth_uid
    LIMIT 1;

    IF v_is_anon THEN
        RAISE EXCEPTION 'Cannot link phone to anonymous session';
    END IF;

    v_phone_digits := public.extract_verified_auth_phone_digits(
        v_auth_phone,
        v_auth_email,
        v_phone_confirmed,
        v_email_confirmed,
        v_is_anon
    );
    IF length(v_phone_digits) = 0 THEN
        RAISE EXCEPTION 'No confirmed phone identity found on current user';
    END IF;

    IF NOT public.is_valid_yemen_phone_digits(v_phone_digits) THEN
        RAISE EXCEPTION 'INVALID_YEMEN_PHONE: يُقبل فقط رقم هاتف يمني صحيح بمفتاح الدولة +967';
    END IF;

    v_formatted_phone := '+' || v_phone_digits;

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found for current authenticated user';
    END IF;

    -- منع استخدام رقم موثق في أي حساب آخر
    SELECT EXISTS (
        SELECT 1
        FROM public.profiles op
        WHERE op.id <> v_profile.id
          AND op.phone_verified = true
          AND public.normalize_phone_digits(op.phone) = v_phone_digits
    ) INTO v_conflict_exists;

    IF v_conflict_exists THEN
        RAISE EXCEPTION 'PHONE_ALREADY_USED: رقم الهاتف مستخدم وموثق في حساب آخر';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    BEGIN
        UPDATE public.profiles
        SET phone = v_formatted_phone,
            phone_verified = true,
            phone_verified_at = now(),
            updated_at = now()
        WHERE id = v_profile.id
        RETURNING * INTO v_profile;
    EXCEPTION WHEN unique_violation THEN
        RAISE EXCEPTION 'PHONE_ALREADY_USED: رقم الهاتف مستخدم وموثق في حساب آخر';
    END;

    INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
    VALUES (v_auth_uid, v_profile.id, 'PHONE', v_formatted_phone)
    ON CONFLICT (auth_user_id) DO UPDATE
    SET profile_id = EXCLUDED.profile_id,
        verified_contact = EXCLUDED.verified_contact;

    RETURN public.build_account_status_payload(v_profile);
END;
$$;

CREATE OR REPLACE FUNCTION public.create_phone_link_challenge(
    p_phone text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_digits text := public.normalize_phone_digits(p_phone);
    v_secret uuid := gen_random_uuid();
    v_conflict_exists boolean := false;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    IF NOT public.is_valid_yemen_phone_digits(v_digits) THEN
        RAISE EXCEPTION 'INVALID_YEMEN_PHONE: يُقبل فقط رقم هاتف يمني صحيح بمفتاح الدولة +967';
    END IF;

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    SELECT EXISTS (
        SELECT 1
        FROM public.profiles op
        WHERE op.id <> v_profile.id
          AND op.phone_verified = true
          AND public.normalize_phone_digits(op.phone) = v_digits
    ) INTO v_conflict_exists;

    IF v_conflict_exists THEN
        RAISE EXCEPTION 'PHONE_ALREADY_USED: رقم الهاتف مستخدم وموثق في حساب آخر';
    END IF;

    DELETE FROM public.profile_link_challenges
    WHERE expires_at < now() OR consumed_at IS NOT NULL;

    INSERT INTO public.profile_link_challenges (
        challenge_secret, target_profile_id, target_phone_digits, created_by_auth_uid
    )
    VALUES (
        v_secret, v_profile.id, v_digits, v_auth_uid
    );

    RETURN jsonb_build_object(
        'challenge_secret', v_secret::text,
        'target_profile_id', v_profile.id::text,
        'target_phone_digits', v_digits
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.complete_phone_link_challenge(
    p_challenge_secret uuid
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_challenge public.profile_link_challenges%ROWTYPE;
    v_auth_email text := '';
    v_auth_phone text := '';
    v_email_confirmed timestamptz;
    v_phone_confirmed timestamptz;
    v_is_anon boolean := true;
    v_verified_digits text := '';
    v_target_profile public.profiles%ROWTYPE;
    v_conflict_exists boolean := false;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT * INTO v_challenge
    FROM public.profile_link_challenges
    WHERE challenge_secret = p_challenge_secret
      AND consumed_at IS NULL
      AND expires_at >= now()
    FOR UPDATE;

    IF v_challenge.id IS NULL THEN
        RAISE EXCEPTION 'Invalid or expired link challenge';
    END IF;

    SELECT
        u.email,
        u.phone,
        u.email_confirmed_at,
        u.phone_confirmed_at,
        COALESCE(u.is_anonymous, false)
    INTO
        v_auth_email,
        v_auth_phone,
        v_email_confirmed,
        v_phone_confirmed,
        v_is_anon
    FROM auth.users u
    WHERE u.id = v_auth_uid
    LIMIT 1;

    IF v_is_anon THEN
        RAISE EXCEPTION 'Cannot complete link challenge as anonymous user';
    END IF;

    v_verified_digits := public.extract_verified_auth_phone_digits(
        v_auth_phone,
        v_auth_email,
        v_phone_confirmed,
        v_email_confirmed,
        v_is_anon
    );

    IF NOT public.is_valid_yemen_phone_digits(v_verified_digits) THEN
        RAISE EXCEPTION 'INVALID_YEMEN_PHONE: يُقبل فقط رقم هاتف يمني صحيح بمفتاح الدولة +967';
    END IF;

    IF v_verified_digits <> v_challenge.target_phone_digits THEN
        RAISE EXCEPTION 'Confirmed phone does not match challenge phone';
    END IF;

    SELECT * INTO v_target_profile
    FROM public.profiles
    WHERE id = v_challenge.target_profile_id
    FOR UPDATE;

    IF v_target_profile.id IS NULL THEN
        RAISE EXCEPTION 'Target profile not found';
    END IF;

    -- منع سرقة أو ربط رقم موثق مسبقاً في حساب آخر (لا ندمج حسابين مختلفين تلقائياً)
    SELECT EXISTS (
        SELECT 1
        FROM public.profiles op
        WHERE op.id <> v_target_profile.id
          AND op.phone_verified = true
          AND public.normalize_phone_digits(op.phone) = v_verified_digits
    ) INTO v_conflict_exists;

    IF v_conflict_exists THEN
        RAISE EXCEPTION 'PHONE_ALREADY_USED: رقم الهاتف مستخدم وموثق في حساب آخر';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    BEGIN
        UPDATE public.profiles
        SET phone = '+' || v_verified_digits,
            phone_verified = true,
            phone_verified_at = now(),
            updated_at = now()
        WHERE id = v_target_profile.id
        RETURNING * INTO v_target_profile;
    EXCEPTION WHEN unique_violation THEN
        RAISE EXCEPTION 'PHONE_ALREADY_USED: رقم الهاتف مستخدم وموثق في حساب آخر';
    END;

    INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
    VALUES (v_auth_uid, v_target_profile.id, 'PHONE', '+' || v_verified_digits)
    ON CONFLICT (auth_user_id) DO UPDATE
    SET profile_id = EXCLUDED.profile_id,
        identity_type = EXCLUDED.identity_type,
        verified_contact = EXCLUDED.verified_contact;

    UPDATE public.profile_link_challenges
    SET consumed_at = now()
    WHERE id = v_challenge.id;

    RETURN public.build_account_status_payload(v_target_profile);
END;
$$;

-- ----------------------------------------------------------------------------
-- 10. تشديد process_sync_batch مع الحفاظ التام على جميع ميزات المراحل 1–8:
--     - تأجيل رفع أي بيانات تشغيلية إذا لم يكن phone_verified = true
--     - منع حدث PROFILE من تعديل phone مباشرة دون OTP
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.process_sync_batch(
    p_local_user_id uuid,
    p_device_id text,
    p_app_version text,
    p_events jsonb
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_eval record;
    v_device_owned boolean := false;
    v_event jsonb;
    v_event_id uuid;
    v_entity_type text;
    v_operation text;
    v_local_key text;
    v_client_created_ms bigint;
    v_payload jsonb;
    v_inserted_event_id uuid;
    v_existing_event_user_id uuid;
    v_existing_event_device_id text;
    v_acked jsonb := '[]'::jsonb;
    v_deferred jsonb := '[]'::jsonb;
    v_client_uuid uuid;
    v_new_ops integer := 0;
    v_tx_existed boolean := false;
    v_plan_id_text text;
    v_plan_uuid uuid;
    v_worker_key text;
    v_worker_archived boolean;
    v_existing_worker public.worker_accounts%ROWTYPE;
    v_active_workers_count integer;
    v_allowed_workers integer;
    v_incoming_updated_ms bigint;
    v_incoming_updated_ts timestamptz;
    v_spending_amount double precision;
    v_incoming_emp_number integer;
    v_work_schedules_json text;
    v_schedule_days integer[];
    v_locked_closure_uuid uuid;
    v_period_end_ms bigint;
    v_max_closed_ms bigint;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF to_regprocedure('public.resolve_current_profile(boolean)') IS NOT NULL THEN
        SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    ELSE
        SELECT * INTO v_profile
        FROM public.profiles
        WHERE auth_user_id = v_auth_uid
        LIMIT 1;
    END IF;

    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not bootstrapped yet';
    END IF;

    IF p_local_user_id IS NULL THEN
        RAISE EXCEPTION 'Local user id is required';
    END IF;

    IF v_profile.local_user_id IS DISTINCT FROM p_local_user_id THEN
        RAISE EXCEPTION 'Local user id does not match authenticated profile';
    END IF;

    IF p_device_id IS NULL OR length(trim(p_device_id)) = 0 THEN
        RAISE EXCEPTION 'Device id is required';
    END IF;

    SELECT EXISTS (
        SELECT 1
        FROM public.devices d
        WHERE d.device_id = p_device_id
          AND d.user_id = v_profile.id
    ) INTO v_device_owned;

    IF NOT v_device_owned THEN
        RAISE EXCEPTION 'Device is not registered to this account';
    END IF;

    SELECT * INTO v_eval FROM public.compute_effective_profile_access(v_profile);

    IF p_events IS NOT NULL AND jsonb_typeof(p_events) = 'array' THEN
        FOR v_event IN SELECT * FROM jsonb_array_elements(p_events)
        LOOP
            v_event_id := NULLIF(trim(COALESCE(v_event->>'event_id', '')), '')::uuid;
            IF v_event_id IS NULL THEN
                RAISE EXCEPTION 'Event id is required';
            END IF;

            v_entity_type := upper(trim(COALESCE(v_event->>'entity_type', '')));
            v_operation := upper(trim(COALESCE(v_event->>'operation', 'UPSERT')));
            v_local_key := COALESCE(v_event->>'local_entity_key', '');
            v_client_created_ms := COALESCE((v_event->>'created_at')::bigint, (EXTRACT(EPOCH FROM now()) * 1000)::bigint);
            v_payload := COALESCE(v_event->'payload', '{}'::jsonb);

            IF v_entity_type NOT IN (
                'PROFILE',
                'COMPANY_SETTINGS',
                'WORK_SCHEDULE',
                'WORKER',
                'TRANSACTION',
                'SALARY_HISTORY',
                'SPENDING_HISTORY',
                'LEAVE',
                'PIECE_TYPE',
                'CURRENCY',
                'ACCOUNT_CLOSURE',
                'PAYMENT_REQUEST'
            ) THEN
                RAISE EXCEPTION 'Unsupported entity_type: %', v_entity_type;
            END IF;

            IF v_operation NOT IN ('UPSERT', 'DELETE', 'HEARTBEAT') THEN
                RAISE EXCEPTION 'Unsupported operation: %', v_operation;
            END IF;

            -- بوابة الخادم: لا تُرفع البيانات التشغيلية قبل توثيق رقم الهاتف اليمني عبر OTP
            IF v_operation <> 'HEARTBEAT'
               AND v_entity_type NOT IN ('PROFILE')
               AND NOT COALESCE(v_profile.phone_verified, false) THEN
                v_deferred := v_deferred || to_jsonb(v_event_id::text);
                CONTINUE;
            END IF;

            IF v_operation <> 'HEARTBEAT'
               AND v_entity_type NOT IN ('PROFILE', 'PAYMENT_REQUEST')
               AND NOT v_eval.can_write THEN
                v_deferred := v_deferred || to_jsonb(v_event_id::text);
                CONTINUE;
            END IF;

            v_incoming_updated_ms := COALESCE(NULLIF((v_payload->>'updated_at_ms')::bigint, 0), v_client_created_ms);
            v_incoming_updated_ts := LEAST(to_timestamp(v_incoming_updated_ms / 1000.0), now() + interval '1 day');

            IF v_entity_type = 'WORKER' AND v_operation = 'UPSERT' THEN
                v_worker_key := COALESCE(NULLIF(trim(v_payload->>'local_worker_key'), ''), NULLIF(trim(v_local_key), ''), 'default');
                v_worker_archived := COALESCE((v_payload->>'is_archived')::boolean, false);
                IF NOT v_worker_archived THEN
                    SELECT * INTO v_existing_worker
                    FROM public.worker_accounts w
                    WHERE w.user_id = v_profile.id AND w.local_worker_key = v_worker_key
                    LIMIT 1;

                    IF v_existing_worker.id IS NULL OR COALESCE(v_existing_worker.is_deleted, false) OR COALESCE(v_existing_worker.is_archived, false) THEN
                        SELECT COUNT(*)::integer INTO v_active_workers_count
                        FROM public.worker_accounts w
                        WHERE w.user_id = v_profile.id
                          AND w.local_worker_key <> v_worker_key
                          AND COALESCE(w.is_deleted, false) = false
                          AND COALESCE(w.is_archived, false) = false;

                        v_allowed_workers := CASE
                            WHEN upper(COALESCE(v_profile.account_tier, 'INDIVIDUAL')) = 'ENTERPRISE' THEN GREATEST(1, COALESCE(v_profile.max_workers, 1))
                            ELSE 1
                        END;

                        IF v_active_workers_count >= v_allowed_workers THEN
                            v_deferred := v_deferred || to_jsonb(v_event_id::text);
                            CONTINUE;
                        END IF;
                    END IF;
                END IF;
            END IF;

            INSERT INTO public.sync_events (
                event_id, user_id, device_id, entity_type, operation, local_entity_key, client_created_at
            )
            VALUES (
                v_event_id, v_profile.id, p_device_id, v_entity_type, v_operation, v_local_key,
                to_timestamp(v_client_created_ms / 1000.0)
            )
            ON CONFLICT (event_id) DO NOTHING
            RETURNING event_id INTO v_inserted_event_id;

            IF v_inserted_event_id IS NULL THEN
                SELECT se.user_id, se.device_id
                INTO v_existing_event_user_id, v_existing_event_device_id
                FROM public.sync_events se
                WHERE se.event_id = v_event_id;

                IF v_existing_event_user_id IS DISTINCT FROM v_profile.id
                   OR v_existing_event_device_id IS DISTINCT FROM p_device_id THEN
                    RAISE EXCEPTION 'event_id already belongs to another account or device';
                END IF;

                v_acked := v_acked || to_jsonb(v_event_id::text);
                CONTINUE;
            END IF;

            IF v_operation <> 'HEARTBEAT' THEN
                CASE v_entity_type
                    WHEN 'PROFILE' THEN
                        -- لا يُسمح لحدث PROFILE بتغيير phone أو phone_verified دون التحقق بـ OTP
                        UPDATE public.profiles
                        SET display_name = COALESCE(NULLIF(v_payload->>'display_name', ''), display_name),
                            email = COALESCE(NULLIF(v_payload->>'email', ''), email),
                            app_version = COALESCE(NULLIF(p_app_version, ''), app_version),
                            updated_at = now()
                        WHERE id = v_profile.id;

                    WHEN 'COMPANY_SETTINGS' THEN
                        v_work_schedules_json := COALESCE(NULLIF(trim(v_payload->>'work_schedules_json'), ''), '[]');
                        INSERT INTO public.company_settings (
                            user_id, company_name, work_start_time, work_end_time,
                            work_days_per_week, daily_shift_hours, address, phone, email, notes,
                            work_schedules_json, updated_at
                        )
                        VALUES (
                            v_profile.id,
                            COALESCE(v_payload->>'company_name', ''),
                            COALESCE(NULLIF(trim(v_payload->>'work_start_time'), ''), '08:00'),
                            COALESCE(NULLIF(trim(v_payload->>'work_end_time'), ''), '17:00'),
                            GREATEST(1, LEAST(7, COALESCE((v_payload->>'work_days_per_week')::integer, 6))),
                            GREATEST(1, LEAST(24, COALESCE((v_payload->>'daily_shift_hours')::integer, 8))),
                            COALESCE(v_payload->>'address', ''),
                            COALESCE(v_payload->>'phone', ''),
                            COALESCE(v_payload->>'email', ''),
                            COALESCE(v_payload->>'notes', ''),
                            v_work_schedules_json,
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (user_id) DO UPDATE
                        SET company_name = EXCLUDED.company_name,
                            work_start_time = EXCLUDED.work_start_time,
                            work_end_time = EXCLUDED.work_end_time,
                            work_days_per_week = EXCLUDED.work_days_per_week,
                            daily_shift_hours = EXCLUDED.daily_shift_hours,
                            address = EXCLUDED.address,
                            phone = EXCLUDED.phone,
                            email = EXCLUDED.email,
                            notes = EXCLUDED.notes,
                            work_schedules_json = EXCLUDED.work_schedules_json,
                            updated_at = EXCLUDED.updated_at
                        WHERE (EXTRACT(EPOCH FROM public.company_settings.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                        PERFORM public.sync_work_schedules_from_json(
                            v_profile.id, v_work_schedules_json, v_incoming_updated_ts
                        );

                    WHEN 'WORK_SCHEDULE' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for WORK_SCHEDULE';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.company_work_schedules cws
                            WHERE cws.client_uuid = v_client_uuid AND cws.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'WORK_SCHEDULE client_uuid belongs to another account';
                        END IF;
                        SELECT COALESCE(array_agg(DISTINCT (elem)::integer ORDER BY (elem)::integer), ARRAY[]::integer[])
                        INTO v_schedule_days
                        FROM jsonb_array_elements_text(
                            CASE WHEN jsonb_typeof(v_payload->'days_of_week') = 'array' THEN v_payload->'days_of_week' ELSE '[]'::jsonb END
                        ) AS elem
                        WHERE elem ~ '^[1-7]$';
                        INSERT INTO public.company_work_schedules (
                            client_uuid, user_id, name, hours_per_day, days_of_week, is_active, is_deleted, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            COALESCE(v_payload->>'name', ''),
                            LEAST(24.0, GREATEST(0.5, COALESCE((v_payload->>'hours_per_day')::double precision, 12.0))),
                            v_schedule_days,
                            COALESCE((v_payload->>'is_active')::boolean, true),
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET name = EXCLUDED.name,
                            hours_per_day = EXCLUDED.hours_per_day,
                            days_of_week = EXCLUDED.days_of_week,
                            is_active = EXCLUDED.is_active,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.company_work_schedules.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.company_work_schedules.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'ACCOUNT_CLOSURE' THEN
                        IF v_operation = 'DELETE' THEN
                            RAISE EXCEPTION 'ACCOUNT_CLOSURE records are immutable and cannot be deleted';
                        END IF;
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        v_period_end_ms := COALESCE((v_payload->>'period_end_ms')::bigint, 0);
                        v_worker_key := COALESCE(NULLIF(trim(v_payload->>'local_worker_key'), ''), NULLIF(trim(v_local_key), ''), 'default');
                        IF v_client_uuid IS NULL OR v_period_end_ms <= 0 THEN
                            RAISE EXCEPTION 'client_uuid and positive period_end_ms are required for ACCOUNT_CLOSURE';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.account_closures ac
                            WHERE ac.client_uuid = v_client_uuid AND ac.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'ACCOUNT_CLOSURE client_uuid belongs to another account';
                        END IF;
                        PERFORM 1 FROM public.profiles WHERE id = v_profile.id FOR UPDATE;
                        SELECT MAX(ac.period_end_ms) INTO v_max_closed_ms
                        FROM public.account_closures ac
                        WHERE ac.user_id = v_profile.id
                          AND ac.local_worker_key = v_worker_key
                          AND ac.is_locked = true
                          AND ac.client_uuid <> v_client_uuid;
                        IF v_max_closed_ms IS NOT NULL AND v_period_end_ms <= v_max_closed_ms THEN
                            v_acked := v_acked || to_jsonb(v_event_id::text);
                            CONTINUE;
                        END IF;
                        INSERT INTO public.account_closures (
                            client_uuid, user_id, local_worker_key, period_start_ms, period_end_ms,
                            net_balance_carried_forward, earned_total, spending_total, draw_total,
                            deposit_total, absence_deduction_total, settlement_tx_uuid, note,
                            closed_by_user_id, closed_at_ms, is_locked, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            v_worker_key,
                            COALESCE((v_payload->>'period_start_ms')::bigint, 0),
                            v_period_end_ms,
                            COALESCE((v_payload->>'net_balance_carried_forward')::double precision, 0),
                            COALESCE((v_payload->>'earned_total')::double precision, 0),
                            COALESCE((v_payload->>'spending_total')::double precision, 0),
                            COALESCE((v_payload->>'draw_total')::double precision, 0),
                            COALESCE((v_payload->>'deposit_total')::double precision, 0),
                            COALESCE((v_payload->>'absence_deduction_total')::double precision, 0),
                            COALESCE(v_payload->>'settlement_tx_uuid', ''),
                            COALESCE(v_payload->>'note', ''),
                            v_auth_uid::text,
                            COALESCE((v_payload->>'closed_at_ms')::bigint, v_incoming_updated_ms),
                            true,
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO NOTHING;

                    WHEN 'WORKER' THEN
                        v_incoming_emp_number := NULLIF((v_payload->>'employee_number')::integer, 0);
                        IF v_incoming_emp_number IS NOT NULL AND v_incoming_emp_number < 101 THEN
                            v_incoming_emp_number := NULL;
                        END IF;
                        INSERT INTO public.worker_accounts (
                            user_id, local_worker_key, employee_name, work_mode, monthly_salary,
                            currency, standard_spending_amount, opening_balance, start_work_date,
                            stop_work_date, is_work_paused, is_spending_deducted_from_salary,
                            employee_number, contact_phone, contact_email, employee_notes,
                            is_archived, is_deleted, updated_at
                        )
                        VALUES (
                            v_profile.id,
                            COALESCE(NULLIF(trim(v_payload->>'local_worker_key'), ''), NULLIF(trim(v_local_key), ''), 'default'),
                            COALESCE(v_payload->>'employee_name', ''),
                            COALESCE(v_payload->>'work_mode', 'MONTHLY'),
                            COALESCE((v_payload->>'monthly_salary')::double precision, 0),
                            COALESCE(v_payload->>'currency', 'ريال يمني'),
                            COALESCE((v_payload->>'standard_spending_amount')::double precision, 0),
                            COALESCE((v_payload->>'opening_balance')::double precision, 0),
                            COALESCE((v_payload->>'start_work_date')::bigint, 0),
                            NULLIF(v_payload->>'stop_work_date', '')::bigint,
                            COALESCE((v_payload->>'is_work_paused')::boolean, false),
                            COALESCE((v_payload->>'is_spending_deducted_from_salary')::boolean, true),
                            v_incoming_emp_number,
                            COALESCE(v_payload->>'contact_phone', ''),
                            COALESCE(v_payload->>'contact_email', ''),
                            COALESCE(v_payload->>'employee_notes', ''),
                            COALESCE((v_payload->>'is_archived')::boolean, false),
                            (v_operation = 'DELETE'),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (user_id, local_worker_key) DO UPDATE
                        SET employee_name = EXCLUDED.employee_name,
                            work_mode = EXCLUDED.work_mode,
                            monthly_salary = EXCLUDED.monthly_salary,
                            currency = EXCLUDED.currency,
                            standard_spending_amount = EXCLUDED.standard_spending_amount,
                            opening_balance = EXCLUDED.opening_balance,
                            start_work_date = EXCLUDED.start_work_date,
                            stop_work_date = EXCLUDED.stop_work_date,
                            is_work_paused = EXCLUDED.is_work_paused,
                            is_spending_deducted_from_salary = EXCLUDED.is_spending_deducted_from_salary,
                            employee_number = CASE
                                WHEN public.worker_accounts.employee_number IS NOT NULL AND public.worker_accounts.employee_number >= 101
                                    THEN public.worker_accounts.employee_number
                                ELSE EXCLUDED.employee_number
                            END,
                            contact_phone = EXCLUDED.contact_phone,
                            contact_email = EXCLUDED.contact_email,
                            employee_notes = EXCLUDED.employee_notes,
                            is_archived = COALESCE((v_payload->>'is_archived')::boolean, public.worker_accounts.is_archived),
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE (EXTRACT(EPOCH FROM public.worker_accounts.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'TRANSACTION' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for TRANSACTION';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_transactions wt
                            WHERE wt.client_uuid = v_client_uuid AND wt.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'TRANSACTION client_uuid belongs to another account';
                        END IF;
                        SELECT EXISTS (
                            SELECT 1 FROM public.worker_transactions wt
                            WHERE wt.client_uuid = v_client_uuid AND wt.user_id = v_profile.id
                        ) INTO v_tx_existed;
                        BEGIN
                            v_locked_closure_uuid := NULLIF(trim(COALESCE(v_payload->>'locked_closure_uuid', '')), '')::uuid;
                        EXCEPTION WHEN OTHERS THEN
                            v_locked_closure_uuid := NULL;
                        END;

                        INSERT INTO public.worker_transactions (
                            client_uuid, user_id, local_worker_key, type, amount, tx_timestamp,
                            voice_text, piece_name, piece_quantity, piece_unit_price, with_spending,
                            locked_closure_uuid, is_deleted, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            COALESCE(v_payload->>'local_worker_key', ''),
                            COALESCE(v_payload->>'type', 'SPENDING'),
                            COALESCE((v_payload->>'amount')::double precision, 0),
                            COALESCE((v_payload->>'timestamp')::bigint, 0),
                            v_payload->>'voice_text',
                            v_payload->>'piece_name',
                            COALESCE((v_payload->>'piece_quantity')::double precision, 0),
                            COALESCE((v_payload->>'piece_unit_price')::double precision, 0),
                            COALESCE((v_payload->>'with_spending')::boolean, true),
                            v_locked_closure_uuid,
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET type = EXCLUDED.type,
                            amount = EXCLUDED.amount,
                            tx_timestamp = EXCLUDED.tx_timestamp,
                            voice_text = EXCLUDED.voice_text,
                            piece_name = EXCLUDED.piece_name,
                            piece_quantity = EXCLUDED.piece_quantity,
                            piece_unit_price = EXCLUDED.piece_unit_price,
                            with_spending = EXCLUDED.with_spending,
                            locked_closure_uuid = COALESCE(public.worker_transactions.locked_closure_uuid, EXCLUDED.locked_closure_uuid),
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.worker_transactions.user_id = v_profile.id
                          AND public.worker_transactions.locked_closure_uuid IS NULL
                          AND (EXTRACT(EPOCH FROM public.worker_transactions.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                        IF v_operation = 'UPSERT' AND NOT v_tx_existed THEN
                            v_new_ops := v_new_ops + 1;
                        END IF;

                    WHEN 'SALARY_HISTORY' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for SALARY_HISTORY';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_salary_histories sh
                            WHERE sh.client_uuid = v_client_uuid AND sh.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'SALARY_HISTORY client_uuid belongs to another account';
                        END IF;
                        INSERT INTO public.worker_salary_histories (
                            client_uuid, user_id, local_worker_key, monthly_salary, daily_rate,
                            effective_start_date, note, is_deleted, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            COALESCE(v_payload->>'local_worker_key', ''),
                            COALESCE((v_payload->>'monthly_salary')::double precision, 0),
                            COALESCE((v_payload->>'daily_rate')::double precision, 0),
                            COALESCE((v_payload->>'effective_start_date')::bigint, 0),
                            COALESCE(v_payload->>'note', ''),
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET monthly_salary = EXCLUDED.monthly_salary,
                            daily_rate = EXCLUDED.daily_rate,
                            effective_start_date = EXCLUDED.effective_start_date,
                            note = EXCLUDED.note,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.worker_salary_histories.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.worker_salary_histories.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'SPENDING_HISTORY' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for SPENDING_HISTORY';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_spending_histories sph
                            WHERE sph.client_uuid = v_client_uuid AND sph.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'SPENDING_HISTORY client_uuid belongs to another account';
                        END IF;
                        v_spending_amount := COALESCE((v_payload->>'daily_amount')::double precision, 0);
                        IF v_operation = 'UPSERT' AND v_spending_amount < 0 THEN
                            RAISE EXCEPTION 'daily_amount must be non-negative';
                        END IF;
                        INSERT INTO public.worker_spending_histories (
                            client_uuid, user_id, local_worker_key, daily_amount,
                            effective_start_date, note, is_deleted, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            COALESCE(NULLIF(trim(v_payload->>'local_worker_key'), ''), NULLIF(trim(v_local_key), ''), 'default'),
                            v_spending_amount,
                            COALESCE((v_payload->>'effective_start_date')::bigint, 0),
                            COALESCE(v_payload->>'note', ''),
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET local_worker_key = EXCLUDED.local_worker_key,
                            daily_amount = EXCLUDED.daily_amount,
                            effective_start_date = EXCLUDED.effective_start_date,
                            note = EXCLUDED.note,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.worker_spending_histories.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.worker_spending_histories.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'LEAVE' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for LEAVE';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_leaves wl
                            WHERE wl.client_uuid = v_client_uuid AND wl.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'LEAVE client_uuid belongs to another account';
                        END IF;
                        INSERT INTO public.worker_leaves (
                            client_uuid, user_id, local_worker_key, start_date, end_date,
                            reason, created_at, is_deleted, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            COALESCE(v_payload->>'local_worker_key', ''),
                            COALESCE((v_payload->>'start_date')::bigint, 0),
                            NULLIF(v_payload->>'end_date', '')::bigint,
                            COALESCE(v_payload->>'reason', ''),
                            COALESCE((v_payload->>'created_at')::bigint, 0),
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET start_date = EXCLUDED.start_date,
                            end_date = EXCLUDED.end_date,
                            reason = EXCLUDED.reason,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.worker_leaves.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.worker_leaves.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'PIECE_TYPE' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for PIECE_TYPE';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_piece_types pt
                            WHERE pt.client_uuid = v_client_uuid AND pt.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'PIECE_TYPE client_uuid belongs to another account';
                        END IF;
                        INSERT INTO public.worker_piece_types (
                            client_uuid, user_id, local_worker_key, name, unit_price,
                            created_at, is_deleted, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            COALESCE(v_payload->>'local_worker_key', ''),
                            COALESCE(v_payload->>'name', ''),
                            COALESCE((v_payload->>'unit_price')::double precision, 0),
                            COALESCE((v_payload->>'created_at')::bigint, 0),
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET name = EXCLUDED.name,
                            unit_price = EXCLUDED.unit_price,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.worker_piece_types.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.worker_piece_types.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'CURRENCY' THEN
                        v_client_uuid := COALESCE(NULLIF(v_payload->>'client_uuid', '')::uuid, v_event_id);
                        INSERT INTO public.worker_currencies (
                            client_uuid, user_id, local_worker_key, local_currency_id, name, symbol, flag, is_custom, is_deleted, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            COALESCE(NULLIF(trim(v_payload->>'local_worker_key'), ''), NULLIF(trim(v_local_key), ''), 'default'),
                            COALESCE(NULLIF(trim(v_payload->>'local_currency_id'), ''), NULLIF(trim(v_payload->>'local_id'), ''), v_local_key),
                            COALESCE(v_payload->>'name', ''),
                            COALESCE(v_payload->>'symbol', ''),
                            COALESCE(NULLIF(v_payload->>'flag', ''), '💱'),
                            COALESCE((v_payload->>'is_custom')::boolean, false),
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (user_id, local_currency_id) DO UPDATE
                        SET local_worker_key = COALESCE(NULLIF(trim(EXCLUDED.local_worker_key), ''), public.worker_currencies.local_worker_key),
                            name = EXCLUDED.name,
                            symbol = EXCLUDED.symbol,
                            flag = EXCLUDED.flag,
                            is_custom = EXCLUDED.is_custom,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE (EXTRACT(EPOCH FROM public.worker_currencies.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'PAYMENT_REQUEST' THEN
                        IF v_operation = 'UPSERT' THEN
                            v_client_uuid := COALESCE(NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid, v_event_id);
                            v_plan_id_text := NULLIF(trim(COALESCE(v_payload->>'plan_id', '')), '');
                            IF v_plan_id_text IS NOT NULL
                               AND v_plan_id_text ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' THEN
                                v_plan_uuid := v_plan_id_text::uuid;
                            ELSE
                                v_plan_uuid := NULL;
                            END IF;

                            PERFORM public.submit_manual_payment_request(
                                p_client_uuid => v_client_uuid,
                                p_plan_id => v_plan_uuid,
                                p_plan_code => COALESCE(v_payload->>'plan_code', ''),
                                p_billing_period => COALESCE(NULLIF(trim(v_payload->>'billing_period'), ''), 'MONTHLY'),
                                p_transfer_reference => COALESCE(v_payload->>'transfer_reference', ''),
                                p_user_note => COALESCE(v_payload->>'user_note', '')
                            );
                        END IF;
                END CASE;
            END IF;

            v_acked := v_acked || to_jsonb(v_event_id::text);
        END LOOP;
    END IF;

    UPDATE public.profiles
    SET last_sync_at = now(),
        app_version = COALESCE(NULLIF(p_app_version, ''), app_version),
        trial_operations_used = trial_operations_used + v_new_ops,
        updated_at = now()
    WHERE id = v_profile.id
    RETURNING * INTO v_profile;

    SELECT * INTO v_eval FROM public.compute_effective_profile_access(v_profile);
    IF v_eval.effective_status IS DISTINCT FROM v_profile.account_status THEN
        UPDATE public.profiles
        SET account_status = v_eval.effective_status, updated_at = now()
        WHERE id = v_profile.id
        RETURNING * INTO v_profile;
    END IF;

    UPDATE public.devices
    SET last_sync_at = now(),
        last_seen_at = now(),
        app_version = COALESCE(NULLIF(p_app_version, ''), app_version)
    WHERE device_id = p_device_id AND user_id = v_profile.id;

    RETURN public.build_account_status_payload(v_profile) || jsonb_build_object(
        'acked_event_ids', v_acked,
        'deferred_event_ids', v_deferred
    );
END;
$$;

-- ----------------------------------------------------------------------------
-- 11. الصلاحيات الصارمة وإعادة تحميل مخطط PostgREST
-- ----------------------------------------------------------------------------
REVOKE ALL ON FUNCTION public.prevent_client_access_tampering() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.build_account_status_payload(public.profiles) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.build_account_status_payload(public.profiles) TO service_role;

REVOKE ALL ON FUNCTION public.resolve_current_profile(boolean) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.resolve_current_profile(boolean) TO service_role;

REVOKE ALL ON FUNCTION public.bootstrap_offline_account(uuid, text, uuid, timestamptz, timestamptz, text, integer, text, text, text, text, text, boolean) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.bootstrap_offline_account(uuid, text, uuid, timestamptz, timestamptz, text, integer, text, text, text, text, text, boolean) TO authenticated;

REVOKE ALL ON FUNCTION public.link_current_auth_phone_identity() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.link_current_auth_phone_identity() TO authenticated;

REVOKE ALL ON FUNCTION public.create_phone_link_challenge(text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.create_phone_link_challenge(text) TO authenticated;

REVOKE ALL ON FUNCTION public.complete_phone_link_challenge(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.complete_phone_link_challenge(uuid) TO authenticated;

REVOKE ALL ON FUNCTION public.process_sync_batch(uuid, text, text, jsonb) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.process_sync_batch(uuid, text, text, jsonb) TO authenticated;

COMMIT;

NOTIFY pgrst, 'reload schema';
