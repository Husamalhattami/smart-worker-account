-- ============================================================================
-- استعادة آمنة ومتكاملة لمخطط ربط الهويات وملفات الحسابات في Supabase
-- المشروع: حساب العامل الذكي (Smart Worker Account)
-- المسار: supabase/migrations/20261221_restore_profile_linking_schema.sql
--
-- سبب هذه الترقية:
--   فشل إنشاء/جلب ملف الحساب بعد نجاح تسجيل Google بالخطأ:
--   HTTP 404 / PGRST202: Could not find the function
--   public.ensure_current_profile(p_display_name, p_email, p_phone)
--   مع غياب العناصر المعتمدة عليها في قاعدة البيانات الحية:
--     - public.resolve_current_profile(boolean)
--     - public.normalize_phone_digits(text)
--     - public.build_account_status_payload(public.profiles)
--     - public.profile_auth_identities
--   إضافةً إلى التبعيات اللازمة لتشغيلها دون أخطاء (مثل extract_verified_auth_phone_digits
--   و is_profile_owned_by_auth_uid و compute_effective_profile_access
--   و resolve_currency_metadata و is_current_admin و require_admin_uid
--   وجداول trial_config / subscription_plans / subscriptions / payments / access_grants).
--
-- مبادئ الأمان والتوافق:
--   1. Idempotent بالكامل: آمن لإعادة التشغيل دون تكرار أو أخطاء.
--   2. Non-destructive بالكامل: لا يحتوي على DROP TABLE أو DELETE أو TRUNCATE
--      ويحافظ على كافة بيانات المستخدمين والهويات والاشتراكات والصلاحيات الحالية.
--   3. يعتمد التعريفات الأصلية من fix_phone_profile_linking.sql و schema_phase1.sql
--      و schema_phase2_subscriptions.sql دون تصميم بديل.
--   4. يحكم صلاحيات SECURITY DEFINER بـ SET search_path = public, pg_temp
--      و REVOKE/GRANT صريحة، ويمنع أي مستخدم من ربط أو قراءة حساب لا يملكه.
--   5. لا يعدّل نظام Google OAuth أو OTP أو المفاتيح.
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ----------------------------------------------------------------------------
-- 1. الجداول الأساسية والأعمدة اللازمة (بدون حذف أو استبدال بيانات قائمة)
-- ----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.profiles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    auth_user_id uuid UNIQUE REFERENCES auth.users(id) ON DELETE SET NULL,
    local_user_id uuid UNIQUE NOT NULL,
    display_name text NOT NULL DEFAULT '',
    phone text NOT NULL DEFAULT '',
    email text NOT NULL DEFAULT '',
    account_status text NOT NULL DEFAULT 'TRIAL'
        CHECK (account_status IN ('TRIAL', 'ACTIVE', 'EXPIRED', 'SUSPENDED', 'BLOCKED', 'PENDING_PAYMENT', 'GRACE_PERIOD')),
    trial_started_at timestamptz NOT NULL DEFAULT now(),
    access_until timestamptz NOT NULL DEFAULT (now() + interval '30 days'),
    app_version text NOT NULL DEFAULT '1.3.1',
    first_sync_at timestamptz,
    last_sync_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.profiles
    ADD COLUMN IF NOT EXISTS first_active_at timestamptz,
    ADD COLUMN IF NOT EXISTS trial_ends_at timestamptz,
    ADD COLUMN IF NOT EXISTS trial_operations_limit integer,
    ADD COLUMN IF NOT EXISTS trial_operations_used integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS grace_days integer NOT NULL DEFAULT 3,
    ADD COLUMN IF NOT EXISTS grace_until timestamptz,
    ADD COLUMN IF NOT EXISTS admin_note text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS last_login_at timestamptz,
    ADD COLUMN IF NOT EXISTS is_admin boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS account_tier text NOT NULL DEFAULT 'INDIVIDUAL',
    ADD COLUMN IF NOT EXISTS max_workers integer NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS last_backup_at timestamptz,
    ADD COLUMN IF NOT EXISTS last_backup_status text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS last_backup_error text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS last_backup_object_path text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS last_backup_size_bytes bigint NOT NULL DEFAULT 0;

UPDATE public.profiles
SET account_tier = COALESCE(NULLIF(upper(trim(account_tier)), ''), 'INDIVIDUAL'),
    max_workers = GREATEST(1, COALESCE(max_workers, 1))
WHERE account_tier IS NULL OR trim(account_tier) = '' OR max_workers IS NULL OR max_workers < 1;

UPDATE public.profiles
SET trial_ends_at = COALESCE(trial_ends_at, access_until),
    first_active_at = COALESCE(first_active_at, trial_started_at)
