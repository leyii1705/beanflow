package vn.beanflow.coffee.service;

import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.beanflow.coffee.dto.ApiDtos.StockRequest;
import vn.beanflow.coffee.model.Ingredient;
import vn.beanflow.coffee.model.StockTransaction;
import vn.beanflow.coffee.repository.IngredientRepository;
import vn.beanflow.coffee.repository.StockTransactionRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Nhập kho (IN): tăng kho lưu trữ.
 * Xuất kho (OUT): giảm kho lưu trữ, tăng khu pha chế (cùng một giao dịch, có khóa dòng).
 * SALE chỉ do hệ thống tạo khi hoàn thành đơn.
 */
@Service
@RequiredArgsConstructor
public class InventoryService {
    private final IngredientRepository ingredientRepository;
    private final StockTransactionRepository transactionRepository;
    private final DatabaseSafety databaseSafety;

    @Transactional
    public StockTransaction transact(StockRequest request) {
        if (request.ingredientId() == null || request.type() == null || request.quantity() == null
                || request.quantity().signum() <= 0 || request.quantity().stripTrailingZeros().scale() > 3
                || request.quantity().compareTo(new BigDecimal("999999999.999")) > 0)
            throw new IllegalArgumentException("Nguyên liệu, loại giao dịch và số lượng dương (tối đa 3 số lẻ) là bắt buộc");
        if (request.type() == StockTransaction.Type.SALE)
            throw new IllegalArgumentException("Giao dịch bán hàng chỉ được hệ thống tạo khi hoàn thành đơn");
        Ingredient ingredient = ingredientRepository.lockById(request.ingredientId())
                .orElseThrow(() -> new EntityNotFoundException("Không tìm thấy nguyên liệu: " + request.ingredientId()));
        databaseSafety.refreshLockedIngredient(ingredient);
        String inputUnit=request.unit()==null||request.unit().isBlank()?ingredient.getUnit():request.unit();
        BigDecimal quantity = UnitConverter.convert(request.quantity(),inputUnit,ingredient.getUnit(),ingredient);
        SupplyRules.requireWhole(ingredient, quantity);
        if(quantity.signum()<=0)throw new IllegalArgumentException("Số lượng sau quy đổi phải dương");
        if (request.type() == StockTransaction.Type.IN) {
            requireBalance(ingredient.getQuantity().add(quantity), "Kho lưu trữ");
            databaseSafety.receive(ingredient, quantity, request.expiryDate(), request.supplier());
            ingredient.setQuantity(ingredient.getQuantity().add(quantity));
            if (request.expiryDate() != null &&
                    (ingredient.getNearestExpiryDate() == null || request.expiryDate().isBefore(ingredient.getNearestExpiryDate()))) {
                ingredient.setNearestExpiryDate(request.expiryDate());
            }
        } else {
            // Xuất kho là căn cứ hợp lệ để đưa nguyên liệu vào khu pha chế: nếu khu pha chế chưa từng được thiết lập (NULL)
            // thì bắt đầu từ 0 + lượng xuất, không cần Thiết lập tồn pha chế trước.
            BigDecimal storage = ingredient.getQuantity().subtract(quantity);
            if (storage.signum() < 0)
                throw new IllegalStateException("Kho lưu trữ chỉ còn " + ingredient.getQuantity().stripTrailingZeros().toPlainString()
                        + " " + ingredient.getUnit() + " " + ingredient.getName() + ", thiếu "
                        + storage.negate().stripTrailingZeros().toPlainString() + " " + ingredient.getUnit() + " để xuất.");
            BigDecimal newBar=(ingredient.getBarQuantity()==null?BigDecimal.ZERO:ingredient.getBarQuantity()).add(quantity);
            requireBalance(newBar,"Khu pha chế");
            databaseSafety.transferToBar(ingredient, quantity);
            ingredient.setQuantity(storage);
            boolean firstTransfer = ingredient.getBarQuantity() == null;
            BigDecimal bar = firstTransfer ? BigDecimal.ZERO : ingredient.getBarQuantity();
            ingredient.setBarQuantity(bar.add(quantity));
            if (firstTransfer && ingredient.getBarMinimumQuantity() == null) ingredient.setBarMinimumQuantity(BigDecimal.ZERO);
        }
        ingredientRepository.save(ingredient);
        return transactionRepository.save(StockTransaction.builder()
                .ingredient(ingredient)
                .type(request.type())
                .quantity(quantity)
                .unitSnapshot(ingredient.getUnit()).inputQuantity(request.quantity()).inputUnit(inputUnit)
                .expiryDate(request.type() == StockTransaction.Type.IN ? request.expiryDate() : null)
                .supplier(request.supplier())
                .note(request.note() != null && !request.note().isBlank() ? request.note()
                        : request.type() == StockTransaction.Type.OUT ? "Xuất kho sang khu pha chế" : null)
                .createdAt(LocalDateTime.now())
                .build());
    }

    private void requireBalance(BigDecimal balance,String location) {
        if(balance.compareTo(new BigDecimal("999999999.999"))>0)
            throw new IllegalArgumentException(location+" vượt giới hạn 999999999,999 của cơ sở dữ liệu; không ghi giao dịch");
    }
}
