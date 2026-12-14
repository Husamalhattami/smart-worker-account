# Security Summary

- **Hashed App Lock PIN**: Replaced plaintext PIN storage and direct string comparison with salted PBKDF2-HMAC-SHA256 hashing (`SecurePrefsHelper.hashPin` / `verifyPin` using constant-time `MessageDigest.isEqual`). Legacy plaintext PINs stored in `app_security_prefs` or per-worker `salary_settings` rows are automatically migrated on startup and scrubbed from SQLite, SharedPreferences, and JSON exports (`SalaryViewModel.kt`, `SalaryApp.kt`).
- **Encrypted Cloud Session Tokens**: Auth `access_token` and `refresh_token` entries in `supabase_auth_prefs` are encrypted at rest using Android Keystore AES-256-GCM (`SecurePrefsHelper.encryptSecret` / `decryptSecret`), with transparent one-time encryption migration for any pre-existing plaintext tokens (`SupabaseClient.kt`).
- **Android Auto Backup & Device Transfer Exclusions**: Excluded `supabase_auth_prefs.xml`, `app_security_prefs.xml`, `sync_identity_prefs.xml`, `sync_time_guard_prefs.xml`, and `core_sync_database` (plus WAL/SHM/journal sidecars) in both `backup_rules.xml` and `data_extraction_rules.xml`.
- **HTML & Admin Dashboard Hardening**: Escaped all dynamic HTML interpolations in `PdfPrintHelper.kt` and `admin-dashboard/index.html`, moved badge class generation to an explicit status allowlist (`safeBadgeClass`), replaced inline `onclick` JSON serializations with delegated `data-action`/`data-id` click handlers backed by in-memory lookup, and guarded optional date and number inputs against empty/`NaN` parsing errors.
- **Release Optimization Readiness**: Added R8/ProGuard keep rules in `app/proguard-rules.pro` for Room, Moshi, Retrofit, Coroutines, CredentialManager, Biometric, WorkManager, and sync/data DTOs.

## PoC Verification

- **Stage 1 Remediation Tests (`Stage1RemediationTest`)**:
  - Verified empty `salary_histories` remain empty (no synthetic July/August seed rows).
  - Verified zero monthly salary resolves to `0.0` daily rate across `SalaryCalculationEngine` metrics and cutoff breakdowns.
  - Verified intraday `SalaryHistory` alignment for earnings/absences and `MoneyUtils.roundMoney2` rounding in piece-work summaries.
  - Verified `SyncManager` offline backfill queues soft-deleted records as `DELETE` tombstones, LWW merge refuses stale server overwrites when local records remain `PENDING` at equal timestamps, and `is_archived` syncs into `salary_app_prefs`.
  - Verified `PdfPrintHelper` calculates full-period totals under type filters, caps absence deductions to earned wages, rounds cleanly without `.toInt()` truncation, uses `"العامل"` fallback rather than `"حسام الحطامي"`, and escapes script/HTML payloads.
- **Stage 2 Security & Dashboard Tests (`Stage2SecurityAndDashboardTest`)**:
  - Verified salted PBKDF2 PIN hashing, automatic migration and removal of legacy plaintext PINs across `app_security_prefs`, worker SQLite rows, and JSON backups.
  - Verified encrypted persistence and transparent legacy migration of Supabase session tokens in `supabase_auth_prefs`.
  - Verified `backup_rules.xml`, `data_extraction_rules.xml`, `proguard-rules.pro`, and `admin-dashboard/index.html` escaping, allowlists, delegated click listeners, and date/numeric input validation.
