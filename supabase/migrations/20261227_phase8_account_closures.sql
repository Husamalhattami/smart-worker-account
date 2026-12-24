-- Phase 8: Immutable Financial Account Closures & Period Rollover
--
-- Purpose:
--   1) Add locked_closure_uuid column to public.worker_transactions (strictly additive)
--   2) Create public.account_closures table with RLS using direct profiles.auth_user_id = auth.uid()
--      (+ optional profile_auth_identities) — ZERO dependency on is_profile_owned_by_auth_uid
--      and unique index preventing duplicate closures per (user_id, local_worker_key, period_end_ms)
--   3) Add PostgreSQL trigger trg_prevent_locked_period_tx_mutation on public.worker_transactions
--      enforcing closed-period immutability even against raw API / sync calls
--   4) Add atomic SECURITY DEFINER RPC public.close_account_period(...) with auth.uid(),
--      profile ownership, device ownership, and FOR UPDATE lock preventing concurrent double-rollover
--   5) Update public.process_sync_batch preserving 100% of Phases 2–6 security checks:
--        * PAYMENT_REQUEST -> public.submit_manual_payment_request(...) unchanged
--        * PROFILE, COMPANY_SETTINGS (+ work_schedules_json), WORK_SCHEDULE,
--          WORKER (employee_number immutable >= 101), TRANSACTION (with_spending + v_tx_existed + locked_closure_uuid),
--          SALARY_HISTORY, SPENDING_HISTORY, LEAVE, PIECE_TYPE, CURRENCY, ACCOUNT_CLOSURE
--   6) Update public.pull_user_cloud_data preserving all existing keys + adding account_closures
--
-- Safety:
--   * Strictly additive & idempotent — does NOT drop any table, row, balance, or security check.
--   * ZERO dependency on is_profile_owned_by_auth_uid.
--   * Do NOT run on live Supabase until reviewed and approved.

BEGIN;

-- ----------------------------------------------------------------------------
-- 1. Add locked_closure_uuid to public.worker_transactions
-- ----------------------------------------------------------------------------
ALTER TABLE IF EXISTS public.worker_transactions
    ADD COLUMN IF NOT EXISTS locked_closure_uuid uuid;

CREATE INDEX IF NOT EXISTS idx_worker_transactions_locked_closure
    ON public.worker_transactions(user_id, local_worker_key, locked_closure_uuid)
    WHERE locked_closure_uuid IS NOT NULL;

