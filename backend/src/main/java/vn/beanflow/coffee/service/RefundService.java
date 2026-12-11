package vn.beanflow.coffee.service;

import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.repository.OrderRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** Accounting for an actual, manager-confirmed refund; does not transfer money or return stock. */
@Service
@RequiredArgsConstructor
public class RefundService {
 private final JdbcTemplate jdbc;
 private final OrderRepository orders;
 private final DatabaseSafety safety;
 public record Refund(long id,long orderId,BigDecimal amount,String idempotencyKey,String reason,String actor,LocalDateTime refundedAt) {}
 private org.springframework.jdbc.core.RowMapper<Refund> mapper(){return (rs,row)->new Refund(rs.getLong("id"),rs.getLong("order_id"),rs.getBigDecimal("amount"),rs.getString("idempotency_key"),rs.getString("reason"),rs.getString("actor"),rs.getObject("refunded_at",LocalDateTime.class));}
 @Transactional
 public Refund record(long orderId,BigDecimal amount,String key,String reason,String actor){
  if(amount==null || amount.signum()<=0 || amount.stripTrailingZeros().scale()>2 || key==null || key.isBlank() || reason==null || reason.isBlank())
   throw new IllegalArgumentException("Cần số tiền hoàn dương, mã chống trùng và lý do hoàn tiền thực tế");
  String normalized=key.trim();
  safety.lockPaymentKey("refund:"+normalized);
  List<Refund> existing=jdbc.query("select * from payment_refunds where idempotency_key=?",mapper(),normalized);
  if(!existing.isEmpty()){
   Refund old=existing.get(0);
   if(old.orderId()!=orderId || old.amount().compareTo(amount)!=0 || !old.reason().equals(reason.trim()))
    throw new IllegalArgumentException("Mã hoàn tiền đã dùng cho nội dung khác");
   return old;
  }
  var order=orders.lockById(orderId).orElseThrow(()->new EntityNotFoundException("Không tìm thấy đơn hàng"));
  if(order.getPaymentMethod()==vn.beanflow.coffee.model.CustomerOrder.PaymentMethod.VNPAY_SIMULATED)
   throw new IllegalStateException("Đơn thử nghiệm không có tiền thực, không ghi nhận hoàn tiền");
  if(order.getPaidAt()==null || order.getStatus()==vn.beanflow.coffee.model.CustomerOrder.Status.CANCELLED)
   throw new IllegalStateException("Chỉ ghi nhận hoàn tiền cho đơn đã thanh toán hợp lệ");
  BigDecimal refunded=jdbc.queryForObject("select coalesce(sum(amount),0) from payment_refunds where order_id=?",BigDecimal.class,orderId);
  if(refunded.add(amount).compareTo(order.getTotal())>0)throw new IllegalArgumentException("Tổng hoàn tiền vượt số tiền đã thu của đơn");
  return jdbc.queryForObject("insert into payment_refunds(order_id,amount,idempotency_key,reason,actor,refunded_at) values (?,?,?,?,?,?) returning *",
   mapper(),orderId,amount,normalized,reason.trim(),actor,LocalDateTime.now(StatsService.ZONE));
 }
 @Transactional(readOnly=true)
 public List<Refund> between(LocalDateTime start,LocalDateTime end){return jdbc.query("select * from payment_refunds where refunded_at>=? and refunded_at<? order by refunded_at,id",mapper(),start,end);}
}
