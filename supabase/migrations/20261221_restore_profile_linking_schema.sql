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
--   إضافةً إلى التبعيات اللازمة لتشغيلها دون أخطاء.
--
-- توافق مع البنية الحية لقاعدة Supabase (تحديثات المراجعة):
--   1. public.trial_config.id: يحافظ على النوع الفعلي الحالي (boolean في القاعدة الحية،
--      ومتوافق أيضاً إذا كان integer في بيئة أخرى). لا يستخدم WHERE id = 1 ولا VALUES (1, ...).
--   2. public.subscription_plans.features: يحافظ على النوع الفعلي الحالي (jsonb في القاعدة الحية،
--      ومتوافق أيضاً مع text). دالة build_account_status_payload تتعامل معه عبر to_jsonb(sp)->'features'
--      وتحوله إلى نص نظيف مفصول بـ ' • ' متوافق مع تطبيق Android (بدلاً من COALESCE(sp.features, '')).
--   3. يضيف فقط الأعمدة الناقصة عبر ALTER TABLE ... ADD COLUMN IF NOT EXISTS لجميع الجداول
--      دون الاعتماد على CREATE TABLE IF NOT EXISTS وحده، ودون تغيير نوع أي عمود موجود.
--   4. يزيل أي سياسات RLS قديمة/واسعة غير معتمدة على الجداول المحمية (عبر pg_policies)
--      ويضبط صلاحيات الجدول والدوال بأقل امتياز لازم.
--   5. Non-destructive بالكامل: لا يحتوي على DROP TABLE أو DELETE FROM أو TRUNCATE،
--      ولا يعدّل مدد التجربة أو أسعار الباقات أو صلاحيات الأدمن أو بيانات الحسابات القائمة.
--   6. لا يعدّل نظام Google OAuth أو OTP أو المفاتيح.
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ----------------------------------------------------------------------------
-- 1. الجداول الأساسية والأعمدة اللازمة (دون تغيير أنواع الأعمدة الحالية أو حذف بيانات)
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

-- ضمان وجود كافة الأعمدة المستخدمة في الدوال حتى لو كان جدول profiles أقدم من schema_phase1
ALTER TABLE public.profiles
    ADD COLUMN IF NOT EXISTS auth_user_id uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS local_user_id uuid,
    ADD COLUMN IF NOT EXISTS display_name text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS phone text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS email text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS account_status text NOT NULL DEFAULT 'TRIAL',
    ADD COLUMN IF NOT EXISTS trial_started_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS access_until timestamptz NOT NULL DEFAULT (now() + interval '30 days'),
    ADD COLUMN IF NOT EXISTS app_version text NOT NULL DEFAULT '1.3.1',
    ADD COLUMN IF NOT EXISTS first_sync_at timestamptz,
    ADD COLUMN IF NOT EXISTS last_sync_at timestamptz,
    ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT now(),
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

