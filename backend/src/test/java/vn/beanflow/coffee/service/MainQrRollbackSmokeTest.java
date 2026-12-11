package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.dto.ApiDtos.*;
import vn.beanflow.coffee.model.CustomerOrder;
import vn.beanflow.coffee.model.Product;
import vn.beanflow.coffee.model.StockTransaction;
import vn.beanflow.coffee.model.Employee;
import vn.beanflow.coffee.repository.ProductRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Explicit opt-in: uses existing real stock and rolls all business changes back. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow", "app.internal-acknowledgement.enabled=true", "app.seed-data=false", "app.startup-upgrade=false", "app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_MAIN_ROLLBACK_SMOKE", matches="true")
@AutoConfigureMockMvc
@Transactional
class MainQrRollbackSmokeTest {
    @Autowired MainInternalQrService qr;
    @Autowired OrderService orders;
    @Autowired JdbcTemplate jdbc;
    @Autowired ProductRepository products;
    @Autowired InventoryService inventory;
    @Autowired StatsService stats;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;

    @Test void realStockQrAndCashStayTransactional() throws Exception {
        assertEquals("beanflow", jdbc.queryForObject("select current_database()", String.class));
        BigDecimal revenue = jdbc.queryForObject("select coalesce(sum(total),0) from customer_orders where paid_at is not null", BigDecimal.class);
        var items = List.of(new OrderItemRequest(1L, 1, null, "S", null, null));
        var cart = new CartRequest(CustomerOrder.OrderType.DINE_IN, null, items);
        BigDecimal before = jdbc.queryForObject("select bar_quantity from ingredients where code='SUP-SPOON'", BigDecimal.class);
        var viewer = new StatsService.Viewer(Employee.Role.MANAGER);
        var original = stats.summary(StatsService.Period.DAY, StatsService.today(), viewer);
        var cancelled = qr.create(cart, UUID.randomUUID().toString(), "manager");
        assertEquals("CANCELLED", qr.cancel(cancelled.token()).status());
        var expired = qr.create(cart, UUID.randomUUID().toString(), "manager");
        jdbc.update("update internal_qr_confirmations set created_at=created_at - interval '2 hours', expires_at=created_at - interval '1 hour' where transaction_code=?", expired.transactionCode());
        assertEquals("EXPIRED", qr.confirm(expired.token()).status());
        assertEquals(original.internalQr(), stats.summary(StatsService.Period.DAY, StatsService.today(), viewer).internalQr());
        var created = qr.create(cart, UUID.randomUUID().toString(), "manager");
        assertEquals("PENDING", qr.view(created.token()).status());
        assertEquals(original.internalQr(), stats.summary(StatsService.Period.DAY, StatsService.today(), viewer).internalQr());
        assertEquals("CONFIRMED_INTERNAL", qr.confirm(created.token()).status());
        assertEquals("CONFIRMED_INTERNAL", qr.confirm(created.token()).status());
        var qrSummary = stats.summary(StatsService.Period.DAY, StatsService.today(), viewer);
        BigDecimal qrAmount = qr.view(created.token()).amount();
        assertEquals(original.internalQr().orderCount()+1, qrSummary.internalQr().orderCount());
        assertEquals(original.recorded().orderCount()+1, qrSummary.recorded().orderCount());
        assertEquals(0, original.recorded().amount().add(qrAmount).compareTo(qrSummary.recorded().amount()));
        assertEquals(0, original.internalQr().amount().add(qrAmount).compareTo(qrSummary.internalQr().amount()));
        assertEquals(0, original.current().revenue().compareTo(qrSummary.current().revenue()));
        for (var period : StatsService.Period.values()) {
            var summary = stats.summary(period, StatsService.today(), viewer);
            assertEquals(summary.internalQr().orderCount(), summary.internalQrSeries().stream().mapToLong(StatsService.SeriesPoint::orders).sum());
            assertEquals(0, summary.internalQr().amount().compareTo(summary.internalQrSeries().stream().map(StatsService.SeriesPoint::revenue).reduce(BigDecimal.ZERO, BigDecimal::add)));
            assertEquals(0, summary.recorded().amount().compareTo(summary.recordedSeries().stream().map(StatsService.SeriesPoint::revenue).reduce(BigDecimal.ZERO, BigDecimal::add)));
        }
        var dashboard = json.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/dashboard").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("manager").roles("MANAGER"))).andReturn().getResponse().getContentAsString());
        var report = json.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/reports/summary?period=day").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user("manager").roles("MANAGER"))).andReturn().getResponse().getContentAsString());
        assertEquals(qrSummary.internalQr().orderCount(), dashboard.get("internalQrOrderCount").asLong());
        assertEquals(qrSummary.internalQr().orderCount(), report.get("internalQr").get("orderCount").asLong());
        assertEquals(0, before.subtract(BigDecimal.ONE).compareTo(jdbc.queryForObject("select bar_quantity from ingredients where code='SUP-SPOON'", BigDecimal.class)));
        orders.updateStatus(created.orderId(), CustomerOrder.Status.PREPARING);
        orders.updateStatus(created.orderId(), CustomerOrder.Status.COMPLETED);
        assertEquals(qrSummary.internalQr(), stats.summary(StatsService.Period.DAY, StatsService.today(), viewer).internalQr());
        assertEquals(qrSummary.recorded(), stats.summary(StatsService.Period.DAY, StatsService.today(), viewer).recorded());
        assertEquals(0, before.subtract(BigDecimal.ONE).compareTo(jdbc.queryForObject("select bar_quantity from ingredients where code='SUP-SPOON'", BigDecimal.class)));
        assertNull(jdbc.queryForObject("select paid_at from customer_orders where id=?", java.sql.Timestamp.class, created.orderId()));
        assertEquals(0, revenue.compareTo(jdbc.queryForObject("select coalesce(sum(total),0) from customer_orders where paid_at is not null", BigDecimal.class)));
        assertTrue(qr.receipt(created.orderId()).length > 1000);
        var cash = orders.checkoutCash(new CheckoutRequest(CustomerOrder.OrderType.DINE_IN, null, items, CustomerOrder.PaymentMethod.CASH, UUID.randomUUID().toString()), "manager");
        var cashSummary = stats.summary(StatsService.Period.DAY, StatsService.today(), viewer);
        assertEquals(0, original.current().revenue().add(cash.total()).compareTo(cashSummary.current().revenue()));
        assertEquals(qrSummary.internalQr(), cashSummary.internalQr());
        assertEquals(0, qrSummary.recorded().amount().add(cash.total()).compareTo(cashSummary.recorded().amount()));
        orders.updateStatus(cash.id(), CustomerOrder.Status.PREPARING);
        orders.updateStatus(cash.id(), CustomerOrder.Status.COMPLETED);
        assertEquals(0, cashSummary.current().revenue().compareTo(stats.summary(StatsService.Period.DAY, StatsService.today(), viewer).current().revenue()));
        assertEquals(1, jdbc.queryForObject("select count(*) from stock_transactions s join ingredients i on i.id=s.ingredient_id where s.order_id=? and s.type='SALE' and i.code='SUP-SPOON' and s.quantity=1", Integer.class, cash.id()));
        orders.updateStatus(cash.id(), CustomerOrder.Status.COMPLETED);
        assertEquals(1, jdbc.queryForObject("select count(*) from stock_transactions s join ingredients i on i.id=s.ingredient_id where s.order_id=? and s.type='SALE' and i.code='SUP-SPOON'", Integer.class, cash.id()));
    }