WHERE trial_ends_at IS NULL OR first_active_at IS NULL;

ALTER TABLE public.profiles DROP CONSTRAINT IF EXISTS profiles_account_tier_check;
ALTER TABLE public.profiles
    ADD CONSTRAINT profiles_account_tier_check
    CHECK (account_tier IN ('INDIVIDUAL', 'ENTERPRISE'));

ALTER TABLE public.profiles DROP CONSTRAINT IF EXISTS profiles_account_status_check;
ALTER TABLE public.profiles
    ADD CONSTRAINT profiles_account_status_check
    CHECK (account_status IN (
        'TRIAL',
        'ACTIVE',
        'EXPIRED',
        'SUSPENDED',
        'BLOCKED',
        'PENDING_PAYMENT',
        'GRACE_PERIOD'
    ));

CREATE INDEX IF NOT EXISTS idx_profiles_status_access ON public.profiles(account_status, access_until);
CREATE INDEX IF NOT EXISTS idx_profiles_last_sync ON public.profiles(last_sync_at);

CREATE TABLE IF NOT EXISTS public.access_grants (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    grant_type text NOT NULL CHECK (grant_type IN (
        'INITIAL_TRIAL', 'ADMIN_EXTENSION', 'SUBSCRIPTION', 'REACTIVATION',
        'SUSPENSION', 'BLOCK', 'GRACE_PERIOD', 'MANUAL_ACTIVATION'
    )),
    status text NOT NULL CHECK (status IN (
        'TRIAL', 'ACTIVE', 'EXPIRED', 'SUSPENDED', 'BLOCKED', 'PENDING_PAYMENT', 'GRACE_PERIOD'
    )),
    starts_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    granted_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    reason text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.access_grants DROP CONSTRAINT IF EXISTS access_grants_grant_type_check;
ALTER TABLE public.access_grants
    ADD CONSTRAINT access_grants_grant_type_check
    CHECK (grant_type IN (
        'INITIAL_TRIAL', 'ADMIN_EXTENSION', 'SUBSCRIPTION', 'REACTIVATION',
        'SUSPENSION', 'BLOCK', 'GRACE_PERIOD', 'MANUAL_ACTIVATION'
    ));

ALTER TABLE public.access_grants DROP CONSTRAINT IF EXISTS access_grants_status_check;
ALTER TABLE public.access_grants
    ADD CONSTRAINT access_grants_status_check
    CHECK (status IN (
        'TRIAL', 'ACTIVE', 'EXPIRED', 'SUSPENDED', 'BLOCKED', 'PENDING_PAYMENT', 'GRACE_PERIOD'
    ));

CREATE TABLE IF NOT EXISTS public.trial_config (
    id integer PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    trial_mode text NOT NULL DEFAULT 'BOTH_FIRST_EXPIRES'
        CHECK (trial_mode IN ('DAYS', 'OPERATIONS', 'BOTH_FIRST_EXPIRES')),
    default_trial_days integer NOT NULL DEFAULT 30 CHECK (default_trial_days >= 0),
    default_operations_limit integer NOT NULL DEFAULT 150 CHECK (default_operations_limit >= 0),
    start_trigger text NOT NULL DEFAULT 'REGISTRATION'
        CHECK (start_trigger IN ('REGISTRATION', 'FIRST_USAGE')),
    default_grace_days integer NOT NULL DEFAULT 3 CHECK (default_grace_days >= 0),
    require_card_upfront boolean NOT NULL DEFAULT false,
    support_contact text NOT NULL DEFAULT '',
    admin_whatsapp_number text NOT NULL DEFAULT '967778383570',
    transfer_instructions text NOT NULL DEFAULT 'التحويل البنكي / الحوالة: يرجى التحويل وإرسال صورة إيصال الدفع عبر واتساب لإتمام التفعيل بعد مراجعة الأدمن.',
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.trial_config
    ADD COLUMN IF NOT EXISTS admin_whatsapp_number text NOT NULL DEFAULT '967778383570',
    ADD COLUMN IF NOT EXISTS transfer_instructions text NOT NULL DEFAULT 'التحويل البنكي / الحوالة: يرجى التحويل وإرسال صورة إيصال الدفع عبر واتساب لإتمام التفعيل بعد مراجعة الأدمن.';

INSERT INTO public.trial_config (
    id, trial_mode, default_trial_days, default_operations_limit, start_trigger, default_grace_days, require_card_upfront, admin_whatsapp_number
)
VALUES (1, 'BOTH_FIRST_EXPIRES', 30, 150, 'REGISTRATION', 3, false, '967778383570')
ON CONFLICT (id) DO NOTHING;

CREATE TABLE IF NOT EXISTS public.subscription_plans (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text UNIQUE NOT NULL,
    name text NOT NULL,
    description text NOT NULL DEFAULT '',
    billing_period text NOT NULL CHECK (billing_period IN ('MONTHLY', 'YEARLY', 'CUSTOM')),
    price numeric(12, 2) NOT NULL CHECK (price >= 0),
    currency text NOT NULL DEFAULT 'YER',
    currency_name text NOT NULL DEFAULT 'ريال يمني',
    currency_symbol text NOT NULL DEFAULT 'ر.ي',
    duration_days integer NOT NULL CHECK (duration_days > 0),
    discount_percent numeric(5, 2) NOT NULL DEFAULT 0 CHECK (discount_percent >= 0 AND discount_percent <= 100),
    is_active boolean NOT NULL DEFAULT true,
    sort_order integer NOT NULL DEFAULT 0,
    account_tier text NOT NULL DEFAULT 'INDIVIDUAL',
    max_workers integer NOT NULL DEFAULT 1,
    operations_limit integer,
    features text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.subscription_plans
    ADD COLUMN IF NOT EXISTS currency_name text NOT NULL DEFAULT 'ريال يمني',
    ADD COLUMN IF NOT EXISTS currency_symbol text NOT NULL DEFAULT 'ر.ي',
    ADD COLUMN IF NOT EXISTS account_tier text NOT NULL DEFAULT 'INDIVIDUAL',
    ADD COLUMN IF NOT EXISTS max_workers integer NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS operations_limit integer,
    ADD COLUMN IF NOT EXISTS features text NOT NULL DEFAULT '';

ALTER TABLE public.subscription_plans DROP CONSTRAINT IF EXISTS subscription_plans_account_tier_check;
ALTER TABLE public.subscription_plans
    ADD CONSTRAINT subscription_plans_account_tier_check
    CHECK (account_tier IN ('INDIVIDUAL', 'ENTERPRISE'));

CREATE TABLE IF NOT EXISTS public.subscriptions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    plan_id uuid REFERENCES public.subscription_plans(id) ON DELETE SET NULL,
    status text NOT NULL CHECK (status IN ('ACTIVE', 'EXPIRED', 'CANCELLED', 'GRACE_PERIOD')),
    started_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    grace_until timestamptz,
    auto_renew boolean NOT NULL DEFAULT false,
    provider text NOT NULL DEFAULT 'STRIPE',
    provider_subscription_id text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.payments (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    client_uuid uuid UNIQUE,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    subscription_id uuid REFERENCES public.subscriptions(id) ON DELETE SET NULL,
    plan_id uuid REFERENCES public.subscription_plans(id) ON DELETE SET NULL,
    plan_name text NOT NULL DEFAULT '',
    billing_period text NOT NULL DEFAULT 'MONTHLY',
    amount numeric(12, 2) NOT NULL CHECK (amount >= 0),
    currency text NOT NULL DEFAULT 'YER',
    currency_name text NOT NULL DEFAULT 'ريال يمني',
    currency_symbol text NOT NULL DEFAULT 'ر.ي',
    status text NOT NULL CHECK (status IN ('PENDING', 'PENDING_REVIEW', 'APPROVED', 'REJECTED', 'PAID', 'FAILED', 'REFUNDED', 'CANCELLED', 'EXPIRED')),
    provider text NOT NULL DEFAULT 'MANUAL_TRANSFER',
    provider_payment_id text UNIQUE,
    transfer_reference text NOT NULL DEFAULT '',
    user_note text NOT NULL DEFAULT '',
    admin_rejection_reason text NOT NULL DEFAULT '',
    reviewed_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    reviewed_at timestamptz,
    checkout_url text,
    paid_at timestamptz,
    failure_reason text,
    raw_reference jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.payments
    ADD COLUMN IF NOT EXISTS client_uuid uuid UNIQUE,
    ADD COLUMN IF NOT EXISTS plan_name text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS billing_period text NOT NULL DEFAULT 'MONTHLY',
    ADD COLUMN IF NOT EXISTS currency_name text NOT NULL DEFAULT 'ريال يمني',
    ADD COLUMN IF NOT EXISTS currency_symbol text NOT NULL DEFAULT 'ر.ي',
    ADD COLUMN IF NOT EXISTS transfer_reference text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS user_note text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS admin_rejection_reason text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS reviewed_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS reviewed_at timestamptz;

ALTER TABLE public.payments DROP CONSTRAINT IF EXISTS payments_status_check;
ALTER TABLE public.payments
    ADD CONSTRAINT payments_status_check
    CHECK (status IN ('PENDING', 'PENDING_REVIEW', 'APPROVED', 'REJECTED', 'PAID', 'FAILED', 'REFUNDED', 'CANCELLED', 'EXPIRED'));

CREATE INDEX IF NOT EXISTS idx_subscriptions_user_status ON public.subscriptions(user_id, status, expires_at DESC);
CREATE INDEX IF NOT EXISTS idx_payments_user_created ON public.payments(user_id, created_at DESC);

-- جدول ربط الهويات المتعددة (Profile Auth Identities) وتحديات الربط الموثقة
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

-- ----------------------------------------------------------------------------
-- 2. الدوال المساعدة بالترتيب الصحيح للتبعيات (التعريفات الأصلية)
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.resolve_currency_metadata(
    p_code text,
    p_name text DEFAULT NULL,
    p_symbol text DEFAULT NULL
)
RETURNS TABLE(currency_code text, currency_name text, currency_symbol text)
LANGUAGE plpgsql
IMMUTABLE
AS $$
DECLARE
    v_code text := COALESCE(NULLIF(upper(trim(p_code)), ''), 'YER');
    v_default_name text;
    v_default_symbol text;
BEGIN
    CASE v_code
        WHEN 'YER' THEN v_default_name := 'ريال يمني'; v_default_symbol := 'ر.ي';
        WHEN 'SAR' THEN v_default_name := 'ريال سعودي'; v_default_symbol := 'ر.س';
        WHEN 'USD' THEN v_default_name := 'دولار أمريكي'; v_default_symbol := '$';
        WHEN 'AED' THEN v_default_name := 'درهم إماراتي'; v_default_symbol := 'د.إ';
        WHEN 'EGP' THEN v_default_name := 'جنيه مصري'; v_default_symbol := 'ج.م';
        WHEN 'OMR' THEN v_default_name := 'ريال عماني'; v_default_symbol := 'ر.ع';
        WHEN 'KWD' THEN v_default_name := 'دينار كويتي'; v_default_symbol := 'د.ك';
        WHEN 'QAR' THEN v_default_name := 'ريال قطري'; v_default_symbol := 'ر.ق';
        WHEN 'BHD' THEN v_default_name := 'دينار بحريني'; v_default_symbol := 'د.ب';
        WHEN 'JOD' THEN v_default_name := 'دينار أردني'; v_default_symbol := 'د.أ';
        WHEN 'IQD' THEN v_default_name := 'دينار عراقي'; v_default_symbol := 'د.ع';
        WHEN 'EUR' THEN v_default_name := 'يورو'; v_default_symbol := '€';
        ELSE v_default_name := v_code; v_default_symbol := v_code;
    END CASE;

    RETURN QUERY SELECT
        v_code,
        COALESCE(NULLIF(trim(p_name), ''), v_default_name),
        COALESCE(NULLIF(trim(p_symbol), ''), v_default_symbol);
END;
$$;

CREATE OR REPLACE FUNCTION public.compute_effective_profile_access(p_profile public.profiles)
RETURNS TABLE(effective_status text, can_write boolean, calculated_grace_until timestamptz)
LANGUAGE plpgsql
STABLE
AS $$
DECLARE
    v_now timestamptz := now();
    v_trial_end timestamptz := COALESCE(p_profile.trial_ends_at, p_profile.access_until);
    v_grace_end timestamptz := COALESCE(
        p_profile.grace_until,
        CASE WHEN p_profile.grace_days > 0 THEN COALESCE(p_profile.access_until, v_trial_end) + (p_profile.grace_days || ' days')::interval ELSE NULL END
    );
    v_ops_exceeded boolean := (p_profile.trial_operations_limit IS NOT NULL AND p_profile.trial_operations_limit > 0 AND p_profile.trial_operations_used >= p_profile.trial_operations_limit);
BEGIN
    IF p_profile.account_status = 'BLOCKED' THEN
        RETURN QUERY SELECT 'BLOCKED'::text, false, v_grace_end;
        RETURN;
    END IF;

    IF p_profile.account_status = 'SUSPENDED' THEN
        RETURN QUERY SELECT 'SUSPENDED'::text, false, v_grace_end;
        RETURN;
    END IF;

    IF p_profile.account_status = 'PENDING_PAYMENT' THEN
        RETURN QUERY SELECT 'PENDING_PAYMENT'::text, false, v_grace_end;
        RETURN;
    END IF;

    IF p_profile.account_status = 'ACTIVE' THEN
        IF p_profile.access_until >= v_now THEN
            RETURN QUERY SELECT 'ACTIVE'::text, true, v_grace_end;
            RETURN;
        ELSIF v_grace_end IS NOT NULL AND v_grace_end >= v_now THEN
            RETURN QUERY SELECT 'GRACE_PERIOD'::text, true, v_grace_end;
            RETURN;
        ELSE
            RETURN QUERY SELECT 'EXPIRED'::text, false, v_grace_end;
            RETURN;
        END IF;
    END IF;

    IF p_profile.account_status = 'TRIAL' THEN
        IF v_trial_end >= v_now AND NOT v_ops_exceeded THEN
            RETURN QUERY SELECT 'TRIAL'::text, true, v_grace_end;
            RETURN;
        ELSIF v_grace_end IS NOT NULL AND v_grace_end >= v_now THEN
            RETURN QUERY SELECT 'GRACE_PERIOD'::text, true, v_grace_end;
            RETURN;
        ELSE
            RETURN QUERY SELECT 'EXPIRED'::text, false, v_grace_end;
            RETURN;
        END IF;
    END IF;

    IF p_profile.account_status = 'GRACE_PERIOD' THEN
        IF v_grace_end IS NOT NULL AND v_grace_end >= v_now THEN
            RETURN QUERY SELECT 'GRACE_PERIOD'::text, true, v_grace_end;
            RETURN;
        ELSE
            RETURN QUERY SELECT 'EXPIRED'::text, false, v_grace_end;
            RETURN;
        END IF;
    END IF;

    RETURN QUERY SELECT 'EXPIRED'::text, false, v_grace_end;
END;
$$;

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
SET search_path = public, pg_temp
AS $$
    SELECT CASE
        WHEN p_profile_id IS NULL OR p_auth_uid IS NULL THEN false
        -- منع المستخدم المصادق/المجهول من فحص ملكية معرّف مستخدم آخر عبر RPC
        WHEN COALESCE(current_setting('request.jwt.claim.role', true), '') IN ('authenticated', 'anon')
             AND p_auth_uid IS DISTINCT FROM auth.uid() THEN false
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

CREATE OR REPLACE FUNCTION public.is_current_admin()
RETURNS boolean
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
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
SET search_path = public, pg_temp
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

-- حماية أعمدة الصلاحيات والاشتراك والملكية من أي تعديل مباشر عبر REST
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
           OR NEW.local_user_id IS DISTINCT FROM OLD.local_user_id THEN
            RAISE EXCEPTION 'Unauthorized modification of protected subscription/trial/admin fields';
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
-- 3. الدوال الأساسية لحل الهوية وبناء حالة الحساب وإنشاء الملف (التعريفات الأصلية)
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

    -- مطابقة بالبريد المؤكد فقط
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

    -- مطابقة برقم الهاتف المؤكد (أو المطبّع +967...) — يشترط تأكيد هاتف أو بريد اصطناعي مؤكد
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

CREATE OR REPLACE FUNCTION public.ensure_current_profile(
    p_display_name text DEFAULT '',
    p_phone text DEFAULT '',
    p_email text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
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

-- Trigger تلقائي لإنشاء ملف profiles وربط الهوية فور تسجيل أي مستخدم جديد في auth.users
CREATE OR REPLACE FUNCTION public.handle_new_auth_user()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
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
-- 4. تفعيل RLS وتحديث السياسات لدعم الهويات المرتبطة بأمان
-- ----------------------------------------------------------------------------

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.access_grants ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.trial_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.subscription_plans ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.subscriptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.payments ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profile_auth_identities ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profile_link_challenges ENABLE ROW LEVEL SECURITY;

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

DROP POLICY IF EXISTS profile_link_challenges_deny_direct ON public.profile_link_challenges;
CREATE POLICY profile_link_challenges_deny_direct ON public.profile_link_challenges
    FOR ALL TO authenticated, anon
    USING (false)
    WITH CHECK (false);

DROP POLICY IF EXISTS access_grants_select_own ON public.access_grants;
CREATE POLICY access_grants_select_own ON public.access_grants
    FOR SELECT TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id));

DROP POLICY IF EXISTS trial_config_read_all ON public.trial_config;
CREATE POLICY trial_config_read_all ON public.trial_config
    FOR SELECT TO authenticated, anon
    USING (true);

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

-- تحديث سياسات RLS للجداول الثانوية الموجودة فعلاً دون فشل إن لم تُنشأ بعد
DO $$
BEGIN
    IF to_regclass('public.devices') IS NOT NULL THEN
        ALTER TABLE public.devices ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS devices_select_own ON public.devices;
        CREATE POLICY devices_select_own ON public.devices
            FOR SELECT TO authenticated
            USING (public.is_profile_owned_by_auth_uid(user_id));
    END IF;

    IF to_regclass('public.install_events') IS NOT NULL THEN
        ALTER TABLE public.install_events ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS install_events_select_own ON public.install_events;
        CREATE POLICY install_events_select_own ON public.install_events
            FOR SELECT TO authenticated
            USING (public.is_profile_owned_by_auth_uid(user_id));
    END IF;

    IF to_regclass('public.sync_events') IS NOT NULL THEN
        ALTER TABLE public.sync_events ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS sync_events_select_own ON public.sync_events;
        CREATE POLICY sync_events_select_own ON public.sync_events
            FOR SELECT TO authenticated
            USING (public.is_profile_owned_by_auth_uid(user_id));
    END IF;

    IF to_regclass('public.worker_accounts') IS NOT NULL THEN
        ALTER TABLE public.worker_accounts ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS worker_accounts_rw_own ON public.worker_accounts;
        CREATE POLICY worker_accounts_rw_own ON public.worker_accounts
            FOR ALL TO authenticated
            USING (public.is_profile_owned_by_auth_uid(user_id))
            WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));
    END IF;

    IF to_regclass('public.worker_transactions') IS NOT NULL THEN
        ALTER TABLE public.worker_transactions ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS worker_transactions_rw_own ON public.worker_transactions;
        CREATE POLICY worker_transactions_rw_own ON public.worker_transactions
            FOR ALL TO authenticated
            USING (public.is_profile_owned_by_auth_uid(user_id))
            WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));
    END IF;

    IF to_regclass('public.worker_salary_histories') IS NOT NULL THEN
        ALTER TABLE public.worker_salary_histories ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS worker_salary_histories_rw_own ON public.worker_salary_histories;
        CREATE POLICY worker_salary_histories_rw_own ON public.worker_salary_histories
            FOR ALL TO authenticated
            USING (public.is_profile_owned_by_auth_uid(user_id))
            WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));
    END IF;

    IF to_regclass('public.worker_leaves') IS NOT NULL THEN
        ALTER TABLE public.worker_leaves ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS worker_leaves_rw_own ON public.worker_leaves;
        CREATE POLICY worker_leaves_rw_own ON public.worker_leaves
            FOR ALL TO authenticated
            USING (public.is_profile_owned_by_auth_uid(user_id))
            WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));
    END IF;

    IF to_regclass('public.worker_piece_types') IS NOT NULL THEN
        ALTER TABLE public.worker_piece_types ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS worker_piece_types_rw_own ON public.worker_piece_types;
        CREATE POLICY worker_piece_types_rw_own ON public.worker_piece_types
            FOR ALL TO authenticated
            USING (public.is_profile_owned_by_auth_uid(user_id))
            WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));
    END IF;

    IF to_regclass('public.worker_currencies') IS NOT NULL THEN
        ALTER TABLE public.worker_currencies ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS worker_currencies_rw_own ON public.worker_currencies;
        CREATE POLICY worker_currencies_rw_own ON public.worker_currencies
            FOR ALL TO authenticated
            USING (public.is_profile_owned_by_auth_uid(user_id))
            WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));
    END IF;

    IF to_regclass('public.admin_actions') IS NOT NULL THEN
        ALTER TABLE public.admin_actions ENABLE ROW LEVEL SECURITY;
        DROP POLICY IF EXISTS admin_actions_select_admin ON public.admin_actions;
        CREATE POLICY admin_actions_select_admin ON public.admin_actions
            FOR SELECT TO authenticated
            USING (public.is_current_admin());
    END IF;
