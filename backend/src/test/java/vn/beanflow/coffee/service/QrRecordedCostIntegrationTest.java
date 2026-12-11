package vn.beanflow.coffee.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.Employee;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow_qr_cost_test_20261120", "app.seed-data=false", "app.startup-upgrade=false", "app.initialize-sizes=false"})
@EnabledIfEnvironmentVariable(named="BEANFLOW_QR_COST_TESTS", matches="true")
@Transactional
class QrRecordedCostIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired StatsService stats;

    @Test void recordedCostsIncludeQrButNotAsPaidRevenue() {
        assertEquals("beanflow_qr_cost_test_20261120", jdbc.queryForObject("select current_database()", String.class));
        var viewer = new StatsService.Viewer(Employee.Role.MANAGER);
        LocalDate day = LocalDate.of(2026, 11, 20);
        var incomplete = stats.summary(StatsService.Period.DAY, day, viewer);
        assertNotNull(incomplete.cost());
        assertNotNull(incomplete.profit());
        assertEquals(1, incomplete.costCoverage().missingOrderCount());
        assertEquals(0, incomplete.costCoverage().completeSales().subtract(incomplete.cost()).compareTo(incomplete.profit()));
        assertEquals(0, new BigDecimal("35000").compareTo(incomplete.costCoverage().missingSales()));
        assertFalse(incomplete.costComplete());
        jdbc.update("update customer_orders set status='CANCELLED' where id=25");
        var result = stats.summary(StatsService.Period.DAY, day, viewer);
        assertNotNull(result.cost());
        assertEquals(0, result.recorded().amount().subtract(result.cost()).compareTo(result.profit()));
        assertTrue(result.recorded().internalQrAmount().compareTo(BigDecimal.ZERO) > 0);
        assertEquals(0, result.current().revenue().compareTo(result.recorded().realRevenue()));
        assertTrue(result.costNote().contains("chưa xác minh"));
    }

    @Test void multipleOrAllMissingCostsDoNotBecomeZeroCostProfit() {
        var viewer = new StatsService.Viewer(Employee.Role.MANAGER);
        LocalDate day = LocalDate.of(2026, 11, 20);
        jdbc.update("update order_cost_estimates set status='INCOMPLETE',total_cost=null where order_id in (select order_id from order_cost_estimates where status='BACKFILLED_ESTIMATED' limit 2)");
        var partial = stats.summary(StatsService.Period.DAY, day, viewer);
        assertTrue(partial.costCoverage().missingOrderCount() >= 3);
        assertEquals(0, partial.costCoverage().completeSales().subtract(partial.cost()).compareTo(partial.profit()));
        jdbc.update("update order_cost_snapshots set complete=false,total_cost=null");
        jdbc.update("update order_cost_estimates set status='INCOMPLETE',total_cost=null");
        var none = stats.summary(StatsService.Period.DAY, day, viewer);
        assertEquals(0, none.costCoverage().completeOrderCount());
        assertNull(none.cost());
        assertNull(none.profit());
    }
}
