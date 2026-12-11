package vn.beanflow.coffee.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.beanflow.coffee.model.Ingredient;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.LinkedHashMap;

/** Transaction-scoped guards; never infer unknown historical balances. */
@Service
@RequiredArgsConstructor
public class DatabaseSafety {
    private final JdbcTemplate jdbc;
    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    public void refreshLockedIngredient(Ingredient ingredient) {
        // Recipes may have loaded this entity before waiting on its row lock.
        // Refresh after acquiring the lock so deduction uses the committed balance.
        entityManager.refresh(ingredient);
    }

    public void lockPaymentKey(String key) {
        jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, key);
    }

    public boolean hasInternalConfirmation(Long orderId) {
        return orderId != null && Boolean.TRUE.equals(jdbc.queryForObject(
            "select exists(select 1 from internal_qr_confirmations where order_id=? and status='CONFIRMED_INTERNAL')", Boolean.class, orderId));
    }

    /** QR orders whose receipt of money was confirmed internally and that are not yet completed or deducted. */
    public java.util.List<Long> openInternalConfirmedOrderIds() {
        return jdbc.queryForList("select o.id from customer_orders o where o.paid_at is null and o.stock_deducted = false " +
                "and o.status in ('PENDING','PREPARING') and exists (select 1 from internal_qr_confirmations q where q.order_id=o.id and q.status='CONFIRMED_INTERNAL')", Long.class);
    }

    public String qrPaymentStatus(Long orderId) {
        if (orderId == null) return null;
        return jdbc.query("select status from internal_qr_confirmations where order_id=? order by id desc limit 1",
                rs -> rs.next() ? rs.getString(1) : null, orderId);
    }

    public LocalDateTime internalConfirmedAt(Long orderId) {
        if (orderId == null) return null;
        return jdbc.query("select confirmed_at from internal_qr_confirmations where order_id=? and status='CONFIRMED_INTERNAL' and confirmed_at is not null order by confirmed_at, id limit 1",
                rs -> rs.next() ? rs.getObject(1, LocalDateTime.class) : null, orderId);
    }

    public void saveReservation(Long orderId, Map<Long, BigDecimal> required) {
        required.forEach((id, quantity) -> jdbc.update("insert into inventory_order_reservations(order_id,ingredient_id,quantity) values (?,?,?)", orderId, id, quantity));
    }

    /** Called while the order and ingredient rows are locked, in the checkout transaction. */
    public void saveOrderCostSnapshot(vn.beanflow.coffee.model.CustomerOrder order,
                                      Map<Long, BigDecimal> required, List<Ingredient> locked, boolean coverageComplete) {
        LocalDateTime capturedAt = order.getPaidAt();
        if (capturedAt == null) {
            List<java.sql.Timestamp> confirmed = jdbc.queryForList(
                    "select confirmed_at from internal_qr_confirmations where order_id=? and status='CONFIRMED_INTERNAL' and confirmed_at is not null order by confirmed_at limit 1",
                    java.sql.Timestamp.class, order.getId());
            if (confirmed.isEmpty()) return;
            capturedAt = confirmed.get(0).toLocalDateTime();
        }
        BigDecimal total = BigDecimal.ZERO;
        boolean complete = coverageComplete;
        for (Ingredient ingredient : locked) {
            if (ingredient.getUnitCost() == null) complete = false;
            else total = total.add(required.get(ingredient.getId()).multiply(ingredient.getUnitCost()));
        }
        jdbc.update("insert into order_cost_snapshots(order_id,captured_at,complete,total_cost) values (?,?,?,?)",
                order.getId(), capturedAt, complete, complete ? total : null);
        for (Ingredient ingredient : locked) {
            jdbc.update("insert into order_cost_snapshot_items(order_id,ingredient_id,ingredient_name,unit_snapshot,quantity,unit_cost) values (?,?,?,?,?,?)",
                    order.getId(), ingredient.getId(), ingredient.getName(), ingredient.getUnit(),
                    required.get(ingredient.getId()), ingredient.getUnitCost());
        }
    }

    public Map<Long, BigDecimal> reservation(Long orderId) {
        Map<Long, BigDecimal> result = new LinkedHashMap<>();
        jdbc.query("select ingredient_id,quantity from inventory_order_reservations where order_id=? order by ingredient_id",
                rs -> { result.put(rs.getLong(1), rs.getBigDecimal(2)); }, orderId);
        return result;
    }

    public void requireUsable(Ingredient ingredient) { requireAvailable(ingredient,BigDecimal.ZERO,true); }

    public void requireAvailable(Ingredient ingredient,BigDecimal needed,boolean atBar) {
        if(ingredient.isMaterialConversionPending())
            throw new IllegalStateException(ingredient.getName()+": chưa xác nhận chuyển đổi vật chất; tồn "+ingredient.getUnit()+" cũ không được coi là syrup ml");
        if(ingredient.isStockBlocked())
            throw new IllegalStateException("Nguyên liệu "+ingredient.getName()+" đang bị khóa chất lượng: "+ingredient.getStockBlockReason());
        if(ingredient.getNearestExpiryDate()!=null && ingredient.getNearestExpiryDate().isBefore(StatsService.today()))
            throw new IllegalStateException("Nguyên liệu "+ingredient.getName()+" đã hết hạn tổng ("+ingredient.getNearestExpiryDate()+"); cần kiểm kê/xử lý hàng hết hạn, không sửa ngày để tiếp tục dùng");
    }

    public void transferToBar(Ingredient ingredient,BigDecimal quantity) {
        requireAvailable(ingredient,quantity,false);
        // A first documented transfer establishes bar stock at zero plus the transfer.
    }
    public void consumeBar(Ingredient ingredient,BigDecimal quantity) { requireAvailable(ingredient,quantity,true); requireKnownBar(ingredient); }
    public void receive(Ingredient ingredient,BigDecimal quantity,LocalDate expiry,String supplier) {
        if(ingredient.isMaterialConversionPending())throw new IllegalStateException("Cần xác nhận chuyển đổi vật chất của "+ingredient.getName()+" trước khi nhập");
        if(expiry!=null && expiry.isBefore(StatsService.today()))throw new IllegalArgumentException("Không nhập nguyên liệu đã hết hạn vào tồn khả dụng");
        // Aggregate expiry is conservative: receiving newer stock never clears an older expired balance.
        BigDecimal total=ingredient.getQuantity().add(ingredient.getBarQuantity()==null?BigDecimal.ZERO:ingredient.getBarQuantity());
        if(expiry!=null && ingredient.getBarQuantity()!=null && total.signum()==0)ingredient.setNearestExpiryDate(expiry);
    }
    public static void requireKnownBar(Ingredient ingredient) {
        if (ingredient.getBarQuantity() == null)
            throw new IllegalStateException("Chưa thiết lập tồn khu pha chế: " + ingredient.getName() + ". Quản lý cần xác nhận tổng tồn pha chế; không tự điền số 0.");
    }
}
