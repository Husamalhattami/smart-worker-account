-- ============================================================================
-- Migration: 20270101_activation_codes.sql
-- Purpose: Single-use activation codes carrying seat count + expiration date,
--          with full issuer audit trail (issued_by, issued_at) and atomic
--          server-side redemption via SECURITY DEFINER RPC.
-- Note: Strictly additive. Does NOT alter existing tables, sync, or finance logic.
-- ============================================================================

CREATE TABLE IF NOT EXISTS public.activation_codes (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    code text NOT NULL UNIQUE,
    seats_count integer NOT NULL CHECK (seats_count >= 1),
    duration_days integer NOT NULL CHECK (duration_days >= 1),
    expires_at timestamptz NOT NULL,
    issued_by uuid NOT NULL REFERENCES auth.users(id) ON DELETE RESTRICT,
    issued_at timestamptz NOT NULL DEFAULT now(),
    redeemed_by uuid REFERENCES auth.users(id) ON DELETE SET NULL,
    redeemed_at timestamptz,
    note text NOT NULL DEFAULT '',
    CONSTRAINT activation_codes_code_nonempty CHECK (length(trim(code)) >= 4),
    CONSTRAINT activation_codes_code_upper CHECK (code = upper(trim(code))),
    CONSTRAINT activation_codes_redeem_pair CHECK (
        (redeemed_by IS NULL AND redeemed_at IS NULL)
        OR (redeemed_by IS NOT NULL AND redeemed_at IS NOT NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_activation_codes_expires_at
    ON public.activation_codes(expires_at)
    WHERE redeemed_at IS NULL;

-- Zero-trust RLS: normal clients have NO direct table access; RPCs only.
ALTER TABLE public.activation_codes ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON TABLE public.activation_codes FROM PUBLIC, anon, authenticated;

-- ----------------------------------------------------------------------------
-- Admin-only helper to issue a new single-use activation code
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.issue_activation_code(
    p_code text,
    p_seats_count integer,
    p_duration_days integer,
    p_expires_at timestamptz,
    p_note text DEFAULT ''
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_norm_code text := upper(trim(COALESCE(p_code, '')));
    v_row public.activation_codes%ROWTYPE;
BEGIN
    IF v_uid IS NULL THEN
        RETURN jsonb_build_object('ok', false, 'error', 'NOT_SIGNED_IN');
    END IF;

    IF NOT COALESCE(public.is_current_admin(), false) THEN
        RAISE EXCEPTION 'Forbidden: admin only' USING ERRCODE = '42501';
    END IF;

    IF length(v_norm_code) < 4 THEN
        RETURN jsonb_build_object('ok', false, 'error', 'INVALID_CODE');
    END IF;

    IF COALESCE(p_seats_count, 0) < 1 OR COALESCE(p_duration_days, 0) < 1 THEN
        RETURN jsonb_build_object('ok', false, 'error', 'INVALID_PARAMETERS');
    END IF;

    IF p_expires_at IS NULL OR p_expires_at <= now() THEN
        RETURN jsonb_build_object('ok', false, 'error', 'INVALID_EXPIRY');
    END IF;

    INSERT INTO public.activation_codes (
        code, seats_count, duration_days, expires_at, issued_by, issued_at, note
    )
    VALUES (
        v_norm_code,
        p_seats_count,
        p_duration_days,
        p_expires_at,
        v_uid,
        now(),
        left(trim(COALESCE(p_note, '')), 240)
    )
    RETURNING * INTO v_row;

    RETURN jsonb_build_object(
        'ok', true,
        'id', v_row.id,
        'code', v_row.code,
        'seats_count', v_row.seats_count,
        'duration_days', v_row.duration_days,
        'expires_at', v_row.expires_at,
        'issued_by', v_row.issued_by,
        'issued_at', v_row.issued_at
    );
EXCEPTION
    WHEN unique_violation THEN
        RETURN jsonb_build_object('ok', false, 'error', 'CODE_EXISTS');
END;
$$;

REVOKE ALL ON FUNCTION public.issue_activation_code(text, integer, integer, timestamptz, text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.issue_activation_code(text, integer, integer, timestamptz, text) TO authenticated;

-- ----------------------------------------------------------------------------
-- Atomic single-use activation code redemption for authenticated users
-- Locks the row FOR UPDATE so concurrent calls cannot redeem the same code twice.
-- ----------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.redeem_activation_code(
    p_code text
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_norm_code text := upper(trim(COALESCE(p_code, '')));
    v_code_row public.activation_codes%ROWTYPE;
    v_profile public.profiles%ROWTYPE;
    v_new_max_workers integer;
    v_new_account_tier text;
    v_new_access_until timestamptz;
BEGIN
    IF v_uid IS NULL THEN
        RETURN jsonb_build_object('ok', false, 'error', 'NOT_SIGNED_IN');
    END IF;

    IF length(v_norm_code) < 4 THEN
        RETURN jsonb_build_object('ok', false, 'error', 'INVALID_CODE');
    END IF;

    SELECT *
      INTO v_code_row
      FROM public.activation_codes
     WHERE code = v_norm_code
     FOR UPDATE;

    IF NOT FOUND THEN
        RETURN jsonb_build_object('ok', false, 'error', 'CODE_NOT_FOUND');
    END IF;

    IF v_code_row.redeemed_at IS NOT NULL THEN
        RETURN jsonb_build_object(
            'ok', false,
            'error', 'CODE_ALREADY_USED',
            'redeemed_at', v_code_row.redeemed_at
        );
    END IF;

    IF v_code_row.expires_at <= now() THEN
        RETURN jsonb_build_object(
            'ok', false,
            'error', 'CODE_EXPIRED',
            'expires_at', v_code_row.expires_at
        );
    END IF;

    SELECT *
      INTO v_profile
      FROM public.profiles
     WHERE auth_user_id = v_uid
     FOR UPDATE;

    IF NOT FOUND THEN
        RETURN jsonb_build_object('ok', false, 'error', 'PROFILE_NOT_FOUND');
    END IF;

    v_new_max_workers := GREATEST(COALESCE(v_profile.max_workers, 1), 1) + v_code_row.seats_count;
    v_new_account_tier := CASE
        WHEN v_code_row.seats_count > 1 THEN 'ENTERPRISE'
        ELSE COALESCE(NULLIF(upper(trim(COALESCE(v_profile.account_tier::text, ''))), ''), 'INDIVIDUAL')
    END;
    v_new_access_until := GREATEST(now(), COALESCE(v_profile.access_until, now()))
                          + make_interval(days => v_code_row.duration_days);

    UPDATE public.activation_codes
       SET redeemed_by = v_uid,
           redeemed_at = now()
     WHERE id = v_code_row.id;

    UPDATE public.profiles
       SET max_workers = v_new_max_workers,
           account_tier = v_new_account_tier,
           access_until = v_new_access_until,
           account_status = 'ACTIVE',
           updated_at = now()
     WHERE id = v_profile.id;

    RETURN jsonb_build_object(
        'ok', true,
        'code', v_code_row.code,
        'seats_added', v_code_row.seats_count,
        'new_max_workers', v_new_max_workers,
        'account_tier', v_new_account_tier,
        'duration_days', v_code_row.duration_days,
        'access_until', v_new_access_until,
        'redeemed_at', now()
    );
END;
$$;

REVOKE ALL ON FUNCTION public.redeem_activation_code(text) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.redeem_activation_code(text) TO authenticated;
