package vn.beanflow.coffee.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/product-categories")
@RequiredArgsConstructor
public class ProductCategoryController {
    private final JdbcTemplate jdbc;
    public record Category(long id, String name, String kind) {}
    public record Input(@NotBlank @Size(max=100) String name, @NotBlank @Pattern(regexp="DRINK|FOOD") String kind) {}
    private String clean(String name) { return name.strip().replaceAll("(?U)\\s+", " "); }
    private void lock() { jdbc.execute("select pg_advisory_xact_lock(73248129)"); }
    private Category find(long id) {
        return jdbc.query("select id,name,kind from product_categories where id=?", (rs,n)->new Category(rs.getLong(1),rs.getString(2),rs.getString(3)), id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy danh mục"));
    }
    @GetMapping public List<Category> list() {
        return jdbc.query("select id,name,kind from product_categories order by id", (rs,n)->new Category(rs.getLong(1),rs.getString(2),rs.getString(3)));
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) @Transactional @PreAuthorize("hasRole('MANAGER')")
    public Category create(@Valid @RequestBody Input input) {
        lock(); String name=clean(input.name());
        if (name.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Vui lòng nhập tên danh mục");
        try { Long id=jdbc.queryForObject("insert into product_categories(name,kind) values (?,?) returning id",Long.class,name,input.kind()); return find(id); }
        catch (DuplicateKeyException e) { throw new ResponseStatusException(HttpStatus.CONFLICT,"Tên danh mục đã tồn tại"); }
    }
    @PutMapping("/{id}") @Transactional @PreAuthorize("hasRole('MANAGER')")
    public Category rename(@PathVariable long id,@Valid @RequestBody Input input) {
        lock(); Category old=find(id); String name=clean(input.name());
        if (name.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Vui lòng nhập tên danh mục");
        if (!old.kind().equals(input.kind())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Không thể đổi loại danh mục");
        try { jdbc.update("update product_categories set name=? where id=?",name,id); }
        catch (DuplicateKeyException e) { throw new ResponseStatusException(HttpStatus.CONFLICT,"Tên danh mục đã tồn tại"); }
        jdbc.update("update products set category=? where category=?",name,old.name());
        return find(id);
    }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) @Transactional @PreAuthorize("hasRole('MANAGER')")
    public void delete(@PathVariable long id) {
        lock(); Category old=find(id);
        if (Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from products where category=?)",Boolean.class,old.name())))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Danh mục đang có sản phẩm. Vui lòng chuyển sản phẩm sang danh mục khác trước khi xóa.");
        jdbc.update("delete from product_categories where id=?",id);
    }
}
