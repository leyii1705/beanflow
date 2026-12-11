# GIẢI THÍCH ĐỒ ÁN BEANFLOW — DÀNH CHO NGƯỜI KHÔNG CHUYÊN KỸ THUẬT

> Tài liệu này chỉ **đọc code và giải thích**, không sửa dòng code nào. Mọi điều viết ở đây đều đối chiếu với file thật (ghi đường dẫn bên cạnh). Chỗ nào code **chưa làm** hoặc **không dùng** thì có ghi rõ.
>
> Quy ước ví von xuyên suốt (nhớ 1 lần là dùng cả bài):
>
> | Thuật ngữ kỹ thuật | Ví von quán cà phê |
> |---|---|
> | Trình duyệt / giao diện (Frontend) | Quầy order, khách và nhân viên nhìn và bấm vào đây |
> | Controller | Nhân viên **nhận order** – chỉ nghe yêu cầu và chuyển đi, không tự pha |
> | Service | **Pha chế** – nơi xử lý thật: kiểm tra, tính toán, quyết định |
> | Repository | **Thủ kho** – người duy nhất được lấy/cất đồ trong kho |
> | Database (CSDL) | **Kho** – nơi cất mọi sổ sách và nguyên liệu |
> | API | **Cửa sổ gọi món** giữa quầy và bếp: quy định gọi bằng câu gì thì bếp hiểu |

Đường dẫn tính từ thư mục gốc dự án `BeanFlow_TuDongXuatBillPDF_FixDatabase/`.

---

## MỤC LỤC
1. Tổng quan một trang
2. Cây thư mục
3. Cơ sở dữ liệu
4. Backend: các tầng
5. Năm luồng nghiệp vụ chính
6. Frontend
7. Bảo mật
8. Tính năng đặc biệt (AI, OTP)
9. Chạy và triển khai
10. Bảng thuật ngữ
11. 25 câu hỏi hội đồng có thể hỏi
12. Tóm tắt một trang để học thuộc
13. Phụ lục: chỗ khó giải thích / dễ bị vặn

---

# 1. TỔNG QUAN MỘT TRANG

## 1.1 Hệ thống làm gì?
BeanFlow là **website quản lý vận hành một quán cà phê**: bán hàng tại quầy (POS), theo dõi đơn đang pha, quản lý thực đơn, công thức pha chế, kho nguyên liệu, khu pha chế, nhân viên, báo cáo doanh thu và một trợ lý AI hỏi đáp số liệu (`README.md`).

## 1.2 Ai dùng? (4 vai trò — `Employee.Role` trong `backend/.../model/Employee.java`)

| Vai trò | Làm được gì (theo `config/SecurityConfig.java`) |
|---|---|
| **MANAGER** (quản lý) | Tất cả: thực đơn, công thức, kho (thêm/sửa/xóa nguyên liệu), nhân viên, báo cáo (kể cả giá vốn, lợi nhuận), hoàn tiền |
| **CASHIER** (thu ngân) | Bán hàng, thanh toán, xuất hóa đơn, tạo QR; xem báo cáo/dashboard (không thấy giá vốn) |
| **BARISTA** (pha chế) | Đổi trạng thái đơn (Chờ → Đang pha → Hoàn thành), nhập/xuất kho nguyên liệu |
| **SERVER** (phục vụ) | Bán hàng, thanh toán, QR, đổi trạng thái đơn, xuất kho, xem báo cáo |

## 1.3 Công nghệ và lý do chọn

| Công nghệ | Dùng để | Vì sao hợp (đúng theo code) |
|---|---|---|
| **Java 17** + **Spring Boot 3.4.4** (`backend/pom.xml`) | Viết "bộ não" phía máy chủ | Spring Boot có sẵn đăng nhập, phân quyền, nối CSDL → ít phải tự viết |
| **Spring Security** | Đăng nhập, phiên, phân quyền | Chuẩn công nghiệp, có sẵn mã hóa BCrypt |
| **Spring Data JPA** | Nói chuyện với CSDL bằng Java thay vì SQL thủ công | Giảm lỗi; cấu hình `ddl-auto=validate` = chỉ *kiểm tra* bảng khớp code, không tự sửa bảng |
| **PostgreSQL** | Kho dữ liệu | Có khóa giao dịch mạnh (dùng thật trong code: `pg_advisory_xact_lock`, khóa dòng) → hợp với bán hàng + trừ kho đồng thời |
| **HTML/CSS/JavaScript thuần** (`index.html`, `public/app.js`, `public/styles.css`) | Giao diện | Không cần framework nặng; một trang duy nhất đổi nội dung bằng JS |
| **PDFBox** | Tạo hóa đơn PDF | Có trong `pom.xml` (`InvoicePdfService`) |
| **Gemini API** | Trợ lý AI | Gọi từ backend, khóa không lộ ra trình duyệt |
| **Mailpit** | Hộp thư giả khi chạy máy cá nhân | Nhận mã OTP quên mật khẩu mà không cần email thật |

## 1.4 Kiến trúc tổng thể

```mermaid
flowchart LR
  B["Trình duyệt\n(người dùng)"] -->|"mở trang"| F["Frontend\nindex.html + public/app.js"]
  F -->|"gọi API (fetch /api/...)"| S["Spring Security\nBộ lọc + phân quyền"]
  S --> C["Controller\nnhận order"]
  C --> V["Service\npha chế (xử lý)"]
  V --> R["Repository\nthủ kho"]
  R --> D[("PostgreSQL\ndatabase beanflow")]
  V -.->|"chỉ khi hỏi AI"| G["Gemini API"]
  V -.->|"chỉ khi quên mật khẩu"| M["Mailpit / SMTP"]
```

Cách đọc: người dùng bấm → JS gửi yêu cầu `/api/...` → bộ lọc bảo mật kiểm tra "bạn là ai, được làm không" → Controller nhận → Service xử lý → Repository đọc/ghi CSDL → kết quả quay ngược lại thành màn hình.

> Điểm đáng nhớ: **cả giao diện và API cùng chạy trên một máy chủ, cổng 8080**. Maven đóng gói `index.html` và `public/` vào thư mục `static/` của file JAR (`backend/pom.xml`), nên chỉ cần chạy 1 file JAR.

---

# 2. CÂY THƯ MỤC (bỏ qua `backups/`, `target/`, `node_modules`)

```
BeanFlow_.../
├── index.html            ← Khung trang duy nhất (91 dòng) + tải app.js, styles.css
├── public/
│   ├── app.js            ← TOÀN BỘ giao diện + logic phía trình duyệt (~2031 dòng)
│   ├── styles.css        ← Giao diện (màu, bố cục)
│   ├── operations.html   ← Màn "Công thức pha chế/vận hành" (nhúng bằng iframe)
│   ├── operations.js     ← JS riêng cho operations.html
│   └── favicon.svg       ← Biểu tượng tab trình duyệt
├── backend/
│   ├── pom.xml           ← Danh sách thư viện + cách đóng gói JAR
│   └── src/main/
│       ├── resources/application.properties  ← Cấu hình (cổng, CSDL, AI…); mật khẩu lấy từ biến môi trường
│       └── java/vn/beanflow/coffee/
│           ├── controller/  ← 19 "nhân viên nhận order" (mỗi file = 1 nhóm API)
│           ├── service/     ← 20 file "pha chế" (xử lý nghiệp vụ)
│           ├── repository/  ← 8 "thủ kho" (truy vấn CSDL)
│           ├── model/       ← 9 "khuôn bảng" (Entity) ứng với bảng CSDL
│           ├── dto/ApiDtos.java ← Các "phiếu" dữ liệu trao đổi với giao diện
│           └── config/      ← Bảo mật + khởi tạo dữ liệu
├── database/beanflow.sql ← Bản sao toàn bộ CSDL (23 bảng) để dựng lại ở nơi khác
├── Dockerfile / .dockerignore ← Đóng gói để đưa lên Render
├── DEPLOY.md             ← Hướng dẫn triển khai Render + Neon
├── docker-compose.yml    ← Dựng PostgreSQL cục bộ bằng Docker
├── start-beanflow-jar.cmd← Lệnh chạy chính thức (đọc JAR trong runtime/main-jar.txt)
├── run.cmd, package.json ← Lệnh phụ trợ phát triển
├── runtime/              ← Các file JAR đã build + main-jar.txt (JAR đang dùng)
├── tools/                ← Script kiểm thử (.cjs), script Mailpit
├── uploads/products/     ← Ảnh món do người dùng tải lên
├── AGENTS.md, CLAUDE.md  ← Quy tắc làm việc với dự án
└── README.md             ← Mô tả tính năng
```

