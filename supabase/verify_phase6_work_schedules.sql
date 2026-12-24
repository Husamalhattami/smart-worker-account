-- Verification Script for Phase 6 (Weekly Work Schedules)
-- Strictly read-only / transactional rollback — safe to run after applying 20261226_phase6_work_schedules.sql

BEGIN;

-- 1. Column & table existence
SELECT column_name, data_type, column_default
FROM information_schema.columns
WHERE table_schema = 'public'
  AND table_name = 'company_settings'
  AND column_name = 'work_schedules_json';

SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'public'
  AND table_name = 'company_work_schedules';

-- 2. Confirm RLS is enabled on company_work_schedules
SELECT relname, relrowsecurity
FROM pg_class
WHERE relnamespace = 'public'::regnamespace
  AND relname = 'company_work_schedules';

-- 3. Confirm process_sync_batch preserves Phases 2–5 critical security & business paths
SELECT
    position('submit_manual_payment_request' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS preserves_payment_rpc,
    position('SPENDING_HISTORY' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS preserves_spending_history,
    position('with_spending' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS preserves_with_spending,
    position('v_tx_existed' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS preserves_single_count_tx,
    position('work_schedules_json' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS supports_work_schedules_json,
    position('is_profile_owned_by_auth_uid' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) = 0 AS no_missing_helper;

-- 4. Confirm pull_user_cloud_data returns work_schedules key
SELECT position('work_schedules' IN pg_get_functiondef('public.pull_user_cloud_data()'::regprocedure)) > 0 AS pull_includes_work_schedules;

ROLLBACK;
