-- ============================================================================
-- حساب العامل الذكي — ترقية نظام الدعوات والمكافآت اليدوية وطلبات رسائل SMS
-- ملف آمن وغير هدّام (Non-Destructive & Idempotent Migration)
--
-- تنبيه مهم لمالك التطبيق قبل التنفيذ:
--   1) خذ نسخة احتياطية (Database Backup) من لوحة Supabase أولاً.
--   2) نفّذ هذا الملف في SQL Editor بعد تطبيق schema_phase2_subscriptions.sql
--      و fix_phone_profile_linking.sql.
--   3) هذا الملف لا يحذف أي مستخدم أو اشتراك أو عملية مالية إطلاقاً.
--   4) هذا الملف لا يعدّل جدول otp_requests أو دوال OTP أو تدفق التحقق من الهاتف.
--   5) المخطط الموحد لجدول public.reward_sms_requests متوافق مع بوابة
--      Smart SMS Gateway الخارجية؛ التطبيق لا يرسل SMS مباشرة ولا يملك
--      صلاحية تعديل is_authorized أو إرسال طلبات غير مصرح بها.
-- ============================================================================

-- ============================================================================
-- [أ] استعلامات تشخيصية للقراءة فقط (اختيارية للمراجعة قبل التنفيذ)
-- ============================================================================
-- 1) فحص تكرار البريد الإلكتروني الحقيقي في profiles:
-- SELECT lower(trim(email)) AS normalized_email, COUNT(*) AS cnt
-- FROM public.profiles
-- WHERE length(trim(COALESCE(email, ''))) > 0
--   AND lower(trim(email)) NOT LIKE '%@phone.smartworker.app'
--   AND lower(trim(email)) NOT LIKE '%@smartworker.local'
-- GROUP BY lower(trim(email)) HAVING COUNT(*) > 1;
--
-- 2) فحص الحسابات اليتيمة في auth.users التي لا تملك صفاً في profiles:
-- SELECT u.id, u.email, u.phone, u.created_at
-- FROM auth.users u
-- LEFT JOIN public.profiles p ON p.id = u.id
-- WHERE p.id IS NULL;

-- ============================================================================
-- [ب] دالة تنظيف البريد الإلكتروني الحقيقي (تمنع إظهار الإيميل الوهمي الداخلي)
-- ============================================================================
CREATE OR REPLACE FUNCTION public.sanitize_real_email(p_email text)
RETURNS text
LANGUAGE plpgsql
IMMUTABLE
AS $$
DECLARE
    v_clean text := lower(trim(COALESCE(p_email, '')));
BEGIN
    IF v_clean = '' THEN
        RETURN '';
    END IF;
    IF v_clean LIKE '%@phone.smartworker.app' OR v_clean LIKE '%@smartworker.local' THEN
        RETURN '';
    END IF;
    RETURN v_clean;
END;
$$;

-- إضافة رصيد النقاط بشكل آمن إلى profiles دون المساس بأي بيانات حالية
ALTER TABLE public.profiles
    ADD COLUMN IF NOT EXISTS points_balance integer NOT NULL DEFAULT 0;

-- ============================================================================
-- [ج] جدول الدعوات والمكافآت public.referrals (مراجعة ومكافآت يدوية من المدير)
-- ============================================================================
CREATE TABLE IF NOT EXISTS public.referrals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    referrer_profile_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE RESTRICT,
    invited_profile_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE RESTRICT,
    invite_code text NOT NULL,
    status text NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'ELIGIBLE', 'GRANTED', 'REJECTED')),
    reward_days integer NOT NULL DEFAULT 0 CHECK (reward_days >= 0 AND reward_days <= 3650),
    reward_type text NOT NULL DEFAULT 'DAYS'
        CHECK (reward_type IN ('DAYS', 'PLAN', 'POINTS', 'OTHER')),
    reward_value text NOT NULL DEFAULT '',
    reward_plan_id uuid NULL REFERENCES public.subscription_plans(id) ON DELETE SET NULL,
    reward_plan_name text NOT NULL DEFAULT '',
    points_granted integer NOT NULL DEFAULT 0 CHECK (points_granted >= 0),
    reward_target text NOT NULL DEFAULT 'REFERRER'
        CHECK (reward_target IN ('REFERRER', 'INVITED')),
    beneficiary_profile_id uuid NULL REFERENCES public.profiles(id) ON DELETE SET NULL,
    reward_reason text NOT NULL DEFAULT '',
    rewarded_at timestamptz NULL,
    rewarded_by uuid NULL REFERENCES auth.users(id) ON DELETE SET NULL,
    notes text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT referrals_no_self_referral CHECK (referrer_profile_id <> invited_profile_id),
    CONSTRAINT referrals_unique_invited UNIQUE (invited_profile_id)
);

