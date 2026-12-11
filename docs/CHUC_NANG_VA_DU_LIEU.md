# HIỂU PROJECT BEANFLOW: FILE CODE LÀ GÌ — BẢNG DATABASE DÙNG ĐỂ LÀM GÌ — CHỨC NĂNG LƯU Ở ĐÂU

> Tài liệu bổ sung cho `docs/GIAI_THICH_DO_AN.md`. Chỉ mô tả cái **đang có trong code**, đối chiếu từ file thật.

---

## 1. Project được làm như thế nào (đọc 1 phút)

Project là **một chương trình Java (Spring Boot)** chạy trên máy chủ. Nó làm 2 việc cùng lúc:
1. **Phát trang web** (`index.html` + `public/app.js` + `public/styles.css`) cho trình duyệt.
2. **Mở các "cửa" `/api/...`** để trang web gọi vào xin/ghi dữ liệu. Dữ liệu cất trong **PostgreSQL** (database `beanflow`).

Đường đi mọi chức năng đều giống nhau:

`Trang web (app.js)` → `Controller` (nhận yêu cầu) → `Service` (xử lý, kiểm luật) → `Repository / SQL` (đọc ghi) → `Bảng trong PostgreSQL`

---

## 2. Mỗi file code thể hiện điều gì

### 2.1 Phía trình duyệt
| File | Thể hiện gì |
|---|---|
| `index.html` | Khung trang rỗng + bộ icon; không chứa nghiệp vụ |
| `public/app.js` | **Toàn bộ giao diện**: mỗi hàm `xxxPage()` vẽ một màn hình (bán hàng, đơn, kho…); mỗi hàm `saveXxx()` / `loadXxx()` gọi API; hàm `apiFetch` là cổng gọi API duy nhất |
| `public/styles.css` | Màu sắc, bố cục |
| `public/operations.html/.js` | Màn riêng cho **công thức pha chế**, nhúng vào trang chính bằng iframe |

### 2.2 `model/` — mỗi file = hình dạng 1 bảng (Entity)
| File | Bảng | Ý nghĩa |
|---|---|---|
| `Employee.java` | `employees` | Nhân viên + vai trò (MANAGER/CASHIER/BARISTA/SERVER) |
| `Product.java` | `products` | Món trong thực đơn |
| `CustomerOrder.java` | `customer_orders` | Đơn hàng (trạng thái, tổng tiền, cách trả, thu ngân) |
| `OrderItem.java` | `order_items` | Từng dòng món trong đơn |
| `Ingredient.java` | `ingredients` | Nguyên liệu + tồn kho lưu trữ + tồn khu pha chế |
| `Recipe.java` | `recipes` | Công thức của 1 món theo 1 cỡ |
| `RecipeItem.java` | `recipe_items` | Nguyên liệu và định lượng trong công thức |
| `StockTransaction.java` | `stock_transactions` | Sổ nhập / xuất / bán nguyên liệu |
| `AiChatMessage.java` | `ai_chat_messages` | Lịch sử hỏi đáp với trợ lý AI |

Chỉ 9 bảng có Entity. **14 bảng còn lại được ghi/đọc bằng câu SQL viết thẳng** trong Service/Controller (ví dụ giữ chỗ nguyên liệu, QR, hoàn tiền, OTP).

### 2.3 `repository/` — thủ kho: 8 file, mỗi file đọc/ghi 1 Entity
`EmployeeRepository`, `ProductRepository`, `OrderRepository`, `IngredientRepository`, `RecipeRepository`, `RecipeItemRepository`, `StockTransactionRepository`, `AiChatMessageRepository`.