Các file backend quan trọng nhất (1 dòng/file):

| File (trong `backend/src/main/java/vn/beanflow/coffee/`) | Việc của nó |
|---|---|
| `controller/AuthController.java` | Đăng nhập / đăng xuất / "tôi là ai" |
| `controller/OrderController.java` | Đơn hàng: kiểm giỏ, thanh toán tiền mặt, đổi trạng thái |
| `service/OrderService.java` | Tạo đơn, giữ chỗ nguyên liệu, chuyển trạng thái |
| `service/StockDeductionService.java` | Trừ nguyên liệu khi đơn Hoàn thành |
| `controller/InternalQrController.java` + `service/MainInternalQrService.java` | Thanh toán bằng QR nội bộ |
| `service/InventoryService.java` | Nhập kho / xuất kho sang khu pha chế |
| `service/StatsService.java` | Tính báo cáo doanh thu, giá vốn, lợi nhuận |
| `service/AiAssistantService.java` | Trợ lý AI (Gemini) |
| `service/PasswordRecoveryService.java` | Quên mật khẩu bằng OTP |
| `service/InvoicePdfService.java` | Tạo hóa đơn PDF |
| `service/DatabaseSafety.java` | Các "ổ khóa" chống hai người làm trùng một việc |
| `config/SecurityConfig.java` | Luật ai được vào API nào |
| `config/SessionGuardFilter.java` | Chống giả mạo yêu cầu (CSRF), kiểm tra lại phiên |
| `config/LoopbackOnlyFilter.java` | Chỉ cho máy chủ tự truy cập (bật/tắt bằng cấu hình) |
| `config/DataSeeder.java` | Nạp dữ liệu mẫu (chỉ khi bật `app.seed-data=true` và CSDL là bản demo) |

---

# 3. CƠ SỞ DỮ LIỆU

## 3.1 Khái niệm cần biết (ví dụ ngay trong BeanFlow)

| Khái niệm | Nghĩa dễ hiểu | Ví dụ BeanFlow |
|---|---|---|
| **Bảng (table)** | Một cuốn sổ có nhiều dòng, nhiều cột | `products` = sổ thực đơn |
| **Khóa chính (PK)** | Cột để phân biệt mỗi dòng, không trùng | `customer_orders.id` |
| **Khóa ngoại (FK)** | Cột "trỏ" sang bảng khác, đảm bảo trỏ đúng thứ có thật | `order_items.order_id` → `customer_orders.id` |
| **Quan hệ 1–n** | 1 bên có nhiều bên kia | 1 đơn có nhiều dòng món (`customer_orders` 1–n `order_items`) |
| **Quan hệ n–n** | Hai phía đều có nhiều; phải có bảng trung gian | Món ↔ nguyên liệu: qua `recipes` + `recipe_items` |
| **Chuẩn hóa** | Mỗi thông tin chỉ lưu 1 nơi, các nơi khác chỉ trỏ tới | Tên nhân viên chỉ lưu ở `employees`; đơn chỉ lưu `cashier_id` |
| **Ảnh chụp (snapshot)** | Cố ý chép lại giá trị tại thời điểm bán để sau này đổi giá không làm sai lịch sử | `order_items.unit_price`, `product_name_snapshot`; `order_cost_snapshots` |

## 3.2 Con số cần nói đúng
- File `database/beanflow.sql` hiện có **23 bảng**, đúng bằng số bảng code Java đang dùng.
- Ngày 11/12/2026 đã **xóa 21 bảng cũ** (VNPAY, tài sản/bảo trì, ca thu ngân, các bảng lưu trữ/kiểm toán…) khỏi CSDL `beanflow`; bản sao lưu trước khi xóa nằm ở `backups/drop_unused_tables_20261211/`.
- Báo cáo đồ án mô tả **18 bảng nghiệp vụ lõi**, ERD vẽ 17 bảng/17 khóa ngoại — là phần cốt lõi, khớp với nhóm A–D.

## 3.3 Các bảng chia theo mảng nghiệp vụ

### A. Người dùng & đăng nhập
| Bảng | Dùng để | Cột chính / khóa |
|---|---|---|
| `employees` | Tài khoản nhân viên | PK `id`; `username` (duy nhất), `password` (**đã băm BCrypt**, không lưu chữ thật), `role`, `active`, `full_name`, `phone` |
| `employee_verified_emails` | Email đã xác minh để nhận OTP | PK = FK `employee_id` → `employees` |
| `password_recovery_challenges` | Mỗi lần xin OTP quên mật khẩu | PK `id`; `otp_hash` (OTP đã băm), `expires_at`, `failures`, `token_hash`, `used_at` |
| `password_recovery_rate_events` | Đếm số lần xin OTP để giới hạn | — |
| `audit_logs` | Nhật ký (code có tham chiếu) | — |

### B. Thực đơn
| Bảng | Dùng để | Ghi chú |
|---|---|---|
| `product_categories` | Danh mục (đồ uống/đồ ăn) | `name` duy nhất, `kind` DRINK/FOOD |
| `products` | Món | `name`, `price`, `active`, `image_url`; cột `category` lưu **tên** danh mục (không có khóa ngoại) |
| `product_size_prices` | Giá theo cỡ (S/M/L) | PK gộp (`product_id`, `size_label`) |
| `product_size_volumes` | Dung tích theo cỡ (S=350, M=500, L=700 ml – `ProductSizeRules`) | PK gộp như trên |

### C. Công thức & kho
| Bảng | Dùng để | Ghi chú |
|---|---|---|
| `ingredients` | Nguyên liệu | `quantity` = tồn **kho lưu trữ**; `bar_quantity` = tồn **khu pha chế**; `minimum_quantity` (ngưỡng cảnh báo); `unit_cost`; `stock_blocked` |
| `recipes` | Công thức của 1 món theo 1 cỡ | FK `product_id`; `size_label`, `version`, `active` |
| `recipe_items` | Mỗi dòng = 1 nguyên liệu trong công thức | FK `recipe_id`, `ingredient_id`; `quantity`, `unit` |
| `stock_transactions` | Sổ nhập/xuất/bán | `type` IN / OUT / SALE; FK `ingredient_id`, `order_id`; số lượng, hạn dùng, nhà cung cấp |

### D. Đơn hàng
| Bảng | Dùng để | Khóa / cột |
|---|---|---|
| `customer_orders` | Đơn hàng | PK `id`; `code` duy nhất (VD `BF-261211-0001`); `status`; `payment_method`; `total`; `paid_at`; `idempotency_key` duy nhất; `stock_deducted`; FK `cashier_id` → `employees` |
| `order_items` | Từng món trong đơn | FK `order_id` → đơn, `product_id` → món; `quantity`, `unit_price`, `size_label`, `volume_ml`, `product_name_snapshot` |
| `payment_refunds` | Hoàn tiền | FK `order_id`; `amount`, `reason`, `actor`, `idempotency_key` |

