CREATE OR REPLACE FUNCTION public.current_auth_phone_link_status()
RETURNS jsonb
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
DECLARE
    v_auth_uid uuid := auth.uid();
    v_auth_phone text := '';
    v_profile_phone text := '';
    v_phone_confirmed_at timestamptz;
    v_is_anonymous boolean := true;
    v_auth_digits text := '';
    v_profile_digits text := '';
BEGIN
    IF v_auth_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    SELECT
        COALESCE(u.phone, ''),
        u.phone_confirmed_at,
        COALESCE(u.is_anonymous, false)
    INTO
        v_auth_phone,
        v_phone_confirmed_at,
        v_is_anonymous
    FROM auth.users AS u
    WHERE u.id = v_auth_uid;

    IF NOT FOUND OR v_is_anonymous OR v_phone_confirmed_at IS NULL OR btrim(v_auth_phone) = '' THEN
        RETURN jsonb_build_object('verified', false, 'phone', '');
    END IF;

    v_auth_digits := regexp_replace(
        translate(btrim(v_auth_phone), '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹', '01234567890123456789'),
        '[^0-9]', '', 'g'
    );
    IF left(v_auth_digits, 2) = '00' THEN
        v_auth_digits := substr(v_auth_digits, 3);
    END IF;
    IF v_auth_digits ~ '^7[0-9]{8}$' THEN
        v_auth_digits := '967' || v_auth_digits;
    ELSIF v_auth_digits ~ '^07[0-9]{8}$' THEN
        v_auth_digits := '967' || substr(v_auth_digits, 2);
    END IF;
    IF v_auth_digits !~ '^967(70|71|73|77|78)[0-9]{7}$' THEN
        RETURN jsonb_build_object('verified', false, 'phone', '');
    END IF;

    SELECT COALESCE(p.phone, '')
    INTO v_profile_phone
    FROM public.profiles AS p
    WHERE p.auth_user_id = v_auth_uid
    LIMIT 1;
    IF NOT FOUND OR btrim(v_profile_phone) = '' THEN
        RETURN jsonb_build_object('verified', false, 'phone', '');
    END IF;

    v_profile_digits := regexp_replace(
        translate(btrim(v_profile_phone), '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹', '01234567890123456789'),
        '[^0-9]', '', 'g'
    );
    IF left(v_profile_digits, 2) = '00' THEN
        v_profile_digits := substr(v_profile_digits, 3);
    END IF;
    IF v_profile_digits ~ '^7[0-9]{8}$' THEN
        v_profile_digits := '967' || v_profile_digits;
    ELSIF v_profile_digits ~ '^07[0-9]{8}$' THEN
        v_profile_digits := '967' || substr(v_profile_digits, 2);
    END IF;

    IF v_profile_digits = v_auth_digits THEN
        RETURN jsonb_build_object('verified', true, 'phone', v_auth_phone);
    END IF;
    RETURN jsonb_build_object('verified', false, 'phone', '');
END;
$function$;

REVOKE ALL ON FUNCTION public.current_auth_phone_link_status() FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.current_auth_phone_link_status() TO authenticated, service_role;

COMMENT ON FUNCTION public.current_auth_phone_link_status() IS
'Returns whether the current authenticated user has a confirmed Yemeni phone matching the phone stored on their own profile. Read-only; does not modify profile data.';
