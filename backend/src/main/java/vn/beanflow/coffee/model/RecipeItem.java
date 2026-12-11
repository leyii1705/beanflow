package vn.beanflow.coffee.model;
import jakarta.persistence.*;
import jakarta.validation.constraints.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
@Entity @Table(name="recipe_items") @Getter @Setter public class RecipeItem {
@Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
@ManyToOne(optional=false) @JsonIgnore private Recipe recipe;
@ManyToOne(optional=false) private Ingredient ingredient;
@NotNull @DecimalMin("0.001") @Column(precision=14,scale=3) private BigDecimal quantity;
@NotBlank private String unit;
}
