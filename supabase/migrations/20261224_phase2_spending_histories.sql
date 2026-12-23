-- Phase 2: Spending Histories Table, RLS & Hardened Sync RPCs (Idempotent)
-- Purpose:
--   1) Create public.worker_spending_histories matching Room SpendingHistory entity
--      and existing public.worker_salary_histories conventions.
--   2) Enable RLS with direct ownership policy via public.profiles + auth.uid()
--      (and public.profile_auth_identities when present) — NO dependency on missing helper functions.
--   3) Update public.process_sync_batch to support SPENDING_HISTORY while preserving
--      ALL existing security checks:
--        * Authenticated session check (auth.uid())
--        * p_local_user_id matches authenticated profile.local_user_id
--        * p_device_id is registered to the authenticated profile (public.devices)
--        * Explicit entity_type & operation allow-lists
--        * Prevent event_id reuse across different accounts or devices
--        * Prevent cross-account client_uuid overwrites on all child tables
--        * Subscription / read-only write enforcement (v_eval.can_write)
--        * Enterprise worker limit enforcement
--        * Phase 1 worker_transactions.with_spending preserved untouched
--   4) Update public.pull_user_cloud_data to add spending_histories while keeping
--      every existing key and payload shape unchanged.
--
-- Safety:
--   * Does NOT drop or recreate any existing table.
--   * Does NOT alter any historical transaction, balance, or period calculation.
--   * Safe & idempotent (can be re-run without side effects).
--   * Do NOT apply to live Supabase until reviewed and approved.

BEGIN;

-- ----------------------------------------------------------------------------
-- 0. Ensure Phase 1 column exists without modifying any existing rows
-- ----------------------------------------------------------------------------
ALTER TABLE IF EXISTS public.worker_transactions
    ADD COLUMN IF NOT EXISTS with_spending boolean NOT NULL DEFAULT true;

