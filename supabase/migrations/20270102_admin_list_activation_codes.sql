-- ============================================================================
-- Migration: 20270102_admin_list_activation_codes.sql
-- Purpose: Admin-only RPC to list issued activation codes and redemption
--          status without exposing direct SELECT access on activation_codes.
-- ============================================================================

BEGIN;

CREATE OR REPLACE FUNCTION public.admin_list_activation_codes(
    p_limit integer DEFAULT 100
)
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_safe_limit integer := LEAST(GREATEST(COALESCE(p_limit, 100), 1), 500);
    v_items jsonb;
BEGIN
    IF v_uid IS NULL THEN
        RETURN jsonb_build_object('ok', false, 'error', 'NOT_SIGNED_IN');
    END IF;

    IF NOT COALESCE(public.is_current_admin(), false) THEN
        RAISE EXCEPTION 'Forbidden: admin only' USING ERRCODE = '42501';
    END IF;

    SELECT COALESCE(jsonb_agg(row_item), '[]'::jsonb)
      INTO v_items
      FROM (
          SELECT jsonb_build_object(
              'code', ac.code,
              'seats_count', ac.seats_count,
              'duration_days', ac.duration_days,
              'expires_at', ac.expires_at,
              'redeemed_at', ac.redeemed_at,
              'redeemed_by_email', COALESCE(NULLIF(p.email, ''), NULLIF(u.email, ''), ''),
              'note', COALESCE(ac.note, ''),
              'created_at', ac.issued_at
          ) AS row_item
          FROM public.activation_codes ac
          LEFT JOIN public.profiles p ON p.auth_user_id = ac.redeemed_by
          LEFT JOIN auth.users u ON u.id = ac.redeemed_by
          ORDER BY ac.issued_at DESC
          LIMIT v_safe_limit
      ) sub;

    RETURN jsonb_build_object(
        'ok', true,
        'items', v_items
    );
END;
$$;

REVOKE ALL ON FUNCTION public.admin_list_activation_codes(integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.admin_list_activation_codes(integer) TO authenticated;

COMMIT;
