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

-- Ensure trial_install_registry has ZERO raw privileges granted to anon or authenticated
SELECT grantee, privilege_type
FROM information_schema.role_table_grants
WHERE table_schema = 'public'
  AND table_name = 'trial_install_registry'
  AND grantee IN ('anon', 'authenticated', 'PUBLIC');

SELECT policyname, cmd
FROM pg_policies
WHERE schemaname = 'public'
  AND tablename = 'company_settings';

SELECT id, individual_max_workers, enterprise_max_workers, guest_trial_days, guest_trial_operations_limit
FROM public.trial_config
WHERE id = 1;

-- Verify new RPCs exist
SELECT proname, prosecdef
FROM pg_proc p
JOIN pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname = 'public'
  AND proname IN (
      'allocate_employee_number',
      'claim_or_check_guest_trial',
      'link_guest_trial_install_to_profile',
      'process_sync_batch',
      'pull_user_cloud_data'
  )
ORDER BY proname;

-- Ensure process_sync_batch preserves Phase 2 security & PAYMENT_REQUEST + adds COMPANY_SETTINGS & single-count metering
SELECT
    pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure) ILIKE '%submit_manual_payment_request%' AS keeps_submit_manual_payment_request,
    pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure) ILIKE '%SPENDING_HISTORY%' AS keeps_spending_history,
    pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure) ILIKE '%COMPANY_SETTINGS%' AS supports_company_settings,
    pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure) ILIKE '%employee_number%' AS syncs_employee_number,
    pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure) ILIKE '%v_tx_existed%' AS single_count_tx_metering,
    pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure) NOT ILIKE '%is_profile_owned_by_auth_uid%' AS no_missing_helper;

-- Ensure pull_user_cloud_data returns company_settings and employee_registry
SELECT
    pg_get_functiondef('public.pull_user_cloud_data()'::regprocedure) ILIKE '%company_settings%' AS pulls_company_settings,
    pg_get_functiondef('public.pull_user_cloud_data()'::regprocedure) ILIKE '%employee_registry%' AS pulls_employee_registry,
    pg_get_functiondef('public.pull_user_cloud_data()'::regprocedure) ILIKE '%spending_histories%' AS pulls_spending_histories;

ROLLBACK;
