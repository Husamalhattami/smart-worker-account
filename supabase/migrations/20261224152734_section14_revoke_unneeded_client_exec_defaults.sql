-- Section 14: least-privilege defaults for future public-schema objects created by postgres.
-- Existing application RPC grants remain unchanged; client-facing RPCs must be granted explicitly.

ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public
  REVOKE ALL ON TABLES FROM PUBLIC, anon, authenticated;
ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public
  REVOKE ALL ON SEQUENCES FROM PUBLIC, anon, authenticated;
ALTER DEFAULT PRIVILEGES FOR ROLE postgres IN SCHEMA public
  REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC, anon, authenticated;

-- These functions are invoked only by PostgreSQL triggers, not through PostgREST RPC.
REVOKE EXECUTE ON FUNCTION public.guard_profile_referral_fields()
  FROM PUBLIC, anon, authenticated;
REVOKE EXECUTE ON FUNCTION public.normalize_worker_financial_precision()
  FROM PUBLIC, anon, authenticated;
REVOKE EXECUTE ON FUNCTION public.prevent_client_access_tampering()
  FROM PUBLIC, anon, authenticated;
REVOKE EXECUTE ON FUNCTION public.prevent_employee_number_change()
  FROM PUBLIC, anon, authenticated;

-- This helper has no application or database callers. Keep it internal-only.
REVOKE EXECUTE ON FUNCTION public.record_guest_trial_operation(text, text)
  FROM PUBLIC, anon, authenticated;
COMMENT ON FUNCTION public.record_guest_trial_operation(text, text)
  IS 'Internal-only helper; direct client EXECUTE is revoked.';

-- OTP requests are accessed through the trusted SMS hook/gateway, never by client SQL.
REVOKE ALL ON SEQUENCE public.otp_requests_id_seq FROM PUBLIC, anon, authenticated;

-- claim_or_check_guest_trial intentionally remains callable by anon because onboarding
-- checks a device trial before account registration and the Android client uses the publishable key.
