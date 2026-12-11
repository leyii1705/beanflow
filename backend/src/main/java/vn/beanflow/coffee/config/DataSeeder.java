package vn.beanflow.coffee.config;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import vn.beanflow.coffee.model.*;
import vn.beanflow.coffee.repository.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

@Component
@org.springframework.core.annotation.Order(1)
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.seed-data", havingValue = "true")
public class DataSeeder implements CommandLineRunner {
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final org.springframework.core.env.Environment environment;
    private final ProductRepository productRepository;
    private final IngredientRepository ingredientRepository;
    private final EmployeeRepository employeeRepository;
    private final PasswordEncoder passwordEncoder;
    private final RecipeRepository recipeRepository;

    @Override
    @Transactional
    public void run(String... args) {
        var profiles = java.util.Arrays.asList(environment.getActiveProfiles());
        String database = jdbc.queryForObject("select current_database()", String.class);
        if (profiles.contains("production") || profiles.contains("prod")
                || !(profiles.contains("demo") || profiles.contains("development"))
                || database == null || !database.matches("[a-z0-9_]+_demo")) {
            throw new IllegalStateException("Demo seed requires a demo/development profile and a separate _demo database");
        }
        seedEmployees();
        seedProducts();
        seedIngredients();
        seedRecipes();
        // Không tự sinh công thức S/M/L bằng cách nhân hệ số theo dung tích; quản lý tự thiết lập.
    }

    private void seedEmployees() {
        List<Employee> demoUsers = List.of(
                employee("Ngọc Nhi", "manager", "123456", "0900000001", Employee.Role.MANAGER),
                employee("Minh Anh", "cashier", "123456", "0900000002", Employee.Role.CASHIER),
                employee("Hoàng Nam", "barista", "123456", "0900000003", Employee.Role.BARISTA),
                employee("Gia Hân", "server", "123456", "0900000004", Employee.Role.SERVER)
        );
        for (Employee demoUser : demoUsers) {
            if (employeeRepository.findByUsername(demoUser.getUsername()).isEmpty()) {
                employeeRepository.save(demoUser);
            }
        }
    }

    private Employee employee(String name, String username, String password, String phone, Employee.Role role) {
        return Employee.builder().fullName(name).username(username)
                .password(passwordEncoder.encode(password)).phone(phone).role(role).active(true).build();
    }

    private void seedProducts() {
        List<Product> demoProducts = List.of(
                product("Cà phê sữa đá", "Cà phê", "32000"),
                product("Bạc xỉu", "Cà phê", "35000"),
                product("Trà đào cam sả", "Trà trái cây", "45000"),
                product("Cà phê muối", "Cà phê", "39000"),
                product("Matcha latte", "Đá xay", "49000"),
                product("Trà sen vàng", "Trà trái cây", "42000"),
                product("Chocolate đá xay", "Đá xay", "52000"),
                product("Croissant bơ", "Bánh ngọt", "35000"),
                product("Tiramisu", "Bánh ngọt", "45000")
        );
        var existingNames = productRepository.findAll().stream().map(Product::getName).toList();
        productRepository.saveAll(demoProducts.stream().filter(p -> !existingNames.contains(p.getName())).toList());
    }

    private Product product(String name, String category, String price) {
        return Product.builder().name(name).category(category).price(new BigDecimal(price))
                .description("Món đặc trưng của BeanFlow").active(true).build();
    }