    @Test void takeawayCakeBoxesAndQrAreDeductedExactlyOnce() {
        assertEquals("beanflow", jdbc.queryForObject("select current_database()", String.class));
        Long boxId = jdbc.queryForObject("select id from ingredients where code='SUP-CAKE-BOX'", Long.class);
        BigDecimal initial = jdbc.queryForObject("select bar_quantity from ingredients where id=?", BigDecimal.class, boxId);
        inventory.transact(new StockRequest(boxId, StockTransaction.Type.IN, BigDecimal.valueOf(10), null, null, "rollback fixture"));
        inventory.transact(new StockRequest(boxId, StockTransaction.Type.OUT, BigDecimal.valueOf(10), null, null, "rollback fixture"));
        Product cake = products.saveAndFlush(Product.builder().name("Rollback fixture " + UUID.randomUUID()).category("Bánh ngọt").price(BigDecimal.valueOf(10000)).build());
        var items = List.of(new OrderItemRequest(cake.getId(), 2, null, null, null, null), new OrderItemRequest(1L, 2, null, "S", null, null));
        var created = qr.create(new CartRequest(CustomerOrder.OrderType.TAKEAWAY, null, items), UUID.randomUUID().toString(), "manager");
        assertEquals(0, initial.add(BigDecimal.TEN).compareTo(jdbc.queryForObject("select bar_quantity from ingredients where id=?", BigDecimal.class, boxId)));
        assertEquals("CONFIRMED_INTERNAL", qr.confirm(created.token()).status());
        assertEquals("CONFIRMED_INTERNAL", qr.confirm(created.token()).status());
        orders.updateStatus(created.orderId(), CustomerOrder.Status.PREPARING);
        orders.updateStatus(created.orderId(), CustomerOrder.Status.COMPLETED);
        assertEquals(0, initial.add(BigDecimal.valueOf(8)).compareTo(jdbc.queryForObject("select bar_quantity from ingredients where id=?", BigDecimal.class, boxId)));
        assertEquals(1, jdbc.queryForObject("select count(*) from stock_transactions where order_id=? and ingredient_id=? and type='SALE' and quantity=2 and note like ?", Integer.class, created.orderId(), boxId, "%" + created.orderCode() + "%"));
        assertTrue(qr.receipt(created.orderId()).length > 1000);
    }
}
