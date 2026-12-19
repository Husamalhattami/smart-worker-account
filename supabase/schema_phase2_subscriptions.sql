-- ============================================================================
-- Smart Worker Account (حساب العامل الذكي) - Phase 2: Central Subscriptions,
-- Configurable Trials, Grace Periods, Payments, Security Rules & Admin Audit
-- Safe & idempotent upgrade on top of schema_phase1.sql
-- Project: uhltmyilhsjusssvughr
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ----------------------------------------------------------------------------
-- 1. Upgrade profiles with Auth, Trial Controls, Grace Period & Admin Flags
-- ----------------------------------------------------------------------------

ALTER TABLE public.profiles DROP CONSTRAINT IF EXISTS profiles_account_status_check;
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

ALTER TABLE public.profiles DROP CONSTRAINT IF EXISTS profiles_account_tier_check;
ALTER TABLE public.profiles
    ADD CONSTRAINT profiles_account_tier_check
    CHECK (account_tier IN ('INDIVIDUAL', 'ENTERPRISE'));

UPDATE public.profiles
SET account_tier = COALESCE(NULLIF(upper(trim(account_tier)), ''), 'INDIVIDUAL'),
    max_workers = GREATEST(1, COALESCE(max_workers, 1))
WHERE account_tier IS NULL OR trim(account_tier) = '' OR max_workers IS NULL OR max_workers < 1;

ALTER TABLE public.worker_accounts
    ADD COLUMN IF NOT EXISTS is_suspended boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS suspended_reason text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS suspended_at timestamptz,
    ADD COLUMN IF NOT EXISTS is_archived boolean NOT NULL DEFAULT false;

UPDATE public.profiles
SET trial_ends_at = COALESCE(trial_ends_at, access_until),
    first_active_at = COALESCE(first_active_at, trial_started_at)
WHERE trial_ends_at IS NULL OR first_active_at IS NULL;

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

-- ----------------------------------------------------------------------------
-- 2. Global Admin Trial Configuration (Single-Row Settings)
-- ----------------------------------------------------------------------------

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

-- ----------------------------------------------------------------------------
-- 3. Subscription Plans, Subscriptions, Payments & Admin Audit Log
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
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.subscription_plans ALTER COLUMN currency SET DEFAULT 'YER';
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

INSERT INTO public.subscription_plans (
    code, name, description, billing_period, price, currency, currency_name, currency_symbol,
    duration_days, discount_percent, sort_order, account_tier, max_workers, operations_limit, features
)
VALUES
    ('monthly_pro', 'الاشتراك الشهري (فردي)', 'حساب فردي لعامل واحد مع مزامنة سحابية ونسخ احتياطي آمن وتقارير PDF بدون إعلانات', 'MONTHLY', 3000.00, 'YER', 'ريال يمني', 'ر.ي', 30, 0, 1, 'INDIVIDUAL', 1, NULL, 'عامل واحد • بدون إعلانات • نسخ احتياطي سحابي كل 48 ساعة • تقارير PDF'),
    ('yearly_pro', 'الاشتراك السنوي (فردي - وفر 33%)', 'حساب فردي لعامل واحد لمدة سنة كاملة بدون إعلانات مع نسخ احتياطي سحابي آمن', 'YEARLY', 24000.00, 'YER', 'ريال يمني', 'ر.ي', 365, 33, 2, 'INDIVIDUAL', 1, NULL, 'عامل واحد • بدون إعلانات • نسخ احتياطي سحابي • أولوية الدعم'),
    ('enterprise_monthly', 'باقة المؤسسة الشهرية', 'إدارة حتى 5 عمال مع عزل كامل لكل عامل وتقارير PDF وبدون إعلانات', 'MONTHLY', 9000.00, 'YER', 'ريال يمني', 'ر.ي', 30, 0, 3, 'ENTERPRISE', 5, NULL, 'حتى 5 عمال • بدون إعلانات • نسخ احتياطي سحابي كل 48 ساعة • تقارير شاملة'),
    ('enterprise_yearly', 'باقة المؤسسة السنوية', 'إدارة حتى 10 عمال لمدة سنة كاملة مع نسخ احتياطي سحابي فوري وبدون إعلانات', 'YEARLY', 72000.00, 'YER', 'ريال يمني', 'ر.ي', 365, 33, 4, 'ENTERPRISE', 10, NULL, 'حتى 10 عمال • بدون إعلانات • نسخ احتياطي سحابي آمن • دعم مميز')
ON CONFLICT (code) DO NOTHING;

-- Backfill currency display metadata on existing plans without altering admin-configured prices or non-placeholder currencies
UPDATE public.subscription_plans sp
SET currency = meta.currency_code,
    currency_name = CASE WHEN sp.currency <> 'YER' AND sp.currency_name = 'ريال يمني' THEN meta.currency_name ELSE COALESCE(NULLIF(trim(sp.currency_name), ''), meta.currency_name) END,
    currency_symbol = CASE WHEN sp.currency <> 'YER' AND sp.currency_symbol = 'ر.ي' THEN meta.currency_symbol ELSE COALESCE(NULLIF(trim(sp.currency_symbol), ''), meta.currency_symbol) END
FROM public.resolve_currency_metadata(sp.currency, NULL, NULL) meta
WHERE length(trim(COALESCE(sp.currency_name, ''))) = 0
   OR length(trim(COALESCE(sp.currency_symbol, ''))) = 0
   OR (sp.currency <> 'YER' AND sp.currency_name = 'ريال يمني');

-- Migrate legacy placeholder USD default prices (4.99 / 39.99) to YER cleanly
UPDATE public.subscription_plans
SET price = 3000.00, currency = 'YER', currency_name = 'ريال يمني', currency_symbol = 'ر.ي', updated_at = now()
WHERE code = 'monthly_pro' AND currency = 'USD' AND price = 4.99;

UPDATE public.subscription_plans
SET price = 24000.00, currency = 'YER', currency_name = 'ريال يمني', currency_symbol = 'ر.ي', updated_at = now()
WHERE code = 'yearly_pro' AND currency = 'USD' AND price = 39.99;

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

ALTER TABLE public.payments ALTER COLUMN currency SET DEFAULT 'YER';

ALTER TABLE public.payments DROP CONSTRAINT IF EXISTS payments_status_check;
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
ALTER TABLE public.payments
    ADD CONSTRAINT payments_status_check
    CHECK (status IN ('PENDING', 'PENDING_REVIEW', 'APPROVED', 'REJECTED', 'PAID', 'FAILED', 'REFUNDED', 'CANCELLED', 'EXPIRED'));

UPDATE public.payments py
SET currency = meta.currency_code,
    currency_name = CASE WHEN py.currency <> 'YER' AND py.currency_name = 'ريال يمني' THEN meta.currency_name ELSE COALESCE(NULLIF(trim(py.currency_name), ''), meta.currency_name) END,
    currency_symbol = CASE WHEN py.currency <> 'YER' AND py.currency_symbol = 'ر.ي' THEN meta.currency_symbol ELSE COALESCE(NULLIF(trim(py.currency_symbol), ''), meta.currency_symbol) END
FROM public.resolve_currency_metadata(py.currency, NULL, NULL) meta
WHERE length(trim(COALESCE(py.currency_name, ''))) = 0
   OR length(trim(COALESCE(py.currency_symbol, ''))) = 0
   OR (py.currency <> 'YER' AND py.currency_name = 'ريال يمني');

CREATE TABLE IF NOT EXISTS public.worker_currencies (
    client_uuid uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_worker_key text NOT NULL DEFAULT '',
    local_currency_id text NOT NULL,
    name text NOT NULL DEFAULT '',
    symbol text NOT NULL DEFAULT '',
    flag text NOT NULL DEFAULT '💱',
    is_custom boolean NOT NULL DEFAULT false,
    is_deleted boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_worker_currency_per_user UNIQUE (user_id, local_currency_id)
);

