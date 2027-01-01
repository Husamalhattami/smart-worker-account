-- ============================================================================
-- 20270101_disable_phone_verification_gate.sql
--
-- الغرض: تطبيق قرار المالك بإلغاء إلزامية التحقق من رقم الهاتف على قاعدة بيانات
--        شغّالة بالفعل. تعديل ملف الهجرة القديم لا يُعيد تنفيذ دواله، لذلك يُعاد
--        تعريف الدالتين المتأثرتين هنا بنفس النسخة المعدّلة.
--
-- السلامة: CREATE OR REPLACE فقط — لا حذف جداول ولا أعمدة ولا بيانات. آمن التكرار.
--
-- الدوال: public.build_account_status_payload — public.process_sync_batch
-- التنفيذ: Supabase → SQL Editor → الصق الملف كاملاً → Run.
-- ============================================================================

BEGIN;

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
    v_phone_digits text;
    v_is_phone_verified boolean;
BEGIN
    SELECT * INTO v_eval FROM public.compute_effective_profile_access(p_profile);

    v_phone_digits := public.normalize_phone_digits(COALESCE(p_profile.phone, ''));
    v_is_phone_verified := COALESCE(p_profile.phone_verified, false)
        AND public.is_valid_yemen_phone_digits(v_phone_digits);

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
        'phone_verified', v_is_phone_verified,
        'phone_verified_at', CASE WHEN v_is_phone_verified AND p_profile.phone_verified_at IS NOT NULL THEN (EXTRACT(EPOCH FROM p_profile.phone_verified_at) * 1000)::bigint ELSE NULL END,
        'requires_phone_verification', false, -- Mandatory phone verification disabled per owner decision (columns/data preserved)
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
    v_device_owned boolean := false;
    v_event jsonb;
    v_event_id uuid;
    v_entity_type text;
    v_operation text;
    v_local_key text;
    v_client_created_ms bigint;
    v_payload jsonb;
    v_inserted_event_id uuid;
    v_existing_event_user_id uuid;
    v_existing_event_device_id text;
    v_acked jsonb := '[]'::jsonb;
    v_deferred jsonb := '[]'::jsonb;
    v_client_uuid uuid;
    v_new_ops integer := 0;
    v_tx_existed boolean := false;
    v_plan_id_text text;
    v_plan_uuid uuid;
    v_worker_key text;
    v_worker_archived boolean;
    v_existing_worker public.worker_accounts%ROWTYPE;
    v_active_workers_count integer;
    v_allowed_workers integer;
    v_incoming_updated_ms bigint;
    v_incoming_updated_ts timestamptz;
    v_spending_amount double precision;
    v_incoming_emp_number integer;
    v_work_schedules_json text;
    v_schedule_days integer[];
    v_locked_closure_uuid uuid;
    v_period_end_ms bigint;
    v_max_closed_ms bigint;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF to_regprocedure('public.resolve_current_profile(boolean)') IS NOT NULL THEN
        SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    ELSE
        SELECT * INTO v_profile
        FROM public.profiles
        WHERE auth_user_id = v_auth_uid
        LIMIT 1;
    END IF;

    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not bootstrapped yet';
    END IF;

    IF p_local_user_id IS NULL THEN
        RAISE EXCEPTION 'Local user id is required';
    END IF;

    IF v_profile.local_user_id IS DISTINCT FROM p_local_user_id THEN
        RAISE EXCEPTION 'Local user id does not match authenticated profile';
    END IF;

    IF p_device_id IS NULL OR length(trim(p_device_id)) = 0 THEN
        RAISE EXCEPTION 'Device id is required';
    END IF;

    SELECT EXISTS (
        SELECT 1
        FROM public.devices d
        WHERE d.device_id = p_device_id
          AND d.user_id = v_profile.id
    ) INTO v_device_owned;

    IF NOT v_device_owned THEN
        RAISE EXCEPTION 'Device is not registered to this account';
    END IF;

    SELECT * INTO v_eval FROM public.compute_effective_profile_access(v_profile);

    IF p_events IS NOT NULL AND jsonb_typeof(p_events) = 'array' THEN
        FOR v_event IN SELECT * FROM jsonb_array_elements(p_events)
        LOOP
            v_event_id := NULLIF(trim(COALESCE(v_event->>'event_id', '')), '')::uuid;
            IF v_event_id IS NULL THEN
                RAISE EXCEPTION 'Event id is required';
            END IF;

            v_entity_type := upper(trim(COALESCE(v_event->>'entity_type', '')));
            v_operation := upper(trim(COALESCE(v_event->>'operation', 'UPSERT')));
            v_local_key := COALESCE(v_event->>'local_entity_key', '');
            v_client_created_ms := COALESCE((v_event->>'created_at')::bigint, (EXTRACT(EPOCH FROM now()) * 1000)::bigint);
            v_payload := COALESCE(v_event->'payload', '{}'::jsonb);

            IF v_entity_type NOT IN (
                'PROFILE',
                'COMPANY_SETTINGS',
                'WORK_SCHEDULE',
                'WORKER',
                'TRANSACTION',
                'SALARY_HISTORY',
                'SPENDING_HISTORY',
                'LEAVE',
                'PIECE_TYPE',
                'CURRENCY',
                'ACCOUNT_CLOSURE',
                'PAYMENT_REQUEST'
            ) THEN
                RAISE EXCEPTION 'Unsupported entity_type: %', v_entity_type;
            END IF;

            IF v_operation NOT IN ('UPSERT', 'DELETE', 'HEARTBEAT') THEN
                RAISE EXCEPTION 'Unsupported operation: %', v_operation;
            END IF;

            -- Mandatory phone_verified server gate disabled per owner decision (columns/data preserved).
            -- Email accounts can sync operational data directly without phone OTP verification.

            IF v_operation <> 'HEARTBEAT'
               AND v_entity_type NOT IN ('PROFILE', 'PAYMENT_REQUEST')
               AND NOT v_eval.can_write THEN
                v_deferred := v_deferred || to_jsonb(v_event_id::text);
                CONTINUE;
            END IF;

            v_incoming_updated_ms := COALESCE(NULLIF((v_payload->>'updated_at_ms')::bigint, 0), v_client_created_ms);
            v_incoming_updated_ts := LEAST(to_timestamp(v_incoming_updated_ms / 1000.0), now() + interval '1 day');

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

            IF v_inserted_event_id IS NULL THEN
                SELECT se.user_id, se.device_id
                INTO v_existing_event_user_id, v_existing_event_device_id
                FROM public.sync_events se
                WHERE se.event_id = v_event_id;

                IF v_existing_event_user_id IS DISTINCT FROM v_profile.id
                   OR v_existing_event_device_id IS DISTINCT FROM p_device_id THEN
                    RAISE EXCEPTION 'event_id already belongs to another account or device';
                END IF;

                v_acked := v_acked || to_jsonb(v_event_id::text);
                CONTINUE;
            END IF;

            IF v_operation <> 'HEARTBEAT' THEN
                CASE v_entity_type
                    WHEN 'PROFILE' THEN
                        -- لا يُسمح لحدث PROFILE بتغيير phone أو phone_verified دون التحقق بـ OTP
                        UPDATE public.profiles
                        SET display_name = COALESCE(NULLIF(v_payload->>'display_name', ''), display_name),
                            email = COALESCE(NULLIF(v_payload->>'email', ''), email),
                            app_version = COALESCE(NULLIF(p_app_version, ''), app_version),
                            updated_at = now()
                        WHERE id = v_profile.id;

                    WHEN 'COMPANY_SETTINGS' THEN
                        v_work_schedules_json := COALESCE(NULLIF(trim(v_payload->>'work_schedules_json'), ''), '[]');
                        INSERT INTO public.company_settings (
                            user_id, company_name, work_start_time, work_end_time,
                            work_days_per_week, daily_shift_hours, address, phone, email, notes,
                            work_schedules_json, updated_at
                        )
                        VALUES (
                            v_profile.id,
                            COALESCE(v_payload->>'company_name', ''),
                            COALESCE(NULLIF(trim(v_payload->>'work_start_time'), ''), '08:00'),
                            COALESCE(NULLIF(trim(v_payload->>'work_end_time'), ''), '17:00'),
                            GREATEST(1, LEAST(7, COALESCE((v_payload->>'work_days_per_week')::integer, 6))),
                            GREATEST(1, LEAST(24, COALESCE((v_payload->>'daily_shift_hours')::integer, 8))),
                            COALESCE(v_payload->>'address', ''),
                            COALESCE(v_payload->>'phone', ''),
                            COALESCE(v_payload->>'email', ''),
                            COALESCE(v_payload->>'notes', ''),
                            v_work_schedules_json,
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (user_id) DO UPDATE
                        SET company_name = EXCLUDED.company_name,
                            work_start_time = EXCLUDED.work_start_time,
                            work_end_time = EXCLUDED.work_end_time,
                            work_days_per_week = EXCLUDED.work_days_per_week,
                            daily_shift_hours = EXCLUDED.daily_shift_hours,
                            address = EXCLUDED.address,
                            phone = EXCLUDED.phone,
                            email = EXCLUDED.email,
                            notes = EXCLUDED.notes,
                            work_schedules_json = EXCLUDED.work_schedules_json,
                            updated_at = EXCLUDED.updated_at
                        WHERE (EXTRACT(EPOCH FROM public.company_settings.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                        PERFORM public.sync_work_schedules_from_json(
                            v_profile.id, v_work_schedules_json, v_incoming_updated_ts
                        );

                    WHEN 'WORK_SCHEDULE' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for WORK_SCHEDULE';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.company_work_schedules cws
                            WHERE cws.client_uuid = v_client_uuid AND cws.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'WORK_SCHEDULE client_uuid belongs to another account';
                        END IF;
                        SELECT COALESCE(array_agg(DISTINCT (elem)::integer ORDER BY (elem)::integer), ARRAY[]::integer[])
                        INTO v_schedule_days
                        FROM jsonb_array_elements_text(
                            CASE WHEN jsonb_typeof(v_payload->'days_of_week') = 'array' THEN v_payload->'days_of_week' ELSE '[]'::jsonb END
                        ) AS elem
                        WHERE elem ~ '^[1-7]$';
                        INSERT INTO public.company_work_schedules (
                            client_uuid, user_id, name, hours_per_day, days_of_week, is_active, is_deleted, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            COALESCE(v_payload->>'name', ''),
                            LEAST(24.0, GREATEST(0.5, COALESCE((v_payload->>'hours_per_day')::double precision, 12.0))),
                            v_schedule_days,
                            COALESCE((v_payload->>'is_active')::boolean, true),
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET name = EXCLUDED.name,
                            hours_per_day = EXCLUDED.hours_per_day,
                            days_of_week = EXCLUDED.days_of_week,
                            is_active = EXCLUDED.is_active,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.company_work_schedules.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.company_work_schedules.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'ACCOUNT_CLOSURE' THEN
                        IF v_operation = 'DELETE' THEN
                            RAISE EXCEPTION 'ACCOUNT_CLOSURE records are immutable and cannot be deleted';
                        END IF;
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        v_period_end_ms := COALESCE((v_payload->>'period_end_ms')::bigint, 0);
                        v_worker_key := COALESCE(NULLIF(trim(v_payload->>'local_worker_key'), ''), NULLIF(trim(v_local_key), ''), 'default');
                        IF v_client_uuid IS NULL OR v_period_end_ms <= 0 THEN
                            RAISE EXCEPTION 'client_uuid and positive period_end_ms are required for ACCOUNT_CLOSURE';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.account_closures ac
                            WHERE ac.client_uuid = v_client_uuid AND ac.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'ACCOUNT_CLOSURE client_uuid belongs to another account';
                        END IF;
                        PERFORM 1 FROM public.profiles WHERE id = v_profile.id FOR UPDATE;
                        SELECT MAX(ac.period_end_ms) INTO v_max_closed_ms
                        FROM public.account_closures ac
                        WHERE ac.user_id = v_profile.id
                          AND ac.local_worker_key = v_worker_key
                          AND ac.is_locked = true
                          AND ac.client_uuid <> v_client_uuid;
                        IF v_max_closed_ms IS NOT NULL AND v_period_end_ms <= v_max_closed_ms THEN
                            v_acked := v_acked || to_jsonb(v_event_id::text);
                            CONTINUE;
                        END IF;
                        INSERT INTO public.account_closures (
                            client_uuid, user_id, local_worker_key, period_start_ms, period_end_ms,
                            net_balance_carried_forward, earned_total, spending_total, draw_total,
                            deposit_total, absence_deduction_total, settlement_tx_uuid, note,
                            closed_by_user_id, closed_at_ms, is_locked, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            v_worker_key,
                            COALESCE((v_payload->>'period_start_ms')::bigint, 0),
                            v_period_end_ms,
                            COALESCE((v_payload->>'net_balance_carried_forward')::double precision, 0),
                            COALESCE((v_payload->>'earned_total')::double precision, 0),
                            COALESCE((v_payload->>'spending_total')::double precision, 0),
                            COALESCE((v_payload->>'draw_total')::double precision, 0),
                            COALESCE((v_payload->>'deposit_total')::double precision, 0),
                            COALESCE((v_payload->>'absence_deduction_total')::double precision, 0),
                            COALESCE(v_payload->>'settlement_tx_uuid', ''),
                            COALESCE(v_payload->>'note', ''),
                            v_auth_uid::text,
                            COALESCE((v_payload->>'closed_at_ms')::bigint, v_incoming_updated_ms),
                            true,
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO NOTHING;

                    WHEN 'WORKER' THEN
                        v_incoming_emp_number := NULLIF((v_payload->>'employee_number')::integer, 0);
                        IF v_incoming_emp_number IS NOT NULL AND v_incoming_emp_number < 101 THEN
                            v_incoming_emp_number := NULL;
                        END IF;
                        INSERT INTO public.worker_accounts (
                            user_id, local_worker_key, employee_name, work_mode, monthly_salary,
                            currency, standard_spending_amount, opening_balance, start_work_date,
                            stop_work_date, is_work_paused, is_spending_deducted_from_salary,
                            employee_number, contact_phone, contact_email, employee_notes,
                            is_archived, is_deleted, updated_at
                        )
                        VALUES (
                            v_profile.id,
                            COALESCE(NULLIF(trim(v_payload->>'local_worker_key'), ''), NULLIF(trim(v_local_key), ''), 'default'),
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
                            v_incoming_emp_number,
                            COALESCE(v_payload->>'contact_phone', ''),
                            COALESCE(v_payload->>'contact_email', ''),
                            COALESCE(v_payload->>'employee_notes', ''),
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
                            employee_number = CASE
                                WHEN public.worker_accounts.employee_number IS NOT NULL AND public.worker_accounts.employee_number >= 101
                                    THEN public.worker_accounts.employee_number
                                ELSE EXCLUDED.employee_number
                            END,
                            contact_phone = EXCLUDED.contact_phone,
                            contact_email = EXCLUDED.contact_email,
                            employee_notes = EXCLUDED.employee_notes,
                            is_archived = COALESCE((v_payload->>'is_archived')::boolean, public.worker_accounts.is_archived),
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE (EXTRACT(EPOCH FROM public.worker_accounts.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'TRANSACTION' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for TRANSACTION';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_transactions wt
                            WHERE wt.client_uuid = v_client_uuid AND wt.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'TRANSACTION client_uuid belongs to another account';
                        END IF;
                        SELECT EXISTS (
                            SELECT 1 FROM public.worker_transactions wt
                            WHERE wt.client_uuid = v_client_uuid AND wt.user_id = v_profile.id
                        ) INTO v_tx_existed;
                        BEGIN
                            v_locked_closure_uuid := NULLIF(trim(COALESCE(v_payload->>'locked_closure_uuid', '')), '')::uuid;
                        EXCEPTION WHEN OTHERS THEN
                            v_locked_closure_uuid := NULL;
                        END;

                        INSERT INTO public.worker_transactions (
                            client_uuid, user_id, local_worker_key, type, amount, tx_timestamp,
                            voice_text, piece_name, piece_quantity, piece_unit_price, with_spending,
                            locked_closure_uuid, is_deleted, updated_at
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
                            COALESCE((v_payload->>'with_spending')::boolean, true),
                            v_locked_closure_uuid,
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
                            with_spending = EXCLUDED.with_spending,
                            locked_closure_uuid = COALESCE(public.worker_transactions.locked_closure_uuid, EXCLUDED.locked_closure_uuid),
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.worker_transactions.user_id = v_profile.id
                          AND public.worker_transactions.locked_closure_uuid IS NULL
                          AND (EXTRACT(EPOCH FROM public.worker_transactions.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                        IF v_operation = 'UPSERT' AND NOT v_tx_existed THEN
                            v_new_ops := v_new_ops + 1;
                        END IF;

                    WHEN 'SALARY_HISTORY' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for SALARY_HISTORY';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_salary_histories sh
                            WHERE sh.client_uuid = v_client_uuid AND sh.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'SALARY_HISTORY client_uuid belongs to another account';
                        END IF;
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
                        WHERE public.worker_salary_histories.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.worker_salary_histories.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'SPENDING_HISTORY' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for SPENDING_HISTORY';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_spending_histories sph
                            WHERE sph.client_uuid = v_client_uuid AND sph.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'SPENDING_HISTORY client_uuid belongs to another account';
                        END IF;
                        v_spending_amount := COALESCE((v_payload->>'daily_amount')::double precision, 0);
                        IF v_operation = 'UPSERT' AND v_spending_amount < 0 THEN
                            RAISE EXCEPTION 'daily_amount must be non-negative';
                        END IF;
                        INSERT INTO public.worker_spending_histories (
                            client_uuid, user_id, local_worker_key, daily_amount,
                            effective_start_date, note, is_deleted, updated_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            COALESCE(NULLIF(trim(v_payload->>'local_worker_key'), ''), NULLIF(trim(v_local_key), ''), 'default'),
                            v_spending_amount,
                            COALESCE((v_payload->>'effective_start_date')::bigint, 0),
                            COALESCE(v_payload->>'note', ''),
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            v_incoming_updated_ts
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET local_worker_key = EXCLUDED.local_worker_key,
                            daily_amount = EXCLUDED.daily_amount,
                            effective_start_date = EXCLUDED.effective_start_date,
                            note = EXCLUDED.note,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.worker_spending_histories.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.worker_spending_histories.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'LEAVE' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for LEAVE';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_leaves wl
                            WHERE wl.client_uuid = v_client_uuid AND wl.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'LEAVE client_uuid belongs to another account';
                        END IF;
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
                        WHERE public.worker_leaves.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.worker_leaves.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

                    WHEN 'PIECE_TYPE' THEN
                        v_client_uuid := NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid;
                        IF v_client_uuid IS NULL THEN
                            RAISE EXCEPTION 'client_uuid is required for PIECE_TYPE';
                        END IF;
                        IF EXISTS (
                            SELECT 1 FROM public.worker_piece_types pt
                            WHERE pt.client_uuid = v_client_uuid AND pt.user_id <> v_profile.id
                        ) THEN
                            RAISE EXCEPTION 'PIECE_TYPE client_uuid belongs to another account';
                        END IF;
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
                        WHERE public.worker_piece_types.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.worker_piece_types.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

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
                        IF v_operation = 'UPSERT' THEN
                            v_client_uuid := COALESCE(NULLIF(trim(COALESCE(v_payload->>'client_uuid', '')), '')::uuid, v_event_id);
                            v_plan_id_text := NULLIF(trim(COALESCE(v_payload->>'plan_id', '')), '');
                            IF v_plan_id_text IS NOT NULL
                               AND v_plan_id_text ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' THEN
                                v_plan_uuid := v_plan_id_text::uuid;
                            ELSE
                                v_plan_uuid := NULL;
                            END IF;

                            PERFORM public.submit_manual_payment_request(
                                p_client_uuid => v_client_uuid,
                                p_plan_id => v_plan_uuid,
                                p_plan_code => COALESCE(v_payload->>'plan_code', ''),
                                p_billing_period => COALESCE(NULLIF(trim(v_payload->>'billing_period'), ''), 'MONTHLY'),
                                p_transfer_reference => COALESCE(v_payload->>'transfer_reference', ''),
                                p_user_note => COALESCE(v_payload->>'user_note', '')
                            );
                        END IF;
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

COMMIT;

-- تحقّق: يجب أن يعود requires_phone_verification = false
-- SELECT public.build_account_status_payload(p)->>'requires_phone_verification'
-- FROM public.profiles p LIMIT 5;
