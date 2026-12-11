-- Apply explicitly after backup. Existing lot locations remain UNKNOWN; never infer them.
BEGIN;
SET LOCAL lock_timeout = '10s';
ALTER TABLE inventory_batches ADD COLUMN IF NOT EXISTS bar_remaining_quantity numeric(12,3);
DO $$ BEGIN
 IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid='inventory_batches'::regclass AND conname='ck_batch_positions') THEN
  ALTER TABLE inventory_batches ADD CONSTRAINT ck_batch_positions
   CHECK (remaining_quantity >= 0 AND bar_remaining_quantity >= 0 AND bar_remaining_quantity <= remaining_quantity) NOT VALID;
 END IF;
END $$;
CREATE INDEX IF NOT EXISTS idx_batch_fefo ON inventory_batches(ingredient_id,expires_at,id);
CREATE TABLE IF NOT EXISTS inventory_order_reservations (
 order_id bigint NOT NULL REFERENCES customer_orders(id),
 ingredient_id bigint NOT NULL REFERENCES ingredients(id),
 quantity numeric(12,3) NOT NULL CHECK(quantity>0),
 PRIMARY KEY(order_id,ingredient_id)
);
COMMIT;
