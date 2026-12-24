-- Verification Script for Phase 8 (Immutable Financial Account Closures)
-- Strictly read-only / transactional rollback — safe to run after applying 20261227_phase8_account_closures.sql

BEGIN;

-- 1. Column & table existence
SELECT column_name, data_type
FROM information_schema.columns
WHERE table_schema = 'public'
  AND table_name = 'worker_transactions'
  AND column_name = 'locked_closure_uuid';

SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'public'
  AND table_name = 'account_closures';

-- 2. Confirm RLS is enabled and trigger is attached
SELECT relname, relrowsecurity
FROM pg_class
WHERE relnamespace = 'public'::regnamespace
  AND relname = 'account_closures';

SELECT tgname
FROM pg_trigger
WHERE tgname = 'trg_prevent_locked_period_tx_mutation';

-- 3. Confirm process_sync_batch preserves Phases 2–6 + Phase 8 security checks
SELECT
    position('submit_manual_payment_request' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS preserves_payment_rpc,
    position('SPENDING_HISTORY' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS preserves_spending_history,
    position('with_spending' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS preserves_with_spending,
    position('v_tx_existed' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS preserves_single_count_tx,
    position('work_schedules_json' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS preserves_work_schedules,
    position('ACCOUNT_CLOSURE' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS supports_account_closure,
    position('locked_closure_uuid' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0 AS supports_locked_closure_uuid,
    position('is_profile_owned_by_auth_uid' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) = 0 AS no_missing_helper;

-- 4. Confirm pull_user_cloud_data returns account_closures key
SELECT position('account_closures' IN pg_get_functiondef('public.pull_user_cloud_data()'::regprocedure)) > 0 AS pull_includes_account_closures;

ROLLBACK;
