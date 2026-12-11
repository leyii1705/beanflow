-- Apply only after internal-qr-demo.sql, and only to a separate demo database.
BEGIN;
DO $$
BEGIN
  IF current_database() !~ '^[a-z0-9_]+_demo$' THEN
    RAISE EXCEPTION 'Internal QR migration requires a separate _demo database';
  END IF;
END $$;
ALTER TABLE internal_qr_payments DROP CONSTRAINT IF EXISTS internal_qr_payments_status_check;
ALTER TABLE internal_qr_payments ADD CONSTRAINT internal_qr_payments_status_check
    CHECK (status IN ('PENDING', 'PAID', 'EXPIRED', 'CANCELLED'));
COMMIT;
