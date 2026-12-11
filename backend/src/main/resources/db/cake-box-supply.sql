BEGIN;
SET LOCAL lock_timeout = '10s';
SELECT pg_advisory_xact_lock(20261120, 931);
DO $$
DECLARE n integer; existing record;
BEGIN
 SELECT count(*) INTO n FROM ingredients
 WHERE code='SUP-CAKE-BOX' OR lower(trim(name)) IN ('hộp đựng bánh','hộp bánh','hop dung banh','hop banh','cake box');
 IF n > 1 THEN RAISE EXCEPTION 'Có nhiều vật tư hộp bánh tương đương; cần đối soát'; END IF;
 IF n = 1 THEN
  SELECT * INTO existing FROM ingredients WHERE code='SUP-CAKE-BOX' OR lower(trim(name)) IN ('hộp đựng bánh','hộp bánh','hop dung banh','hop banh','cake box');
  IF existing.code <> 'SUP-CAKE-BOX' OR existing.unit <> 'hộp' OR NOT existing.active THEN
   RAISE EXCEPTION 'Vật tư hộp bánh hiện có cần đối soát mã, đơn vị hoặc trạng thái; không tự thay đổi';
  END IF;
 ELSE
  INSERT INTO ingredients(code,name,unit,quantity,minimum_quantity,bar_quantity,bar_minimum_quantity,active,stock_blocked,packaging_required,recipe_configuration_required,material_conversion_pending,configuration_note)
  VALUES('SUP-CAKE-BOX','Hộp đựng bánh','hộp',0,0,0,0,true,false,false,false,false,'Vật tư đóng gói bánh mang đi; tồn thực tế nhập qua nghiệp vụ kho');
 END IF;
END $$;
DO $$ BEGIN
 IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname='cake_box_whole_stock' AND conrelid='ingredients'::regclass) THEN
  ALTER TABLE ingredients ADD CONSTRAINT cake_box_whole_stock CHECK (code <> 'SUP-CAKE-BOX' OR
   (unit='hộp' AND quantity=trunc(quantity) AND bar_quantity=trunc(bar_quantity) AND minimum_quantity=trunc(minimum_quantity) AND bar_minimum_quantity=trunc(bar_minimum_quantity)));
 END IF;
END $$;
CREATE OR REPLACE FUNCTION beanflow_whole_supply_transaction() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF EXISTS(SELECT 1 FROM ingredients WHERE id=NEW.ingredient_id AND code IN ('SUP-CUP-S','SUP-CUP-M','SUP-CUP-L','SUP-STRAW','SUP-SPOON','SUP-BAG','SUP-CAKE-BOX')) AND NEW.quantity<>trunc(NEW.quantity)
 THEN RAISE EXCEPTION 'Số lượng vật tư phải nguyên'; END IF;
 RETURN NEW;
END $$;
COMMIT;
