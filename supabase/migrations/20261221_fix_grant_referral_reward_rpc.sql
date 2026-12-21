-- ============================================================================
-- Migration: 20261221_fix_grant_referral_reward_rpc.sql
-- الغرض: إصلاح خطأ PGRST202 على دالة public.grant_referral_reward في Supabase
--        بطريقة آمنة، غير هدّامة، وقابلة لإعادة التشغيل (Idempotent).
--
-- تطابق كامل 100% مع استدعاء التطبيق في SupabaseClient.kt:
--   callRpc(session, "grant_referral_reward", params)
--   المعاملات (بالترتيب والأنواع):
--     1. p_invited_profile_id uuid
--     2. p_reward_type        text    DEFAULT 'DAYS'
--     3. p_reward_value       text    DEFAULT ''
--     4. p_reward_days        integer DEFAULT 0
--     5. p_reward_plan_id     uuid    DEFAULT NULL
--     6. p_reward_points      integer DEFAULT 0
--     7. p_reward_target      text    DEFAULT 'REFERRER'
--     8. p_reason             text    DEFAULT ''
--     9. p_queue_sms          boolean DEFAULT true
--
-- ملاحظة مهمة:
--   أسماء دوال PostgreSQL المعتمدة تستخدم الشرطات السفلية (_) وليس الشرطات (-):
--   public.grant_referral_reward (وليس public.grant-referral-reward).
--
-- ضوابط الأمان:
--   - لا يحذف أو يعدّل أي بيانات مستخدمين أو اشتراكات أو مكافآت حالية.
--   - لا يعدّل جدول otp_requests أو نظام OTP أو المصادقة.
--   - يقتصر التنفيذ على المستخدم الإداري المخوّل (public.require_admin_uid()).
--   - يمنع منح المكافأة لنفس الدعوة مرتين (FOR UPDATE + status = 'GRANTED').
--   - يدرج طلب SMS مصرح به عبر جدول public.reward_sms_requests فقط (بوابة SMS الحالية).
--   - يعيد تحميل مخطط PostgREST فوراً عبر NOTIFY pgrst, 'reload schema';
-- ============================================================================

-- 1) ضمان وجود الأعمدة المطلوبة دون المساس بالبيانات الموجودة
ALTER TABLE public.profiles
    ADD COLUMN IF NOT EXISTS points_balance integer NOT NULL DEFAULT 0;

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

ALTER TABLE public.referrals
    ADD COLUMN IF NOT EXISTS reward_type text NOT NULL DEFAULT 'DAYS',
    ADD COLUMN IF NOT EXISTS reward_value text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS reward_plan_id uuid NULL REFERENCES public.subscription_plans(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS reward_plan_name text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS points_granted integer NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS beneficiary_profile_id uuid NULL REFERENCES public.profiles(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS reward_reason text NOT NULL DEFAULT '';

-- 2) ضمان وجود جدول طلبات رسائل SMS وقيود التفرد المطلوبة لـ ON CONFLICT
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
    referral_id uuid NULL REFERENCES public.referrals(id) ON DELETE RESTRICT,
    beneficiary_profile_id uuid NULL REFERENCES public.profiles(id) ON DELETE RESTRICT,
    requested_by uuid NULL REFERENCES auth.users(id) ON DELETE SET NULL,
    CONSTRAINT reward_sms_unique_request_id UNIQUE (request_id),
    CONSTRAINT reward_sms_unique_referral UNIQUE (referral_id)
);

ALTER TABLE public.reward_sms_requests
    ADD COLUMN IF NOT EXISTS referral_id uuid NULL REFERENCES public.referrals(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS beneficiary_profile_id uuid NULL REFERENCES public.profiles(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS requested_by uuid NULL REFERENCES auth.users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS reward_details jsonb NOT NULL DEFAULT '{}'::jsonb;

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

-- 3) إنشاء أو تحديث الدالة بالاسم والمعاملات المطابقة تماماً لاستدعاء التطبيق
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

    -- إدراج طلب رسالة SMS مصرح به عبر جدول بوابة الرسائل الحالية (لا إرسال مباشر من التطبيق)
    IF COALESCE(p_queue_sms, true) AND v_beneficiary_phone <> '' THEN
        v_sms_request_id := 'reward-ref-' || v_ref.id::text;
        v_sms_body := 'مبروك! تم منحك مكافأة في تطبيق حساب العامل الذكي: ' || v_summary ||
            '. السبب: ' || v_reason ||
            CASE WHEN v_new_until IS NOT NULL AND v_type IN ('DAYS', 'PLAN')
                THEN '. الاشتراك صالح حتى ' || to_char(v_new_until AT TIME ZONE 'UTC', 'YYYY/MM/DD')
                ELSE ''
            END || '.';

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

-- 4) ضبط الصلاحيات الصارمة: المدير المخوّل فقط عبر authenticated
REVOKE ALL ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) FROM anon;
GRANT EXECUTE ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) TO authenticated;

-- 5) إعادة تحميل مخطط PostgREST فوراً لإزالة خطأ PGRST202
NOTIFY pgrst, 'reload schema';

-- 6) استعلام تحقق للقراءة فقط بعد التنفيذ
SELECT
    p.proname AS function_name,
    pg_get_function_identity_arguments(p.oid) AS arguments,
    p.prosecdef AS is_security_definer,
    has_function_privilege('authenticated', p.oid, 'EXECUTE') AS authenticated_can_execute,
    has_function_privilege('anon', p.oid, 'EXECUTE') AS anon_can_execute
FROM pg_proc p
JOIN pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public'
  AND p.proname = 'grant_referral_reward';