-- تعبئة القيم المفقودة (NULL فقط) دون تعديل أي بيانات أو صلاحيات أو مدد تجربة قائمة
DO $$
BEGIN
    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF EXISTS (SELECT 1 FROM public.profiles WHERE trial_ends_at IS NULL OR first_active_at IS NULL) THEN
        UPDATE public.profiles
        SET trial_ends_at = COALESCE(trial_ends_at, access_until),
            first_active_at = COALESCE(first_active_at, trial_started_at)
        WHERE trial_ends_at IS NULL OR first_active_at IS NULL;
    END IF;

    IF EXISTS (SELECT 1 FROM public.profiles WHERE account_tier IS NULL OR max_workers IS NULL) THEN
        UPDATE public.profiles
        SET account_tier = COALESCE(account_tier, 'INDIVIDUAL'),
            max_workers = COALESCE(max_workers, 1)
        WHERE account_tier IS NULL OR max_workers IS NULL;
    END IF;

    -- ضمان وجود قيد/فهرس فريد على profiles.auth_user_id اللازم لـ ON CONFLICT (auth_user_id)
    IF NOT EXISTS (
        SELECT 1
        FROM pg_index i
        JOIN pg_class t ON t.oid = i.indrelid
        JOIN pg_namespace n ON n.oid = t.relnamespace
        JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = ANY(i.indkey)
        WHERE n.nspname = 'public'
          AND t.relname = 'profiles'
          AND i.indisunique
          AND array_length(i.indkey, 1) = 1
          AND a.attname = 'auth_user_id'
    ) THEN
        IF NOT EXISTS (
            SELECT 1 FROM public.profiles
            WHERE auth_user_id IS NOT NULL
            GROUP BY auth_user_id
            HAVING count(*) > 1
        ) THEN
            CREATE UNIQUE INDEX IF NOT EXISTS uq_profiles_auth_user_id ON public.profiles(auth_user_id);
        ELSE
            RAISE NOTICE 'Skipped uq_profiles_auth_user_id: duplicate non-null auth_user_id rows exist in public.profiles';
        END IF;
    END IF;

    -- تحديث القيود بأمان فقط إذا كانت جميع الصفوف القائمة مطابقة للقيم المسموحة
    IF NOT EXISTS (
        SELECT 1 FROM public.profiles
        WHERE account_tier::text NOT IN ('INDIVIDUAL', 'ENTERPRISE')
    ) THEN
        ALTER TABLE public.profiles DROP CONSTRAINT IF EXISTS profiles_account_tier_check;
        ALTER TABLE public.profiles
            ADD CONSTRAINT profiles_account_tier_check
            CHECK (account_tier IN ('INDIVIDUAL', 'ENTERPRISE'));
    ELSE
        RAISE NOTICE 'Skipped profiles_account_tier_check update to preserve existing legacy values';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.profiles
        WHERE account_status::text NOT IN (
            'TRIAL', 'ACTIVE', 'EXPIRED', 'SUSPENDED', 'BLOCKED', 'PENDING_PAYMENT', 'GRACE_PERIOD'
        )
    ) THEN
        ALTER TABLE public.profiles DROP CONSTRAINT IF EXISTS profiles_account_status_check;
        ALTER TABLE public.profiles
            ADD CONSTRAINT profiles_account_status_check
            CHECK (account_status IN (
                'TRIAL', 'ACTIVE', 'EXPIRED', 'SUSPENDED', 'BLOCKED', 'PENDING_PAYMENT', 'GRACE_PERIOD'
            ));
    ELSE
        RAISE NOTICE 'Skipped profiles_account_status_check update to preserve existing legacy values';
    END IF;
END;
$$;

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

ALTER TABLE public.access_grants
    ADD COLUMN IF NOT EXISTS user_id uuid REFERENCES public.profiles(id) ON DELETE CASCADE,
    ADD COLUMN IF NOT EXISTS grant_type text NOT NULL DEFAULT 'INITIAL_TRIAL',
    ADD COLUMN IF NOT EXISTS status text NOT NULL DEFAULT 'TRIAL',
    ADD COLUMN IF NOT EXISTS starts_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS expires_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS granted_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS reason text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now();

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM public.access_grants
        WHERE grant_type::text NOT IN (
            'INITIAL_TRIAL', 'ADMIN_EXTENSION', 'SUBSCRIPTION', 'REACTIVATION',
            'SUSPENSION', 'BLOCK', 'GRACE_PERIOD', 'MANUAL_ACTIVATION'
        )
    ) THEN
        ALTER TABLE public.access_grants DROP CONSTRAINT IF EXISTS access_grants_grant_type_check;
        ALTER TABLE public.access_grants
            ADD CONSTRAINT access_grants_grant_type_check
            CHECK (grant_type IN (
                'INITIAL_TRIAL', 'ADMIN_EXTENSION', 'SUBSCRIPTION', 'REACTIVATION',
                'SUSPENSION', 'BLOCK', 'GRACE_PERIOD', 'MANUAL_ACTIVATION'
            ));
    ELSE
        RAISE NOTICE 'Skipped access_grants_grant_type_check update to preserve existing legacy values';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.access_grants
        WHERE status::text NOT IN (
            'TRIAL', 'ACTIVE', 'EXPIRED', 'SUSPENDED', 'BLOCKED', 'PENDING_PAYMENT', 'GRACE_PERIOD'
        )
    ) THEN
        ALTER TABLE public.access_grants DROP CONSTRAINT IF EXISTS access_grants_status_check;
        ALTER TABLE public.access_grants
            ADD CONSTRAINT access_grants_status_check
            CHECK (status IN (
                'TRIAL', 'ACTIVE', 'EXPIRED', 'SUSPENDED', 'BLOCKED', 'PENDING_PAYMENT', 'GRACE_PERIOD'
            ));
    ELSE
        RAISE NOTICE 'Skipped access_grants_status_check update to preserve existing legacy values';
    END IF;