### E. Giữ chỗ nguyên liệu & giá vốn
| Bảng | Dùng để |
|---|---|
| `inventory_order_reservations` | "Đặt trước" nguyên liệu cho đơn đã thanh toán (PK gộp `order_id` + `ingredient_id`) |
| `order_cost_snapshots` | Tổng giá vốn của đơn, chụp tại thời điểm bán (PK = `order_id`) |
| `order_cost_snapshot_items` | Chi tiết giá vốn theo từng nguyên liệu |
| `order_cost_estimates`, `order_cost_estimate_items` | Ước tính giá vốn (code có tham chiếu) |

### F. Thanh toán QR nội bộ
| Bảng | Dùng để |
|---|---|
| `internal_qr_confirmations` | Mỗi phiên QR: `transaction_code`, `token_hash` (**chỉ lưu bản băm** của mã bí mật), `status` (PENDING / CONFIRMED_INTERNAL / CANCELLED / EXPIRED), `amount`, `expires_at`, `confirmed_at`, `pdf_bytes` (hóa đơn PDF), `pdf_error`; FK `order_id` |

### G. Trợ lý AI
| Bảng | Dùng để |
|---|---|
| `ai_chat_messages` | Lịch sử hỏi–đáp: `username`, `sender`, `status`, `content`, `created_at` (không có khóa ngoại) |

### H. Bảng cũ — ĐÃ XÓA
21 bảng của các giai đoạn trước (`vnpay_*`, `demo_payments`, `assets`, `asset_incidents`, `maintenance_*`, `cashier_shifts`, `cost_assumption_prices`, `ingredient_consumptions`, `inventory_batches`, các bảng `*_archive` / `*_audit`, `syrup_recipe_proposals`) đã được xóa vì không có dòng code nào dùng. Đơn cũ có `payment_method = VNPAY_SIMULATED` vẫn còn trong `customer_orders` (chỉ là giá trị chữ, không cần bảng riêng).

## 3.4 Sơ đồ ERD các bảng lõi

```mermaid
erDiagram
  employees ||--o{ customer_orders : "thu ngân (cashier_id)"
  customer_orders ||--|{ order_items : "gồm"
  products ||--o{ order_items : "được bán"
  products ||--o{ recipes : "có công thức"
  recipes ||--|{ recipe_items : "gồm"
  ingredients ||--o{ recipe_items : "là thành phần"
  ingredients ||--o{ stock_transactions : "nhập/xuất/bán"
  customer_orders ||--o{ stock_transactions : "phát sinh (SALE)"
  customer_orders ||--o{ internal_qr_confirmations : "phiên QR"
  customer_orders ||--o{ payment_refunds : "hoàn tiền"
  customer_orders ||--o| order_cost_snapshots : "giá vốn"
  customer_orders ||--o{ inventory_order_reservations : "giữ chỗ"
  ingredients ||--o{ inventory_order_reservations : "bị giữ"
  products ||--o{ product_size_prices : "giá theo cỡ"
  products ||--o{ product_size_volumes : "dung tích theo cỡ"
  employees ||--o| employee_verified_emails : "email xác minh"
  employees ||--o{ password_recovery_challenges : "yêu cầu OTP"
  customer_orders {
    bigint id PK
    varchar code UK
    varchar status
    varchar payment_method
    numeric total
    timestamp paid_at
    varchar idempotency_key UK
    boolean stock_deducted
    bigint cashier_id FK
  }
  order_items {
    bigint id PK
    bigint order_id FK
    bigint product_id FK
    int quantity
    numeric unit_price
    varchar size_label
  }
  ingredients {
    bigint id PK
    varchar code UK
    numeric quantity "kho lưu trữ"
    numeric bar_quantity "khu pha chế"
    numeric minimum_quantity
  }
```

**Vì sao thiết kế thế này (chuẩn hóa)?**
- Đơn và dòng món tách riêng (1–n): một đơn có thể có 1 hay 10 món, không cần 10 cột "món 1, món 2…".
- Món ↔ nguyên liệu là n–n nên có bảng trung gian `recipe_items`.
- Cố ý **không chuẩn hóa** ở vài chỗ (snapshot giá, tên món trong `order_items`): để đổi giá sau này không làm sai báo cáo cũ.

---

# 4. BACKEND: CÁC TẦNG

Đường đi của một yêu cầu: **Controller (nhận order) → Service (pha chế) → Repository (thủ kho) → Database (kho)**. `Entity` là khuôn bảng, `DTO` là phiếu giao nhận, `Config` là nội quy cửa hàng.

## 4.1 Entity — "khuôn" của một bảng
**Ví dụ: `model/Employee.java`**

```java
@Entity                                   // (1)
@Table(name = "employees")                // (2)
public class Employee {
    public enum Role { MANAGER, CASHIER, BARISTA, SERVER }   // (3)
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) // (4)
    private Long id;
    @NotBlank @Column(nullable = false, unique = true, length = 50)  // (5)
    private String username;
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)  // (6)
    private String password;
    @Enumerated(EnumType.STRING) private Role role;          // (7)
    private boolean active = true;                           // (8)
}
```
1. `@Entity`: "class này đại diện một bảng".
2. `@Table`: bảng tên `employees`.
3. `enum Role`: chỉ có đúng 4 vai trò, không ai gõ bậy được.
4. `@Id`: khóa chính; `IDENTITY` = CSDL tự đánh số tăng dần.
5. `@NotBlank`, `unique`: không được trống, không trùng tên đăng nhập.
6. `WRITE_ONLY`: mật khẩu chỉ **nhận vào**, không bao giờ **trả ra** giao diện — chống lộ.
7. `EnumType.STRING`: lưu chữ "MANAGER" vào CSDL (dễ đọc, không bị lệch khi đổi thứ tự).
8. `active`: nhân viên nghỉ thì tắt, không xóa (giữ lịch sử).

## 4.2 Repository — thủ kho
**Ví dụ: `repository/IngredientRepository.java`**

```java
public interface IngredientRepository extends JpaRepository<Ingredient, Long> {   // (1)
    Optional<Ingredient> findByCode(String code);                                  // (2)
    List<Ingredient> findByActiveTrueOrderByIdAsc();                               // (3)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Ingredient i where i.id = :id")
    Optional<Ingredient> lockById(Long id);                                        // (4)
}
```
1. Kế thừa `JpaRepository` → tự có sẵn tìm/lưu/xóa, không cần viết SQL.
2. Chỉ cần đặt tên `findByCode` là Spring tự hiểu "tìm theo cột code".
3. "Lấy nguyên liệu đang hoạt động, xếp theo id".
4. **Quan trọng**: `PESSIMISTIC_WRITE` = **khóa dòng**: lấy nguyên liệu và "treo bảng" cho đến khi xong, người thứ hai phải chờ. Đây là cách chống trừ kho đồng thời bị sai.

## 4.3 Service — pha chế (nơi có luật nghiệp vụ)
**Ví dụ: `service/DatabaseSafety.java` (hàm khóa đơn)**

```java
public void lockPaymentKey(String key) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> {}, key);
}
```
- `pg_advisory_xact_lock`: xin PostgreSQL một "ổ khóa theo tên" (tên = khóa thanh toán). Ai xin cùng tên phải đợi người trước xong giao dịch.
- `hashtextextended(key, 0)`: biến tên chữ thành con số để làm tên ổ khóa.
- Ý nghĩa: bấm "Thanh toán" hai lần/hai máy cùng lúc → chỉ tạo **một** đơn.

Service chính khác: `OrderService` (đơn), `StockDeductionService` (trừ kho), `InventoryService` (nhập/xuất), `StatsService` (báo cáo).

## 4.4 Controller — nhân viên nhận order
**Ví dụ: `controller/OrderController.java`**