-- ترقية آمنة في حال كان الجدول موجوداً مسبقاً بنسخة سابقة
ALTER TABLE public.referrals
    ADD COLUMN IF NOT EXISTS reward_type text NOT NULL DEFAULT 'DAYS',
    ADD COLUMN IF NOT EXISTS reward_value text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS reward_plan_id uuid NULL REFERENCES public.subscription_plans(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS reward_plan_name text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS points_granted integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS beneficiary_profile_id uuid NULL REFERENCES public.profiles(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS reward_reason text NOT NULL DEFAULT '';

-- السماح بقيمة reward_days = 0 لأنواع المكافآت غير الزمنية (نقاط أو مكافأة أخرى)
ALTER TABLE public.referrals DROP CONSTRAINT IF EXISTS referrals_reward_days_check;
ALTER TABLE public.referrals
    ADD CONSTRAINT referrals_reward_days_check CHECK (reward_days >= 0 AND reward_days <= 3650);

ALTER TABLE public.referrals DROP CONSTRAINT IF EXISTS referrals_reward_type_check;
ALTER TABLE public.referrals
    ADD CONSTRAINT referrals_reward_type_check CHECK (reward_type IN ('DAYS', 'PLAN', 'POINTS', 'OTHER'));

ALTER TABLE public.referrals DROP CONSTRAINT IF EXISTS referrals_reward_target_check;
ALTER TABLE public.referrals
    ADD CONSTRAINT referrals_reward_target_check CHECK (reward_target IN ('REFERRER', 'INVITED'));

ALTER TABLE public.referrals DROP CONSTRAINT IF EXISTS referrals_points_granted_check;
ALTER TABLE public.referrals
    ADD CONSTRAINT referrals_points_granted_check CHECK (points_granted >= 0);

CREATE INDEX IF NOT EXISTS idx_referrals_referrer_status
    ON public.referrals (referrer_profile_id, status);
CREATE INDEX IF NOT EXISTS idx_referrals_status_created
    ON public.referrals (status, created_at DESC);

ALTER TABLE public.referrals ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS referrals_select_own_or_admin ON public.referrals;
CREATE POLICY referrals_select_own_or_admin ON public.referrals
    FOR SELECT
    TO authenticated
    USING (
        public.is_profile_owned_by_auth_uid(referrer_profile_id)
        OR public.is_profile_owned_by_auth_uid(invited_profile_id)
        OR public.is_current_admin()
    );

-- منع أي كتابة مباشرة من التطبيق؛ كل التعديلات عبر دوال RPC محمية (SECURITY DEFINER)
DROP POLICY IF EXISTS referrals_deny_direct_insert ON public.referrals;
CREATE POLICY referrals_deny_direct_insert ON public.referrals
    FOR INSERT TO authenticated WITH CHECK (false);
DROP POLICY IF EXISTS referrals_deny_direct_update ON public.referrals;
CREATE POLICY referrals_deny_direct_update ON public.referrals
    FOR UPDATE TO authenticated USING (false);
DROP POLICY IF EXISTS referrals_deny_direct_delete ON public.referrals;
CREATE POLICY referrals_deny_direct_delete ON public.referrals
    FOR DELETE TO authenticated USING (false);

REVOKE ALL ON TABLE public.referrals FROM PUBLIC, anon;
REVOKE INSERT, UPDATE, DELETE ON TABLE public.referrals FROM authenticated;
GRANT SELECT ON TABLE public.referrals TO authenticated;

-- ============================================================================
-- [د] جدول طلبات رسائل SMS الموحّد مع بوابة Smart SMS Gateway
--     مخطط مشترك واحد: public.reward_sms_requests
--     - is_authorized افتراضياً false ولا يستطيع العميل تفعيلها.
--     - source_app مقيد بمصدر التطبيق المعتمد: SMART_WORKER_ACCOUNT.
--     - الحالات المدعومة: PENDING, PROCESSING, SENDING, SENT, FAILED, RETRY, REJECTED, CANCELLED.
--     - ترقية آمنة غير هدّامة لأي جدول موجود مسبقاً دون حذف صفوف.
-- ============================================================================
CREATE TABLE IF NOT EXISTS public.reward_sms_requests (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    request_id text NOT NULL,
    phone text NOT NULL DEFAULT '',
    recipient_name text NOT NULL DEFAULT '',
    reward_type text NOT NULL DEFAULT 'DAYS'
        CHECK (reward_type IN ('DAYS', 'PLAN', 'POINTS', 'OTHER')),
    reward_value text NOT NULL DEFAULT '',
    reward_reason text NOT NULL DEFAULT '',
    reward_details jsonb NOT NULL DEFAULT '{}'::jsonb,
    message text NOT NULL DEFAULT '',
    source_app text NOT NULL DEFAULT 'SMART_WORKER_ACCOUNT'
        CHECK (source_app = 'SMART_WORKER_ACCOUNT'),
    is_authorized boolean NOT NULL DEFAULT false,
    status text NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PROCESSING', 'SENDING', 'SENT', 'FAILED', 'RETRY', 'REJECTED', 'CANCELLED')),
    retry_count integer NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
    max_retries integer NOT NULL DEFAULT 3 CHECK (max_retries >= 0 AND max_retries <= 20),
    next_retry_at timestamptz NULL,
    error_message text NOT NULL DEFAULT '',
    external_message_id text NOT NULL DEFAULT '',
    gateway_id text NOT NULL DEFAULT '',
    sim_info text NOT NULL DEFAULT '',
    sent_at timestamptz NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    -- أعمدة الربط للتدقيق والربط مع نظام الدعوات في حساب العامل الذكي
    referral_id uuid NULL REFERENCES public.referrals(id) ON DELETE RESTRICT,
    beneficiary_profile_id uuid NULL REFERENCES public.profiles(id) ON DELETE RESTRICT,
    requested_by uuid NULL REFERENCES auth.users(id) ON DELETE SET NULL,
    CONSTRAINT reward_sms_unique_request_id UNIQUE (request_id),
    CONSTRAINT reward_sms_unique_referral UNIQUE (referral_id)
);

-- ترقية آمنة شاملة في حال كان الجدول موجوداً مسبقاً بمخطط مختلف أو قديم
ALTER TABLE public.reward_sms_requests
    ADD COLUMN IF NOT EXISTS request_id text,
    ADD COLUMN IF NOT EXISTS phone text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS recipient_name text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS reward_type text NOT NULL DEFAULT 'DAYS',
    ADD COLUMN IF NOT EXISTS reward_value text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS reward_reason text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS reward_details jsonb NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN IF NOT EXISTS message text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS source_app text NOT NULL DEFAULT 'SMART_WORKER_ACCOUNT',
    ADD COLUMN IF NOT EXISTS is_authorized boolean NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS status text NOT NULL DEFAULT 'PENDING',
    ADD COLUMN IF NOT EXISTS retry_count integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS max_retries integer NOT NULL DEFAULT 3,
    ADD COLUMN IF NOT EXISTS next_retry_at timestamptz NULL,
    ADD COLUMN IF NOT EXISTS error_message text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS external_message_id text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS gateway_id text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS sim_info text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS sent_at timestamptz NULL,
    ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS updated_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN IF NOT EXISTS referral_id uuid NULL REFERENCES public.referrals(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS beneficiary_profile_id uuid NULL REFERENCES public.profiles(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS requested_by uuid NULL REFERENCES auth.users(id) ON DELETE SET NULL;

-- تثبيت القيمة الافتراضية الآمنة لـ is_authorized = false دائماً حتى لو كان الجدول قديماً
ALTER TABLE public.reward_sms_requests
    ALTER COLUMN is_authorized SET DEFAULT false;
ALTER TABLE public.reward_sms_requests
    ALTER COLUMN source_app SET DEFAULT 'SMART_WORKER_ACCOUNT';
ALTER TABLE public.reward_sms_requests
    ALTER COLUMN retry_count SET DEFAULT 0;
ALTER TABLE public.reward_sms_requests
    ALTER COLUMN max_retries SET DEFAULT 3;
ALTER TABLE public.reward_sms_requests
    ALTER COLUMN reward_details SET DEFAULT '{}'::jsonb;

-- ترحيل آمن للبيانات من الأعمدة القديمة (إن وجدت) دون حذف أي عمود أو صف
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'reward_sms_requests' AND column_name = 'recipient_phone'
    ) THEN
        EXECUTE $sql$
            UPDATE public.reward_sms_requests
            SET phone = COALESCE(NULLIF(trim(phone), ''), trim(COALESCE(recipient_phone, '')))
            WHERE COALESCE(trim(phone), '') = ''
              AND COALESCE(trim(recipient_phone), '') <> ''
        $sql$;
    END IF;

    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'reward_sms_requests' AND column_name = 'message_body'
    ) THEN
        EXECUTE $sql$
            UPDATE public.reward_sms_requests
            SET message = COALESCE(NULLIF(trim(message), ''), trim(COALESCE(message_body, '')))
            WHERE COALESCE(trim(message), '') = ''
              AND COALESCE(trim(message_body), '') <> ''
        $sql$;
    END IF;

    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'reward_sms_requests' AND column_name = 'reward_summary'
    ) THEN
        EXECUTE $sql$
            UPDATE public.reward_sms_requests
            SET reward_value = COALESCE(NULLIF(trim(reward_value), ''), trim(COALESCE(reward_summary, '')))
            WHERE COALESCE(trim(reward_value), '') = ''
              AND COALESCE(trim(reward_summary), '') <> ''
        $sql$;
    END IF;

    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'reward_sms_requests' AND column_name = 'attempts'
    ) THEN
        EXECUTE $sql$
            UPDATE public.reward_sms_requests
            SET retry_count = GREATEST(COALESCE(retry_count, 0), COALESCE(attempts, 0))
            WHERE COALESCE(attempts, 0) > COALESCE(retry_count, 0)
        $sql$;
    END IF;

    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'reward_sms_requests' AND column_name = 'last_error'
    ) THEN
        EXECUTE $sql$
            UPDATE public.reward_sms_requests
            SET error_message = COALESCE(NULLIF(trim(error_message), ''), trim(COALESCE(last_error, '')))
            WHERE COALESCE(trim(error_message), '') = ''
              AND COALESCE(trim(last_error), '') <> ''
        $sql$;
    END IF;
