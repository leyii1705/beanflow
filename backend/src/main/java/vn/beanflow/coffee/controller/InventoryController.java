package vn.beanflow.coffee.controller;

import jakarta.validation.Valid;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import vn.beanflow.coffee.dto.ApiDtos.StockRequest;
import vn.beanflow.coffee.model.Ingredient;
import vn.beanflow.coffee.model.StockTransaction;
import vn.beanflow.coffee.repository.IngredientRepository;
import vn.beanflow.coffee.repository.StockTransactionRepository;
import vn.beanflow.coffee.service.InventoryService;
import java.util.List;

@RestController
@RequestMapping("/api/inventory")
@RequiredArgsConstructor
public class InventoryController {
    private boolean same(java.math.BigDecimal a, java.math.BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }
    private final IngredientRepository ingredientRepository;
    private final StockTransactionRepository transactionRepository;
    private final InventoryService inventoryService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    @GetMapping
    public List<Ingredient> list() {
        return ingredientRepository.findByActiveTrueOrderByIdAsc();
    }

    @PostMapping("/ingredients")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('MANAGER')")
    @ResponseStatus(HttpStatus.CREATED)
    public Ingredient createIngredient(@Valid @RequestBody Ingredient ingredient) {
        ingredient.setId(null);
        ingredient.setActive(true);
        validateSupply(ingredient);
        if (ingredient.getQuantity().signum() != 0 || ingredient.getBarQuantity() != null && ingredient.getBarQuantity().signum() != 0)
            throw new IllegalArgumentException("Tạo mặt hàng với tồn bằng 0; dùng phiếu nhập/xuất để ghi nhận tồn thực tế");
        if (ingredient.getBarQuantity() == null) ingredient.setBarQuantity(java.math.BigDecimal.ZERO);
        if (ingredient.getBarMinimumQuantity() == null) ingredient.setBarMinimumQuantity(java.math.BigDecimal.ZERO);
        return ingredientRepository.save(ingredient);
    }

    /** Sửa thông tin/kiểm kê. Khóa dòng để không chồng lên giao dịch xuất kho/bán hàng đang chạy. */
    @PutMapping("/ingredients/{id}")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('MANAGER')")
    @org.springframework.transaction.annotation.Transactional
    public Ingredient updateIngredient(@PathVariable Long id, @Valid @RequestBody Ingredient input,
            @RequestParam(defaultValue="false") boolean confirmed,
            @RequestParam(required=false) String expectedUnitCost,
            @RequestParam(required=false) String costNote, java.security.Principal actor) {
        if (!confirmed) throw new IllegalArgumentException("Quản lý cần xác nhận thay đổi nguyên liệu");
        Ingredient ingredient = ingredientRepository.lockById(id)
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy nguyên liệu: " + id));
        if (!vn.beanflow.coffee.service.UnitConverter.normalize(input.getUnit()).equals(vn.beanflow.coffee.service.UnitConverter.normalize(ingredient.getUnit()))
                && (ingredient.getQuantity().signum()>0 || ingredient.getBarQuantity()!=null && ingredient.getBarQuantity().signum()>0
                    || Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from recipe_items where ingredient_id=?) or exists(select 1 from stock_transactions where ingredient_id=?)",Boolean.class,id,id))))
            throw new IllegalArgumentException("Không đổi đơn vị khi nguyên liệu có tồn kho, công thức hoặc lịch sử; cần đối soát và quy đổi số liệu trước");
        if (input.getQuantity().compareTo(ingredient.getQuantity()) != 0)
            throw new IllegalArgumentException("Tồn lưu trữ đã thay đổi; dùng phiếu nhập/xuất, không ghi đè từ form cũ");
        if (!same(input.getBarQuantity(), ingredient.getBarQuantity())
                || !same(input.getBarMinimumQuantity(), ingredient.getBarMinimumQuantity()))
            throw new IllegalArgumentException("Dùng Thiết lập tồn pha chế để xác nhận thay đổi số dư");
        if (!same(input.getUnitCost(), ingredient.getUnitCost())) {
            if (expectedUnitCost == null || costNote == null || costNote.isBlank() || costNote.length() > 200)
                throw new IllegalArgumentException("Cần xác nhận giá vốn cũ và nhập căn cứ thay đổi giá vốn");
            java.math.BigDecimal expected;
            try { expected = "NULL".equals(expectedUnitCost) ? null : new java.math.BigDecimal(expectedUnitCost); }
            catch (NumberFormatException ex) { throw new IllegalArgumentException("Giá vốn cũ không hợp lệ"); }
            if (!same(expected, ingredient.getUnitCost()))
                throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT, "Giá vốn đã thay đổi, hãy tải lại trước khi lưu");
            jdbc.update("insert into audit_logs(action,actor,created_at,detail,entity_id,entity_type,outcome) values (?,?,localtimestamp,?,?,?,?)",
                    "RECONCILE", actor.getName(), "before=" + ingredient.getUnitCost() + "; after=" + input.getUnitCost() + "; note=" + costNote.trim(),
                    id.toString(), "INGREDIENT_COST", "SUCCESS");
        }
        validateSupply(input);
        if (vn.beanflow.coffee.service.SupplyRules.isSupply(ingredient) && !ingredient.getCode().equals(input.getCode()))
            throw new IllegalArgumentException("Không đổi mã vật tư hệ thống");
        if (!ingredient.isActive()) throw new IllegalArgumentException("Nguyên liệu đã ngừng sử dụng; giữ nguyên để đối soát lịch sử");
        ingredient.setCode(input.getCode());
        ingredient.setName(input.getName());
        ingredient.setUnit(input.getUnit());
        ingredient.setQuantity(input.getQuantity());
        ingredient.setMinimumQuantity(input.getMinimumQuantity());
        ingredient.setNearestExpiryDate(input.getNearestExpiryDate());
        if (input.getBarQuantity() != null) ingredient.setBarQuantity(input.getBarQuantity());
        if (input.getBarMinimumQuantity() != null) ingredient.setBarMinimumQuantity(input.getBarMinimumQuantity());
        ingredient.setUnitCost(input.getUnitCost());
        return ingredientRepository.save(ingredient);
    }

