-- ============================================================================
-- إصلاح جذري لربط Supabase Auth (البريد / Google / رقم الهاتف) بملف الحساب في public.profiles
-- المشروع: حساب العامل الذكي (Smart Worker Account)
-- آمن للتنفيذ أكثر من مرة (Idempotent) في Supabase Dashboard -> SQL Editor
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ----------------------------------------------------------------------------
-- 1. جدول ربط الهويات المتعددة (Profile Auth Identities) وتحديات الربط الموثقة
-- ----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.profile_auth_identities (
    auth_user_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
    profile_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    identity_type text NOT NULL DEFAULT 'PRIMARY',
    verified_contact text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_profile_auth_identities_profile_id
    ON public.profile_auth_identities(profile_id);

CREATE TABLE IF NOT EXISTS public.profile_link_challenges (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    challenge_secret uuid UNIQUE NOT NULL DEFAULT gen_random_uuid(),
    target_profile_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    target_phone_digits text NOT NULL,
    created_by_auth_uid uuid NOT NULL,
    expires_at timestamptz NOT NULL DEFAULT (now() + interval '15 minutes'),
    consumed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.profile_auth_identities ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profile_link_challenges ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS profile_link_challenges_deny_direct ON public.profile_link_challenges;
CREATE POLICY profile_link_challenges_deny_direct ON public.profile_link_challenges
    FOR ALL TO authenticated, anon
    USING (false)
    WITH CHECK (false);

-- ----------------------------------------------------------------------------
-- 2. دوال التطبيع والتحقق من الملكية وحلّ الهوية الموحّد
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.normalize_phone_digits(p_phone text)
RETURNS text
LANGUAGE plpgsql
IMMUTABLE
AS $$
DECLARE
    v_ascii text;
    v_digits text;
BEGIN
    IF p_phone IS NULL THEN
        RETURN '';
    END IF;

    v_ascii := translate(
        trim(p_phone),
        '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹',
        '01234567890123456789'
    );
    v_digits := regexp_replace(v_ascii, '[^0-9]', '', 'g');

    IF length(v_digits) = 0 THEN
        RETURN '';
    END IF;

    WHILE left(v_digits, 2) = '00' LOOP
        v_digits := substr(v_digits, 3);
    END LOOP;

    IF v_digits ~ '^7[0-9]{8}$' THEN
        RETURN '967' || v_digits;
    ELSIF v_digits ~ '^07[0-9]{8}$' THEN
        RETURN '967' || substr(v_digits, 2);
    END IF;

    RETURN v_digits;
END;
$$;

CREATE OR REPLACE FUNCTION public.extract_verified_auth_phone_digits(
    p_phone text,
    p_email text,
    p_phone_confirmed_at timestamptz,
    p_email_confirmed_at timestamptz,
    p_is_anon boolean
)
RETURNS text
LANGUAGE plpgsql
IMMUTABLE
AS $$
DECLARE
    v_local_part text;
BEGIN
    IF COALESCE(p_is_anon, true) THEN
        RETURN '';
    END IF;

    IF p_phone_confirmed_at IS NOT NULL AND length(trim(COALESCE(p_phone, ''))) > 0 THEN
        RETURN public.normalize_phone_digits(p_phone);
    END IF;

    -- توافق مع صيغة البريد الاصطناعي لأرقام الهاتف (الحالية والقديمة) إذا كان البريد مؤكداً
    IF p_email_confirmed_at IS NOT NULL AND (
        lower(trim(COALESCE(p_email, ''))) LIKE '%@phone.smartworker.app'
        OR lower(trim(COALESCE(p_email, ''))) LIKE '%@smartworker.local'
    ) THEN
        v_local_part := split_part(lower(trim(p_email)), '@', 1);
        RETURN public.normalize_phone_digits(v_local_part);
    END IF;

    RETURN '';
END;
$$;

CREATE OR REPLACE FUNCTION public.is_profile_owned_by_auth_uid(
    p_profile_id uuid,
    p_auth_uid uuid DEFAULT auth.uid()
)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT CASE
        WHEN p_profile_id IS NULL OR p_auth_uid IS NULL THEN false
        ELSE (
            EXISTS (
                SELECT 1
                FROM public.profiles p
                WHERE p.id = p_profile_id
                  AND p.auth_user_id = p_auth_uid
            )
            OR EXISTS (
                SELECT 1
                FROM public.profile_auth_identities pai
                WHERE pai.profile_id = p_profile_id
                  AND pai.auth_user_id = p_auth_uid
            )
        )
    END;
$$;

CREATE OR REPLACE FUNCTION public.resolve_current_profile(
    p_allow_verified_link boolean DEFAULT true
)
RETURNS public.profiles
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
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

    -- 1) البحث المباشر بالمعرّف الأساسي في profiles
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

    -- 2) البحث في جدول الهويات المتعددة المرتبطة بنفس الحساب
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

    -- 3) قراءة بيانات التحقق الموثوقة من auth.users لربط الحساب تلقائياً عند تطابق بريد أو هاتف موثق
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
        ORDER BY p.is_admin DESC, (p.account_status = 'ACTIVE') DESC, p.created_at ASC
        LIMIT 1;

        IF v_profile.id IS NOT NULL THEN
            v_identity_type := 'EMAIL';
            v_verified_contact := v_verified_email;
        END IF;
    END IF;

    -- مطابقة برقم الهاتف المؤكد (أو المطبّع +967...) — يشترط extract_verified_auth_phone_digits وجود تأكيد هاتف أو بريد اصطناعي
    IF v_profile.id IS NULL AND (v_phone_confirmed IS NOT NULL OR v_email_confirmed IS NOT NULL) AND length(v_verified_phone_digits) > 0 THEN
        SELECT p.* INTO v_profile
        FROM public.profiles p
        WHERE public.normalize_phone_digits(p.phone) = v_verified_phone_digits
        ORDER BY p.is_admin DESC, (p.account_status = 'ACTIVE') DESC, p.created_at ASC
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
            phone = CASE WHEN length(v_verified_phone_digits) > 0 AND length(trim(phone)) = 0 THEN ('+' || v_verified_phone_digits) ELSE phone END,
            updated_at = now()
        WHERE id = v_profile.id
        RETURNING * INTO v_profile;
    END IF;

    RETURN v_profile;
END;
$$;

-- ----------------------------------------------------------------------------
-- 3. تحديث سياسات RLS لدعم الهويات المرتبطة في profile_auth_identities و Storage
-- ----------------------------------------------------------------------------

DROP POLICY IF EXISTS profiles_select_own ON public.profiles;
CREATE POLICY profiles_select_own ON public.profiles
    FOR SELECT TO authenticated
    USING (public.is_profile_owned_by_auth_uid(id));

DROP POLICY IF EXISTS profiles_update_own ON public.profiles;
CREATE POLICY profiles_update_own ON public.profiles
    FOR UPDATE TO authenticated
    USING (public.is_profile_owned_by_auth_uid(id))
    WITH CHECK (public.is_profile_owned_by_auth_uid(id));

DROP POLICY IF EXISTS profiles_insert_own ON public.profiles;
CREATE POLICY profiles_insert_own ON public.profiles
    FOR INSERT TO authenticated
    WITH CHECK (
        auth_user_id = auth.uid()
        AND account_status = 'TRIAL'
        AND COALESCE(is_admin, false) = false
    );

DROP POLICY IF EXISTS profile_auth_identities_select_own ON public.profile_auth_identities;
CREATE POLICY profile_auth_identities_select_own ON public.profile_auth_identities
    FOR SELECT TO authenticated
    USING (public.is_profile_owned_by_auth_uid(profile_id));

DROP POLICY IF EXISTS devices_select_own ON public.devices;
CREATE POLICY devices_select_own ON public.devices
    FOR SELECT TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS access_grants_select_own ON public.access_grants;
CREATE POLICY access_grants_select_own ON public.access_grants
    FOR SELECT TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS install_events_select_own ON public.install_events;
CREATE POLICY install_events_select_own ON public.install_events
    FOR SELECT TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS sync_events_select_own ON public.sync_events;
CREATE POLICY sync_events_select_own ON public.sync_events
    FOR SELECT TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS worker_accounts_rw_own ON public.worker_accounts;
CREATE POLICY worker_accounts_rw_own ON public.worker_accounts
    FOR ALL TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id))
    WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS worker_transactions_rw_own ON public.worker_transactions;
CREATE POLICY worker_transactions_rw_own ON public.worker_transactions
    FOR ALL TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id))
    WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS worker_salary_histories_rw_own ON public.worker_salary_histories;
CREATE POLICY worker_salary_histories_rw_own ON public.worker_salary_histories
    FOR ALL TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id))
    WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS worker_leaves_rw_own ON public.worker_leaves;
CREATE POLICY worker_leaves_rw_own ON public.worker_leaves
    FOR ALL TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id))
    WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS worker_piece_types_rw_own ON public.worker_piece_types;
CREATE POLICY worker_piece_types_rw_own ON public.worker_piece_types
    FOR ALL TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id))
    WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS worker_currencies_rw_own ON public.worker_currencies;