END;
$$;

-- تعبئة request_id تلقائياً لأي صف قديم لا يمتلك معرف طلب، وتوحيد اسم المستفيد من profiles إن وجد
UPDATE public.reward_sms_requests s
SET request_id = 'reward-ref-' || COALESCE(s.referral_id::text, s.id::text)
WHERE COALESCE(trim(s.request_id), '') = '';

UPDATE public.reward_sms_requests s
SET recipient_name = COALESCE(NULLIF(trim(p.display_name), ''), s.recipient_name)
FROM public.profiles p
WHERE s.beneficiary_profile_id = p.id
  AND COALESCE(trim(s.recipient_name), '') = '';

-- توحيد قيم status و source_app المعيبة فقط إن وجدت في بيانات سابقة (دون حذف أي صف)
UPDATE public.reward_sms_requests
SET status = upper(trim(status))
WHERE status <> upper(trim(status));

UPDATE public.reward_sms_requests
SET source_app = 'SMART_WORKER_ACCOUNT'
WHERE COALESCE(trim(source_app), '') = '';

-- فرض قيود التكامل والتفرد بعد الترحيل الآمن
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'reward_sms_unique_request_id'
          AND conrelid = 'public.reward_sms_requests'::regclass
    ) THEN
        ALTER TABLE public.reward_sms_requests
            ADD CONSTRAINT reward_sms_unique_request_id UNIQUE (request_id);
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'reward_sms_unique_referral'
          AND conrelid = 'public.reward_sms_requests'::regclass
    ) THEN
        ALTER TABLE public.reward_sms_requests
            ADD CONSTRAINT reward_sms_unique_referral UNIQUE (referral_id);
    END IF;
END;
$$;

ALTER TABLE public.reward_sms_requests
    ALTER COLUMN request_id SET NOT NULL;

ALTER TABLE public.reward_sms_requests DROP CONSTRAINT IF EXISTS reward_sms_requests_status_check;
ALTER TABLE public.reward_sms_requests
    ADD CONSTRAINT reward_sms_requests_status_check
    CHECK (status IN ('PENDING', 'PROCESSING', 'SENDING', 'SENT', 'FAILED', 'RETRY', 'REJECTED', 'CANCELLED'));

ALTER TABLE public.reward_sms_requests DROP CONSTRAINT IF EXISTS reward_sms_requests_reward_type_check;
ALTER TABLE public.reward_sms_requests
    ADD CONSTRAINT reward_sms_requests_reward_type_check
    CHECK (reward_type IN ('DAYS', 'PLAN', 'POINTS', 'OTHER'));

ALTER TABLE public.reward_sms_requests DROP CONSTRAINT IF EXISTS reward_sms_requests_source_app_check;
ALTER TABLE public.reward_sms_requests
    ADD CONSTRAINT reward_sms_requests_source_app_check
    CHECK (source_app = 'SMART_WORKER_ACCOUNT');

ALTER TABLE public.reward_sms_requests DROP CONSTRAINT IF EXISTS reward_sms_requests_retry_count_check;
ALTER TABLE public.reward_sms_requests
    ADD CONSTRAINT reward_sms_requests_retry_count_check CHECK (retry_count >= 0);

ALTER TABLE public.reward_sms_requests DROP CONSTRAINT IF EXISTS reward_sms_requests_max_retries_check;
ALTER TABLE public.reward_sms_requests
    ADD CONSTRAINT reward_sms_requests_max_retries_check CHECK (max_retries >= 0 AND max_retries <= 20);

CREATE INDEX IF NOT EXISTS idx_reward_sms_gateway_queue
    ON public.reward_sms_requests (source_app, is_authorized, status, next_retry_at, created_at ASC);
CREATE INDEX IF NOT EXISTS idx_reward_sms_beneficiary
    ON public.reward_sms_requests (beneficiary_profile_id, created_at DESC);

-- حارس قاعدة بيانات غير قابل للتزوير (لا يعتمد على current_setting أو set_config مطلقاً):
--   - الدالة SECURITY INVOKER حتى يظل current_user هو الدور الفعلي الذي ينفذ الأمر.
--   - تمنع أي كتابة مباشرة من anon / authenticated / public.
--   - تمنع إنشاء صف is_authorized = true إلا من مالك دالة grant_referral_reward الموثوقة
--     وبعد التحقق الفعلي من أن الدعوة مرتبطة وحالتها GRANTED والمنفذ مدير حقيقي.
--   - تجعل is_authorized و request_id و source_app وبيانات المكافأة غير قابلة للتعديل بعد الإنشاء.
CREATE OR REPLACE FUNCTION public.enforce_reward_sms_security()
RETURNS trigger
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_trusted_owner text;
    v_ref_valid boolean := false;
    v_is_admin_requester boolean := false;
