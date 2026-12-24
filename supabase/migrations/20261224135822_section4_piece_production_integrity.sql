-- Section 4: enforce valid piece-production records at the database boundary.
-- Existing data was checked before applying: no invalid piece transactions or piece types.

ALTER TABLE public.worker_transactions
    ADD CONSTRAINT worker_transactions_piece_work_integrity
    CHECK (
        type <> 'PIECE_WORK'
        OR (
            piece_quantity > 0
            AND piece_unit_price > 0
            AND amount > 0
            AND abs(
                amount - round((piece_quantity::numeric * piece_unit_price::numeric), 2)::double precision
            ) <= 0.01
        )
    );

ALTER TABLE public.worker_piece_types
    ADD CONSTRAINT worker_piece_types_valid_name_and_price
    CHECK (
        length(btrim(name)) > 0
        AND unit_price > 0
        AND lower(unit_price::text) NOT IN ('nan', 'infinity', '-infinity')
    );
