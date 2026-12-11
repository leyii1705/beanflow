-- One-time, explicitly invoked, idempotent. Never changes orders, stock, revenue or sale snapshots.
-- Historical SALE quantities are evidence of what was deducted; current prices remain estimates.
CREATE TEMP TABLE estimate_candidates ON COMMIT DROP AS
 SELECT o.id, count(t.id) AS line_count,
        EXISTS (
          SELECT 1 FROM order_items oi
          WHERE oi.order_id=o.id AND (
            NOT EXISTS (SELECT 1 FROM recipes r WHERE r.product_id=oi.product_id AND r.active
                        AND r.size_label=coalesce(nullif(oi.size_label,''),'DEFAULT'))
            OR EXISTS (SELECT 1 FROM recipes r JOIN recipe_items ri ON ri.recipe_id=r.id
                       WHERE r.product_id=oi.product_id AND r.active
                         AND r.size_label=coalesce(nullif(oi.size_label,''),'DEFAULT')
                         AND NOT EXISTS (SELECT 1 FROM stock_transactions sale WHERE sale.order_id=o.id
                                         AND sale.type='SALE' AND sale.ingredient_id=ri.ingredient_id))
          )
        ) AS missing_recipe_evidence,
        count(t.id) FILTER (WHERE t.quantity <= 0 OR t.unit_snapshot IS NULL OR
             (t.unit_cost IS NULL AND (i.unit_cost IS NULL OR t.unit_snapshot <> i.unit))) AS missing_count,
        sum(t.quantity * coalesce(t.unit_cost,CASE WHEN t.unit_snapshot=i.unit THEN i.unit_cost END)) AS cost
 FROM customer_orders o
 LEFT JOIN stock_transactions t ON t.order_id=o.id AND t.type='SALE'
 LEFT JOIN ingredients i ON i.id=t.ingredient_id
 WHERE o.payment_method='QR'
   AND (o.status='COMPLETED' OR EXISTS (SELECT 1 FROM internal_qr_confirmations q WHERE q.order_id=o.id AND q.status='CONFIRMED_INTERNAL' AND q.confirmed_at IS NOT NULL))
   AND o.status <> 'CANCELLED'
   AND NOT EXISTS (SELECT 1 FROM order_cost_snapshots s WHERE s.order_id=o.id AND s.complete)
   AND NOT EXISTS (SELECT 1 FROM order_cost_estimates e WHERE e.order_id=o.id)
 GROUP BY o.id;
INSERT INTO order_cost_estimates(order_id,status,total_cost,method,assumption_version,detail)
 SELECT id,CASE WHEN line_count>0 AND missing_count=0 AND NOT missing_recipe_evidence THEN 'BACKFILLED_ESTIMATED' ELSE 'INCOMPLETE' END,
        CASE WHEN line_count>0 AND missing_count=0 AND NOT missing_recipe_evidence THEN cost ELSE NULL END,
        'HISTORICAL_SALE_QUANTITY_CURRENT_COST', 'QR_RECORDED_V1',
        CASE WHEN line_count=0 THEN 'Không có giao dịch SALE lịch sử để xác minh định lượng.'
             WHEN missing_recipe_evidence THEN 'Công thức món/size không có hoặc thành phần hiện tại thiếu trong SALE lịch sử; cần đối soát.'
             WHEN missing_count>0 THEN 'Thiếu giá hoặc đơn vị lịch sử không khớp đơn vị giá hiện tại.'
             ELSE 'Định lượng SALE lịch sử; giá giả định hiện tại khi thiếu giá SALE.' END
 FROM estimate_candidates ON CONFLICT(order_id) DO NOTHING;
INSERT INTO order_cost_estimate_items(order_id,stock_transaction_id,ingredient_id,ingredient_name,unit_snapshot,quantity,unit_cost,cost_source)
 SELECT t.order_id,t.id,i.id,i.name,t.unit_snapshot,t.quantity,
        coalesce(t.unit_cost,CASE WHEN t.unit_snapshot=i.unit THEN i.unit_cost END),
        CASE WHEN t.unit_cost IS NOT NULL THEN 'HISTORICAL_SALE_COST' WHEN t.unit_snapshot=i.unit AND i.unit_cost IS NOT NULL THEN 'CURRENT_COST_ESTIMATED' ELSE 'MISSING' END
 FROM stock_transactions t JOIN estimate_candidates c ON c.id=t.order_id
 JOIN ingredients i ON i.id=t.ingredient_id WHERE t.type='SALE'
 ON CONFLICT DO NOTHING;
