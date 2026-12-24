-- Section 7: enforce finite, non-negative rates and valid financial snapshots.
ALTER TABLE public.worker_accounts
    DROP CONSTRAINT IF EXISTS worker_accounts_nonnegative_finite_rates;
ALTER TABLE public.worker_accounts
    ADD CONSTRAINT worker_accounts_nonnegative_finite_rates
    CHECK (
        monthly_salary >= 0
        AND lower(monthly_salary::text) NOT IN ('nan', 'infinity', '-infinity')
        AND standard_spending_amount >= 0
        AND lower(standard_spending_amount::text) NOT IN ('nan', 'infinity', '-infinity')
    );

ALTER TABLE public.worker_accounts
    DROP CONSTRAINT IF EXISTS worker_accounts_opening_balance_finite;
ALTER TABLE public.worker_accounts
    ADD CONSTRAINT worker_accounts_opening_balance_finite
    CHECK (lower(opening_balance::text) NOT IN ('nan', 'infinity', '-infinity'));

ALTER TABLE public.worker_transactions
    DROP CONSTRAINT IF EXISTS worker_transactions_nonnegative_finite_values;
ALTER TABLE public.worker_transactions
    ADD CONSTRAINT worker_transactions_nonnegative_finite_values
    CHECK (
        (type IN ('OPENING_BALANCE', 'SETTLEMENT') OR amount >= 0)
        AND lower(amount::text) NOT IN ('nan', 'infinity', '-infinity')
        AND piece_quantity >= 0
        AND lower(piece_quantity::text) NOT IN ('nan', 'infinity', '-infinity')
        AND piece_unit_price >= 0
        AND lower(piece_unit_price::text) NOT IN ('nan', 'infinity', '-infinity')
    );

ALTER TABLE public.worker_piece_types
    DROP CONSTRAINT IF EXISTS worker_piece_types_nonnegative_finite_price;
ALTER TABLE public.worker_piece_types
    ADD CONSTRAINT worker_piece_types_nonnegative_finite_price
    CHECK (
        unit_price >= 0
        AND lower(unit_price::text) NOT IN ('nan', 'infinity', '-infinity')
    );

ALTER TABLE public.worker_piece_types
    DROP CONSTRAINT IF EXISTS worker_piece_types_valid_name_and_price;
ALTER TABLE public.worker_piece_types
    ADD CONSTRAINT worker_piece_types_valid_name_and_price
    CHECK (
        length(btrim(name)) > 0
        AND unit_price > 0
        AND lower(unit_price::text) NOT IN ('nan', 'infinity', '-infinity')
    );