```java
@PostMapping("/checkout")                                   // (1)
@ResponseStatus(HttpStatus.CREATED)                          // (2)
public OrderResponse checkout(@Valid @RequestBody CheckoutRequest request, Authentication auth) {  // (3)
    try {
        return service.checkoutCash(request, auth.getName());   // (4)
    } catch (DataIntegrityViolationException duplicate) {       // (5)
        return service.findByIdempotencyKey("CASH-" + request.idempotencyKey().trim())
                      .orElseThrow(() -> duplicate);
    }
}
```
1. Lắng nghe `POST /api/orders/checkout`.
2. Thành công trả mã HTTP 201 ("đã tạo").
3. `@Valid`: kiểm dữ liệu đầu vào; `Authentication`: biết ai đang đăng nhập.
4. Giao hết cho Service — Controller **không tự tính gì**.
5. Nếu hai yêu cầu cùng khóa va nhau, yêu cầu sau nhận lại đơn của yêu cầu trước thay vì tạo đơn thứ hai.

## 4.5 DTO — phiếu giao nhận
`dto/ApiDtos.java` gồm các `record` như `CheckoutRequest`, `OrderResponse`, `LoginResponse`, `DashboardResponse`. Lý do dùng DTO thay vì trả thẳng Entity: **chỉ đưa ra đúng thông tin cần** (ví dụ không bao giờ đưa mật khẩu băm ra ngoài) và giao diện không phụ thuộc cấu trúc bảng.

## 4.6 Config / Security
- `SecurityConfig.java`: bảng luật "đường dẫn nào, vai trò nào được vào" (xem 1.2 và mục 7); khai báo `BCryptPasswordEncoder` để băm mật khẩu (dòng 36–37).
- `SessionGuardFilter.java`, `LoopbackOnlyFilter.java`: hai bộ lọc chạy trước mọi yêu cầu (mục 7).
- `application.properties`: cổng `${PORT:8080}`, CSDL `${DB_URL…}`, `ddl-auto=validate`, cookie phiên `BEANFLOWSESSION` (HttpOnly, SameSite=Lax, hết hạn 2 giờ).

---

# 5. NĂM LUỒNG NGHIỆP VỤ CHÍNH

## 5.1 Đăng nhập & phân quyền

**Người dùng làm gì → code nào chạy**

| Bước | Ở đâu | Việc |
|---|---|---|
| 1 | `public/app.js` `showLogin()` ~dòng 1260 | Nhập tên + mật khẩu, bấm Đăng nhập → `apiFetch("/api/auth/login", POST)` |
| 2 | `apiFetch` (dòng 1131) | Tự gắn header `X-BeanFlow-Request` (chống CSRF) |
| 3 | `AuthController` `POST /api/auth/login` | Kiểm số lần sai (≥5 lần/username+IP → khóa 5 phút, trả 429) |
| 4 | `AuthController` | **Luôn** so mật khẩu bằng BCrypt (kể cả khi user không tồn tại → kẻ gian không đoán được tên nào có thật) |
| 5 | `AuthController` | Đúng → `changeSessionId()` (đổi mã phiên, chống "gài phiên"), lưu thông tin vào phiên |
| 6 | Trình duyệt | Nhận cookie `BEANFLOWSESSION`; các lần gọi sau tự mang cookie |

Bảng đọc: `employees`. Không ghi bảng nào (số lần sai lưu trong bộ nhớ máy chủ).

```mermaid
sequenceDiagram
  actor U as Nhân viên
  participant JS as app.js
  participant SG as SessionGuardFilter
  participant AC as AuthController
  participant DB as employees
  U->>JS: nhập user + mật khẩu
  JS->>SG: POST /api/auth/login (kèm header CSRF)
  SG->>AC: hợp lệ → chuyển tiếp
  AC->>AC: đã sai ≥5 lần? → 429
  AC->>DB: tìm theo username
  AC->>AC: BCrypt so mật khẩu (luôn chạy)
  alt đúng
    AC->>AC: đổi session id, lưu SecurityContext
    AC-->>JS: 200 + thông tin (vai trò)
  else sai
    AC-->>JS: 401
  end
```

**Phân quyền** sau đó: mỗi lần gọi API, `SecurityConfig` đối chiếu vai trò với đường dẫn. Ví dụ `POST /api/products` chỉ MANAGER; nếu CASHIER gọi → 403 (cấm). `SessionGuardFilter` còn kiểm lại mỗi lần: nhân viên vẫn `active`, vai trò và mật khẩu chưa bị đổi — nên **khóa tài khoản có hiệu lực ngay**, không cần đợi hết phiên.

## 5.2 Tạo đơn & thanh toán tiền mặt

| Bước | Ở đâu | Việc |
|---|---|---|
| 1 | `app.js` `addToCart` (dòng 606) / `cartPanel` | Chọn món vào giỏ (giỏ nằm trong bộ nhớ trình duyệt) |
| 2 | `openPayment` (789) → `completeCheckout` (1661) | Bấm Thanh toán → `POST /api/orders/validate` (kiểm giỏ), rồi `POST /api/orders/checkout` kèm **khóa chống trùng** (`idempotencyKey`) |
| 3 | `OrderController.checkout` | Chuyển cho Service |
| 4 | `OrderService.checkoutCash → createPaidOrder` | (a) khóa theo `"order:"+key` (b) nếu đã có đơn cùng khóa → trả lại đơn cũ (c) dựng đơn từ giỏ, lấy **giá từ CSDL** chứ không tin giá trình duyệt gửi (d) ghi thu ngân, `paid_at=now`, trạng thái `PENDING`, `stock_deducted=false`, mã `BF-yyMMdd-0001` (e) `reserveForPaidOrder`: khóa các nguyên liệu theo thứ tự id, kiểm đủ hàng (đã trừ phần đơn khác giữ chỗ), ghi `inventory_order_reservations` và chụp giá vốn |
| 5 | Phản hồi | `OrderResponse` → JS tải hóa đơn PDF (`downloadPaidInvoiceAutomatically` → `GET /api/v1/invoices/{id}/pdf`) |

**Bảng ghi:** `customer_orders`, `order_items`, `inventory_order_reservations`, `order_cost_snapshots` (+ `_items`). **Bảng đọc:** `products`, `product_size_prices`, `recipes`, `recipe_items`, `ingredients`.

> Lưu ý hay bị hỏi: **thanh toán chưa trừ nguyên liệu**, mới chỉ "đặt trước". Trừ thật xảy ra khi đơn **Hoàn thành** (luồng 5.4).

```mermaid
sequenceDiagram
  actor T as Thu ngân
  participant JS as app.js
  participant OC as OrderController
  participant OS as OrderService
  participant DB as PostgreSQL
  T->>JS: Bấm Thanh toán tiền mặt
  JS->>OC: POST /api/orders/validate
  JS->>OC: POST /api/orders/checkout {giỏ, idempotencyKey}
  OC->>OS: checkoutCash(request, username)
  OS->>DB: khóa "order:key" (advisory lock)
  OS->>DB: đã có đơn cùng khóa? → trả đơn cũ
  OS->>DB: lưu customer_orders + order_items (PENDING, paid_at=now)
  OS->>DB: khóa nguyên liệu, kiểm đủ hàng, lưu giữ chỗ + giá vốn
  OS-->>OC: OrderResponse
  OC-->>JS: 201 Created
  JS->>OC: GET /api/v1/invoices/{id}/pdf
```

## 5.3 Thanh toán QR (xác nhận nội bộ)

**Bản chất cần nói đúng:** QR là **ảnh mã ngân hàng cố định do chủ quán cung cấp** (`GET /api/internal-qr/bank-qr.png`). Hệ thống **không** kết nối ngân hàng, **không** tự biết tiền đã về. Nhân viên nhìn điện thoại thấy tiền vào rồi **bấm "Xác nhận đã nhận tiền"**.

