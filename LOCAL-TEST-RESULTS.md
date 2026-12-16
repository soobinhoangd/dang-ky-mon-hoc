# Kết quả kiểm thử local

Dự án: D:\KI1NAM3\dang-ky-mon-hoc
Ngày chạy lại: 2026-12-16

## Build và kiểm thử nghiệp vụ

- Build Java: PASS.
- 10 kiểm thử nghiệp vụ: PASS, gồm xử lý lần đầu, bỏ qua event trùng, cộng học phí một lần, từ chối cùng event ID nhưng khác nội dung và rollback, lưu chống trùng sau restart DB, đăng ký môn mới, từ chối tín chỉ không hợp lệ, đơn giá mặc định 500.000 VND và đơn giá cấu hình tùy chọn.

## Kiểm thử tích hợp với RabbitMQ

- 5 tình huống theo đề: PASS.
- Q1: Email, Học phí và Thời khóa biểu nhận cùng sự kiện qua queue riêng.
- Q2: 9 thông báo qua queue dùng chung cho tổng cộng 9 lượt xử lý, không phải 27 bản. Lần chạy này mỗi subscriber xử lý 3.
- Q3: Khi Học phí dừng, queue giữ đủ 5 thông báo; sau khi chạy lại, xử lý đủ.
- Q4: Thêm subscriber Thống kê nhận sự kiện mới mà không sửa publisher.
- Q5: Gửi lại event sau khi khởi động lại Học phí được ghi DUPLICATE_SKIPPED; tổng vẫn là 10.500.000 VND cho 7 môn thử, mỗi môn 3 tín chỉ.

Log chi tiết: logs/it-b3a72765/RESULTS.txt và các file log trong cùng thư mục.

## Kiểm tra web

- GET http://127.0.0.1:8080/api/state: HTTP 200.
- API trả giá trị `pricePerCredit=500000`; web lấy giá này để hiển thị đơn giá và tổng học phí.
- Web hiện chạy tại http://127.0.0.1:8080.

Để chạy lại toàn bộ kiểm thử: `.\test.ps1 -Integration` trong PowerShell ở thư mục dự án.

## Script khởi động và dừng

- start-local.ps1 và stop-local.ps1 đã được PowerShell parser xác nhận cú pháp hợp lệ.
- Chưa chạy trực tiếp hai script trong sandbox này vì Docker Desktop named pipe bị chặn với các tiến trình công cụ; chạy chúng trong PowerShell Windows của máy bạn để quản lý Docker và các tiến trình Java.

