-- Repair the Supabase Auth Send SMS hook queue contract.
-- Keep the existing function name so an already-configured Auth Hook continues to work.
create or replace function public.send_sms_to_gateway_v2(event jsonb)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $function$
declare
  v_phone text;
  v_otp text;
  v_request_id bigint;
begin
  -- Support normal OTP requests and phone-link/change hook payloads.
  v_phone := coalesce(
    nullif(btrim(event #>> '{user,new_phone}'), ''),
    nullif(btrim(event #>> '{user,phone}'), ''),
    nullif(btrim(event ->> 'phone'), '')
  );

  v_otp := coalesce(
    nullif(btrim(event #>> '{sms,otp}'), ''),
    nullif(btrim(event ->> 'otp'), '')
  );

  if v_phone is null then
    raise exception 'SEND_SMS_HOOK_PHONE_MISSING';
  end if;

  if v_otp is null then
    raise exception 'SEND_SMS_HOOK_OTP_MISSING';
  end if;

  insert into public.otp_requests (
    phone,
    otp_code,
    message,
    status,
    request_type,
    source_app,
    is_authorized
  )
  values (
    v_phone,
    v_otp,
    'حساب العامل الذكي' || E'\n' ||
    'رمز التحقق الخاص بك هو: ' || v_otp || E'\n' ||
    'يرجى عدم مشاركة هذا الرمز مع أي شخص حفاظًا على أمان حسابك.',
    'pending',
    'otp',
    'smart_worker',
    true
  )
  returning id into v_request_id;

  return pg_catalog.jsonb_build_object(
    'success', true,
    'request_id', v_request_id
  );
end;
$function$;

-- Auth must be able to invoke the hook; ordinary client roles must not.
revoke all on function public.send_sms_to_gateway_v2(jsonb)
  from public, anon, authenticated, service_role;
grant execute on function public.send_sms_to_gateway_v2(jsonb)
  to supabase_auth_admin;