| Bước | Ở đâu | Việc |
|---|---|---|
| 1 | `startInternalQr` (app.js 1604) | `POST /api/internal-qr/requests` kèm khóa chống trùng |
| 2 | `MainInternalQrService.create` | Tạo đơn chưa thanh toán; sinh **token ngẫu nhiên 32 byte**, chỉ lưu **SHA-256 của token** vào `internal_qr_confirmations`; mã `IQR-…`; hạn `expires_at = +30 phút` |
| 3 | `showBankQrModal` (1623) | Hiện ảnh QR + số tiền |
| 4 | Nhân viên bấm xác nhận → `POST /api/internal-qr/orders/{id}/confirm` | Mở giao dịch, khóa dòng; `InternalAcknowledgementService.confirmByTokenHash` kiểm: trạng thái còn PENDING, chưa hết hạn, đơn chưa thanh toán, **tổng tiền = số tiền phiên** → `CONFIRMED_INTERNAL` |
| 5 | `OrderService.consumeForInternalConfirmation` | Giữ chỗ nguyên liệu + chụp giá vốn (**`paid_at` vẫn để trống**; doanh thu QR được tính riêng theo `confirmed_at`) |
| 6 | Sau giao dịch | Tạo PDF hóa đơn (`ensurePdf`); lỗi nếu có ghi vào `pdf_error` |
| Hủy | `POST …/cancel` | PENDING → CANCELLED; đã CONFIRMED thì **không** hủy được (409) |

```mermaid
sequenceDiagram
  actor T as Thu ngân
  participant JS as app.js
  participant QC as InternalQrController
  participant QS as MainInternalQrService
  participant DB as PostgreSQL
  T->>JS: Chọn thanh toán QR
  JS->>QC: POST /api/internal-qr/requests
  QC->>QS: create()
  QS->>DB: đơn chưa trả + phiên QR (lưu hash token, hết hạn +30')
  QS-->>JS: mã giao dịch, số tiền
  JS-->>T: Hiện ảnh QR ngân hàng
  T->>T: Xem điện thoại thấy tiền vào
  T->>JS: Bấm "Xác nhận"
  JS->>QC: POST /api/internal-qr/orders/{id}/confirm
  QC->>QS: confirm()
  QS->>DB: khóa dòng, kiểm PENDING/hạn/tiền khớp → CONFIRMED_INTERNAL
  QS->>DB: giữ chỗ nguyên liệu + giá vốn
  QS-->>JS: xong → tải PDF hóa đơn
```

Tính năng QR chỉ bật khi `app.internal-acknowledgement.enabled=true` **và** tên CSDL hiện tại đúng tên cấu hình (mặc định `beanflow`) — chốt an toàn để không chạy nhầm trên CSDL thử nghiệm.

## 5.4 Nhập kho / xuất kho / trừ nguyên liệu khi bán

BeanFlow có **2 kho**: **kho lưu trữ** (cột `ingredients.quantity`) và **khu pha chế** (cột `ingredients.bar_quantity`). Bán hàng chỉ trừ ở khu pha chế.

| Việc | Ở đâu | Kết quả |
|---|---|---|
| **Nhập kho** | Màn Kho → `saveStock` (app.js 1917) → `POST /api/inventory/transactions` loại **IN** → `InventoryService.transact` | Cộng vào `quantity` (kho lưu trữ), ghi `stock_transactions` (kèm hạn dùng, nhà cung cấp) |
| **Xuất kho** | Cùng API, loại **OUT** | Chuyển từ `quantity` sang `bar_quantity` (kho → quầy pha chế) |
| **Bán hàng trừ nguyên liệu** | `PATCH /api/orders/{id}/status?status=COMPLETED` → `OrderService.updateStatus` → `StockDeductionService.deductForPaidOrder` | Trừ `bar_quantity` theo phần đã giữ chỗ, ghi `stock_transactions` loại **SALE**, bật `stock_deducted=true` — **cùng một giao dịch** |

Luật `InventoryService.transact`: số lượng > 0, tối đa 3 chữ số thập phân, **cấm** tay nhập loại SALE (SALE chỉ do hệ thống tạo), khóa dòng nguyên liệu, đổi đơn vị qua `UnitConverter`.

Luật chuyển trạng thái (`OrderService.updateStatus`): chỉ đi tới **PENDING → PREPARING → COMPLETED**; không có "hủy đơn"; đơn cũ chưa thanh toán không sửa được; chỉ trừ kho **một lần** (kiểm cờ `stock_deducted` và có sẵn giao dịch SALE chưa).

```mermaid
sequenceDiagram
  actor P as Pha chế
  participant JS as app.js
  participant OC as OrderController
  participant OS as OrderService
  participant SD as StockDeductionService
  participant DB as PostgreSQL
  P->>JS: Bấm "Hoàn thành" đơn
  JS->>OC: PATCH /api/orders/{id}/status?status=COMPLETED
  OC->>OS: updateStatus
  OS->>DB: khóa dòng đơn, kiểm PREPARING→COMPLETED
  OS->>SD: deductForPaidOrder
  SD->>DB: khóa nguyên liệu (theo thứ tự id)
  SD->>DB: bar_quantity -= phần đã giữ chỗ
  SD->>DB: ghi stock_transactions (SALE), stock_deducted=true
  OS-->>JS: đơn Hoàn thành
```

## 5.5 Báo cáo doanh thu

| Bước | Ở đâu | Việc |
|---|---|---|
| 1 | `loadReport` (app.js 1435) | `GET /api/reports/summary?period=day|week|month&date=…` |
| 2 | `ReportController` → `StatsService.summary(period, date, viewer)` | Xác định khoảng thời gian [bắt đầu, kết thúc) theo múi giờ `Asia/Ho_Chi_Minh` |
| 3 | `orderRepository.findPaidBetween` | Lấy đơn có `paid_at` trong khoảng và trạng thái ≠ CANCELLED |
| 4 | Cộng thêm đơn QR đã xác nhận | Tính riêng theo `confirmed_at` (vì `paid_at` rỗng) |
| 5 | `RefundService` | Trừ tiền hoàn |
| 6 | Giá vốn/lợi nhuận | Lấy từ `order_cost_snapshots` — **chỉ MANAGER mới thấy** (`Viewer`) |

```mermaid
sequenceDiagram
  actor M as Quản lý
  participant JS as app.js
  participant RC as ReportController
  participant ST as StatsService
  participant DB as PostgreSQL
  M->>JS: Mở Báo cáo, chọn Ngày/Tuần/Tháng
  JS->>RC: GET /api/reports/summary?period=...
  RC->>ST: summary(period, date, vai trò)
  ST->>DB: đơn tiền mặt đã trả trong kỳ
  ST->>DB: đơn QR đã xác nhận trong kỳ
  ST->>DB: hoàn tiền + giá vốn (snapshot)
  ST-->>JS: tổng doanh thu, số đơn, top món, biểu đồ (+giá vốn nếu là MANAGER)
```

---

# 6. FRONTEND

## 6.1 Một trang, nhiều "màn"
Giao diện là **ứng dụng một trang**: `index.html` chỉ là khung; `public/app.js` vẽ từng màn bằng cách thay nội dung (hàm `render()` dòng 394, `navigate(page)` dòng 427).

| Màn hình | Hàm trong `public/app.js` | API chính |
|---|---|---|
| Đăng nhập / Quên mật khẩu | `showLogin` (1209), `showForgotPassword` (1289) | `/api/auth/login`, `/forgot-password`, `/verify-reset-otp`, `/reset-password` |
| Tổng quan (Dashboard) | `dashboardPage` (98) | `/api/reports/summary?period=day` |
| Bán hàng (POS) | `posPage` (149), `cartPanel` (168) | `/api/products`, `/api/orders/validate`, `/api/orders/checkout` |
| Thanh toán QR | `startInternalQr` (1604), `showBankQrModal` (1623) | `/api/internal-qr/...` |
| Đơn hàng | `ordersPage` (199), `updateOrderStatus` (1512) | `/api/orders`, `PATCH /api/orders/{id}/status` |
| Thực đơn | `menuPage` (224), `productModal` (842) | `/api/products`, `/api/product-categories` |
| Kho | `inventoryPage` (258), `ingredientModal`, `stockModal` | `/api/inventory`, `/api/inventory/transactions` |
| Khu pha chế | `barPage` (310) | `/api/bar-area` |
| Nhân viên | `employeesPage` (277) | `/api/employees` |
| Báo cáo | `reportsPage` (292) | `/api/reports/summary` |
| Trợ lý AI | `aiPage` (337), `sendAiMessage` (1487) | `/api/ai/status`, `/history`, `/chat` |
| Công thức/vận hành | `public/operations.html` + `operations.js` (iframe) | `/api/v1/recipes/...` |