CREATE POLICY worker_currencies_rw_own ON public.worker_currencies
    FOR ALL TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id))
    WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS subscription_plans_read_active ON public.subscription_plans;
CREATE POLICY subscription_plans_read_active ON public.subscription_plans
    FOR SELECT TO authenticated, anon
    USING (is_active = true OR public.is_current_admin());

DROP POLICY IF EXISTS subscriptions_select_own ON public.subscriptions;
CREATE POLICY subscriptions_select_own ON public.subscriptions
    FOR SELECT TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id) OR public.is_current_admin());

DROP POLICY IF EXISTS payments_select_own ON public.payments;
CREATE POLICY payments_select_own ON public.payments
    FOR SELECT TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id) OR public.is_current_admin());

DROP POLICY IF EXISTS admin_actions_select_admin ON public.admin_actions;
CREATE POLICY admin_actions_select_admin ON public.admin_actions
    FOR SELECT TO authenticated
    USING (public.is_current_admin());

-- Storage worker-backups: السماح بكل الهويات المرتبطة بالوصول لمجلد الحساب الموحّد
DROP POLICY IF EXISTS worker_backups_select_own ON storage.objects;
CREATE POLICY worker_backups_select_own ON storage.objects
    FOR SELECT TO authenticated
    USING (
        bucket_id = 'worker-backups'
        AND (
            (storage.foldername(name))[1] = auth.uid()::text
            OR EXISTS (
                SELECT 1
                FROM public.profile_auth_identities pai_target
                JOIN public.profile_auth_identities pai_caller ON pai_caller.profile_id = pai_target.profile_id
                WHERE pai_caller.auth_user_id = auth.uid()
                  AND pai_target.auth_user_id::text = (storage.foldername(name))[1]
            )
            OR EXISTS (
                SELECT 1
                FROM public.profiles p
                JOIN public.profile_auth_identities pai ON pai.profile_id = p.id
                WHERE pai.auth_user_id = auth.uid()
                  AND (p.auth_user_id::text = (storage.foldername(name))[1] OR p.id::text = (storage.foldername(name))[1])
            )
        )
    );

DROP POLICY IF EXISTS worker_backups_insert_own ON storage.objects;
CREATE POLICY worker_backups_insert_own ON storage.objects
    FOR INSERT TO authenticated
    WITH CHECK (
        bucket_id = 'worker-backups'
        AND (
            (storage.foldername(name))[1] = auth.uid()::text
            OR EXISTS (
                SELECT 1
                FROM public.profile_auth_identities pai_target
                JOIN public.profile_auth_identities pai_caller ON pai_caller.profile_id = pai_target.profile_id
                WHERE pai_caller.auth_user_id = auth.uid()
                  AND pai_target.auth_user_id::text = (storage.foldername(name))[1]
            )
            OR EXISTS (
                SELECT 1
                FROM public.profiles p
                JOIN public.profile_auth_identities pai ON pai.profile_id = p.id
                WHERE pai.auth_user_id = auth.uid()
                  AND (p.auth_user_id::text = (storage.foldername(name))[1] OR p.id::text = (storage.foldername(name))[1])
            )
        )
    );

DROP POLICY IF EXISTS worker_backups_update_own ON storage.objects;
CREATE POLICY worker_backups_update_own ON storage.objects
    FOR UPDATE TO authenticated
    USING (
        bucket_id = 'worker-backups'
        AND (
            (storage.foldername(name))[1] = auth.uid()::text
            OR EXISTS (
                SELECT 1
                FROM public.profile_auth_identities pai_target
                JOIN public.profile_auth_identities pai_caller ON pai_caller.profile_id = pai_target.profile_id
                WHERE pai_caller.auth_user_id = auth.uid()
                  AND pai_target.auth_user_id::text = (storage.foldername(name))[1]
            )
            OR EXISTS (
                SELECT 1
                FROM public.profiles p
                JOIN public.profile_auth_identities pai ON pai.profile_id = p.id
                WHERE pai.auth_user_id = auth.uid()
                  AND (p.auth_user_id::text = (storage.foldername(name))[1] OR p.id::text = (storage.foldername(name))[1])
            )
        )
    )
    WITH CHECK (
        bucket_id = 'worker-backups'
        AND (
            (storage.foldername(name))[1] = auth.uid()::text
            OR EXISTS (
                SELECT 1
                FROM public.profile_auth_identities pai_target
                JOIN public.profile_auth_identities pai_caller ON pai_caller.profile_id = pai_target.profile_id
                WHERE pai_caller.auth_user_id = auth.uid()
                  AND pai_target.auth_user_id::text = (storage.foldername(name))[1]
            )
            OR EXISTS (
                SELECT 1
                FROM public.profiles p
                JOIN public.profile_auth_identities pai ON pai.profile_id = p.id
                WHERE pai.auth_user_id = auth.uid()
                  AND (p.auth_user_id::text = (storage.foldername(name))[1] OR p.id::text = (storage.foldername(name))[1])
            )
        )
    );

DROP POLICY IF EXISTS worker_backups_delete_own ON storage.objects;
CREATE POLICY worker_backups_delete_own ON storage.objects
    FOR DELETE TO authenticated
    USING (
        bucket_id = 'worker-backups'
        AND (
            (storage.foldername(name))[1] = auth.uid()::text
            OR EXISTS (
                SELECT 1
                FROM public.profile_auth_identities pai_target
                JOIN public.profile_auth_identities pai_caller ON pai_caller.profile_id = pai_target.profile_id
                WHERE pai_caller.auth_user_id = auth.uid()
                  AND pai_target.auth_user_id::text = (storage.foldername(name))[1]
            )
            OR EXISTS (
                SELECT 1
                FROM public.profiles p
                JOIN public.profile_auth_identities pai ON pai.profile_id = p.id
                WHERE pai.auth_user_id = auth.uid()
                  AND (p.auth_user_id::text = (storage.foldername(name))[1] OR p.id::text = (storage.foldername(name))[1])
            )
        )
    );

