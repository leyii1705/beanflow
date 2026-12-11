-- Requires the previously tested serving-supplies.sql, applied in the same deployment window.
BEGIN;
SET LOCAL lock_timeout='10s';
SELECT pg_advisory_xact_lock(20261116,773);
ALTER TABLE ingredients ADD COLUMN IF NOT EXISTS active boolean NOT NULL DEFAULT true;
CREATE TABLE IF NOT EXISTS recipe_normalization_archive (
 entity_type varchar(30) NOT NULL, entity_id bigint NOT NULL, original_row jsonb NOT NULL,
 archived_at timestamp NOT NULL DEFAULT now(), PRIMARY KEY(entity_type,entity_id)
);
-- Preserve catalog and recipe data before semantic unit normalization.
INSERT INTO recipe_normalization_archive(entity_type,entity_id,original_row)
 SELECT 'ingredient',i.id,to_jsonb(i) FROM ingredients i WHERE code IN ('SUA-DAC','SUA-TUOI','DUONG')
 ON CONFLICT DO NOTHING;
DO $$
DECLARE milk record;
BEGIN
 FOR milk IN SELECT * FROM ingredients WHERE code IN ('SUA-DAC','SUA-TUOI') FOR UPDATE LOOP
  IF milk.unit NOT IN ('hộp','hộp (1 lít)','lít','l','ml') THEN
   RAISE EXCEPTION 'Đơn vị sữa % chưa được xác nhận: %',milk.code,milk.unit;
  END IF;
  -- The supplied specification is exactly one litre per box for both milks.
  IF milk.unit='ml' THEN
   IF milk.quantity/1000<>trunc(milk.quantity/1000,3)
    OR milk.bar_quantity/1000<>trunc(milk.bar_quantity/1000,3)
    OR milk.minimum_quantity/1000<>trunc(milk.minimum_quantity/1000,3)
    OR milk.bar_minimum_quantity/1000<>trunc(milk.bar_minimum_quantity/1000,3)
   THEN RAISE EXCEPTION 'Đổi sữa ml sang lít vượt độ chính xác tồn; không làm tròn'; END IF;
   IF EXISTS(SELECT 1 FROM inventory_order_reservations WHERE ingredient_id=milk.id AND quantity/1000<>trunc(quantity/1000,3))
   THEN RAISE EXCEPTION 'Giữ chỗ sữa không đổi chính xác được sang lít'; END IF;
   UPDATE ingredients SET quantity=quantity/1000,bar_quantity=bar_quantity/1000,
    minimum_quantity=minimum_quantity/1000,bar_minimum_quantity=bar_minimum_quantity/1000,
    unit_cost=unit_cost*1000 WHERE id=milk.id;
   UPDATE inventory_order_reservations SET quantity=quantity/1000 WHERE ingredient_id=milk.id;
  END IF;
  INSERT INTO recipe_normalization_archive(entity_type,entity_id,original_row)
   SELECT 'recipe_item',ri.id,to_jsonb(ri) FROM recipe_items ri JOIN recipes r ON r.id=ri.recipe_id
   WHERE r.active AND ri.ingredient_id=milk.id AND ri.unit IN ('hộp','hộp (1 lít)','lít','l') ON CONFLICT DO NOTHING;
  UPDATE recipe_items ri SET quantity=ri.quantity*1000,unit='ml' FROM recipes r
   WHERE ri.recipe_id=r.id AND r.active AND ri.ingredient_id=milk.id AND ri.unit IN ('hộp','hộp (1 lít)','lít','l');
  UPDATE ingredients SET unit='lít',package_unit='hộp',units_per_package=1,
   required_recipe_unit='ml',packaging_required=false,recipe_configuration_required=false,
   configuration_note='Quy cách xác nhận: 1 hộp = 1 lít = 1.000 ml; không đổi tổng lượng sữa'
   WHERE id=milk.id;
 END LOOP;
END $$;
-- Retire solid sugar rather than deleting its old stock, foreign keys or transaction history.
UPDATE ingredients SET active=false,
 configuration_note='Đã ngừng sử dụng; bảo toàn tồn đường rắn và lịch sử để đối soát. Không cộng sang Syrup đường ml.'
 WHERE code='DUONG' AND (material_conversion_pending OR legacy_material_name='Đường tinh luyện' OR name='Đường tinh luyện');
-- Pending syrup is explicitly NULL; API still requires positive quantities for submitted recipes.
ALTER TABLE recipe_items DROP CONSTRAINT IF EXISTS recipe_quantity_positive_if_known;
ALTER TABLE recipe_items ADD CONSTRAINT recipe_quantity_positive_if_known CHECK(quantity IS NULL OR quantity>0);
DO $$
BEGIN
 IF EXISTS(SELECT 1 FROM recipe_items ri JOIN recipes r ON r.id=ri.recipe_id JOIN ingredients i ON i.id=ri.ingredient_id WHERE r.active AND NOT i.active)
 THEN RAISE EXCEPTION 'Còn công thức active dùng nguyên liệu đã ngừng sử dụng'; END IF;
 IF EXISTS(SELECT 1 FROM recipes WHERE active GROUP BY product_id,size_label HAVING count(*)>1)
 THEN RAISE EXCEPTION 'Trùng công thức active cho món/size; cần đối soát'; END IF;
END $$;
COMMIT;
