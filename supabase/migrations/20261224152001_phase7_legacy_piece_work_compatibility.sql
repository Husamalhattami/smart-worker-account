-- Keep legacy local piece-work entries syncable when they have only a stored amount.
-- New structured piece-work rows still require a complete quantity × unit-price snapshot.
-- The client serializes incomplete legacy snapshots as (0, 0), preserving the stored amount.

ALTER TABLE public.worker_transactions
    DROP CONSTRAINT IF EXISTS worker_transactions_piece_work_integrity;

ALTER TABLE public.worker_transactions
    ADD CONSTRAINT worker_transactions_piece_work_integrity
    CHECK (
        type <> 'PIECE_WORK'
        OR (
            amount > 0
            AND (
                (piece_quantity = 0 AND piece_unit_price = 0)
                OR (
                    piece_quantity > 0
                    AND piece_unit_price > 0
                    AND abs(
                        amount - round((piece_quantity::numeric * piece_unit_price::numeric), 2)::double precision
                    ) <= 0.01
                )
            )
        )
    );
