-- Section 7: financial ledger supports explicit bonuses and direct deductions.
-- Existing live records were checked before applying: no non-positive ordinary
-- transactions, out-of-range absences, or non-finite amounts were found.

ALTER TABLE public.worker_transactions
    DROP CONSTRAINT IF EXISTS worker_transactions_valid_type;

ALTER TABLE public.worker_transactions
    ADD CONSTRAINT worker_transactions_valid_type
    CHECK (
        type = ANY (ARRAY[
            'SPENDING',
            'DRAW',
            'DEPOSIT',
            'ABSENCE',
            'PIECE_WORK',
            'BONUS',
            'DEDUCTION',
            'OPENING_BALANCE',
            'SETTLEMENT'
        ]::text[])
    );

ALTER TABLE public.worker_transactions
    ADD CONSTRAINT worker_transactions_positive_amount_by_type
    CHECK (
        (
            type IN ('OPENING_BALANCE', 'SETTLEMENT')
            AND lower(amount::text) NOT IN ('nan', 'infinity', '-infinity')
        )
        OR (
            type = 'ABSENCE'
            AND amount >= 0
            AND amount <= 12
            AND lower(amount::text) NOT IN ('nan', 'infinity', '-infinity')
        )
        OR (
            type IN ('SPENDING', 'DRAW', 'DEPOSIT', 'PIECE_WORK', 'BONUS', 'DEDUCTION')
            AND amount > 0
            AND lower(amount::text) NOT IN ('nan', 'infinity', '-infinity')
        )
    );
