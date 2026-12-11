-- Illustrative VND values for the academic dataset, not actual supplier prices.
-- Run after cost-estimate-setup.sql. Exact code AND inventory unit must match.
CREATE TEMP TABLE estimate_input(code text PRIMARY KEY, unit text NOT NULL, price numeric(14,2) NOT NULL) ON COMMIT DROP;
INSERT INTO estimate_input VALUES
 ('CF-HAT','kg',230000),('SUA-DAC','lít',75000),('DAO','miếng',3000),('MATCHA','kg',600000),
 ('SUA-TUOI','lít',35000),('TRA','kg',180000),('KEM','lít',120000),('MUOI','kg',20000),
 ('HAT-SEN','kg',150000),('CACAO','kg',250000),('CROISSANT','cái',15000),('TIRAMISU','phần',20000),
 ('SUP-CUP-S','cái',900),('SUP-CUP-M','cái',1100),('SUP-CUP-L','cái',1300),('SUP-STRAW','cái',200),
 ('SUP-SPOON','cái',150),('SUP-BAG','cái',600),('SYRUP-DUONG','ml',50),('SUP-CAKE-BOX','hộp',2000);

-- Stop rather than apply prices to a changed ingredient or silently guess units.
DO $$ BEGIN
 IF (SELECT count(*) FROM estimate_input e JOIN ingredients i ON i.code=e.code AND i.unit=e.unit AND i.active) <> 20
 THEN RAISE EXCEPTION 'Ingredient codes / units do not match the reviewed assumptions'; END IF;
END $$;
WITH changed AS (
 UPDATE ingredients i SET unit_cost=e.price FROM estimate_input e
 WHERE i.code=e.code AND i.unit=e.unit AND i.active AND i.unit_cost IS NULL
 RETURNING i.id,i.code,i.name,i.unit,i.unit_cost
), logged AS (
 INSERT INTO cost_assumption_prices(version,ingredient_id,ingredient_code,ingredient_name,unit_snapshot,assumed_price,source_type,rationale)
 SELECT 'DO_AN_ASSUMPTIONS_V1',id,code,name,unit,unit_cost,'ESTIMATED',
        'Giá giả định cho đồ án, không phải chứng từ hay giá mua thực tế.' FROM changed
 ON CONFLICT DO NOTHING RETURNING ingredient_id
)
INSERT INTO audit_logs(action,actor,created_at,detail,entity_id,entity_type,outcome)
SELECT 'ESTIMATED_COST_INIT','DO_AN',localtimestamp,'before=NULL; after='||c.unit_cost||'; unit='||c.unit||'; version=DO_AN_ASSUMPTIONS_V1; source=ESTIMATED',
       c.id::text,'INGREDIENT_COST','SUCCESS' FROM changed c;
