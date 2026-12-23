-- Phases 3, 4 & 5 (Hardened): Employee Numbering, Company Settings, Configurable Trial Policy,
-- Server-Side Reinstall Protection & Hardened process_sync_batch / pull_user_cloud_data
--
-- Purpose:
--   1) Phase 3 (Employees):
--        * Add employee_number, contact_phone, contact_email, employee_notes to public.worker_accounts
--        * Enforce uniqueness per organization via partial unique index (user_id, employee_number)
--        * Track monotonic next_employee_number (starting at 101) & used_employee_numbers integer[] on public.profiles
--          so deleted/archived employee numbers are NEVER reused
--        * Add atomic RPC public.allocate_employee_number(p_profile_id, p_requested_number)
--          (supports profile.id or auth_user_id with strict auth.uid() ownership check)
--        * Add trigger preventing modification of a saved employee_number (>= 101)
--   2) Phase 5 (Company Settings & Server-Verified Guest Trial):
--        * Create public.company_settings separate from employee settings, with RLS using
--          direct profiles.auth_user_id = auth.uid() (+ optional profile_auth_identities)
--          — ZERO dependency on is_profile_owned_by_auth_uid
--        * Add configurable trial columns to public.trial_config
--        * Create public.trial_install_registry (REVOKED from PUBLIC, anon, authenticated — NO raw table access)
--        * Add strict SECURITY DEFINER RPCs:
--            - public.claim_or_check_guest_trial(p_install_id_hash, p_account_tier)
--              (validates SHA-256 hex + tier allow-list, locks tier, enforces server-side expiration & limits)
--            - public.link_guest_trial_install_to_profile(p_install_id_hash, p_account_tier)
--              (authenticated only; binds claimed_by_user_id safely to caller's profile)
--   3) Hardened Sync RPCs:
--        * Update public.process_sync_batch preserving 100% of Phase 2 checks and behavior:
--            - PAYMENT_REQUEST -> public.submit_manual_payment_request(...) unchanged
--            - PROFILE, WORKER, TRANSACTION (with_spending), SALARY_HISTORY, SPENDING_HISTORY,
--              LEAVE, PIECE_TYPE, CURRENCY, worker limits, device ownership, event_id isolation,
--              cross-account client_uuid checks, v_eval.can_write
--            - Single-count TRANSACTION metering (only increments trial_operations_used on brand-new client_uuid)
--            - Adds COMPANY_SETTINGS LWW UPSERT
--            - Persists employee_number (immutable >= 101), contact_phone, contact_email, employee_notes
--        * Update public.pull_user_cloud_data preserving all 8 existing keys + adding
--          company_settings (with updated_at_ms) and employee_registry
--
-- Safety:
--   * Strictly additive & idempotent — does NOT drop any table, row, balance, or security check.
--   * ZERO dependency on is_profile_owned_by_auth_uid.
--   * Do NOT run on live Supabase until reviewed and approved.

BEGIN;

-- ----------------------------------------------------------------------------
-- 0. Ensure Phase 1 & Phase 2 prerequisites remain intact
-- ----------------------------------------------------------------------------
ALTER TABLE IF EXISTS public.worker_transactions
    ADD COLUMN IF NOT EXISTS with_spending boolean NOT NULL DEFAULT true;

-- ----------------------------------------------------------------------------
-- 1. Phase 3: Employee numbering & metadata columns
-- ----------------------------------------------------------------------------
ALTER TABLE IF EXISTS public.profiles
    ADD COLUMN IF NOT EXISTS next_employee_number integer NOT NULL DEFAULT 101,
    ADD COLUMN IF NOT EXISTS used_employee_numbers integer[] NOT NULL DEFAULT ARRAY[]::integer[];

ALTER TABLE IF EXISTS public.worker_accounts
    ADD COLUMN IF NOT EXISTS employee_number integer,
    ADD COLUMN IF NOT EXISTS contact_phone text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS contact_email text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS employee_notes text NOT NULL DEFAULT '';

-- Enforce unique employee numbers per organization (ignoring legacy NULLs)
CREATE UNIQUE INDEX IF NOT EXISTS idx_worker_accounts_unique_emp_number
    ON public.worker_accounts(user_id, employee_number)
    WHERE employee_number IS NOT NULL AND employee_number >= 101;

