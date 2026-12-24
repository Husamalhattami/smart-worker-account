CREATE OR REPLACE FUNCTION public.admin_reject_payment(
    p_payment_id uuid,
    p_reason text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_payment public.payments%ROWTYPE;
    v_profile public.profiles%ROWTYPE;
    v_cfg public.trial_config%ROWTYPE;
    v_active_expires timestamptz;
    v_restored_status text;
    v_trial_mode text;
    v_trial_time_valid boolean;
    v_trial_ops_valid boolean;
BEGIN
    SELECT * INTO v_payment
    FROM public.payments
    WHERE id = p_payment_id
    FOR UPDATE;

    IF v_payment.id IS NULL THEN
        RAISE EXCEPTION 'Payment not found';
    END IF;

    IF v_payment.status <> 'PENDING_REVIEW' THEN
        RAISE EXCEPTION 'Payment is not awaiting review';
    END IF;

    SELECT * INTO v_profile
    FROM public.profiles
    WHERE id = v_payment.user_id
    FOR UPDATE;

    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Payment owner profile not found';
    END IF;

    UPDATE public.payments
    SET status = 'REJECTED',
        admin_rejection_reason = COALESCE(p_reason, ''),
        reviewed_by = v_admin_uid,
        reviewed_at = now(),
        updated_at = now()
    WHERE id = v_payment.id
      AND status = 'PENDING_REVIEW';

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Payment review state changed; rejection cancelled';
    END IF;

    -- Keep the account locked if another payment is still awaiting review.
    IF EXISTS (
        SELECT 1
        FROM public.payments
        WHERE user_id = v_payment.user_id
          AND id <> v_payment.id
          AND status = 'PENDING_REVIEW'
    ) THEN
        v_restored_status := 'PENDING_PAYMENT';
    ELSE
        -- Restore a still-valid paid subscription before falling back to trial/grace.
        SELECT max(s.expires_at)
        INTO v_active_expires
        FROM public.subscriptions s
        WHERE s.user_id = v_payment.user_id
          AND s.status = 'ACTIVE'
          AND s.expires_at > now();

        IF v_active_expires IS NOT NULL THEN
            v_restored_status := 'ACTIVE';
        ELSIF v_profile.grace_until IS NOT NULL
              AND v_profile.grace_until > now() THEN
            v_restored_status := 'GRACE_PERIOD';
        ELSE
            SELECT * INTO v_cfg
            FROM public.trial_config
            WHERE id IS TRUE
            LIMIT 1;

            v_trial_mode := COALESCE(v_cfg.trial_mode, 'BOTH_FIRST_EXPIRES');
            IF v_trial_mode NOT IN ('DAYS', 'OPERATIONS', 'BOTH_FIRST_EXPIRES') THEN
                v_trial_mode := 'BOTH_FIRST_EXPIRES';
            END IF;

            v_trial_time_valid :=
                v_trial_mode NOT IN ('DAYS', 'BOTH_FIRST_EXPIRES')
                OR (v_profile.trial_ends_at IS NOT NULL AND v_profile.trial_ends_at > now());

            v_trial_ops_valid :=
                v_trial_mode NOT IN ('OPERATIONS', 'BOTH_FIRST_EXPIRES')
                OR v_profile.trial_operations_limit IS NULL
                OR v_profile.trial_operations_limit <= 0
                OR v_profile.trial_operations_used < v_profile.trial_operations_limit;

            v_restored_status := CASE
                WHEN v_trial_time_valid AND v_trial_ops_valid THEN 'TRIAL'
                ELSE 'EXPIRED'
            END;
        END IF;
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    UPDATE public.profiles
    SET account_status = v_restored_status,
        access_until = CASE
            WHEN v_restored_status = 'ACTIVE' AND v_active_expires IS NOT NULL
            THEN GREATEST(access_until, v_active_expires)
            ELSE access_until
        END,
        updated_at = now()
    WHERE id = v_payment.user_id;

    INSERT INTO public.admin_actions(
        admin_user_id, target_user_id, action_type, new_status, details
    )
    VALUES(
        v_admin_uid, v_payment.user_id, 'REJECT_PAYMENT', v_restored_status,
        jsonb_build_object(
            'payment_id', p_payment_id,
            'reason', COALESCE(p_reason, ''),
            'restored_account_status', v_restored_status,
            'another_pending_payment', v_restored_status = 'PENDING_PAYMENT'
        )
    );

    RETURN jsonb_build_object(
        'ok', true,
        'status', 'REJECTED',
        'restored_account_status', v_restored_status
    );
END;
$function$;
