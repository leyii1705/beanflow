package vn.beanflow.coffee.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import vn.beanflow.coffee.model.CustomerOrder;
import java.time.LocalDateTime;
import java.util.List;

public interface OrderRepository extends JpaRepository<CustomerOrder, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select o from CustomerOrder o where o.id = :id") Optional<CustomerOrder> lockById(Long id);
    List<CustomerOrder> findAllByOrderByCreatedAtDesc();
    Optional<CustomerOrder> findByIdempotencyKey(String idempotencyKey);

    /** Quy tắc thống kê duy nhất: đơn đã thanh toán thành công, không tính đơn cũ đã hủy; theo thời điểm thanh toán. */
    @Query("select distinct o from CustomerOrder o left join fetch o.items i left join fetch i.product " +
           "where o.paidAt is not null and o.status <> vn.beanflow.coffee.model.CustomerOrder.Status.CANCELLED " +
           "and o.paidAt >= :start and o.paidAt < :end")
    List<CustomerOrder> findPaidBetween(LocalDateTime start, LocalDateTime end);

    /** Đơn đã thanh toán, đang chờ/đang pha chế, CHƯA trừ nguyên liệu (stock_deducted = false) → giữ chỗ nguyên liệu. */
    @Query("select distinct o from CustomerOrder o left join fetch o.items i left join fetch i.product " +
           "where o.paidAt is not null and o.stockDeducted = false and o.status in " +
           "(vn.beanflow.coffee.model.CustomerOrder.Status.PENDING, vn.beanflow.coffee.model.CustomerOrder.Status.PREPARING)")
    List<CustomerOrder> findOpenUndeducted();

    List<CustomerOrder> findByIdIn(java.util.Collection<Long> ids);
}
