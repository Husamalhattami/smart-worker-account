-- Non-destructive verification script for Phases 3, 4 & 5 migration (rolls back everything).
-- Safe to run on live Supabase SQL Editor after reviewing 20261225_phases3_4_5_employees_company_trial.sql.
BEGIN;

SELECT column_name, data_type, column_default
FROM information_schema.columns
WHERE table_schema = 'public'
  AND table_name = 'worker_accounts'
  AND column_name IN ('employee_number', 'contact_phone', 'contact_email', 'employee_notes')
ORDER BY column_name;

SELECT indexname, indexdef
FROM pg_indexes
WHERE schemaname = 'public'
  AND indexname = 'idx_worker_accounts_unique_emp_number';

SELECT tablename, rowsecurity
FROM pg_tables
WHERE schemaname = 'public'
  AND tablename IN ('company_settings', 'trial_config', 'trial_install_registry')
ORDER BY tablename;

SELECT policyname, cmd
FROM pg_policies
WHERE schemaname = 'public'
  AND tablename = 'company_settings';

SELECT id, individual_max_workers, enterprise_max_workers, guest_trial_days, guest_trial_operations_limit
FROM public.trial_config
WHERE id = 1;

-- Ensure Phase 2 process_sync_batch still delegates PAYMENT_REQUEST to submit_manual_payment_request
SELECT
    pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure) ILIKE '%submit_manual_payment_request%' AS keeps_submit_manual_payment_request,
    pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure) ILIKE '%SPENDING_HISTORY%' AS keeps_spending_history,
    pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure) NOT ILIKE '%is_profile_owned_by_auth_uid%' AS no_missing_helper;

ROLLBACK;