BEGIN
    IF current_user IN ('anon', 'authenticated', 'public') THEN
        RAISE EXCEPTION 'Direct writes to reward_sms_requests are forbidden for role %', current_user;
    END IF;

    IF NEW.source_app IS DISTINCT FROM 'SMART_WORKER_ACCOUNT' THEN
        RAISE EXCEPTION 'Unauthorized source_app for reward_sms_requests: %', NEW.source_app;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.is_authorized = true THEN
            -- منع service_role أو أي دور غير مالك الدالة الخادمية الموثوقة من إنشاء طلب مصرح به
            IF current_user = 'service_role' THEN
                RAISE EXCEPTION 'service_role cannot create authorized reward SMS requests';
            END IF;

            SELECT pg_get_userbyid(p.proowner) INTO v_trusted_owner
            FROM pg_proc p
            WHERE p.oid = to_regprocedure(
                'public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean)'
            );

            IF v_trusted_owner IS NULL OR current_user IS DISTINCT FROM v_trusted_owner THEN
                RAISE EXCEPTION 'Only trusted RPC grant_referral_reward may create authorized reward SMS requests (caller: %)', current_user;
            END IF;

            IF NEW.referral_id IS NULL
               OR NEW.beneficiary_profile_id IS NULL
               OR NEW.requested_by IS NULL THEN
                RAISE EXCEPTION 'Authorized reward SMS requires referral_id, beneficiary_profile_id, and requested_by';
            END IF;

            IF NEW.request_id IS DISTINCT FROM ('reward-ref-' || NEW.referral_id::text) THEN
                RAISE EXCEPTION 'Authorized reward SMS request_id must match reward-ref-<referral_id>';
            END IF;

            -- التحقق الفعلي من حالة الدعوة في قاعدة البيانات قبل قبول التفويض
            SELECT EXISTS (
                SELECT 1
                FROM public.referrals r
                WHERE r.id = NEW.referral_id
                  AND r.status = 'GRANTED'
                  AND r.referrer_profile_id <> r.invited_profile_id
                  AND r.beneficiary_profile_id = NEW.beneficiary_profile_id
                  AND r.rewarded_by = NEW.requested_by
                  AND r.rewarded_at IS NOT NULL
            ) INTO v_ref_valid;

            IF NOT v_ref_valid THEN
                RAISE EXCEPTION 'Authorized reward SMS requires a GRANTED referral matching beneficiary and admin';
            END IF;

            -- التحقق الفعلي من أن requested_by يمتلك صلاحية مدير في public.profiles
            SELECT EXISTS (
                SELECT 1
                FROM public.profiles p
                WHERE COALESCE(p.is_admin, false) = true
                  AND (
                      p.auth_user_id = NEW.requested_by
                      OR EXISTS (
                          SELECT 1
                          FROM public.profile_auth_identities pai
                          WHERE pai.profile_id = p.id
                            AND pai.auth_user_id = NEW.requested_by
                      )
                  )
            ) INTO v_is_admin_requester;

            IF NOT v_is_admin_requester THEN
                RAISE EXCEPTION 'Authorized reward SMS requested_by must be an active admin user';
            END IF;
        END IF;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF NEW.is_authorized IS DISTINCT FROM OLD.is_authorized THEN
            RAISE EXCEPTION 'is_authorized is immutable and cannot be modified';
        END IF;

        IF NEW.request_id IS DISTINCT FROM OLD.request_id THEN
            RAISE EXCEPTION 'request_id is immutable and cannot be changed';
        END IF;

        IF NEW.source_app IS DISTINCT FROM OLD.source_app
           OR NEW.referral_id IS DISTINCT FROM OLD.referral_id
           OR NEW.beneficiary_profile_id IS DISTINCT FROM OLD.beneficiary_profile_id
           OR NEW.requested_by IS DISTINCT FROM OLD.requested_by
           OR NEW.phone IS DISTINCT FROM OLD.phone
           OR NEW.message IS DISTINCT FROM OLD.message
           OR NEW.reward_type IS DISTINCT FROM OLD.reward_type
           OR NEW.reward_value IS DISTINCT FROM OLD.reward_value
           OR NEW.reward_reason IS DISTINCT FROM OLD.reward_reason
           OR NEW.reward_details IS DISTINCT FROM OLD.reward_details THEN
            RAISE EXCEPTION 'Reward SMS authorization and payload fields are immutable';
        END IF;
    END IF;

    NEW.updated_at := now();
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION public.enforce_reward_sms_security() FROM PUBLIC, anon, authenticated;

DROP TRIGGER IF EXISTS trg_reward_sms_security ON public.reward_sms_requests;
CREATE TRIGGER trg_reward_sms_security
    BEFORE INSERT OR UPDATE ON public.reward_sms_requests
    FOR EACH ROW
    EXECUTE FUNCTION public.enforce_reward_sms_security();

ALTER TABLE public.reward_sms_requests ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS reward_sms_admin_select ON public.reward_sms_requests;
CREATE POLICY reward_sms_admin_select ON public.reward_sms_requests
    FOR SELECT
    TO authenticated
    USING (public.is_current_admin() AND source_app = 'SMART_WORKER_ACCOUNT');

DROP POLICY IF EXISTS reward_sms_deny_direct_insert ON public.reward_sms_requests;
CREATE POLICY reward_sms_deny_direct_insert ON public.reward_sms_requests
    FOR INSERT TO authenticated WITH CHECK (false);
DROP POLICY IF EXISTS reward_sms_deny_direct_update ON public.reward_sms_requests;
CREATE POLICY reward_sms_deny_direct_update ON public.reward_sms_requests
    FOR UPDATE TO authenticated USING (false);
DROP POLICY IF EXISTS reward_sms_deny_direct_delete ON public.reward_sms_requests;
CREATE POLICY reward_sms_deny_direct_delete ON public.reward_sms_requests
    FOR DELETE TO authenticated USING (false);

-- صلاحيات الجدول:
--   - PUBLIC و anon: لا صلاحيات إطلاقاً
--   - authenticated: قراءة فقط (مقيدة بـ RLS للمدير فقط ومصدر SMART_WORKER_ACCOUNT)
--   - service_role (بوابة Smart SMS Gateway على الخادم فقط): قراءة وتحديث أعمدة حالة التسليم فقط
--     (ممنوع INSERT أو DELETE أو تعديل is_authorized/request_id/source_app/payload)
REVOKE ALL ON TABLE public.reward_sms_requests FROM PUBLIC, anon, authenticated, service_role;
GRANT SELECT ON TABLE public.reward_sms_requests TO authenticated;
GRANT SELECT ON TABLE public.reward_sms_requests TO service_role;
GRANT UPDATE (
    status,
    retry_count,
    next_retry_at,
    error_message,
    external_message_id,
    gateway_id,
    sim_info,
    sent_at,
    updated_at
) ON TABLE public.reward_sms_requests TO service_role;

-- ملاحظة مرجعية لبوابة Smart SMS Gateway (يجب أن تتحقق البوابة دائماً من):
--   WHERE source_app = 'SMART_WORKER_ACCOUNT'
--     AND is_authorized = true
--     AND status IN ('PENDING', 'RETRY')
--     AND (next_retry_at IS NULL OR next_retry_at <= now())
--     AND retry_count < max_retries