END;
$$;

-- ----------------------------------------------------------------------------
-- 5. ضبط الصلاحيات الصارم (Least Privilege / REVOKE & GRANT)
-- ----------------------------------------------------------------------------

-- منع التعديل المباشر على جدول ربط الهويات وجدول التحديات من أي عميل
REVOKE ALL ON TABLE public.profile_auth_identities FROM PUBLIC, anon;
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE public.profile_auth_identities FROM authenticated;
GRANT SELECT ON TABLE public.profile_auth_identities TO authenticated;

REVOKE ALL ON TABLE public.profile_link_challenges FROM PUBLIC, anon, authenticated;

-- الدوال المستدعاة من التطبيق أو سياسات RLS (للمستخدمين المصادقين فقط)
REVOKE ALL ON FUNCTION public.ensure_current_profile(text, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.ensure_current_profile(text, text, text) TO authenticated;

REVOKE ALL ON FUNCTION public.resolve_current_profile(boolean) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.resolve_current_profile(boolean) TO authenticated;

REVOKE ALL ON FUNCTION public.is_profile_owned_by_auth_uid(uuid, uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.is_profile_owned_by_auth_uid(uuid, uuid) TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.is_current_admin() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.is_current_admin() TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.require_admin_uid() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.require_admin_uid() TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.normalize_phone_digits(text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.normalize_phone_digits(text) TO authenticated, service_role;

REVOKE ALL ON FUNCTION public.resolve_currency_metadata(text, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.resolve_currency_metadata(text, text, text) TO authenticated, service_role;

-- الدوال الداخلية والـ Triggers (يُمنع استدعاؤها مباشرة من anon/authenticated)
REVOKE ALL ON FUNCTION public.build_account_status_payload(public.profiles) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.build_account_status_payload(public.profiles) TO service_role;

REVOKE ALL ON FUNCTION public.compute_effective_profile_access(public.profiles) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.compute_effective_profile_access(public.profiles) TO service_role;

REVOKE ALL ON FUNCTION public.extract_verified_auth_phone_digits(text, text, timestamptz, timestamptz, boolean) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.extract_verified_auth_phone_digits(text, text, timestamptz, timestamptz, boolean) TO service_role;

REVOKE ALL ON FUNCTION public.handle_new_auth_user() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.prevent_client_access_tampering() FROM PUBLIC, anon, authenticated;

-- ----------------------------------------------------------------------------
-- 6. مزامنة آمنة غير هدّامة للهويات والملفات الحالية (بدون DELETE أو دمج قسري)
-- ----------------------------------------------------------------------------

DO $$
DECLARE
    v_row record;
    v_canonical public.profiles%ROWTYPE;
    v_cfg public.trial_config%ROWTYPE;
    v_new_profile public.profiles%ROWTYPE;
    v_phone_digits text;
    v_backfill_email text;
    v_backfill_phone text;
    v_access_until timestamptz;
    v_grace_until timestamptz;
BEGIN
    PERFORM set_config('app.trusted_rpc', 'on', true);

    -- أ) تسجيل جميع الروابط القائمة حالياً في profile_auth_identities دون المساس بها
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

    -- ب) ربط مستخدمي auth.users غير المربوطين عند تطابق بريد مؤكد فقط (بدون حذف أي profile)
    FOR v_row IN
        SELECT u.id AS auth_uid, lower(trim(u.email)) AS clean_email
        FROM auth.users u
        WHERE COALESCE(u.is_anonymous, false) = false
          AND u.email_confirmed_at IS NOT NULL
          AND length(trim(COALESCE(u.email, ''))) > 0
          AND lower(trim(u.email)) NOT LIKE '%@phone.smartworker.app'
          AND lower(trim(u.email)) NOT LIKE '%@smartworker.local'
          AND NOT EXISTS (SELECT 1 FROM public.profiles p WHERE p.auth_user_id = u.id)
          AND NOT EXISTS (SELECT 1 FROM public.profile_auth_identities pai WHERE pai.auth_user_id = u.id)
    LOOP
        SELECT * INTO v_canonical
        FROM public.profiles p
        WHERE lower(trim(p.email)) = v_row.clean_email
        ORDER BY p.is_admin DESC, (p.account_status = 'ACTIVE') DESC, p.created_at ASC
        LIMIT 1;

        IF v_canonical.id IS NOT NULL THEN
            INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
            VALUES (v_row.auth_uid, v_canonical.id, 'EMAIL', v_row.clean_email)
            ON CONFLICT (auth_user_id) DO NOTHING;
        END IF;
    END LOOP;

    -- ج) ربط مستخدمي auth.users غير المربوطين عند تطابق رقم هاتف مؤكد فقط (بدون حذف أي profile)
    FOR v_row IN
        SELECT
            u.id AS auth_uid,
            public.extract_verified_auth_phone_digits(
                u.phone,
                u.email,
                u.phone_confirmed_at,
                u.email_confirmed_at,
                COALESCE(u.is_anonymous, false)
            ) AS phone_digits
        FROM auth.users u
        WHERE COALESCE(u.is_anonymous, false) = false
          AND NOT EXISTS (SELECT 1 FROM public.profiles p WHERE p.auth_user_id = u.id)
          AND NOT EXISTS (SELECT 1 FROM public.profile_auth_identities pai WHERE pai.auth_user_id = u.id)
    LOOP
        v_phone_digits := v_row.phone_digits;
        IF length(v_phone_digits) >= 9 THEN
            SELECT * INTO v_canonical
            FROM public.profiles p
            WHERE public.normalize_phone_digits(p.phone) = v_phone_digits
            ORDER BY p.is_admin DESC, (p.account_status = 'ACTIVE') DESC, p.created_at ASC
            LIMIT 1;

            IF v_canonical.id IS NOT NULL THEN
                INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
                VALUES (v_row.auth_uid, v_canonical.id, 'PHONE', '+' || v_phone_digits)
                ON CONFLICT (auth_user_id) DO NOTHING;
            END IF;
        END IF;
    END LOOP;

    -- د) إنشاء ملف حساب TRIAL لأي مستخدم auth.users غير مجهول لم يُربط بأي ملف بعد
    SELECT * INTO v_cfg FROM public.trial_config WHERE id = 1;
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
        v_backfill_email := '';
        v_backfill_phone := '';
        v_phone_digits := '';
        v_new_profile := NULL;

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
            v_phone_digits := public.normalize_phone_digits(v_row.phone);
        ELSIF lower(trim(COALESCE(v_row.email, ''))) LIKE '%@phone.smartworker.app'
           OR lower(trim(COALESCE(v_row.email, ''))) LIKE '%@smartworker.local' THEN
            v_phone_digits := public.normalize_phone_digits(split_part(lower(trim(v_row.email)), '@', 1));
        END IF;
        IF length(v_phone_digits) >= 7 THEN
            v_backfill_phone := '+' || v_phone_digits;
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

            IF NOT EXISTS (
                SELECT 1 FROM public.access_grants ag
                WHERE ag.user_id = v_new_profile.id AND ag.grant_type = 'INITIAL_TRIAL'
            ) THEN
                INSERT INTO public.access_grants (user_id, grant_type, status, starts_at, expires_at, reason)
                VALUES (
                    v_new_profile.id, 'INITIAL_TRIAL', 'TRIAL', v_row.created_at, v_access_until,
                    'فترة تجريبية مجانية (' || COALESCE(v_cfg.default_trial_days, 15) || ' يوماً)'
                );
            END IF;
        END IF;
    END LOOP;
