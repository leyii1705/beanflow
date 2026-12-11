> **Chạy project:** Dùng `npm run dev`, `npm start` hoặc `run.cmd` để khởi động Spring Boot tại **http://localhost:8080**. Cần JDK 17+, Maven và PostgreSQL đang chạy. Project đã bỏ server Vite riêng. `npm run build` đóng gói ứng dụng Java vào `backend/target`.
# BeanFlow — Website quản lý tiệm cà phê

Ứng dụng được xây dựng theo đề cương đồ án, gồm frontend thuần **HTML/CSS/JavaScript**, backend **Java 17 + Spring Boot 3** và cơ sở dữ liệu **PostgreSQL**.

## Chức năng

- Dashboard doanh thu, số đơn, giá trị đơn trung bình và cảnh báo kho
- Bán hàng, giỏ hàng, tạo đơn, thanh toán tiền mặt hoặc chuyển khoản QR ngân hàng
- Đồng bộ trạng thái đơn cho thu ngân và nhân viên pha chế
- Quản lý món, danh mục, giá và trạng thái bán
- Quản lý nguyên liệu, nhập/xuất kho, chặn xuất vượt tồn, hạn sử dụng
- Quản lý nhân viên và phân quyền `MANAGER`, `CASHIER`, `BARISTA`, `SERVER`
- Tra cứu hóa đơn và báo cáo kinh doanh

## Yêu cầu môi trường

- JDK 17 trở lên
- Maven 3.9 trở lên
- PostgreSQL 15/16, hoặc Docker Desktop
- VS Code với Extension Pack for Java

## Chạy nhanh trong VS Code

1. Mở thư mục dự án bằng VS Code.
2. Khởi động PostgreSQL:

   ```bash
   docker compose up -d
   ```

3. Mở terminal và chạy backend:

   ```bash
   cd backend
   mvn spring-boot:run
   ```

4. Mở `http://localhost:8080`.

Spring Boot phục vụ trực tiếp `index.html`, `styles.css` và `app.js`; không cần chạy thêm frontend server.

## Tài khoản mẫu

| Vai trò | Tên đăng nhập | Mật khẩu |
|---|---|---|
| Quản lý | `manager` | `123456` |
| Thu ngân | `cashier` | `123456` |
| Pha chế | `barista` | `123456` |
| Phục vụ | `server` | `123456` |

Mở `http://localhost:8080` để đăng nhập. Ứng dụng yêu cầu đăng nhập lại khi tải trang; API dùng header xác thực riêng để tránh hộp thoại đăng nhập của trình duyệt.

Để nạp dữ liệu demo vào database đã có schema bằng SQL, chạy `backend/database/seed-demo-data.sql` bằng `psql`. Script chỉ thêm bản ghi còn thiếu, giữ nguyên tồn kho và dữ liệu hiện có.

```bash
curl -u manager:123456 http://localhost:8080/api/dashboard
curl -u cashier:123456 http://localhost:8080/api/products
```

## Cấu hình PostgreSQL

Mặc định ứng dụng dùng:

```properties
DB_URL=jdbc:postgresql://localhost:5432/beanflow
DB_USERNAME=postgres
DB_PASSWORD=postgres
```

Có thể đổi bằng biến môi trường trước khi chạy. Hibernate tự tạo/cập nhật bảng. Dữ liệu mẫu được thêm theo từng bản ghi còn thiếu ở lần chạy đầu và có thể bật/tắt bằng `SEED_DATA` (`true` mặc định). Không xóa dữ liệu hiện có.

## API chính

| Method | Endpoint | Chức năng |
|---|---|---|
| GET/POST/PUT/DELETE | `/api/products` | Quản lý món |
| GET/POST | `/api/employees` | Quản lý nhân viên |
| GET | `/api/inventory` | Xem tồn kho |
| POST | `/api/inventory/transactions` | Nhập/xuất kho |
| GET/POST | `/api/orders` | Xem/tạo đơn |
| POST | `/api/orders/{id}/pay` | Thanh toán đơn |
| PATCH | `/api/orders/{id}/status` | Cập nhật trạng thái pha chế |
| GET | `/api/dashboard` | Số liệu tổng quan |

Ví dụ tạo đơn:

```bash
curl -u cashier:123456 -X POST http://localhost:8080/api/orders \
  -H "Content-Type: application/json" \
  -d '{"orderType":"TAKEAWAY","items":[{"productId":1,"quantity":2}]}'
```

## Cấu trúc

```text
.
├── index.html               # Frontend HTML
├── public/
│   ├── styles.css
│   └── app.js
├── backend/
│   ├── pom.xml
│   └── src/main/
│       ├── java/            # Controller, service, repository, entity
│       └── resources/
└── docker-compose.yml       # PostgreSQL
```

## Bán hàng, size và trừ kho tự động

- **Bán hàng:** món nước (Cà phê, Trà trái cây, Đá xay) bắt buộc chọn size S/M/L; bánh ngọt không phân size. Quy trình: chọn món → chọn size → Thanh toán → chọn Tiền mặt/Chuyển khoản → Xác nhận → hệ thống tự xuất bill PDF.
- **Giá size:** món nước chưa có giá size được tự bổ sung khi khởi động: S = giá bán, M = +5.000₫, L = +10.000₫. Sửa lại tại Thực đơn > Sửa món.
- **Công thức pha chế** (Quản lý > Công thức pha chế): chọn món, chọn size, chọn nguyên liệu và định lượng; đơn vị lấy theo đơn vị kho. Lưu = tạo phiên bản mới và áp dụng ngay.
- **Tự động trừ định lượng:** khi đơn được thanh toán (tiền mặt hoặc chuyển khoản QR), kho trừ nguyên liệu theo công thức của đúng món + size. Nếu size chưa có công thức riêng thì dùng công thức chung của món; món không có công thức thì không trừ kho. Kho không đủ thì không cho thanh toán. Hủy đơn đã thanh toán sẽ hoàn lại nguyên liệu. Mỗi lần trừ/hoàn đều ghi phiếu xuất/nhập kho.
- Đã bỏ: AI & dữ liệu, cơ sở vật chất, bảo trì & sự cố, ca & đối soát, lô nguyên liệu (FEFO), nhật ký hệ thống (audit). Bảng cũ trong PostgreSQL không bị xóa.

### Chạy mà không cần Docker Desktop

Cài PostgreSQL 15/16 và Maven 3.9+ trên Windows, tạo cơ sở dữ liệu `beanflow`, đặt biến môi trường `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, sau đó chạy trong thư mục `backend`:

```powershell
mvn spring-boot:run
```

`application.properties` nhận mật khẩu PostgreSQL qua `DB_PASSWORD`; seed dữ liệu demo bật mặc định và có thể tắt bằng `SEED_DATA=false`.

**Giới hạn quan trọng:** Đây là bản nâng cấp từng phần; không phải bản đạt đủ toàn bộ 11 module trong tài liệu Word. Còn thiếu xuất bill PDF, báo cáo PDF, báo cáo nhiều loại, các công cụ AI/LLM thực, quản lý thu/chi ca, đa đơn vị công thức, tự động tích hợp với toàn bộ POS hiện tại, migration versioned và kiểm thử tích hợp PostgreSQL. Không sử dụng trên dữ liệu kinh doanh thật khi chưa kiểm thử đầy đủ.