-- ============================================================================
-- [هـ] ترحيل آمن وغير هدّام للدعوات الموجودة داخل profiles.display_name ([ref:SW-XXXXXX])
--      دون فرض مكافأة ثابتة تلقائية (reward_days = 0 بانتظار قرار المدير).
-- ============================================================================
WITH parsed_invited AS (
    SELECT
        p.id AS invited_id,
        p.account_status,
        p.created_at,
        upper(trim((regexp_match(COALESCE(p.display_name, ''), '\[ref:([A-Za-z0-9_-]{3,24})\]'))[1])) AS ref_code
    FROM public.profiles p
    WHERE COALESCE(p.display_name, '') ~ '\[ref:[A-Za-z0-9_-]{3,24}\]'
),
code_map AS (
    SELECT
        p.id AS referrer_id,
        'SW-' || rpad(left(upper(regexp_replace(COALESCE(p.local_user_id, ''), '[^A-Za-z0-9]', '', 'g')), 6), 6, '0') AS invite_code
    FROM public.profiles p
    WHERE length(regexp_replace(COALESCE(p.local_user_id, ''), '[^A-Za-z0-9]', '', 'g')) > 0
)
INSERT INTO public.referrals (
    referrer_profile_id,
    invited_profile_id,
    invite_code,
    status,
    reward_days,
    reward_type,
    reward_target,
    created_at
)
SELECT
    cm.referrer_id,
    pi.invited_id,
    pi.ref_code,
    CASE WHEN upper(COALESCE(pi.account_status, '')) = 'ACTIVE' THEN 'ELIGIBLE' ELSE 'PENDING' END,
    0,
    'DAYS',
    'REFERRER',
    COALESCE(pi.created_at, now())
FROM parsed_invited pi
JOIN code_map cm ON cm.invite_code = pi.ref_code
WHERE cm.referrer_id <> pi.invited_id
ON CONFLICT (invited_profile_id) DO NOTHING;

