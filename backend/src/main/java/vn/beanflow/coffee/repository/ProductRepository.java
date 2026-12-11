package vn.beanflow.coffee.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import vn.beanflow.coffee.model.Product;
import java.util.List;

public interface ProductRepository extends JpaRepository<Product, Long> {
    List<Product> findByActiveTrueOrderByCategoryAscNameAsc();
}