-- Trigger: once employee_number >= 101 is saved, prevent changing it (immutable)
CREATE OR REPLACE FUNCTION public.prevent_employee_number_change()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.employee_number IS NOT NULL
       AND OLD.employee_number >= 101
       AND NEW.employee_number IS DISTINCT FROM OLD.employee_number THEN
        RAISE EXCEPTION 'Employee number (%) is locked and cannot be changed after save', OLD.employee_number;
    END IF;
    IF NEW.employee_number IS NOT NULL AND NEW.employee_number >= 101 THEN
        UPDATE public.profiles
        SET used_employee_numbers = (
                SELECT COALESCE(array_agg(DISTINCT x ORDER BY x), ARRAY[]::integer[])
                FROM unnest(COALESCE(used_employee_numbers, ARRAY[]::integer[]) || NEW.employee_number) AS x
            ),
            next_employee_number = GREATEST(COALESCE(next_employee_number, 101), NEW.employee_number + 1),
            updated_at = now()
        WHERE id = NEW.user_id;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_worker_accounts_lock_emp_number ON public.worker_accounts;
CREATE TRIGGER trg_worker_accounts_lock_emp_number
    BEFORE INSERT OR UPDATE ON public.worker_accounts
    FOR EACH ROW
    EXECUTE FUNCTION public.prevent_employee_number_change();

