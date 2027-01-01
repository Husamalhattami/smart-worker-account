-- ============================================================================
-- نسخة احتياطية للنسخة السابعة المعاملات من submit_manual_payment_request
-- التي حُذفت من قاعدة الإنتاج (uhltmyilhsjusssvughr) بتاريخ 2026-12-30.
-- السبب: التطبيق يستدعي النسخة ذات الستة معاملات فقط (SupabaseClient.kt:3041)
--        وهذه النسخة غير مستدعاة من أي مكان = كود ميت يسبب التباساً.
-- للإرجاع: نفّذ هذا الملف.
-- ============================================================================

CREATE OR REPLACE FUNCTION public.submit_manual_payment_request(p_client_uuid uuid, p_local_user_id uuid, p_plan_code text, p_amount numeric, p_currency text DEFAULT 'YER'::text, p_transfer_reference text DEFAULT ''::text, p_user_note text DEFAULT ''::text)
 RETURNS jsonb
 LANGUAGE plpgsql
 SECURITY DEFINER
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_user public.profiles%ROWTYPE;
    v_payment public.payments%ROWTYPE;
    v_plan public.subscription_plans%ROWTYPE;
    v_expected_amount numeric(12,2);
    v_expected_currency text;
BEGIN
    IF auth.uid() IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;
    IF p_client_uuid IS NULL THEN
        RAISE EXCEPTION 'Payment request identifier is required';
    END IF;

    SELECT * INTO v_user
    FROM public.profiles
    WHERE auth_user_id=auth.uid()
      AND (p_local_user_id IS NULL OR local_user_id=p_local_user_id)
    LIMIT 1;

    IF v_user.id IS NULL THEN
        SELECT * INTO v_user
        FROM public.profiles
        WHERE auth_user_id=auth.uid()
        LIMIT 1;
    END IF;
    IF v_user.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    SELECT * INTO v_plan
    FROM public.subscription_plans
    WHERE code=p_plan_code AND is_active=true
    LIMIT 1;
    IF v_plan.id IS NULL THEN
        RAISE EXCEPTION 'Subscription plan not found or inactive';
    END IF;

    v_expected_amount := ROUND(v_plan.price * (1 - COALESCE(v_plan.discount_percent,0) / 100), 2);
    v_expected_currency := COALESCE(NULLIF(trim(v_plan.currency),''),'YER');

    INSERT INTO public.payments(
        client_uuid,user_id,plan_id,plan_code,plan_name,billing_period,
        amount,currency,currency_name,currency_symbol,transfer_reference,user_note
    )
    VALUES(
        p_client_uuid,v_user.id,v_plan.id,v_plan.code,v_plan.name,v_plan.billing_period,
        v_expected_amount,v_expected_currency,
        COALESCE(NULLIF(v_plan.currency_name,''),v_expected_currency),
        COALESCE(NULLIF(v_plan.currency_symbol,''),v_expected_currency),
        COALESCE(p_transfer_reference,''),COALESCE(p_user_note,'')
    )
    ON CONFLICT(client_uuid) DO UPDATE
       SET transfer_reference=EXCLUDED.transfer_reference,
           user_note=EXCLUDED.user_note,
           updated_at=now()
       WHERE payments.user_id=EXCLUDED.user_id
         AND payments.plan_id=EXCLUDED.plan_id
         AND payments.amount=EXCLUDED.amount
         AND payments.currency=EXCLUDED.currency
         AND payments.status IN ('PENDING','PENDING_REVIEW')
    RETURNING * INTO v_payment;

    IF v_payment.id IS NULL THEN
        RAISE EXCEPTION 'Payment request identifier already exists or cannot be changed';
    END IF;

    UPDATE public.profiles
    SET account_status='PENDING_PAYMENT',updated_at=now()
    WHERE id=v_user.id
      AND account_status IN ('TRIAL','EXPIRED','GRACE_PERIOD','PENDING_PAYMENT');

    RETURN jsonb_build_object(
        'payment_id',v_payment.id,
        'client_uuid',v_payment.client_uuid,
        'amount',v_payment.amount,
        'currency',v_payment.currency,
        'status',v_payment.status,
        'admin_whatsapp_number',(
            SELECT admin_whatsapp_number
            FROM public.trial_config WHERE id=true
        )
    );
END;
$function$;
