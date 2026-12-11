package vn.beanflow.coffee.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vn.beanflow.coffee.model.StockTransaction;
import java.util.List;

public interface StockTransactionRepository extends JpaRepository<StockTransaction, Long> {
    List<StockTransaction> findByIngredientIdOrderByCreatedAtDesc(Long ingredientId);
    List<StockTransaction> findByTypeIn(java.util.Collection<StockTransaction.Type> types);
    List<StockTransaction> findByCreatedAtGreaterThanEqualAndCreatedAtLessThan(java.time.LocalDateTime from, java.time.LocalDateTime to);
    boolean existsByTypeAndOrderId(StockTransaction.Type type, Long orderId);
    List<StockTransaction> findByTypeAndOrderIdIn(StockTransaction.Type type, java.util.Collection<Long> orderIds);
    List<StockTransaction> findTop300ByTypeInOrderByCreatedAtDesc(java.util.Collection<StockTransaction.Type> types);
    @org.springframework.data.jpa.repository.Query("select t.ingredient.id, t.type, sum(t.quantity) from StockTransaction t " +
            "where t.type in (vn.beanflow.coffee.model.StockTransaction.Type.OUT, vn.beanflow.coffee.model.StockTransaction.Type.SALE) " +
            "group by t.ingredient.id, t.type")
    List<Object[]> sumBarMovements();
}