-- ----------------------------------------------------------------------------
-- 1. Create public.worker_spending_histories
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.worker_spending_histories (
    client_uuid uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_worker_key text NOT NULL,
    daily_amount double precision NOT NULL DEFAULT 0,
    effective_start_date bigint NOT NULL DEFAULT 0,
    note text NOT NULL DEFAULT '',
    is_deleted boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Indexes aligned with query and sync patterns
CREATE INDEX IF NOT EXISTS idx_worker_spending_histories_user_worker
    ON public.worker_spending_histories(user_id, local_worker_key);

CREATE INDEX IF NOT EXISTS idx_worker_spending_histories_user_updated
    ON public.worker_spending_histories(user_id, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_worker_spending_histories_user_worker_effective
    ON public.worker_spending_histories(user_id, local_worker_key, effective_start_date DESC);

-- Enable RLS & least-privilege grants
ALTER TABLE public.worker_spending_histories ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON TABLE public.worker_spending_histories FROM PUBLIC, anon;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.worker_spending_histories TO authenticated;

-- Ownership RLS policy matching existing tables using profiles.auth_user_id = auth.uid()
-- (plus profile_auth_identities when that table exists on the target database).
DO $$
BEGIN
    DROP POLICY IF EXISTS worker_spending_histories_rw_own ON public.worker_spending_histories;

    IF to_regclass('public.profile_auth_identities') IS NOT NULL THEN
        EXECUTE $policy$
            CREATE POLICY worker_spending_histories_rw_own ON public.worker_spending_histories
                FOR ALL TO authenticated
                USING (
                    EXISTS (
                        SELECT 1
                        FROM public.profiles p
                        WHERE p.id = user_id
                          AND (
                              p.auth_user_id = auth.uid()
                              OR EXISTS (
                                  SELECT 1
                                  FROM public.profile_auth_identities pai
                                  WHERE pai.profile_id = p.id
                                    AND pai.auth_user_id = auth.uid()
                              )
                          )
                    )
                )
                WITH CHECK (
                    EXISTS (
                        SELECT 1
                        FROM public.profiles p
                        WHERE p.id = user_id
                          AND (
                              p.auth_user_id = auth.uid()
                              OR EXISTS (
                                  SELECT 1
                                  FROM public.profile_auth_identities pai
                                  WHERE pai.profile_id = p.id
                                    AND pai.auth_user_id = auth.uid()
                              )
                          )
                    )
                )
        $policy$;
    ELSE
        EXECUTE $policy$
            CREATE POLICY worker_spending_histories_rw_own ON public.worker_spending_histories
                FOR ALL TO authenticated
                USING (
                    EXISTS (
                        SELECT 1
                        FROM public.profiles p
                        WHERE p.id = user_id
                          AND p.auth_user_id = auth.uid()
                    )
                )
                WITH CHECK (
                    EXISTS (
                        SELECT 1
                        FROM public.profiles p
                        WHERE p.id = user_id
                          AND p.auth_user_id = auth.uid()
                    )
                )
        $policy$;
    END IF;
END;
$$;

-- ----------------------------------------------------------------------------
-- 2. Hardened public.process_sync_batch (preserves all security checks + Phase 1)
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
    v_pay_plan public.subscription_plans%ROWTYPE;
    v_pay_amount numeric(12, 2);
    v_worker_key text;
    v_worker_archived boolean;
    v_existing_worker public.worker_accounts%ROWTYPE;
    v_active_workers_count integer;
    v_allowed_workers integer;
    v_incoming_updated_ms bigint;
    v_incoming_updated_ts timestamptz;
    v_spending_amount double precision;
BEGIN
    -- 2.1 Authentication check
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    -- 2.2 Resolve authenticated profile (uses resolve_current_profile when available)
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

    -- 2.3 Verify p_local_user_id matches the authenticated profile
    IF p_local_user_id IS NULL THEN
        RAISE EXCEPTION 'Local user id is required';
    END IF;

    IF v_profile.local_user_id IS DISTINCT FROM p_local_user_id THEN
        RAISE EXCEPTION 'Local user id does not match authenticated profile';
    END IF;

    -- 2.4 Verify p_device_id is registered and owned by this account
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

    -- 2.5 Evaluate subscription / trial / read-only permissions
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

            -- 2.6 Validate allowed entity types and operations
            IF v_entity_type NOT IN (
                'PROFILE',
                'WORKER',
                'TRANSACTION',
                'SALARY_HISTORY',
                'SPENDING_HISTORY',
                'LEAVE',
                'PIECE_TYPE',
                'CURRENCY',
                'PAYMENT_REQUEST'
            ) THEN
                RAISE EXCEPTION 'Unsupported entity_type: %', v_entity_type;
            END IF;

            IF v_operation NOT IN ('UPSERT', 'DELETE', 'HEARTBEAT') THEN
                RAISE EXCEPTION 'Unsupported operation: %', v_operation;
            END IF;

            -- 2.7 Enforce subscription / read-only write restrictions
            IF v_operation <> 'HEARTBEAT'
               AND v_entity_type NOT IN ('PROFILE', 'PAYMENT_REQUEST')
               AND NOT v_eval.can_write THEN
                v_deferred := v_deferred || to_jsonb(v_event_id::text);
                CONTINUE;
            END IF;

            v_incoming_updated_ms := COALESCE(NULLIF((v_payload->>'updated_at_ms')::bigint, 0), v_client_created_ms);
            v_incoming_updated_ts := LEAST(to_timestamp(v_incoming_updated_ms / 1000.0), now() + interval '1 day');

            -- 2.8 Enforce worker limit for non-archived WORKER upserts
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

            -- 2.9 Atomic idempotency gate + prevent event_id reuse across accounts/devices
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

                -- Same account + same device replay: idempotent ack with no duplicate mutation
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

                    WHEN 'WORKER' THEN
                        INSERT INTO public.worker_accounts (
                            user_id, local_worker_key, employee_name, work_mode, monthly_salary,
                            currency, standard_spending_amount, opening_balance, start_work_date,
                            stop_work_date, is_work_paused, is_spending_deducted_from_salary, is_archived, is_deleted, updated_at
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
                        INSERT INTO public.worker_transactions (
                            client_uuid, user_id, local_worker_key, type, amount, tx_timestamp,
                            voice_text, piece_name, piece_quantity, piece_unit_price, with_spending,
                            is_deleted, updated_at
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
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = EXCLUDED.updated_at
                        WHERE public.worker_transactions.user_id = v_profile.id
                          AND (EXTRACT(EPOCH FROM public.worker_transactions.updated_at) * 1000)::bigint <= v_incoming_updated_ms;
                        IF v_operation = 'UPSERT' THEN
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
                        v_client_uuid := COALESCE(NULLIF(v_payload->>'client_uuid', '')::uuid, v_event_id);
                        SELECT * INTO v_pay_plan
                        FROM public.subscription_plans
                        WHERE is_active = true
                          AND (
                              id::text = NULLIF(v_payload->>'plan_id', '')
                              OR code = NULLIF(v_payload->>'plan_code', '')
                              OR upper(billing_period) = upper(COALESCE(v_payload->>'billing_period', 'MONTHLY'))
                          )
                        ORDER BY (id::text = NULLIF(v_payload->>'plan_id', '')) DESC,
                                 (code = NULLIF(v_payload->>'plan_code', '')) DESC,
                                 sort_order ASC
                        LIMIT 1;
                        IF v_pay_plan.id IS NULL THEN
                            RAISE EXCEPTION 'Active subscription plan not found for payment request';
                        END IF;
                        v_pay_amount := ROUND(v_pay_plan.price * (1.0 - (v_pay_plan.discount_percent / 100.0)), 2);
                        INSERT INTO public.payments (
                            client_uuid, user_id, plan_id, plan_name, billing_period, amount, currency,
                            currency_name, currency_symbol, status, provider, provider_payment_id,
                            transfer_reference, user_note, created_at
                        )
                        VALUES (
                            v_client_uuid,
                            v_profile.id,
                            v_pay_plan.id,
                            v_pay_plan.name,
                            v_pay_plan.billing_period,
                            v_pay_amount,
                            COALESCE(NULLIF(upper(trim(v_pay_plan.currency)), ''), 'YER'),
                            COALESCE(NULLIF(trim(v_pay_plan.currency_name), ''), (SELECT currency_name FROM public.resolve_currency_metadata(v_pay_plan.currency, NULL, NULL))),
                            COALESCE(NULLIF(trim(v_pay_plan.currency_symbol), ''), (SELECT currency_symbol FROM public.resolve_currency_metadata(v_pay_plan.currency, NULL, NULL))),
                            'PENDING_REVIEW',
                            'MANUAL_TRANSFER',
                            'manual_' || v_client_uuid::text,
                            COALESCE(v_payload->>'transfer_reference', ''),
                            COALESCE(v_payload->>'user_note', ''),
                            to_timestamp(v_client_created_ms / 1000.0)
                        )
                        ON CONFLICT (client_uuid) DO NOTHING;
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
-- 3. Update public.pull_user_cloud_data (preserves all existing keys + adds spending_histories)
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
        ), '[]'::jsonb)
    );
END;
$$;

REVOKE ALL ON FUNCTION public.pull_user_cloud_data() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.pull_user_cloud_data() TO authenticated;

COMMIT;
