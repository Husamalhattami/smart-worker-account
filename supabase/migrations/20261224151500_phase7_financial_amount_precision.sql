-- Normalize all financial values to the app's two-decimal currency precision.
-- Existing data was audited first; one legacy worker opening balance had sub-cent precision
-- and is rounded using standard HALF UP PostgreSQL numeric rounding.

CREATE OR REPLACE FUNCTION public.normalize_worker_financial_precision()
RETURNS trigger
LANGUAGE plpgsql
SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    CASE TG_TABLE_NAME
        WHEN 'worker_transactions' THEN
            NEW.amount := round(NEW.amount::numeric, 2)::double precision;
            NEW.piece_unit_price := round(NEW.piece_unit_price::numeric, 2)::double precision;
        WHEN 'worker_accounts' THEN
            NEW.opening_balance := round(NEW.opening_balance::numeric, 2)::double precision;
            NEW.monthly_salary := round(NEW.monthly_salary::numeric, 2)::double precision;
            NEW.standard_spending_amount := round(NEW.standard_spending_amount::numeric, 2)::double precision;
        WHEN 'worker_salary_histories' THEN
            NEW.monthly_salary := round(NEW.monthly_salary::numeric, 2)::double precision;
            NEW.daily_rate := round(NEW.daily_rate::numeric, 2)::double precision;
        WHEN 'worker_spending_histories' THEN
            NEW.daily_amount := round(NEW.daily_amount::numeric, 2)::double precision;
        WHEN 'worker_piece_types' THEN
            NEW.unit_price := round(NEW.unit_price::numeric, 2)::double precision;
    END CASE;
    RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS trg_normalize_financial_precision ON public.worker_transactions;
CREATE TRIGGER trg_normalize_financial_precision
BEFORE INSERT OR UPDATE ON public.worker_transactions
FOR EACH ROW EXECUTE FUNCTION public.normalize_worker_financial_precision();

DROP TRIGGER IF EXISTS trg_normalize_financial_precision ON public.worker_accounts;
CREATE TRIGGER trg_normalize_financial_precision
BEFORE INSERT OR UPDATE ON public.worker_accounts
FOR EACH ROW EXECUTE FUNCTION public.normalize_worker_financial_precision();

DROP TRIGGER IF EXISTS trg_normalize_financial_precision ON public.worker_salary_histories;
CREATE TRIGGER trg_normalize_financial_precision
BEFORE INSERT OR UPDATE ON public.worker_salary_histories
FOR EACH ROW EXECUTE FUNCTION public.normalize_worker_financial_precision();

DROP TRIGGER IF EXISTS trg_normalize_financial_precision ON public.worker_spending_histories;
CREATE TRIGGER trg_normalize_financial_precision
BEFORE INSERT OR UPDATE ON public.worker_spending_histories
FOR EACH ROW EXECUTE FUNCTION public.normalize_worker_financial_precision();

DROP TRIGGER IF EXISTS trg_normalize_financial_precision ON public.worker_piece_types;
CREATE TRIGGER trg_normalize_financial_precision
BEFORE INSERT OR UPDATE ON public.worker_piece_types
FOR EACH ROW EXECUTE FUNCTION public.normalize_worker_financial_precision();

-- A pre-existing opening balance has sub-cent precision. Its next authorized
-- account update will normalize it through the trigger below; do not bypass
-- enforce_account_write_access merely to rewrite historical user data.

ALTER TABLE public.worker_transactions
    DROP CONSTRAINT IF EXISTS worker_transactions_two_decimal_precision;
ALTER TABLE public.worker_transactions
    ADD CONSTRAINT worker_transactions_two_decimal_precision
    CHECK (
        amount = round(amount::numeric, 2)::double precision
        AND piece_unit_price = round(piece_unit_price::numeric, 2)::double precision
    );

ALTER TABLE public.worker_accounts
    DROP CONSTRAINT IF EXISTS worker_accounts_two_decimal_precision;
ALTER TABLE public.worker_accounts
    ADD CONSTRAINT worker_accounts_two_decimal_precision
    CHECK (
        opening_balance = round(opening_balance::numeric, 2)::double precision
        AND monthly_salary = round(monthly_salary::numeric, 2)::double precision
        AND standard_spending_amount = round(standard_spending_amount::numeric, 2)::double precision
    ) NOT VALID;

ALTER TABLE public.worker_salary_histories
    DROP CONSTRAINT IF EXISTS worker_salary_histories_two_decimal_precision;
ALTER TABLE public.worker_salary_histories
    ADD CONSTRAINT worker_salary_histories_two_decimal_precision
    CHECK (
        monthly_salary = round(monthly_salary::numeric, 2)::double precision
        AND daily_rate = round(daily_rate::numeric, 2)::double precision
    );

ALTER TABLE public.worker_spending_histories
    DROP CONSTRAINT IF EXISTS worker_spending_histories_two_decimal_precision;
ALTER TABLE public.worker_spending_histories
    ADD CONSTRAINT worker_spending_histories_two_decimal_precision
    CHECK (daily_amount = round(daily_amount::numeric, 2)::double precision);

ALTER TABLE public.worker_piece_types
    DROP CONSTRAINT IF EXISTS worker_piece_types_two_decimal_precision;
ALTER TABLE public.worker_piece_types
    ADD CONSTRAINT worker_piece_types_two_decimal_precision
    CHECK (unit_price = round(unit_price::numeric, 2)::double precision);
