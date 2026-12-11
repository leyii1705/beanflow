-- Apply explicitly after a verified backup. No historical data is backfilled.
CREATE TABLE IF NOT EXISTS order_cost_snapshots (
    order_id BIGINT PRIMARY KEY REFERENCES customer_orders(id),
    captured_at TIMESTAMP NOT NULL,
    complete BOOLEAN NOT NULL,
    total_cost NUMERIC(30, 6),
    CHECK ((complete AND total_cost IS NOT NULL) OR (NOT complete AND total_cost IS NULL))
);

-- Widen an earlier installation of this same migration without altering stored values.
ALTER TABLE order_cost_snapshots ALTER COLUMN total_cost TYPE NUMERIC(30, 6);

CREATE TABLE IF NOT EXISTS order_cost_snapshot_items (
    order_id BIGINT NOT NULL REFERENCES order_cost_snapshots(order_id),
    ingredient_id BIGINT NOT NULL,
    ingredient_name VARCHAR(255) NOT NULL,
    unit_snapshot VARCHAR(60) NOT NULL,
    quantity NUMERIC(18, 6) NOT NULL CHECK (quantity > 0),
    unit_cost NUMERIC(14, 2) CHECK (unit_cost >= 0),
    PRIMARY KEY (order_id, ingredient_id)
);