## 6.2 JS gọi API thế nào?
Mọi lần gọi đều đi qua **một hàm** `apiFetch(path, options)` (`app.js` dòng 1131): gắn header chống CSRF, gửi cookie phiên, đọc kết quả JSON, gặp lỗi thì ném ra thông báo tiếng Việt để hiện toast. Khi mở trang, `loadBackendData()` (dòng 1321) tải song song thực đơn, kho, đơn, nhân viên, cảnh báo, danh mục.

> Hệ quả: **ẩn nút ở giao diện chỉ để tiện**, còn quyền thật nằm ở backend. Ai cố gọi API trái quyền vẫn bị 403.

---

# 7. BẢO MẬT

| Cơ chế | Nó làm gì | Chống được gì | File |
|---|---|---|---|
| **Đăng nhập bằng phiên** | Cookie `BEANFLOWSESSION`: HttpOnly (JS không đọc được), SameSite=Lax, hết hạn 2 giờ | Trộm cookie qua script độc; dùng phiên mãi mãi | `application.properties`, `AuthController` |
| **Mã hóa mật khẩu BCrypt** | CSDL chỉ chứa chuỗi băm một chiều có "muối" | Lộ CSDL cũng không đọc được mật khẩu; hai người cùng mật khẩu cho hai chuỗi khác nhau | `SecurityConfig` dòng 36–37 |
| **Khóa sau 5 lần sai** | 5 lần/(username+IP) → khóa 5 phút (HTTP 429) | Dò mật khẩu hàng loạt (brute force) | `AuthController` |
| **So sánh BCrypt luôn chạy** | Dù user không tồn tại vẫn so sánh | Dò xem tên đăng nhập nào tồn tại (thời gian phản hồi giống nhau) | `AuthController` |
| **Đổi session id khi đăng nhập** | `changeSessionId()` | Tấn công "gài sẵn phiên" (session fixation) | `AuthController` |
| **Phân quyền theo vai trò** | Luật theo đường dẫn + phương thức | Cashier xóa nhân viên, barista xem lợi nhuận… | `SecurityConfig` |
| **Kiểm lại phiên mỗi yêu cầu** | Nhân viên còn `active`, vai trò/mật khẩu chưa đổi | Tài khoản bị khóa/đổi quyền vẫn dùng được phiên cũ | `SessionGuardFilter` |
| **Chống CSRF** | Bắt buộc header `X-BeanFlow-Request` + `Origin` trùng `Host` với yêu cầu ghi | Trang web độc lén gửi lệnh thay người đang đăng nhập | `SessionGuardFilter` |
| **LoopbackOnlyFilter** | Chỉ cho truy cập từ chính máy chủ (127.0.0.1) | Người khác trong mạng LAN mở hệ thống khi chạy máy cá nhân | `LoopbackOnlyFilter` (tắt bằng `LOOPBACK_ONLY=false` khi lên Render vì mọi yêu cầu đến từ proxy) |
| **Token QR chỉ lưu băm** | Token ngẫu nhiên 32 byte, DB lưu SHA-256 | Lộ CSDL cũng không dùng lại được token để xác nhận | `MainInternalQrService` |
| **Khóa chống trùng (idempotency)** | Mỗi lần thanh toán một khóa duy nhất | Bấm 2 lần / mạng chậm tạo 2 đơn, thu tiền 2 lần | `OrderService`, `DatabaseSafety` |
| **Khóa dòng / advisory lock** | Một người xử lý nguyên liệu/đơn tại một thời điểm | Hai người cùng bán khiến tồn kho âm hoặc trừ 2 lần | `IngredientRepository.lockById`, `DatabaseSafety` |
| **Giá lấy từ CSDL** | Backend tính tiền, không tin giá trình duyệt gửi | Sửa giá trên trình duyệt để mua rẻ | `OrderService` |
| **Giới hạn gọi AI** | 5 lượt/phút, 100 lượt/ngày | Lạm dụng, tốn phí API | `AiAssistantService` |

**Không có gì để lộ trong repo:** mật khẩu CSDL và khóa Gemini lấy từ biến môi trường / file `.env` (đã nằm trong `.gitignore`).

---

# 8. TÍNH NĂNG ĐẶC BIỆT

## 8.1 Trợ lý AI (Gemini) — `service/AiAssistantService.java`
**Cách hoạt động**
1. Người dùng gõ câu hỏi (màn AI) → `POST /api/ai/chat`.
2. Backend kiểm giới hạn (5/phút, 100/ngày, mỗi người một lượt đang chạy).
3. **Câu hỏi thống kê đơn giản** (doanh thu / số đơn / số món theo ngày-tháng) → trả lời **trực tiếp từ `StatsService`**, **không gọi Gemini** (`directAnswer`).
4. Câu cần phân tích (so sánh, vì sao…) → backend lấy số liệu từ `StatsService`, **lọc theo quyền** (không MANAGER thì không có giá vốn), gửi kèm câu hỏi cho Gemini; chỉ gửi 6 lượt hội thoại gần nhất.
5. Lưu hỏi–đáp vào `ai_chat_messages`.

**An toàn:** khóa Gemini chỉ ở backend (biến `GEMINI_API_KEY`); **AI không truy vấn CSDL, không chạy SQL, không có công cụ ghi dữ liệu**.
**Giới hạn:** cần Internet và khóa API; chất lượng phụ thuộc Gemini; thời gian chờ 15 giây; lỗi (429, quá tải, sai khóa…) trả thông báo riêng; AI chỉ biết số liệu tổng hợp được gửi kèm, không "hiểu cả hệ thống".

## 8.2 OTP quên mật khẩu — `service/PasswordRecoveryService.java`
1. Người dùng nhập email **đã được xác minh** (bảng `employee_verified_emails`).
2. Hệ thống sinh OTP 6 số (`%06d`), **chỉ lưu bản băm** (`otp_hash`), gửi qua email; có hạn dùng.
3. Nhập OTP: sai tối đa **5 lần** (cột `failures`); so sánh bằng `MessageDigest.isEqual` (hằng thời gian).
4. Đúng → cấp `token` đặt lại mật khẩu (cũng lưu băm, có hạn, dùng 1 lần – `used_at`).
5. Có giới hạn tần suất xin OTP (`password_recovery_rate_events`).

**Giới hạn:** khi chạy máy cá nhân, mail đi vào **Mailpit** (hộp thư giả); chưa cấu hình SMTP thật nên **bản đưa lên Render không gửi được OTP** (`DEPLOY.md`).

---

# 9. CHẠY VÀ TRIỂN KHAI

## 9.1 Chạy máy cá nhân
- Cần: Java 17+, PostgreSQL (CSDL `beanflow`, cổng 5432), file `.env` chứa mật khẩu CSDL (không đưa lên Git).
- Chạy: `start-beanflow-jar.cmd` → đọc `runtime/main-jar.txt` để biết dùng JAR nào → mở `http://localhost:8080`.
- Cổng 8080 đã có BeanFlow thì **không chạy thêm** (script tự kiểm).
- Bật Mailpit để nhận OTP thử nghiệm (`BEANFLOW_MAILPIT_OTP_ENABLED=true` do script đặt).

## 9.2 Triển khai Render + Neon (`DEPLOY.md`, `Dockerfile`)
1. **Neon** (PostgreSQL trên mạng): tạo CSDL `beanflow`, nạp `database/beanflow.sql`.
2. **Render**: tạo Web Service từ `Dockerfile`.
3. Dockerfile hai giai đoạn: (a) dùng Maven build ra JAR; (b) chỉ giữ JRE 17 + JAR → ảnh nhỏ. Lệnh chạy: `java -Xmx300m -XX:+UseSerialGC … -jar /app/app.jar` (giới hạn RAM cho gói miễn phí).
4. Biến môi trường:

