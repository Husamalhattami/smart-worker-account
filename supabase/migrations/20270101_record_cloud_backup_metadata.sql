-- ============================================================================
-- Migration: 20270101_record_cloud_backup_metadata.sql
-- Purpose: Standalone additive RPC for recording encrypted cloud backup
--          metadata on public.profiles so the app's Cloud Backup button
--          does not fail with HTTP 404.
-- Note: Uses direct auth_user_id = auth.uid() lookup only (standalone RPC).
-- ============================================================================

BEGIN;

ALTER TABLE public.profiles
    ADD COLUMN IF NOT EXISTS last_backup_at timestamptz,
    ADD COLUMN IF NOT EXISTS last_backup_status text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS last_backup_error text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS last_backup_object_path text NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS last_backup_size_bytes bigint NOT NULL DEFAULT 0;

CREATE OR REPLACE FUNCTION public.record_cloud_backup_metadata(
    p_object_path text,
    p_status text,
    p_error text DEFAULT '',
    p_size_bytes bigint DEFAULT 0,
    p_backup_at timestamptz DEFAULT now()
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_profile public.profiles%ROWTYPE;
    v_clean_path text := COALESCE(trim(p_object_path), '');
    v_folder text := split_part(COALESCE(trim(p_object_path), ''), '/', 1);
    v_clean_status text := upper(COALESCE(NULLIF(trim(p_status), ''), 'SUCCESS'));
    v_folder_allowed boolean := false;
BEGIN
    IF v_auth_uid IS NULL THEN
        RETURN jsonb_build_object('success', false, 'error', 'NOT_SIGNED_IN');
    END IF;

    SELECT *
      INTO v_profile
      FROM public.profiles
     WHERE auth_user_id = v_auth_uid
     LIMIT 1;

    IF v_profile.id IS NULL THEN
        RETURN jsonb_build_object('success', false, 'error', 'PROFILE_NOT_FOUND');
    END IF;

    IF length(v_clean_path) > 0 THEN
        v_folder_allowed := (
            v_folder = v_auth_uid::text
            OR v_folder = COALESCE(v_profile.auth_user_id::text, '')
            OR v_folder = v_profile.id::text
        );
        IF NOT v_folder_allowed THEN
            RAISE EXCEPTION 'Forbidden: cloud backup path does not belong to authenticated user'
                USING ERRCODE = '42501';
        END IF;
    END IF;

    PERFORM set_config('app.trusted_rpc', 'on', true);

    UPDATE public.profiles
       SET last_backup_at = CASE WHEN v_clean_status = 'SUCCESS' THEN COALESCE(p_backup_at, now()) ELSE last_backup_at END,
           last_backup_status = left(v_clean_status, 32),
           last_backup_error = left(COALESCE(p_error, ''), 300),
           last_backup_object_path = CASE WHEN length(v_clean_path) > 0 THEN left(v_clean_path, 240) ELSE last_backup_object_path END,
           last_backup_size_bytes = CASE WHEN COALESCE(p_size_bytes, 0) > 0 THEN p_size_bytes ELSE last_backup_size_bytes END,
           updated_at = now()
     WHERE id = v_profile.id;

    RETURN jsonb_build_object('success', true);
END;
$$;

REVOKE ALL ON FUNCTION public.record_cloud_backup_metadata(text, text, text, bigint, timestamptz) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.record_cloud_backup_metadata(text, text, text, bigint, timestamptz) TO authenticated;

COMMIT;
