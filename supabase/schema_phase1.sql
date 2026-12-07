-- ============================================================================
-- حساب العامل الذكي (Smart Worker Account) - Phase 1 & Phase 2 Ready Schema
-- Safe to run in Supabase SQL Editor on project: uhltmyilhsjusssvughr
-- Prerequisite in Supabase Dashboard:
--   Authentication -> Providers -> Anonymous Sign-Ins -> ENABLE
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ----------------------------------------------------------------------------
-- 1. Core Account & Access Control Tables
-- ----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.profiles (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    auth_user_id uuid UNIQUE REFERENCES auth.users(id) ON DELETE SET NULL,
    local_user_id uuid UNIQUE NOT NULL,
    display_name text NOT NULL DEFAULT '',
    phone text NOT NULL DEFAULT '',
    email text NOT NULL DEFAULT '',
    account_status text NOT NULL DEFAULT 'TRIAL'
        CHECK (account_status IN ('TRIAL', 'ACTIVE', 'EXPIRED', 'SUSPENDED')),
    trial_started_at timestamptz NOT NULL DEFAULT now(),
    access_until timestamptz NOT NULL DEFAULT (now() + interval '30 days'),
    app_version text NOT NULL DEFAULT '1.3.1',
    first_sync_at timestamptz,
    last_sync_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.devices (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    device_id text UNIQUE NOT NULL,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_user_id uuid NOT NULL,
    device_model text NOT NULL DEFAULT '',
    os_version text NOT NULL DEFAULT '',
    app_version text NOT NULL DEFAULT '1.3.1',
    first_seen_at timestamptz NOT NULL DEFAULT now(),
    last_seen_at timestamptz NOT NULL DEFAULT now(),
    last_sync_at timestamptz
);

CREATE TABLE IF NOT EXISTS public.access_grants (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    grant_type text NOT NULL CHECK (grant_type IN ('INITIAL_TRIAL', 'ADMIN_EXTENSION', 'SUBSCRIPTION', 'REACTIVATION', 'SUSPENSION')),
    status text NOT NULL CHECK (status IN ('TRIAL', 'ACTIVE', 'EXPIRED', 'SUSPENDED')),
    starts_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    granted_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    reason text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.install_events (
    install_id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_user_id uuid NOT NULL,
    device_id text NOT NULL REFERENCES public.devices(device_id) ON DELETE CASCADE,
    app_version text NOT NULL,
    version_code integer NOT NULL DEFAULT 0,
    is_upgraded_install boolean NOT NULL DEFAULT false,
    installed_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_install_device UNIQUE (device_id, install_id)
);

CREATE TABLE IF NOT EXISTS public.sync_events (
    event_id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    device_id text NOT NULL REFERENCES public.devices(device_id) ON DELETE CASCADE,
    entity_type text NOT NULL,
    operation text NOT NULL CHECK (operation IN ('UPSERT', 'DELETE', 'HEARTBEAT')),
    local_entity_key text NOT NULL,
    client_created_at timestamptz NOT NULL,
    synced_at timestamptz NOT NULL DEFAULT now(),
    status text NOT NULL DEFAULT 'APPLIED'
);

-- ----------------------------------------------------------------------------
-- 2. Synced Worker Accounting Tables (Zero-Loss Cloud Backup)
-- ----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.worker_accounts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_worker_key text NOT NULL,
    employee_name text NOT NULL DEFAULT '',
    work_mode text NOT NULL DEFAULT 'MONTHLY',
    monthly_salary double precision NOT NULL DEFAULT 0,
    currency text NOT NULL DEFAULT 'ريال يمني',
    standard_spending_amount double precision NOT NULL DEFAULT 0,
    opening_balance double precision NOT NULL DEFAULT 0,
    start_work_date bigint NOT NULL DEFAULT 0,
    stop_work_date bigint,
    is_work_paused boolean NOT NULL DEFAULT false,
    is_spending_deducted_from_salary boolean NOT NULL DEFAULT true,
    is_deleted boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_worker_account_per_user UNIQUE (user_id, local_worker_key)
);

CREATE TABLE IF NOT EXISTS public.worker_transactions (
    client_uuid uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_worker_key text NOT NULL,
    type text NOT NULL,
    amount double precision NOT NULL DEFAULT 0,
    tx_timestamp bigint NOT NULL DEFAULT 0,
    voice_text text,
    piece_name text,
    piece_quantity double precision NOT NULL DEFAULT 0,
    piece_unit_price double precision NOT NULL DEFAULT 0,
    is_deleted boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.worker_salary_histories (
    client_uuid uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_worker_key text NOT NULL,
    monthly_salary double precision NOT NULL DEFAULT 0,
    daily_rate double precision NOT NULL DEFAULT 0,
    effective_start_date bigint NOT NULL DEFAULT 0,
    note text NOT NULL DEFAULT '',
    is_deleted boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.worker_leaves (
    client_uuid uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_worker_key text NOT NULL,
    start_date bigint NOT NULL DEFAULT 0,
    end_date bigint,
    reason text NOT NULL DEFAULT '',
    created_at bigint NOT NULL DEFAULT 0,
    is_deleted boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.worker_piece_types (
    client_uuid uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
    local_worker_key text NOT NULL,
    name text NOT NULL DEFAULT '',
    unit_price double precision NOT NULL DEFAULT 0,
    created_at bigint NOT NULL DEFAULT 0,
    is_deleted boolean NOT NULL DEFAULT false,
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Indexes for fast queries & Admin filtering (Phase 2 ready)
CREATE INDEX IF NOT EXISTS idx_profiles_status_access ON public.profiles(account_status, access_until);
CREATE INDEX IF NOT EXISTS idx_profiles_last_sync ON public.profiles(last_sync_at);
CREATE INDEX IF NOT EXISTS idx_devices_user_id ON public.devices(user_id);
CREATE INDEX IF NOT EXISTS idx_sync_events_user_synced ON public.sync_events(user_id, synced_at DESC);
CREATE INDEX IF NOT EXISTS idx_worker_tx_user_worker ON public.worker_transactions(user_id, local_worker_key);

-- ----------------------------------------------------------------------------
-- 3. Security Guard: Prevent Client Tampering with Trial / Status Columns
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.prevent_client_access_tampering()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    -- Block direct client REST updates to subscription/trial columns; allow SECURITY DEFINER RPCs & service_role/postgres
    IF current_user IN ('authenticated', 'anon') AND COALESCE(current_setting('app.trusted_rpc', true), '') <> 'on' THEN
        IF NEW.account_status IS DISTINCT FROM OLD.account_status
           OR NEW.access_until IS DISTINCT FROM OLD.access_until
           OR NEW.trial_started_at IS DISTINCT FROM OLD.trial_started_at
           OR NEW.local_user_id IS DISTINCT FROM OLD.local_user_id THEN
            RAISE EXCEPTION 'Unauthorized modification of protected subscription/trial fields';
        END IF;
    END IF;
    NEW.updated_at := now();
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_protect_profile_access ON public.profiles;
CREATE TRIGGER trg_protect_profile_access
BEFORE UPDATE ON public.profiles
FOR EACH ROW
EXECUTE FUNCTION public.prevent_client_access_tampering();

-- ----------------------------------------------------------------------------
-- 4. Row Level Security (RLS) Policies
-- ----------------------------------------------------------------------------

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.devices ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.access_grants ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.install_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.sync_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.worker_accounts ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.worker_transactions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.worker_salary_histories ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.worker_leaves ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.worker_piece_types ENABLE ROW LEVEL SECURITY;

-- Profiles: users can only read & update display_name/phone/email on their own linked profile
DROP POLICY IF EXISTS profiles_select_own ON public.profiles;
CREATE POLICY profiles_select_own ON public.profiles
    FOR SELECT TO authenticated
    USING (auth_user_id = auth.uid());

DROP POLICY IF EXISTS profiles_update_own ON public.profiles;
CREATE POLICY profiles_update_own ON public.profiles
    FOR UPDATE TO authenticated
    USING (auth_user_id = auth.uid())
    WITH CHECK (auth_user_id = auth.uid());

-- Helper ownership predicate via profiles.auth_user_id = auth.uid()
DROP POLICY IF EXISTS devices_select_own ON public.devices;
CREATE POLICY devices_select_own ON public.devices
    FOR SELECT TO authenticated
    USING (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()));

DROP POLICY IF EXISTS access_grants_select_own ON public.access_grants;
CREATE POLICY access_grants_select_own ON public.access_grants
    FOR SELECT TO authenticated
    USING (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()));

DROP POLICY IF EXISTS install_events_select_own ON public.install_events;
CREATE POLICY install_events_select_own ON public.install_events
    FOR SELECT TO authenticated
    USING (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()));

DROP POLICY IF EXISTS sync_events_select_own ON public.sync_events;
CREATE POLICY sync_events_select_own ON public.sync_events
    FOR SELECT TO authenticated
    USING (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()));

DROP POLICY IF EXISTS worker_accounts_rw_own ON public.worker_accounts;
CREATE POLICY worker_accounts_rw_own ON public.worker_accounts
    FOR ALL TO authenticated
    USING (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()))
    WITH CHECK (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()));

