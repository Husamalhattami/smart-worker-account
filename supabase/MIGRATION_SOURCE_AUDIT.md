# Supabase migration source audit

Checked against production project `uhltmyilhsjusssvughr` on 2026-12-24.

- Production migration history reports **100 applied migration versions**.
- This branch contains **20 SQL files** under `supabase/migrations/`.
- **15 files match an applied production migration version**. These include the new/current audit migrations for sections 1, 4, 7, 10 and 14.
- **85 applied production migration versions have no matching source file** in the repository.
- Five SQL files in the migration folder do not match an applied version by filename: three use legacy date-only names and one is dated 2026-12-25, after this audit date. Do not assume these have been applied.

## Safety note

Do not reapply the 100 already-applied production migrations and do not invent replacement SQL for the 85 missing historical versions. Recover their original source from the original development history or an authorized backup, then reconcile it against the live schema before adding it to version control. Do not apply the future-dated migration without a separate review and deployment plan.

This is a repository-history/reproducibility gap; it does not mean the corresponding production migrations are unapplied. The integration branch did not modify production data or bypass RLS/triggers.
