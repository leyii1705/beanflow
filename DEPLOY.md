# Hướng dẫn deploy BeanFlow lên Render (Docker) + Neon (PostgreSQL)

Kiến trúc: Render chạy một container Docker (Spring Boot, phục vụ luôn giao diện HTML/CSS/JS), Neon cung cấp PostgreSQL.
Frontend gọi API bằng đường dẫn tương đối (`/api/...`) nên chạy được trên mọi domain, không cần sửa.

## 0. Trước khi bắt đầu

- Đẩy project lên GitHub. File `.gitignore` đã loại `.env`, `backups/`, `runtime/`, `uploads/`, `*.docx`, `*.jar`.
  **Không commit `.env`** (chứa mật khẩu DB và API key).
- `database/beanflow.sql` chứa cả dữ liệu thật (tài khoản nhân viên với mật khẩu đã băm BCrypt, đơn hàng...). Nên để repository ở chế độ **Private**.
- Có thể xóa `docker-compose.yml`, `run.cmd`, `*.cmd` nếu không dùng; chúng không ảnh hưởng đến deploy.

## 1. Tạo database trên Neon

1. Vào https://neon.tech, đăng nhập, bấm **New Project**.
2. Chọn phiên bản Postgres mới nhất có sẵn (file SQL xuất từ PostgreSQL 18; nếu Neon chỉ có bản thấp hơn và import báo lỗi cú pháp, xem mục Khắc phục).
3. Đặt tên database là **`beanflow`** (Project → Databases → New Database nếu mặc định là `neondb`).
   Dùng đúng tên `beanflow` thì không cần cấu hình thêm cho tính năng xác nhận QR (xem bảng biến môi trường).
4. Ở trang **Connection Details** lấy: Host, Database, User (Role), Password.
   Nên chọn kết nối **trực tiếp** (tắt "Pooled connection") vì ứng dụng dùng khóa tư vấn PostgreSQL.

## 2. Import dữ liệu vào Neon

Cách 1 - dùng `psql` (khuyến nghị):

```
psql "postgresql://<user>:<password>@<host>/beanflow?sslmode=require" -f database/beanflow.sql
```

Cách 2 - Neon SQL Editor: mở `database/beanflow.sql`, dán toàn bộ nội dung (file khoảng 1,1 MB; nếu editor chậm thì dùng cách 1).

Kiểm tra: `select count(*) from employees;` phải ra số nhân viên (4 tài khoản mẫu: manager, cashier, barista, server).

File SQL đã bỏ dữ liệu của hai bảng `password_recovery_challenges` và `ai_chat_messages` (chỉ giữ cấu trúc).

## 3. Tạo Web Service trên Render

1. https://render.com → **New +** → **Web Service** → chọn repository GitHub của project.
2. **Runtime/Language**: **Docker**. **Dockerfile Path**: `./Dockerfile`. **Docker Build Context Directory**: `.` (thư mục gốc, vì `pom.xml` nằm trong `backend/` nhưng build còn dùng `index.html` và `public/` ở gốc).
3. **Instance Type**: Free.
4. Mục **Health Check Path**: `/` (tùy chọn).

## 4. Biến môi trường trên Render (Environment)

| Biến | Bắt buộc | Giá trị / ví dụ |
|---|---|---|
| `DB_URL` | có | `jdbc:postgresql://<host>/beanflow?sslmode=require` (host dạng `ep-xxxx.<region>.aws.neon.tech`) |
| `DB_USER` | có | user của Neon |
| `DB_PASS` | có | mật khẩu của Neon |
| `FRONTEND_URL` | có | `https://<ten-app>.onrender.com` (domain Render của bạn, không có dấu `/` cuối) |
| `GEMINI_API_KEY` | không | API key Gemini nếu muốn dùng trợ lý AI; không có thì chức năng AI báo lỗi cấu hình |
| `INTERNAL_QR_DATABASE` | chỉ khi tên DB khác `beanflow` | tên database thật trên Neon |
| `GEMINI_MODEL` | không | mặc định `gemini-3.5-flash-lite` |

