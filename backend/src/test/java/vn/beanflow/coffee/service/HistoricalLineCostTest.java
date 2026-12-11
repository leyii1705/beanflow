package vn.beanflow.coffee.service;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;

class HistoricalLineCostTest {
    private static BigDecimal n(String value) { return new BigDecimal(value); }
    @Test void volumeUsesTheOriginalSnapshotPriceInBothDirections() {
        assertEquals(0, n("11250").compareTo(StatsService.historicalLineCost(n("150"), "ml", n("0.150"), "lít", n("75000"))));
        assertEquals(0, n("11250").compareTo(StatsService.historicalLineCost(n("0.150"), "l", n("150"), "ml", n("75"))));
        assertEquals(0, n("0.035").compareTo(StatsService.historicalLineCost(n("0.001"), "ml", n("0.000001"), "l", n("35000"))));
    }
    @Test void rejectsDifferentAmountsAndUnverifiedConversions() {
        assertNull(StatsService.historicalLineCost(n("151"), "ml", n("0.150"), "lít", n("75000")));
        for (String unit : new String[]{"hộp", "hộp (1 lít)", "cái", "g", "kg"})
            assertNull(StatsService.historicalLineCost(n("1000"), "ml", n("1"), unit, n("1")));
        assertNull(StatsService.historicalLineCost(n("1"), "kg", n("1000"), "g", n("1")));
        assertNull(StatsService.historicalLineCost(n("150"), "ml", n("0.150"), "lít", null));
        assertEquals(0, n("6").compareTo(StatsService.historicalLineCost(n("2"), "hộp", n("2"), "hộp", n("3"))));
    }
    @Test void rollbackToOldCodeWouldLoseMatchingForNewLitreSnapshot() {
        BigDecimal oldStockMovement = n("20"), newSnapshot = n("0.020");
        assertFalse("ml".equals("lít") && oldStockMovement.compareTo(newSnapshot) == 0);
        assertEquals(0, n("1000").compareTo(StatsService.historicalLineCost(oldStockMovement, "ml", newSnapshot, "lít", n("50000"))));
    }
}
