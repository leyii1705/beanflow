-- Explicit, additive transition. No balance, expiry, recipe quantity or archived lot is rewritten.
BEGIN;
SET LOCAL lock_timeout='10s';
SELECT pg_advisory_xact_lock(20261116,771);
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS stock_blocked boolean NOT NULL DEFAULT false;
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS stock_block_reason varchar(255);
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS package_unit varchar(30);
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS units_per_package numeric(12,3);
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS packaging_required boolean NOT NULL DEFAULT false;
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS required_recipe_unit varchar(30);
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS recipe_configuration_required boolean NOT NULL DEFAULT false;
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS material_conversion_pending boolean NOT NULL DEFAULT false;
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS legacy_material_name varchar(255);
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS configuration_note varchar(500);
ALTER TABLE stock_transactions ADD COLUMN IF NOT EXISTS unit_snapshot varchar(30);
ALTER TABLE stock_transactions ADD COLUMN IF NOT EXISTS input_quantity numeric(18,6);
ALTER TABLE stock_transactions ADD COLUMN IF NOT EXISTS input_unit varchar(30);
-- Configuration reconciliation records contain original balances and all recipe lines.
ALTER TABLE audit_logs ALTER COLUMN detail TYPE text;
UPDATE stock_transactions t SET unit_snapshot=i.unit FROM ingredients i WHERE t.ingredient_id=i.id AND t.unit_snapshot IS NULL;
-- Preserve pre-existing quality holds when retiring the operational lot model.
UPDATE ingredients i SET stock_blocked=true,stock_block_reason='Khóa chất lượng kế thừa; cần quản lý xác nhận tình trạng nguyên liệu'
WHERE NOT i.stock_blocked AND EXISTS(SELECT 1 FROM inventory_batches b WHERE b.ingredient_id=i.id AND b.remaining_quantity>0 AND b.status IS DISTINCT FROM 'AVAILABLE');
UPDATE ingredients SET packaging_required=true,package_unit='hộp',required_recipe_unit='miếng',recipe_configuration_required=true,
 configuration_note='Cần xác nhận số miếng/hộp và định lượng miếng cho từng món/size; chưa chuyển số tồn hộp sang miếng'
 WHERE code='DAO' AND units_per_package IS NULL;
-- Stage requested display rename without pretending solid sugar has become liquid syrup.
UPDATE ingredients SET name='Syrup đường',legacy_material_name='Đường tinh luyện',material_conversion_pending=true,
 required_recipe_unit='ml',recipe_configuration_required=true,
 configuration_note='Tồn kg/g hiện có là đường rắn cũ, KHÔNG phải ml syrup. Cần đối soát chuyển đổi vật chất và định lượng ml thực tế trước khi nhập/xuất/sử dụng'
 WHERE name='Đường tinh luyện' AND NOT material_conversion_pending;
COMMENT ON TABLE inventory_batches IS 'Archived lot history: aggregate inventory operations do not read or write this table';
COMMIT;
