package vn.beanflow.coffee.repository;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.beanflow.coffee.model.RecipeItem;
public interface RecipeItemRepository extends JpaRepository<RecipeItem,Long> {}