-- ============================================================================
-- [و] دالة منح المكافأة اليدوية من المدير (آمنة، ذرية، تمنع التكرار وتنشئ طلب SMS مصرحاً)
-- ============================================================================
CREATE OR REPLACE FUNCTION public.grant_referral_reward(
    p_invited_profile_id uuid,
    p_reward_type text DEFAULT 'DAYS',
    p_reward_value text DEFAULT '',
    p_reward_days integer DEFAULT 0,
    p_reward_plan_id uuid DEFAULT NULL,
    p_reward_points integer DEFAULT 0,
    p_reward_target text DEFAULT 'REFERRER',
    p_reason text DEFAULT '',
    p_queue_sms boolean DEFAULT true
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_ref public.referrals%ROWTYPE;
    v_invited_profile public.profiles%ROWTYPE;
    v_beneficiary public.profiles%ROWTYPE;
    v_plan public.subscription_plans%ROWTYPE;
    v_type text := upper(trim(COALESCE(p_reward_type, 'DAYS')));
    v_target text := upper(trim(COALESCE(p_reward_target, 'REFERRER')));
    v_days integer := GREATEST(0, LEAST(COALESCE(p_reward_days, 0), 3650));
    v_points integer := GREATEST(0, LEAST(COALESCE(p_reward_points, 0), 1000000));
    v_value text := trim(COALESCE(p_reward_value, ''));
    v_reason text := trim(COALESCE(p_reason, ''));
    v_plan_name text := '';
    v_new_until timestamptz;
    v_new_points integer;
    v_summary text := '';
    v_sms_body text := '';
    v_sms_id uuid := NULL;
    v_sms_request_id text := '';
    v_sms_status text := '';
    v_clean_ref_code text := '';
    v_resolved_referrer_id uuid := NULL;
    v_beneficiary_phone text := '';
    v_beneficiary_name text := '';
    v_reward_details jsonb := '{}'::jsonb;
BEGIN
    IF v_type NOT IN ('DAYS', 'PLAN', 'POINTS', 'OTHER') THEN
        RAISE EXCEPTION 'Invalid reward type: %', v_type;
    END IF;
    IF v_target NOT IN ('REFERRER', 'INVITED') THEN
        RAISE EXCEPTION 'Invalid reward target: %', v_target;
    END IF;
    IF v_reason = '' THEN
        RAISE EXCEPTION 'Reward reason is required';
    END IF;

    -- التحقق من وجود سجل الدعوة أو ربطه تلقائياً إذا كان الوسم موجوداً في display_name
    SELECT * INTO v_ref
    FROM public.referrals
    WHERE invited_profile_id = p_invited_profile_id
    FOR UPDATE;

    IF v_ref.id IS NULL THEN
        SELECT * INTO v_invited_profile FROM public.profiles WHERE id = p_invited_profile_id;
        IF v_invited_profile.id IS NULL THEN
            RAISE EXCEPTION 'Invited profile not found: %', p_invited_profile_id;
        END IF;
        v_clean_ref_code := upper(trim(COALESCE((regexp_match(COALESCE(v_invited_profile.display_name, ''), '\[ref:([A-Za-z0-9_-]{3,24})\]'))[1], '')));
        IF v_clean_ref_code <> '' THEN
            SELECT p.id INTO v_resolved_referrer_id
            FROM public.profiles p
            WHERE 'SW-' || rpad(left(upper(regexp_replace(COALESCE(p.local_user_id, ''), '[^A-Za-z0-9]', '', 'g')), 6), 6, '0') = v_clean_ref_code
              AND p.id <> v_invited_profile.id
            LIMIT 1;
            IF v_resolved_referrer_id IS NOT NULL THEN
                INSERT INTO public.referrals (
                    referrer_profile_id, invited_profile_id, invite_code, status, reward_days, reward_type, reward_target
                ) VALUES (
                    v_resolved_referrer_id, v_invited_profile.id, v_clean_ref_code, 'PENDING', 0, 'DAYS', v_target
                )
                ON CONFLICT (invited_profile_id) DO NOTHING;

                SELECT * INTO v_ref
                FROM public.referrals
                WHERE invited_profile_id = p_invited_profile_id
                FOR UPDATE;
            END IF;
        END IF;
    END IF;

    IF v_ref.id IS NULL THEN
        RAISE EXCEPTION 'Referral record not found for invited profile %', p_invited_profile_id;
    END IF;

    IF v_ref.referrer_profile_id = v_ref.invited_profile_id THEN
        RAISE EXCEPTION 'Self-referral reward is strictly prohibited';
    END IF;

    -- منع تكرار منح المكافأة لنفس الدعوة بشكل قطعي
    IF v_ref.status = 'GRANTED' THEN
        RETURN jsonb_build_object(
            'success', false,
            'already_granted', true,
            'message', 'تم منح مكافأة هذه الدعوة مسبقاً ولا يمكن تكرارها.',
            'referral_id', v_ref.id,
            'rewarded_at', v_ref.rewarded_at
        );
    END IF;

    IF v_ref.status = 'REJECTED' THEN
        RAISE EXCEPTION 'Cannot grant reward for a rejected referral';
    END IF;

    -- تحديد المستفيد الفعلي (الداعي أو المدعو)
    IF v_target = 'INVITED' THEN
        SELECT * INTO v_beneficiary FROM public.profiles WHERE id = v_ref.invited_profile_id FOR UPDATE;
    ELSE
        SELECT * INTO v_beneficiary FROM public.profiles WHERE id = v_ref.referrer_profile_id FOR UPDATE;
    END IF;

    IF v_beneficiary.id IS NULL THEN
        RAISE EXCEPTION 'Beneficiary profile not found';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    v_new_until := v_beneficiary.access_until;
    v_new_points := COALESCE(v_beneficiary.points_balance, 0);

    IF v_type = 'DAYS' THEN
        IF v_days <= 0 THEN
            RAISE EXCEPTION 'Days reward must be greater than zero';
        END IF;
        v_new_until := GREATEST(now(), COALESCE(v_beneficiary.access_until, now())) + make_interval(days => v_days);
        UPDATE public.profiles
        SET account_status = 'ACTIVE',
            access_until = v_new_until,
            updated_at = now()
        WHERE id = v_beneficiary.id;
        v_value := v_days::text;
        v_summary := v_days || ' يوم اشتراك مجاني';

    ELSIF v_type = 'PLAN' THEN
        IF p_reward_plan_id IS NULL THEN
            RAISE EXCEPTION 'Plan ID is required for PLAN reward';
        END IF;
        SELECT * INTO v_plan FROM public.subscription_plans WHERE id = p_reward_plan_id;
        IF v_plan.id IS NULL THEN
            RAISE EXCEPTION 'Subscription plan not found: %', p_reward_plan_id;
        END IF;
        IF v_days <= 0 THEN
            IF COALESCE(v_plan.duration_days, 0) <= 0 THEN
                RAISE EXCEPTION 'Plan duration_days is missing; specify explicit positive reward days';
            END IF;
            v_days := v_plan.duration_days;
        END IF;
        v_plan_name := COALESCE(NULLIF(trim(v_plan.name), ''), v_plan.code);
        v_new_until := GREATEST(now(), COALESCE(v_beneficiary.access_until, now())) + make_interval(days => v_days);
        UPDATE public.profiles
        SET account_status = 'ACTIVE',
            access_until = v_new_until,
            account_tier = COALESCE(NULLIF(upper(trim(v_plan.account_tier)), ''), account_tier),
            max_workers = GREATEST(COALESCE(v_plan.max_workers, 1), 1),
            updated_at = now()
        WHERE id = v_beneficiary.id;
        v_value := v_plan_name || ' (' || v_days || ' يوم)';
        v_summary := 'باقة ' || v_plan_name || ' لمدة ' || v_days || ' يوم';

    ELSIF v_type = 'POINTS' THEN
        IF v_points <= 0 THEN
            RAISE EXCEPTION 'Points reward must be greater than zero';
        END IF;
        v_new_points := COALESCE(v_beneficiary.points_balance, 0) + v_points;
        UPDATE public.profiles
        SET points_balance = v_new_points,
            updated_at = now()
        WHERE id = v_beneficiary.id;
        v_days := 0;
        v_value := v_points::text;
        v_summary := v_points || ' نقطة مكافأة';

    ELSE -- OTHER
        IF v_value = '' THEN
            RAISE EXCEPTION 'Description value is required for OTHER reward';
        END IF;
        v_days := 0;
        v_points := 0;
        v_summary := v_value;
    END IF;

    UPDATE public.referrals
    SET status = 'GRANTED',
        reward_type = v_type,
        reward_value = v_value,
        reward_days = v_days,
        reward_plan_id = CASE WHEN v_type = 'PLAN' THEN p_reward_plan_id ELSE NULL END,
        reward_plan_name = v_plan_name,
        points_granted = CASE WHEN v_type = 'POINTS' THEN v_points ELSE 0 END,
        reward_target = v_target,
        beneficiary_profile_id = v_beneficiary.id,
        reward_reason = v_reason,
        rewarded_at = now(),
        rewarded_by = v_admin_uid,
        notes = v_reason,
        updated_at = now()
    WHERE id = v_ref.id;

    -- تسجيل طلب رسالة SMS مصرح به ذرياً داخل نفس المعاملة وبعد نجاح تطبيق المكافأة فقط
    v_beneficiary_phone := trim(COALESCE(v_beneficiary.phone, ''));
    v_beneficiary_name := trim(regexp_replace(COALESCE(v_beneficiary.display_name, ''), '\s*\[ref:[A-Za-z0-9_-]{3,24}\]', '', 'g'));
    v_reward_details := jsonb_build_object(
        'referral_id', v_ref.id,
        'invite_code', v_ref.invite_code,
        'invited_profile_id', v_ref.invited_profile_id,
        'referrer_profile_id', v_ref.referrer_profile_id,
        'beneficiary_profile_id', v_beneficiary.id,
        'reward_target', v_target,
        'reward_type', v_type,
        'reward_value', v_value,
        'reward_days', v_days,
        'reward_plan_id', p_reward_plan_id,
        'reward_plan_name', v_plan_name,
        'points_granted', v_points,
        'reward_summary', v_summary,
        'access_until', v_new_until,
        'points_balance', v_new_points,
        'granted_by', v_admin_uid
    );

    IF COALESCE(p_queue_sms, true) AND v_beneficiary_phone <> '' THEN
        v_sms_request_id := 'reward-ref-' || v_ref.id::text;
        v_sms_body := 'مبروك! تم منحك مكافأة في تطبيق حساب العامل الذكي: ' || v_summary ||
            '. السبب: ' || v_reason ||
            CASE WHEN v_new_until IS NOT NULL AND v_type IN ('DAYS', 'PLAN')
                THEN '. الاشتراك صالح حتى ' || to_char(v_new_until AT TIME ZONE 'UTC', 'YYYY/MM/DD')
                ELSE ''
            END || '.';

        -- الإدراج هنا يتم مباشرة من الدالة الموثوقة (SECURITY DEFINER) وبعد تحديث الدعوة إلى GRANTED،
        -- ويتحقق مشغّل trg_reward_sms_security (SECURITY INVOKER) من current_user وحالة الدعوة وصلاحية المدير.
        INSERT INTO public.reward_sms_requests (
            request_id,
            phone,
            recipient_name,
            reward_type,
            reward_value,
            reward_reason,
            reward_details,
            message,
            source_app,
            is_authorized,
            status,
            retry_count,
            max_retries,
            next_retry_at,
            error_message,
            external_message_id,
            gateway_id,
            sim_info,
            referral_id,
            beneficiary_profile_id,
            requested_by
        ) VALUES (
            v_sms_request_id,
            v_beneficiary_phone,
            v_beneficiary_name,
            v_type,
            v_value,
            v_reason,
            v_reward_details,
            v_sms_body,
            'SMART_WORKER_ACCOUNT',
            true,
            'PENDING',
            0,
            3,
            now(),
            '',
            '',
            '',
            '',
            v_ref.id,
            v_beneficiary.id,
            v_admin_uid
        )
        ON CONFLICT (referral_id) DO NOTHING
        RETURNING id, status INTO v_sms_id, v_sms_status;
    END IF;

    INSERT INTO public.admin_actions (
        admin_user_id,
        user_id,
        action_type,
        old_value,
        new_value,
        reason
    ) VALUES (
        v_admin_uid,
        v_beneficiary.id,
        'GRANT_REFERRAL_REWARD',
        jsonb_build_object(
            'account_status', v_beneficiary.account_status,
            'access_until', v_beneficiary.access_until,
            'points_balance', COALESCE(v_beneficiary.points_balance, 0),
            'referral_status', v_ref.status
        ),
        v_reward_details || jsonb_build_object(
            'sms_request_uuid', v_sms_id,
            'sms_request_id', NULLIF(v_sms_request_id, ''),
            'sms_status', NULLIF(v_sms_status, '')
        ),
        v_reason
    );

    RETURN jsonb_build_object(
        'success', true,
        'already_granted', false,
        'referral_id', v_ref.id,
        'beneficiary_profile_id', v_beneficiary.id,
        'invited_profile_id', v_ref.invited_profile_id,
        'reward_type', v_type,
        'reward_value', v_value,
        'reward_days', v_days,
        'points_granted', v_points,
        'access_until', v_new_until,
        'points_balance', v_new_points,
        'sms_request_uuid', v_sms_id,
        'sms_request_id', NULLIF(v_sms_request_id, ''),
        'sms_status', NULLIF(v_sms_status, '')
    );
END;
$$;

REVOKE ALL ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) FROM anon;
GRANT EXECUTE ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) TO authenticated;