    private void seedIngredients() {
        List<Ingredient> demoIngredients = List.of(
                    ingredient("CF-HAT", "Cà phê hạt Robusta", "kg", "18.5", "10", LocalDate.now().plusMonths(8)),
                    ingredient("SUA-DAC", "Sữa đặc", "hộp", "8", "12", LocalDate.now().plusMonths(2)),
                    ingredient("DAO", "Đào ngâm", "hộp", "4", "8", LocalDate.now().plusDays(25)),
                    ingredient("MATCHA", "Bột matcha", "kg", "2.8", "2", LocalDate.now().plusMonths(5)),
                    ingredient("SUA-TUOI", "Sữa tươi không đường", "hộp (1 lít)", "2", "8", LocalDate.now().plusDays(5)),
                    ingredient("DUONG", "Đường tinh luyện", "kg", "25", "10", LocalDate.now().plusMonths(10)),
                    ingredient("TRA", "Trà lài", "kg", "3", "1", LocalDate.now().plusMonths(6)),
                    ingredient("KEM", "Kem béo", "lít", "5", "1", LocalDate.now().plusDays(20)),
                    ingredient("MUOI", "Muối", "kg", "2", "0.5", LocalDate.now().plusMonths(12)),
                    ingredient("HAT-SEN", "Hạt sen", "kg", "3", "1", LocalDate.now().plusMonths(2)),
                    ingredient("CACAO", "Bột cacao", "kg", "3", "1", LocalDate.now().plusMonths(6)),
                    ingredient("CROISSANT", "Bánh croissant", "cái", "30", "5", LocalDate.now().plusDays(3)),
                    ingredient("TIRAMISU", "Bánh tiramisu", "phần", "12", "3", LocalDate.now().plusDays(5))
        );
        for (Ingredient demoIngredient : demoIngredients) {
            if (ingredientRepository.findByCode(demoIngredient.getCode()).isEmpty()) {
                ingredientRepository.save(demoIngredient);
            }
        }
    }

    private void seedRecipes() {
        for (Product product : productRepository.findAll()) {
            String[][] lines = switch (product.getName()) {
                case "Cà phê sữa đá" -> new String[][]{{"CF-HAT", "0.025"}, {"SUA-DAC", "0.05"}};
                case "Bạc xỉu" -> new String[][]{{"CF-HAT", "0.015"}, {"SUA-DAC", "0.04"}, {"SUA-TUOI", "0.1"}};
                case "Trà đào cam sả" -> new String[][]{{"TRA", "0.008"}, {"DAO", "0.1"}, {"DUONG", "0.02"}};
                case "Cà phê muối" -> new String[][]{{"CF-HAT", "0.025"}, {"KEM", "0.03"}, {"MUOI", "0.001"}};
                case "Matcha latte" -> new String[][]{{"MATCHA", "0.005"}, {"SUA-TUOI", "0.15"}, {"DUONG", "0.02"}};
                case "Trà sen vàng" -> new String[][]{{"TRA", "0.008"}, {"HAT-SEN", "0.03"}, {"DUONG", "0.02"}};
                case "Chocolate đá xay" -> new String[][]{{"CACAO", "0.02"}, {"SUA-TUOI", "0.15"}, {"DUONG", "0.02"}};
                case "Croissant bơ" -> new String[][]{{"CROISSANT", "1"}};
                case "Tiramisu" -> new String[][]{{"TIRAMISU", "1"}};
                default -> new String[0][];
            };
            if (recipeRepository.existsByProductIdAndVersionAndSizeLabel(product.getId(), 1, "DEFAULT")) continue;
            if (lines.length == 0 || java.util.Arrays.stream(lines)
                    .anyMatch(line -> ingredientRepository.findByCode(line[0]).isEmpty())) continue;
            Recipe recipe = new Recipe();
            recipe.setProduct(product);
            recipe.setVersion(1);
            recipe.setActive(true);
            for (String[] line : lines) {
                Ingredient ingredient = ingredientRepository.findByCode(line[0]).orElseThrow();
                RecipeItem item = new RecipeItem();
                item.setRecipe(recipe);
                item.setIngredient(ingredient);
                item.setQuantity(new BigDecimal(line[1]));
                item.setUnit(ingredient.getUnit());
                recipe.getItems().add(item);
            }
            recipeRepository.save(recipe);
        }
    }

    private Ingredient ingredient(String code, String name, String unit, String quantity, String minimum, LocalDate expiry) {
        return Ingredient.builder().code(code).name(name).unit(unit)
                .quantity(new BigDecimal(quantity)).minimumQuantity(new BigDecimal(minimum))
                .nearestExpiryDate(expiry).build();
    }
}