END;
$$;

-- جدول trial_config: متوافق مع النوع الفعلي الحالي للعمود id (boolean في القاعدة الحية)
CREATE TABLE IF NOT EXISTS public.trial_config (
    id boolean PRIMARY KEY DEFAULT true CHECK (id = true),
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

-- إضافة أي عمود ناقص فقط دون المساس بنوع العمود id أو أي عمود أو صف قائم
ALTER TABLE public.trial_config
    ADD COLUMN IF NOT EXISTS trial_mode text NOT NULL DEFAULT 'BOTH_FIRST_EXPIRES',
    ADD COLUMN IF NOT EXISTS default_trial_days integer NOT NULL DEFAULT 30,
    ADD COLUMN IF NOT EXISTS default_operations_limit integer NOT NULL DEFAULT 150,
    ADD COLUMN IF NOT EXISTS start_trigger text NOT NULL DEFAULT 'REGISTRATION',
    ADD COLUMN IF NOT EXISTS default_grace_days integer NOT NULL DEFAULT 3,
    ADD COLUMN IF NOT EXISTS require_card_upfront boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS support_contact text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS admin_whatsapp_number text NOT NULL DEFAULT '967778383570',
    ADD COLUMN IF NOT EXISTS transfer_instructions text NOT NULL DEFAULT 'التحويل البنكي / الحوالة: يرجى التحويل وإرسال صورة إيصال الدفع عبر واتساب لإتمام التفعيل بعد مراجعة الأدمن.',
    ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT now();

-- إدخال صف افتراضي فقط إذا كان الجدول فارغاً تماماً، وبقيمة id مطابقة لنوع العمود الحقيقي
DO $$
DECLARE
    v_id_type text;
    v_has_row boolean;
BEGIN
    SELECT EXISTS (SELECT 1 FROM public.trial_config) INTO v_has_row;
    IF v_has_row THEN
        RETURN;
    END IF;

    SELECT c.data_type INTO v_id_type
    FROM information_schema.columns c
    WHERE c.table_schema = 'public'
      AND c.table_name = 'trial_config'
      AND c.column_name = 'id';

    IF v_id_type = 'boolean' THEN
        EXECUTE '
            INSERT INTO public.trial_config (
                id, trial_mode, default_trial_days, default_operations_limit,
                start_trigger, default_grace_days, require_card_upfront, admin_whatsapp_number
            )
            VALUES (true, ''BOTH_FIRST_EXPIRES'', 30, 150, ''REGISTRATION'', 3, false, ''967778383570'')
            ON CONFLICT (id) DO NOTHING
        ';
    ELSIF v_id_type IN ('integer', 'smallint', 'bigint') THEN
        EXECUTE '
            INSERT INTO public.trial_config (
                id, trial_mode, default_trial_days, default_operations_limit,
                start_trigger, default_grace_days, require_card_upfront, admin_whatsapp_number
            )
            VALUES (1, ''BOTH_FIRST_EXPIRES'', 30, 150, ''REGISTRATION'', 3, false, ''967778383570'')
            ON CONFLICT (id) DO NOTHING
        ';
    ELSE
        EXECUTE '
            INSERT INTO public.trial_config (
                trial_mode, default_trial_days, default_operations_limit,
                start_trigger, default_grace_days, require_card_upfront, admin_whatsapp_number
            )
            VALUES (''BOTH_FIRST_EXPIRES'', 30, 150, ''REGISTRATION'', 3, false, ''967778383570'')
        ';
    END IF;
END;
$$;

-- جدول subscription_plans: يحافظ على العمود features بنوع jsonb كما في القاعدة الحية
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
    features jsonb NOT NULL DEFAULT '[]'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- إضافة أي عمود ناقص فقط دون المساس بنوع العمود features (jsonb أو text) أو أي أسعار/بيانات قائمة
ALTER TABLE public.subscription_plans
    ADD COLUMN IF NOT EXISTS code text,
    ADD COLUMN IF NOT EXISTS name text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS description text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS billing_period text NOT NULL DEFAULT 'MONTHLY',
    ADD COLUMN IF NOT EXISTS price numeric(12, 2) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS currency text NOT NULL DEFAULT 'YER',
    ADD COLUMN IF NOT EXISTS currency_name text NOT NULL DEFAULT 'ريال يمني',
    ADD COLUMN IF NOT EXISTS currency_symbol text NOT NULL DEFAULT 'ر.ي',
    ADD COLUMN IF NOT EXISTS duration_days integer NOT NULL DEFAULT 30,
    ADD COLUMN IF NOT EXISTS discount_percent numeric(5, 2) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS is_active boolean NOT NULL DEFAULT true,
    ADD COLUMN IF NOT EXISTS sort_order integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS account_tier text NOT NULL DEFAULT 'INDIVIDUAL',
    ADD COLUMN IF NOT EXISTS max_workers integer NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS operations_limit integer,
    ADD COLUMN IF NOT EXISTS features jsonb NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT now();

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM public.subscription_plans
        WHERE account_tier IS NOT NULL
          AND account_tier::text NOT IN ('INDIVIDUAL', 'ENTERPRISE')
    ) THEN
        ALTER TABLE public.subscription_plans DROP CONSTRAINT IF EXISTS subscription_plans_account_tier_check;
        ALTER TABLE public.subscription_plans
            ADD CONSTRAINT subscription_plans_account_tier_check
            CHECK (account_tier IN ('INDIVIDUAL', 'ENTERPRISE'));
    ELSE
        RAISE NOTICE 'Skipped subscription_plans_account_tier_check update to preserve existing legacy values';
    END IF;
