-- ============================================================================
-- حساب العامل الذكي — ترقية نظام الدعوات والمكافآت وتدقيق البريد الأساسي
-- ملف آمن وغير هدّام (Non-Destructive & Idempotent Migration)
--
-- تنبيه مهم لمالك التطبيق قبل التنفيذ:
--   1) خذ نسخة احتياطية (Database Backup) من لوحة Supabase أولاً.
--   2) نفّذ هذا الملف في SQL Editor بعد تطبيق schema_phase2_subscriptions.sql
--      و fix_phone_profile_linking.sql.
--   3) هذا الملف لا يحذف أي مستخدم أو اشتراك أو عملية مالية إطلاقاً.
-- ============================================================================

-- ============================================================================
-- [أ] استعلامات تشخيصية للقراءة فقط (يمكن تشغيلها قبل التعديل للمراجعة)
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
--
-- 3) فحص الإيميلات الوهمية الداخلية المخزنة داخل profiles.email:
-- SELECT id, display_name, email, phone
-- FROM public.profiles
-- WHERE lower(trim(COALESCE(email, ''))) LIKE '%@phone.smartworker.app'
--    OR lower(trim(COALESCE(email, ''))) LIKE '%@smartworker.local';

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

-- ============================================================================
-- [ج] جدول الدعوات والمكافآت public.referrals (حماية ضد التكرار ودعوة النفس)
-- ============================================================================
CREATE TABLE IF NOT EXISTS public.referrals (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    referrer_profile_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE RESTRICT,
    invited_profile_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE RESTRICT,
    invite_code text NOT NULL,
    status text NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'ELIGIBLE', 'GRANTED', 'REJECTED')),
    reward_days integer NOT NULL DEFAULT 30 CHECK (reward_days > 0 AND reward_days <= 365),
    reward_target text NOT NULL DEFAULT 'REFERRER'
        CHECK (reward_target IN ('REFERRER', 'INVITED', 'BOTH')),
    rewarded_at timestamptz NULL,
    rewarded_by uuid NULL REFERENCES auth.users(id) ON DELETE SET NULL,
    notes text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT referrals_no_self_referral CHECK (referrer_profile_id <> invited_profile_id),
    CONSTRAINT referrals_unique_invited UNIQUE (invited_profile_id)
);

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
        referrer_profile_id = auth.uid()
        OR invited_profile_id = auth.uid()
        OR public.is_admin_uid()
    );

-- لا يُسمح بالكتابة المباشرة من التطبيق؛ جميع التعديلات تمر عبر RPC آمنة (SECURITY DEFINER)
DROP POLICY IF EXISTS referrals_deny_direct_insert ON public.referrals;
CREATE POLICY referrals_deny_direct_insert ON public.referrals
    FOR INSERT TO authenticated WITH CHECK (false);
DROP POLICY IF EXISTS referrals_deny_direct_update ON public.referrals;
CREATE POLICY referrals_deny_direct_update ON public.referrals
    FOR UPDATE TO authenticated USING (false);
DROP POLICY IF EXISTS referrals_deny_direct_delete ON public.referrals;
CREATE POLICY referrals_deny_direct_delete ON public.referrals
    FOR DELETE TO authenticated USING (false);

-- ============================================================================
-- [د] ترحيل آمن وغير هدّام للدعوات الموجودة داخل profiles.display_name ([ref:SW-XXXXXX])
--     (لا يعدّل أو يحذف أي اسم أو حساب مستخدم)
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
    reward_target,
    created_at
)
SELECT
    cm.referrer_id,
    pi.invited_id,
    pi.ref_code,
    CASE WHEN upper(COALESCE(pi.account_status, '')) = 'ACTIVE' THEN 'ELIGIBLE' ELSE 'PENDING' END,
    30,
    'REFERRER',
    COALESCE(pi.created_at, now())
