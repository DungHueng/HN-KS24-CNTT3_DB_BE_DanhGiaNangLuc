# Bài làm CinemaBox – Database + Backend

Họ tên: Hoàng Trung Dũng
Mã sinh viên: PTIT-151
Lớp: CNTT3

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [X] I1  - [X] I2  - [X] I3  - [X] Endpoint GET /api/bookings/{id}
- [ ] F1  - [ ] F2  - [ ] F3  - [ ] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Chọn **câu UPDATE có điều kiện, nguyên tử** (`ShowtimeRepository.reserveSeats`):
`UPDATE showtimes SET available_seats = available_seats - :q WHERE id = :id AND available_seats >= :q`.
Kiểm tra và trừ ghế nằm trong cùng một câu nên DB khoá dòng và xếp hàng các request — không có kiểu "đọc → kiểm tra trong Java → ghi"; thêm `CHECK (available_seats >= 0)` trong schema.sql làm lớp bảo vệ cuối.
Câu UPDATE chạy trong một transaction rất ngắn (cùng lúc tạo booking `PENDING`), còn cổng thanh toán (~80 ms) được gọi **ngoài** transaction; không chọn pessimistic lock vì giữ khoá suốt lúc thanh toán làm các request xếp hàng và dễ vượt `LOCK_TIMEOUT` → 500.
Nếu UPDATE không trừ được ghế, chỉ trả 409 khi `ghế trống + ghế đang PENDING < quantity` (đọc trong MỘT câu SQL); ngược lại chờ ngắn rồi thử lại, vì ghế PENDING có thể được trả khi request kia bị từ chối thanh toán — tránh 409 sai.
Kiểm chứng: `BookingConcurrencyTest` (request HTTP thật song song) — `haiMuoiLuong_x2Ve_10Ghe_dungNamThanhCong`, `duGheChoTatCa_khongRequestNaoBi409`, `lanThanhToanBiTuChoi_hopLeDeu201_tuChoiDeu402`, `cauLonHonCung_lanThanhToanBiTuChoi_banDungSoGhe`, `soVeKhacNhau_khongBanVuot_409ChiKhiHetCho`; `./gradlew test` chạy 3 lần liên tiếp đều xanh (76/76).

### Cách bạn hoàn tác khi thanh toán lỗi

Trình tự: (1) transaction ngắn trừ ghế + tạo booking `PENDING`, commit → (2) gọi `PaymentGateway.charge()` ngoài transaction → (3a) thành công: transaction ngắn chuyển `PENDING → CONFIRMED` kèm `payment_ref` → 201; (3b) bất kỳ exception nào (bị từ chối → 402, hoặc lỗi khác): khối `finally` gọi `BookingTxSteps.cancelPending`, trong **cùng một transaction** xoá booking `PENDING` và cộng trả ghế. Chỉ cộng ghế khi xoá được đúng booking còn `PENDING`, nên gọi lặp hay gọi trên booking đã CONFIRMED cũng không làm lệch số ghế.
Ca "charge thành công nhưng lưu CONFIRMED lỗi": ghế vẫn được hoàn như (3b), API trả 500, và ghi log ERROR kèm `paymentRef`, khách, số tiền để hoàn tiền thủ công (`PaymentGateway` không có API hoàn tiền).
Test chứng minh: `BookingApiTest.thanhToanBiTuChoi_dungDuLieuCoSan_hoanTacDayDu` (FakePaymentGateway thật, không mock), `BookingCompensationTest.chargeThanhCong_luuLoi_hoanGhe_khongConBooking`, `BookingCompensationTest.cancelPending_trenBookingDaConfirmed_khongCongGhe`, `BookingConcurrencyTest.lanThanhToanBiTuChoi_hopLeDeu201_tuChoiDeu402`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

Lệnh chạy: `./gradlew test` (dự án dùng Gradle wrapper, không có pom.xml). Kết quả: 76 test, 0 fail, 3 lần liên tiếp.

