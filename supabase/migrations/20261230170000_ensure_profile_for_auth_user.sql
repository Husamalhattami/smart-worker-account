-- ============================================================================
-- Applied live on 2026-12-30 as migration "fix_otp_queue_reclaim_and_missing_profile"
-- (together with reclaim_stale_otp_requests + the mirrored SMS hook).
--
-- Root cause it closes: an auth user whose email/phone is confirmed can end up
-- with NO row in public.profiles. Phone login then resolves to nothing, so the
-- user is authenticated but cannot use the app ("الدخول بالهاتف يفشل").
-- Verified live: auth.users = 3 while profiles = 2.
--
-- Safe properties:
--   * idempotent: returns the existing profile if one already exists
--     (verified live: created = false on a second call);
--   * a signed-in caller can only repair their own row (auth.uid() wins and a
--     mismatching p_auth_user_id is rejected);
--   * the SECURITY DEFINER context (no end-user JWT) is what allows the
--     server-side repair to insert while trg_require_verified_contact_for_profile_insert
--     still blocks unverified client inserts;
--   * trg_sync_profile_phone_verification_from_auth then marks the row
--     phone_verified = true only when auth.users.phone_confirmed_at proves it.
-- ============================================================================

create or replace function public.ensure_profile_for_auth_user(p_auth_user_id uuid default null)
returns jsonb
language plpgsql
security definer
set search_path to ''
as $function$
declare
  v_uid uuid := coalesce(auth.uid(), p_auth_user_id);
  v_profile_id uuid;
  v_created boolean := false;
  v_email text;
  v_phone text;
  v_name text;
begin
  if v_uid is null then
    raise exception 'ENSURE_PROFILE_NO_SUBJECT';
  end if;

  if auth.uid() is not null and p_auth_user_id is not null and p_auth_user_id <> auth.uid() then
    raise exception 'ENSURE_PROFILE_FORBIDDEN';
  end if;

  select p.id into v_profile_id
  from public.profiles p
  where p.auth_user_id = v_uid
  limit 1;

  if v_profile_id is not null then
    return pg_catalog.jsonb_build_object(
      'created', false, 'profile_id', v_profile_id, 'auth_user_id', v_uid
    );
  end if;

  select coalesce(u.email, ''), coalesce(u.phone, ''), coalesce(u.raw_user_meta_data ->> 'full_name', '')
    into v_email, v_phone, v_name
  from auth.users u
  where u.id = v_uid;

  if not found then
    raise exception 'ENSURE_PROFILE_AUTH_USER_NOT_FOUND:%', v_uid;
  end if;

  insert into public.profiles (auth_user_id, local_user_id, display_name, phone, email)
  values (
    v_uid,
    v_uid,
    coalesce(nullif(btrim(v_name), ''), nullif(split_part(v_email, '@', 1), ''), 'مستخدم'),
    btrim(v_phone),
    btrim(v_email)
  )
  on conflict (auth_user_id) do nothing
  returning id into v_profile_id;

  if v_profile_id is null then
    select p.id into v_profile_id
    from public.profiles p
    where p.auth_user_id = v_uid
    limit 1;
  else
    v_created := true;
  end if;

  return pg_catalog.jsonb_build_object(
    'created', v_created, 'profile_id', v_profile_id, 'auth_user_id', v_uid
  );
end;
$function$;

revoke all on function public.ensure_profile_for_auth_user(uuid) from public;
revoke all on function public.ensure_profile_for_auth_user(uuid) from anon;
grant execute on function public.ensure_profile_for_auth_user(uuid) to authenticated;
grant execute on function public.ensure_profile_for_auth_user(uuid) to service_role;

-- MANUAL ONE-OFF (already executed, kept for audit):
-- select public.ensure_profile_for_auth_user('d77982a3-5185-4e04-aed1-1e0caaf0750b'::uuid);
-- -> created profile 7870e62b-ae41-4fbc-8988-6dc416792ebb, phone_verified = true
