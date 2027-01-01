-- ============================================================================
-- Align the repository with the SMS hook that is ALREADY deployed on the live
-- project (uhltmyilhsjusssvughr), and add the missing piece: reclaiming OTP
-- rows that get stuck in 'processing' forever.
--
-- Verified live on 2026-12-30:
--   * public.send_sms_to_gateway_v2 on the server already renders
--     message_templates via private.render_message_template() and writes
--     template_key / template_version.  The version committed in
--     20261230150000_repair_auth_sms_hook_queue_contract.sql is the OLD one
--     (hardcoded body, template_key = NULL).  Deploying the repo as-is would
--     REGRESS the live hook -> this migration restores it.
--   * There is no pg_cron, no trigger on otp_requests and no RPC that resets
--     'processing'.  Any attempt whose gateway answer never arrives stays
--     'processing' forever and the user never gets a code or a retry.
--
-- This migration is idempotent (CREATE OR REPLACE).
-- ============================================================================

begin;

-- ----------------------------------------------------------------------------
-- 1) Housekeeping: reclaim OTP rows abandoned by the SMS gateway.
--    Safe to call manually, from the gateway edge function, or from cron.
-- ----------------------------------------------------------------------------
create or replace function public.reclaim_stale_otp_requests(
  p_stale_after interval default interval '3 minutes'
)
returns integer
language plpgsql
security definer
set search_path to ''
as $function$
declare
  v_count integer;
begin
  if p_stale_after is null or p_stale_after < interval '30 seconds' then
    p_stale_after := interval '30 seconds';
  end if;

  with stale as (
    update public.otp_requests o
       set status = 'failed',
           error_message = case
             when coalesce(btrim(o.error_message), '') = '' then
               'انتهت مهلة تأكيد الإرسال من البوابة (استُرجعت تلقائياً)'
             else
               o.error_message || ' | انتهت مهلة تأكيد الإرسال من البوابة (استُرجعت تلقائياً)'
           end
     where o.status = 'processing'
       and o.sent_at is null
       and o.request_type = 'otp'
       and o.created_at < now() - p_stale_after
    returning 1
  )
  select count(*) into v_count from stale;

  return v_count;
end;
$function$;

revoke all on function public.reclaim_stale_otp_requests(interval) from public;
revoke all on function public.reclaim_stale_otp_requests(interval) from anon;
revoke all on function public.reclaim_stale_otp_requests(interval) from authenticated;
grant execute on function public.reclaim_stale_otp_requests(interval) to service_role;

-- ----------------------------------------------------------------------------
-- 2) The live SMS hook (mirrors the deployed definition) + stale reclaim.
--    Template selection:
--      * phone change (user.new_phone present) -> OTP_PHONE_VERIFICATION
--      * user_metadata.message_template_key / otp_template_key
--      * otherwise -> OTP_ACTIVATION
--    The body always comes from public.message_templates.
-- ----------------------------------------------------------------------------
create or replace function public.send_sms_to_gateway_v2(event jsonb)
returns jsonb
language plpgsql
security definer
set search_path to ''
as $function$
declare
  v_phone text;
  v_otp text;
  v_request_id bigint;
  v_template_key text;
  v_template_version integer;
  v_message text;
  v_channel text;
  v_user_template_key text;
begin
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

  -- Never leave previous attempts hanging in 'processing'.
  perform public.reclaim_stale_otp_requests(interval '3 minutes');

  v_user_template_key := coalesce(
    nullif(btrim(event #>> '{user,user_metadata,message_template_key}'), ''),
    nullif(btrim(event #>> '{user,user_metadata,otp_template_key}'), '')
  );

  if nullif(btrim(event #>> '{user,new_phone}'), '') is not null then
    v_template_key := 'OTP_PHONE_VERIFICATION';
  elsif v_user_template_key is not null then
    v_template_key := upper(v_user_template_key);
  else
    v_template_key := 'OTP_ACTIVATION';
  end if;

  if v_template_key not in ('OTP_ACTIVATION', 'OTP_PHONE_VERIFICATION', 'OTP_PASSWORD_RESET') then
    raise exception 'SEND_SMS_HOOK_TEMPLATE_KEY_NOT_ALLOWED:%', v_template_key;
  end if;

  select mt.version, mt.channel
    into v_template_version, v_channel
  from public.message_templates mt
  where mt.template_key = v_template_key
    and mt.is_active = true
  limit 1;

  if not found then
    raise exception 'SEND_SMS_HOOK_TEMPLATE_NOT_ACTIVE:%', v_template_key;
  end if;

  if v_channel <> 'SMS' then
    raise exception 'SEND_SMS_HOOK_TEMPLATE_CHANNEL_NOT_SMS:%:%', v_template_key, v_channel;
  end if;

  v_message := private.render_message_template(
    v_template_key,
    pg_catalog.jsonb_build_object('OTP_CODE', v_otp),
    array['SMS']::text[]
  );

  insert into public.otp_requests (
    phone,
    otp_code,
    message,
    status,
    request_type,
    source_app,
    is_authorized,
    template_key,
    template_version
  )
  values (
    v_phone,
    v_otp,
    v_message,
    'pending',
    'otp',
    'smart_worker',
    true,
    v_template_key,
    v_template_version
  )
  returning id into v_request_id;

  return pg_catalog.jsonb_build_object(
    'success', true,
    'request_id', v_request_id,
    'template_key', v_template_key,
    'template_version', v_template_version
  );
end;
$function$;

revoke all on function public.send_sms_to_gateway_v2(jsonb) from public;
revoke all on function public.send_sms_to_gateway_v2(jsonb) from anon;
revoke all on function public.send_sms_to_gateway_v2(jsonb) from authenticated;

commit;

-- ============================================================================
-- NOT SOLVABLE IN SQL — dashboard / project settings:
--   Authentication > Providers > Email > OTP expiry is currently **60 seconds**
--   while average observed SMS delivery is ~28 s. Raise it to 300 s.
--   (auth.config: sms_otp_exp = 60, sms_otp_length = 6, sms_max_frequency = 5)
-- ============================================================================
