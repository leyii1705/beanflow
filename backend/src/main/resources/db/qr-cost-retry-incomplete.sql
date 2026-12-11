-- Run explicitly via psql --single-transaction after backing up the database.
-- Only this backfill's incomplete estimates are removed; authoritative snapshots
-- and complete estimates are never overwritten. Detail items cascade on delete.
DELETE FROM order_cost_estimates
 WHERE assumption_version='QR_RECORDED_V1' AND status='INCOMPLETE';
\ir qr-cost-backfill.sql