    private void validateSupply(Ingredient i) {
        if (!vn.beanflow.coffee.service.SupplyRules.isSupply(i)) return;
        if (!"cai".equals(vn.beanflow.coffee.service.UnitConverter.normalize(i.getUnit())))
            throw new IllegalArgumentException("Vật tư phải dùng đơn vị cái");
        for (java.math.BigDecimal value : new java.math.BigDecimal[]{i.getQuantity(), i.getBarQuantity(), i.getMinimumQuantity(), i.getBarMinimumQuantity()})
            if (value != null) vn.beanflow.coffee.service.SupplyRules.requireWhole(i, value);
    }

    @DeleteMapping("/ingredients/{id}")
    @org.springframework.security.access.prepost.PreAuthorize("hasRole('MANAGER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteIngredient(@PathVariable Long id) {
        if (!ingredientRepository.existsById(id)) {
            throw new EntityNotFoundException("Không tìm thấy nguyên liệu: " + id);
        }
        ingredientRepository.deleteById(id);
    }

    @PostMapping("/transactions")
    @ResponseStatus(HttpStatus.CREATED)
    public StockTransaction transact(@Valid @RequestBody StockRequest request, org.springframework.security.core.Authentication actor) {
        boolean manager = actor != null && actor.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_MANAGER"));
        boolean prepOrServer = actor != null && actor.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_BARISTA") || a.getAuthority().equals("ROLE_SERVER"));
        if (!manager && (!prepOrServer || request.type() != StockTransaction.Type.OUT))
            throw new org.springframework.security.access.AccessDeniedException("Chỉ Quản lý được nhập kho; Pha chế và Phục vụ chỉ được xuất kho sang khu pha chế");
        return inventoryService.transact(request);
    }

    @GetMapping("/{ingredientId}/transactions")
    public List<StockTransaction> history(@PathVariable Long ingredientId) {
        return transactionRepository.findByIngredientIdOrderByCreatedAtDesc(ingredientId);
    }
}