| Biến | Ý nghĩa |
|---|---|
| `DB_URL` | `jdbc:postgresql://<host>/beanflow?sslmode=require` |
| `DB_USER`, `DB_PASS` | Tài khoản CSDL (**bí mật**) |
| `FRONTEND_URL` | `https://<app>.onrender.com` (cho CORS) |
| `GEMINI_API_KEY` | Tùy chọn, bật trợ lý AI |
| `LOOPBACK_ONLY=false` | Đã đặt sẵn trong Dockerfile (nếu không, mọi yêu cầu từ proxy bị chặn) |
| `INTERNAL_QR_ENABLED=true` | Đã đặt sẵn; `INTERNAL_QR_DATABASE` nếu tên CSDL ≠ `beanflow` |
| `SEED_DATA=false` | Không nạp dữ liệu mẫu |

**Lưu ý thật:** ảnh tải lên (`uploads/products`) trên Render miễn phí **mất khi khởi động lại**; gói miễn phí "ngủ" khi không ai dùng; Docker **chưa được build thử** và việc nhập `beanflow.sql` vào Neon **chưa chạy thử** trong phiên làm việc này.

---

# 10. BẢNG THUẬT NGỮ (30 mục)

| # | Thuật ngữ | Giải thích 1 câu |
|---|---|---|
| 1 | API | Cửa sổ gọi món: quy ước giao diện nhờ backend làm việc gì bằng địa chỉ `/api/...` |
| 2 | Backend | Phần chạy trên máy chủ ("bếp"), giao diện không thấy |
| 3 | Frontend | Phần người dùng nhìn thấy trên trình duyệt ("quầy") |
| 4 | Controller | Nhân viên nhận order, chuyển tiếp không tự xử lý |
| 5 | Service | Pha chế: nơi chứa luật nghiệp vụ |
| 6 | Repository | Thủ kho: lớp duy nhất đọc/ghi CSDL |
| 7 | Entity | Class Java tương ứng một bảng |
| 8 | DTO | Phiếu dữ liệu trao đổi, chỉ chứa phần cần |
| 9 | Spring Boot | Bộ khung Java giúp dựng máy chủ nhanh, có sẵn nhiều tiện ích |
| 10 | JPA | Công cụ nói chuyện với CSDL bằng đối tượng Java thay vì viết SQL |
| 11 | PostgreSQL | Hệ quản trị CSDL dùng ở đây |
| 12 | Khóa chính (PK) | Cột định danh duy nhất mỗi dòng |
| 13 | Khóa ngoại (FK) | Cột trỏ sang bảng khác, đảm bảo trỏ đúng thứ có thật |
| 14 | Giao dịch (transaction) | Gói nhiều thao tác: hoặc xong hết, hoặc hủy hết |
| 15 | Khóa dòng (pessimistic lock) | Giữ riêng một dòng cho đến khi xong; người khác chờ |
| 16 | Advisory lock | Ổ khóa đặt theo "tên" tự chọn, không gắn dòng cụ thể |
| 17 | Idempotency key | Mã duy nhất cho một thao tác: gửi lại nhiều lần vẫn chỉ tính một lần |
| 18 | Session (phiên) | "Thẻ ra vào" server nhớ sau khi đăng nhập |
| 19 | Cookie | Mảnh dữ liệu trình duyệt giữ để mang thẻ phiên theo |
| 20 | BCrypt | Cách băm mật khẩu một chiều, có muối, cố ý chậm để khó dò |
| 21 | Hash (băm) | Biến dữ liệu thành chuỗi cố định, không đảo ngược được (SHA-256 cho token QR) |
| 22 | CSRF | Trang độc mạo danh bạn gửi lệnh; chặn bằng header bắt buộc + kiểm Origin |
| 23 | Session fixation | Kẻ gian gài sẵn mã phiên; chặn bằng đổi mã khi đăng nhập |
| 24 | RBAC (phân quyền theo vai trò) | Quyền gắn với vai trò, không gắn từng người |
| 25 | CORS | Luật trình duyệt cho phép trang nào được gọi API nào |
| 26 | Snapshot | Bản chụp giá trị lúc bán để lịch sử không đổi khi giá đổi |
| 27 | OTP | Mã dùng một lần 6 số gửi qua email |
| 28 | Mailpit | Hộp thư giả khi chạy máy cá nhân |
| 29 | Docker | Đóng gói ứng dụng + môi trường chạy thành "hộp" chạy ở đâu cũng giống nhau |
| 30 | JAR | File đóng gói toàn bộ backend + giao diện, chạy bằng `java -jar` |
| 31 | Mermaid | Cú pháp vẽ sơ đồ bằng chữ (dùng trong tài liệu này) |

---

# 11. 25 CÂU HỎI HỘI ĐỒNG CÓ THỂ HỎI

1. **Vì sao chọn PostgreSQL?** Cần giao dịch và khóa mạnh: code dùng khóa dòng và `pg_advisory_xact_lock` để bán hàng/trừ kho đồng thời không sai; miễn phí, phổ biến, Neon/Render hỗ trợ sẵn.
2. **Mật khẩu lưu thế nào?** Băm BCrypt một chiều có muối (`SecurityConfig`); cột `employees.password` chỉ chứa chuỗi băm, và Entity đánh dấu `WRITE_ONLY` nên không bao giờ trả ra giao diện.
3. **Hai người cùng đặt/bán một lúc thì sao?** Khóa theo khóa thanh toán (advisory lock) + khóa dòng nguyên liệu theo thứ tự id (tránh kẹt chéo) + khóa duy nhất `idempotency_key` làm lưới an toàn cuối.
4. **Bấm thanh toán 2 lần có tạo 2 đơn không?** Không: cùng `idempotencyKey` → trả lại đơn cũ.
5. **Giao diện gửi giá sai thì sao?** Backend lấy giá từ CSDL và tự tính tổng; giá phía trình duyệt chỉ để hiển thị.
6. **Vì sao thanh toán xong chưa trừ kho?** Đơn chưa pha thì nguyên liệu chưa dùng; hệ thống "giữ chỗ" để không bán quá hàng, và trừ thật khi Hoàn thành (`stock_deducted`).
7. **Có 2 kho là sao?** `quantity` = kho lưu trữ, `bar_quantity` = khu pha chế; xuất kho chuyển từ lưu trữ sang quầy, bán chỉ trừ ở quầy.
8. **Trừ kho có bị trừ 2 lần không?** Không: kiểm cờ `stock_deducted` và có sẵn giao dịch SALE chưa; ghi trong cùng giao dịch.
9. **QR có tự biết tiền về không?** Không. QR là ảnh ngân hàng cố định của chủ quán; nhân viên **xác nhận thủ công**. Hệ thống kiểm token, hạn, trạng thái và số tiền khớp đơn, nhưng **không đối soát ngân hàng**.
10. **Vì sao chỉ lưu băm token QR?** Lộ CSDL cũng không dùng lại được token.
11. **Phân quyền làm ở đâu?** Ở backend (`SecurityConfig`), không chỉ ẩn nút; gọi trái quyền ra 403.
12. **Tài khoản bị khóa mà vẫn đang đăng nhập thì sao?** `SessionGuardFilter` kiểm lại mỗi yêu cầu: không còn `active` hoặc đổi quyền/mật khẩu là bị đá ra.
13. **Chống dò mật khẩu thế nào?** Sai 5 lần/(username+IP) khóa 5 phút; luôn chạy BCrypt để không lộ tên có tồn tại.
14. **CSRF là gì, chống ra sao?** Trang độc gửi lệnh thay bạn; chặn bằng header `X-BeanFlow-Request` bắt buộc và kiểm `Origin` = `Host`; cookie còn SameSite=Lax.
15. **Tại sao không dùng React/framework?** Giao diện vừa phải, JS thuần chạy một trang đủ dùng, gói chung vào một JAR, ít phụ thuộc. (Hạn chế: `app.js` dài ~2000 dòng, khó bảo trì hơn.)
16. **Báo cáo doanh thu tính từ đâu?** Đơn có `paid_at` trong kỳ (trừ CANCELLED) + đơn QR đã xác nhận tính theo `confirmed_at` − hoàn tiền; giá vốn từ snapshot, chỉ quản lý thấy.
17. **Vì sao giá vốn lưu snapshot?** Giá nguyên liệu đổi theo thời gian; chụp lúc bán thì báo cáo cũ không bị lệch.
18. **AI có đọc được cả CSDL không?** Không. Backend chỉ gửi số liệu tổng hợp qua `StatsService`, đã lọc theo quyền; AI không có công cụ ghi/chạy SQL.
19. **Khóa API Gemini có lộ không?** Chỉ ở backend (biến môi trường), không gửi xuống trình duyệt, không nằm trong repo.
20. **Sao báo cáo nói 18 bảng mà CSDL có 23?** 18 là bảng nghiệp vụ lõi; 5 bảng còn lại là bảng hỗ trợ (email xác minh, OTP, giữ chỗ nguyên liệu, giá vốn, chat AI…). Các bảng cũ của giai đoạn trước đã được xóa.
21. **Tại sao `ddl-auto=validate`?** Để Hibernate chỉ kiểm bảng khớp code, **không tự sửa cấu trúc** CSDL thật — tránh mất dữ liệu.
22. **OTP an toàn không?** OTP chỉ lưu băm, hết hạn, sai tối đa 5 lần, giới hạn tần suất; token đặt lại dùng một lần.
23. **Triển khai thế nào?** Docker 2 giai đoạn lên Render, CSDL trên Neon, cấu hình qua biến môi trường; tắt `LoopbackOnlyFilter` vì chạy sau proxy.
24. **Hạn chế của hệ thống?** QR chưa đối soát ngân hàng; không có hủy đơn/đổi trả đầy đủ (chỉ hoàn tiền cho quản lý); ảnh tải lên mất trên Render miễn phí; OTP chưa gửi email thật ngoài Mailpit; bảng cũ chưa dọn.
25. **Hướng phát triển?** Kết nối API ngân hàng/cổng thanh toán để tự đối soát QR; lưu ảnh lên dịch vụ lưu trữ; SMTP thật; dọn bảng cũ; tách `app.js` thành module; ứng dụng di động; báo cáo nâng cao.