-- ============================================================================
-- [ز] دالة إعادة إرسال طلب SMS الفاشل فقط (تحافظ على request_id ولا تعيد منح المكافأة!)
-- ============================================================================
CREATE OR REPLACE FUNCTION public.admin_retry_reward_sms(
    p_sms_request_id uuid,
    p_reason text DEFAULT 'إعادة محاولة إرسال رسالة المكافأة'
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_sms public.reward_sms_requests%ROWTYPE;
    v_reason text := COALESCE(NULLIF(trim(p_reason), ''), 'إعادة محاولة إرسال رسالة المكافأة');
BEGIN
    SELECT * INTO v_sms
    FROM public.reward_sms_requests
    WHERE id = p_sms_request_id
    FOR UPDATE;

    IF v_sms.id IS NULL THEN
        RAISE EXCEPTION 'SMS request not found: %', p_sms_request_id;
    END IF;

    -- التحقق من التفويض ومصدر التطبيق المعتمد
    IF v_sms.is_authorized IS DISTINCT FROM true OR v_sms.source_app IS DISTINCT FROM 'SMART_WORKER_ACCOUNT' THEN
        RAISE EXCEPTION 'Unauthorized reward SMS request cannot be retried';
    END IF;

    -- السماح بإعادة المحاولة للطلبات الفاشلة فقط ومنع المساس بطلبات PROCESSING أو SENDING أو SENT
    IF v_sms.status IN ('PROCESSING', 'SENDING') THEN
        RETURN jsonb_build_object(
            'success', false,
            'message', 'لا يمكن إعادة ضبط طلب قيد المعالجة أو الإرسال حالياً.',
            'sms_request_uuid', v_sms.id,
            'request_id', v_sms.request_id,
            'status', v_sms.status
        );
    END IF;

    IF v_sms.status = 'SENT' THEN
        RETURN jsonb_build_object(
            'success', false,
            'message', 'تم إرسال هذه الرسالة بالفعل.',
            'sms_request_uuid', v_sms.id,
            'request_id', v_sms.request_id,
            'status', v_sms.status
        );
    END IF;

    IF v_sms.status <> 'FAILED' THEN
        RETURN jsonb_build_object(
            'success', false,
            'message', 'يُسمح بإعادة المحاولة للطلبات الفاشلة فقط.',
            'sms_request_uuid', v_sms.id,
            'request_id', v_sms.request_id,
            'status', v_sms.status
        );
    END IF;

    IF COALESCE(v_sms.max_retries, 0) > 0 AND COALESCE(v_sms.retry_count, 0) >= v_sms.max_retries THEN
        INSERT INTO public.admin_actions (
            admin_user_id,
            user_id,
            action_type,
            old_value,
            new_value,
            reason
        ) VALUES (
            v_admin_uid,
            v_sms.beneficiary_profile_id,
            'RETRY_REWARD_SMS',
            jsonb_build_object(
                'sms_request_uuid', v_sms.id,
                'request_id', v_sms.request_id,
                'old_status', v_sms.status,
                'retry_count', v_sms.retry_count,
                'max_retries', v_sms.max_retries
            ),
            jsonb_build_object(
                'sms_request_uuid', v_sms.id,
                'request_id', v_sms.request_id,
                'new_status', v_sms.status,
                'rejected', true,
                'rejection_reason', 'max_retries_exceeded'
            ),
            v_reason
        );
        RETURN jsonb_build_object(
            'success', false,
            'message', 'تم تجاوز الحد الأقصى لمحاولات الإرسال لهذا الطلب.',
            'sms_request_uuid', v_sms.id,
            'request_id', v_sms.request_id,
            'status', v_sms.status,
            'retry_count', v_sms.retry_count,
            'max_retries', v_sms.max_retries
        );
    END IF;

    UPDATE public.reward_sms_requests
    SET status = 'RETRY',
        next_retry_at = now(),
        error_message = '',
        updated_at = now()
    WHERE id = v_sms.id;

    INSERT INTO public.admin_actions (
        admin_user_id,
        user_id,
        action_type,
        old_value,
        new_value,
        reason
    ) VALUES (
        v_admin_uid,
        v_sms.beneficiary_profile_id,
        'RETRY_REWARD_SMS',
        jsonb_build_object(
            'sms_request_uuid', v_sms.id,
            'request_id', v_sms.request_id,
            'old_status', v_sms.status,
            'old_error_message', v_sms.error_message,
            'retry_count', v_sms.retry_count,
            'max_retries', v_sms.max_retries
        ),
        jsonb_build_object(
            'sms_request_uuid', v_sms.id,
            'request_id', v_sms.request_id,
            'new_status', 'RETRY',
            'referral_id', v_sms.referral_id,
            'retry_count', v_sms.retry_count,
            'max_retries', v_sms.max_retries
        ),
        v_reason
    );

    RETURN jsonb_build_object(
        'success', true,
        'sms_request_uuid', v_sms.id,
        'request_id', v_sms.request_id,
        'status', 'RETRY',
        'retry_count', v_sms.retry_count,
        'max_retries', v_sms.max_retries
    );
END;
$$;

REVOKE ALL ON FUNCTION public.admin_retry_reward_sms(uuid, text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION public.admin_retry_reward_sms(uuid, text) FROM anon;
GRANT EXECUTE ON FUNCTION public.admin_retry_reward_sms(uuid, text) TO authenticated;

-- ============================================================================
-- [ح] تحديث admin_get_dashboard_snapshot لإضافة تفاصيل المكافآت وطلبات SMS
--     الموحّدة والاشتراكات والنقاط لكل مستخدم (مع تنظيف البريد الوهمي).
-- ============================================================================
CREATE OR REPLACE FUNCTION public.admin_get_dashboard_snapshot(
    p_payments_limit integer DEFAULT 50,
    p_payments_offset integer DEFAULT 0,
    p_actions_limit integer DEFAULT 50,
    p_actions_offset integer DEFAULT 0
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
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
                    'email', public.sanitize_real_email(p.email),
                    'account_status', (SELECT effective_status FROM public.compute_effective_profile_access(p)),
                    'raw_status', p.account_status,
                    'trial_started_at', p.trial_started_at,
                    'trial_ends_at', COALESCE(p.trial_ends_at, p.access_until),
                    'access_until', p.access_until,
                    'trial_operations_used', p.trial_operations_used,
                    'trial_operations_limit', p.trial_operations_limit,
                    'grace_days', p.grace_days,
                    'points_balance', COALESCE(p.points_balance, 0),
                    'latest_plan_name', COALESCE((
                        SELECT NULLIF(trim(py.plan_name), '')
                        FROM public.payments py
                        WHERE py.user_id = p.id AND py.status IN ('PAID', 'APPROVED')
                        ORDER BY COALESCE(py.paid_at, py.reviewed_at, py.created_at) DESC
                        LIMIT 1
                    ), ''),
                    'latest_plan_period', COALESCE((
                        SELECT NULLIF(trim(py.billing_period), '')
                        FROM public.payments py
                        WHERE py.user_id = p.id AND py.status IN ('PAID', 'APPROVED')
                        ORDER BY COALESCE(py.paid_at, py.reviewed_at, py.created_at) DESC
                        LIMIT 1
                    ), ''),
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
        'referrals', COALESCE((
            SELECT jsonb_agg(
                jsonb_build_object(
                    'id', r.id,
                    'referrer_profile_id', r.referrer_profile_id,
                    'referrer_name', COALESCE(rp.display_name, ''),
                    'referrer_email', public.sanitize_real_email(rp.email),
                    'referrer_phone', COALESCE(rp.phone, ''),
                    'invited_profile_id', r.invited_profile_id,
                    'invited_name', COALESCE(ip.display_name, ''),
                    'invited_email', public.sanitize_real_email(ip.email),
                    'invited_phone', COALESCE(ip.phone, ''),
                    'invited_status', (SELECT effective_status FROM public.compute_effective_profile_access(ip)),
                    'invited_tier', COALESCE(NULLIF(upper(trim(ip.account_tier)), ''), 'INDIVIDUAL'),
                    'invited_access_until', ip.access_until,
                    'invited_created_at', ip.created_at,
                    'invited_plan_name', COALESCE((
                        SELECT NULLIF(trim(py.plan_name), '')
                        FROM public.payments py
                        WHERE py.user_id = ip.id AND py.status IN ('PAID', 'APPROVED')
                        ORDER BY COALESCE(py.paid_at, py.reviewed_at, py.created_at) DESC
                        LIMIT 1
                    ), ''),
                    'invite_code', r.invite_code,
                    'status', r.status,
                    'reward_type', COALESCE(r.reward_type, 'DAYS'),
                    'reward_value', COALESCE(r.reward_value, ''),
                    'reward_days', COALESCE(r.reward_days, 0),
                    'reward_plan_id', r.reward_plan_id,
                    'reward_plan_name', COALESCE(r.reward_plan_name, ''),
                    'points_granted', COALESCE(r.points_granted, 0),
                    'reward_target', COALESCE(r.reward_target, 'REFERRER'),
                    'beneficiary_profile_id', r.beneficiary_profile_id,
                    'beneficiary_name', COALESCE(bp.display_name, ''),
                    'reward_reason', COALESCE(r.reward_reason, ''),
                    'rewarded_by', r.rewarded_by,
                    'rewarded_at', r.rewarded_at,
                    'created_at', r.created_at,
                    'sms_request_id', sms.id,
                    'sms_request_key', COALESCE(sms.request_id, ''),
                    'sms_status', COALESCE(sms.status, ''),
                    'sms_recipient_phone', COALESCE(sms.phone, ''),
                    'sms_is_authorized', COALESCE(sms.is_authorized, false),
                    'sms_source_app', COALESCE(sms.source_app, ''),
                    'sms_retry_count', COALESCE(sms.retry_count, 0),
                    'sms_max_retries', COALESCE(sms.max_retries, 3),
                    'sms_next_retry_at', sms.next_retry_at,
                    'sms_last_error', COALESCE(sms.error_message, ''),
                    'sms_external_message_id', COALESCE(sms.external_message_id, ''),
                    'sms_gateway_id', COALESCE(sms.gateway_id, ''),
                    'sms_sim_info', COALESCE(sms.sim_info, ''),
                    'sms_sent_at', sms.sent_at
                ) ORDER BY r.created_at DESC
            )
            FROM public.referrals r
            JOIN public.profiles rp ON rp.id = r.referrer_profile_id
            JOIN public.profiles ip ON ip.id = r.invited_profile_id
            LEFT JOIN public.profiles bp ON bp.id = r.beneficiary_profile_id
            LEFT JOIN public.reward_sms_requests sms ON sms.referral_id = r.id
        ), '[]'::jsonb),
        'reward_sms_requests', COALESCE((
            SELECT jsonb_agg(
                jsonb_build_object(
                    'id', s.id,
                    'request_id', s.request_id,
                    'phone', s.phone,
                    'recipient_name', s.recipient_name,
                    'reward_type', s.reward_type,
                    'reward_value', s.reward_value,
                    'reward_reason', s.reward_reason,
                    'reward_details', s.reward_details,
                    'message', s.message,
                    'source_app', s.source_app,
                    'is_authorized', s.is_authorized,
                    'status', s.status,
                    'retry_count', s.retry_count,
                    'max_retries', s.max_retries,
                    'next_retry_at', s.next_retry_at,
                    'error_message', s.error_message,
                    'external_message_id', s.external_message_id,
                    'gateway_id', s.gateway_id,
                    'sim_info', s.sim_info,
                    'sent_at', s.sent_at,
                    'created_at', s.created_at,
                    'updated_at', s.updated_at,
                    'referral_id', s.referral_id,
                    'beneficiary_profile_id', s.beneficiary_profile_id,
                    'requested_by', s.requested_by
                ) ORDER BY s.created_at DESC
            )
            FROM public.reward_sms_requests s
            WHERE s.source_app = 'SMART_WORKER_ACCOUNT'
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
                        'user_email', public.sanitize_real_email(p.email),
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
                    'owner_email', public.sanitize_real_email(p.email),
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

REVOKE ALL ON FUNCTION public.admin_get_dashboard_snapshot(integer, integer, integer, integer) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION public.admin_get_dashboard_snapshot(integer, integer, integer, integer) FROM anon;
GRANT EXECUTE ON FUNCTION public.admin_get_dashboard_snapshot(integer, integer, integer, integer) TO authenticated;

-- Ensure PostgREST refreshes its RPC/schema cache immediately so newly created
-- functions such as public.grant_referral_reward do not fail with PGRST202.
NOTIFY pgrst, 'reload schema';