END;
$$;

-- ----------------------------------------------------------------------------
-- 7. تحديث ذاكرة PostgREST المؤقتة (Schema Cache)
-- ----------------------------------------------------------------------------

NOTIFY pgrst, 'reload schema';

-- ----------------------------------------------------------------------------
-- 8. استعلامات تحقق للقراءة فقط (يمكن تشغيلها مباشرة في Supabase SQL Editor)
-- ----------------------------------------------------------------------------

SELECT
    p.proname AS function_name,
    pg_get_function_identity_arguments(p.oid) AS signature,
    p.prosecdef AS is_security_definer,
    p.proconfig AS function_config,
    has_function_privilege('authenticated', p.oid, 'EXECUTE') AS authenticated_can_execute,
    has_function_privilege('anon', p.oid, 'EXECUTE') AS anon_can_execute
FROM pg_proc p
JOIN pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public'
  AND p.proname IN (
      'ensure_current_profile',
      'resolve_current_profile',
      'normalize_phone_digits',
      'extract_verified_auth_phone_digits',
      'is_profile_owned_by_auth_uid',
      'build_account_status_payload',
      'compute_effective_profile_access',
      'resolve_currency_metadata',
      'is_current_admin',
      'require_admin_uid',
      'handle_new_auth_user',
      'prevent_client_access_tampering'
  )