-- ----------------------------------------------------------------------------
-- 4. تحديث دوال RPC لاستخدام resolve_current_profile وإرجاع owner_auth_user_id
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.build_account_status_payload(p_profile public.profiles)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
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
BEGIN
    SELECT * INTO v_eval FROM public.compute_effective_profile_access(p_profile);

    SELECT COALESCE(jsonb_agg(jsonb_build_object(
        'id', sp.id,
        'code', sp.code,
        'name', sp.name,
        'description', sp.description,
        'billing_period', sp.billing_period,
        'price', sp.price,
        'currency', sp.currency,
        'currency_name', COALESCE(NULLIF(trim(sp.currency_name), ''), (SELECT currency_name FROM public.resolve_currency_metadata(sp.currency, NULL, NULL))),
        'currency_symbol', COALESCE(NULLIF(trim(sp.currency_symbol), ''), (SELECT currency_symbol FROM public.resolve_currency_metadata(sp.currency, NULL, NULL))),
        'duration_days', sp.duration_days,
        'discount_percent', sp.discount_percent,
        'account_tier', COALESCE(NULLIF(upper(trim(sp.account_tier)), ''), 'INDIVIDUAL'),
        'max_workers', GREATEST(1, COALESCE(sp.max_workers, 1)),
        'operations_limit', sp.operations_limit,
        'features', COALESCE(sp.features, '')
    ) ORDER BY sp.sort_order ASC, sp.price ASC), '[]'::jsonb)
    INTO v_plans
    FROM public.subscription_plans sp
    WHERE sp.is_active = true;

    SELECT COALESCE(jsonb_agg(jsonb_build_object(
        'id', py.id,
        'client_uuid', COALESCE(py.client_uuid::text, py.id::text),
        'plan_name', COALESCE(NULLIF(py.plan_name, ''), ''),
        'billing_period', py.billing_period,
        'amount', py.amount,
        'currency', py.currency,
        'currency_name', COALESCE(NULLIF(trim(py.currency_name), ''), (SELECT currency_name FROM public.resolve_currency_metadata(py.currency, NULL, NULL))),
        'currency_symbol', COALESCE(NULLIF(trim(py.currency_symbol), ''), (SELECT currency_symbol FROM public.resolve_currency_metadata(py.currency, NULL, NULL))),
        'status', py.status,
        'provider', py.provider,
        'transfer_reference', py.transfer_reference,
        'user_note', py.user_note,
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
        'status', s.status,
        'expires_at', (EXTRACT(EPOCH FROM s.expires_at) * 1000)::bigint
    )
    INTO v_active_sub
    FROM public.subscriptions s
    LEFT JOIN public.subscription_plans sp ON sp.id = s.plan_id
    WHERE s.user_id = p_profile.id
    ORDER BY s.expires_at DESC
    LIMIT 1;

    SELECT support_contact, admin_whatsapp_number, transfer_instructions
    INTO v_support, v_whatsapp, v_transfer_info
    FROM public.trial_config WHERE id = 1;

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
        'account_tier', COALESCE(NULLIF(upper(trim(p_profile.account_tier)), ''), 'INDIVIDUAL'),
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

CREATE OR REPLACE FUNCTION public.is_current_admin()
RETURNS boolean
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_is_admin boolean := false;
BEGIN
    IF v_uid IS NULL THEN
        RETURN false;
    END IF;

    SELECT p.is_admin INTO v_is_admin
    FROM public.profiles p
    WHERE p.auth_user_id = v_uid
       OR EXISTS (
           SELECT 1
           FROM public.profile_auth_identities pai
           WHERE pai.profile_id = p.id
             AND pai.auth_user_id = v_uid
       )
    ORDER BY p.is_admin DESC
    LIMIT 1;

    RETURN COALESCE(v_is_admin, false);
END;
$$;

CREATE OR REPLACE FUNCTION public.require_admin_uid()
RETURNS uuid
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_is_admin boolean := false;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    v_is_admin := public.is_current_admin();
    IF COALESCE(v_is_admin, false) = false THEN
        RAISE EXCEPTION 'Forbidden: admin privilege required';
    END IF;

    RETURN v_uid;
END;
$$;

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
SET search_path = public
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
    v_candidate_local_user_id uuid;
    v_raw_phone_fallback text := '';
    v_raw_email_fallback text := '';
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF p_device_id IS NULL OR length(trim(p_device_id)) = 0 THEN
        RAISE EXCEPTION 'device_id is required';
    END IF;

    SELECT * INTO v_cfg FROM public.trial_config WHERE id = 1;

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
    v_verified_phone_digits := public.extract_verified_auth_phone_digits(v_auth_phone, v_auth_email, v_phone_confirmed, v_email_confirmed, v_is_anon);
    v_verified_phone := CASE WHEN length(v_verified_phone_digits) > 0 THEN ('+' || v_verified_phone_digits) ELSE '' END;

    -- احتياطي آمن لحفظ الرقم/البريد عند إنشاء ملف جديد فقط (لا يُستخدم أبداً للربط بحساب موجود دون تأكيد)
    IF length(trim(COALESCE(v_auth_phone, ''))) > 0 THEN
        v_raw_phone_fallback := '+' || public.normalize_phone_digits(v_auth_phone);
    ELSIF lower(trim(COALESCE(v_auth_email, ''))) LIKE '%@phone.smartworker.app'
       OR lower(trim(COALESCE(v_auth_email, ''))) LIKE '%@smartworker.local' THEN
        v_raw_phone_fallback := '+' || public.normalize_phone_digits(split_part(lower(trim(v_auth_email)), '@', 1));
    ELSE
        v_raw_phone_fallback := COALESCE(trim(p_phone), '');
    END IF;
    IF length(trim(COALESCE(v_auth_email, ''))) > 0
       AND lower(trim(v_auth_email)) NOT LIKE '%@phone.smartworker.app'
       AND lower(trim(v_auth_email)) NOT LIKE '%@smartworker.local' THEN
        v_raw_email_fallback := lower(trim(v_auth_email));
    ELSE
        v_raw_email_fallback := COALESCE(trim(p_email), '');
    END IF;

    -- 1) البحث الموحد عبر auth_user_id أو profile_auth_identities أو البريد/الهاتف المؤكد
    SELECT * INTO v_profile FROM public.resolve_current_profile(true);

    IF v_profile.id IS NULL THEN
        v_trial_start := LEAST(COALESCE(p_account_created_at, now()), now());
        v_access_until := v_trial_start + (COALESCE(v_cfg.default_trial_days, 15) || ' days')::interval;
        v_grace_until := CASE
            WHEN COALESCE(v_cfg.default_grace_days, 3) > 0 THEN v_access_until + (v_cfg.default_grace_days || ' days')::interval
            ELSE NULL
        END;

        -- تفادي تعارض UNIQUE(local_user_id) إذا كان نفس الجهاز يبدّل بين حسابين أو بعد إعادة تثبيت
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
                auth_user_id, local_user_id, display_name, phone, email,
                account_status, trial_started_at, trial_ends_at, access_until,
                trial_operations_limit, trial_operations_used, grace_days, grace_until,
                first_active_at, app_version, first_sync_at, last_sync_at, last_login_at, created_at, updated_at
            )
            VALUES (
                v_auth_uid, v_candidate_local_user_id, COALESCE(trim(p_display_name), ''),
                COALESCE(NULLIF(v_verified_phone, ''), NULLIF(v_raw_phone_fallback, ''), ''),
                COALESCE(NULLIF(v_verified_email, ''), NULLIF(v_raw_email_fallback, ''), ''),
                'TRIAL', v_trial_start, v_access_until, v_access_until,
                CASE WHEN v_cfg.trial_mode IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN v_cfg.default_operations_limit ELSE NULL END,
                0, COALESCE(v_cfg.default_grace_days, 3), v_grace_until,
                v_trial_start, COALESCE(p_app_version, '1.3.3'), now(), now(), now(), v_trial_start, now()
            )
            RETURNING * INTO v_profile;
        EXCEPTION WHEN unique_violation THEN
            SELECT * INTO v_profile FROM public.resolve_current_profile(true);
            IF v_profile.id IS NULL THEN
                v_candidate_local_user_id := gen_random_uuid();
                INSERT INTO public.profiles (
                    auth_user_id, local_user_id, display_name, phone, email,
                    account_status, trial_started_at, trial_ends_at, access_until,
                    trial_operations_limit, trial_operations_used, grace_days, grace_until,
                    first_active_at, app_version, first_sync_at, last_sync_at, last_login_at, created_at, updated_at
                )
                VALUES (
                    v_auth_uid, v_candidate_local_user_id, COALESCE(trim(p_display_name), ''),
                    COALESCE(NULLIF(v_verified_phone, ''), NULLIF(v_raw_phone_fallback, ''), ''),
                    COALESCE(NULLIF(v_verified_email, ''), NULLIF(v_raw_email_fallback, ''), ''),
                    'TRIAL', v_trial_start, v_access_until, v_access_until,
                    CASE WHEN v_cfg.trial_mode IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN v_cfg.default_operations_limit ELSE NULL END,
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
            CASE WHEN length(v_verified_phone) > 0 THEN 'PHONE' WHEN length(v_verified_email) > 0 THEN 'EMAIL' ELSE 'PRIMARY' END,
            COALESCE(NULLIF(v_verified_email, ''), NULLIF(v_verified_phone, ''), COALESCE(NULLIF(v_raw_email_fallback, ''), v_raw_phone_fallback))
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
                'فترة تجريبية مجانية (' || COALESCE(v_cfg.default_trial_days, 15) || ' يوماً)'
            );
        END IF;
    ELSE
        UPDATE public.profiles
        SET auth_user_id = COALESCE(auth_user_id, v_auth_uid),
            display_name = CASE WHEN length(trim(COALESCE(p_display_name, ''))) > 0 AND length(trim(display_name)) = 0 THEN trim(p_display_name) ELSE display_name END,
            phone = CASE WHEN length(v_verified_phone) > 0 AND length(trim(phone)) = 0 THEN v_verified_phone ELSE phone END,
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
            CASE WHEN length(v_verified_phone) > 0 THEN 'PHONE' WHEN length(v_verified_email) > 0 THEN 'EMAIL' ELSE 'PRIMARY' END,
            COALESCE(NULLIF(v_verified_email, ''), v_verified_phone)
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

CREATE OR REPLACE FUNCTION public.fetch_account_status(
    p_local_user_id uuid,
    p_device_id text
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
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);

    IF v_profile.id IS NULL THEN
        RETURN jsonb_build_object('found', false, 'server_now', (EXTRACT(EPOCH FROM now()) * 1000)::bigint);
    END IF;

    SELECT * INTO v_eval FROM public.compute_effective_profile_access(v_profile);
    IF v_eval.effective_status IS DISTINCT FROM v_profile.account_status THEN
        UPDATE public.profiles
        SET account_status = v_eval.effective_status, updated_at = now()
        WHERE id = v_profile.id
        RETURNING * INTO v_profile;
    END IF;

    UPDATE public.devices SET last_seen_at = now() WHERE device_id = p_device_id AND user_id = v_profile.id;

    RETURN public.build_account_status_payload(v_profile);