-- ----------------------------------------------------------------------------
-- 2. Create public.account_closures table + RLS + anti-duplicate constraints
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.account_closures (
    client_uuid uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_worker_key text NOT NULL DEFAULT 'default',
    period_start_ms bigint NOT NULL DEFAULT 0,
    period_end_ms bigint NOT NULL CHECK (period_end_ms > 0),
    net_balance_carried_forward double precision NOT NULL DEFAULT 0,
    earned_total double precision NOT NULL DEFAULT 0,
    spending_total double precision NOT NULL DEFAULT 0,
    draw_total double precision NOT NULL DEFAULT 0,
    deposit_total double precision NOT NULL DEFAULT 0,
    absence_deduction_total double precision NOT NULL DEFAULT 0,
    settlement_tx_uuid text NOT NULL DEFAULT '',
    note text NOT NULL DEFAULT '',
    closed_by_user_id text NOT NULL DEFAULT '',
    closed_at_ms bigint NOT NULL DEFAULT 0,
    is_locked boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_account_closures_unique_period_end
    ON public.account_closures(user_id, local_worker_key, period_end_ms);

CREATE INDEX IF NOT EXISTS idx_account_closures_user_worker_end
    ON public.account_closures(user_id, local_worker_key, period_end_ms DESC)
    WHERE is_locked = true;

ALTER TABLE public.account_closures ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.account_closures FROM PUBLIC, anon;
-- Closures are append-only immutable records: SELECT & INSERT only (NO UPDATE/DELETE via client RLS)
GRANT SELECT, INSERT ON TABLE public.account_closures TO authenticated;

DO $$
BEGIN
    DROP POLICY IF EXISTS account_closures_select_own ON public.account_closures;
    DROP POLICY IF EXISTS account_closures_insert_own ON public.account_closures;
    IF to_regclass('public.profile_auth_identities') IS NOT NULL THEN
        EXECUTE $policy$
            CREATE POLICY account_closures_select_own ON public.account_closures
                FOR SELECT TO authenticated
                USING (
                    EXISTS (
                        SELECT 1 FROM public.profiles p
                        WHERE p.id = user_id
                          AND (
                              p.auth_user_id = auth.uid()
                              OR EXISTS (
                                  SELECT 1 FROM public.profile_auth_identities pai
                                  WHERE pai.profile_id = p.id AND pai.auth_user_id = auth.uid()
                              )
                          )
                    )
                )
        $policy$;
        EXECUTE $policy$
            CREATE POLICY account_closures_insert_own ON public.account_closures
                FOR INSERT TO authenticated
                WITH CHECK (
                    EXISTS (
                        SELECT 1 FROM public.profiles p
                        WHERE p.id = user_id
                          AND (
                              p.auth_user_id = auth.uid()
                              OR EXISTS (
                                  SELECT 1 FROM public.profile_auth_identities pai
                                  WHERE pai.profile_id = p.id AND pai.auth_user_id = auth.uid()
                              )
                          )
                    )
                )
        $policy$;
    ELSE
        EXECUTE $policy$
            CREATE POLICY account_closures_select_own ON public.account_closures
                FOR SELECT TO authenticated
                USING (
                    EXISTS (
                        SELECT 1 FROM public.profiles p
                        WHERE p.id = user_id AND p.auth_user_id = auth.uid()
                    )
                )
        $policy$;
        EXECUTE $policy$
            CREATE POLICY account_closures_insert_own ON public.account_closures
                FOR INSERT TO authenticated
                WITH CHECK (
                    EXISTS (
                        SELECT 1 FROM public.profiles p
                        WHERE p.id = user_id AND p.auth_user_id = auth.uid()
                    )
                )
        $policy$;
    END IF;
END;
$$;

-- ----------------------------------------------------------------------------
-- 3. Trigger: enforce closed-period immutability on public.worker_transactions
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.prevent_locked_period_tx_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
DECLARE
    v_user_id uuid;
    v_worker_key text;
    v_tx_ts bigint;
    v_max_closed_ms bigint;
    v_is_closure_commit boolean := (current_setting('app.closure_commit', true) = 'on');
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.locked_closure_uuid IS NOT NULL THEN
            RAISE EXCEPTION 'Locked settlement transaction cannot be deleted';
        END IF;
        SELECT MAX(ac.period_end_ms) INTO v_max_closed_ms
        FROM public.account_closures ac
        WHERE ac.user_id = OLD.user_id
          AND ac.local_worker_key = OLD.local_worker_key
          AND ac.is_locked = true;
        IF v_max_closed_ms IS NOT NULL AND OLD.tx_timestamp <= v_max_closed_ms THEN
            RAISE EXCEPTION 'Cannot delete transaction inside a closed financial period (<= %)', v_max_closed_ms;
        END IF;
        RETURN OLD;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF OLD.locked_closure_uuid IS NOT NULL THEN
            -- Allow idempotent exact no-op replay only
            IF NEW.amount IS DISTINCT FROM OLD.amount
               OR NEW.tx_timestamp IS DISTINCT FROM OLD.tx_timestamp
               OR NEW.type IS DISTINCT FROM OLD.type
               OR NEW.is_deleted IS DISTINCT FROM OLD.is_deleted
               OR NEW.locked_closure_uuid IS DISTINCT FROM OLD.locked_closure_uuid THEN
                RAISE EXCEPTION 'Locked settlement transaction cannot be modified';
            END IF;
            RETURN NEW;
        END IF;
        SELECT MAX(ac.period_end_ms) INTO v_max_closed_ms
        FROM public.account_closures ac
        WHERE ac.user_id = OLD.user_id
          AND ac.local_worker_key = OLD.local_worker_key
          AND ac.is_locked = true;
        IF v_max_closed_ms IS NOT NULL AND OLD.tx_timestamp <= v_max_closed_ms AND NOT v_is_closure_commit THEN
            RAISE EXCEPTION 'Cannot modify transaction inside a closed financial period (<= %)', v_max_closed_ms;
        END IF;
    END IF;

    v_user_id := NEW.user_id;
    v_worker_key := COALESCE(NULLIF(trim(NEW.local_worker_key), ''), 'default');
    v_tx_ts := COALESCE(NEW.tx_timestamp, 0);

    SELECT MAX(ac.period_end_ms) INTO v_max_closed_ms
    FROM public.account_closures ac
    WHERE ac.user_id = v_user_id
      AND ac.local_worker_key = v_worker_key
      AND ac.is_locked = true;

    IF v_max_closed_ms IS NOT NULL AND v_tx_ts <= v_max_closed_ms AND NOT v_is_closure_commit THEN
        IF NEW.locked_closure_uuid IS NULL THEN
            RAISE EXCEPTION 'Cannot insert or move transaction into a closed financial period (<= %)', v_max_closed_ms;
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_prevent_locked_period_tx_mutation ON public.worker_transactions;
CREATE TRIGGER trg_prevent_locked_period_tx_mutation
    BEFORE INSERT OR UPDATE OR DELETE ON public.worker_transactions
    FOR EACH ROW
    EXECUTE FUNCTION public.prevent_locked_period_tx_mutation();

-- ----------------------------------------------------------------------------
-- 4. Atomic SECURITY DEFINER RPC: public.close_account_period(...)
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.close_account_period(
    p_local_user_id uuid,
    p_device_id text,
    p_client_uuid uuid,
    p_local_worker_key text,
    p_period_start_ms bigint,
    p_period_end_ms bigint,
    p_net_balance_carried_forward double precision,
    p_earned_total double precision DEFAULT 0,
    p_spending_total double precision DEFAULT 0,
    p_draw_total double precision DEFAULT 0,
    p_deposit_total double precision DEFAULT 0,
    p_absence_deduction_total double precision DEFAULT 0,
    p_settlement_tx_uuid text DEFAULT '',
    p_note text DEFAULT ''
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
    v_worker_key text := COALESCE(NULLIF(trim(p_local_worker_key), ''), 'default');
    v_existing public.account_closures%ROWTYPE;
    v_max_closed_ms bigint;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    IF to_regprocedure('public.resolve_current_profile(boolean)') IS NOT NULL THEN
        SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    ELSE
        SELECT * INTO v_profile FROM public.profiles WHERE auth_user_id = v_auth_uid LIMIT 1;
    END IF;

    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    IF v_profile.local_user_id IS DISTINCT FROM p_local_user_id THEN
        RAISE EXCEPTION 'Local user id does not match authenticated profile';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.devices d WHERE d.device_id = p_device_id AND d.user_id = v_profile.id
    ) THEN
        RAISE EXCEPTION 'Device is not registered to this account';
    END IF;

    SELECT * INTO v_eval FROM public.compute_effective_profile_access(v_profile);
    IF NOT v_eval.can_write THEN
        RAISE EXCEPTION 'Account is in read-only mode';
    END IF;

    IF p_client_uuid IS NULL OR p_period_end_ms IS NULL OR p_period_end_ms <= 0 THEN
        RAISE EXCEPTION 'Valid client_uuid and period_end_ms are required';
    END IF;

    -- Lock profile row to serialize concurrent period closures across devices
    PERFORM 1 FROM public.profiles WHERE id = v_profile.id FOR UPDATE;

    SELECT * INTO v_existing FROM public.account_closures WHERE client_uuid = p_client_uuid;
    IF v_existing.client_uuid IS NOT NULL THEN
        IF v_existing.user_id IS DISTINCT FROM v_profile.id THEN
            RAISE EXCEPTION 'ACCOUNT_CLOSURE client_uuid belongs to another account';
        END IF;
        -- Idempotent replay
        RETURN to_jsonb(v_existing) || jsonb_build_object('idempotent_replay', true);
    END IF;

    SELECT MAX(ac.period_end_ms) INTO v_max_closed_ms
    FROM public.account_closures ac
    WHERE ac.user_id = v_profile.id
      AND ac.local_worker_key = v_worker_key
      AND ac.is_locked = true;

    IF v_max_closed_ms IS NOT NULL AND p_period_end_ms <= v_max_closed_ms THEN
        RAISE EXCEPTION 'Overlapping or duplicate closure: period_end_ms (%) <= existing locked cutoff (%)',
            p_period_end_ms, v_max_closed_ms;
    END IF;

    INSERT INTO public.account_closures (
        client_uuid, user_id, local_worker_key, period_start_ms, period_end_ms,
        net_balance_carried_forward, earned_total, spending_total, draw_total,
        deposit_total, absence_deduction_total, settlement_tx_uuid, note,
        closed_by_user_id, closed_at_ms, is_locked, updated_at
    )
    VALUES (
        p_client_uuid, v_profile.id, v_worker_key, COALESCE(p_period_start_ms, 0), p_period_end_ms,
        COALESCE(p_net_balance_carried_forward, 0), COALESCE(p_earned_total, 0),
        COALESCE(p_spending_total, 0), COALESCE(p_draw_total, 0),
        COALESCE(p_deposit_total, 0), COALESCE(p_absence_deduction_total, 0),
        COALESCE(p_settlement_tx_uuid, ''), COALESCE(p_note, ''),
        v_auth_uid::text, (EXTRACT(EPOCH FROM now()) * 1000)::bigint, true, now()
    )
    RETURNING * INTO v_existing;

    RETURN to_jsonb(v_existing) || jsonb_build_object('idempotent_replay', false);
END;
$$;

REVOKE ALL ON FUNCTION public.close_account_period(uuid, text, uuid, text, bigint, bigint, double precision, double precision, double precision, double precision, double precision, double precision, text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.close_account_period(uuid, text, uuid, text, bigint, bigint, double precision, double precision, double precision, double precision, double precision, double precision, text, text) TO authenticated;

-- ----------------------------------------------------------------------------
-- 5. Update public.process_sync_batch (preserves 100% of Phases 2–6 + Phase 8)
-- ----------------------------------------------------------------------------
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
                        UPDATE public.profiles
                        SET display_name = COALESCE(NULLIF(v_payload->>'display_name', ''), display_name),
                            phone = COALESCE(NULLIF(v_payload->>'phone', ''), phone),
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
                        -- Append-only immutable financial period closure (DELETE is strictly ignored/rejected)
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
                            -- Reject overlapping closure from another device while acking cleanly to avoid infinite retry storm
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

REVOKE ALL ON FUNCTION public.process_sync_batch(uuid, text, text, jsonb) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.process_sync_batch(uuid, text, text, jsonb) TO authenticated;

-- ----------------------------------------------------------------------------
-- 6. Update public.pull_user_cloud_data (+ account_closures)
-- ----------------------------------------------------------------------------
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

    IF to_regprocedure('public.resolve_current_profile(boolean)') IS NOT NULL THEN
        SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    ELSE
        SELECT * INTO v_profile
        FROM public.profiles
        WHERE auth_user_id = v_auth_uid
        LIMIT 1;
    END IF;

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
        'spending_histories', COALESCE((
            SELECT jsonb_agg(to_jsonb(sh) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM sh.updated_at) * 1000)::bigint) ORDER BY sh.updated_at DESC)
            FROM public.worker_spending_histories sh WHERE sh.user_id = v_profile.id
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
        ), '[]'::jsonb),
        'company_settings', (
            SELECT to_jsonb(cs) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM cs.updated_at) * 1000)::bigint)
            FROM public.company_settings cs WHERE cs.user_id = v_profile.id
        ),
        'work_schedules', COALESCE((
            SELECT jsonb_agg(to_jsonb(ws) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM ws.updated_at) * 1000)::bigint) ORDER BY ws.updated_at DESC)
            FROM public.company_work_schedules ws WHERE ws.user_id = v_profile.id
        ), '[]'::jsonb),
        'account_closures', COALESCE((
            SELECT jsonb_agg(to_jsonb(ac) || jsonb_build_object('updated_at_ms', (EXTRACT(EPOCH FROM ac.updated_at) * 1000)::bigint) ORDER BY ac.period_end_ms DESC)
            FROM public.account_closures ac WHERE ac.user_id = v_profile.id
        ), '[]'::jsonb),
        'employee_registry', jsonb_build_object(
            'next_employee_number', COALESCE(v_profile.next_employee_number, 101),
            'used_employee_numbers', COALESCE(to_jsonb(v_profile.used_employee_numbers), '[]'::jsonb)
        )
    );
END;
$$;

REVOKE ALL ON FUNCTION public.pull_user_cloud_data() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.pull_user_cloud_data() TO authenticated;

COMMIT;
