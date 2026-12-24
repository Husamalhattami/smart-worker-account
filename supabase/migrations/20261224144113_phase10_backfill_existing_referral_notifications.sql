-- Backfill in-app notifications for referral rewards granted before the notification trigger existed.
-- The dedupe key makes this safe to rerun without duplicate user notifications.

INSERT INTO public.user_notifications (
    user_id, notification_type, title, body, data, dedupe_key
)
SELECT
    r.beneficiary_profile_id,
    'REFERRAL_REWARD',
    '🎁 تمت إضافة مكافأة إلى حسابك',
    'مبروك! تمت إضافة ' ||
    CASE upper(COALESCE(r.reward_type, 'OTHER'))
        WHEN 'DAYS' THEN COALESCE(NULLIF(r.reward_days, 0), 0)::text || ' يوم اشتراك إضافي'
        WHEN 'PLAN' THEN 'باقة ' || COALESCE(NULLIF(r.reward_plan_name, ''), NULLIF(r.reward_value, ''), 'اشتراك')
        WHEN 'POINTS' THEN COALESCE(NULLIF(r.points_granted, 0), 0)::text || ' نقطة مكافأة'
        ELSE COALESCE(NULLIF(r.reward_value, ''), 'مكافأة')
    END || ' إلى حسابك بنجاح.' ||
    CASE WHEN COALESCE(NULLIF(trim(r.reward_reason), ''), '') <> ''
         THEN ' السبب: ' || trim(r.reward_reason) || '.'
         ELSE '' END,
    jsonb_build_object(
        'referral_id', r.id,
        'reward_type', r.reward_type,
        'reward_value', r.reward_value,
        'reward_days', r.reward_days,
        'reward_plan_name', r.reward_plan_name,
        'points_granted', r.points_granted,
        'reason', r.reward_reason,
        'rewarded_at', r.rewarded_at
    ),
    'referral_reward:' || r.id::text
FROM public.referrals r
WHERE r.status = 'GRANTED'
  AND r.beneficiary_profile_id IS NOT NULL
ON CONFLICT (dedupe_key) DO NOTHING;
