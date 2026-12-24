-- Section 7: financial data integrity patch.
-- The related section7_financial_bonus_deduction_integrity migration also added BONUS/DEDUCTION
-- to worker_transactions_valid_type and worker_transactions_positive_amount_by_type.
-- This patch was applied to the linked Supabase project; existing data was verified first.

ALTER TABLE public.worker_transactions
    ADD CONSTRAINT worker_transactions_valid_cash_and_absence_amounts
    CHECK (
        (type IN ('SPENDING', 'DRAW', 'DEPOSIT', 'BONUS', 'DEDUCTION') AND amount > 0)
        OR (type = 'ABSENCE' AND amount BETWEEN 0 AND 12)
        OR type IN ('PIECE_WORK', 'OPENING_BALANCE', 'SETTLEMENT')
    );

ALTER TABLE public.worker_accounts
    ADD CONSTRAINT worker_accounts_opening_balance_finite
    CHECK (
        lower(opening_balance::text) NOT IN ('nan', 'infinity', '-infinity')
    );