-- Atomic server-side employee number allocator (starts at 101, never reuses deleted/archived numbers)
CREATE OR REPLACE FUNCTION public.allocate_employee_number(
    p_profile_id uuid,
    p_requested_number integer DEFAULT NULL
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_candidate integer;
    v_all_used integer[];
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    -- Accept either profiles.id or profiles.auth_user_id, always verified against auth.uid() below
    SELECT * INTO v_profile
    FROM public.profiles
    WHERE id = p_profile_id
    FOR UPDATE;

    IF v_profile.id IS NULL THEN
        SELECT * INTO v_profile
        FROM public.profiles
        WHERE auth_user_id = p_profile_id
        LIMIT 1
        FOR UPDATE;
    END IF;

    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    -- Verify caller owns this profile directly via auth.uid() (or profile_auth_identities when present)
    IF v_profile.auth_user_id IS DISTINCT FROM v_auth_uid THEN
        IF to_regclass('public.profile_auth_identities') IS NULL THEN
            RAISE EXCEPTION 'Access denied';
        END IF;
        IF NOT EXISTS (
            SELECT 1 FROM public.profile_auth_identities pai
            WHERE pai.profile_id = v_profile.id AND pai.auth_user_id = v_auth_uid
        ) THEN
            RAISE EXCEPTION 'Access denied';
        END IF;
    END IF;

    SELECT COALESCE(array_agg(DISTINCT x), ARRAY[]::integer[])
    INTO v_all_used
    FROM (
        SELECT unnest(COALESCE(v_profile.used_employee_numbers, ARRAY[]::integer[])) AS x
        UNION
        SELECT w.employee_number AS x
        FROM public.worker_accounts w
        WHERE w.user_id = v_profile.id AND w.employee_number IS NOT NULL AND w.employee_number >= 101
    ) s;

    IF p_requested_number IS NOT NULL AND p_requested_number > 0 THEN
        IF p_requested_number < 101 THEN
            RAISE EXCEPTION 'Employee number must be >= 101';
        END IF;
        IF p_requested_number = ANY(v_all_used) THEN
            RAISE EXCEPTION 'Employee number (%) is already used or reserved', p_requested_number;
        END IF;
        v_candidate := p_requested_number;
    ELSE
        SELECT GREATEST(
            101,
            COALESCE(v_profile.next_employee_number, 101),
            COALESCE((SELECT max(x) + 1 FROM unnest(v_all_used) AS x), 101)
        ) INTO v_candidate;
        WHILE v_candidate = ANY(v_all_used) LOOP
            v_candidate := v_candidate + 1;
        END LOOP;
    END IF;

    UPDATE public.profiles
    SET used_employee_numbers = (
            SELECT COALESCE(array_agg(DISTINCT x ORDER BY x), ARRAY[]::integer[])
            FROM unnest(v_all_used || v_candidate) AS x
        ),
        next_employee_number = GREATEST(COALESCE(next_employee_number, 101), v_candidate + 1),
        updated_at = now()
    WHERE id = v_profile.id;

    RETURN v_candidate;
END;
$$;

REVOKE ALL ON FUNCTION public.allocate_employee_number(uuid, integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.allocate_employee_number(uuid, integer) TO authenticated;

-- ----------------------------------------------------------------------------
-- 2. Phase 5: Separate public.company_settings table + RLS
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.company_settings (
    user_id uuid PRIMARY KEY REFERENCES public.profiles(id) ON DELETE CASCADE,
    company_name text NOT NULL DEFAULT '',
    work_start_time text NOT NULL DEFAULT '08:00',
    work_end_time text NOT NULL DEFAULT '17:00',
    work_days_per_week integer NOT NULL DEFAULT 6,
    daily_shift_hours integer NOT NULL DEFAULT 8,
    address text NOT NULL DEFAULT '',
    phone text NOT NULL DEFAULT '',
    email text NOT NULL DEFAULT '',
    notes text NOT NULL DEFAULT '',
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.company_settings ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.company_settings FROM PUBLIC, anon;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.company_settings TO authenticated;

DO $$
BEGIN
    DROP POLICY IF EXISTS company_settings_rw_own ON public.company_settings;
    IF to_regclass('public.profile_auth_identities') IS NOT NULL THEN
        EXECUTE $policy$
            CREATE POLICY company_settings_rw_own ON public.company_settings
                FOR ALL TO authenticated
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
            CREATE POLICY company_settings_rw_own ON public.company_settings
                FOR ALL TO authenticated
                USING (
                    EXISTS (
                        SELECT 1 FROM public.profiles p
                        WHERE p.id = user_id AND p.auth_user_id = auth.uid()
                    )
                )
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
-- 3. Phase 5: Configurable trial policy & install-bound anti-re-trial registry
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.trial_config (
    id integer PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    individual_max_workers integer NOT NULL DEFAULT 1,
    enterprise_max_workers integer NOT NULL DEFAULT 3,
    guest_trial_days integer NOT NULL DEFAULT 7,
    guest_trial_operations_limit integer NOT NULL DEFAULT 150,
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.trial_config
    ADD COLUMN IF NOT EXISTS individual_max_workers integer NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS enterprise_max_workers integer NOT NULL DEFAULT 3,
    ADD COLUMN IF NOT EXISTS guest_trial_days integer NOT NULL DEFAULT 7,
    ADD COLUMN IF NOT EXISTS guest_trial_operations_limit integer NOT NULL DEFAULT 150;

INSERT INTO public.trial_config (id, individual_max_workers, enterprise_max_workers, guest_trial_days, guest_trial_operations_limit)
VALUES (1, 1, 3, 7, 150)
ON CONFLICT (id) DO NOTHING;

CREATE TABLE IF NOT EXISTS public.trial_install_registry (
    install_id_hash text PRIMARY KEY CHECK (install_id_hash ~ '^[0-9a-f]{64}$'),
    account_tier text NOT NULL CHECK (account_tier IN ('INDIVIDUAL', 'ENTERPRISE')),
    started_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    max_workers integer NOT NULL DEFAULT 1,
    operations_limit integer NOT NULL DEFAULT 150,
    operations_used integer NOT NULL DEFAULT 0,
    claimed_by_user_id uuid REFERENCES public.profiles(id) ON DELETE SET NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- STRICT ZERO raw table access to PUBLIC, anon, or authenticated
ALTER TABLE public.trial_install_registry ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.trial_install_registry FROM PUBLIC, anon, authenticated;

-- Strict SECURITY DEFINER RPC for claiming or checking a hashed install ID (blocks reinstall bypasses)
CREATE OR REPLACE FUNCTION public.claim_or_check_guest_trial(
    p_install_id_hash text,
    p_account_tier text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_hash text := lower(trim(COALESCE(p_install_id_hash, '')));
    v_tier text := upper(trim(COALESCE(p_account_tier, 'INDIVIDUAL')));
    v_cfg public.trial_config%ROWTYPE;
    v_row public.trial_install_registry%ROWTYPE;
    v_max_workers integer;
    v_ops_limit integer;
    v_days integer;
    v_allowed boolean;
    v_reason text := '';
BEGIN
    IF v_hash !~ '^[0-9a-f]{64}$' THEN
        RAISE EXCEPTION 'Invalid install_id_hash format';
    END IF;

    IF v_tier NOT IN ('INDIVIDUAL', 'ENTERPRISE') THEN
        RAISE EXCEPTION 'Invalid account_tier: %', v_tier;
    END IF;

    SELECT * INTO v_cfg FROM public.trial_config WHERE id = 1;
    v_days := GREATEST(1, COALESCE(v_cfg.guest_trial_days, 7));
    v_ops_limit := GREATEST(1, COALESCE(v_cfg.guest_trial_operations_limit, 150));
    v_max_workers := CASE
        WHEN v_tier = 'ENTERPRISE' THEN GREATEST(1, COALESCE(v_cfg.enterprise_max_workers, 3))
        ELSE GREATEST(1, COALESCE(v_cfg.individual_max_workers, 1))
    END;

    -- First claim wins; tier and expiration clock are locked permanently for this install hash
    INSERT INTO public.trial_install_registry (
        install_id_hash, account_tier, started_at, expires_at, max_workers, operations_limit, operations_used, updated_at
    )
    VALUES (
        v_hash, v_tier, now(), now() + make_interval(days => v_days), v_max_workers, v_ops_limit, 0, now()
    )
    ON CONFLICT (install_id_hash) DO NOTHING;

    SELECT * INTO v_row
    FROM public.trial_install_registry
    WHERE install_id_hash = v_hash;

    IF v_row.claimed_by_user_id IS NOT NULL THEN
        v_allowed := false;
        v_reason := 'تم ربط الفترة التجريبية لهذا الجهاز بحساب مسجل مسبقاً. يرجى تسجيل الدخول للمتابعة.';
    ELSIF now() > v_row.expires_at THEN
        v_allowed := false;
        v_reason := 'انتهت الفترة التجريبية لهذا الجهاز على الخادم. يرجى تسجيل الدخول أو الاشتراك للمتابعة.';
    ELSIF v_row.operations_limit > 0 AND v_row.operations_used >= v_row.operations_limit THEN
        v_allowed := false;
        v_reason := 'تم استهلاك الحد الأقصى لعمليات التجربة المجانية على هذا الجهاز.';
    ELSIF v_row.account_tier <> v_tier THEN
        -- Enforce originally locked tier — do NOT grant a new trial on tier switch
        v_allowed := true;
        v_reason := '';
    ELSE
        v_allowed := true;
        v_reason := '';
    END IF;

    RETURN jsonb_build_object(
        'allowed', v_allowed,
        'account_tier', v_row.account_tier,
        'started_at', v_row.started_at,
        'expires_at', v_row.expires_at,
        'started_at_ms', (EXTRACT(EPOCH FROM v_row.started_at) * 1000)::bigint,
        'ends_at_ms', (EXTRACT(EPOCH FROM v_row.expires_at) * 1000)::bigint,
        'operations_used', v_row.operations_used,
        'operations_limit', v_row.operations_limit,
        'max_workers', v_row.max_workers,
        'reason', v_reason
    );
END;
$$;

REVOKE ALL ON FUNCTION public.claim_or_check_guest_trial(text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.claim_or_check_guest_trial(text, text) TO anon, authenticated;

-- Authenticated-only RPC to bind a guest install hash to the signed-in profile after confirmed sync
CREATE OR REPLACE FUNCTION public.link_guest_trial_install_to_profile(
    p_install_id_hash text,
    p_account_tier text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_hash text := lower(trim(COALESCE(p_install_id_hash, '')));
    v_tier text := upper(trim(COALESCE(p_account_tier, 'INDIVIDUAL')));
    v_cfg public.trial_config%ROWTYPE;
    v_row public.trial_install_registry%ROWTYPE;
    v_max_workers integer;
    v_ops_limit integer;
    v_days integer;
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;
    IF v_hash !~ '^[0-9a-f]{64}$' THEN
        RAISE EXCEPTION 'Invalid install_id_hash format';
    END IF;
    IF v_tier NOT IN ('INDIVIDUAL', 'ENTERPRISE') THEN
        RAISE EXCEPTION 'Invalid account_tier: %', v_tier;
    END IF;

    IF to_regprocedure('public.resolve_current_profile(boolean)') IS NOT NULL THEN
        SELECT * INTO v_profile FROM public.resolve_current_profile(true);
    ELSE
        SELECT * INTO v_profile FROM public.profiles WHERE auth_user_id = v_auth_uid LIMIT 1;
    END IF;

    IF v_profile.id IS NULL THEN
        RAISE EXCEPTION 'Profile not found';
    END IF;

    SELECT * INTO v_cfg FROM public.trial_config WHERE id = 1;
    v_days := GREATEST(1, COALESCE(v_cfg.guest_trial_days, 7));
    v_ops_limit := GREATEST(1, COALESCE(v_cfg.guest_trial_operations_limit, 150));
    v_max_workers := CASE
        WHEN v_tier = 'ENTERPRISE' THEN GREATEST(1, COALESCE(v_cfg.enterprise_max_workers, 3))
        ELSE GREATEST(1, COALESCE(v_cfg.individual_max_workers, 1))
    END;

    INSERT INTO public.trial_install_registry (
        install_id_hash, account_tier, started_at, expires_at, max_workers, operations_limit, operations_used, claimed_by_user_id, updated_at
    )
    VALUES (
        v_hash, v_tier, now(), now() + make_interval(days => v_days), v_max_workers, v_ops_limit, 0, v_profile.id, now()
    )
    ON CONFLICT (install_id_hash) DO UPDATE
    SET claimed_by_user_id = COALESCE(public.trial_install_registry.claimed_by_user_id, v_profile.id),
        updated_at = now()
    WHERE public.trial_install_registry.claimed_by_user_id IS NULL
       OR public.trial_install_registry.claimed_by_user_id = v_profile.id;

    SELECT * INTO v_row
    FROM public.trial_install_registry
    WHERE install_id_hash = v_hash;

    IF v_row.claimed_by_user_id IS DISTINCT FROM v_profile.id THEN
        RAISE EXCEPTION 'This device trial is already linked to another account';
    END IF;

    RETURN jsonb_build_object(
        'allowed', false,
        'account_tier', v_row.account_tier,
        'started_at', v_row.started_at,
        'expires_at', v_row.expires_at,
        'started_at_ms', (EXTRACT(EPOCH FROM v_row.started_at) * 1000)::bigint,
        'ends_at_ms', (EXTRACT(EPOCH FROM v_row.expires_at) * 1000)::bigint,
        'operations_used', v_row.operations_used,
        'operations_limit', v_row.operations_limit,
        'max_workers', v_row.max_workers,
        'reason', ''
    );
END;
$$;

REVOKE ALL ON FUNCTION public.link_guest_trial_install_to_profile(text, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.link_guest_trial_install_to_profile(text, text) TO authenticated;

-- ----------------------------------------------------------------------------
-- 4. Hardened public.process_sync_batch
--    Preserves 100% of Phase 2 checks, PAYMENT_REQUEST -> submit_manual_payment_request,
--    with_spending, and SPENDING_HISTORY; adds COMPANY_SETTINGS, worker employee metadata,
--    and exact single-count TRANSACTION metering.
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
BEGIN
    -- 4.1 Authentication check
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    -- 4.2 Resolve authenticated profile (uses resolve_current_profile when available)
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

    -- 4.3 Verify p_local_user_id matches the authenticated profile
    IF p_local_user_id IS NULL THEN
        RAISE EXCEPTION 'Local user id is required';
    END IF;

    IF v_profile.local_user_id IS DISTINCT FROM p_local_user_id THEN
        RAISE EXCEPTION 'Local user id does not match authenticated profile';
    END IF;

    -- 4.4 Verify p_device_id is registered and owned by this account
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

    -- 4.5 Evaluate subscription / trial / read-only permissions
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

            -- 4.6 Validate allowed entity types and operations
            IF v_entity_type NOT IN (
                'PROFILE',
                'COMPANY_SETTINGS',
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

            -- 4.7 Enforce subscription / read-only write restrictions
            IF v_operation <> 'HEARTBEAT'
               AND v_entity_type NOT IN ('PROFILE', 'PAYMENT_REQUEST')
               AND NOT v_eval.can_write THEN
                v_deferred := v_deferred || to_jsonb(v_event_id::text);
                CONTINUE;
            END IF;

            v_incoming_updated_ms := COALESCE(NULLIF((v_payload->>'updated_at_ms')::bigint, 0), v_client_created_ms);
            v_incoming_updated_ts := LEAST(to_timestamp(v_incoming_updated_ms / 1000.0), now() + interval '1 day');

            -- 4.8 Enforce worker limit for non-archived WORKER upserts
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

            -- 4.9 Atomic idempotency gate + prevent event_id reuse across accounts/devices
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

                    WHEN 'COMPANY_SETTINGS' THEN
                        INSERT INTO public.company_settings (
                            user_id, company_name, work_start_time, work_end_time,
                            work_days_per_week, daily_shift_hours, address, phone, email, notes, updated_at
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
                            updated_at = EXCLUDED.updated_at
                        WHERE (EXTRACT(EPOCH FROM public.company_settings.updated_at) * 1000)::bigint <= v_incoming_updated_ms;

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
                        -- Single-count metering: check existence before upsert so edits/retries never double-count
                        SELECT EXISTS (
                            SELECT 1 FROM public.worker_transactions wt
                            WHERE wt.client_uuid = v_client_uuid AND wt.user_id = v_profile.id
                        ) INTO v_tx_existed;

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
-- 5. Update public.pull_user_cloud_data (preserves all 8 existing keys + adds
--    company_settings with updated_at_ms & employee_registry)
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
