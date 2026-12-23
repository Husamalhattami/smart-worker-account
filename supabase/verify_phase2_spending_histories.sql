-- Verification script for Phase 2 migration (20261224_phase2_spending_histories.sql)
-- Wrapped in BEGIN ... ROLLBACK so ZERO test rows remain on the database.
-- Run ONLY after reviewing and applying the migration to Supabase.

BEGIN;

DO $$
DECLARE
    v_auth_a uuid := gen_random_uuid();
    v_auth_b uuid := gen_random_uuid();
    v_local_a uuid := gen_random_uuid();
    v_local_b uuid := gen_random_uuid();
    v_profile_a uuid;
    v_profile_b uuid;
    v_dev_a text := 'verify-dev-a-' || replace(gen_random_uuid()::text, '-', '');
    v_dev_b text := 'verify-dev-b-' || replace(gen_random_uuid()::text, '-', '');
    v_dev_unreg text := 'verify-dev-unreg-' || replace(gen_random_uuid()::text, '-', '');
    v_ev_create uuid := gen_random_uuid();
    v_ev_update uuid := gen_random_uuid();
    v_ev_delete uuid := gen_random_uuid();
    v_ev_tx_p1 uuid := gen_random_uuid();
    v_sph_uuid uuid := gen_random_uuid();
    v_tx_uuid uuid := gen_random_uuid();
    v_now_ms bigint := (EXTRACT(EPOCH FROM now()) * 1000)::bigint;
    v_res jsonb;
    v_pull jsonb;
    v_count integer;
    v_amt double precision;
    v_del boolean;
    v_with_sp boolean;
    v_err_caught boolean;
