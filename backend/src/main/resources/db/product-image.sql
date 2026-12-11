-- Run against the intended database only, after taking and verifying a backup.
-- Existing products retain their IDs and a NULL URL means the default image.
ALTER TABLE products ADD COLUMN IF NOT EXISTS image_url VARCHAR(500);
