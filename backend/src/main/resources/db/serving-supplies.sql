BEGIN;
SET LOCAL lock_timeout='10s';
SELECT pg_advisory_xact_lock(20261116,772);
-- Preserve the original recipe line before replacing solid sugar with liquid syrup.
ALTER TABLE recipe_items ALTER COLUMN quantity DROP NOT NULL;
CREATE TABLE IF NOT EXISTS inventory_supply_migration_archive (
 recipe_item_id bigint PRIMARY KEY, original_row jsonb NOT NULL, archived_at timestamp NOT NULL DEFAULT now()
);
DO $$
DECLARE v record; existing_id bigint; matches integer;
BEGIN
 FOR v IN SELECT * FROM (VALUES
 ('SUP-CUP-S','Ly size S'),('SUP-CUP-M','Ly size M'),('SUP-CUP-L','Ly size L'),
 ('SUP-STRAW','Ống hút'),('SUP-SPOON','Muỗng'),('SUP-BAG','Túi mang đi')) x(code,name)
 LOOP
  SELECT count(*),min(id) INTO matches,existing_id FROM ingredients
   WHERE code=v.code OR lower(trim(name))=lower(v.name);
  IF matches>1 THEN RAISE EXCEPTION 'Trùng danh mục vật tư %, cần đối soát trước migration',v.name; END IF;
  IF matches=0 THEN
   INSERT INTO ingredients(code,name,unit,quantity,minimum_quantity,bar_quantity,bar_minimum_quantity,
    stock_blocked,packaging_required,recipe_configuration_required,material_conversion_pending)
   VALUES(v.code,v.name,'cái',0,0,0,0,false,false,false,false);
  ELSE
   IF EXISTS(SELECT 1 FROM ingredients WHERE id=existing_id AND (unit<>'cái' OR quantity<>trunc(quantity) OR bar_quantity<>trunc(bar_quantity)))
   THEN RAISE EXCEPTION 'Vật tư % sai đơn vị hoặc tồn lẻ; không tự quy đổi',v.name; END IF;
   UPDATE ingredients SET code=v.code WHERE id=existing_id;
  END IF;
 END LOOP;
END $$;
-- Previous display-only rename never converted the original 25 kg into syrup.
UPDATE ingredients SET name=coalesce(legacy_material_name,'Đường tinh luyện')
 WHERE material_conversion_pending AND name='Syrup đường';
DO $$
DECLARE syrup_id bigint; matches integer;
BEGIN
 SELECT count(*),min(id) INTO matches,syrup_id FROM ingredients WHERE code='SYRUP-DUONG' OR (lower(trim(name))='syrup đường' AND NOT material_conversion_pending);
 IF matches>1 THEN RAISE EXCEPTION 'Trùng Syrup đường, cần đối soát'; END IF;
 IF matches=0 THEN
  INSERT INTO ingredients(code,name,unit,quantity,minimum_quantity,bar_quantity,bar_minimum_quantity,
   stock_blocked,packaging_required,recipe_configuration_required,material_conversion_pending,configuration_note)
  VALUES('SYRUP-DUONG','Syrup đường','ml',0,0,0,0,false,false,false,false,'Công thức chuyển từ đường rắn phải xác nhận định lượng ml thực tế; không quy đổi tồn kg cũ') RETURNING id INTO syrup_id;
 ELSE
  IF (SELECT unit FROM ingredients WHERE id=syrup_id)<>'ml' THEN RAISE EXCEPTION 'Syrup phải quản lý ml; cần đối soát'; END IF;
 END IF;
 INSERT INTO inventory_supply_migration_archive(recipe_item_id,original_row)
 SELECT ri.id,to_jsonb(ri) FROM recipe_items ri JOIN recipes r ON r.id=ri.recipe_id JOIN ingredients i ON i.id=ri.ingredient_id
 WHERE r.active AND (i.name='Đường tinh luyện' OR i.material_conversion_pending AND i.legacy_material_name='Đường tinh luyện')
 ON CONFLICT DO NOTHING;
 -- NULL is explicitly unknown, never a made-up ml dosage. RecipeRules prevents sale until confirmed.
 UPDATE recipe_items ri SET ingredient_id=syrup_id,unit='ml',quantity=NULL
 FROM recipes r,ingredients i WHERE ri.recipe_id=r.id AND ri.ingredient_id=i.id AND r.active
 AND (i.name='Đường tinh luyện' OR i.material_conversion_pending AND i.legacy_material_name='Đường tinh luyện');
END $$;
-- Constraints also cover direct SQL and all alternate endpoints.
ALTER TABLE ingredients DROP CONSTRAINT IF EXISTS supplies_whole_stock;
ALTER TABLE ingredients ADD CONSTRAINT supplies_whole_stock CHECK(code NOT IN ('SUP-CUP-S','SUP-CUP-M','SUP-CUP-L','SUP-STRAW','SUP-SPOON','SUP-BAG') OR
 (unit='cái' AND quantity=trunc(quantity) AND bar_quantity=trunc(bar_quantity) AND minimum_quantity=trunc(minimum_quantity) AND bar_minimum_quantity=trunc(bar_minimum_quantity)));
CREATE OR REPLACE FUNCTION beanflow_whole_supply_transaction() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM ingredients WHERE id=NEW.ingredient_id AND code IN ('SUP-CUP-S','SUP-CUP-M','SUP-CUP-L','SUP-STRAW','SUP-SPOON','SUP-BAG')) AND NEW.quantity<>trunc(NEW.quantity)
 THEN RAISE EXCEPTION 'Số lượng vật tư phải nguyên'; END IF;
 RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS whole_supply_transaction ON stock_transactions;
CREATE TRIGGER whole_supply_transaction BEFORE INSERT OR UPDATE ON stock_transactions FOR EACH ROW EXECUTE FUNCTION beanflow_whole_supply_transaction();
COMMIT;