---

# 12. TÓM TẮT MỘT TRANG ĐỂ HỌC THUỘC

**BeanFlow = web quản lý quán cà phê**: bán hàng (POS), đơn, thực đơn, công thức, kho, khu pha chế, nhân viên, báo cáo, AI.

**Công nghệ:** Java 17 + Spring Boot 3.4.4 · PostgreSQL · HTML/CSS/JS thuần · Docker · Render + Neon.

**Kiến trúc:** Trình duyệt → `app.js` → API `/api/...` → (bộ lọc bảo mật) → **Controller → Service → Repository → PostgreSQL**.

**4 vai trò:** Quản lý (tất cả) · Thu ngân (bán, thanh toán, QR, báo cáo) · Pha chế (đổi trạng thái, xuất/nhập kho) · Phục vụ (bán, trạng thái, xuất kho).

**CSDL:** 23 bảng (đều được code dùng), trong đó 18 bảng lõi như báo cáo. Bảng chính: `customer_orders` ← `order_items` → `products`; `recipes` → `recipe_items` → `ingredients`; `stock_transactions`; `internal_qr_confirmations`.

**Luồng đơn tiền mặt:** giỏ → validate → checkout (khóa chống trùng) → đơn **PENDING** + **giữ chỗ nguyên liệu** + giá vốn → pha → **COMPLETED mới trừ kho** (SALE).

**QR:** ảnh ngân hàng cố định + nhân viên **xác nhận thủ công**; token chỉ lưu băm; hạn 30 phút; kiểm khớp tiền.

**Kho 2 tầng:** lưu trữ (`quantity`) → xuất sang pha chế (`bar_quantity`) → bán trừ ở pha chế.

**Bảo mật (7 điều):** BCrypt · khóa sau 5 lần sai · đổi session id · phân quyền backend · chống CSRF (header + Origin) · kiểm lại phiên mỗi yêu cầu · khóa chống trùng + khóa dòng.

**Tính năng riêng:** AI Gemini (backend giữ khóa, không đụng CSDL, 5/phút–100/ngày) · OTP quên mật khẩu (băm, 5 lần, Mailpit khi chạy máy).

**Hạn chế nói thẳng:** QR không đối soát ngân hàng · không có hủy đơn · OTP thật cần SMTP · ảnh mất trên Render miễn phí · còn bảng cũ không dùng.

---

# 13. PHỤ LỤC: CHỖ KHÓ GIẢI THÍCH / DỄ BỊ VẶN

| Chỗ | Vì sao khó | Nên nói thế nào |
|---|---|---|
| 23 bảng vs 18 bảng trong báo cáo | Hội đồng thấy nhiều hơn báo cáo | 18 là bảng lõi; 5 bảng hỗ trợ (OTP, email xác minh, giữ chỗ, giá vốn, chat AI) — mục 3.3 |
| `paid_at` rỗng với đơn QR | Doanh thu QR tính theo `confirmed_at`, dễ nhầm | Hai nguồn doanh thu: tiền mặt theo `paid_at`, QR theo `confirmed_at` (mục 5.5) |
| Thanh toán nhưng chưa trừ kho | Thấy "đã bán" mà kho chưa giảm | Giữ chỗ lúc trả tiền, trừ thật lúc Hoàn thành |
| QR "xác nhận" chứ không tự động | Có thể bị coi là kém an toàn | Nói thẳng: xác nhận thủ công của nhân viên, chưa đối soát ngân hàng; đã có khóa số tiền/hạn/trạng thái |
| Hạn QR 30 phút vẫn còn trong code | Báo cáo đã bỏ nhắc tới nhưng code vẫn có `expires_at` | Chuẩn bị nói rõ: là cơ chế an toàn của phiên; hủy sau 30 phút hiển thị "Đã hủy thanh toán" |
| Hủy đơn / hoàn tiền | App không có "hủy đơn" đã thanh toán; chỉ hủy phiên QR chưa xác nhận và hoàn tiền (quản lý) | Đừng nói "hệ thống có hủy đơn" |
| `LoopbackOnlyFilter` | Mô tả "chỉ truy cập từ máy chủ" mâu thuẫn với việc triển khai mạng | Bật mặc định (an toàn máy cá nhân); tắt bằng biến môi trường khi chạy sau proxy |
| Khóa đồng thời (advisory lock + khóa dòng) | Phần kỹ thuật nhất, dễ bị hỏi sâu | Nhớ ví dụ: hai thu ngân bấm cùng lúc; khóa theo thứ tự id để không kẹt chéo |
| `app.js` ~2000 dòng một file | Khó bảo trì | Thừa nhận; hướng phát triển: tách module |
| Triển khai Render/Neon | Docker chưa build thử, nhập SQL chưa chạy thử trong phiên này; file dump từ PostgreSQL 18 có thể cần Neon phiên bản mới | Chạy thử trước ngày bảo vệ; nếu không kịp, trình bày bản chạy máy cá nhân |
| File `database/beanflow.sql` chứa hash mật khẩu 4 tài khoản mẫu + đơn thật | Rò rỉ nếu đưa lên GitHub công khai | Dùng kho riêng (private) hoặc loại dữ liệu trước khi đẩy |
| Kết quả kiểm thử TC03/TC04/TC06, ảnh 3.12–3.14 trong báo cáo | Cần chạy lại, ảnh cũ | Chạy lại trước khi bảo vệ |
