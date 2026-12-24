-- Reassert the Section 7 cash/absence constraint after the bonus/deduction
-- transaction types were introduced. This version is intentionally idempotent.
ALTER TABLE public.worker_transactions
    DROP CONSTRAINT IF EXISTS worker_transactions_valid_cash_and_absence_amounts;
ALTER TABLE public.worker_transactions
    ADD CONSTRAINT worker_transactions_valid_cash_and_absence_amounts
    CHECK (
        (
            type IN ('SPENDING', 'DRAW', 'DEPOSIT', 'BONUS', 'DEDUCTION')
            AND amount > 0
        )
        OR (
            type = 'ABSENCE'
            AND amount >= 0
            AND amount <= 12
        )
        OR type IN ('PIECE_WORK', 'OPENING_BALANCE', 'SETTLEMENT')
    );
