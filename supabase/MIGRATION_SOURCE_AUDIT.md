# Supabase migration source audit

Checked against production project `uhltmyilhsjusssvughr` on 2026-12-24.

- Production migration history reports **100 applied migration versions**.
- The repository tree in this integration branch contains **27 SQL source files**.
- Therefore **73 applied historical migration versions do not have a matching SQL source file in the repository**.
- The migration source files for the current 14-operation audit that require database DDL are included in this branch: sections 1, 4, 7, 10 and 14.
- Sections 2, 3, 5, 6, 8, 9, 11, 12 and 13 did not require a new production schema migration in the audit branches.

## Safety note

Do not reapply the 100 already-applied production migrations and do not invent replacement SQL for the 73 missing historical versions. Recover their original source from the original development history or an authorized backup, then reconcile it against the live schema before adding it to version control. This is a repository-history/reproducibility gap; it does not mean the corresponding production migrations are unapplied.

The integration branch did not modify production data or bypass RLS/triggers.
