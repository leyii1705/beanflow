package vn.beanflow.coffee.service;

import vn.beanflow.coffee.model.Ingredient;
import vn.beanflow.coffee.model.Recipe;
import vn.beanflow.coffee.model.RecipeItem;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Quy tắc công thức hợp lệ – dùng chung cho màn hình quản lý, kiểm tra khi bán và trừ kho. */
public final class RecipeRules {
    private RecipeRules() {}

    /** Danh sách lỗi; rỗng nghĩa là công thức hợp lệ. */
    public static List<String> problems(Recipe recipe) {
        List<String> problems = new ArrayList<>();
        if (recipe == null) { problems.add("Chưa thiết lập công thức"); return problems; }
        if (recipe.getItems() == null || recipe.getItems().isEmpty()) { problems.add("Công thức chưa có nguyên liệu"); return problems; }
        Set<Long> seen = new HashSet<>();
        for (RecipeItem item : recipe.getItems()) {
            Ingredient ingredient = item.getIngredient();
            if (ingredient == null) { problems.add("Có dòng chưa chọn nguyên liệu"); continue; }
            if (!ingredient.isActive()) { problems.add(ingredient.getName()+": nguyên liệu đã ngừng sử dụng"); continue; }
            if(ingredient.isRecipeConfigurationRequired() || ingredient.isMaterialConversionPending()) {
                problems.add(ingredient.getName()+": cần cấu hình xác nhận "+ingredient.getRequiredRecipeUnit()+" và định lượng từng size");continue;
            }
            if (!seen.add(ingredient.getId())) problems.add(ingredient.getName() + " bị trùng");
            if (item.getQuantity() == null || item.getQuantity().signum() <= 0) {
                problems.add(ingredient.getName() + ": chưa xác nhận định lượng " + (item.getUnit() == null ? ingredient.getUnit() : item.getUnit()) + " cho món " + recipe.getProduct().getName() + " size " + recipe.getSizeLabel());
                continue;
            }
            String unit = item.getUnit() == null || item.getUnit().isBlank() ? ingredient.getUnit() : item.getUnit();
            if (!UnitConverter.compatible(unit, ingredient.getUnit(),ingredient)) {
                problems.add(ingredient.getName() + ": đơn vị \"" + unit + "\" không quy đổi được sang đơn vị kho \"" + ingredient.getUnit() + "\"");
                continue;
            }
            try {
                if (UnitConverter.convert(item.getQuantity(), unit, ingredient.getUnit(),ingredient).signum() <= 0)
                    problems.add(ingredient.getName() + ": định lượng quá nhỏ (dưới 0,001 " + ingredient.getUnit() + ")");
            } catch (IllegalArgumentException ex) { problems.add(ingredient.getName() + ": " + ex.getMessage()); }
        }
        return problems;
    }

    /** Lượng cần trừ (theo đơn vị kho) cho 1 phần của một dòng công thức hợp lệ. */
    public static BigDecimal perServing(RecipeItem item) {
        String unit = item.getUnit() == null || item.getUnit().isBlank() ? item.getIngredient().getUnit() : item.getUnit();
        return UnitConverter.convert(item.getQuantity(), unit, item.getIngredient().getUnit(),item.getIngredient());
    }
}
