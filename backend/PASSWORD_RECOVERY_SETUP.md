# Khôi phục mật khẩu qua email

Mặc định chức năng bị tắt. Không có email nhân viên nào được tự liên kết sau migration.
Để bật, quản trị viên cấu hình biến môi trường cho tiến trình BeanFlow (không commit giá trị bí mật):

- `APP_PASSWORD_RECOVERY_ENABLED=true`
- `APP_PASSWORD_RECOVERY_SECRET`: khóa ngẫu nhiên riêng, tối thiểu 32 byte, được lưu trong bộ quản lý bí mật; không dùng mật khẩu SMTP làm khóa.
- `APP_PASSWORD_RECOVERY_SENDER`: địa chỉ gửi được nhà cung cấp SMTP cho phép.
- `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`: cấu hình SMTP thật hỗ trợ xác thực và STARTTLS. Mặc định ứng dụng yêu cầu STARTTLS, xác thực và có timeout.

Sau khi khởi động lại, quản lý mở sửa nhân viên, chọn **Xác minh email khôi phục**, nhập email thuộc nhân viên và yêu cầu mã. Chỉ khi nhập đúng mã gửi tới email, hệ thống mới liên kết email đó với tài khoản. Người dùng sau đó có thể chọn **Quên mật khẩu?** tại màn hình đăng nhập.

Không đưa khóa, mật khẩu SMTP, OTP hoặc token đặt lại vào mã nguồn, log hay cuộc trò chuyện. Không có bảo đảm gửi email thật nếu chưa cấu hình và kiểm thử máy chủ SMTP thật. Mã OTP và token đặt lại hết hạn sau 5 phút. Đổi mật khẩu vô hiệu thông tin xác thực cũ vì mỗi yêu cầu API đều được kiểm tra lại bằng BCrypt.

## Kiểm thử cục bộ bằng Mailpit trên Windows

Mailpit chỉ giữ thư thử trên máy, không gửi thư đến hộp thư của nhân viên. Tải bản Windows từ [hướng dẫn cài đặt Mailpit chính thức](https://mailpit.axllent.org/docs/install/), giải nén và đưa `mailpit.exe` vào PATH. Kiểm tra cổng trước khi dùng:

```powershell
netstat -ano -p tcp | Select-String ':(1025|8025)\s'
.\tools\run-mailpit-local.ps1
```

Script sẽ dừng nếu một trong hai cổng đã có tiến trình lắng nghe; không tự dừng dịch vụ khác. Nó chạy Mailpit với SMTP `127.0.0.1:1025` và giao diện `127.0.0.1:8025` (không mở ra Internet). Truy cập `http://localhost:8025` từ chính máy tính.

Chỉ để kiểm thử trên máy cục bộ, khởi động BeanFlow với Spring profile `mailpit`, đồng thời đặt `BEANFLOW_MAILPIT_OTP_ENABLED=true` và `BEANFLOW_MAILPIT_OTP_SECRET` là một khóa bí mật ngẫu nhiên tối thiểu 32 byte. Profile này dùng SMTP loopback không xác thực và không TLS; backend chỉ cho phép chế độ này với địa chỉ `127.0.0.1`, cổng `1025` và cấu hình cục bộ tương ứng. Không dùng profile này cho email thật hay trong môi trường công khai.

Sau khi Mailpit đã chạy, dừng đúng backend BeanFlow đang chiếm cổng 8080 rồi chạy trong PowerShell từ thư mục project (cần có `DB_PASSWORD` trong môi trường hoặc `.env` hiện có):

```powershell
$env:BEANFLOW_MAILPIT_OTP_ENABLED='true'
$secretBytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($secretBytes)
$env:BEANFLOW_MAILPIT_OTP_SECRET = [Convert]::ToBase64String($secretBytes)
java -jar backend/target/beanflow-recorded-mailpit-20261120.jar --spring.profiles.active=mailpit --server.port=8080 --server.address=0.0.0.0 --spring.datasource.url=jdbc:postgresql://localhost:5432/beanflow --app.internal-acknowledgement.enabled=true --app.seed-data=false --app.startup-upgrade=false --app.initialize-sizes=false
```

Địa chỉ `192.168.1.9` là IP LAN đã quan sát tại thời điểm chuẩn bị; kiểm tra lại bằng `ipconfig` và thay nếu mạng thay đổi. Không giữ tham số `--app.password-recovery.enabled=false` của tiến trình hiện tại khi bật profile Mailpit: tham số dòng lệnh có ưu tiên cao hơn cấu hình profile. Khóa chỉ tồn tại trong cửa sổ PowerShell đó; sau khi đổi khóa hoặc khởi động với khóa khác, các OTP/token đang chờ sẽ không còn hợp lệ.

Trong trang quản lý nhân viên, quản lý phải yêu cầu mã xác minh email rồi nhập mã nhận được trong Mailpit. Sau khi email đã liên kết và xác minh, kiểm thử **Quên mật khẩu?**; mã xuất hiện trong Mailpit, không xuất hiện trong phản hồi API. Không tự gắn email thử vào tài khoản đang sử dụng.
