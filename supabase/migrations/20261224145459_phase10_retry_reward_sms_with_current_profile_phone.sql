-- Allow admin retry to refresh an invalid historical recipient from the beneficiary's current profile phone.
-- The row is still retryable only when FAILED, authorized, from SMART_WORKER_ACCOUNT,
-- and below the configured retry limit.

CREATE OR REPLACE FUNCTION public.admin_retry_reward_sms(
    p_sms_request_id uuid,
    p_reason text DEFAULT 'إعادة محاولة إرسال رسالة المكافأة'
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_admin_uid uuid := public.require_admin_uid();
    v_sms public.reward_sms_requests%ROWTYPE;
    v_reason text := COALESCE(NULLIF(trim(p_reason), ''), 'إعادة محاولة إرسال رسالة المكافأة');
    v_phone_digits text;
    v_profile_phone text := '';
    v_phone_updated boolean := false;
BEGIN
    SELECT *
    INTO v_sms
    FROM public.reward_sms_requests
    WHERE id = p_sms_request_id
    FOR UPDATE;

    IF v_sms.id IS NULL THEN
        RAISE EXCEPTION 'SMS request not found';
    END IF;

    IF v_sms.is_authorized IS DISTINCT FROM true
       OR v_sms.source_app IS DISTINCT FROM 'SMART_WORKER_ACCOUNT' THEN
        RAISE EXCEPTION 'Unauthorized reward SMS request cannot be retried';
    END IF;

    IF v_sms.status IN ('PROCESSING', 'SENDING', 'SENT') THEN
        RETURN jsonb_build_object(
            'success', false,
            'message', 'لا يمكن إعادة محاولة هذا الطلب في حالته الحالية.',
            'status', v_sms.status
        );
    END IF;

    IF v_sms.status <> 'FAILED' THEN
        RETURN jsonb_build_object(
            'success', false,
            'message', 'يُسمح بإعادة المحاولة للطلبات الفاشلة فقط.',
            'status', v_sms.status
        );
    END IF;

    IF COALESCE(v_sms.max_retries, 0) > 0
       AND COALESCE(v_sms.retry_count, 0) >= v_sms.max_retries THEN
        RETURN jsonb_build_object(
            'success', false,
            'message', 'تم تجاوز الحد الأقصى لمحاولات الإرسال.',
            'status', v_sms.status
        );
    END IF;

    v_phone_digits := regexp_replace(COALESCE(v_sms.phone, ''), '[^0-9]', '', 'g');

    -- If the original phone was invalid, use the beneficiary's current profile phone
    -- only after validating the same Yemen mobile format used by the grant RPC.
    IF v_sms.phone ~ '[A-Za-z@]'
       OR v_phone_digits !~ '^(967)?7[0-9]{8}$' THEN
        SELECT trim(COALESCE(p.phone, ''))
        INTO v_profile_phone
        FROM public.profiles p
        WHERE p.id = v_sms.beneficiary_profile_id;

        v_phone_digits := regexp_replace(COALESCE(v_profile_phone, ''), '[^0-9]', '', 'g');

        IF v_profile_phone = ''
           OR v_profile_phone ~ '[A-Za-z@]'
           OR v_phone_digits !~ '^(967)?7[0-9]{8}$' THEN
            RETURN jsonb_build_object(
                'success', false,
                'invalid_phone', true,
                'message', 'لا يمكن إعادة إرسال الرسالة لأن رقم الهاتف الحالي للمستفيد غير صالح. صحّح رقم الهاتف أولاً.',
                'status', v_sms.status
            );
        END IF;

        UPDATE public.reward_sms_requests
        SET phone = v_profile_phone,
            updated_at = now()
        WHERE id = v_sms.id;

        v_sms.phone := v_profile_phone;
        v_phone_updated := true;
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
    )
    VALUES (
        v_admin_uid,
        v_sms.beneficiary_profile_id,
        'RETRY_REWARD_SMS',
        jsonb_build_object(
            'sms_request_uuid', v_sms.id,
            'request_id', v_sms.request_id,
            'old_status', v_sms.status
        ),
        jsonb_build_object(
            'sms_request_uuid', v_sms.id,
            'request_id', v_sms.request_id,
            'new_status', 'RETRY',
            'phone_updated_from_profile', v_phone_updated
        ),
        v_reason
    );

    RETURN jsonb_build_object(
        'success', true,
        'sms_request_uuid', v_sms.id,
        'request_id', v_sms.request_id,
        'status', 'RETRY',
        'retry_count', v_sms.retry_count,
        'max_retries', v_sms.max_retries,
        'phone_updated_from_profile', v_phone_updated
    );
END;
$function$;
