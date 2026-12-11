package vn.beanflow.coffee.service;

import java.math.BigDecimal;
import java.sql.Timestamp;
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

/** One-off historical correction; no payment is inferred or recorded. */
@SpringBootTest(properties={"app.seed-data=false", "app.startup-upgrade=false", "app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_EXPIRED_ORDERS_CORRECTION", matches="rollback|commit")
class ExpiredOrdersStockCorrectionTest {
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;
    @Autowired OrderRepository orders;
    @Autowired StockDeductionService deduction;

    @Test void completeOnlyTwoHistoricalOrdersWithoutRecordingPayment() {
        boolean commit = "commit".equals(System.getenv("BEANFLOW_EXPIRED_ORDERS_CORRECTION"));
        tx.executeWithoutResult(status -> {
            assertEquals("beanflow", jdbc.queryForObject("select current_database()", String.class));
            for (long id : new long[]{22L, 67L}) {
                CustomerOrder order = orders.lockById(id).orElseThrow();
                assertEquals(id == 22 ? "BF-261120-0022" : "BF-261120-0067", order.getCode());
                assertEquals(CustomerOrder.Status.PENDING, order.getStatus());
                assertEquals(Boolean.FALSE, order.getStockDeducted());
                assertNull(order.getPaidAt());
                assertEquals(1, jdbc.queryForObject("select count(*) from internal_qr_confirmations where order_id=? and status='PENDING' and expires_at < now() and confirmed_at is null", Integer.class, id));
                assertEquals(0, jdbc.queryForObject("select count(*) from stock_transactions where order_id=? and type='SALE'", Integer.class, id));
                assertEquals(0, jdbc.queryForObject("select count(*) from inventory_order_reservations where order_id=?", Integer.class, id));
                assertEquals(0, jdbc.queryForObject("select count(*) from order_manual_completion_audit where order_id=?", Integer.class, id));
                Map<Long, BigDecimal> required = deduction.requiredForOrder(order);
                for (var entry : required.entrySet()) {
                    var row = jdbc.queryForMap("select name, unit, bar_quantity from ingredients where id=?", entry.getKey());
                    System.out.println("ORDER_REQUIREMENT " + order.getCode() + " " + row.get("name") + " required=" + entry.getValue() + " " + row.get("unit") + " available=" + row.get("bar_quantity"));
                }
                jdbc.update("insert into order_manual_completion_audit(order_id, order_code, original_status, original_stock_deducted, reason) values (?,?,?,?,?)",
                        id, order.getCode(), order.getStatus().name(), order.getStockDeducted(),
                        "User requested completion and stock deduction of historical expired unconfirmed QR order on 2026-11-24; no payment recorded; current recipe used");
                deduction.deductForPaidOrder(order);
                order.setStatus(CustomerOrder.Status.COMPLETED);
                orders.saveAndFlush(order);
                assertEquals(required.size(), jdbc.queryForObject("select count(*) from stock_transactions where order_id=? and type='SALE'", Integer.class, id));
                assertNull(jdbc.queryForObject("select paid_at from customer_orders where id=?", Timestamp.class, id));
            }
            if (!commit) status.setRollbackOnly();
            System.out.println("EXPIRED_ORDERS_CORRECTION " + (commit ? "COMMIT" : "ROLLBACK"));
        });
    }
}
