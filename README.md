# Đăng ký môn học — Java + RabbitMQ (chỉ local)

## Chạy nhanh

Yêu cầu: Java 17 trở lên, Docker Desktop. Dự án đã build bằng Java 24. Không cần Maven.

Từ PowerShell, dùng các lệnh dưới đây để khởi động hoặc dừng toàn bộ local. File CMD gọi PowerShell với Bypass chỉ trong tiến trình đó, không thay đổi policy của máy:

```powershell
.\start-local.cmd
.\stop-local.cmd
```

Lệnh khởi động đợi RabbitMQ và từng chương trình báo sẵn sàng; log ghi tại logs/. Nếu web của dự án đã chạy ở cổng 8080, script nhận diện và dùng lại nó. Lệnh dừng kết thúc các tiến trình do script tạo và dừng RabbitMQ, vẫn giữ dữ liệu. Web đã được mở thủ công từ trước cần dừng bằng Ctrl+C trong cửa sổ PowerShell ban đầu.

Mở PowerShell tại thư mục dự án nếu muốn chạy từng chương trình riêng:

```powershell
cd D:\KI1NAM3\dang-ky-mon-hoc
docker compose up -d
.\build.ps1
```

Sau khi RabbitMQ sẵn sàng, mở 4 cửa sổ PowerShell **ở thư mục dự án**, mỗi cửa sổ chạy một lệnh:

```powershell
.\run.ps1 web
.\run.ps1 email
.\run.ps1 tuition
.\run.ps1 timetable
```

Web: http://127.0.0.1:8080 — RabbitMQ: http://127.0.0.1:15672 (guest / guest).
Dùng Ctrl+C trong cửa sổ tương ứng để dừng một chương trình.

