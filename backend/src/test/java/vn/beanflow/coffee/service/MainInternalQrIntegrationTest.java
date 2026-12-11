package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.dto.ApiDtos.*;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_qrbank_test", "app.seed-data=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_MAIN_QR_TESTS", matches="true")
@Transactional
class MainInternalQrIntegrationTest {
    @SpyBean InternalAcknowledgementService guard;
    @Autowired MainInternalQrService service;
    @Autowired vn.beanflow.coffee.controller.InternalQrController controller;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmployeeRepository employees;
    @Autowired IngredientRepository ingredients;
    @Autowired ProductRepository products;

    @Test void confirmedQrCapturesOneCompleteCostSnapshot() {
        doNothing().when(guard).requireAvailable();
        jdbc.update("update ingredients set bar_quantity=1000,unit_cost=2,stock_blocked=false,material_conversion_pending=false,nearest_expiry_date=null");
        String username="qrtest"+UUID.randomUUID().toString().substring(0,8);
        employees.saveAndFlush(Employee.builder().username(username).fullName("Test").password("unused").role(Employee.Role.CASHIER).build());
        var cart=new CartRequest(CustomerOrder.OrderType.DINE_IN,null,List.of(new OrderItemRequest(8L,1,null,null,null,null)));
        var created=service.create(cart,UUID.randomUUID().toString(),username);
        service.confirm(created.token());
        service.confirm(created.token());
        assertEquals(1,jdbc.queryForObject("select count(*) from order_cost_snapshots where order_id=?",Integer.class,created.orderId()));
        assertTrue(jdbc.queryForObject("select complete from order_cost_snapshots where order_id=?",Boolean.class,created.orderId()));
        assertEquals(0,new BigDecimal("4").compareTo(jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?",BigDecimal.class,created.orderId())));
        assertNull(jdbc.queryForObject("select paid_at from customer_orders where id=?",java.sql.Timestamp.class,created.orderId()));
    }

    @Test void confirmationStoresReceiptWithoutPaidRevenueOrDuplicateStockDeduction() throws Exception {
        assertEquals("beanflow_qrbank_test", jdbc.queryForObject("select current_database()", String.class));
        doNothing().when(guard).requireAvailable(); // isolated restored database only
        String username="qrtest"+UUID.randomUUID().toString().substring(0,8);
        employees.saveAndFlush(Employee.builder().username(username).fullName("Test").password("unused").role(Employee.Role.CASHIER).build());
        Ingredient spoon=ingredients.findByCode("SUP-SPOON").orElseThrow(); spoon.setBarQuantity(new BigDecimal("10")); ingredients.saveAndFlush(spoon);
        Product cake=products.saveAndFlush(Product.builder().name("QR fixture "+username).category("Bánh ngọt").price(new BigDecimal("12000")).build());
        var cart=new CartRequest(CustomerOrder.OrderType.DINE_IN,null,List.of(new OrderItemRequest(cake.getId(),1,null,null,null,null)));
        long revenueBefore=jdbc.queryForObject("select coalesce(sum(total),0) from customer_orders where paid_at is not null",Long.class);
        var created=service.create(cart,UUID.randomUUID().toString(),username);
        assertEquals("PENDING",service.view(created.token()).status());
        assertEquals("CONFIRMED_INTERNAL",service.confirm(created.token()).status());
        assertEquals("CONFIRMED_INTERNAL",service.confirm(created.token()).status());
        assertEquals(1, jdbc.queryForObject("select count(*) from order_cost_snapshots where order_id=?", Integer.class, created.orderId()));
        assertFalse(jdbc.queryForObject("select complete from order_cost_snapshots where order_id=?", Boolean.class, created.orderId()));
        assertNull(jdbc.queryForObject("select total_cost from order_cost_snapshots where order_id=?", BigDecimal.class, created.orderId()));
        assertNull(jdbc.queryForObject("select paid_at from customer_orders where id=?",java.sql.Timestamp.class,created.orderId()));
        assertEquals(revenueBefore,jdbc.queryForObject("select coalesce(sum(total),0) from customer_orders where paid_at is not null",Long.class));
        assertEquals(0,new BigDecimal("10").compareTo(ingredients.findByCode("SUP-SPOON").orElseThrow().getBarQuantity())); // confirmation never deducts stock
        byte[] pdf=service.receipt(created.orderId());
        try(var document=org.apache.pdfbox.Loader.loadPDF(pdf)) {
            String text=new org.apache.pdfbox.text.PDFTextStripper().getText(document);
            assertTrue(text.contains("PHIẾU THANH TOÁN – CHUYỂN KHOẢN QR"));
            assertTrue(text.contains("12000 VND"));
        }
        var cancelled=service.create(cart,UUID.randomUUID().toString(),username);
        assertEquals("CANCELLED",service.cancel(cancelled.token()).status());
        assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> service.confirm(cancelled.token()));
        var expired=service.create(cart,UUID.randomUUID().toString(),username);
        jdbc.update("update internal_qr_confirmations set expires_at=created_at - interval '1 hour',created_at=created_at - interval '2 hours' where transaction_code=?", expired.transactionCode());
        assertEquals("EXPIRED",service.view(expired.token()).status());
        assertEquals("EXPIRED",service.confirm(expired.token()).status());
        assertEquals(revenueBefore,jdbc.queryForObject("select coalesce(sum(total),0) from customer_orders where paid_at is not null",Long.class));
    }

    @Autowired OrderService orderService;
    @Autowired StatsService stats;

    @Test void bankQrConfirmRecordsOnceAndStockDeductsOnlyOnComplete() {
        doNothing().when(guard).requireAvailable();
        jdbc.update("update ingredients set bar_quantity=1000,unit_cost=2,stock_blocked=false,material_conversion_pending=false,nearest_expiry_date=null");
        String username="qrtest"+UUID.randomUUID().toString().substring(0,8);
        employees.saveAndFlush(Employee.builder().username(username).fullName("Test").password("unused").role(Employee.Role.CASHIER).build());
        var cart=new CartRequest(CustomerOrder.OrderType.DINE_IN,null,List.of(new OrderItemRequest(8L,1,null,null,null,null)));
        var day=StatsService.today();
        var viewer=new StatsService.Viewer(Employee.Role.MANAGER);
        var before=stats.summary(StatsService.Period.DAY,day,viewer);
        var created=service.create(cart,UUID.randomUUID().toString(),username);
        var pending=stats.summary(StatsService.Period.DAY,day,viewer);
        assertEquals(0,before.recorded().amount().compareTo(pending.recorded().amount()), "unconfirmed QR must not add revenue");
        BigDecimal total=jdbc.queryForObject("select total from customer_orders where id=?",BigDecimal.class,created.orderId());
        BigDecimal barBefore=jdbc.queryForObject("select sum(bar_quantity) from ingredients",BigDecimal.class);
        assertEquals("CONFIRMED_INTERNAL",service.confirmByOrder(created.orderId()).status());
        assertEquals("CONFIRMED_INTERNAL",service.confirmByOrder(created.orderId()).status());
        var after=stats.summary(StatsService.Period.DAY,day,viewer);
        assertEquals(0,pending.recorded().amount().add(total).compareTo(after.recorded().amount()));
        assertEquals(pending.recorded().orderCount()+1,after.recorded().orderCount());
        assertEquals(1,jdbc.queryForObject("select count(*) from order_cost_snapshots where order_id=?",Integer.class,created.orderId()));
        assertEquals(0,barBefore.compareTo(jdbc.queryForObject("select sum(bar_quantity) from ingredients",BigDecimal.class)), "no stock deduction at confirmation");
        assertEquals(0,jdbc.queryForObject("select count(*) from stock_transactions where order_id=?",Integer.class,created.orderId()));
        assertNotNull(service.receipt(created.orderId()));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.cancelByOrder(created.orderId()));
        orderService.updateStatus(created.orderId(),CustomerOrder.Status.PREPARING);
        orderService.updateStatus(created.orderId(),CustomerOrder.Status.COMPLETED);
        orderService.updateStatus(created.orderId(),CustomerOrder.Status.COMPLETED);
        assertEquals(1,jdbc.queryForObject("select count(*) from stock_transactions where order_id=? and type='SALE' and ingredient_id in (select ingredient_id from inventory_order_reservations where order_id=?)",Integer.class,created.orderId(),created.orderId())>0?1:0);
        assertTrue(barBefore.compareTo(jdbc.queryForObject("select sum(bar_quantity) from ingredients",BigDecimal.class))>0);
    }