END;
$$;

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

ALTER TABLE public.subscriptions
    ADD COLUMN IF NOT EXISTS user_id uuid REFERENCES public.profiles(id) ON DELETE CASCADE,
    ADD COLUMN IF NOT EXISTS plan_id uuid REFERENCES public.subscription_plans(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS status text NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN IF NOT EXISTS started_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS expires_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS grace_until timestamptz,
    ADD COLUMN IF NOT EXISTS auto_renew boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS provider text NOT NULL DEFAULT 'STRIPE',
    ADD COLUMN IF NOT EXISTS provider_subscription_id text,
    ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT now();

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
    ADD COLUMN IF NOT EXISTS client_uuid uuid,
    ADD COLUMN IF NOT EXISTS user_id uuid REFERENCES public.profiles(id) ON DELETE CASCADE,
    ADD COLUMN IF NOT EXISTS subscription_id uuid REFERENCES public.subscriptions(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS plan_id uuid REFERENCES public.subscription_plans(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS plan_name text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS billing_period text NOT NULL DEFAULT 'MONTHLY',
    ADD COLUMN IF NOT EXISTS amount numeric(12, 2) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS currency text NOT NULL DEFAULT 'YER',
    ADD COLUMN IF NOT EXISTS currency_name text NOT NULL DEFAULT 'ريال يمني',
    ADD COLUMN IF NOT EXISTS currency_symbol text NOT NULL DEFAULT 'ر.ي',
    ADD COLUMN IF NOT EXISTS status text NOT NULL DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS provider text NOT NULL DEFAULT 'MANUAL_TRANSFER',
    ADD COLUMN IF NOT EXISTS provider_payment_id text,
    ADD COLUMN IF NOT EXISTS transfer_reference text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS user_note text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS admin_rejection_reason text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS reviewed_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS reviewed_at timestamptz,
    ADD COLUMN IF NOT EXISTS checkout_url text,
    ADD COLUMN IF NOT EXISTS paid_at timestamptz,
    ADD COLUMN IF NOT EXISTS failure_reason text,
    ADD COLUMN IF NOT EXISTS raw_reference jsonb NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now();

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM public.payments
        WHERE status::text NOT IN (
            'PENDING', 'PENDING_REVIEW', 'APPROVED', 'REJECTED', 'PAID',
            'FAILED', 'REFUNDED', 'CANCELLED', 'EXPIRED'
        )
    ) THEN
        ALTER TABLE public.payments DROP CONSTRAINT IF EXISTS payments_status_check;
        ALTER TABLE public.payments
            ADD CONSTRAINT payments_status_check
            CHECK (status IN (
                'PENDING', 'PENDING_REVIEW', 'APPROVED', 'REJECTED', 'PAID',
                'FAILED', 'REFUNDED', 'CANCELLED', 'EXPIRED'
            ));
    ELSE
        RAISE NOTICE 'Skipped payments_status_check update to preserve existing legacy values';
    END IF;
END;
$$;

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

ALTER TABLE public.profile_auth_identities
    ADD COLUMN IF NOT EXISTS identity_type text NOT NULL DEFAULT 'PRIMARY',
    ADD COLUMN IF NOT EXISTS verified_contact text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now();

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

ALTER TABLE public.profile_link_challenges
    ADD COLUMN IF NOT EXISTS challenge_secret uuid DEFAULT gen_random_uuid(),
    ADD COLUMN IF NOT EXISTS target_profile_id uuid REFERENCES public.profiles(id) ON DELETE CASCADE,
    ADD COLUMN IF NOT EXISTS target_phone_digits text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS created_by_auth_uid uuid,
    ADD COLUMN IF NOT EXISTS expires_at timestamptz NOT NULL DEFAULT (now() + interval '15 minutes'),
    ADD COLUMN IF NOT EXISTS consumed_at timestamptz,
    ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now();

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
    v_status text := COALESCE(p_profile.account_status::text, 'TRIAL');
    v_trial_end timestamptz := COALESCE(p_profile.trial_ends_at, p_profile.access_until);
    v_grace_days integer := GREATEST(0, COALESCE(p_profile.grace_days::integer, 0));
    v_grace_end timestamptz := COALESCE(
        p_profile.grace_until,
        CASE WHEN v_grace_days > 0 THEN COALESCE(p_profile.access_until, v_trial_end) + make_interval(days => v_grace_days) ELSE NULL END
    );
    v_ops_exceeded boolean := (
        p_profile.trial_operations_limit IS NOT NULL
        AND p_profile.trial_operations_limit > 0
        AND COALESCE(p_profile.trial_operations_used, 0) >= p_profile.trial_operations_limit
    );
BEGIN
    IF v_status = 'BLOCKED' THEN
        RETURN QUERY SELECT 'BLOCKED'::text, false, v_grace_end;
        RETURN;
    END IF;

    IF v_status = 'SUSPENDED' THEN
        RETURN QUERY SELECT 'SUSPENDED'::text, false, v_grace_end;
        RETURN;
    END IF;

    IF v_status = 'PENDING_PAYMENT' THEN
        RETURN QUERY SELECT 'PENDING_PAYMENT'::text, false, v_grace_end;
        RETURN;
    END IF;

    IF v_status = 'ACTIVE' THEN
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

    IF v_status = 'TRIAL' THEN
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

    IF v_status = 'GRACE_PERIOD' THEN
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
-- 3. الدوال الأساسية لحل الهوية وبناء حالة الحساب وإنشاء الملف (متوافقة مع البنية الحية)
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
        ORDER BY p.is_admin DESC, (p.account_status::text = 'ACTIVE') DESC, p.created_at ASC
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
        ORDER BY p.is_admin DESC, (p.account_status::text = 'ACTIVE') DESC, p.created_at ASC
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
        -- متوافق مع subscription_plans.features سواء كان jsonb (البنية الحية) أو text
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

    -- متوافق مع trial_config.id سواء كان boolean (true في القاعدة الحية) أو integer (1)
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
    v_trial_days integer := 15;
    v_grace_days integer := 3;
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

        -- قراءة متوافقة مع trial_config.id سواء كان boolean أو integer
        SELECT * INTO v_cfg
        FROM public.trial_config tc
        ORDER BY
            CASE WHEN lower(tc.id::text) IN ('true', 't', '1') THEN 0 ELSE 1 END,
            tc.id::text ASC
        LIMIT 1;

        v_trial_days := GREATEST(0, COALESCE(v_cfg.default_trial_days::integer, 15));
        v_grace_days := GREATEST(0, COALESCE(v_cfg.default_grace_days::integer, 3));
        v_access_until := v_trial_start + make_interval(days => v_trial_days);
        v_grace_until := CASE
            WHEN v_grace_days > 0 THEN v_access_until + make_interval(days => v_grace_days)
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
                CASE WHEN COALESCE(v_cfg.trial_mode::text, '') IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN v_cfg.default_operations_limit ELSE NULL END,
                0, v_grace_days, v_grace_until,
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
                WHERE ag.user_id = v_profile.id AND ag.grant_type::text = 'INITIAL_TRIAL'
            ) THEN
                INSERT INTO public.access_grants (user_id, grant_type, status, starts_at, expires_at, reason)
                VALUES (
                    v_profile.id, 'INITIAL_TRIAL', 'TRIAL', v_trial_start, v_access_until,
                    'فترة تجريبية مجانية (' || v_trial_days || ' يوماً)'
                );
            END IF;
        END IF;
    END IF;

    IF v_profile.id IS NULL THEN
        RETURN jsonb_build_object('found', false, 'server_now', (EXTRACT(EPOCH FROM now()) * 1000)::bigint);
    END IF;

    SELECT * INTO v_eval FROM public.compute_effective_profile_access(v_profile);
    IF v_eval.effective_status IS DISTINCT FROM v_profile.account_status::text THEN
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
    v_trial_days integer := 15;
    v_grace_days integer := 3;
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
        ORDER BY p.is_admin DESC, (p.account_status::text = 'ACTIVE') DESC, p.created_at ASC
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
        ORDER BY p.is_admin DESC, (p.account_status::text = 'ACTIVE') DESC, p.created_at ASC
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

    -- قراءة متوافقة مع trial_config.id سواء كان boolean أو integer
    SELECT * INTO v_cfg
    FROM public.trial_config tc
    ORDER BY
        CASE WHEN lower(tc.id::text) IN ('true', 't', '1') THEN 0 ELSE 1 END,
        tc.id::text ASC
    LIMIT 1;

    v_trial_days := GREATEST(0, COALESCE(v_cfg.default_trial_days::integer, 15));
    v_grace_days := GREATEST(0, COALESCE(v_cfg.default_grace_days::integer, 3));
    v_access_until := v_trial_start + make_interval(days => v_trial_days);
    v_grace_until := CASE
        WHEN v_grace_days > 0 THEN v_access_until + make_interval(days => v_grace_days)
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
        CASE WHEN COALESCE(v_cfg.trial_mode::text, '') IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN v_cfg.default_operations_limit ELSE NULL END,
        0, v_grace_days, v_grace_until,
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
-- 4. تفعيل RLS وإزالة أي سياسات قديمة/واسعة غير معتمدة وتطبيق السياسات الصحيحة
-- ----------------------------------------------------------------------------

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.access_grants ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.trial_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.subscription_plans ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.subscriptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.payments ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profile_auth_identities ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.profile_link_challenges ENABLE ROW LEVEL SECURITY;

-- إزالة أي سياسات قديمة غير مدرجة ضمن القائمة المعتمدة لمنع توسيع الصلاحيات عبر OR
DO $$
DECLARE
    v_pol record;
BEGIN
    FOR v_pol IN
        SELECT schemaname, tablename, policyname
        FROM pg_policies
        WHERE schemaname = 'public'
          AND (
              (tablename = 'profiles' AND policyname NOT IN ('profiles_select_own', 'profiles_update_own', 'profiles_insert_own'))
              OR (tablename = 'profile_auth_identities' AND policyname NOT IN ('profile_auth_identities_select_own'))
              OR (tablename = 'profile_link_challenges' AND policyname NOT IN ('profile_link_challenges_deny_direct'))
              OR (tablename = 'access_grants' AND policyname NOT IN ('access_grants_select_own'))
              OR (tablename = 'trial_config' AND policyname NOT IN ('trial_config_read_all'))
              OR (tablename = 'subscription_plans' AND policyname NOT IN ('subscription_plans_read_active'))
              OR (tablename = 'subscriptions' AND policyname NOT IN ('subscriptions_select_own'))
              OR (tablename = 'payments' AND policyname NOT IN ('payments_select_own'))
              OR (tablename = 'devices' AND policyname NOT IN ('devices_select_own'))
              OR (tablename = 'install_events' AND policyname NOT IN ('install_events_select_own'))
              OR (tablename = 'sync_events' AND policyname NOT IN ('sync_events_select_own'))
              OR (tablename = 'worker_accounts' AND policyname NOT IN ('worker_accounts_rw_own'))
              OR (tablename = 'worker_transactions' AND policyname NOT IN ('worker_transactions_rw_own'))
              OR (tablename = 'worker_salary_histories' AND policyname NOT IN ('worker_salary_histories_rw_own'))
              OR (tablename = 'worker_leaves' AND policyname NOT IN ('worker_leaves_rw_own'))
              OR (tablename = 'worker_piece_types' AND policyname NOT IN ('worker_piece_types_rw_own'))
              OR (tablename = 'worker_currencies' AND policyname NOT IN ('worker_currencies_rw_own'))
              OR (tablename = 'admin_actions' AND policyname NOT IN ('admin_actions_select_admin'))
          )
    LOOP
        EXECUTE format('DROP POLICY IF EXISTS %I ON %I.%I', v_pol.policyname, v_pol.schemaname, v_pol.tablename);
    END LOOP;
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
    USING (COALESCE(is_active, false) = true OR public.is_current_admin());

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

-- صلاحيات الجداول: منع الكتابة المباشرة على جداول الهويات والاشتراكات والدفع والإعدادات
REVOKE ALL ON TABLE public.profiles FROM PUBLIC, anon;
REVOKE DELETE, TRUNCATE ON TABLE public.profiles FROM authenticated;
GRANT SELECT, INSERT, UPDATE ON TABLE public.profiles TO authenticated;

REVOKE ALL ON TABLE public.profile_auth_identities FROM PUBLIC, anon;
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE public.profile_auth_identities FROM authenticated;
GRANT SELECT ON TABLE public.profile_auth_identities TO authenticated;

REVOKE ALL ON TABLE public.profile_link_challenges FROM PUBLIC, anon, authenticated;

REVOKE ALL ON TABLE public.access_grants FROM PUBLIC, anon;
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE public.access_grants FROM authenticated;
GRANT SELECT ON TABLE public.access_grants TO authenticated;

REVOKE ALL ON TABLE public.subscriptions FROM PUBLIC, anon;
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE public.subscriptions FROM authenticated;
GRANT SELECT ON TABLE public.subscriptions TO authenticated;

REVOKE ALL ON TABLE public.payments FROM PUBLIC, anon;
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE public.payments FROM authenticated;
GRANT SELECT ON TABLE public.payments TO authenticated;

REVOKE ALL ON TABLE public.trial_config FROM PUBLIC;
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE public.trial_config FROM anon, authenticated;
GRANT SELECT ON TABLE public.trial_config TO anon, authenticated;

REVOKE ALL ON TABLE public.subscription_plans FROM PUBLIC;
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE public.subscription_plans FROM anon, authenticated;
GRANT SELECT ON TABLE public.subscription_plans TO anon, authenticated;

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
    v_trial_days integer := 15;
    v_grace_days integer := 3;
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
        ORDER BY p.is_admin DESC, (p.account_status::text = 'ACTIVE') DESC, p.created_at ASC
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
            ORDER BY p.is_admin DESC, (p.account_status::text = 'ACTIVE') DESC, p.created_at ASC
            LIMIT 1;

            IF v_canonical.id IS NOT NULL THEN
                INSERT INTO public.profile_auth_identities (auth_user_id, profile_id, identity_type, verified_contact)
                VALUES (v_row.auth_uid, v_canonical.id, 'PHONE', '+' || v_phone_digits)
                ON CONFLICT (auth_user_id) DO NOTHING;
            END IF;
        END IF;
    END LOOP;

    -- د) إنشاء ملف حساب TRIAL لأي مستخدم auth.users غير مجهول لم يُربط بأي ملف بعد
    -- قراءة متوافقة مع trial_config.id سواء كان boolean أو integer
    SELECT * INTO v_cfg
    FROM public.trial_config tc
    ORDER BY
        CASE WHEN lower(tc.id::text) IN ('true', 't', '1') THEN 0 ELSE 1 END,
        tc.id::text ASC
    LIMIT 1;

    v_trial_days := GREATEST(0, COALESCE(v_cfg.default_trial_days::integer, 15));
    v_grace_days := GREATEST(0, COALESCE(v_cfg.default_grace_days::integer, 3));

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

        v_access_until := v_row.created_at + make_interval(days => v_trial_days);
        v_grace_until := CASE
            WHEN v_grace_days > 0 THEN v_access_until + make_interval(days => v_grace_days)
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
            CASE WHEN COALESCE(v_cfg.trial_mode::text, '') IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN v_cfg.default_operations_limit ELSE NULL END,
            0, v_grace_days, v_grace_until,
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
                WHERE ag.user_id = v_new_profile.id AND ag.grant_type::text = 'INITIAL_TRIAL'
            ) THEN
                INSERT INTO public.access_grants (user_id, grant_type, status, starts_at, expires_at, reason)
                VALUES (
                    v_new_profile.id, 'INITIAL_TRIAL', 'TRIAL', v_row.created_at, v_access_until,
                    'فترة تجريبية مجانية (' || v_trial_days || ' يوماً)'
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

-- أ) التحقق من الأنواع الفعلية للأعمدة الحساسة (خاصة trial_config.id و subscription_plans.features)
SELECT
    c.table_name,
    c.column_name,
    c.data_type,
    c.udt_name,
    c.is_nullable
