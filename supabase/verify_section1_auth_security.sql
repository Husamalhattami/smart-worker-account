-- The Android authentication CI workflow also runs on pull requests targeting main.
-- Section 1: Accounts and authentication verification
-- Read-only checks. This file intentionally performs no INSERT/UPDATE/DELETE/DDL.
-- Run in Supabase SQL Editor against the production project after auth changes.

-- 1) RLS must remain enabled on identity and OTP tables.
select
  c.relname as table_name,
  c.relrowsecurity as rls_enabled,
  c.relforcerowsecurity as force_rls
from pg_class c
join pg_namespace n on n.oid = c.relnamespace
where n.nspname = 'public'
  and c.relname in ('profiles', 'otp_requests', 'devices')
order by c.relname;

-- 2) Client roles must not directly create profiles or read OTP relay requests.
select
  has_table_privilege('anon', 'public.profiles', 'INSERT') as anon_can_insert_profiles,
  has_table_privilege('authenticated', 'public.profiles', 'INSERT') as authenticated_can_insert_profiles,
  has_table_privilege('anon', 'public.otp_requests', 'SELECT') as anon_can_read_otp_requests,
  has_table_privilege('authenticated', 'public.otp_requests', 'SELECT') as authenticated_can_read_otp_requests;

-- 3) The authenticated account bootstrap/status/phone-link RPCs must exist.
select
  to_regprocedure('public.bootstrap_offline_account(uuid,text,uuid,timestamp with time zone,timestamp with time zone,text,integer,text,text,text,text,text,boolean)') is not null
    as bootstrap_rpc_exists,
  to_regprocedure('public.fetch_account_status(uuid,text)') is not null
    as fetch_account_status_rpc_exists,
  to_regprocedure('public.link_current_auth_phone_identity()') is not null
    as verified_phone_link_rpc_exists,
  to_regprocedure('public.current_auth_phone_link_status()') is not null
    as current_phone_link_status_rpc_exists;

-- 4) Check execution grants. Anonymous execution must remain disabled.
select
  has_function_privilege('anon', 'public.fetch_account_status(uuid,text)', 'EXECUTE')
    as anon_can_fetch_account_status,
  has_function_privilege('authenticated', 'public.fetch_account_status(uuid,text)', 'EXECUTE')
    as authenticated_can_fetch_account_status,
  has_function_privilege('anon', 'public.link_current_auth_phone_identity()', 'EXECUTE')
    as anon_can_link_phone_identity,
  has_function_privilege('authenticated', 'public.link_current_auth_phone_identity()', 'EXECUTE')
    as authenticated_can_link_phone_identity,
  has_function_privilege('anon', 'public.current_auth_phone_link_status()', 'EXECUTE')
    as anon_can_check_phone_link_status,
  has_function_privilege('authenticated', 'public.current_auth_phone_link_status()', 'EXECUTE')
    as authenticated_can_check_phone_link_status;

-- 5) Display the actual profile ownership policies and verified-contact trigger.
select
  schemaname, tablename, policyname, roles, cmd, qual, with_check
from pg_policies
where schemaname = 'public'
  and tablename = 'profiles'
order by policyname;

select
  event_object_table, trigger_name, action_timing, event_manipulation, action_statement
from information_schema.triggers
where trigger_schema = 'public'
  and event_object_table = 'profiles'
order by trigger_name, event_manipulation;

-- 6) These legacy app-called RPCs are intentionally not used by the hardened app.
-- Their absence is expected until a separately reviewed multi-identity linking design is approved.
select
  to_regprocedure('public.ensure_current_profile(text,text,text)') as legacy_ensure_current_profile,
  to_regprocedure('public.create_phone_link_challenge(text)') as legacy_create_phone_link_challenge,
  to_regprocedure('public.complete_phone_link_challenge(text)') as legacy_complete_phone_link_challenge,
  to_regclass('public.profile_auth_identities') as legacy_profile_auth_identities,
  to_regclass('public.profile_link_challenges') as legacy_profile_link_challenges;