ALTER TABLE public.worker_currencies
    ADD COLUMN IF NOT EXISTS local_worker_key text NOT NULL DEFAULT '';

CREATE INDEX IF NOT EXISTS idx_worker_currencies_user ON public.worker_currencies(user_id, updated_at DESC);

CREATE TABLE IF NOT EXISTS public.admin_actions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    admin_id uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    user_id uuid REFERENCES public.profiles(id) ON DELETE CASCADE,
    action_type text NOT NULL,
    old_value jsonb NOT NULL DEFAULT '{}'::jsonb,
    new_value jsonb NOT NULL DEFAULT '{}'::jsonb,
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

CREATE INDEX IF NOT EXISTS idx_subscriptions_user_status ON public.subscriptions(user_id, status, expires_at DESC);
CREATE INDEX IF NOT EXISTS idx_payments_user_created ON public.payments(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_payments_provider_id ON public.payments(provider_payment_id);
CREATE INDEX IF NOT EXISTS idx_admin_actions_user_created ON public.admin_actions(user_id, created_at DESC);

-- ----------------------------------------------------------------------------
-- 4. Strengthen Client Anti-Tampering Trigger & RLS
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.prevent_client_access_tampering()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF current_user IN ('authenticated', 'anon') AND COALESCE(current_setting('app.trusted_rpc', true), '') <> 'on' THEN
        IF NEW.account_status IS DISTINCT FROM OLD.account_status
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

ALTER TABLE public.trial_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.subscription_plans ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.subscriptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.payments ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.admin_actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.worker_currencies ENABLE ROW LEVEL SECURITY;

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
    v_ascii := translate(trim(p_phone), '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹', '01234567890123456789');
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

    SELECT * INTO v_profile
    FROM public.profiles
    WHERE auth_user_id = v_auth_uid
    LIMIT 1;

    IF v_profile.id IS NOT NULL THEN
        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (v_auth_uid, v_profile.id, 'PRIMARY', COALESCE(NULLIF(trim(v_profile.email), ''), COALESCE(trim(v_profile.phone), '')))
        ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id;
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
        v_auth_phone, v_auth_email, v_phone_confirmed, v_email_confirmed, v_is_anon
    );

    IF NOT v_is_anon AND v_email_confirmed IS NOT NULL AND length(v_verified_email) > 0 THEN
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

    IF v_profile.id IS NULL AND NOT v_is_anon AND (v_phone_confirmed IS NOT NULL OR v_email_confirmed IS NOT NULL) AND length(v_verified_phone_digits) > 0 THEN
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
            verified_contact = CASE WHEN length(EXCLUDED.verified_contact) > 0 THEN EXCLUDED.verified_contact ELSE public.profile_auth_identities.verified_contact END;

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

DROP POLICY IF EXISTS admin_actions_select_admin ON public.admin_actions;
CREATE POLICY admin_actions_select_admin ON public.admin_actions
    FOR SELECT TO authenticated
    USING (public.is_current_admin());

DROP POLICY IF EXISTS worker_currencies_rw_own ON public.worker_currencies;
CREATE POLICY worker_currencies_rw_own ON public.worker_currencies
    FOR ALL TO authenticated
    USING (public.is_profile_owned_by_auth_uid(user_id))
    WITH CHECK (public.is_profile_owned_by_auth_uid(user_id));

-- ----------------------------------------------------------------------------
-- 5. Server-Authoritative Status Evaluation Helper
-- ----------------------------------------------------------------------------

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

