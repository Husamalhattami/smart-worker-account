-- Phases 3, 4 & 5: Employee Numbering, Company Settings, Configurable Trial Policy & Install Registry
-- Purpose:
--   1) Phase 3 (Employees):
--        * Add employee_number, contact_phone, contact_email, employee_notes to public.worker_accounts
--        * Enforce uniqueness per organization via partial unique index (user_id, employee_number)
--        * Track monotonic next_employee_number (starting at 101) & used_employee_numbers integer[] on public.profiles
--          so deleted/archived employee numbers are NEVER reused
--        * Add server-side RPC public.allocate_employee_number(...) for atomic allocation
--        * Add trigger preventing modification of a saved employee_number (>= 101)
--   2) Phase 5 (Company Settings & Configurable Guest Trial):
--        * Create public.company_settings separate from employee settings, with RLS using
--          direct profiles.auth_user_id = auth.uid() (+ optional profile_auth_identities)
--          — ZERO dependency on is_profile_owned_by_auth_uid
--        * Add configurable trial columns to public.trial_config:
--            individual_max_workers (default 1), enterprise_max_workers (default 3),
--            guest_trial_days (default 7), guest_trial_operations_limit (default 150)
--        * Create public.trial_install_registry to bind free trials to install_id_hash
--          and block easy re-trials after reinstall server-side
--        * Provide public.pull_user_cloud_data() preserving all 8 existing keys + adding
--          company_settings and employee_registry
--
-- Safety:
--   * Strictly additive & idempotent — does NOT drop any table, row, balance, or security check.
--   * Does NOT modify process_sync_batch's PAYMENT_REQUEST -> submit_manual_payment_request path,
--     Phase 1 with_spending, or Phase 2 SPENDING_HISTORY handling.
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

    SELECT * INTO v_profile
    FROM public.profiles
    WHERE id = p_profile_id
    FOR UPDATE;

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
    install_id_hash text PRIMARY KEY,
    account_tier text NOT NULL CHECK (account_tier IN ('INDIVIDUAL', 'ENTERPRISE')),
    started_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz NOT NULL,
    max_workers integer NOT NULL DEFAULT 1,
    operations_limit integer NOT NULL DEFAULT 150,
    operations_used integer NOT NULL DEFAULT 0,
    claimed_by_user_id uuid REFERENCES public.profiles(id) ON DELETE SET NULL,
    updated_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE public.trial_install_registry ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON TABLE public.trial_install_registry FROM PUBLIC, anon, authenticated;

-- ----------------------------------------------------------------------------
-- 4. Update public.pull_user_cloud_data (preserves all 8 existing keys + adds company_settings & employee_registry)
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
            SELECT to_jsonb(cs) FROM public.company_settings cs WHERE cs.user_id = v_profile.id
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