FROM parsed_invited pi
JOIN code_map cm ON cm.invite_code = pi.ref_code
WHERE cm.referrer_id <> pi.invited_id
ON CONFLICT (invited_profile_id) DO NOTHING;

-- ============================================================================
-- [هـ] دالة منح مكافأة الدعوة بذرية كاملة مع منع التكرار ودعوة النفس
-- ============================================================================
CREATE OR REPLACE FUNCTION public.grant_referral_reward(
    p_invited_profile_id uuid,
    p_reward_days integer DEFAULT 30,
    p_reason text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_ref public.referrals%ROWTYPE;
    v_referrer public.profiles%ROWTYPE;
    v_days integer := GREATEST(1, LEAST(COALESCE(p_reward_days, 30), 365));
    v_new_until timestamptz;
BEGIN
    SELECT * INTO v_ref
    FROM public.referrals
    WHERE invited_profile_id = p_invited_profile_id
    FOR UPDATE;

    IF v_ref.id IS NULL THEN
        RAISE EXCEPTION 'Referral record not found for invited profile %', p_invited_profile_id;
    END IF;

    IF v_ref.referrer_profile_id = v_ref.invited_profile_id THEN
        RAISE EXCEPTION 'Self-referral reward is strictly prohibited';
    END IF;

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

    SELECT * INTO v_referrer
    FROM public.profiles
    WHERE id = v_ref.referrer_profile_id
    FOR UPDATE;

    IF v_referrer.id IS NULL THEN
        RAISE EXCEPTION 'Referrer profile not found';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    v_new_until := GREATEST(now(), COALESCE(v_referrer.access_until, now())) + make_interval(days => v_days);

    UPDATE public.profiles
    SET
        account_status = 'ACTIVE',
        access_until = v_new_until,
        updated_at = now()
    WHERE id = v_referrer.id;

    UPDATE public.referrals
    SET
        status = 'GRANTED',
        reward_days = v_days,
        rewarded_at = now(),
        rewarded_by = v_admin_uid,
        notes = COALESCE(NULLIF(trim(p_reason), ''), notes),
        updated_at = now()
    WHERE id = v_ref.id;

    INSERT INTO public.admin_actions (
        admin_user_id,
        user_id,
        action_type,
        old_value,
        new_value,
        reason
    ) VALUES (
        v_admin_uid,
        v_referrer.id,
        'GRANT_REFERRAL_REWARD',
        jsonb_build_object(
            'account_status', v_referrer.account_status,
            'access_until', v_referrer.access_until,
            'referral_status', v_ref.status
        ),
        jsonb_build_object(
            'invited_profile_id', v_ref.invited_profile_id,
            'invite_code', v_ref.invite_code,
            'reward_days', v_days,
            'account_status', 'ACTIVE',
            'access_until', v_new_until
        ),
        COALESCE(NULLIF(trim(p_reason), ''), 'مكافأة دعوة مستخدم جديد')
    );

    RETURN jsonb_build_object(
        'success', true,
        'already_granted', false,
        'referral_id', v_ref.id,
        'referrer_profile_id', v_referrer.id,
        'invited_profile_id', v_ref.invited_profile_id,
        'reward_days', v_days,
        'access_until', v_new_until
    );
END;
$$;

GRANT EXECUTE ON FUNCTION public.grant_referral_reward(uuid, integer, text) TO authenticated;

-- ============================================================================
-- [و] تحديث admin_get_dashboard_snapshot لتنظيف البريد الوهمي وإضافة قائمة referrals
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
                    'email', public.sanitize_real_email(p.email),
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
                    'invite_code', r.invite_code,
                    'status', r.status,
                    'reward_days', r.reward_days,
                    'reward_target', r.reward_target,
                    'rewarded_at', r.rewarded_at,
                    'created_at', r.created_at
                ) ORDER BY r.created_at DESC
            )
            FROM public.referrals r
            JOIN public.profiles rp ON rp.id = r.referrer_profile_id
            JOIN public.profiles ip ON ip.id = r.invited_profile_id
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
