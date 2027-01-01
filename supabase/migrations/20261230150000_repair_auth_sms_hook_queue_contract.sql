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
  -- Mandatory Yemen phone OTP verification has been disabled per owner decision.
  -- Function signature and otp_requests table/data are preserved as a safe no-op hook.
  return pg_catalog.jsonb_build_object(
    'success', true,
    'disabled', true,
    'reason', 'phone_verification_disabled'
  );
end;
$function$;

-- Auth must be able to invoke the hook; ordinary client roles must not.
revoke all on function public.send_sms_to_gateway_v2(jsonb)
  from public, anon, authenticated, service_role;
grant execute on function public.send_sms_to_gateway_v2(jsonb)
  to supabase_auth_admin;