Render tự cấp `PORT`; ứng dụng đọc qua `server.port=${PORT:8080}`.
Các biến sau đã được đặt sẵn trong `Dockerfile`, không cần nhập: `LOOPBACK_ONLY=false`, `FORWARD_HEADERS_STRATEGY=framework`, `INTERNAL_QR_ENABLED=true`, `SEED_DATA=false`, `TZ=Asia/Ho_Chi_Minh`.

Không bao giờ ghi mật khẩu/API key vào code; chỉ nhập ở mục Environment của Render.

## 5. Deploy

Bấm **Create Web Service**. Lần build đầu mất khoảng 5-10 phút (Maven tải thư viện). Khi log hiện `Started CoffeeManagementApplication` là xong.
Mở `https://<ten-app>.onrender.com` và đăng nhập bằng tài khoản mẫu trong dữ liệu đã import.
**Hãy đổi mật khẩu các tài khoản mẫu ngay sau khi deploy**, vì ứng dụng giờ mở ra Internet.

## Ghi chú quan trọng

- **Truy cập từ xa:** bản chạy local chỉ nhận request từ chính máy quán (`LoopbackOnlyFilter`). Với deploy, Dockerfile đặt `LOOPBACK_ONLY=false` để nhận request từ mạng; mặc định khi chạy local vẫn là `true`, không đổi.
- **`ddl-auto`:** đang là `validate` (giữ nguyên). Hibernate chỉ kiểm tra bảng/cột khớp với entity, không tạo hoặc sửa bảng nên không thể làm hỏng dữ liệu production. Đừng đổi sang `update`/`create`; thay đổi cấu trúc bảng nên chạy bằng script SQL trên Neon.
- **Ảnh sản phẩm tải lên** lưu trong thư mục `uploads/products` của container; ổ đĩa Render free **không giữ lại** sau mỗi lần deploy/restart. Ảnh tải lên sẽ mất; cần dùng đĩa bền (gói trả phí) hoặc lưu ảnh ở dịch vụ ngoài nếu cần giữ lâu dài.
- **Khôi phục mật khẩu bằng OTP:** bản local dùng Mailpit (không gửi email thật). Trên Render chưa có SMTP nên tính năng này tắt cho đến khi cấu hình `spring.mail.*` và `app.password-recovery.*`.
- **Gói Free của Render** tự ngủ sau ~15 phút không có truy cập (lần mở đầu chậm ~30-60 giây). Neon cũng tự tạm dừng khi không dùng nên lần truy vấn đầu có thể chậm vài giây.
- **Múi giờ:** container chạy `Asia/Ho_Chi_Minh` để báo cáo theo ngày không bị lệch 7 giờ so với giờ Việt Nam.

## Khắc phục

- `403` khi mở trang: kiểm tra `LOOPBACK_ONLY=false` (đã đặt trong Dockerfile; build lại nếu bạn dùng image cũ).
- Đăng nhập báo `CSRF` hoặc 403 khi thao tác: kiểm tra `FRONTEND_URL` đúng domain Render (có `https://`).
- Lỗi kết nối DB (`SSL`, `timeout`): `DB_URL` phải có `?sslmode=require`; kiểm tra host/user/password, thử lại sau vài giây nếu Neon đang đánh thức.
- Lỗi `Schema-validation: missing table/column`: chưa import `database/beanflow.sql` hoặc import sai database.
- Import SQL báo lỗi cú pháp (ví dụ do khác phiên bản Postgres): tạo project Neon với phiên bản Postgres mới nhất, hoặc báo lại để xuất file tương thích.
- Chức năng xác nhận QR báo 404: kiểm tra `INTERNAL_QR_ENABLED=true` và `INTERNAL_QR_DATABASE` khớp tên database.
- Build Docker chạy thử trên máy có Docker: `docker build -t beanflow .` rồi chạy với `-e DB_URL=... -e DB_USER=... -e DB_PASS=... -e FRONTEND_URL=http://localhost:8080 -p 8080:8080`.