### 2.4 `controller/` — mỗi file = một nhóm "cửa" API
| File | Cửa API | Chức năng |
|---|---|---|
| `AuthController` | `/api/auth/login, logout, me` | Đăng nhập, đăng xuất |
| `PasswordRecoveryController` | `/api/auth/forgot-password, verify-reset-otp, reset-password, verified-email/...` | Quên mật khẩu bằng OTP, xác minh email |
| `EmployeeController` | `/api/employees` | Quản lý nhân viên |
| `ProductController` | `/api/products` (+ `/image`) | Thực đơn, ảnh món |
| `ProductCategoryController` | `/api/product-categories` | Danh mục món |
| `RecipeController` | `/api/v1/recipes/...` | Công thức pha chế |
| `OrderController` | `/api/orders/validate, checkout, {id}/status` | Kiểm giỏ, thanh toán tiền mặt, đổi trạng thái đơn |
| `InternalQrController` | `/api/internal-qr/...` | Thanh toán QR + xác nhận + PDF |
| `InvoiceController` | `/api/v1/invoices/{id}/pdf` | Hóa đơn PDF |
| `RefundController` | `/api/.../refunds` | Hoàn tiền (chỉ quản lý) |
| `InventoryController` | `/api/inventory...` | Danh sách nguyên liệu, nhập/xuất kho |
| `BarAreaController` | `/api/bar-area` | Tồn ở khu pha chế |
| `InventoryWarningController` | `/api/inventory/warnings` | Cảnh báo sắp hết/hạn |
| `InventoryReconciliationController` | `/api/inventory/reconciliation/...` | Kiểm kê, chỉnh giá vốn |
| `IngredientConfigurationController` | cấu hình quy cách nguyên liệu | Đóng gói, đơn vị |
| `ReportController`, `DashboardController` | `/api/reports/summary`, `/api/dashboard` | Báo cáo, tổng quan |
| `AiAssistantController` | `/api/ai/status, history, chat` | Trợ lý AI |
| `ApiExceptionHandler` | — | Biến lỗi thành thông báo gọn cho giao diện |

### 2.5 `service/` — nơi có luật nghiệp vụ
| File | Làm gì |
|---|---|
| `OrderService` | Tạo đơn, giữ chỗ nguyên liệu, chuyển trạng thái PENDING→PREPARING→COMPLETED |
| `StockDeductionService` | Trừ nguyên liệu khi đơn hoàn thành |
| `InventoryService` | Nhập / xuất kho, đổi đơn vị |
| `MainInternalQrService`, `InternalAcknowledgementService` | Tạo & xác nhận phiên QR |
| `InvoicePdfService` | Vẽ hóa đơn PDF |
| `RefundService` | Hoàn tiền |
| `StatsService` | Tính báo cáo (doanh thu, giá vốn, lợi nhuận, top món) |
| `PasswordRecoveryService` | Sinh/kiểm OTP, đặt lại mật khẩu |
| `AiAssistantService` | Hỏi Gemini, trả lời thống kê trực tiếp |
| `DatabaseSafety` | Các "ổ khóa" và ghi giữ chỗ/giá vốn |
| `RecipeCoverageService`, `RecipeRules` | Món nào đã đủ công thức |
| `ProductImageService` | Lưu ảnh món vào thư mục `uploads/products` |
| `UnitConverter`, `SupplyRules`, `ProductSizeRules` | Đổi đơn vị; luật vật tư; cỡ S/M/L = 350/500/700 ml |
| `CurrentUserService`, `InventoryWarningService` | Lấy người đang đăng nhập; tính cảnh báo |

### 2.6 `config/` — nội quy và khởi tạo
| File | Làm gì |
|---|---|
| `SecurityConfig` | Ai được gọi API nào |
| `SessionGuardFilter` | Chống CSRF + kiểm lại phiên mỗi lần gọi |
| `LoopbackOnlyFilter` | Chỉ cho máy chủ tự truy cập (tắt được bằng biến môi trường) |
| `DataSeeder` | Nạp dữ liệu mẫu (chỉ khi bật cờ + CSDL demo) |
| `DrinkSizeInitializer`, `RecipeSizeInitializer` | Khởi tạo cỡ ly/công thức theo cỡ |
| `SchemaUpgradeRunner` | Chạy file nâng cấp CSDL (chỉ khi `app.startup-upgrade=true`) |
| `ProductImageResources` | Cho phép tải ảnh món qua `/uploads/products/...` |

---

## 3. Từng bảng database dùng để làm gì (23 bảng đang dùng)

### Nhóm Tài khoản
| Bảng | Dùng để | Dữ liệu điển hình |
|---|---|---|
| `employees` | Danh sách nhân viên đăng nhập | username, mật khẩu **băm BCrypt**, vai trò, `active` |
| `employee_verified_emails` | Email đã xác minh của nhân viên (để nhận OTP) | `employee_id`, email |
| `password_recovery_challenges` | Mỗi lần quên mật khẩu: OTP (băm), hạn, số lần nhập sai, token đặt lại | `otp_hash`, `expires_at`, `failures` |
| `password_recovery_rate_events` | Đếm số lần xin OTP để giới hạn | thời điểm xin |
| `audit_logs` | Nhật ký thao tác kho (ai, làm gì, kết quả) | `action, actor, detail, outcome` |