ORDER BY p.proname;

SELECT
    c.relname AS table_name,
    c.relrowsecurity AS rls_enabled
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public'
  AND c.relname IN (
      'profiles',
      'profile_auth_identities',
      'profile_link_challenges',
      'access_grants',
      'trial_config',
      'subscription_plans',
      'subscriptions',
      'payments'
  )
ORDER BY c.relname;

SELECT
    (SELECT count(*) FROM auth.users u
     WHERE COALESCE(u.is_anonymous, false) = false
       AND NOT EXISTS (SELECT 1 FROM public.profiles p WHERE p.auth_user_id = u.id)
       AND NOT EXISTS (SELECT 1 FROM public.profile_auth_identities pai WHERE pai.auth_user_id = u.id)
    ) AS non_anon_users_without_profile,
    (SELECT count(*) FROM pg_trigger t
     JOIN pg_class c ON c.oid = t.tgrelid
     JOIN pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname = 'auth' AND c.relname = 'users' AND t.tgname = 'trg_on_auth_user_created'
       AND NOT t.tgisinternal
    ) AS auth_user_trigger_count,
    (SELECT count(*) FROM pg_trigger t
     JOIN pg_class c ON c.oid = t.tgrelid
     JOIN pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname = 'public' AND c.relname = 'profiles' AND t.tgname = 'trg_protect_profile_access'
       AND NOT t.tgisinternal
    ) AS protect_profile_trigger_count;
