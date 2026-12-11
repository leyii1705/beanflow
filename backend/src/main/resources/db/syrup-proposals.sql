BEGIN;
SET LOCAL lock_timeout='10s';
SELECT pg_advisory_xact_lock(20261116,774);
ALTER TABLE recipes ADD COLUMN IF NOT EXISTS proposal_note varchar(500);
CREATE TABLE IF NOT EXISTS syrup_recipe_proposals (
 recipe_id bigint PRIMARY KEY REFERENCES recipes(id), recipe_item_id bigint NOT NULL REFERENCES recipe_items(id),
 proposed_ml numeric(14,3) NOT NULL CHECK(proposed_ml>0), original_row jsonb NOT NULL,
 basis text NOT NULL, manager_review_required boolean NOT NULL DEFAULT true,
 created_at timestamp NOT NULL DEFAULT localtimestamp
);
DO $$
DECLARE v record; target record; count_targets integer:=0;
BEGIN
 FOR v IN SELECT * FROM (VALUES
 ('Chocolate đá xay','S',20),('Chocolate đá xay','M',30),('Chocolate đá xay','L',40),('Chocolate đá xay','DEFAULT',20),
 ('Matcha latte','S',15),('Matcha latte','M',20),('Matcha latte','L',30),('Matcha latte','DEFAULT',15),
 ('Trà đào cam sả','S',20),('Trà đào cam sả','M',25),('Trà đào cam sả','L',35),('Trà đào cam sả','DEFAULT',25),
 ('Trà sen vàng','S',25),('Trà sen vàng','M',35),('Trà sen vàng','L',45),('Trà sen vàng','DEFAULT',25)
 ) x(product_name,size_label,ml) LOOP
  SELECT r.id recipe_id,ri.id line_id,ri.quantity,ri.unit,to_jsonb(ri) original INTO STRICT target
   FROM recipes r JOIN products p ON p.id=r.product_id JOIN recipe_items ri ON ri.recipe_id=r.id
   JOIN ingredients i ON i.id=ri.ingredient_id
   WHERE r.active AND p.name=v.product_name AND r.size_label=v.size_label AND i.code='SYRUP-DUONG' AND i.active AND i.unit='ml';
  IF v.size_label<>'DEFAULT' AND NOT EXISTS(
   SELECT 1 FROM recipes r JOIN product_size_volumes sv ON sv.product_id=r.product_id AND sv.size_label=r.size_label
   WHERE r.id=target.recipe_id AND sv.volume_ml=CASE v.size_label WHEN 'S' THEN 350 WHEN 'M' THEN 500 WHEN 'L' THEN 700 END
  ) THEN RAISE EXCEPTION 'Dung tích size thay đổi: % %',v.product_name,v.size_label; END IF;
  IF target.quantity IS NULL THEN
   INSERT INTO syrup_recipe_proposals(recipe_id,recipe_item_id,proposed_ml,original_row,basis)
    VALUES(target.recipe_id,target.line_id,v.ml,target.original,
     'Đề xuất BeanFlow theo nghiên cứu công thức phổ biến; syrup đường thông thường, cần quản lý thử với nồng độ syrup thực tế. S350/M500/L700; DEFAULT chỉ tham khảo. Không quy đổi từ kg đường cũ.')
    ON CONFLICT DO NOTHING;
   UPDATE recipe_items SET quantity=v.ml,unit='ml' WHERE id=target.line_id AND quantity IS NULL;
   UPDATE recipes SET proposal_note='ĐỊNH LƯỢNG SYRUP ĐỀ XUẤT: '||v.ml||' ml/phần. Cần quản lý quán kiểm tra hương vị và nồng độ syrup thực tế; chưa thử vị. DEFAULT chỉ tham khảo nếu món bán theo size.' WHERE id=target.recipe_id;
  ELSIF NOT EXISTS(SELECT 1 FROM syrup_recipe_proposals WHERE recipe_id=target.recipe_id AND recipe_item_id=target.line_id) THEN
   -- An already confirmed valid dosage is not overwritten by this proposal migration.
   RAISE NOTICE 'Giữ nguyên định lượng đã có: % % = %',v.product_name,v.size_label,target.quantity;
  END IF;
  count_targets:=count_targets+1;
 END LOOP;
 IF count_targets<>16 THEN RAISE EXCEPTION 'Thiếu mục tiêu syrup'; END IF;
 IF EXISTS(SELECT 1 FROM recipe_items ri JOIN recipes r ON r.id=ri.recipe_id WHERE r.active AND (ri.quantity IS NULL OR ri.quantity<=0)) THEN
  RAISE EXCEPTION 'Còn công thức active thiếu định lượng'; END IF;
 IF EXISTS(SELECT 1 FROM recipe_items ri JOIN recipes r ON r.id=ri.recipe_id JOIN ingredients i ON i.id=ri.ingredient_id WHERE r.active AND (NOT i.active OR i.code='DUONG')) THEN
  RAISE EXCEPTION 'Còn công thức active dùng nguyên liệu ngừng sử dụng'; END IF;
END $$;
COMMIT;