FROM information_schema.columns c
WHERE c.table_schema = 'public'
  AND (
      (c.table_name = 'trial_config' AND c.column_name IN ('id', 'trial_mode', 'default_trial_days', 'default_grace_days', 'default_operations_limit', 'support_contact', 'admin_whatsapp_number', 'transfer_instructions'))
      OR (c.table_name = 'subscription_plans' AND c.column_name IN ('id', 'code', 'name', 'features', 'is_active', 'account_tier', 'max_workers', 'currency_name', 'currency_symbol'))
      OR (c.table_name = 'payments' AND c.column_name IN ('id', 'client_uuid', 'user_id', 'status', 'currency_name', 'currency_symbol', 'admin_rejection_reason'))
      OR (c.table_name = 'subscriptions' AND c.column_name IN ('id', 'user_id', 'plan_id', 'status', 'expires_at'))
      OR (c.table_name = 'profiles' AND c.column_name IN ('id', 'auth_user_id', 'local_user_id', 'account_status', 'trial_ends_at', 'is_admin', 'account_tier', 'max_workers'))
  )
ORDER BY c.table_name, c.column_name;

-- ب) التحقق من الدوال وصلاحيات التنفيذ و SECURITY DEFINER و search_path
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

-- ج) التحقق من تفعيل RLS ومراجعة جميع السياسات النشطة للتأكد من عدم بقاء أي سياسة قديمة واسعة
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
    tablename,
    policyname,
    cmd,
    roles,
    qual,
    with_check
FROM pg_policies
WHERE schemaname = 'public'
  AND tablename IN (
      'profiles',
      'profile_auth_identities',
      'profile_link_challenges',
      'access_grants',
      'trial_config',
      'subscription_plans',
      'subscriptions',
      'payments'
  )
ORDER BY tablename, policyname;

-- د) التحقق من اكتمال ربط الحسابات والـ Triggers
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
