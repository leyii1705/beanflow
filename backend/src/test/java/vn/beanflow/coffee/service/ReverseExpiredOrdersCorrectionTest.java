package vn.beanflow.coffee.service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import vn.beanflow.coffee.model.CustomerOrder;
import vn.beanflow.coffee.model.Ingredient;
import vn.beanflow.coffee.repository.IngredientRepository;
import vn.beanflow.coffee.repository.OrderRepository;
import static org.junit.jupiter.api.Assertions.*;

/** One-off reversal of two manual corrections; preserve every original SALE row. */
@SpringBootTest(properties={"app.seed-data=false", "app.startup-upgrade=false", "app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_REVERSE_EXPIRED_ORDERS", matches="rollback|commit")
class ReverseExpiredOrdersCorrectionTest {
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired OrderRepository orders;
    @Autowired IngredientRepository ingredients;
    @Autowired DatabaseSafety safety;

    @Test void reverseOnlyTheTwoSpecifiedOrders() {
        boolean commit = "commit".equals(System.getenv("BEANFLOW_REVERSE_EXPIRED_ORDERS"));
        tx.executeWithoutResult(status -> {
            assertEquals("beanflow", jdbc.queryForObject("select current_database()", String.class));
            jdbc.execute("create table if not exists order_stock_reversal_audit (sale_transaction_id bigint primary key references stock_transactions(id), order_id bigint not null references customer_orders(id), ingredient_id bigint not null references ingredients(id), quantity numeric(12,3) not null check (quantity > 0), unit_snapshot varchar(30) not null, bar_before numeric(12,3) not null, bar_after numeric(12,3) not null, reason text not null, recorded_at timestamptz not null default now())");
            for (long id : new long[]{22L, 67L}) {
                CustomerOrder order = orders.lockById(id).orElseThrow();
                assertEquals(id == 22 ? "BF-261120-0022" : "BF-261120-0067", order.getCode());
                assertEquals(CustomerOrder.Status.COMPLETED, order.getStatus());
                assertEquals(Boolean.TRUE, order.getStockDeducted());
                assertNull(order.getPaidAt());
                assertEquals(1, jdbc.queryForObject("select count(*) from internal_qr_confirmations where order_id=? and status='PENDING' and confirmed_at is null", Integer.class, id));
                assertEquals(1, jdbc.queryForObject("select count(*) from order_manual_completion_audit where order_id=? and reason like '%expired unconfirmed QR order%'", Integer.class, id));
                List<Map<String,Object>> rows = jdbc.queryForList("select id,ingredient_id,quantity,unit_snapshot from stock_transactions where order_id=? and type='SALE' order by ingredient_id", id);
                assertEquals(7, rows.size());
                for (var row : rows) {
                    long saleId = ((Number) row.get("id")).longValue();
                    long ingredientId = ((Number) row.get("ingredient_id")).longValue();
                    BigDecimal quantity = (BigDecimal) row.get("quantity");
                    Ingredient ingredient = ingredients.lockById(ingredientId).orElseThrow();
                    safety.refreshLockedIngredient(ingredient);
                    assertEquals(row.get("unit_snapshot"), ingredient.getUnit());
                    DatabaseSafety.requireKnownBar(ingredient);
                    BigDecimal before = ingredient.getBarQuantity();
                    BigDecimal after = before.add(quantity);
                    assertTrue(after.compareTo(new BigDecimal("999999999.999")) <= 0);
                    jdbc.update("insert into order_stock_reversal_audit(sale_transaction_id,order_id,ingredient_id,quantity,unit_snapshot,bar_before,bar_after,reason) values (?,?,?,?,?,?,?,?)", saleId,id,ingredientId,quantity,ingredient.getUnit(),before,after,"Hoan kho pha che theo yeu cau huy don QR chua thanh toan 2026-11-24");
                    ingredient.setBarQuantity(after);
                    ingredients.saveAndFlush(ingredient);
                    System.out.println("ORDER_STOCK_RETURN " + order.getCode() + " " + ingredient.getName() + " quantity=" + quantity + " " + ingredient.getUnit());
                }
                assertEquals(1, jdbc.update("update internal_qr_confirmations set status='CANCELLED' where order_id=? and status='PENDING' and confirmed_at is null", id));
                order.setStatus(CustomerOrder.Status.CANCELLED);
                order.setStockDeducted(false);
                orders.saveAndFlush(order);
                jdbc.update("update order_manual_completion_audit set reason=reason || ? where order_id=?", "; subsequently reversed stock and cancelled at user request on 2026-11-24", id);
                assertEquals(7, jdbc.queryForObject("select count(*) from order_stock_reversal_audit where order_id=?", Integer.class,id));
            }
            if (!commit) status.setRollbackOnly();
            System.out.println("ORDER_REVERSAL " + (commit ? "COMMIT" : "ROLLBACK"));
        });
    }
}