    @Test void bankQrCancelKeepsHistoryAndBlocksConfirm() {
        doNothing().when(guard).requireAvailable();
        jdbc.update("update ingredients set bar_quantity=1000,unit_cost=2,stock_blocked=false,material_conversion_pending=false,nearest_expiry_date=null");
        String username="qrtest"+UUID.randomUUID().toString().substring(0,8);
        employees.saveAndFlush(Employee.builder().username(username).fullName("Test").password("unused").role(Employee.Role.CASHIER).build());
        var cart=new CartRequest(CustomerOrder.OrderType.DINE_IN,null,List.of(new OrderItemRequest(8L,1,null,null,null,null)));
        var created=service.create(cart,UUID.randomUUID().toString(),username);
        assertEquals("CANCELLED",service.cancelByOrder(created.orderId()).status());
        assertEquals("CANCELLED",service.cancelByOrder(created.orderId()).status());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.confirmByOrder(created.orderId()));
        assertEquals(1,jdbc.queryForObject("select count(*) from internal_qr_confirmations where order_id=? and status='CANCELLED'",Integer.class,created.orderId()));
        assertEquals(0,jdbc.queryForObject("select count(*) from order_cost_snapshots where order_id=?",Integer.class,created.orderId()));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.receipt(created.orderId()));
        assertEquals("CANCELLED",jdbc.queryForObject("select status from internal_qr_confirmations where order_id=?",String.class,created.orderId()));
    }
}
