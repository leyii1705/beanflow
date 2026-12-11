package vn.beanflow.coffee.model;
import jakarta.persistence.*;
import jakarta.validation.constraints.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.*;
import java.util.*;

/**
 * Công thức pha chế cho một món + size (mỗi cặp chỉ có một công thức đang áp dụng).
 * Cột version/active được giữ để tương thích dữ liệu cũ; không còn quản lý phiên bản/lịch sử.
 */
@Entity @Table(name="recipes",uniqueConstraints=@UniqueConstraint(columnNames={"product_id","size_label","version"}))
@Getter @Setter public class Recipe {
@Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
@ManyToOne(optional=false) private Product product;
@JsonIgnore @NotNull @Min(1) private Integer version=1;
private String sizeLabel="DEFAULT";
/** Proposed syrup dosage remains visible until the shop manager validates the actual flavour. */
@Column(length=500) private String proposalNote;
private boolean active=false;
@OneToMany(mappedBy="recipe",cascade=CascadeType.ALL,orphanRemoval=true) private List<RecipeItem> items=new ArrayList<>();
}