### Nhóm Thực đơn
| Bảng | Dùng để |
|---|---|
| `product_categories` | Danh mục (đồ uống / đồ ăn) |
| `products` | Món: tên, giá, danh mục (lưu **tên**), ảnh, đang bán hay không |
| `product_size_prices` | Giá theo cỡ S/M/L của từng món |
| `product_size_volumes` | Dung tích theo cỡ của từng món |

### Nhóm Công thức & kho
| Bảng | Dùng để |
|---|---|
| `ingredients` | Nguyên liệu: tồn kho lưu trữ (`quantity`), tồn khu pha chế (`bar_quantity`), mức tối thiểu, giá vốn, hạn dùng gần nhất |
| `recipes` | Công thức = món + cỡ + phiên bản |
| `recipe_items` | Dòng công thức = nguyên liệu + định lượng + đơn vị |
| `stock_transactions` | Sổ kho: mỗi lần **nhập (IN)**, **xuất sang quầy (OUT)**, **bán (SALE)** là 1 dòng |

### Nhóm Đơn hàng & tiền
| Bảng | Dùng để |
|---|---|
| `customer_orders` | Đơn: mã, trạng thái, tổng tiền, cách trả, `paid_at`, thu ngân, cờ `stock_deducted`, khóa chống trùng |
| `order_items` | Món trong đơn: số lượng, **giá lúc bán**, cỡ, tên món lúc bán |
| `payment_refunds` | Các lần hoàn tiền: số tiền, lý do, người làm |
| `internal_qr_confirmations` | Phiên thanh toán QR: mã giao dịch, bản băm token, trạng thái, hạn, số tiền, **file PDF hóa đơn** |

### Nhóm Giữ chỗ & giá vốn
| Bảng | Dùng để |
|---|---|
| `inventory_order_reservations` | Nguyên liệu "đặt trước" cho từng đơn đã trả tiền (đơn nào giữ bao nhiêu của nguyên liệu nào) |
| `order_cost_snapshots` | Tổng giá vốn của đơn, chụp lúc bán |
| `order_cost_snapshot_items` | Giá vốn chi tiết theo từng nguyên liệu của đơn |
| `order_cost_estimates` + `order_cost_estimate_items` | Giá vốn **ước tính** (cho đơn chưa có snapshot đủ); `StatsService` có đọc |

### Nhóm AI
| Bảng | Dùng để |
|---|---|
| `ai_chat_messages` | Lịch sử câu hỏi/trả lời của từng tài khoản |

---

## 4. MỖI CHỨC NĂNG LƯU DỮ LIỆU Ở BẢNG NÀO