DROP POLICY IF EXISTS worker_transactions_rw_own ON public.worker_transactions;
CREATE POLICY worker_transactions_rw_own ON public.worker_transactions
    FOR ALL TO authenticated
    USING (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()))
    WITH CHECK (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()));

DROP POLICY IF EXISTS worker_salary_histories_rw_own ON public.worker_salary_histories;
CREATE POLICY worker_salary_histories_rw_own ON public.worker_salary_histories
    FOR ALL TO authenticated
    USING (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()))
    WITH CHECK (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()));

DROP POLICY IF EXISTS worker_leaves_rw_own ON public.worker_leaves;
CREATE POLICY worker_leaves_rw_own ON public.worker_leaves
    FOR ALL TO authenticated
    USING (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()))
    WITH CHECK (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()));

DROP POLICY IF EXISTS worker_piece_types_rw_own ON public.worker_piece_types;
CREATE POLICY worker_piece_types_rw_own ON public.worker_piece_types
    FOR ALL TO authenticated
    USING (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()))
    WITH CHECK (EXISTS (SELECT 1 FROM public.profiles p WHERE p.id = user_id AND p.auth_user_id = auth.uid()));

-- ----------------------------------------------------------------------------
-- 5. Idempotent RPCs for Offline-First Bootstrap, Deduplicated Sync, & Status
-- ----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.bootstrap_offline_account(
    p_local_user_id uuid,
    p_device_id text,
    p_install_id uuid,
    p_installed_at timestamptz,
    p_account_created_at timestamptz,
    p_app_version text,
    p_version_code integer DEFAULT 0,
    p_device_model text DEFAULT '',
    p_os_version text DEFAULT '',
    p_display_name text DEFAULT '',
    p_phone text DEFAULT '',
    p_email text DEFAULT '',
    p_is_upgraded_install boolean DEFAULT false
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_existing_profile_id uuid;
    v_effective_status text;
    v_trial_start timestamptz;
    v_access_until timestamptz;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    PERFORM set_config('app.trusted_rpc', 'on', true);

    PERFORM set_config('app.trusted_rpc', 'on', true);

    PERFORM set_config('app.trusted_rpc', 'on', true);

    IF p_device_id IS NULL OR length(trim(p_device_id)) = 0 THEN
        RAISE EXCEPTION 'device_id is required';
    END IF;

    -- 1) Look up by auth_user_id, local_user_id, or existing device_id (prevents duplicate accounts/trials on reinstall)
    SELECT id INTO v_existing_profile_id
    FROM public.profiles
    WHERE auth_user_id = v_auth_uid
       OR local_user_id = p_local_user_id
    LIMIT 1;

    IF v_existing_profile_id IS NULL THEN
        SELECT user_id INTO v_existing_profile_id
        FROM public.devices
        WHERE device_id = p_device_id
        LIMIT 1;
    END IF;

    IF v_existing_profile_id IS NULL THEN
        -- Brand new cloud account: preserve local offline creation & 30-day trial dates
        v_trial_start := LEAST(COALESCE(p_account_created_at, now()), now());
        v_access_until := v_trial_start + interval '30 days';

        INSERT INTO public.profiles (
            auth_user_id, local_user_id, display_name, phone, email,
            account_status, trial_started_at, access_until, app_version,
            first_sync_at, last_sync_at, created_at, updated_at
        )
        VALUES (
            v_auth_uid, p_local_user_id, COALESCE(p_display_name, ''), COALESCE(p_phone, ''), COALESCE(p_email, ''),
            'TRIAL', v_trial_start, v_access_until, COALESCE(p_app_version, '1.3.1'),
            now(), now(), v_trial_start, now()
        )
        RETURNING * INTO v_profile;

        INSERT INTO public.access_grants (
            user_id, grant_type, status, starts_at, expires_at, reason
        )
        VALUES (
            v_profile.id, 'INITIAL_TRIAL', 'TRIAL', v_trial_start, v_access_until, 'فترة تجريبية مجانية 30 يوماً'
        );
    ELSE
        -- Existing profile found: link auth_user_id if needed, NEVER reset trial/access_until
        UPDATE public.profiles
        SET auth_user_id = COALESCE(auth_user_id, v_auth_uid),
            display_name = CASE WHEN length(trim(COALESCE(p_display_name, ''))) > 0 AND length(trim(display_name)) = 0 THEN p_display_name ELSE display_name END,
            phone = CASE WHEN length(trim(COALESCE(p_phone, ''))) > 0 AND length(trim(phone)) = 0 THEN p_phone ELSE phone END,
            email = CASE WHEN length(trim(COALESCE(p_email, ''))) > 0 AND length(trim(email)) = 0 THEN p_email ELSE email END,
            app_version = COALESCE(NULLIF(p_app_version, ''), app_version),
            last_sync_at = now(),
            updated_at = now()
        WHERE id = v_existing_profile_id
        RETURNING * INTO v_profile;
    END IF;

    -- Auto-expire status on server if access_until has elapsed and status is TRIAL/ACTIVE
    v_effective_status := v_profile.account_status;
    IF v_profile.account_status IN ('TRIAL', 'ACTIVE') AND v_profile.access_until < now() THEN
        v_effective_status := 'EXPIRED';
        UPDATE public.profiles
        SET account_status = 'EXPIRED', updated_at = now()
        WHERE id = v_profile.id;
    END IF;

    -- Upsert device record (prevent duplicate devices)
    INSERT INTO public.devices (
        device_id, user_id, local_user_id, device_model, os_version, app_version,
        first_seen_at, last_seen_at, last_sync_at
    )
    VALUES (
        p_device_id, v_profile.id, v_profile.local_user_id,
        COALESCE(p_device_model, ''), COALESCE(p_os_version, ''), COALESCE(p_app_version, '1.3.1'),
        COALESCE(p_installed_at, now()), now(), now()
    )
    ON CONFLICT (device_id) DO UPDATE
    SET app_version = EXCLUDED.app_version,
        device_model = CASE WHEN length(EXCLUDED.device_model) > 0 THEN EXCLUDED.device_model ELSE public.devices.device_model END,
        os_version = CASE WHEN length(EXCLUDED.os_version) > 0 THEN EXCLUDED.os_version ELSE public.devices.os_version END,
        last_seen_at = now(),
        last_sync_at = now();

    -- Idempotent install event insert
    INSERT INTO public.install_events (
        install_id, user_id, local_user_id, device_id, app_version, version_code, is_upgraded_install, installed_at
    )
    VALUES (
        p_install_id, v_profile.id, v_profile.local_user_id, p_device_id,
        COALESCE(p_app_version, '1.3.1'), COALESCE(p_version_code, 0),
        COALESCE(p_is_upgraded_install, false), COALESCE(p_installed_at, now())
    )
    ON CONFLICT (install_id) DO NOTHING;

    RETURN jsonb_build_object(
        'profile_id', v_profile.id,
        'local_user_id', v_profile.local_user_id,
        'account_status', v_effective_status,
        'trial_started_at', (EXTRACT(EPOCH FROM v_profile.trial_started_at) * 1000)::bigint,
        'access_until', (EXTRACT(EPOCH FROM v_profile.access_until) * 1000)::bigint,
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
    v_event jsonb;
    v_event_id uuid;
    v_entity_type text;
    v_operation text;
    v_local_key text;
    v_client_created_ms bigint;
    v_payload jsonb;
    v_inserted_event_id uuid;
    v_acked jsonb := '[]'::jsonb;
    v_effective_status text;
    v_client_uuid uuid;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT * INTO v_profile
    FROM public.profiles
    WHERE auth_user_id = v_auth_uid OR local_user_id = p_local_user_id
    ORDER BY (auth_user_id = v_auth_uid) DESC
    LIMIT 1;

    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not bootstrapped yet';
    END IF;

    IF p_events IS NOT NULL AND jsonb_typeof(p_events) = 'array' THEN
        FOR v_event IN SELECT * FROM jsonb_array_elements(p_events)
        LOOP
            v_event_id := (v_event->>'event_id')::uuid;
            v_entity_type := COALESCE(v_event->>'entity_type', 'UNKNOWN');
            v_operation := COALESCE(v_event->>'operation', 'UPSERT');
            v_local_key := COALESCE(v_event->>'local_entity_key', '');
            v_client_created_ms := COALESCE((v_event->>'created_at')::bigint, (EXTRACT(EPOCH FROM now()) * 1000)::bigint);
            v_payload := COALESCE(v_event->'payload', '{}'::jsonb);

            -- Atomic idempotency gate: primary key on event_id
            INSERT INTO public.sync_events (
                event_id, user_id, device_id, entity_type, operation, local_entity_key, client_created_at
            )
            VALUES (
                v_event_id, v_profile.id, p_device_id, v_entity_type, v_operation, v_local_key,
                to_timestamp(v_client_created_ms / 1000.0)
            )
            ON CONFLICT (event_id) DO NOTHING
            RETURNING event_id INTO v_inserted_event_id;

            -- Apply mutation ONLY if this event_id has never been processed before
            IF v_inserted_event_id IS NOT NULL THEN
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
                            stop_work_date, is_work_paused, is_spending_deducted_from_salary, is_deleted, updated_at
                        )
                        VALUES (
                            v_profile.id,
                            COALESCE(v_payload->>'local_worker_key', v_local_key),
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
                            (v_operation = 'DELETE'),
                            now()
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
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = now();

                    WHEN 'TRANSACTION' THEN
                        v_client_uuid := (v_payload->>'client_uuid')::uuid;
                        INSERT INTO public.worker_transactions (
                            client_uuid, user_id, local_worker_key, type, amount, tx_timestamp,
                            voice_text, piece_name, piece_quantity, piece_unit_price, is_deleted, updated_at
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
                            (v_operation = 'DELETE') OR COALESCE((v_payload->>'is_deleted')::boolean, false),
                            now()
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET type = EXCLUDED.type,
                            amount = EXCLUDED.amount,
                            tx_timestamp = EXCLUDED.tx_timestamp,
                            voice_text = EXCLUDED.voice_text,
                            piece_name = EXCLUDED.piece_name,
                            piece_quantity = EXCLUDED.piece_quantity,
                            piece_unit_price = EXCLUDED.piece_unit_price,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = now();

                    WHEN 'SALARY_HISTORY' THEN
                        v_client_uuid := (v_payload->>'client_uuid')::uuid;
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
                            now()
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET monthly_salary = EXCLUDED.monthly_salary,
                            daily_rate = EXCLUDED.daily_rate,
                            effective_start_date = EXCLUDED.effective_start_date,
                            note = EXCLUDED.note,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = now();

                    WHEN 'LEAVE' THEN
                        v_client_uuid := (v_payload->>'client_uuid')::uuid;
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
                            now()
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET start_date = EXCLUDED.start_date,
                            end_date = EXCLUDED.end_date,
                            reason = EXCLUDED.reason,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = now();

                    WHEN 'PIECE_TYPE' THEN
                        v_client_uuid := (v_payload->>'client_uuid')::uuid;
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
                            now()
                        )
                        ON CONFLICT (client_uuid) DO UPDATE
                        SET name = EXCLUDED.name,
                            unit_price = EXCLUDED.unit_price,
                            is_deleted = EXCLUDED.is_deleted,
                            updated_at = now();
                    ELSE
                        -- INSTALL or unknown audit-only event: already recorded in sync_events
                        NULL;
                END CASE;
            END IF;

            -- Acknowledge both newly applied and previously processed (deduplicated) event_id
            v_acked := v_acked || to_jsonb(v_event_id::text);
        END LOOP;
    END IF;

    -- Refresh sync timestamps & re-evaluate expiration
    SELECT * INTO v_profile FROM public.profiles WHERE id = v_profile.id;
    v_effective_status := v_profile.account_status;
    IF v_profile.account_status IN ('TRIAL', 'ACTIVE') AND v_profile.access_until < now() THEN
        v_effective_status := 'EXPIRED';
    END IF;

    UPDATE public.profiles
    SET last_sync_at = now(),
        app_version = COALESCE(NULLIF(p_app_version, ''), app_version),
        account_status = v_effective_status,
        updated_at = now()
    WHERE id = v_profile.id;

    UPDATE public.devices
    SET last_sync_at = now(),
        last_seen_at = now(),
        app_version = COALESCE(NULLIF(p_app_version, ''), app_version)
    WHERE device_id = p_device_id;

    RETURN jsonb_build_object(
        'acked_event_ids', v_acked,
        'account_status', v_effective_status,
        'trial_started_at', (EXTRACT(EPOCH FROM v_profile.trial_started_at) * 1000)::bigint,
        'access_until', (EXTRACT(EPOCH FROM v_profile.access_until) * 1000)::bigint,
        'server_now', (EXTRACT(EPOCH FROM now()) * 1000)::bigint
    );
END;
$$;

CREATE OR REPLACE FUNCTION public.fetch_account_status(
    p_local_user_id uuid,
    p_device_id text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_effective_status text;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    SELECT * INTO v_profile
    FROM public.profiles
    WHERE auth_user_id = v_auth_uid OR local_user_id = p_local_user_id
    ORDER BY (auth_user_id = v_auth_uid) DESC
    LIMIT 1;

    IF v_profile.id IS NULL THEN
        RETURN jsonb_build_object('found', false);
    END IF;

    v_effective_status := v_profile.account_status;
    IF v_profile.account_status IN ('TRIAL', 'ACTIVE') AND v_profile.access_until < now() THEN
        v_effective_status := 'EXPIRED';
        UPDATE public.profiles SET account_status = 'EXPIRED', updated_at = now() WHERE id = v_profile.id;
    END IF;

    UPDATE public.devices SET last_seen_at = now() WHERE device_id = p_device_id;

    RETURN jsonb_build_object(
        'found', true,
        'profile_id', v_profile.id,
        'local_user_id', v_profile.local_user_id,
        'account_status', v_effective_status,
        'trial_started_at', (EXTRACT(EPOCH FROM v_profile.trial_started_at) * 1000)::bigint,
        'access_until', (EXTRACT(EPOCH FROM v_profile.access_until) * 1000)::bigint,
        'server_now', (EXTRACT(EPOCH FROM now()) * 1000)::bigint
    );
END;
$$;

GRANT EXECUTE ON FUNCTION public.bootstrap_offline_account(uuid, text, uuid, timestamptz, timestamptz, text, integer, text, text, text, text, text, boolean) TO authenticated;
GRANT EXECUTE ON FUNCTION public.process_sync_batch(uuid, text, text, jsonb) TO authenticated;
GRANT EXECUTE ON FUNCTION public.fetch_account_status(uuid, text) TO authenticated;