END;
$$;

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
    v_event jsonb;
    v_event_id uuid;
    v_entity_type text;
    v_operation text;
    v_local_key text;
    v_client_created_ms bigint;
    v_payload jsonb;
    v_inserted_event_id uuid;
    v_acked jsonb := '[]'::jsonb;
    v_deferred jsonb := '[]'::jsonb;
    v_client_uuid uuid;
    v_new_ops integer := 0;
    v_pay_plan public.subscription_plans%ROWTYPE;
    v_pay_amount numeric(12, 2);
    v_worker_key text;
    v_worker_archived boolean;
    v_existing_worker public.worker_accounts%ROWTYPE;
    v_active_workers_count integer;
    v_allowed_workers integer;
    v_incoming_updated_ms bigint;
    v_incoming_updated_ts timestamptz;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);

    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not bootstrapped yet';
    END IF;

    SELECT * INTO v_eval FROM public.compute_effective_profile_access(v_profile);

    IF p_events IS NOT NULL AND jsonb_typeof(p_events) = 'array' THEN
        FOR v_event IN SELECT * FROM jsonb_array_elements(p_events)
        LOOP
            v_event_id := (v_event->>'event_id')::uuid;
            v_entity_type := COALESCE(v_event->>'entity_type', 'UNKNOWN');
            v_operation := COALESCE(v_event->>'operation', 'UPSERT');
            v_local_key := COALESCE(v_event->>'local_entity_key', '');
            v_client_created_ms := COALESCE((v_event->>'created_at')::bigint, (EXTRACT(EPOCH FROM now()) * 1000)::bigint);
            v_payload := COALESCE(v_event->'payload', '{}'::jsonb);

            IF v_entity_type NOT IN ('PROFILE', 'PAYMENT_REQUEST') AND NOT v_eval.can_write THEN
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

            IF v_inserted_event_id IS NOT NULL THEN
                CASE v_entity_type
                    WHEN 'PROFILE' THEN
                        UPDATE public.profiles
                        SET display_name = COALESCE(NULLIF(v_payload->>'display_name', ''), display_name),
                            phone = COALESCE(NULLIF(v_payload->>'phone', ''), phone),
                            email = COALESCE(NULLIF(v_payload->>'email', ''), email),
                            app_version = COALESCE(NULLIF(p_app_version, ''), app_version),
                            updated_at = now()
                        WHERE id = v_profile.id;

                    WHEN 'WORKER' THEN
                        INSERT INTO public.worker_accounts (
                            user_id, local_worker_key, employee_name, work_mode, monthly_salary,
                            currency, standard_spending_amount, opening_balance, start_work_date,
                            stop_work_date, is_work_paused, is_spending_deducted_from_salary, is_archived, is_deleted, updated_at
                        )
                        VALUES (
                            v_profile.id,
                            COALESCE(v_payload->>'local_worker_key', v_local_key),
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
                            is_archived = COALESCE((v_payload->>'is_archived')::boolean, public.worker_accounts.is_archived),
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE (EXTRACT(EPOCH FROM public.worker_accounts.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'TRANSACTION' THEN
                        v_client_uuid := (v_payload->>'client_uuid')::uuid;
                        INSERT INTO public.worker_transactions (
                            client_uuid, user_id, local_worker_key, type, amount, tx_timestamp,
                            voice_text, piece_name, piece_quantity, piece_unit_price, is_deleted, updated_at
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
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE (EXTRACT(EPOCH FROM public.worker_transactions.updated_at) * 1000)::bigint <= v_incoming_updated_ms;
                        IF v_operation = 'UPSERT' THEN
                            v_new_ops := v_new_ops + 1;
                        END IF;

                    WHEN 'SALARY_HISTORY' THEN
                        v_client_uuid := (v_payload->>'client_uuid')::uuid;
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
                        WHERE (EXTRACT(EPOCH FROM public.worker_salary_histories.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'LEAVE' THEN
                        v_client_uuid := (v_payload->>'client_uuid')::uuid;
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
                        WHERE (EXTRACT(EPOCH FROM public.worker_leaves.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'PIECE_TYPE' THEN
                        v_client_uuid := (v_payload->>'client_uuid')::uuid;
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
                        WHERE (EXTRACT(EPOCH FROM public.worker_piece_types.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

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
                        v_client_uuid := COALESCE(NULLIF(v_payload->>'client_uuid', '')::uuid, v_event_id);
                        SELECT * INTO v_pay_plan
                        FROM public.subscription_plans
                        WHERE is_active = true
                          AND (
                              id::text = NULLIF(v_payload->>'plan_id', '')
                              OR code = NULLIF(v_payload->>'plan_code', '')
                              OR upper(billing_period) = upper(COALESCE(v_payload->>'billing_period', 'MONTHLY'))
                          )
                        ORDER BY (id::text = NULLIF(v_payload->>'plan_id', '')) DESC,
                                 (code = NULLIF(v_payload->>'plan_code', '')) DESC,
                                 sort_order ASC
                        LIMIT 1;
                        IF v_pay_plan.id IS NULL THEN
                            RAISE EXCEPTION 'Active subscription plan not found for payment request';
                        END IF;
                        v_pay_amount := ROUND(v_pay_plan.price * (1.0 - (v_pay_plan.discount_percent / 100.0)), 2);
                        INSERT INTO public.payments (
                            client_uuid, user_id, plan_id, plan_name, billing_period, amount, currency,
                            currency_name, currency_symbol, status, provider, provider_payment_id,
                            transfer_reference, user_note, created_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            v_pay_plan.id,
                            v_pay_plan.name,
                            v_pay_plan.billing_period,
                            v_pay_amount,
                            COALESCE(NULLIF(upper(trim(v_pay_plan.currency)), ''), 'YER'),
                            COALESCE(NULLIF(trim(v_pay_plan.currency_name), ''), (SELECT currency_name FROM public.resolve_currency_metadata(v_pay_plan.currency, NULL, NULL))),
                            COALESCE(NULLIF(trim(v_pay_plan.currency_symbol), ''), (SELECT currency_symbol FROM public.resolve_currency_metadata(v_pay_plan.currency, NULL, NULL))),
                            'PENDING_REVIEW',
                            'MANUAL_TRANSFER',
                            'manual_' || v_client_uuid::text,
                            COALESCE(v_payload->>'transfer_reference', ''),
                            COALESCE(v_payload->>'user_note', ''),
                            to_timestamp(v_client_created_ms / 1000.0)
                        )
                        ON CONFLICT (client_uuid) DO NOTHING;
                    ELSE
                        NULL;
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

CREATE OR REPLACE FUNCTION public.pull_user_cloud_data()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN
        RETURN jsonb_build_object('found', false);
    END IF;

    RETURN jsonb_build_object(
        'found', true,
        'workers', COALESCE((
            SELECT jsonb_agg(to_jsonb(w) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM w.updated_at) * 1000)::bigint) ORDER BY w.updated_at DESC)
            FROM public.worker_accounts w WHERE w.user_id = v_profile.id
        ), '[]'::jsonb),
        'transactions', COALESCE((
            SELECT jsonb_agg(to_jsonb(t) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM t.updated_at) * 1000)::bigint) ORDER BY t.updated_at DESC)
            FROM public.worker_transactions t WHERE t.user_id = v_profile.id
        ), '[]'::jsonb),
        'salary_histories', COALESCE((
            SELECT jsonb_agg(to_jsonb(h) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM h.updated_at) * 1000)::bigint) ORDER BY h.updated_at DESC)
            FROM public.worker_salary_histories h WHERE h.user_id = v_profile.id
        ), '[]'::jsonb),
        'leaves', COALESCE((
            SELECT jsonb_agg(to_jsonb(l) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM l.updated_at) * 1000)::bigint) ORDER BY l.updated_at DESC)
            FROM public.worker_leaves l WHERE l.user_id = v_profile.id
        ), '[]'::jsonb),
        'piece_types', COALESCE((
            SELECT jsonb_agg(to_jsonb(pt) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM pt.updated_at) * 1000)::bigint) ORDER BY pt.updated_at DESC)
            FROM public.worker_piece_types pt WHERE pt.user_id = v_profile.id
        ), '[]'::jsonb),
        'currencies', COALESCE((
            SELECT jsonb_agg(to_jsonb(wc) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM wc.updated_at) * 1000)::bigint) ORDER BY wc.updated_at DESC)
            FROM public.worker_currencies wc WHERE wc.user_id = v_profile.id
        ), '[]'::jsonb)
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.create_checkout_payment(
    p_plan_id uuid,
    p_provider text DEFAULT 'STRIPE'
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_plan public.subscription_plans%ROWTYPE;
    v_payment public.payments%ROWTYPE;
    v_final_amount numeric(12, 2);
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    SELECT * INTO v_plan FROM public.subscription_plans WHERE id = p_plan_id AND is_active = true;
    IF v_plan.id IS NULL THEN
        RAISE EXCEPTION 'Subscription plan not found or inactive';
    END IF;

    v_final_amount := ROUND(v_plan.price * (1.0 - (v_plan.discount_percent / 100.0)), 2);

    INSERT INTO public.payments (
        user_id, plan_id, plan_name, billing_period, amount, currency, currency_name, currency_symbol,
        status, provider, provider_payment_id
    )
    VALUES (
        v_profile.id, v_plan.id, v_plan.name, v_plan.billing_period, v_final_amount,
        v_plan.currency,
        COALESCE(NULLIF(trim(v_plan.currency_name), ''), (SELECT currency_name FROM public.resolve_currency_metadata(v_plan.currency, NULL, NULL))),
        COALESCE(NULLIF(trim(v_plan.currency_symbol), ''), (SELECT currency_symbol FROM public.resolve_currency_metadata(v_plan.currency, NULL, NULL))),
        'PENDING', p_provider,
        'pending_' || gen_random_uuid()::text
    )
    RETURNING * INTO v_payment;

    RETURN jsonb_build_object(
        'payment_id', v_payment.id,
        'plan_id', v_plan.id,
        'plan_name', v_plan.name,
        'amount', v_payment.amount,
        'currency', v_payment.currency,
        'currency_name', v_payment.currency_name,
        'currency_symbol', v_payment.currency_symbol,
        'status', v_payment.status,
        'provider', v_payment.provider
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.submit_manual_payment_request(
    p_client_uuid uuid,
    p_plan_id uuid,
    p_plan_code text,
    p_billing_period text,
    p_transfer_reference text DEFAULT '',
    p_user_note text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_plan public.subscription_plans%ROWTYPE;
    v_payment public.payments%ROWTYPE;
    v_final_amount numeric(12, 2);
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    SELECT * INTO v_plan FROM public.subscription_plans
    WHERE is_active = true
      AND (
          (p_plan_id IS NOT NULL AND id = p_plan_id)
          OR (NULLIF(trim(COALESCE(p_plan_code, '')), '') IS NOT NULL AND code = trim(p_plan_code))
          OR upper(billing_period) = upper(COALESCE(p_billing_period, 'MONTHLY'))
      )
    ORDER BY (p_plan_id IS NOT NULL AND id = p_plan_id) DESC,
             (NULLIF(trim(COALESCE(p_plan_code, '')), '') IS NOT NULL AND code = trim(p_plan_code)) DESC,
             sort_order ASC
    LIMIT 1;

    IF v_plan.id IS NULL THEN
        RAISE EXCEPTION 'Active subscription plan not found';
    END IF;

    v_final_amount := ROUND(v_plan.price * (1.0 - (v_plan.discount_percent / 100.0)), 2);

    INSERT INTO public.payments (
        client_uuid, user_id, plan_id, plan_name, billing_period, amount, currency,
        currency_name, currency_symbol, status, provider, provider_payment_id, transfer_reference, user_note
    )
    VALUES (
        p_client_uuid,
        v_profile.id,
        v_plan.id,
        v_plan.name,
        v_plan.billing_period,
        v_final_amount,
        COALESCE(NULLIF(upper(trim(v_plan.currency)), ''), 'YER'),
        COALESCE(NULLIF(trim(v_plan.currency_name), ''), (SELECT currency_name FROM public.resolve_currency_metadata(v_plan.currency, NULL, NULL))),
        COALESCE(NULLIF(trim(v_plan.currency_symbol), ''), (SELECT currency_symbol FROM public.resolve_currency_metadata(v_plan.currency, NULL, NULL))),
        'PENDING_REVIEW',
        'MANUAL_TRANSFER',
        'manual_' || p_client_uuid::text,
        COALESCE(trim(p_transfer_reference), ''),
        COALESCE(trim(p_user_note), '')
    )
    ON CONFLICT (client_uuid) DO UPDATE
    SET transfer_reference = CASE WHEN length(trim(EXCLUDED.transfer_reference)) > 0 THEN EXCLUDED.transfer_reference ELSE public.payments.transfer_reference END,
        user_note = CASE WHEN length(trim(EXCLUDED.user_note)) > 0 THEN EXCLUDED.user_note ELSE public.payments.user_note END
    RETURNING * INTO v_payment;

    RETURN jsonb_build_object(
        'payment_id', v_payment.id,
        'client_uuid', v_payment.client_uuid,
        'status', v_payment.status,
        'amount', v_payment.amount,
        'currency', v_payment.currency,
        'currency_name', v_payment.currency_name,
        'currency_symbol', v_payment.currency_symbol
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.record_cloud_backup_metadata(
    p_object_path text,
    p_status text,
    p_error text DEFAULT '',
    p_size_bytes bigint DEFAULT 0,
    p_backup_at timestamptz DEFAULT now()
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_clean_path text := COALESCE(trim(p_object_path), '');
    v_folder text := split_part(COALESCE(trim(p_object_path), ''), '/', 1);
    v_clean_status text := upper(COALESCE(NULLIF(trim(p_status), ''), 'SUCCESS'));
    v_folder_allowed boolean := false;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    IF length(v_clean_path) > 0 THEN
        v_folder_allowed := (
            v_folder = v_auth_uid::text
            OR v_folder = COALESCE(v_profile.auth_user_id::text, '')
            OR v_folder = v_profile.id::text
            OR EXISTS (
                SELECT 1
                FROM public.profile_auth_identities pai
                WHERE pai.profile_id = v_profile.id
                  AND pai.auth_user_id::text = v_folder
            )
        );
        IF NOT v_folder_allowed THEN
            RAISE EXCEPTION 'Forbidden: cloud backup path does not belong to authenticated user';
        END IF;
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    UPDATE public.profiles
    SET last_backup_at = CASE WHEN v_clean_status = 'SUCCESS' THEN COALESCE(p_backup_at, now()) ELSE last_backup_at END,
        last_backup_status = v_clean_status,
        last_backup_error = left(COALESCE(p_error, ''), 300),
        last_backup_object_path = CASE WHEN length(v_clean_path) > 0 THEN v_clean_path ELSE last_backup_object_path END,
        last_backup_size_bytes = CASE WHEN COALESCE(p_size_bytes, 0) > 0 THEN p_size_bytes ELSE last_backup_size_bytes END,
        updated_at = now()
    WHERE id = v_profile.id;

    RETURN jsonb_build_object('success', true);
END;
$$;

-- ----------------------------------------------------------------------------
-- 5. دوال ربط رقم الهاتف الموثق داخل التطبيق للحساب المسجّل بالبريد/Google
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.link_current_auth_phone_identity()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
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
    v_formatted_phone := '+' || v_phone_digits;

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found for current authenticated user';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    UPDATE public.profiles
    SET phone = v_formatted_phone,
        updated_at = now()
    WHERE id = v_profile.id
    RETURNING * INTO v_profile;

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
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_digits text := public.normalize_phone_digits(p_phone);
    v_secret uuid := gen_random_uuid();
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;
    IF length(v_digits) < 9 THEN
        RAISE EXCEPTION 'Invalid phone number';
    END IF;

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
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
SET search_path = public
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
    v_dup_profile public.profiles%ROWTYPE;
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

    IF length(v_verified_digits) = 0 OR v_verified_digits <> v_challenge.target_phone_digits THEN
        RAISE EXCEPTION 'Confirmed phone does not match challenge phone';
    END IF;

    SELECT * INTO v_target_profile
    FROM public.profiles
    WHERE id = v_challenge.target_profile_id
    FOR UPDATE;

    IF v_target_profile.id IS NULL THEN
        RAISE EXCEPTION 'Target profile not found';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    -- إن كان لهذا الهاتف ملف ثانوي مختلف عن الملف الأساسي ندمج السجلات الآمنة ونزيل الملف المكرر الفارغ
    SELECT * INTO v_dup_profile
    FROM public.profiles
    WHERE auth_user_id = v_auth_uid
      AND id <> v_target_profile.id
    LIMIT 1;

    IF v_dup_profile.id IS NOT NULL THEN
        UPDATE public.profiles SET auth_user_id = NULL WHERE id = v_dup_profile.id;
        UPDATE public.devices SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.install_events SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.sync_events SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.access_grants SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.payments SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.subscriptions SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.admin_actions SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;

        INSERT INTO public.worker_accounts (
            user_id, local_worker_key, employee_name, work_mode, monthly_salary, currency,
            standard_spending_amount, opening_balance, start_work_date, stop_work_date,
            is_work_paused, is_spending_deducted_from_salary, is_suspended, is_archived, is_deleted, updated_at
        )
        SELECT
            v_target_profile.id, w.local_worker_key, w.employee_name, w.work_mode, w.monthly_salary, w.currency,
            w.standard_spending_amount, w.opening_balance, w.start_work_date, w.stop_work_date,
            w.is_work_paused, w.is_spending_deducted_from_salary, COALESCE(w.is_suspended, false), COALESCE(w.is_archived, false), w.is_deleted, w.updated_at
        FROM public.worker_accounts w
        WHERE w.user_id = v_dup_profile.id
        ON CONFLICT (user_id, local_worker_key) DO NOTHING;

        UPDATE public.worker_transactions SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.worker_salary_histories SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.worker_leaves SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.worker_piece_types SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        INSERT INTO public.worker_currencies (
            client_uuid, user_id, local_worker_key, local_currency_id, name, symbol, flag, is_custom, is_deleted, updated_at
        )
        SELECT
            wc.client_uuid, v_target_profile.id, wc.local_worker_key, wc.local_currency_id, wc.name, wc.symbol, wc.flag, wc.is_custom, wc.is_deleted, wc.updated_at
        FROM public.worker_currencies wc
        WHERE wc.user_id = v_dup_profile.id
        ON CONFLICT (user_id, local_currency_id) DO NOTHING;

        UPDATE public.profile_auth_identities SET profile_id = v_target_profile.id WHERE profile_id = v_dup_profile.id;
        DELETE FROM public.profiles WHERE id = v_dup_profile.id;
    END IF;

    INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
    VALUES (v_auth_uid, v_target_profile.id, 'PHONE', '+' || v_verified_digits)
    ON CONFLICT (auth_user_id) DO UPDATE
    SET profile_id = EXCLUDED.profile_id,
        identity_type = EXCLUDED.identity_type,
        verified_contact = EXCLUDED.verified_contact;

    UPDATE public.profiles
    SET phone = '+' || v_verified_digits,
        updated_at = now()
    WHERE id = v_target_profile.id
    RETURNING * INTO v_target_profile;

    UPDATE public.profile_link_challenges
    SET consumed_at = now()
    WHERE id = v_challenge.id;

    RETURN public.build_account_status_payload(v_target_profile);
END;
$$;

-- دالة إدارية/خدمية لربط بريد إلكتروني ورقم هاتف موجودين في قاعدة البيانات بنفس الملف يدوياً إن لزم
CREATE OR REPLACE FUNCTION public.link_auth_identities_by_contact(
    p_email text,
    p_phone text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_jwt_role text := COALESCE(current_setting('request.jwt.claim.role', true), '');
    v_clean_email text := lower(trim(COALESCE(p_email, '')));
    v_phone_digits text := public.normalize_phone_digits(p_phone);
    v_target_profile public.profiles%ROWTYPE;
    v_u record;
    v_dup public.profiles%ROWTYPE;
    v_linked_count integer := 0;
BEGIN
    IF NOT (
        current_user IN ('postgres', 'supabase_admin', 'service_role')
        OR v_jwt_role = 'service_role'
        OR public.is_current_admin()
    ) THEN
        RAISE EXCEPTION 'Forbidden: requires SQL Editor, service_role, or admin';
    END IF;

    IF length(v_clean_email) = 0 OR length(v_phone_digits) < 9 THEN
        RAISE EXCEPTION 'Both valid email and phone are required';
    END IF;

    SELECT * INTO v_target_profile
    FROM public.profiles
    WHERE lower(trim(email)) = v_clean_email
    ORDER BY is_admin DESC, (account_status = 'ACTIVE') DESC, created_at ASC
    LIMIT 1;

    IF v_target_profile.id IS NULL THEN
        RAISE EXCEPTION 'Target profile not found for email: %', v_clean_email;
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF v_target_profile.auth_user_id IS NOT NULL THEN
        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (v_target_profile.auth_user_id, v_target_profile.id, 'PRIMARY', v_clean_email)
        ON CONFLICT (auth_user_id) DO NOTHING;
    END IF;

    FOR v_u IN
        SELECT u.id, u.email, u.phone
        FROM auth.users u
        WHERE lower(trim(COALESCE(u.email, ''))) = v_clean_email
           OR public.normalize_phone_digits(u.phone) = v_phone_digits
           OR lower(trim(COALESCE(u.email, ''))) = ('user_' || v_phone_digits || '@phone.smartworker.app')
           OR lower(trim(COALESCE(u.email, ''))) = (v_phone_digits || '@phone.smartworker.app')
           OR lower(trim(COALESCE(u.email, ''))) = ('user_' || v_phone_digits || '@smartworker.local')
           OR lower(trim(COALESCE(u.email, ''))) = ('user_plus' || v_phone_digits || '@smartworker.local')
    LOOP
        FOR v_dup IN
            SELECT * FROM public.profiles WHERE auth_user_id = v_u.id AND id <> v_target_profile.id
        LOOP
            UPDATE public.profiles SET auth_user_id = NULL WHERE id = v_dup.id;
            UPDATE public.devices SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.install_events SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.sync_events SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.access_grants SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.payments SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.subscriptions SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.admin_actions SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            INSERT INTO public.worker_accounts (
                user_id, local_worker_key, employee_name, work_mode, monthly_salary, currency,
                standard_spending_amount, opening_balance, start_work_date, stop_work_date,
                is_work_paused, is_spending_deducted_from_salary, is_suspended, is_archived, is_deleted, updated_at
            )
            SELECT
                v_target_profile.id, w.local_worker_key, w.employee_name, w.work_mode, w.monthly_salary, w.currency,
                w.standard_spending_amount, w.opening_balance, w.start_work_date, w.stop_work_date,
                w.is_work_paused, w.is_spending_deducted_from_salary, COALESCE(w.is_suspended, false), COALESCE(w.is_archived, false), w.is_deleted, w.updated_at
            FROM public.worker_accounts w
            WHERE w.user_id = v_dup.id
            ON CONFLICT (user_id, local_worker_key) DO NOTHING;
            UPDATE public.worker_transactions SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.worker_salary_histories SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.worker_leaves SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.worker_piece_types SET user_id = v_target_profile.id WHERE user_id = v_dup.id;
            UPDATE public.profile_auth_identities SET profile_id = v_target_profile.id WHERE profile_id = v_dup.id;
            DELETE FROM public.profiles WHERE id = v_dup.id;
        END LOOP;

        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (
            v_u.id,
            v_target_profile.id,
            CASE WHEN length(trim(COALESCE(v_u.phone, ''))) > 0 OR lower(COALESCE(v_u.email, '')) LIKE '%@phone.smartworker.app' THEN 'PHONE' ELSE 'EMAIL' END,
            COALESCE(NULLIF(trim(v_u.phone), ''), COALESCE(trim(v_u.email), ''))
        )
        ON CONFLICT (auth_user_id) DO UPDATE
        SET profile_id = EXCLUDED.profile_id,
            identity_type = EXCLUDED.identity_type,
            verified_contact = EXCLUDED.verified_contact;

        v_linked_count := v_linked_count + 1;
    END LOOP;

    UPDATE public.profiles
    SET phone = '+' || v_phone_digits,
        updated_at = now()
    WHERE id = v_target_profile.id;

    RETURN jsonb_build_object(
        'success', true,
        'profile_id', v_target_profile.id,
        'linked_auth_users', v_linked_count,
        'phone', '+' || v_phone_digits
    );
END;
$$;

GRANT EXECUTE ON FUNCTION public.link_current_auth_phone_identity() TO authenticated;
GRANT EXECUTE ON FUNCTION public.create_phone_link_challenge(text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.complete_phone_link_challenge(uuid) TO authenticated;
GRANT EXECUTE ON FUNCTION public.link_auth_identities_by_contact(text, text) TO authenticated, service_role;

-- ----------------------------------------------------------------------------
-- 5.1 دالة آمنة لضمان وجود ملف حساب مرتبط للمستخدم المصادق حالياً
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.ensure_current_profile(
    p_display_name text DEFAULT '',
    p_phone text DEFAULT '',
    p_email text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_cfg public.trial_config%ROWTYPE;
    v_auth_email text := '';
    v_auth_phone text := '';
    v_email_confirmed timestamptz;
    v_phone_confirmed timestamptz;
    v_is_anon boolean := true;
    v_meta_name text := '';
    v_clean_email text := '';
    v_clean_phone text := '';
    v_phone_digits text := '';
    v_trial_start timestamptz := now();
    v_access_until timestamptz;
    v_grace_until timestamptz;
    v_eval record;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);

    IF v_profile.id IS NULL THEN
        SELECT
            u.email,
            u.phone,
            u.email_confirmed_at,
            u.phone_confirmed_at,
            COALESCE(u.is_anonymous, false),
            COALESCE(NULLIF(trim(u.raw_user_meta_data->>'display_name'), ''), NULLIF(trim(u.raw_user_meta_data->>'full_name'), ''), '')
        INTO
            v_auth_email,
            v_auth_phone,
            v_email_confirmed,
            v_phone_confirmed,
            v_is_anon,
            v_meta_name
        FROM auth.users u
        WHERE u.id = v_auth_uid
        LIMIT 1;

        IF length(trim(COALESCE(v_auth_email, ''))) > 0
           AND lower(trim(v_auth_email)) NOT LIKE '%@phone.smartworker.app'
           AND lower(trim(v_auth_email)) NOT LIKE '%@smartworker.local' THEN
            v_clean_email := lower(trim(v_auth_email));
        ELSE
            v_clean_email := lower(trim(COALESCE(p_email, '')));
        END IF;

        IF length(trim(COALESCE(v_auth_phone, ''))) > 0 THEN
            v_phone_digits := public.normalize_phone_digits(v_auth_phone);
        ELSIF lower(trim(COALESCE(v_auth_email, ''))) LIKE '%@phone.smartworker.app'
           OR lower(trim(COALESCE(v_auth_email, ''))) LIKE '%@smartworker.local' THEN
            v_phone_digits := public.normalize_phone_digits(split_part(lower(trim(v_auth_email)), '@', 1));
        ELSE
            v_phone_digits := public.normalize_phone_digits(p_phone);
        END IF;
        v_clean_phone := CASE WHEN length(v_phone_digits) >= 7 THEN ('+' || v_phone_digits) ELSE COALESCE(trim(p_phone), '') END;

        SELECT * INTO v_cfg FROM public.trial_config WHERE id = 1;
        v_access_until := v_trial_start + (COALESCE(v_cfg.default_trial_days, 15) || ' days')::interval;
        v_grace_until := CASE
            WHEN COALESCE(v_cfg.default_grace_days, 3) > 0 THEN v_access_until + (v_cfg.default_grace_days || ' days')::interval
            ELSE NULL
        END;

        BEGIN
            INSERT INTO public.profiles (
                auth_user_id, local_user_id, display_name, phone, email,
                account_status, trial_started_at, trial_ends_at, access_until,
                trial_operations_limit, trial_operations_used, grace_days, grace_until,
                first_active_at, app_version, first_sync_at, last_sync_at, last_login_at, created_at, updated_at
            )
            VALUES (
                v_auth_uid, gen_random_uuid(),
                COALESCE(NULLIF(trim(p_display_name), ''), v_meta_name, ''),
                v_clean_phone,
                v_clean_email,
                'TRIAL', v_trial_start, v_access_until, v_access_until,
                CASE WHEN v_cfg.trial_mode IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN v_cfg.default_operations_limit ELSE NULL END,
                0, COALESCE(v_cfg.default_grace_days, 3), v_grace_until,
                v_trial_start, '1.3.3', now(), now(), now(), v_trial_start, now()
            )
            ON CONFLICT (auth_user_id) DO NOTHING
            RETURNING * INTO v_profile;
        EXCEPTION WHEN unique_violation THEN
            NULL;
        END;

        IF v_profile.id IS NULL THEN
            SELECT * INTO v_profile FROM public.resolve_current_profile(true);
        END IF;

        IF v_profile.id IS NOT NULL THEN
            INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
            VALUES (
                v_auth_uid,
                v_profile.id,
                CASE WHEN length(v_clean_phone) > 0 THEN 'PHONE' WHEN length(v_clean_email) > 0 THEN 'EMAIL' ELSE 'PRIMARY' END,
                COALESCE(NULLIF(v_clean_email, ''), v_clean_phone)
            )
            ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id;

            IF NOT EXISTS (
                SELECT 1 FROM public.access_grants ag
                WHERE ag.user_id = v_profile.id AND ag.grant_type = 'INITIAL_TRIAL'
            ) THEN
                INSERT INTO public.access_grants (user_id, grant_type, status, starts_at, expires_at, reason)
                VALUES (
                    v_profile.id, 'INITIAL_TRIAL', 'TRIAL', v_trial_start, v_access_until,
                    'فترة تجريبية مجانية (' || COALESCE(v_cfg.default_trial_days, 15) || ' يوماً)'
                );
            END IF;
        END IF;
    END IF;

    IF v_profile.id IS NULL THEN
        RETURN jsonb_build_object('found', false, 'server_now', (EXTRACT(EPOCH FROM now()) * 1000)::bigint);
    END IF;

    SELECT * INTO v_eval FROM public.compute_effective_profile_access(v_profile);
    IF v_eval.effective_status IS DISTINCT FROM v_profile.account_status THEN
        UPDATE public.profiles
        SET account_status = v_eval.effective_status, updated_at = now()
        WHERE id = v_profile.id
        RETURNING * INTO v_profile;
    END IF;

    RETURN public.build_account_status_payload(v_profile);
END;
$$;

REVOKE ALL ON FUNCTION public.ensure_current_profile(text, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.ensure_current_profile(text, text, text) TO authenticated;

-- ----------------------------------------------------------------------------
-- 5.2 Trigger تلقائي لإنشاء ملف profiles وربط الهوية فور تسجيل أي مستخدم جديد في auth.users
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.handle_new_auth_user()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_profile public.profiles%ROWTYPE;
    v_cfg public.trial_config%ROWTYPE;
    v_verified_email text := '';
    v_verified_phone_digits text := '';
    v_clean_email text := '';
    v_clean_phone text := '';
    v_display_name text := '';
    v_trial_start timestamptz := now();
    v_access_until timestamptz;
    v_grace_until timestamptz;
    v_identity_type text := 'PRIMARY';
    v_contact text := '';
BEGIN
    IF COALESCE(NEW.is_anonymous, false) THEN
        RETURN NEW;
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF NEW.email_confirmed_at IS NOT NULL
       AND length(trim(COALESCE(NEW.email, ''))) > 0
       AND lower(trim(NEW.email)) NOT LIKE '%@phone.smartworker.app'
       AND lower(trim(NEW.email)) NOT LIKE '%@smartworker.local' THEN
        v_verified_email := lower(trim(NEW.email));
    END IF;

    v_verified_phone_digits := public.extract_verified_auth_phone_digits(
        NEW.phone, NEW.email, NEW.phone_confirmed_at, NEW.email_confirmed_at, COALESCE(NEW.is_anonymous, false)
    );

    -- البحث عن ملف قائم مؤكد أولاً لمنع إنشاء ملفات مكررة
    IF length(v_verified_email) > 0 THEN
        SELECT p.* INTO v_profile
        FROM public.profiles p
        WHERE lower(trim(p.email)) = v_verified_email
        ORDER BY p.is_admin DESC, (p.account_status = 'ACTIVE') DESC, p.created_at ASC
        LIMIT 1;
        IF v_profile.id IS NOT NULL THEN
            v_identity_type := 'EMAIL';
            v_contact := v_verified_email;
        END IF;
    END IF;

    IF v_profile.id IS NULL AND length(v_verified_phone_digits) >= 9 THEN
        SELECT p.* INTO v_profile
        FROM public.profiles p
        WHERE public.normalize_phone_digits(p.phone) = v_verified_phone_digits
        ORDER BY p.is_admin DESC, (p.account_status = 'ACTIVE') DESC, p.created_at ASC
        LIMIT 1;
        IF v_profile.id IS NOT NULL THEN
            v_identity_type := 'PHONE';
            v_contact := '+' || v_verified_phone_digits;
        END IF;
    END IF;

    IF v_profile.id IS NOT NULL THEN
        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (NEW.id, v_profile.id, v_identity_type, v_contact)
        ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id;
        RETURN NEW;
    END IF;

    -- لم يُعثر على ملف مؤكد مطابق: إنشاء ملف حساب جديد مرتبط بـ NEW.id فقط
    IF length(trim(COALESCE(NEW.email, ''))) > 0
       AND lower(trim(NEW.email)) NOT LIKE '%@phone.smartworker.app'
       AND lower(trim(NEW.email)) NOT LIKE '%@smartworker.local' THEN
        v_clean_email := lower(trim(NEW.email));
    END IF;

    IF length(trim(COALESCE(NEW.phone, ''))) > 0 THEN
        v_clean_phone := '+' || public.normalize_phone_digits(NEW.phone);
    ELSIF lower(trim(COALESCE(NEW.email, ''))) LIKE '%@phone.smartworker.app'
       OR lower(trim(COALESCE(NEW.email, ''))) LIKE '%@smartworker.local' THEN
        v_clean_phone := '+' || public.normalize_phone_digits(split_part(lower(trim(NEW.email)), '@', 1));
    END IF;

    v_display_name := COALESCE(
        NULLIF(trim(NEW.raw_user_meta_data->>'display_name'), ''),
        NULLIF(trim(NEW.raw_user_meta_data->>'full_name'), ''),
        ''
    );

    SELECT * INTO v_cfg FROM public.trial_config WHERE id = 1;
    v_access_until := v_trial_start + (COALESCE(v_cfg.default_trial_days, 15) || ' days')::interval;
    v_grace_until := CASE
        WHEN COALESCE(v_cfg.default_grace_days, 3) > 0 THEN v_access_until + (v_cfg.default_grace_days || ' days')::interval
        ELSE NULL
    END;

    INSERT INTO public.profiles (
        auth_user_id, local_user_id, display_name, phone, email,
        account_status, trial_started_at, trial_ends_at, access_until,
        trial_operations_limit, trial_operations_used, grace_days, grace_until,
        first_active_at, app_version, first_sync_at, last_sync_at, last_login_at, created_at, updated_at
    )
    VALUES (
        NEW.id, gen_random_uuid(), v_display_name, v_clean_phone, v_clean_email,
        'TRIAL', v_trial_start, v_access_until, v_access_until,
        CASE WHEN v_cfg.trial_mode IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN v_cfg.default_operations_limit ELSE NULL END,
        0, COALESCE(v_cfg.default_grace_days, 3), v_grace_until,
        v_trial_start, '1.3.3', now(), now(), now(), v_trial_start, now()
    )
    ON CONFLICT (auth_user_id) DO NOTHING
    RETURNING * INTO v_profile;

    IF v_profile.id IS NOT NULL THEN
        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (
            NEW.id,
            v_profile.id,
            CASE WHEN length(v_clean_phone) > 0 THEN 'PHONE' WHEN length(v_clean_email) > 0 THEN 'EMAIL' ELSE 'PRIMARY' END,
            COALESCE(NULLIF(v_clean_email, ''), v_clean_phone)
        )
        ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id;
    END IF;

    RETURN NEW;
EXCEPTION WHEN OTHERS THEN
    RAISE WARNING 'handle_new_auth_user failed for %: %', NEW.id, SQLERRM;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_on_auth_user_created ON auth.users;
CREATE TRIGGER trg_on_auth_user_created
AFTER INSERT ON auth.users
FOR EACH ROW
EXECUTE FUNCTION public.handle_new_auth_user();

-- ----------------------------------------------------------------------------
-- 6. تعبئة ودمج البيانات الحالية تلقائياً لجميع الحسابات المتطابقة
-- ----------------------------------------------------------------------------

DO $$
DECLARE
    v_row record;
    v_canonical public.profiles%ROWTYPE;
    v_dup public.profiles%ROWTYPE;
    v_phone_digits text;
BEGIN
    PERFORM set_config('app.trusted_rpc', 'on', true);

    -- أ) تسجيل جميع الهويات المرتبطة حالياً في profile_auth_identities
    INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
    SELECT
        p.auth_user_id,
        p.id,
        CASE
            WHEN length(trim(COALESCE(p.email, ''))) > 0 THEN 'EMAIL'
            WHEN length(trim(COALESCE(p.phone, ''))) > 0 THEN 'PHONE'
            ELSE 'PRIMARY'
        END,
        COALESCE(NULLIF(trim(p.email), ''), COALESCE(trim(p.phone), ''))
    FROM public.profiles p
    WHERE p.auth_user_id IS NOT NULL
    ON CONFLICT (auth_user_id) DO NOTHING;

    -- ب) ربط مستخدمي auth.users الذين يتطابق بريدهم المؤكد مع ملف حساب قائم
    FOR v_row IN
        SELECT u.id AS auth_uid, lower(trim(u.email)) AS clean_email
        FROM auth.users u
        WHERE COALESCE(u.is_anonymous, false) = false
          AND u.email_confirmed_at IS NOT NULL
          AND length(trim(COALESCE(u.email, ''))) > 0
          AND lower(trim(u.email)) NOT LIKE '%@phone.smartworker.app'
          AND lower(trim(u.email)) NOT LIKE '%@smartworker.local'
    LOOP
        SELECT * INTO v_canonical
        FROM public.profiles p
        WHERE lower(trim(p.email)) = v_row.clean_email
        ORDER BY p.is_admin DESC, (p.account_status = 'ACTIVE') DESC, p.created_at ASC
        LIMIT 1;

        IF v_canonical.id IS NOT NULL THEN
            FOR v_dup IN
                SELECT * FROM public.profiles WHERE auth_user_id = v_row.auth_uid AND id <> v_canonical.id
            LOOP
                UPDATE public.profiles SET auth_user_id = NULL WHERE id = v_dup.id;
                UPDATE public.devices SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                UPDATE public.install_events SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                UPDATE public.sync_events SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                UPDATE public.access_grants SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                UPDATE public.payments SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                UPDATE public.subscriptions SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                UPDATE public.admin_actions SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                UPDATE public.profile_auth_identities SET profile_id = v_canonical.id WHERE profile_id = v_dup.id;
                DELETE FROM public.profiles WHERE id = v_dup.id;
            END LOOP;

            INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
            VALUES (v_row.auth_uid, v_canonical.id, 'EMAIL', v_row.clean_email)
            ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id;
        END IF;
    END LOOP;

    -- ج) ربط مستخدمي auth.users الذين يتطابق رقم هاتفهم المؤكد مع ملف حساب قائم
    FOR v_row IN
        SELECT
            u.id AS auth_uid,
            public.extract_verified_auth_phone_digits(u.phone, u.email, u.phone_confirmed_at, u.email_confirmed_at, COALESCE(u.is_anonymous, false)) AS phone_digits
        FROM auth.users u
        WHERE COALESCE(u.is_anonymous, false) = false
    LOOP
        v_phone_digits := v_row.phone_digits;
        IF length(v_phone_digits) >= 9 THEN
            SELECT * INTO v_canonical
            FROM public.profiles p
            WHERE public.normalize_phone_digits(p.phone) = v_phone_digits
            ORDER BY p.is_admin DESC, (p.account_status = 'ACTIVE') DESC, p.created_at ASC
            LIMIT 1;

            IF v_canonical.id IS NOT NULL THEN
                FOR v_dup IN
                    SELECT * FROM public.profiles WHERE auth_user_id = v_row.auth_uid AND id <> v_canonical.id
                LOOP
                    UPDATE public.profiles SET auth_user_id = NULL WHERE id = v_dup.id;
                    UPDATE public.devices SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                    UPDATE public.install_events SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                    UPDATE public.sync_events SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                    UPDATE public.access_grants SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                    UPDATE public.payments SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                    UPDATE public.subscriptions SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                    UPDATE public.admin_actions SET user_id = v_canonical.id WHERE user_id = v_dup.id;
                    UPDATE public.profile_auth_identities SET profile_id = v_canonical.id WHERE profile_id = v_dup.id;
                    DELETE FROM public.profiles WHERE id = v_dup.id;
                END LOOP;

                INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
                VALUES (v_row.auth_uid, v_canonical.id, 'PHONE', '+' || v_phone_digits)
                ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id;
            END IF;
        END IF;
    END LOOP;

    -- د) إنشاء ملفات حسابات ناقصة لأي مستخدم auth.users غير مجهول لم يُربط بعد (مع الحفاظ على جميع البيانات القائمة)
    FOR v_row IN
        SELECT
            u.id AS auth_uid,
            u.email,
            u.phone,
            COALESCE(NULLIF(trim(u.raw_user_meta_data->>'display_name'), ''), NULLIF(trim(u.raw_user_meta_data->>'full_name'), ''), '') AS display_name,
            COALESCE(u.created_at, now()) AS created_at
        FROM auth.users u
        WHERE COALESCE(u.is_anonymous, false) = false
          AND NOT EXISTS (SELECT 1 FROM public.profiles p WHERE p.auth_user_id = u.id)
          AND NOT EXISTS (SELECT 1 FROM public.profile_auth_identities pai WHERE pai.auth_user_id = u.id)
    LOOP
        DECLARE
            v_cfg public.trial_config%ROWTYPE;
            v_new_profile public.profiles%ROWTYPE;
            v_backfill_email text := '';
            v_backfill_phone text := '';
            v_access_until timestamptz;
            v_grace_until timestamptz;
        BEGIN
            SELECT * INTO v_cfg FROM public.trial_config WHERE id = 1;
            v_access_until := v_row.created_at + (COALESCE(v_cfg.default_trial_days, 15) || ' days')::interval;
            v_grace_until := CASE
                WHEN COALESCE(v_cfg.default_grace_days, 3) > 0 THEN v_access_until + (v_cfg.default_grace_days || ' days')::interval
                ELSE NULL
            END;

            IF length(trim(COALESCE(v_row.email, ''))) > 0
               AND lower(trim(v_row.email)) NOT LIKE '%@phone.smartworker.app'
               AND lower(trim(v_row.email)) NOT LIKE '%@smartworker.local' THEN
                v_backfill_email := lower(trim(v_row.email));
            END IF;

            IF length(trim(COALESCE(v_row.phone, ''))) > 0 THEN
                v_backfill_phone := '+' || public.normalize_phone_digits(v_row.phone);
            ELSIF lower(trim(COALESCE(v_row.email, ''))) LIKE '%@phone.smartworker.app'
               OR lower(trim(COALESCE(v_row.email, ''))) LIKE '%@smartworker.local' THEN
                v_backfill_phone := '+' || public.normalize_phone_digits(split_part(lower(trim(v_row.email)), '@', 1));
            END IF;

            INSERT INTO public.profiles (
                auth_user_id, local_user_id, display_name, phone, email,
                account_status, trial_started_at, trial_ends_at, access_until,
                trial_operations_limit, trial_operations_used, grace_days, grace_until,
                first_active_at, app_version, first_sync_at, last_sync_at, last_login_at, created_at, updated_at
            )
            VALUES (
                v_row.auth_uid, gen_random_uuid(), v_row.display_name, v_backfill_phone, v_backfill_email,
                'TRIAL', v_row.created_at, v_access_until, v_access_until,
                CASE WHEN v_cfg.trial_mode IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN v_cfg.default_operations_limit ELSE NULL END,
                0, COALESCE(v_cfg.default_grace_days, 3), v_grace_until,
                v_row.created_at, '1.3.3', now(), now(), now(), v_row.created_at, now()
            )
            ON CONFLICT (auth_user_id) DO NOTHING
            RETURNING * INTO v_new_profile;

            IF v_new_profile.id IS NOT NULL THEN
                INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
                VALUES (
                    v_row.auth_uid,
                    v_new_profile.id,
                    CASE WHEN length(v_backfill_phone) > 0 THEN 'PHONE' WHEN length(v_backfill_email) > 0 THEN 'EMAIL' ELSE 'PRIMARY' END,
                    COALESCE(NULLIF(v_backfill_email, ''), v_backfill_phone)
                )
                ON CONFLICT (auth_user_id) DO NOTHING;
            END IF;
        END;
    END LOOP;
END;
$$;

-- ملاحظة اختيارية: إذا كان ملف الحساب القديم لا يحتوي على رقم الهاتف مطلقاً (حقل phone فارغ)
-- وتم إنشاء مستخدم Auth برقم الهاتف مسبقاً قبل التحديث، يمكنك ربطهما فوراً بتنفيذ السطر التالي مع تعديل رقم الهاتف:
-- SELECT public.link_auth_identities_by_contact('husam770315173@gmail.com', '+967770000000');
