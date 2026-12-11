package vn.beanflow.coffee.service;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import vn.beanflow.coffee.model.CustomerOrder;
import vn.beanflow.coffee.repository.OrderRepository;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"app.seed-data=false", "app.startup-upgrade=false", "app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_ORDER25_CORRECTION", matches="rollback|commit")
class Order25StockCorrectionTest {
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired OrderRepository orders;
    @Autowired StockDeductionService deduction;

    @Test void deductOnlyThisConfirmedOrder() {
        boolean commit = "commit".equals(System.getenv("BEANFLOW_ORDER25_CORRECTION"));
        tx.executeWithoutResult(status -> {
            assertEquals("beanflow", jdbc.queryForObject("select current_database()", String.class));
            CustomerOrder order = orders.lockById(25L).orElseThrow();
            assertEquals("BF-261120-0025", order.getCode());
            assertEquals(CustomerOrder.Status.COMPLETED, order.getStatus());
            assertEquals(Boolean.FALSE, order.getStockDeducted());
            assertNull(order.getPaidAt());
            assertEquals(1, jdbc.queryForObject("select count(*) from internal_qr_confirmations where order_id=25 and status='CONFIRMED_INTERNAL'", Integer.class));
            assertEquals(0, jdbc.queryForObject("select count(*) from stock_transactions where order_id=25 and type='SALE'", Integer.class));
            assertEquals(0, jdbc.queryForObject("select count(*) from inventory_order_reservations where order_id=25", Integer.class));
            assertEquals(1, jdbc.queryForObject("select count(*) from order_manual_completion_audit where order_id=25", Integer.class));
            Map<Long, BigDecimal> required = deduction.requiredForOrder(order);
            for (var entry : required.entrySet()) {
                var row = jdbc.queryForMap("select name, unit, bar_quantity from ingredients where id=?", entry.getKey());
                System.out.println("ORDER25_REQUIREMENT " + row.get("name") + " required=" + entry.getValue() + " " + row.get("unit") + " available=" + row.get("bar_quantity"));
            }
            deduction.deductForPaidOrder(order);
            orders.saveAndFlush(order);
            assertEquals(required.size(), jdbc.queryForObject("select count(*) from stock_transactions where order_id=25 and type='SALE'", Integer.class));
            jdbc.update("update order_manual_completion_audit set reason=reason || ? where order_id=25", "; user subsequently requested stock deduction using current recipe on 2026-11-24");
            if (!commit) status.setRollbackOnly();
            System.out.println("ORDER25_CORRECTION " + (commit ? "COMMIT" : "ROLLBACK"));
        });
    }
}