| Lớp | Test | Kiểm tra điều gì |
|---|---|---|
| BookingApiTest | `thanhToanBiTuChoi_dungDuLieuCoSan_hoanTacDayDu` (STANDARD, GOLD) | **Bắt buộc.** Tìm suất chiếu có sẵn + quantity ≤ 10 sao cho tổng tiền (đã tính GOLD −10%) > hạn mức, không hardcode id/giá → 402 PAYMENT_FAILED; ghế, số booking CONFIRMED, số booking của suất đều không đổi |
| BookingApiTest | `thanhToanBiTuChoi_suatRieng_gheGiuNguyen_khongCoBooking` | 402 trên suất tạo riêng: ghế giữ nguyên, không có booking nào |
| BookingApiTest | `bienHanMuc_bangHanMucThiDuoc_vuotMotDongThiBiTuChoi` | Tổng = hạn mức → 201; hơn 1 đồng → 402, ghế không đổi |
| BookingApiTest | `standard_201_du8Truong_truGhe` | 201, đúng 8 trường, totalAmount đúng, paymentRef khác null, createdAt `yyyy-MM-dd'T'HH:mm:ss`, ghế giảm đúng quantity |
| BookingApiTest | `gold_giam10_lamTronXuong` (5 ca) | GOLD giảm 10%, làm tròn xuống (vd 75501 → 67950, 33333×7 → 209997) |
| BookingApiTest | `datVuaDungSoGheConLai_conLai0` (1, 7, 10 ghế) | Đặt vừa đúng số ghế còn lại → 201, available_seats = 0 |
| BookingApiTest | `gold_giamGiaDuaVeDuoiHanMuc_201` | Giảm giá được tính trước khi thanh toán |
| BookingApiTest | `khongDuGhe_409_khongDoiDuLieu` | 409 NOT_ENOUGH_SEATS, ghế và booking không đổi |
| BookingApiTest | `khongDuGhe_uuTienHon402` | Vừa thiếu ghế vừa vượt hạn mức → 409 (kiểm tra ghế trước thanh toán) |
| BookingApiTest | `duLieuSai_400_VALIDATION_FAILED` (6 ca) | Thiếu customerId/showtimeId/quantity, quantity 0/11/−1 → 400 VALIDATION_FAILED có field, không tạo booking |
| BookingApiTest | `bodyRong_400_lietKeCa3Truong` | Body `{}` → details có đủ 3 field |
| BookingApiTest | `jsonHongHoacSaiKieu_400_BAD_REQUEST` (5 ca) | JSON hỏng, quantity "abc"/1.5, customerId sai kiểu → 400 BAD_REQUEST đúng định dạng lỗi chung |
| BookingApiTest | `khachKhongTonTai_404`, `suatChieuKhongTonTai_404` | 404 NOT_FOUND, ghế không đổi |
| BookingApiTest | `thuTuQuyTac_404TruocKhi409` | Khách không tồn tại + suất hết ghế → 404 trước 409 |
| BookingApiTest | `schemaCheckConstraint_khongChoAvailableSeatsAm` | DB từ chối available_seats âm |
| BookingCompensationTest | `chargeThanhCong_luuLoi_hoanGhe_khongConBooking` | Giả lập (@SpyBean) lỗi khi lưu CONFIRMED sau khi charge thật thành công → 500, charge được gọi đúng 1 lần, ghế được hoàn, không còn booking |
| BookingCompensationTest | `cancelPending_trenBookingDaConfirmed_khongCongGhe` | Bước hoàn ghế không cộng sai khi booking đã CONFIRMED |
| BookingConcurrencyTest | `haiMuoiLuong_x2Ve_10Ghe_dungNamThanhCong` (×3) | 20 request song song × 2 vé / 10 ghế → đúng 5 × 201, 15 × 409, ghế = 0 |
| BookingConcurrencyTest | `duGheChoTatCa_khongRequestNaoBi409` (×3) | 10 × 1 vé / 10 ghế → cả 10 đều 201 (không 409 vì tranh khoá) |
| BookingConcurrencyTest | `lanThanhToanBiTuChoi_hopLeDeu201_tuChoiDeu402` (×3) | 8 request hợp lệ + 8 request vượt hạn mức / 10 ghế → hợp lệ đều 201, vượt hạn mức đều 402 và trả ghế |
| BookingConcurrencyTest | `cauLonHonCung_lanThanhToanBiTuChoi_banDungSoGhe` (×3) | Cầu hợp lệ 12 vé > 6 ghế, lẫn request bị từ chối → bán đúng 6 vé |
| BookingConcurrencyTest | `soVeKhacNhau_khongBanVuot_409ChiKhiHetCho` | 30 request 1–4 vé / 15 ghế → không bán vượt; mọi 409 đều cần nhiều hơn số ghế còn lại |
| CustomerApiTest | 27 test | API khách hàng: tạo (mặc định STANDARD), từng trường sai → 400 đúng field, email trùng → 409, GET 200/404/400, phân trang (thứ tự, trang vượt, tham số sai), JSON hỏng, thiếu Content-Type, sai method |

