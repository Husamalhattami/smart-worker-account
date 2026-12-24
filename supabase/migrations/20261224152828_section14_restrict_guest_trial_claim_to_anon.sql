-- Guest trial claim is intentionally a pre-authentication RPC used by onboarding.
-- The Android client calls it with the publishable key and no bearer session, so anon must remain.
-- No application call path uses the authenticated role for this function.
REVOKE EXECUTE ON FUNCTION public.claim_or_check_guest_trial(text, text) FROM authenticated;
