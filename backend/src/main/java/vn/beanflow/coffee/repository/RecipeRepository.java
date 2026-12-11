package vn.beanflow.coffee.repository;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import java.util.List;
import java.util.Optional;
import vn.beanflow.coffee.model.Recipe;
public interface RecipeRepository extends JpaRepository<Recipe,Long> {
    boolean existsByProductIdAndVersionAndSizeLabel(Long productId, Integer version, String sizeLabel);

    @Override
    @EntityGraph(attributePaths = {"product", "items", "items.ingredient"})
    Optional<Recipe> findById(Long id);

    @EntityGraph(attributePaths = {"product", "items", "items.ingredient"})
    List<Recipe> findByActiveTrue();

    @EntityGraph(attributePaths = {"product", "items", "items.ingredient"})
    List<Recipe> findByProductIdAndSizeLabelAndActiveTrue(Long productId, String sizeLabel);

    @EntityGraph(attributePaths = {"product", "items", "items.ingredient"})
    List<Recipe> findByProductIdAndSizeLabel(Long productId, String sizeLabel);

    boolean existsByProductIdAndActiveTrue(Long productId);
}
