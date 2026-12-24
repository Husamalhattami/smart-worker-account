-- Prevent profile-level self-referral links.
-- Repair the existing invalid admin self-link before enforcing the invariant.

BEGIN;

UPDATE public.profiles
SET referred_by_user_id = NULL,
    referred_by_code = NULL,
    updated_at = now()
WHERE referred_by_user_id = id
   OR (
       referred_by_code IS NOT NULL
       AND invite_code IS NOT NULL
       AND upper(btrim(referred_by_code)) = upper(btrim(invite_code))
   );

ALTER TABLE public.profiles
    ADD CONSTRAINT profiles_no_self_referral
    CHECK (
        (referred_by_user_id IS NULL OR referred_by_user_id <> id)
        AND (
            referred_by_code IS NULL
            OR invite_code IS NULL
            OR upper(btrim(referred_by_code)) <> upper(btrim(invite_code))
        )
    ) NOT VALID;

ALTER TABLE public.profiles
    VALIDATE CONSTRAINT profiles_no_self_referral;

CREATE OR REPLACE FUNCTION public.guard_profile_referral_fields()
RETURNS trigger
LANGUAGE plpgsql
SET search_path TO 'public'
AS $function$
BEGIN
    IF NEW.referred_by_user_id IS NOT NULL
       AND NEW.referred_by_user_id = NEW.id THEN
        RAISE EXCEPTION 'لا يمكنك استخدام رمز الدعوة الخاص بك';
    END IF;

    IF NEW.referred_by_code IS NOT NULL
       AND NEW.invite_code IS NOT NULL
       AND upper(btrim(NEW.referred_by_code)) = upper(btrim(NEW.invite_code)) THEN
        RAISE EXCEPTION 'لا يمكنك استخدام رمز الدعوة الخاص بك';
    END IF;

    IF current_user <> 'postgres' THEN
        IF TG_OP = 'INSERT' THEN
            IF NEW.invite_code IS NOT NULL
               OR NEW.referred_by_user_id IS NOT NULL
               OR NEW.referred_by_code IS NOT NULL THEN
                RAISE EXCEPTION 'Referral fields can only be set by the trusted account bootstrap process';
            END IF;
        ELSE
            IF NEW.invite_code IS DISTINCT FROM OLD.invite_code
               OR NEW.referred_by_user_id IS DISTINCT FROM OLD.referred_by_user_id
               OR NEW.referred_by_code IS DISTINCT FROM OLD.referred_by_code THEN
                RAISE EXCEPTION 'Referral fields cannot be changed by a client';
            END IF;
            NEW.display_name := regexp_replace(
                COALESCE(NEW.display_name, ''),
                '[[:space:]]*[[]ref:SW-[A-Za-z0-9_-]{3,24}[]]',
                '',
                'gi'
            );
        END IF;
    END IF;

    RETURN NEW;
END;
$function$;

COMMIT;
