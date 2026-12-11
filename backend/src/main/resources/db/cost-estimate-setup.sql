-- Explicit migration; no prices or backfills are applied at application startup.
CREATE TABLE IF NOT EXISTS cost_assumption_prices (
    version VARCHAR(80) NOT NULL, ingredient_id BIGINT NOT NULL,
    ingredient_code VARCHAR(30) NOT NULL, ingredient_name VARCHAR(255) NOT NULL,
    unit_snapshot VARCHAR(60) NOT NULL, assumed_price NUMERIC(14,2) NOT NULL CHECK (assumed_price > 0),
    source_type VARCHAR(30) NOT NULL CHECK (source_type = 'ESTIMATED'),
    rationale TEXT NOT NULL, recorded_at TIMESTAMP NOT NULL DEFAULT localtimestamp,
    PRIMARY KEY(version,ingredient_id)
);
CREATE TABLE IF NOT EXISTS order_cost_estimates (
    order_id BIGINT PRIMARY KEY REFERENCES customer_orders(id),
    status VARCHAR(30) NOT NULL CHECK (status IN ('BACKFILLED_ESTIMATED','INCOMPLETE')),
    total_cost NUMERIC(30,6), method VARCHAR(80) NOT NULL,
    assumption_version VARCHAR(80) NOT NULL, computed_at TIMESTAMP NOT NULL DEFAULT localtimestamp,
    detail TEXT,
    CHECK ((status='BACKFILLED_ESTIMATED' AND total_cost IS NOT NULL) OR (status='INCOMPLETE' AND total_cost IS NULL))
);
CREATE TABLE IF NOT EXISTS order_cost_estimate_items (
    order_id BIGINT NOT NULL REFERENCES order_cost_estimates(order_id) ON DELETE CASCADE,
    stock_transaction_id BIGINT NOT NULL, ingredient_id BIGINT NOT NULL, ingredient_name VARCHAR(255) NOT NULL,
    unit_snapshot VARCHAR(60), quantity NUMERIC(18,6) NOT NULL, unit_cost NUMERIC(14,2),
    cost_source VARCHAR(40) NOT NULL, PRIMARY KEY(order_id,stock_transaction_id)
);