Nếu PowerShell chặn script, dùng lệnh cho riêng tiến trình hiện tại:

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1 web
```

Email chỉ in log, không gửi thư thật. Đơn giá mặc định 500.000 VND/tín chỉ; có thể đổi bằng biến môi trường TUITION_PRICE_PER_CREDIT trước khi chạy các tiến trình Java. Nếu đổi giá, đặt cùng giá cho tất cả cửa sổ. Ví dụ: $env:TUITION_PRICE_PER_CREDIT="250000".
Dữ liệu SQLite nằm ở data/. Mỗi chức năng có DB riêng. Mỗi sinh viên/môn chỉ được ghi một lượt đăng ký; đây là quy ước nghiệp vụ bổ sung bên cạnh chống trùng event_id.

## Kiến trúc

- App web: nhận đăng ký HTTP, phát JSON vào exchange fanout durable `course.registration`.
- Ba subscriber là ba tiến trình Java riêng, mỗi tiến trình dùng một queue durable: `course.email`, `course.tuition`, `course.timetable`.
- Queue không exclusive, không auto-delete. Publisher tạo/bind ba queue cốt lõi trước khi gửi.
- Message persistent, publisher confirms; subscriber manual ACK sau transaction SQLite.
- Subscriber ghi event_id và kết quả trong cùng transaction. Gửi lại cùng ID/nội dung sẽ ghi DUPLICATE_SKIPPED, không cộng tiền.
- Thêm stats bằng queue riêng; không thay đổi publisher. Stats chỉ nhận sự kiện phát sau khi queue đã bind, không tự lấy lịch sử cũ.
- Chế độ Shared dùng exchange/queue demo riêng, tránh ảnh hưởng ba queue bình thường.
- JSON sai bị reject; bản demo không có DLQ. Lỗi xử lý khác được requeue. Chưa triển khai outbox/retry có giới hạn; đây là bài thực hành local.
- Publisher lưu lịch sử sau broker confirm. Nếu tiến trình lỗi đúng giữa confirm và lưu lịch sử, message có thể đã được phát nhưng chưa hiện trên web; không có transaction phân tán giữa SQLite và RabbitMQ.

## Kiểm thử tự động

```powershell
.\test.ps1
.\test.ps1 -Integration
```

Lệnh đầu chạy 8 kiểm thử xử lý dữ liệu không cần broker. Lệnh thứ hai còn chạy cả 5 tình huống qua RabbitMQ thật. Kiểm thử tích hợp tạo prefix exchange/queue riêng và DB riêng dưới logs/it-*/; kết thúc sẽ dừng các tiến trình test và xóa riêng topology test. Không xóa dữ liệu demo. RESULTS.txt và log subscriber được giữ lại để đối chiếu.

## Demo và ảnh bằng chứng cho 5 câu

### Câu 1 — Một đăng ký, cả ba nhận

Bật web và ba subscriber. Đăng ký SV001 / CTDL / 3 tín chỉ. Chờ cập nhật web: Email có sự kiện, học phí SV001 tăng 1.500.000 VND, TKB có CTDL. Chụp web và các log có cùng event_id.

Trả lời: Có, exchange fanout sao chép message đến từng queue riêng đã bind; mỗi chức năng nhận một bản.

### Câu 2 — Ba chương trình dùng chung queue

Mở ba cửa sổ, chạy:

```powershell
.\run.ps1 email -Shared
.\run.ps1 tuition -Shared
.\run.ps1 timetable -Shared
```

Phát 9 message thử từ một PowerShell khác:

```powershell
1..9 | ForEach-Object {
 $body=@{event_id="shared-$([guid]::NewGuid())";student_id='SVSHARED';course_id="MON$_";credits=3} | ConvertTo-Json
 Invoke-RestMethod http://127.0.0.1:8080/api/shared -Method Post -ContentType application/json -Body $body
}
```

Chụp ba log; tổng số sự kiện xử lý là 9 thay vì 27 trong lần chạy không lỗi. Các chương trình cạnh tranh lấy message từ cùng queue, không còn mỗi chức năng một bản. Không khẳng định mỗi chương trình luôn nhận bằng nhau; message chưa ACK có thể được giao lại khi consumer lỗi. Chế độ Shared không hiện trong dashboard bình thường.

### Câu 3 — Học phí offline

Chạy Học phí ít nhất một lần, sau đó Ctrl+C để tắt. Dùng web đăng ký 5 **môn khác nhau**. Trong RabbitMQ Management → Queues → course.tuition, chụp số Ready tăng thêm 5. Mở lại `.\run.ps1 tuition`, chờ xử lý đủ; chụp log 5 mã sự kiện và tổng tiền mới.

Trả lời: Nhận đủ nếu queue đã tồn tại và bind trước lúc phát, không bị xóa trong lúc offline. Queue giữ message chờ consumer. Durable queue + persistent message hỗ trợ giữ qua broker restart; manual ACK giúp giao lại message chưa xử lý xong. Nếu queue chưa bind lúc gửi thì không nhận lại được lịch sử tự động.

### Câu 4 — Thêm thống kê

```powershell
.\run.ps1 stats
```

Đợi log READY, đăng ký môn mới từ web. Chụp log thống kê cập nhật sĩ số. Có thể chọn Thống kê sĩ số ở phần Bằng chứng xử lý trên web để xem audit.

Trả lời: Không cần sửa chương trình Đăng ký. Subscriber mới tự tạo queue và bind vào exchange hiện có; chỉ nhận sự kiện từ thời điểm bind trở đi.

### Câu 5 — Gửi trùng

Ghi lại tổng học phí. Trong lịch sử web, bấm Gửi lại một sự kiện đã được Học phí xử lý. Chụp log/audit DUPLICATE_SKIPPED và tổng tiền không tăng. Có thể tắt/bật Học phí trước khi gửi lại để chứng minh khả năng chống trùng được lưu bền vững.

Trả lời: Nếu chỉ cộng tiền mỗi lần nhận thì sẽ bị cộng hai lần. Bản này dùng event_id làm khóa duy nhất và lưu cùng kết quả trong transaction SQLite, ACK sau commit, nên một sự kiện chỉ tạo hiệu ứng một lần.

## Tệp chính

- src/App.java: web publisher và các vai trò subscriber.
- web/index.html: giao diện tiếng Việt, không cần frontend build.
- src/BusinessTest.java: kiểm thử nghiệp vụ.
- src/IntegrationTest.java: kiểm thử 5 tình huống bằng broker thật.
- compose.yaml: RabbitMQ, chỉ bind cổng ra loopback.
- start-local.ps1 / stop-local.ps1: khởi động và dừng cả môi trường demo.
- build.ps1 / run.ps1 / test.ps1: tải dependency từ Maven Central, build và chạy.

## Dừng local

Ctrl+C các chương trình Java rồi `docker compose stop`. Lệnh stop giữ volume RabbitMQ. Dự án không deploy và không publish lên Internet.

Tài liệu tham khảo: https://www.rabbitmq.com/tutorials/tutorial-three-java ; https://www.rabbitmq.com/tutorials/tutorial-two-java ; https://www.rabbitmq.com/tutorials/tutorial-seven-java