BEGIN
    -- Create two temporary auth users + profiles + registered devices (rolled back at end)
    INSERT INTO auth.users (id, email, aud, role, email_confirmed_at, created_at, updated_at)
    VALUES
        (v_auth_a, 'verify_a_' || v_auth_a || '@example.invalid', 'authenticated', 'authenticated', now(), now(), now()),
        (v_auth_b, 'verify_b_' || v_auth_b || '@example.invalid', 'authenticated', 'authenticated', now(), now(), now());

    INSERT INTO public.profiles (auth_user_id, local_user_id, display_name, account_status, access_until)
    VALUES (v_auth_a, v_local_a, 'Verify User A', 'ACTIVE', now() + interval '30 days')
    RETURNING id INTO v_profile_a;

    INSERT INTO public.profiles (auth_user_id, local_user_id, display_name, account_status, access_until)
    VALUES (v_auth_b, v_local_b, 'Verify User B', 'ACTIVE', now() + interval '30 days')
    RETURNING id INTO v_profile_b;

    INSERT INTO public.devices (device_id, user_id, local_user_id, app_version)
    VALUES
        (v_dev_a, v_profile_a, v_local_a, 'verify'),
        (v_dev_b, v_profile_b, v_local_b, 'verify');

    -- Switch to User A
    PERFORM set_config('request.jwt.claims', json_build_object('sub', v_auth_a::text, 'role', 'authenticated')::text, true);
    PERFORM set_config('role', 'authenticated', true);

    -- TEST 1: Create SPENDING_HISTORY + Phase 1 ABSENCE (with_spending = false)
    v_res := public.process_sync_batch(
        v_local_a, v_dev_a, 'verify',
        jsonb_build_array(
            jsonb_build_object(
                'event_id', v_ev_create,
                'entity_type', 'SPENDING_HISTORY',
                'operation', 'UPSERT',
                'local_entity_key', 'default',
                'created_at', v_now_ms,
                'payload', jsonb_build_object(
                    'client_uuid', v_sph_uuid,
                    'local_worker_key', 'default',
                    'daily_amount', 10000,
                    'effective_start_date', v_now_ms - 86400000,
                    'note', 'Initial Dec spending',
                    'is_deleted', false,
                    'updated_at_ms', v_now_ms
                )
            ),
            jsonb_build_object(
                'event_id', v_ev_tx_p1,
                'entity_type', 'TRANSACTION',
                'operation', 'UPSERT',
                'local_entity_key', 'default',
                'created_at', v_now_ms,
                'payload', jsonb_build_object(
                    'client_uuid', v_tx_uuid,
                    'local_worker_key', 'default',
                    'type', 'ABSENCE',
                    'amount', 12,
                    'timestamp', v_now_ms,
                    'with_spending', false,
                    'is_deleted', false,
                    'updated_at_ms', v_now_ms
                )
            )
        )
    );
    ASSERT (v_res->'acked_event_ids') ? v_ev_create::text, 'TEST 1 FAILED: create event not acked';
    SELECT daily_amount, is_deleted INTO v_amt, v_del FROM public.worker_spending_histories WHERE client_uuid = v_sph_uuid;
    ASSERT v_amt = 10000 AND v_del = false, 'TEST 1 FAILED: wrong spending row values';
    SELECT with_spending INTO v_with_sp FROM public.worker_transactions WHERE client_uuid = v_tx_uuid;
    ASSERT v_with_sp = false, 'TEST 6 FAILED: Phase 1 with_spending not preserved';

    -- TEST 2: Replay same event_id from same user + same device -> idempotent ack, 1 row only
    v_res := public.process_sync_batch(
        v_local_a, v_dev_a, 'verify',
        jsonb_build_array(
            jsonb_build_object(
                'event_id', v_ev_create,
                'entity_type', 'SPENDING_HISTORY',
                'operation', 'UPSERT',
                'local_entity_key', 'default',
                'created_at', v_now_ms,
                'payload', jsonb_build_object(
                    'client_uuid', v_sph_uuid,
                    'daily_amount', 99999,
                    'effective_start_date', v_now_ms,
                    'updated_at_ms', v_now_ms + 5000
                )
            )
        )
    );
    SELECT COUNT(*), MAX(daily_amount) INTO v_count, v_amt FROM public.worker_spending_histories WHERE client_uuid = v_sph_uuid;
    ASSERT v_count = 1 AND v_amt = 10000, 'TEST 2 FAILED: duplicate replay mutated row';

    -- TEST 3: Update and soft-delete SPENDING_HISTORY
    v_res := public.process_sync_batch(
        v_local_a, v_dev_a, 'verify',
        jsonb_build_array(
            jsonb_build_object(
                'event_id', v_ev_update,
                'entity_type', 'SPENDING_HISTORY',
                'operation', 'UPSERT',
                'local_entity_key', 'default',
                'created_at', v_now_ms + 1000,
                'payload', jsonb_build_object(
                    'client_uuid', v_sph_uuid,
                    'local_worker_key', 'default',
                    'daily_amount', 15000,
                    'effective_start_date', v_now_ms,
                    'note', 'Updated Jan spending',
                    'is_deleted', false,
                    'updated_at_ms', v_now_ms + 1000
                )
            )
        )
    );
    SELECT daily_amount INTO v_amt FROM public.worker_spending_histories WHERE client_uuid = v_sph_uuid;
    ASSERT v_amt = 15000, 'TEST 3a FAILED: update did not apply';

    v_res := public.process_sync_batch(
        v_local_a, v_dev_a, 'verify',
        jsonb_build_array(
            jsonb_build_object(
                'event_id', v_ev_delete,
                'entity_type', 'SPENDING_HISTORY',
                'operation', 'DELETE',
                'local_entity_key', 'default',
                'created_at', v_now_ms + 2000,
                'payload', jsonb_build_object(
                    'client_uuid', v_sph_uuid,
                    'local_worker_key', 'default',
                    'daily_amount', 15000,
                    'effective_start_date', v_now_ms,
                    'is_deleted', true,
                    'updated_at_ms', v_now_ms + 2000
                )
            )
        )
    );
    SELECT is_deleted INTO v_del FROM public.worker_spending_histories WHERE client_uuid = v_sph_uuid;
    ASSERT v_del = true, 'TEST 3b FAILED: delete did not soft-delete';

    -- TEST 4: Unregistered device must be rejected
    v_err_caught := false;
    BEGIN
        PERFORM public.process_sync_batch(v_local_a, v_dev_unreg, 'verify', '[]'::jsonb);
    EXCEPTION WHEN OTHERS THEN
        v_err_caught := true;
    END;
    ASSERT v_err_caught, 'TEST 4 FAILED: unregistered device was allowed to sync';

    -- TEST 5: pull_user_cloud_data returns all legacy keys + spending_histories + with_spending
    v_pull := public.pull_user_cloud_data();
    ASSERT (v_pull->>'found')::boolean = true, 'TEST 5a FAILED: found != true';
    ASSERT v_pull ? 'workers' AND v_pull ? 'transactions' AND v_pull ? 'salary_histories'
       AND v_pull ? 'spending_histories' AND v_pull ? 'leaves' AND v_pull ? 'piece_types'
       AND v_pull ? 'currencies', 'TEST 5b FAILED: missing keys in pull_user_cloud_data';
    ASSERT jsonb_array_length(v_pull->'spending_histories') = 1, 'TEST 5c FAILED: spending_histories missing';
    ASSERT ((v_pull->'transactions'->0)->>'with_spending')::boolean = false, 'TEST 5d FAILED: with_spending missing in pull';

    -- Switch to User B: verify RLS isolation, event_id theft rejection, client_uuid theft rejection
    PERFORM set_config('request.jwt.claims', json_build_object('sub', v_auth_b::text, 'role', 'authenticated')::text, true);

    SELECT COUNT(*) INTO v_count FROM public.worker_spending_histories WHERE client_uuid = v_sph_uuid;
    ASSERT v_count = 0, 'TEST 7a FAILED: RLS leaked User A row to User B';

    -- Reusing User A event_id must fail
    v_err_caught := false;
    BEGIN
        PERFORM public.process_sync_batch(
            v_local_b, v_dev_b, 'verify',
            jsonb_build_array(
                jsonb_build_object('event_id', v_ev_create, 'entity_type', 'SPENDING_HISTORY', 'operation', 'UPSERT', 'payload', jsonb_build_object('client_uuid', gen_random_uuid(), 'daily_amount', 100))
            )
        );
    EXCEPTION WHEN OTHERS THEN
        v_err_caught := true;
    END;
    ASSERT v_err_caught, 'TEST 7b FAILED: cross-account event_id reuse was allowed';

    -- Overwriting User A client_uuid must fail
    v_err_caught := false;
    BEGIN
        PERFORM public.process_sync_batch(
            v_local_b, v_dev_b, 'verify',
            jsonb_build_array(
                jsonb_build_object('event_id', gen_random_uuid(), 'entity_type', 'SPENDING_HISTORY', 'operation', 'UPSERT', 'payload', jsonb_build_object('client_uuid', v_sph_uuid, 'daily_amount', 1, 'updated_at_ms', v_now_ms + 99999))
            )
        );
    EXCEPTION WHEN OTHERS THEN
        v_err_caught := true;
    END;
    ASSERT v_err_caught, 'TEST 7c FAILED: cross-account client_uuid overwrite was allowed';

    -- Mismatched p_local_user_id must fail
    v_err_caught := false;
    BEGIN
        PERFORM public.process_sync_batch(v_local_a, v_dev_b, 'verify', '[]'::jsonb);
    EXCEPTION WHEN OTHERS THEN
        v_err_caught := true;
    END;
    ASSERT v_err_caught, 'TEST 7d FAILED: p_local_user_id mismatch was allowed';

    -- TEST 8: process_sync_batch must delegate PAYMENT_REQUEST to submit_manual_payment_request
    ASSERT position('submit_manual_payment_request' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) > 0,
        'TEST 8a FAILED: process_sync_batch does not call submit_manual_payment_request';
    ASSERT position('INSERT INTO public.payments' IN pg_get_functiondef('public.process_sync_batch(uuid,text,text,jsonb)'::regprocedure)) = 0,
        'TEST 8b FAILED: process_sync_batch bypasses submit_manual_payment_request with direct INSERT';

    RAISE NOTICE 'ALL PHASE 2 SUPABASE VERIFICATION CHECKS PASSED (rolling back test rows).';
END;
$$;

ROLLBACK;