-- ----------------------------------------------------------------------------
-- 6. Upgraded Bootstrap, Status, Multi-Device Recovery & Sync RPCs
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
    v_existing_profile_id uuid;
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

    -- Read verified auth.users claims (email/phone confirmation & non-anonymous state)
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
    v_existing_profile_id := v_profile.id;

    IF v_existing_profile_id IS NULL THEN
        v_trial_start := LEAST(COALESCE(p_account_created_at, now()), now());
        v_access_until := v_trial_start + (COALESCE(v_cfg.default_trial_days, 30) || ' days')::interval;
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
        ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id;

        IF NOT EXISTS (
            SELECT 1 FROM public.access_grants ag
            WHERE ag.user_id = v_profile.id AND ag.grant_type = 'INITIAL_TRIAL'
        ) THEN
            INSERT INTO public.access_grants (
                user_id, grant_type, status, starts_at, expires_at, reason
            )
            VALUES (
                v_profile.id, 'INITIAL_TRIAL', 'TRIAL', v_trial_start, v_access_until,
                'فترة تجريبية مجانية (' || COALESCE(v_cfg.default_trial_days, 30) || ' يوماً)'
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
        WHERE id = v_existing_profile_id
        RETURNING * INTO v_profile;

        INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
        VALUES (
            v_auth_uid,
            v_profile.id,
            CASE WHEN length(v_verified_phone) > 0 THEN 'PHONE' WHEN length(v_verified_email) > 0 THEN 'EMAIL' ELSE 'PRIMARY' END,
            COALESCE(NULLIF(v_verified_email, ''), v_verified_phone)
        )
        ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id;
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

            -- Server-authoritative write check: defer data mutations instead of silently acking/dropping them
            IF v_entity_type NOT IN ('PROFILE', 'PAYMENT_REQUEST') AND NOT v_eval.can_write THEN
                v_deferred := v_deferred || to_jsonb(v_event_id::text);
                CONTINUE;
            END IF;

            v_incoming_updated_ms := COALESCE(NULLIF((v_payload->>'updated_at_ms')::bigint, 0), v_client_created_ms);
            v_incoming_updated_ts := LEAST(to_timestamp(v_incoming_updated_ms / 1000.0), now() + interval '1 day');

            -- Server-enforced worker seat quota for INDIVIDUAL vs ENTERPRISE accounts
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

-- Multi-device account data recovery RPC (includes soft-deleted tombstones & updated_at_ms for LWW sync)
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

-- ----------------------------------------------------------------------------
-- 7. Payment Checkout & Server-Verified Webhook Activation
-- ----------------------------------------------------------------------------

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

    -- Create strictly PENDING payment; NEVER activate subscription here!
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

-- Called ONLY by verified Edge Function webhook or service_role
CREATE OR REPLACE FUNCTION public.apply_verified_payment(
    p_payment_id uuid,
    p_provider_payment_id text,
    p_status text,
    p_paid_amount numeric,
    p_currency text,
    p_raw_reference jsonb DEFAULT '{}'::jsonb,
    p_failure_reason text DEFAULT NULL
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_payment public.payments%ROWTYPE;
    v_plan public.subscription_plans%ROWTYPE;
    v_profile public.profiles%ROWTYPE;
    v_sub_id uuid;
    v_start timestamptz := now();
    v_end timestamptz;
    v_grace_until timestamptz;
    v_jwt_role text := COALESCE(current_setting('request.jwt.claim.role', true), '');
BEGIN
    -- Runtime caller check: block anon, authenticated, or untrusted callers
    IF NOT (
        current_user IN ('service_role', 'postgres', 'supabase_admin')
        OR v_jwt_role = 'service_role'
    ) THEN
        RAISE EXCEPTION 'Forbidden: apply_verified_payment requires trusted webhook or service_role caller';
    END IF;

    -- Lock target row exclusively to prevent concurrent webhook replays
    IF NULLIF(trim(COALESCE(p_provider_payment_id, '')), '') IS NOT NULL THEN
        SELECT * INTO v_payment
        FROM public.payments
        WHERE provider_payment_id = p_provider_payment_id
        LIMIT 1
        FOR UPDATE;
    END IF;

    IF v_payment.id IS NULL AND p_payment_id IS NOT NULL THEN
        SELECT * INTO v_payment
        FROM public.payments
        WHERE id = p_payment_id
        LIMIT 1
        FOR UPDATE;
    END IF;

    IF v_payment.id IS NULL THEN
        RAISE EXCEPTION 'Payment record not found';
    END IF;

    IF v_payment.status IN ('PAID', 'APPROVED') THEN
        RETURN jsonb_build_object('already_processed', true, 'payment_id', v_payment.id, 'status', v_payment.status);
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF p_status <> 'PAID' THEN
        UPDATE public.payments
        SET status = p_status,
            provider_payment_id = COALESCE(NULLIF(p_provider_payment_id, ''), provider_payment_id),
            failure_reason = p_failure_reason,
            raw_reference = COALESCE(p_raw_reference, '{}'::jsonb)
        WHERE id = v_payment.id AND status NOT IN ('PAID', 'APPROVED');

        RETURN jsonb_build_object('already_processed', false, 'payment_id', v_payment.id, 'status', p_status);
    END IF;

    IF p_paid_amount < v_payment.amount OR upper(trim(p_currency)) <> upper(trim(v_payment.currency)) THEN
        UPDATE public.payments
        SET status = 'FAILED',
            failure_reason = 'Amount or currency mismatch',
            raw_reference = COALESCE(p_raw_reference, '{}'::jsonb)
        WHERE id = v_payment.id;
        RAISE EXCEPTION 'Payment verification mismatch';
    END IF;

    SELECT * INTO v_plan FROM public.subscription_plans WHERE id = v_payment.plan_id;
    SELECT * INTO v_profile FROM public.profiles WHERE id = v_payment.user_id FOR UPDATE;

    v_start := GREATEST(now(), COALESCE(v_profile.access_until, now()));
    IF v_profile.account_status <> 'ACTIVE' THEN
        v_start := now();
    END IF;
    v_end := v_start + (COALESCE(v_plan.duration_days, 30) || ' days')::interval;
    v_grace_until := CASE WHEN v_profile.grace_days > 0 THEN v_end + (v_profile.grace_days || ' days')::interval ELSE NULL END;

    INSERT INTO public.subscriptions (
        user_id, plan_id, status, started_at, expires_at, grace_until, provider
    )
    VALUES (
        v_profile.id, v_plan.id, 'ACTIVE', v_start, v_end, v_grace_until, v_payment.provider
    )
    RETURNING id INTO v_sub_id;

    UPDATE public.payments
    SET status = 'PAID',
        subscription_id = v_sub_id,
        provider_payment_id = COALESCE(NULLIF(p_provider_payment_id, ''), provider_payment_id),
        paid_at = now(),
        raw_reference = COALESCE(p_raw_reference, '{}'::jsonb)
    WHERE id = v_payment.id AND status NOT IN ('PAID', 'APPROVED');

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Payment already processed concurrently';
    END IF;

    UPDATE public.profiles
    SET account_status = 'ACTIVE',
        access_until = v_end,
        grace_until = v_grace_until,
        account_tier = CASE
            WHEN v_plan.id IS NOT NULL THEN COALESCE(NULLIF(upper(trim(v_plan.account_tier)), ''), account_tier)
            ELSE account_tier
        END,
        max_workers = CASE
            WHEN v_plan.id IS NOT NULL AND upper(COALESCE(v_plan.account_tier, '')) = 'ENTERPRISE' THEN GREATEST(1, COALESCE(v_plan.max_workers, max_workers))
            WHEN v_plan.id IS NOT NULL AND upper(COALESCE(v_plan.account_tier, '')) = 'INDIVIDUAL' THEN GREATEST(1, COALESCE(v_plan.max_workers, 1))
            ELSE max_workers
        END,
        updated_at = now()
    WHERE id = v_profile.id;

    INSERT INTO public.access_grants (user_id, grant_type, status, starts_at, expires_at, reason)
    VALUES (v_profile.id, 'SUBSCRIPTION', 'ACTIVE', v_start, v_end, 'تم تفعيل الاشتراك بعد تحقق الدفع: ' || COALESCE(v_plan.name, ''));

    RETURN jsonb_build_object('already_processed', false, 'payment_id', v_payment.id, 'subscription_id', v_sub_id, 'expires_at', v_end);
END;
$$;

-- ----------------------------------------------------------------------------
-- 8. Admin RPCs (Enforced with is_admin = true + Full Audit Logging)
-- ----------------------------------------------------------------------------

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
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;
    IF COALESCE(public.is_current_admin(), false) = false THEN
        RAISE EXCEPTION 'Forbidden: admin privilege required';
    END IF;
    RETURN v_uid;
END;
$$;

DROP FUNCTION IF EXISTS public.admin_get_dashboard_snapshot();

CREATE OR REPLACE FUNCTION public.admin_get_dashboard_snapshot(
    p_payments_limit integer DEFAULT 50,
    p_payments_offset integer DEFAULT 0,
    p_actions_limit integer DEFAULT 50,
    p_actions_offset integer DEFAULT 0
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_pay_limit integer := GREATEST(1, LEAST(COALESCE(p_payments_limit, 50), 200));
    v_pay_offset integer := GREATEST(0, COALESCE(p_payments_offset, 0));
    v_act_limit integer := GREATEST(1, LEAST(COALESCE(p_actions_limit, 50), 200));
    v_act_offset integer := GREATEST(0, COALESCE(p_actions_offset, 0));
BEGIN
    RETURN jsonb_build_object(
        'trial_config', (SELECT row_to_json(tc) FROM public.trial_config tc WHERE id = 1),
        'plans', COALESCE((SELECT jsonb_agg(row_to_json(sp) ORDER BY sp.sort_order ASC) FROM public.subscription_plans sp), '[]'::jsonb),
        'users', COALESCE((
            SELECT jsonb_agg(
                jsonb_build_object(
                    'id', p.id,
                    'local_user_id', p.local_user_id,
                    'display_name', p.display_name,
                    'phone', p.phone,
                    'email', p.email,
                    'account_status', (SELECT effective_status FROM public.compute_effective_profile_access(p)),
                    'raw_status', p.account_status,
                    'trial_started_at', p.trial_started_at,
                    'trial_ends_at', COALESCE(p.trial_ends_at, p.access_until),
                    'access_until', p.access_until,
                    'trial_operations_used', p.trial_operations_used,
                    'trial_operations_limit', p.trial_operations_limit,
                    'grace_days', p.grace_days,
                    'admin_note', p.admin_note,
                    'app_version', p.app_version,
                    'last_sync_at', p.last_sync_at,
                    'last_login_at', p.last_login_at,
                    'created_at', p.created_at,
                    'account_tier', COALESCE(NULLIF(upper(trim(p.account_tier)), ''), 'INDIVIDUAL'),
                    'max_workers', GREATEST(1, COALESCE(p.max_workers, 1)),
                    'workers_count', (
                        SELECT COUNT(*)::integer
                        FROM public.worker_accounts wc
                        WHERE wc.user_id = p.id
                          AND COALESCE(wc.is_deleted, false) = false
                          AND COALESCE(wc.is_archived, false) = false
                    ),
                    'last_backup_at', p.last_backup_at,
                    'last_backup_status', COALESCE(p.last_backup_status, ''),
                    'last_backup_error', COALESCE(p.last_backup_error, ''),
                    'devices', COALESCE((SELECT jsonb_agg(jsonb_build_object('device_id', d.device_id, 'device_model', d.device_model, 'os_version', d.os_version, 'last_seen_at', d.last_seen_at)) FROM public.devices d WHERE d.user_id = p.id), '[]'::jsonb)
                ) ORDER BY p.created_at DESC
            )
            FROM public.profiles p
        ), '[]'::jsonb),
        'payments', COALESCE((
            SELECT jsonb_agg(sub.item ORDER BY sub.created_at DESC)
            FROM (
                SELECT
                    py.created_at,
                    jsonb_build_object(
                        'id', py.id,
                        'client_uuid', py.client_uuid,
                        'user_id', py.user_id,
                        'user_name', p.display_name,
                        'user_email', p.email,
                        'user_phone', p.phone,
                        'plan_id', py.plan_id,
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
                        'failure_reason', py.failure_reason,
                        'reviewed_at', py.reviewed_at,
                        'paid_at', py.paid_at,
                        'created_at', py.created_at
                    ) AS item
                FROM public.payments py
                JOIN public.profiles p ON p.id = py.user_id
                ORDER BY py.created_at DESC
                LIMIT v_pay_limit OFFSET v_pay_offset
            ) sub
        ), '[]'::jsonb),
        'payments_total', (SELECT COUNT(*)::integer FROM public.payments),
        'approved_payments_count', (SELECT COUNT(*)::integer FROM public.payments WHERE status IN ('PAID', 'APPROVED')),
        'revenue_by_currency', COALESCE((
            SELECT jsonb_object_agg(currency, total_amount)
            FROM (
                SELECT COALESCE(NULLIF(upper(trim(currency)), ''), 'YER') AS currency, ROUND(SUM(amount), 2) AS total_amount
                FROM public.payments
                WHERE status IN ('PAID', 'APPROVED')
                GROUP BY COALESCE(NULLIF(upper(trim(currency)), ''), 'YER')
            ) rc
        ), '{}'::jsonb),
        'admin_actions', COALESCE((
            SELECT jsonb_agg(sub.item ORDER BY sub.created_at DESC)
            FROM (
                SELECT
                    aa.created_at,
                    jsonb_build_object(
                        'id', aa.id,
                        'user_id', aa.user_id,
                        'user_name', COALESCE(p.display_name, ''),
                        'action_type', aa.action_type,
                        'old_value', aa.old_value,
                        'new_value', aa.new_value,
                        'reason', aa.reason,
                        'created_at', aa.created_at
                    ) AS item
                FROM public.admin_actions aa
                LEFT JOIN public.profiles p ON p.id = aa.user_id
                ORDER BY aa.created_at DESC
                LIMIT v_act_limit OFFSET v_act_offset
            ) sub
        ), '[]'::jsonb),
        'actions_total', (SELECT COUNT(*)::integer FROM public.admin_actions),
        'worker_accounts', COALESCE((
            SELECT jsonb_agg(
                jsonb_build_object(
                    'id', w.id,
                    'user_id', w.user_id,
                    'owner_display_name', COALESCE(p.display_name, ''),
                    'owner_email', COALESCE(p.email, ''),
                    'owner_phone', COALESCE(p.phone, ''),
                    'owner_local_user_id', p.local_user_id,
                    'local_worker_key', w.local_worker_key,
                    'employee_name', w.employee_name,
                    'work_mode', w.work_mode,
                    'monthly_salary', w.monthly_salary,
                    'currency', w.currency,
                    'standard_spending_amount', w.standard_spending_amount,
                    'opening_balance', w.opening_balance,
                    'is_work_paused', w.is_work_paused,
                    'is_suspended', COALESCE(w.is_suspended, false),
                    'is_archived', COALESCE(w.is_archived, false),
                    'is_deleted', w.is_deleted,
                    'updated_at', w.updated_at,
                    'transactions_count', (
                        SELECT COUNT(*)::integer
                        FROM public.worker_transactions t
                        WHERE t.user_id = w.user_id
                          AND COALESCE(t.is_deleted, false) = false
                          AND (
                              t.local_worker_key = w.local_worker_key
                              OR (COALESCE(NULLIF(trim(w.local_worker_key), ''), 'default') = 'default' AND COALESCE(NULLIF(trim(t.local_worker_key), ''), 'default') = 'default')
                          )
                    ),
                    'transactions', COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'client_uuid', t.client_uuid,
                                'type', t.type,
                                'amount', t.amount,
                                'tx_timestamp', t.tx_timestamp,
                                'voice_text', COALESCE(t.voice_text, ''),
                                'piece_name', COALESCE(t.piece_name, ''),
                                'piece_quantity', t.piece_quantity,
                                'piece_unit_price', t.piece_unit_price
                            ) ORDER BY t.tx_timestamp DESC
                        )
                        FROM (
                            SELECT t0.*
                            FROM public.worker_transactions t0
                            WHERE t0.user_id = w.user_id
                              AND COALESCE(t0.is_deleted, false) = false
                              AND (
                                  t0.local_worker_key = w.local_worker_key
                                  OR (COALESCE(NULLIF(trim(w.local_worker_key), ''), 'default') = 'default' AND COALESCE(NULLIF(trim(t0.local_worker_key), ''), 'default') = 'default')
                              )
                            ORDER BY t0.tx_timestamp DESC
                            LIMIT 100
                        ) t
                    ), '[]'::jsonb),
                    'salary_histories_count', (
                        SELECT COUNT(*)::integer
                        FROM public.worker_salary_histories sh
                        WHERE sh.user_id = w.user_id
                          AND COALESCE(sh.is_deleted, false) = false
                          AND (
                              sh.local_worker_key = w.local_worker_key
                              OR (COALESCE(NULLIF(trim(w.local_worker_key), ''), 'default') = 'default' AND COALESCE(NULLIF(trim(sh.local_worker_key), ''), 'default') = 'default')
                          )
                    ),
                    'salary_histories', COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'client_uuid', sh.client_uuid,
                                'monthly_salary', sh.monthly_salary,
                                'daily_rate', sh.daily_rate,
                                'effective_start_date', sh.effective_start_date,
                                'note', COALESCE(sh.note, '')
                            ) ORDER BY sh.effective_start_date DESC
                        )
                        FROM public.worker_salary_histories sh
                        WHERE sh.user_id = w.user_id
                          AND COALESCE(sh.is_deleted, false) = false
                          AND (
                              sh.local_worker_key = w.local_worker_key
                              OR (COALESCE(NULLIF(trim(w.local_worker_key), ''), 'default') = 'default' AND COALESCE(NULLIF(trim(sh.local_worker_key), ''), 'default') = 'default')
                          )
                    ), '[]'::jsonb),
                    'leaves_count', (
                        SELECT COUNT(*)::integer
                        FROM public.worker_leaves lv
                        WHERE lv.user_id = w.user_id
                          AND COALESCE(lv.is_deleted, false) = false
                          AND (
                              lv.local_worker_key = w.local_worker_key
                              OR (COALESCE(NULLIF(trim(w.local_worker_key), ''), 'default') = 'default' AND COALESCE(NULLIF(trim(lv.local_worker_key), ''), 'default') = 'default')
                          )
                    ),
                    'leaves', COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'client_uuid', lv.client_uuid,
                                'start_date', lv.start_date,
                                'end_date', lv.end_date,
                                'reason', COALESCE(lv.reason, '')
                            ) ORDER BY lv.start_date DESC
                        )
                        FROM public.worker_leaves lv
                        WHERE lv.user_id = w.user_id
                          AND COALESCE(lv.is_deleted, false) = false
                          AND (
                              lv.local_worker_key = w.local_worker_key
                              OR (COALESCE(NULLIF(trim(w.local_worker_key), ''), 'default') = 'default' AND COALESCE(NULLIF(trim(lv.local_worker_key), ''), 'default') = 'default')
                          )
                    ), '[]'::jsonb),
                    'piece_types_count', (
                        SELECT COUNT(*)::integer
                        FROM public.worker_piece_types pt
                        WHERE pt.user_id = w.user_id
                          AND COALESCE(pt.is_deleted, false) = false
                          AND (
                              pt.local_worker_key = w.local_worker_key
                              OR (COALESCE(NULLIF(trim(w.local_worker_key), ''), 'default') = 'default' AND COALESCE(NULLIF(trim(pt.local_worker_key), ''), 'default') = 'default')
                          )
                    ),
                    'piece_types', COALESCE((
                        SELECT jsonb_agg(
                            jsonb_build_object(
                                'client_uuid', pt.client_uuid,
                                'name', pt.name,
                                'unit_price', pt.unit_price
                            ) ORDER BY pt.created_at DESC
                        )
                        FROM public.worker_piece_types pt
                        WHERE pt.user_id = w.user_id
                          AND COALESCE(pt.is_deleted, false) = false
                          AND (
                              pt.local_worker_key = w.local_worker_key
                              OR (COALESCE(NULLIF(trim(w.local_worker_key), ''), 'default') = 'default' AND COALESCE(NULLIF(trim(pt.local_worker_key), ''), 'default') = 'default')
                          )
                    ), '[]'::jsonb)
                ) ORDER BY w.updated_at DESC
            )
            FROM public.worker_accounts w
            JOIN public.profiles p ON p.id = w.user_id
        ), '[]'::jsonb)
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_update_user_access(
    p_user_id uuid,
    p_account_status text,
    p_access_until timestamptz,
    p_trial_operations_limit integer,
    p_grace_days integer,
    p_admin_note text DEFAULT '',
    p_reason text DEFAULT 'تحديث إداري'
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_old public.profiles%ROWTYPE;
    v_new public.profiles%ROWTYPE;
    v_grace_until timestamptz;
BEGIN
    SELECT * INTO v_old FROM public.profiles WHERE id = p_user_id;
    IF v_old.id IS NULL THEN
        RAISE EXCEPTION 'User not found';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    v_grace_until := CASE
        WHEN COALESCE(p_grace_days, 0) > 0 THEN COALESCE(p_access_until, v_old.access_until) + (p_grace_days || ' days')::interval
        ELSE NULL
    END;

    UPDATE public.profiles
    SET account_status = COALESCE(NULLIF(p_account_status, ''), account_status),
        access_until = COALESCE(p_access_until, access_until),
        trial_ends_at = CASE WHEN p_account_status = 'TRIAL' THEN COALESCE(p_access_until, trial_ends_at) ELSE trial_ends_at END,
        trial_operations_limit = p_trial_operations_limit,
        grace_days = COALESCE(p_grace_days, grace_days),
        grace_until = v_grace_until,
        admin_note = COALESCE(p_admin_note, admin_note),
        updated_at = now()
    WHERE id = p_user_id
    RETURNING * INTO v_new;

    INSERT INTO public.admin_actions (admin_id, user_id, action_type, old_value, new_value, reason)
    VALUES (
        v_admin_uid,
        p_user_id,
        'UPDATE_USER_ACCESS',
        jsonb_build_object('status', v_old.account_status, 'access_until', v_old.access_until, 'ops_limit', v_old.trial_operations_limit, 'grace_days', v_old.grace_days),
        jsonb_build_object('status', v_new.account_status, 'access_until', v_new.access_until, 'ops_limit', v_new.trial_operations_limit, 'grace_days', v_new.grace_days),
        COALESCE(NULLIF(p_reason, ''), 'تحديث صلاحية الحساب')
    );

    INSERT INTO public.access_grants (user_id, grant_type, status, starts_at, expires_at, granted_by, reason)
    VALUES (
        p_user_id,
        CASE WHEN p_account_status = 'BLOCKED' THEN 'BLOCK' WHEN p_account_status = 'SUSPENDED' THEN 'SUSPENSION' ELSE 'ADMIN_EXTENSION' END,
        v_new.account_status,
        now(),
        v_new.access_until,
        v_admin_uid,
        COALESCE(NULLIF(p_reason, ''), 'تعديل من لوحة الإدارة')
    );

    RETURN jsonb_build_object('success', true, 'user_id', p_user_id);
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_manual_activate_subscription(
    p_user_id uuid,
    p_plan_id uuid,
    p_custom_days integer DEFAULT NULL,
    p_reason text DEFAULT 'تفعيل يدوي من الأدمن'
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_old public.profiles%ROWTYPE;
    v_plan public.subscription_plans%ROWTYPE;
    v_days integer;
    v_expires timestamptz;
    v_grace_until timestamptz;
BEGIN
    SELECT * INTO v_old FROM public.profiles WHERE id = p_user_id;
    IF v_old.id IS NULL THEN
        RAISE EXCEPTION 'User not found';
    END IF;

    IF p_plan_id IS NOT NULL THEN
        SELECT * INTO v_plan FROM public.subscription_plans WHERE id = p_plan_id;
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    v_days := COALESCE(p_custom_days, v_plan.duration_days, 30);
    v_expires := now() + (v_days || ' days')::interval;
    v_grace_until := CASE WHEN v_old.grace_days > 0 THEN v_expires + (v_old.grace_days || ' days')::interval ELSE NULL END;

    INSERT INTO public.subscriptions (user_id, plan_id, status, started_at, expires_at, grace_until, provider)
    VALUES (p_user_id, v_plan.id, 'ACTIVE', now(), v_expires, v_grace_until, 'ADMIN_MANUAL');

    UPDATE public.profiles
    SET account_status = 'ACTIVE',
        access_until = v_expires,
        grace_until = v_grace_until,
        account_tier = CASE
            WHEN v_plan.id IS NOT NULL THEN COALESCE(NULLIF(upper(trim(v_plan.account_tier)), ''), account_tier)
            ELSE account_tier
        END,
        max_workers = CASE
            WHEN v_plan.id IS NOT NULL AND upper(COALESCE(v_plan.account_tier, '')) = 'ENTERPRISE' THEN GREATEST(1, COALESCE(v_plan.max_workers, max_workers))
            WHEN v_plan.id IS NOT NULL AND upper(COALESCE(v_plan.account_tier, '')) = 'INDIVIDUAL' THEN GREATEST(1, COALESCE(v_plan.max_workers, 1))
            ELSE max_workers
        END,
        updated_at = now()
    WHERE id = p_user_id;

    INSERT INTO public.admin_actions (admin_id, user_id, action_type, old_value, new_value, reason)
    VALUES (
        v_admin_uid,
        p_user_id,
        'MANUAL_ACTIVATE_SUBSCRIPTION',
        jsonb_build_object('status', v_old.account_status, 'access_until', v_old.access_until),
        jsonb_build_object('status', 'ACTIVE', 'access_until', v_expires, 'days', v_days, 'plan_id', v_plan.id),
        COALESCE(NULLIF(p_reason, ''), 'تفعيل يدوي من الأدمن')
    );

    INSERT INTO public.access_grants (user_id, grant_type, status, starts_at, expires_at, granted_by, reason)
    VALUES (p_user_id, 'MANUAL_ACTIVATION', 'ACTIVE', now(), v_expires, v_admin_uid, COALESCE(p_reason, 'تفعيل يدوي'));

    RETURN jsonb_build_object('success', true, 'expires_at', v_expires);
END;
$$;

DROP FUNCTION IF EXISTS public.admin_manage_plan(uuid, text, text, text, text, numeric, text, integer, numeric, boolean);
DROP FUNCTION IF EXISTS public.admin_manage_plan(uuid, text, text, text, text, numeric, text, integer, numeric, boolean, text, text);

CREATE OR REPLACE FUNCTION public.admin_manage_plan(
    p_id uuid,
    p_code text,
    p_name text,
    p_description text,
    p_billing_period text,
    p_price numeric,
    p_currency text,
    p_duration_days integer,
    p_discount_percent numeric,
    p_is_active boolean,
    p_currency_name text DEFAULT NULL,
    p_currency_symbol text DEFAULT NULL,
    p_account_tier text DEFAULT 'INDIVIDUAL',
    p_max_workers integer DEFAULT 1,
    p_operations_limit integer DEFAULT NULL,
    p_features text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_plan_id uuid;
    v_clean_currency text := COALESCE(NULLIF(upper(trim(p_currency)), ''), 'YER');
    v_clean_price numeric(12, 2) := ROUND(COALESCE(p_price, 0), 2);
    v_clean_tier text := CASE WHEN upper(trim(COALESCE(p_account_tier, ''))) = 'ENTERPRISE' THEN 'ENTERPRISE' ELSE 'INDIVIDUAL' END;
    v_clean_max_workers integer := CASE WHEN upper(trim(COALESCE(p_account_tier, ''))) = 'ENTERPRISE' THEN GREATEST(1, COALESCE(p_max_workers, 1)) ELSE 1 END;
    v_meta record;
BEGIN
    IF v_clean_currency NOT IN ('YER', 'SAR', 'USD', 'AED', 'EGP', 'OMR', 'KWD', 'QAR', 'BHD', 'JOD', 'IQD', 'EUR') THEN
        RAISE EXCEPTION 'Unsupported currency code: %', v_clean_currency;
    END IF;
    IF v_clean_price < 0 THEN
        RAISE EXCEPTION 'Plan price cannot be negative';
    END IF;

    SELECT * INTO v_meta FROM public.resolve_currency_metadata(v_clean_currency, p_currency_name, p_currency_symbol);

    IF p_id IS NOT NULL THEN
        UPDATE public.subscription_plans
        SET name = trim(p_name),
            description = trim(COALESCE(p_description, '')),
            billing_period = upper(trim(p_billing_period)),
            price = v_clean_price,
            currency = v_meta.currency_code,
            currency_name = v_meta.currency_name,
            currency_symbol = v_meta.currency_symbol,
            duration_days = p_duration_days,
            discount_percent = COALESCE(p_discount_percent, 0),
            is_active = p_is_active,
            account_tier = v_clean_tier,
            max_workers = v_clean_max_workers,
            operations_limit = CASE WHEN p_operations_limit IS NOT NULL AND p_operations_limit > 0 THEN p_operations_limit ELSE NULL END,
            features = trim(COALESCE(p_features, '')),
            updated_at = now()
        WHERE id = p_id
        RETURNING id INTO v_plan_id;
    ELSE
        INSERT INTO public.subscription_plans (
            code, name, description, billing_period, price, currency, currency_name, currency_symbol,
            duration_days, discount_percent, is_active, account_tier, max_workers, operations_limit, features
        )
        VALUES (
            trim(p_code), trim(p_name), trim(COALESCE(p_description, '')), upper(trim(p_billing_period)),
            v_clean_price, v_meta.currency_code, v_meta.currency_name, v_meta.currency_symbol,
            p_duration_days, COALESCE(p_discount_percent, 0), p_is_active,
            v_clean_tier, v_clean_max_workers,
            CASE WHEN p_operations_limit IS NOT NULL AND p_operations_limit > 0 THEN p_operations_limit ELSE NULL END,
            trim(COALESCE(p_features, ''))
        )
        ON CONFLICT (code) DO UPDATE
        SET name = EXCLUDED.name,
            description = EXCLUDED.description,
            billing_period = EXCLUDED.billing_period,
            price = EXCLUDED.price,
            currency = EXCLUDED.currency,
            currency_name = EXCLUDED.currency_name,
            currency_symbol = EXCLUDED.currency_symbol,
            duration_days = EXCLUDED.duration_days,
            discount_percent = EXCLUDED.discount_percent,
            is_active = EXCLUDED.is_active,
            account_tier = EXCLUDED.account_tier,
            max_workers = EXCLUDED.max_workers,
            operations_limit = EXCLUDED.operations_limit,
            features = EXCLUDED.features,
            updated_at = now()
        RETURNING id INTO v_plan_id;
    END IF;

    INSERT INTO public.admin_actions (admin_id, user_id, action_type, new_value, reason)
    VALUES (
        v_admin_uid, NULL, 'MANAGE_PLAN',
        jsonb_build_object(
            'plan_id', v_plan_id,
            'name', p_name,
            'price', v_clean_price,
            'currency', v_meta.currency_code,
            'currency_name', v_meta.currency_name,
            'currency_symbol', v_meta.currency_symbol,
            'account_tier', v_clean_tier,
            'max_workers', v_clean_max_workers,
            'operations_limit', p_operations_limit
        ),
        'تحديث باقات الاشتراك'
    );

    RETURN jsonb_build_object(
        'success', true,
        'plan_id', v_plan_id,
        'currency', v_meta.currency_code,
        'currency_name', v_meta.currency_name,
        'currency_symbol', v_meta.currency_symbol,
        'price', v_clean_price,
        'account_tier', v_clean_tier,
        'max_workers', v_clean_max_workers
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

    -- Strictly creates PENDING_REVIEW; NEVER activates subscription until admin reviews!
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

CREATE OR REPLACE FUNCTION public.admin_review_payment(
    p_payment_id uuid,
    p_decision text,
    p_custom_days integer DEFAULT NULL,
    p_custom_expires_at timestamptz DEFAULT NULL,
    p_rejection_reason text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_payment public.payments%ROWTYPE;
    v_profile public.profiles%ROWTYPE;
    v_plan public.subscription_plans%ROWTYPE;
    v_days integer;
    v_start timestamptz := now();
    v_expires timestamptz;
    v_grace_until timestamptz;
    v_sub_id uuid;
    v_decision text := upper(trim(COALESCE(p_decision, '')));
BEGIN
    IF v_decision NOT IN ('APPROVE', 'REJECT') THEN
        RAISE EXCEPTION 'Invalid review decision: %', v_decision;
    END IF;

    -- Lock payment row exclusively to guarantee idempotent single review
    SELECT * INTO v_payment FROM public.payments WHERE id = p_payment_id FOR UPDATE;
    IF v_payment.id IS NULL THEN
        RAISE EXCEPTION 'Payment not found';
    END IF;

    IF v_payment.status NOT IN ('PENDING', 'PENDING_REVIEW') THEN
        RAISE EXCEPTION 'Payment has already been finalized with status: %', v_payment.status;
    END IF;

    SELECT * INTO v_profile FROM public.profiles WHERE id = v_payment.user_id FOR UPDATE;
    IF v_payment.plan_id IS NOT NULL THEN
        SELECT * INTO v_plan FROM public.subscription_plans WHERE id = v_payment.plan_id;
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF v_decision = 'APPROVE' THEN
        v_days := COALESCE(
            p_custom_days,
            v_plan.duration_days,
            CASE WHEN upper(v_payment.billing_period) = 'YEARLY' THEN 365 ELSE 30 END
        );
        v_start := CASE
            WHEN v_profile.account_status = 'ACTIVE' AND v_profile.access_until > now() THEN v_profile.access_until
            ELSE now()
        END;
        v_expires := COALESCE(p_custom_expires_at, v_start + (v_days || ' days')::interval);
        v_grace_until := CASE WHEN v_profile.grace_days > 0 THEN v_expires + (v_profile.grace_days || ' days')::interval ELSE NULL END;

        INSERT INTO public.subscriptions (
            user_id, plan_id, status, started_at, expires_at, grace_until, provider
        )
        VALUES (
            v_profile.id, v_plan.id, 'ACTIVE', now(), v_expires, v_grace_until, 'MANUAL_TRANSFER'
        )
        RETURNING id INTO v_sub_id;

        UPDATE public.payments
        SET status = 'APPROVED',
            subscription_id = v_sub_id,
            paid_at = now(),
            reviewed_by = v_admin_uid,
            reviewed_at = now(),
            admin_rejection_reason = ''
        WHERE id = v_payment.id AND status IN ('PENDING', 'PENDING_REVIEW');

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Payment status changed concurrently during approval';
        END IF;

        UPDATE public.profiles
        SET account_status = 'ACTIVE',
            access_until = v_expires,
            grace_until = v_grace_until,
            account_tier = CASE
                WHEN v_plan.id IS NOT NULL THEN COALESCE(NULLIF(upper(trim(v_plan.account_tier)), ''), account_tier)
                ELSE account_tier
            END,
            max_workers = CASE
                WHEN v_plan.id IS NOT NULL AND upper(COALESCE(v_plan.account_tier, '')) = 'ENTERPRISE' THEN GREATEST(1, COALESCE(v_plan.max_workers, max_workers))
                WHEN v_plan.id IS NOT NULL AND upper(COALESCE(v_plan.account_tier, '')) = 'INDIVIDUAL' THEN GREATEST(1, COALESCE(v_plan.max_workers, 1))
                ELSE max_workers
            END,
            updated_at = now()
        WHERE id = v_profile.id;

        INSERT INTO public.access_grants (user_id, grant_type, status, starts_at, expires_at, granted_by, reason)
        VALUES (
            v_profile.id, 'MANUAL_ACTIVATION', 'ACTIVE', now(), v_expires, v_admin_uid,
            'موافقة الأدمن على إيصال الدفع #' || COALESCE(NULLIF(v_payment.transfer_reference, ''), v_payment.id::text)
        );

        INSERT INTO public.admin_actions (admin_id, user_id, action_type, old_value, new_value, reason)
        VALUES (
            v_admin_uid,
            v_profile.id,
            'APPROVE_PAYMENT',
            jsonb_build_object('payment_status', v_payment.status, 'account_status', v_profile.account_status),
            jsonb_build_object('payment_status', 'APPROVED', 'account_status', 'ACTIVE', 'started_at', v_start, 'expires_at', v_expires, 'billing_period', v_payment.billing_period),
            'موافقة على حوالة رقم: ' || COALESCE(NULLIF(v_payment.transfer_reference, ''), 'بدون رقم')
        );

        RETURN jsonb_build_object('success', true, 'status', 'APPROVED', 'expires_at', v_expires);
    ELSE
        UPDATE public.payments
        SET status = 'REJECTED',
            admin_rejection_reason = COALESCE(NULLIF(trim(p_rejection_reason), ''), 'لم يتم تأكيد وصول الحوالة'),
            failure_reason = COALESCE(NULLIF(trim(p_rejection_reason), ''), 'لم يتم تأكيد وصول الحوالة'),
            reviewed_by = v_admin_uid,
            reviewed_at = now()
        WHERE id = v_payment.id AND status IN ('PENDING', 'PENDING_REVIEW');

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Payment status changed concurrently during rejection';
        END IF;

        INSERT INTO public.admin_actions (admin_id, user_id, action_type, old_value, new_value, reason)
        VALUES (
            v_admin_uid,
            v_profile.id,
            'REJECT_PAYMENT',
            jsonb_build_object('payment_status', v_payment.status),
            jsonb_build_object('payment_status', 'REJECTED'),
            COALESCE(NULLIF(trim(p_rejection_reason), ''), 'رفض إيصال الدفع')
        );

        RETURN jsonb_build_object('success', true, 'status', 'REJECTED');
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_update_trial_config(
    p_trial_mode text,
    p_default_trial_days integer,
    p_default_operations_limit integer,
    p_start_trigger text,
    p_default_grace_days integer,
    p_support_contact text,
    p_admin_whatsapp_number text DEFAULT '967778383570',
    p_transfer_instructions text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_clean_wa text := regexp_replace(COALESCE(p_admin_whatsapp_number, ''), '[^0-9]', '', 'g');
BEGIN
    UPDATE public.trial_config
    SET trial_mode = p_trial_mode,
        default_trial_days = p_default_trial_days,
        default_operations_limit = p_default_operations_limit,
        start_trigger = p_start_trigger,
        default_grace_days = p_default_grace_days,
        support_contact = COALESCE(p_support_contact, ''),
        admin_whatsapp_number = COALESCE(NULLIF(v_clean_wa, ''), admin_whatsapp_number),
        transfer_instructions = CASE WHEN length(trim(COALESCE(p_transfer_instructions, ''))) > 0 THEN p_transfer_instructions ELSE transfer_instructions END,
        updated_at = now()
    WHERE id = 1;

    INSERT INTO public.admin_actions (admin_id, user_id, action_type, new_value, reason)
    VALUES (
        v_admin_uid, NULL, 'UPDATE_TRIAL_CONFIG',
        jsonb_build_object('trial_mode', p_trial_mode, 'days', p_default_trial_days, 'ops_limit', p_default_operations_limit, 'grace_days', p_default_grace_days, 'whatsapp', v_clean_wa),
        'تحديث سياسة الفترة التجريبية وبيانات الدفع'
    );

    RETURN jsonb_build_object('success', true);
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_set_worker_suspended(
    p_worker_account_id uuid,
    p_suspend boolean,
    p_reason text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_worker public.worker_accounts%ROWTYPE;
    v_suspend boolean := COALESCE(p_suspend, false);
    v_reason text := COALESCE(NULLIF(trim(p_reason), ''), CASE WHEN COALESCE(p_suspend, false) THEN 'إيقاف مؤقت للعامل من لوحة الإدارة' ELSE 'إلغاء إيقاف العامل' END);
BEGIN
    SELECT * INTO v_worker FROM public.worker_accounts WHERE id = p_worker_account_id FOR UPDATE;
    IF v_worker.id IS NULL THEN
        RAISE EXCEPTION 'Worker account not found';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    UPDATE public.worker_accounts
    SET is_suspended = v_suspend,
        suspended_reason = CASE WHEN v_suspend THEN v_reason ELSE '' END,
        suspended_at = CASE WHEN v_suspend THEN now() ELSE NULL END,
        updated_at = now()
    WHERE id = p_worker_account_id;

    INSERT INTO public.admin_actions (admin_id, user_id, action_type, old_value, new_value, reason)
    VALUES (
        v_admin_uid,
        v_worker.user_id,
        CASE WHEN v_suspend THEN 'SUSPEND_WORKER' ELSE 'UNSUSPEND_WORKER' END,
        jsonb_build_object('worker_account_id', v_worker.id, 'employee_name', v_worker.employee_name, 'is_suspended', v_worker.is_suspended),
        jsonb_build_object('worker_account_id', v_worker.id, 'employee_name', v_worker.employee_name, 'is_suspended', v_suspend),
        v_reason
    );

    RETURN jsonb_build_object(
        'success', true,
        'worker_account_id', v_worker.id,
        'is_suspended', v_suspend
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.admin_update_user_tier(
    p_user_id uuid,
    p_account_tier text,
    p_max_workers integer DEFAULT 1,
    p_reason text DEFAULT 'تحديث نوع الحساب وحد العمال'
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_old public.profiles%ROWTYPE;
    v_tier text := CASE WHEN upper(trim(COALESCE(p_account_tier, ''))) = 'ENTERPRISE' THEN 'ENTERPRISE' ELSE 'INDIVIDUAL' END;
    v_limit integer := CASE WHEN upper(trim(COALESCE(p_account_tier, ''))) = 'ENTERPRISE' THEN GREATEST(1, COALESCE(p_max_workers, 1)) ELSE 1 END;
    v_reason text := COALESCE(NULLIF(trim(p_reason), ''), 'تحديث نوع الحساب وحد العمال');
BEGIN
    SELECT * INTO v_old FROM public.profiles WHERE id = p_user_id FOR UPDATE;
    IF v_old.id IS NULL THEN
        RAISE EXCEPTION 'User not found';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    UPDATE public.profiles
    SET account_tier = v_tier,
        max_workers = v_limit,
        updated_at = now()
    WHERE id = p_user_id;

    INSERT INTO public.admin_actions (admin_id, user_id, action_type, old_value, new_value, reason)
    VALUES (
        v_admin_uid,
        p_user_id,
        'UPDATE_USER_TIER',
        jsonb_build_object('account_tier', v_old.account_tier, 'max_workers', v_old.max_workers),
        jsonb_build_object('account_tier', v_tier, 'max_workers', v_limit),
        v_reason
    );

    RETURN jsonb_build_object(
        'success', true,
        'user_id', p_user_id,
        'account_tier', v_tier,
        'max_workers', v_limit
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
    SELECT u.email, u.phone, u.email_confirmed_at, u.phone_confirmed_at, COALESCE(u.is_anonymous, false)
    INTO v_auth_email, v_auth_phone, v_email_confirmed, v_phone_confirmed, v_is_anon
    FROM auth.users u WHERE u.id = v_auth_uid LIMIT 1;

    IF v_is_anon THEN
        RAISE EXCEPTION 'Cannot link phone to anonymous session';
    END IF;
    v_phone_digits := public.extract_verified_auth_phone_digits(v_auth_phone, v_auth_email, v_phone_confirmed, v_email_confirmed, v_is_anon);
    IF length(v_phone_digits) = 0 THEN
        RAISE EXCEPTION 'No confirmed phone identity found on current user';
    END IF;
    v_formatted_phone := '+' || v_phone_digits;

    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);
    UPDATE public.profiles SET phone = v_formatted_phone, updated_at = now() WHERE id = v_profile.id RETURNING * INTO v_profile;
    INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
    VALUES (v_auth_uid, v_profile.id, 'PHONE', v_formatted_phone)
    ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id, verified_contact = EXCLUDED.verified_contact;
    RETURN public.build_account_status_payload(v_profile);
END;
$$;

CREATE OR REPLACE FUNCTION public.create_phone_link_challenge(p_phone text)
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
    IF v_auth_uid IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
    IF length(v_digits) < 9 THEN RAISE EXCEPTION 'Invalid phone number'; END IF;
    SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    IF v_profile.id IS NULL THEN RAISE EXCEPTION 'Profile not found'; END IF;
    DELETE FROM public.profile_link_challenges WHERE expires_at < now() OR consumed_at IS NOT NULL;
    INSERT INTO public.profile_link_challenges (challenge_secret, target_profile_id, target_phone_digits, created_by_auth_uid)
    VALUES (v_secret, v_profile.id, v_digits, v_auth_uid);
    RETURN jsonb_build_object('challenge_secret', v_secret::text, 'target_profile_id', v_profile.id::text, 'target_phone_digits', v_digits);
END;
$$;

CREATE OR REPLACE FUNCTION public.complete_phone_link_challenge(p_challenge_secret uuid)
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
    IF v_auth_uid IS NULL THEN RAISE EXCEPTION 'Authentication required'; END IF;
    SELECT * INTO v_challenge FROM public.profile_link_challenges
    WHERE challenge_secret = p_challenge_secret AND consumed_at IS NULL AND expires_at >= now() FOR UPDATE;
    IF v_challenge.id IS NULL THEN RAISE EXCEPTION 'Invalid or expired link challenge'; END IF;

    SELECT u.email, u.phone, u.email_confirmed_at, u.phone_confirmed_at, COALESCE(u.is_anonymous, false)
    INTO v_auth_email, v_auth_phone, v_email_confirmed, v_phone_confirmed, v_is_anon
    FROM auth.users u WHERE u.id = v_auth_uid LIMIT 1;

    v_verified_digits := public.extract_verified_auth_phone_digits(v_auth_phone, v_auth_email, v_phone_confirmed, v_email_confirmed, v_is_anon);
    IF length(v_verified_digits) = 0 OR v_verified_digits <> v_challenge.target_phone_digits THEN
        RAISE EXCEPTION 'Confirmed phone does not match challenge phone';
    END IF;

    SELECT * INTO v_target_profile FROM public.profiles WHERE id = v_challenge.target_profile_id FOR UPDATE;
    IF v_target_profile.id IS NULL THEN RAISE EXCEPTION 'Target profile not found'; END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);
    SELECT * INTO v_dup_profile FROM public.profiles WHERE auth_user_id = v_auth_uid AND id <> v_target_profile.id LIMIT 1;
    IF v_dup_profile.id IS NOT NULL THEN
        UPDATE public.profiles SET auth_user_id = NULL WHERE id = v_dup_profile.id;
        UPDATE public.devices SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.install_events SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.sync_events SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.access_grants SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.payments SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.subscriptions SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.admin_actions SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.worker_transactions SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.worker_salary_histories SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.worker_leaves SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.worker_piece_types SET user_id = v_target_profile.id WHERE user_id = v_dup_profile.id;
        UPDATE public.profile_auth_identities SET profile_id = v_target_profile.id WHERE profile_id = v_dup_profile.id;
        DELETE FROM public.profiles WHERE id = v_dup_profile.id;
    END IF;

    INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
    VALUES (v_auth_uid, v_target_profile.id, 'PHONE', '+' || v_verified_digits)
    ON CONFLICT (auth_user_id) DO UPDATE SET profile_id = EXCLUDED.profile_id, identity_type = EXCLUDED.identity_type, verified_contact = EXCLUDED.verified_contact;

    UPDATE public.profiles SET phone = '+' || v_verified_digits, updated_at = now() WHERE id = v_target_profile.id RETURNING * INTO v_target_profile;
    UPDATE public.profile_link_challenges SET consumed_at = now() WHERE id = v_challenge.id;
    RETURN public.build_account_status_payload(v_target_profile);
END;
$$;

-- ----------------------------------------------------------------------------
-- 9. Private Cloud Backup Storage Bucket & Owner-Only RLS (48h Backups)
-- ----------------------------------------------------------------------------

INSERT INTO storage.buckets (id, name, public)
VALUES ('worker-backups', 'worker-backups', false)
ON CONFLICT (id) DO UPDATE SET public = false;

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

-- Explicitly restrict apply_verified_payment strictly to service_role (never PUBLIC / anon / authenticated)
REVOKE ALL ON FUNCTION public.apply_verified_payment(uuid, text, text, numeric, text, jsonb, text) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.apply_verified_payment(uuid, text, text, numeric, text, jsonb, text) TO service_role;

GRANT EXECUTE ON FUNCTION public.is_current_admin() TO authenticated;
GRANT EXECUTE ON FUNCTION public.pull_user_cloud_data() TO authenticated;
GRANT EXECUTE ON FUNCTION public.create_checkout_payment(uuid, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.submit_manual_payment_request(uuid, uuid, text, text, text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_review_payment(uuid, text, integer, timestamptz, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_get_dashboard_snapshot(integer, integer, integer, integer) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_update_user_access(uuid, text, timestamptz, integer, integer, text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_manual_activate_subscription(uuid, uuid, integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_manage_plan(uuid, text, text, text, text, numeric, text, integer, numeric, boolean, text, text, text, integer, integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_update_trial_config(text, integer, integer, text, integer, text, text, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_set_worker_suspended(uuid, boolean, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.admin_update_user_tier(uuid, text, integer, text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.record_cloud_backup_metadata(text, text, text, bigint, timestamptz) TO authenticated;
GRANT EXECUTE ON FUNCTION public.link_current_auth_phone_identity() TO authenticated;
GRANT EXECUTE ON FUNCTION public.create_phone_link_challenge(text) TO authenticated;
GRANT EXECUTE ON FUNCTION public.complete_phone_link_challenge(uuid) TO authenticated;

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
            COALESCE(NULLIF(trim(u.raw_user_meta_data->>'display_name'), ''), NULLIF(trim(u.raw_user_meta_data->>'full_name'), ''), '')
        INTO v_auth_email, v_auth_phone, v_meta_name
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