Mọi test trong `BookingConcurrencyTest` đều kiểm các bất biến: available_seats ≥ 0; ghế ban đầu = ghế còn lại + tổng quantity CONFIRMED mới; số response 201 = số booking CONFIRMED mới; mọi CONFIRMED có payment_ref; không còn PENDING; không có response 5xx.

### Ghi chú về công cụ build (Maven / Gradle)

Đề yêu cầu chạy `mvn clean test`, nhưng dự án được phát (`cinemabox_De02.zip`) là **dự án Gradle**: chỉ có `build.gradle`, `gradlew`, `gradlew.bat`, không có `pom.xml` (cả trong file zip lẫn lịch sử git).
Đã thử chạy `mvn clean test` (Apache Maven 3.9.9) trong thư mục dự án, kết quả:

```
[ERROR] The goal you specified requires a project to execute but there is no POM in this directory (D:\DGNL-BE\cinemabox).
```

Vì đề dặn không tự chuyển công cụ build và không sửa dependencies, em **không tạo pom.xml** mà chạy test bằng `./gradlew test` (Windows: `gradlew.bat test`) — cũng là lệnh bộ chấm dùng. Kết quả: 76 test, 0 fail, 3 lần liên tiếp. Em sẽ hỏi lại giảng viên về điểm khác biệt này.

### Nhật ký dùng AI

> **NHÁP – sinh viên kiểm tra và tự điền lại.** Các dòng dưới được soạn từ những trao đổi thật trong phiên làm việc với AI (Claude Code). Cột "Giữ / sửa / bỏ" để trống cho bạn tự điền.

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Làm API khách hàng (tạo, xem, danh sách, validate, lỗi) theo cấu trúc API mẫu | Nhận `memberLevel` dạng String + `@Pattern(STANDARD\|GOLD)` để "VIP" ra 400 có field thay vì lỗi Jackson; bắt thêm `DataIntegrityViolationException` khi trùng email; tự kiểm tra page/size và thêm handler cho sai kiểu tham số / JSON hỏng / thiếu Content-Type. Kiểm chứng: `CustomerApiTest` 27/27 xanh | |
| 2 | Làm POST /api/bookings an toàn khi đồng thời, không giữ transaction khi gọi thanh toán | UPDATE có điều kiện để giữ ghế, gọi `charge()` ngoài transaction, hoàn ghế trong `finally`; tách các bước có transaction sang bean `BookingTxSteps` để tránh self-invocation; bỏ `@Transactional` ở mức lớp `BookingService` vì sẽ bọc cả lời gọi thanh toán. AI cũng đổi `GET /api/bookings/{id}` (code Pha 1) từ `RuntimeException` (500) sang `ResourceNotFoundException` (404) | |
| 3 | Mục 4.3.1–4.3.2: GOLD 10%, quantity 1..10, chỉ 409 khi thật sự hết ghế | Chỉ ra rằng request sắp bị từ chối thanh toán vẫn giữ ghế ~80 ms nên request hợp lệ có thể bị 409 sai; đề xuất booking `PENDING` + kiểm tra `ghế trống + PENDING` rồi thử lại. Kiểm chứng: `duGheChoRequestHopLe_khongDuocTra409Sai` thất bại 1/3 lần vì đọc hai con số bằng hai câu SELECT → sửa thành một câu SQL; sau đó `gradlew clean test` 5 lần liên tiếp đều xanh | |
| 4 | Mục 4.3.3: test tình huống khó, test đồng thời bằng request thật | Chuyển test đồng thời sang `RANDOM_PORT` + `TestRestTemplate` với CSDL H2 riêng; test 402 bắt buộc tìm suất chiếu từ dữ liệu có sẵn; thêm `BookingCompensationTest` dùng `@SpyBean` giả lập lỗi sau khi charge thành công. Kiểm chứng: `./gradlew test` 3 lần liên tiếp, 76/76 xanh | |
| 5 | (Đề ghi chạy `mvn clean test`) | AI kiểm tra và báo dự án chỉ có Gradle wrapper (`build.gradle`, `gradlew`), không có `pom.xml`, nên chạy `./gradlew test` — trùng lệnh bộ chấm dùng | |