| Chức năng (màn hình) | Ghi vào bảng | Đọc từ bảng | Ghi chú |
|---|---|---|---|
| **Đăng nhập** | — (không ghi bảng nào) | `employees` | Phiên đăng nhập và số lần sai nằm trong **bộ nhớ máy chủ**, không có bảng |
| **Quên mật khẩu / OTP** | `password_recovery_challenges`, `password_recovery_rate_events`, `employees` (mật khẩu mới) | `employee_verified_emails`, `employees` | OTP chỉ lưu băm |
| **Xác minh email nhân viên** | `employee_verified_emails` | `employees` | |
| **Quản lý nhân viên** (thêm/sửa/khóa) | `employees` | `employees` | Xóa = tắt `active`/xóa theo luật controller |
| **Thực đơn: thêm/sửa món** | `products`, `product_size_prices`, `product_size_volumes` | `products`, `product_categories` | Ảnh lưu **file** trong `uploads/products`, bảng chỉ lưu đường dẫn `image_url` |
| **Danh mục món** | `product_categories` | `product_categories`, `products` | |
| **Công thức pha chế** | `recipes`, `recipe_items` | `recipes`, `recipe_items`, `ingredients`, `products` | Mỗi món + cỡ + phiên bản = 1 công thức |
| **Thêm/sửa nguyên liệu** | `ingredients`, `audit_logs` | `ingredients` | |
| **Nhập kho** | `stock_transactions` (IN), `ingredients.quantity` | `ingredients` | Kèm hạn dùng, nhà cung cấp |
| **Xuất kho sang khu pha chế** | `stock_transactions` (OUT), `ingredients.quantity` giảm + `ingredients.bar_quantity` tăng | `ingredients` | |
| **Kiểm kê / chỉnh giá vốn** | `ingredients`, `audit_logs` | `ingredients` | |
| **Cảnh báo kho** | — | `ingredients` | Chỉ đọc, tính tại chỗ |
| **Bán hàng — giỏ hàng** | — (chưa lưu) | `products`, `product_size_prices` | Giỏ nằm trong **bộ nhớ trình duyệt** cho tới khi bấm thanh toán |
| **Thanh toán tiền mặt** | `customer_orders`, `order_items`, `inventory_order_reservations`, `order_cost_snapshots`, `order_cost_snapshot_items` | `products`, `recipes`, `recipe_items`, `ingredients` | Chưa trừ nguyên liệu |
| **Thanh toán QR** | `customer_orders`, `order_items`, `internal_qr_confirmations`; khi xác nhận: `inventory_order_reservations`, `order_cost_snapshots` (+items) | cùng bảng trên | Đơn QR có `paid_at` trống; PDF lưu trong `internal_qr_confirmations.pdf_bytes` |
| **Hóa đơn PDF** | (QR: cột `pdf_bytes`) | `customer_orders`, `order_items` | Tiền mặt: tạo rồi tải về, không lưu bảng riêng |
| **Đổi trạng thái đơn (Chờ → Pha → Xong)** | `customer_orders.status`; khi HOÀN THÀNH: `ingredients.bar_quantity` giảm, `stock_transactions` (SALE), `customer_orders.stock_deducted=true` | `customer_orders`, `inventory_order_reservations` | Cùng 1 giao dịch |
| **Hoàn tiền** | `payment_refunds` | `customer_orders` | Chỉ quản lý |
| **Dashboard / Báo cáo** | — | `customer_orders`, `order_items`, `internal_qr_confirmations`, `payment_refunds`, `order_cost_snapshots` (+items), `order_cost_estimates` (+items), `stock_transactions`, `ingredients` | Chỉ đọc; giá vốn chỉ quản lý thấy |
| **Trợ lý AI** | `ai_chat_messages` | số liệu qua `StatsService` (các bảng báo cáo ở trên) | Gửi cho Gemini chỉ số liệu tổng hợp |
| **Cài đặt giao diện** | — | — | Lưu trong **trình duyệt** (`localStorage`), không ở database |

---

## 5. Dữ liệu được lưu ở những nơi nào (không chỉ database)

| Nơi lưu | Lưu cái gì | Mất khi nào |
|---|---|---|
| **PostgreSQL** (23 bảng) | Mọi dữ liệu nghiệp vụ lâu dài: nhân viên, món, kho, đơn, QR, hoàn tiền, AI | Không mất khi tắt app |
| **Thư mục `uploads/products/`** | Ảnh món (bảng `products` chỉ giữ đường dẫn) | Mất nếu xóa thư mục; trên Render miễn phí mất khi khởi động lại |
| **Cột `pdf_bytes` trong database** | Hóa đơn PDF của đơn QR | Như database |
| **Bộ nhớ máy chủ** | Phiên đăng nhập (cookie `BEANFLOWSESSION`), đếm đăng nhập sai, giới hạn lượt gọi AI | Tắt/khởi động lại app là mất (phải đăng nhập lại) |
| **Bộ nhớ trình duyệt** | Giỏ hàng đang chọn | Tải lại trang là mất |
| **`localStorage` trình duyệt** | Một số cài đặt giao diện (`beanflow_settings_*`) | Xóa dữ liệu trình duyệt |
| **Bên ngoài (Gemini)** | Câu hỏi + số liệu tổng hợp gửi đi để trả lời | Theo chính sách của Google |

### Cách "một lần bán hàng" đi qua các bảng (ví dụ để kể khi bảo vệ)
1. Bấm thanh toán → ghi `customer_orders` (PENDING) + `order_items` (giá lúc bán).
2. Cùng lúc ghi `inventory_order_reservations` (giữ chỗ nguyên liệu) + `order_cost_snapshots/_items` (giá vốn).
3. Pha chế bấm Hoàn thành → giảm `ingredients.bar_quantity`, thêm `stock_transactions` loại SALE, bật `stock_deducted`.
4. Quản lý mở báo cáo → `StatsService` đọc lại các bảng trên để cộng doanh thu, trừ hoàn tiền, tính lãi từ snapshot.

---

## 6. Ghi chú về bảng đã xóa
Ngày 11/12/2026, 21 bảng cũ không dùng đã bị xóa khỏi database `beanflow` (VNPAY, tài sản, bảo trì, ca thu ngân, các bảng lưu trữ…). Bản sao lưu trước khi xóa: `backups/drop_unused_tables_20261211/beanflow_before_drop.dump`. Không có file code nào dùng các bảng đó.
