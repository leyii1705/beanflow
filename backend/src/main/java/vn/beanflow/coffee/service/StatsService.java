package vn.beanflow.coffee.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * NGUỒN SỐ LIỆU DUY NHẤT cho Dashboard, Báo cáo và Trợ lý AI (đọc PostgreSQL, chỉ đọc).
 * Quy tắc: chỉ tính đơn đã thanh toán thành công (paidAt != null), loại đơn cũ đã hủy; mốc thời gian = thời điểm
 * thanh toán theo Asia/Ho_Chi_Minh. Số đơn = số đơn; số món = tổng quantity các dòng. Chi phí = định lượng đã trừ
 * khu pha chế × giá vốn tại thời điểm bán; chỉ tính lợi nhuận khi đủ dữ liệu giá vốn.
 */
@Service
@RequiredArgsConstructor
public class StatsService {
    public static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    public enum Period { DAY, WEEK, MONTH;
        public static Period parse(String raw) {
            if (raw == null || raw.isBlank()) return DAY;
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "week", "tuan", "tuần" -> WEEK;
                case "month", "thang", "tháng" -> MONTH;
                default -> DAY;
            };
        }
    }

    /** Quyền xem: cost/profit chỉ cho quản lý; tồn kho cho quản lý, thu ngân, pha chế. */
    public record Viewer(Employee.Role role) {
        public boolean canSeeCost() { return role == Employee.Role.MANAGER; }
        public boolean canSeeStock() { return role != null; }
        /** Doanh thu/báo cáo: quản lý, thu ngân, phục vụ. Pha chế chỉ thấy phần việc pha chế (kể cả qua Trợ lý AI). */
        public boolean canSeeRevenue() { return role == Employee.Role.MANAGER || role == Employee.Role.CASHIER || role == Employee.Role.SERVER; }
    }

    public record Totals(long orderCount, long itemsSold, BigDecimal revenue, BigDecimal averageOrderValue) {}
    public record SeriesPoint(String label, BigDecimal revenue, long orders) {}
    public record InternalQrTotals(long orderCount, BigDecimal amount) {}
    public record RecordedSales(long orderCount, BigDecimal amount, BigDecimal realRevenue, BigDecimal internalQrAmount, BigDecimal testAmount, long itemsSold) {}
    public record CostCoverage(long totalOrderCount, long completeOrderCount, long missingOrderCount,
                               BigDecimal completeSales, BigDecimal missingSales, List<Long> missingOrderIds) {}
    private record InternalQrEvent(Long orderId, LocalDateTime confirmedAt, BigDecimal amount) {}
    public record ProductStat(String productName, long quantity, BigDecimal revenue) {}
    public record SizeStat(String productName, String size, Integer volumeMl, long quantity, BigDecimal revenue) {}
    public record IngredientUsage(String name, String unit, BigDecimal quantity, BigDecimal cost) {}
    public record StockMovement(String name, String unit, BigDecimal received, BigDecimal transferred) {}
    public record StockItem(Long id, String code, String name, String unit, BigDecimal storage, BigDecimal storageMinimum,
                            BigDecimal bar, BigDecimal barMinimum, boolean storageLow, boolean barLow, String suggestion) {}
    public record Summary(String period, String label, LocalDate from, LocalDate toInclusive, LocalDateTime generatedAt,
                          Totals current, Totals previous, String previousLabel,
                          BigDecimal cost, BigDecimal profit, boolean costComplete, String costNote, long estimatedOrderCount, CostCoverage costCoverage,
                          List<SeriesPoint> series, List<ProductStat> topProducts, List<ProductStat> slowProducts,
                          List<SizeStat> sizes, List<IngredientUsage> ingredientUsage, List<StockItem> stock, List<StockMovement> stockMovements,
                          BigDecimal grossRevenue, BigDecimal refundedAmount,
                          InternalQrTotals internalQr, InternalQrTotals previousInternalQr, List<SeriesPoint> internalQrSeries,
                          RecordedSales recorded, RecordedSales previousRecorded, List<SeriesPoint> recordedSeries) {}

    private final OrderRepository orderRepository;
    private final ProductRepository productRepository;
    private final IngredientRepository ingredientRepository;
    private final StockTransactionRepository transactionRepository;
    private final RefundService refundService;
    private final JdbcTemplate jdbc;
    private final OrderService orderService;

    public static LocalDate today() { return LocalDate.now(ZONE); }

    // Match against the immutable payment-time line; always price using its own
    // quantity and unit cost. Only explicit volume units may cross-convert.
    static BigDecimal historicalLineCost(BigDecimal movementQuantity, String movementUnit,
                                         BigDecimal snapshotQuantity, String snapshotUnit, BigDecimal snapshotUnitCost) {
        if (movementQuantity == null || movementUnit == null || snapshotQuantity == null
                || snapshotUnit == null || snapshotUnitCost == null) return null;
        boolean equal = movementUnit.equals(snapshotUnit) && movementQuantity.compareTo(snapshotQuantity) == 0;
        if (!equal) {
            BigDecimal movementMl = volumeMl(movementQuantity, movementUnit);
            BigDecimal snapshotMl = volumeMl(snapshotQuantity, snapshotUnit);
            equal = movementMl != null && snapshotMl != null && movementMl.compareTo(snapshotMl) == 0;
        }
        return equal ? snapshotQuantity.multiply(snapshotUnitCost) : null;
    }

    private static BigDecimal volumeMl(BigDecimal quantity, String unit) {
        return switch (UnitConverter.normalize(unit)) {
            case "ml" -> quantity;
            case "l", "lit" -> quantity.multiply(BigDecimal.valueOf(1000));
            default -> null;
        };
    }

    public static LocalDate[] range(Period period, LocalDate date) {
        LocalDate start = switch (period) {
            case DAY -> date;
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> date.withDayOfMonth(1);
        };
        LocalDate end = switch (period) {
            case DAY -> start.plusDays(1);
            case WEEK -> start.plusWeeks(1);
            case MONTH -> start.plusMonths(1);
        };
        return new LocalDate[]{start, end};
    }

    public static String label(Period period, LocalDate start, LocalDate endExclusive) {
        return switch (period) {
            case DAY -> "Ngày " + start.format(DMY);
            case WEEK -> "Tuần " + start.format(DMY) + " – " + endExclusive.minusDays(1).format(DMY);
            case MONTH -> "Tháng " + start.format(DateTimeFormatter.ofPattern("MM/yyyy"));
        };
    }

    @Transactional(readOnly = true)
    public Summary summary(Period period, LocalDate date, Viewer viewer) {
        LocalDate[] r = range(period, date == null ? today() : date);
        LocalDate prevStart = switch (period) {
            case DAY -> r[0].minusDays(1);
            case WEEK -> r[0].minusWeeks(1);
            case MONTH -> r[0].minusMonths(1);
        };
        List<CustomerOrder> orders = orderRepository.findPaidBetween(r[0].atStartOfDay(), r[1].atStartOfDay());
        List<CustomerOrder> previousOrders = orderRepository.findPaidBetween(prevStart.atStartOfDay(), r[0].atStartOfDay());
        List<RefundService.Refund> refunds = refundService.between(r[0].atStartOfDay(),r[1].atStartOfDay());
        List<RefundService.Refund> previousRefunds = refundService.between(prevStart.atStartOfDay(),r[0].atStartOfDay());
        List<InternalQrEvent> qrEvents = internalQrBetween(r[0].atStartOfDay(), r[1].atStartOfDay());
        List<InternalQrEvent> previousQrEvents = internalQrBetween(prevStart.atStartOfDay(), r[0].atStartOfDay());

        // Món bán chạy / chậm (gộp theo món), và theo từng size.
        Map<String, long[]> qty = new LinkedHashMap<>();
        Map<String, BigDecimal> rev = new HashMap<>();
        Map<String, SizeStat> sizeMap = new LinkedHashMap<>();
        for (CustomerOrder o : orders) for (OrderItem i : o.getItems()) {
            String name = i.displayName();
            BigDecimal line = i.getUnitPrice().multiply(BigDecimal.valueOf(i.getQuantity()));
            qty.computeIfAbsent(name, k -> new long[1])[0] += i.getQuantity();
            rev.merge(name, line, BigDecimal::add);
            if (i.getSizeLabel() != null) {
                String key = name + "|" + i.getSizeLabel() + "|" + i.getVolumeMl();
                SizeStat old = sizeMap.get(key);
                sizeMap.put(key, new SizeStat(name, i.getSizeLabel(), i.getVolumeMl(),
                        (old == null ? 0 : old.quantity()) + i.getQuantity(),
                        (old == null ? BigDecimal.ZERO : old.revenue()).add(line)));
            }
        }
        for (Product p : productRepository.findByActiveTrueOrderByCategoryAscNameAsc()) qty.putIfAbsent(p.getName(), new long[1]);
        List<ProductStat> products = qty.entrySet().stream()
                .map(e -> new ProductStat(e.getKey(), e.getValue()[0], rev.getOrDefault(e.getKey(), BigDecimal.ZERO)))
                .toList();
        List<ProductStat> top = products.stream().filter(p -> p.quantity() > 0)
                .sorted(Comparator.comparingLong(ProductStat::quantity).reversed().thenComparing(ProductStat::productName)).limit(10).toList();
        List<ProductStat> slow = products.stream()
                .sorted(Comparator.comparingLong(ProductStat::quantity).thenComparing(ProductStat::productName)).limit(5).toList();
        List<SizeStat> sizes = sizeMap.values().stream()
                .sorted(Comparator.comparing(SizeStat::productName).thenComparing(s -> List.of("S", "M", "L").indexOf(s.size()))).toList();

        // Nguyên liệu tiêu thụ & chi phí (từ giao dịch SALE của chính các đơn trong kỳ).
        Set<Long> ids = orders.stream().map(CustomerOrder::getId).collect(Collectors.toSet());
        qrEvents.forEach(event -> ids.add(event.orderId()));
        List<StockTransaction> sales = ids.isEmpty() ? List.of() : transactionRepository.findByTypeAndOrderIdIn(StockTransaction.Type.SALE, ids);
        Map<String, IngredientUsage> usage = new LinkedHashMap<>();
        BigDecimal knownCost = BigDecimal.ZERO;
        for (StockTransaction t : sales) {
            String unit=t.getUnitSnapshot()==null?t.getIngredient().getUnit():t.getUnitSnapshot();
            var snapshotLines = jdbc.queryForList("select quantity,unit_cost,unit_snapshot from order_cost_snapshot_items where order_id=? and ingredient_id=?", t.getOrderId(), t.getIngredient().getId());
            BigDecimal c = null;
            if (!snapshotLines.isEmpty()) {
                var line = snapshotLines.get(0);
                c = historicalLineCost(t.getQuantity(), unit, (BigDecimal) line.get("quantity"),
                        (String) line.get("unit_snapshot"), (BigDecimal) line.get("unit_cost"));
            }
            if (c == null) {
                var estimatedLines = jdbc.queryForList("select quantity,unit_cost,unit_snapshot from order_cost_estimate_items where stock_transaction_id=? and order_id=? and not exists (select 1 from order_cost_snapshots s where s.order_id=order_cost_estimate_items.order_id and s.complete)", t.getId(), t.getOrderId());
                if (!estimatedLines.isEmpty()) {
                    var line = estimatedLines.get(0);
                    c = historicalLineCost(t.getQuantity(), unit, (BigDecimal) line.get("quantity"),
                            (String) line.get("unit_snapshot"), (BigDecimal) line.get("unit_cost"));
                }
            }
            String key=t.getIngredient().getId()+"|"+unit;
            IngredientUsage old = usage.get(key);
            BigDecimal q = (old == null ? BigDecimal.ZERO : old.quantity()).add(t.getQuantity());
            BigDecimal cost = old != null && old.cost() == null || c == null ? null : (old == null ? BigDecimal.ZERO : old.cost()).add(c);
            usage.put(key, new IngredientUsage(t.getIngredient().getName(), unit, q, cost));
        }
        // Only snapshots taken at payment are authoritative. SALE rows can contain later prices.
        long missingSnapshots = 0;
        long incompleteSnapshots = 0;
        long estimatedOrders = 0;
        Set<Long> completeIds = new HashSet<>();
        Set<String> missingIngredients = new TreeSet<>();
        for (Long id : ids) {
            var snapshots = jdbc.queryForList("select complete,total_cost from order_cost_snapshots where order_id=?", id);
            var snapshot = snapshots.isEmpty() ? null : snapshots.get(0);
            if (snapshot != null && Boolean.TRUE.equals(snapshot.get("complete"))) {
                knownCost = knownCost.add((BigDecimal) snapshot.get("total_cost"));
                completeIds.add(id);
            } else {
                var estimates = jdbc.queryForList("select status,total_cost from order_cost_estimates where order_id=?", id);
                if (!estimates.isEmpty() && "BACKFILLED_ESTIMATED".equals(estimates.get(0).get("status"))) {
                    knownCost = knownCost.add((BigDecimal) estimates.get(0).get("total_cost"));
                    completeIds.add(id);
                    estimatedOrders++;
                    continue;
                }
                if (!estimates.isEmpty() && "INCOMPLETE".equals(estimates.get(0).get("status"))) {
                    incompleteSnapshots++;
                    missingIngredients.addAll(jdbc.queryForList(
                            "select ingredient_name from order_cost_estimate_items where order_id=? and unit_cost is null",
                            String.class, id));
                    continue;
                }
                if (snapshot == null) { missingSnapshots++; continue; }
                incompleteSnapshots++;
                missingIngredients.addAll(jdbc.queryForList(
                        "select ingredient_name from order_cost_snapshot_items where order_id=? and unit_cost is null",
                        String.class, id));
            }
        }
        boolean costComplete = missingSnapshots == 0 && incompleteSnapshots == 0;
        String costNote = costComplete ? (estimatedOrders > 0 ? "Bao gồm " + estimatedOrders + " đơn có giá vốn hồi tố ước tính; giá vốn có thể bao gồm giả định." : "Giá vốn định mức có thể sử dụng giá giả định.")
                : (missingIngredients.isEmpty() ? "" : "Chưa đủ giá vốn tại thời điểm bán: " + String.join(", ", missingIngredients) + ". ")
                + (incompleteSnapshots > 0 && missingIngredients.isEmpty() ? "Có snapshot chưa đầy đủ. " : "")
                + (missingSnapshots > 0 ? missingSnapshots + " đơn lịch sử không có snapshot giá vốn tại thời điểm bán. " : "")
                + "Chỉ tính chi phí và lợi nhuận trên nhóm đơn đủ dữ liệu.";
        Totals gross = totals(orders);
        BigDecimal refundedAmount = refunds.stream().map(RefundService.Refund::amount).reduce(BigDecimal.ZERO,BigDecimal::add);
        Totals current = netTotals(orders, refunds);
        BigDecimal cost = null, profit = null;
        Map<Long, BigDecimal> orderAmounts = new HashMap<>();
        orders.forEach(order -> orderAmounts.put(order.getId(), order.getTotal()));
        qrEvents.forEach(event -> orderAmounts.put(event.orderId(), event.amount()));
        refunds.stream().filter(refund -> orderAmounts.containsKey(refund.orderId()))
                .forEach(refund -> orderAmounts.merge(refund.orderId(), refund.amount().negate(), BigDecimal::add));
        BigDecimal completeSales = completeIds.stream().map(orderAmounts::get).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal missingSales = ids.stream().filter(id -> !completeIds.contains(id)).map(orderAmounts::get).reduce(BigDecimal.ZERO, BigDecimal::add);
        CostCoverage coverage = new CostCoverage(ids.size(), completeIds.size(), ids.size() - completeIds.size(), completeSales, missingSales,
                ids.stream().filter(id -> !completeIds.contains(id)).sorted().toList());
        if (viewer.canSeeCost() && !completeIds.isEmpty()) {
            cost = knownCost.setScale(0, RoundingMode.HALF_UP);
            // Net revenue also includes refunds made in this period for earlier orders.
            // Do not mix those refunds with costs of a different set of orders.
            if (refunds.stream().allMatch(refund -> ids.contains(refund.orderId()))) {
                profit = completeSales.subtract(knownCost).setScale(0, RoundingMode.HALF_UP);
            } else {
                costNote = "Có hoàn tiền của đơn ngoài kỳ; chưa thể đối chiếu lợi nhuận theo cùng tập đơn.";
            }
        }
        if (!qrEvents.isEmpty()) costNote += " Bao gồm QR xác nhận nội bộ, chưa xác minh tiền vào ngân hàng; lợi nhuận là ước tính theo giá trị ghi nhận.";
        List<IngredientUsage> usageList = usage.values().stream()
                .map(u -> viewer.canSeeCost() ? u : new IngredientUsage(u.name(), u.unit(), u.quantity(), null)).toList();

        Totals previous = netTotals(previousOrders,previousRefunds);
        BigDecimal testAmount = orders.stream().filter(o -> o.getPaymentMethod() == CustomerOrder.PaymentMethod.VNPAY_SIMULATED).map(CustomerOrder::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal previousTestAmount = previousOrders.stream().filter(o -> o.getPaymentMethod() == CustomerOrder.PaymentMethod.VNPAY_SIMULATED).map(CustomerOrder::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        InternalQrTotals qr = internalQrTotals(qrEvents), previousQr = internalQrTotals(previousQrEvents);
        List<SeriesPoint> realSeries=series(period,r[0],r[1],orders,refunds);
        List<SeriesPoint> qrSeries=internalQrSeries(period,r[0],r[1],qrEvents);
        List<SeriesPoint> recordedSeries=new ArrayList<>();
        for (int i=0;i<realSeries.size();i++) {
            SeriesPoint real=realSeries.get(i), internal=qrSeries.get(i);
            recordedSeries.add(new SeriesPoint(real.label(),real.revenue().add(internal.revenue()),real.orders()+internal.orders()));
        }
        return new Summary(period.name(), label(period, r[0], r[1]), r[0], r[1].minusDays(1), LocalDateTime.now(ZONE),
                current, previous, label(period, prevStart, r[0]),
                cost, profit, viewer.canSeeCost() && costComplete,
                viewer.canSeeCost() ? costNote : "Chỉ quản lý được xem chi phí và lợi nhuận.", viewer.canSeeCost() ? estimatedOrders : 0, viewer.canSeeCost() ? coverage : null,
                realSeries, top, slow, sizes, usageList,
                viewer.canSeeStock() ? stock() : null, viewer.canSeeStock() ? movements(r[0], r[1]) : null,
                gross.revenue(),refundedAmount, qr, previousQr, qrSeries,
                new RecordedSales(current.orderCount()+qr.orderCount(),current.revenue().add(qr.amount()),current.revenue().subtract(testAmount),qr.amount(),testAmount,current.itemsSold()+qrItemCount(qrEvents)),
                new RecordedSales(previous.orderCount()+previousQr.orderCount(),previous.revenue().add(previousQr.amount()),previous.revenue().subtract(previousTestAmount),previousQr.amount(),previousTestAmount,previous.itemsSold()+qrItemCount(previousQrEvents)),recordedSeries);
    }

    /** A QR acknowledgement is an internal value, never a bank receipt or real revenue. */
    private List<InternalQrEvent> internalQrBetween(LocalDateTime start, LocalDateTime end) {
        return jdbc.query("select order_id, confirmed_at, amount from (" +
                "select distinct on (q.order_id) q.order_id, q.confirmed_at, q.amount " +
                "from internal_qr_confirmations q join customer_orders o on o.id=q.order_id " +
                "where q.status='CONFIRMED_INTERNAL' and q.confirmed_at is not null " +
                "and o.status <> 'CANCELLED' and o.paid_at is null " +
                "order by q.order_id, q.confirmed_at, q.id) confirmed " +
                "where confirmed_at >= ? and confirmed_at < ?", (rs, row) ->
                new InternalQrEvent(rs.getLong("order_id"), rs.getObject("confirmed_at", LocalDateTime.class), rs.getBigDecimal("amount")), start, end);
    }

    /** Tổng số món/ly của các đơn QR đã xác nhận nội bộ trong kỳ. */
    private long qrItemCount(List<InternalQrEvent> events) {
        if (events.isEmpty()) return 0;
        String marks = String.join(",", java.util.Collections.nCopies(events.size(), "?"));
        Long n = jdbc.queryForObject("select coalesce(sum(quantity),0) from order_items where order_id in (" + marks + ")", Long.class,
                events.stream().map(InternalQrEvent::orderId).toArray());
        return n == null ? 0 : n;
    }

    private static InternalQrTotals internalQrTotals(List<InternalQrEvent> events) {
        return new InternalQrTotals(events.size(), events.stream().map(InternalQrEvent::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private static List<SeriesPoint> internalQrSeries(Period period, LocalDate start, LocalDate end, List<InternalQrEvent> events) {
        Map<String, BigDecimal> amounts = new LinkedHashMap<>();
        Map<String, Long> counts = new HashMap<>();
        if (period == Period.DAY) for (int h = 0; h < 24; h++) amounts.put(String.format("%02d:00", h), BigDecimal.ZERO);
        else for (LocalDate d = start; d.isBefore(end); d = d.plusDays(1)) amounts.put(d.format(DateTimeFormatter.ofPattern("dd/MM")), BigDecimal.ZERO);
        for (InternalQrEvent event : events) {
            String key = period == Period.DAY ? String.format("%02d:00", event.confirmedAt().getHour())
                    : event.confirmedAt().toLocalDate().format(DateTimeFormatter.ofPattern("dd/MM"));
            amounts.merge(key, event.amount(), BigDecimal::add);
            counts.merge(key, 1L, Long::sum);
        }
        return amounts.entrySet().stream().map(e -> new SeriesPoint(e.getKey(), e.getValue(), counts.getOrDefault(e.getKey(), 0L))).toList();
    }

    @Transactional(readOnly = true)
    public List<StockItem> stock() {
        Map<Long, BigDecimal> reserved = orderService.reservedByOpenOrders();
        return ingredientRepository.findAll().stream().filter(Ingredient::isActive).sorted(Comparator.comparing(Ingredient::getName)).map(i -> {
            BigDecimal bar = i.getBarQuantity();
            BigDecimal barMin = i.getBarMinimumQuantity();
            boolean storageLow = i.getQuantity().compareTo(i.getMinimumQuantity()) <= 0;
            BigDecimal available = bar == null ? null : bar.subtract(reserved.getOrDefault(i.getId(), BigDecimal.ZERO));
            boolean barLow = available != null && barMin != null && available.compareTo(barMin) <= 0;
            String suggestion = barLow && i.getQuantity().signum() > 0 ? "Xuất thêm từ kho lưu trữ sang khu pha chế"
                    : barLow ? "Khu pha chế sắp hết và kho lưu trữ đã hết: cần nhập kho rồi xuất sang khu pha chế"
                    : storageLow ? "Nhập thêm vào kho lưu trữ" : null;
            if (barLow && storageLow && i.getQuantity().signum() > 0) suggestion += "; đồng thời nhập thêm vào kho lưu trữ";
            if (bar == null) suggestion = "Khu pha chế chưa có nguyên liệu này; hãy Xuất kho sang khu pha chế";
            return new StockItem(i.getId(), i.getCode(), i.getName(), i.getUnit(), i.getQuantity(), i.getMinimumQuantity(),
                    bar, barMin, storageLow, barLow, suggestion);
        }).toList();
    }

    private List<StockMovement> movements(LocalDate from, LocalDate to) {
        Map<String, StockMovement> result = new LinkedHashMap<>();
        for (StockTransaction t : transactionRepository.findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(from.atStartOfDay(), to.atStartOfDay())) {
            if (t.getType() == StockTransaction.Type.SALE) continue;
            Ingredient i = t.getIngredient();
            String unit=t.getUnitSnapshot()==null?i.getUnit():t.getUnitSnapshot();
            String key=i.getId()+"|"+unit;
            StockMovement old = result.getOrDefault(key, new StockMovement(i.getName(), unit, BigDecimal.ZERO, BigDecimal.ZERO));
            result.put(key, new StockMovement(i.getName(), unit,
                    old.received().add(t.getType() == StockTransaction.Type.IN ? t.getQuantity() : BigDecimal.ZERO),
                    old.transferred().add(t.getType() == StockTransaction.Type.OUT ? t.getQuantity() : BigDecimal.ZERO)));
        }
        return result.values().stream().sorted(Comparator.comparing(StockMovement::name)).toList();
    }

    private static Totals totals(List<CustomerOrder> orders) {
        long count = orders.size();
        long items = orders.stream().flatMap(o -> o.getItems().stream()).mapToLong(OrderItem::getQuantity).sum();
        BigDecimal revenue = orders.stream().map(CustomerOrder::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal avg = count == 0 ? BigDecimal.ZERO : revenue.divide(BigDecimal.valueOf(count), 0, RoundingMode.HALF_UP);
        return new Totals(count, items, revenue, avg);
    }

    private static Totals netTotals(List<CustomerOrder> orders,List<RefundService.Refund> refunds) {
        Totals gross=totals(orders);
        BigDecimal net=gross.revenue().subtract(refunds.stream().map(RefundService.Refund::amount).reduce(BigDecimal.ZERO,BigDecimal::add));
        return new Totals(gross.orderCount(),gross.itemsSold(),net,gross.orderCount()==0?BigDecimal.ZERO:net.divide(BigDecimal.valueOf(gross.orderCount()),0,RoundingMode.HALF_UP));
    }

    private static List<SeriesPoint> series(Period period, LocalDate start, LocalDate end, List<CustomerOrder> orders,List<RefundService.Refund> refunds) {
        Map<String, BigDecimal> revenue = new LinkedHashMap<>();
        Map<String, Long> count = new HashMap<>();
        if (period == Period.DAY) for (int h = 0; h < 24; h++) revenue.put(String.format("%02d:00", h), BigDecimal.ZERO);
        else for (LocalDate d = start; d.isBefore(end); d = d.plusDays(1)) revenue.put(d.format(DateTimeFormatter.ofPattern("dd/MM")), BigDecimal.ZERO);
        for (CustomerOrder o : orders) {
            String key = period == Period.DAY ? String.format("%02d:00", o.getPaidAt().getHour())
                    : o.getPaidAt().toLocalDate().format(DateTimeFormatter.ofPattern("dd/MM"));
            revenue.merge(key, o.getTotal(), BigDecimal::add);
            count.merge(key, 1L, Long::sum);
        }
        for (RefundService.Refund refund:refunds) {
            String key=period==Period.DAY?String.format("%02d:00",refund.refundedAt().getHour()):refund.refundedAt().toLocalDate().format(DateTimeFormatter.ofPattern("dd/MM"));
            revenue.merge(key,refund.amount().negate(),BigDecimal::add);
        }
        return revenue.entrySet().stream().map(e -> new SeriesPoint(e.getKey(), e.getValue(), count.getOrDefault(e.getKey(), 0L))).toList();
    }
}
