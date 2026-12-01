package vn.rikkei.cinemabox.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Comparator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.showtime.Showtime;

/** Các ca tuần tự của POST /api/bookings (mục 4.3.1 / 4.3.3). Ca đồng thời ở BookingConcurrencyTest. */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("POST /api/bookings – các ca tuần tự")
class BookingApiTest extends BookingTestSupport {

    @Autowired
    private MockMvc mvc;

    private ResultActions book(Object customerId, Object showtimeId, Object quantity) throws Exception {
        return postBooking(bookingJson(customerId, showtimeId, quantity));
    }

    private ResultActions postBooking(String body) throws Exception {
        return mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // ---------- BẮT BUỘC: hoàn tác khi thanh toán bị từ chối (FakePaymentGateway thật, không mock) ----------

    /** Một suất chiếu + quantity sao cho tổng tiền (đã tính giảm giá) vượt hạn mức và vẫn đủ ghế. */
    private record OverLimitCase(long showtimeId, int quantity, long expectedTotal) {
    }

    /**
     * Ưu tiên tìm trong dữ liệu đang có (đọc từ repository, không hardcode id/giá); nếu không suất nào vượt được
     * hạn mức với quantity <= 10 thì tạo suất chiếu riêng.
     */
    private OverLimitCase findOverLimitCase(String memberLevel) {
        for (Showtime s : showtimeRepository.findAll().stream()
                .sorted(Comparator.comparing(Showtime::getPrice).reversed()).toList()) {
            int maxQty = Math.min(10, s.getAvailableSeats());
            for (int q = 1; q <= maxQty; q++) {
                long total = expectedTotal(s.getPrice(), q, memberLevel);
                if (total > PAYMENT_LIMIT) {
                    return new OverLimitCase(s.getId(), q, total);
                }
            }
        }
        long price = PAYMENT_LIMIT; // x2 vẫn vượt hạn mức kể cả khi GOLD giảm 10%
        return new OverLimitCase(newShowtime(price, 10), 2, expectedTotal(price, 2, memberLevel));
    }

    private long existingCustomer(String memberLevel) {
        return customerRepository.findAll().stream()
                .filter(c -> memberLevel.equals(c.getMemberLevel()))
                .map(Customer::getId)
                .findFirst()
                .orElseGet(() -> newCustomer(memberLevel));
    }

    @ParameterizedTest(name = "khách {0}")
    @ValueSource(strings = {"STANDARD", "GOLD"})
    @DisplayName("[Bắt buộc] Vượt hạn mức thanh toán -> 402 PAYMENT_FAILED, ghế và booking CONFIRMED không đổi")
    void thanhToanBiTuChoi_dungDuLieuCoSan_hoanTacDayDu(String memberLevel) throws Exception {
        long customerId = existingCustomer(memberLevel);
        OverLimitCase c = findOverLimitCase(memberLevel);
        assertThat(c.expectedTotal()).isGreaterThan(PAYMENT_LIMIT);

        int seatsBefore = seats(c.showtimeId());
        int confirmedBefore = countByStatus(c.showtimeId(), "CONFIRMED");
        int bookingsBefore = bookingCount(c.showtimeId());

        book(customerId, c.showtimeId(), c.quantity())
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$.path").value("/api/bookings"));

        assertThat(seats(c.showtimeId())).isEqualTo(seatsBefore);
        assertThat(countByStatus(c.showtimeId(), "CONFIRMED")).isEqualTo(confirmedBefore);
        assertThat(bookingCount(c.showtimeId())).isEqualTo(bookingsBefore); // không sót PENDING
        assertThat(countByStatus(c.showtimeId(), "PENDING")).isZero();
    }

    @Test
    @DisplayName("Suất chiếu riêng: 402 thì available_seats giữ nguyên và không có booking nào được tạo")
    void thanhToanBiTuChoi_suatRieng_gheGiuNguyen_khongCoBooking() throws Exception {
        long st = newShowtime(PAYMENT_LIMIT / 2 + 1, 10); // x2 > hạn mức
        book(newCustomer("STANDARD"), st, 2)
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));
        assertThat(seats(st)).isEqualTo(10);
        assertThat(bookingCount(st)).isZero();
    }

    @Test
    @DisplayName("Biên hạn mức: tổng = hạn mức thì thành công, hơn 1 đồng thì 402")
    void bienHanMuc_bangHanMucThiDuoc_vuotMotDongThiBiTuChoi() throws Exception {
        long ok = newShowtime(PAYMENT_LIMIT, 5);
        book(newCustomer("STANDARD"), ok, 1).andExpect(status().isCreated());
        long ko = newShowtime(PAYMENT_LIMIT + 1, 5);
        book(newCustomer("STANDARD"), ko, 1).andExpect(status().isPaymentRequired());
        assertThat(seats(ko)).isEqualTo(5);
    }

    // ---------- 201 ----------

    @Test
    @DisplayName("STANDARD: 201, đủ 8 trường, totalAmount = giá x số lượng, paymentRef có giá trị, ghế giảm đúng")
    void standard_201_du8Truong_truGhe() throws Exception {
        long price = 80_000;
        int qty = 2;
        long st = newShowtime(price, 50);
        long cus = newCustomer("STANDARD");
        book(cus, st, qty)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$", aMapWithSize(8)))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.customerId").value(cus))
                .andExpect(jsonPath("$.showtimeId").value(st))
                .andExpect(jsonPath("$.quantity").value(qty))
                .andExpect(jsonPath("$.totalAmount").value(expectedTotal(price, qty, "STANDARD")))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef", notNullValue()))
                .andExpect(jsonPath("$.paymentRef").value(startsWith("PAY-")))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}")));
        assertThat(seats(st)).isEqualTo(50 - qty);
        assertThat(confirmedQuantity(st)).isEqualTo(qty);
        assertThat(countByStatus(st, "PENDING")).isZero();
    }

    @ParameterizedTest(name = "GOLD giá {0} x {1} = {2}")
    @CsvSource({
            "80000, 2, 144000",
            "75500, 3, 203850",
            "75501, 1, 67950",   // 67950.9  -> làm tròn xuống
            "99999, 1, 89999",   // 89999.1  -> 89999
            "33333, 7, 209997",  // 209997.9 -> 209997
    })
    @DisplayName("GOLD: giảm 10%, làm tròn xuống tới đồng")
    void gold_giam10_lamTronXuong(long price, int qty, long expected) throws Exception {
        assertThat(expectedTotal(price, qty, "GOLD")).isEqualTo(expected);
        long st = newShowtime(price, 20);
        book(newCustomer("GOLD"), st, qty)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(expected));
        assertThat(seats(st)).isEqualTo(20 - qty);
    }

    @ParameterizedTest(name = "còn {0} ghế, đặt {0}")
    @ValueSource(ints = {1, 7, 10})
    @DisplayName("Biên: đặt vừa đúng số ghế còn lại -> 201, available_seats = 0")
    void datVuaDungSoGheConLai_conLai0(int seatsLeft) throws Exception {
        long st = newShowtime(10_000, seatsLeft);
        book(newCustomer("STANDARD"), st, seatsLeft).andExpect(status().isCreated());
        assertThat(seats(st)).isZero();
        assertThat(confirmedQuantity(st)).isEqualTo(seatsLeft);
    }

    @Test
    @DisplayName("GOLD: giảm giá được tính trước khi thanh toán (STANDARD sẽ vượt hạn mức, GOLD thì không)")
    void gold_giamGiaDuaVeDuoiHanMuc_201() throws Exception {
        long price = PAYMENT_LIMIT / 2 + PAYMENT_LIMIT / 40; // x2 = 1.05 x hạn mức; x0.9 = 0.945 x hạn mức
        assertThat(expectedTotal(price, 2, "STANDARD")).isGreaterThan(PAYMENT_LIMIT);
        assertThat(expectedTotal(price, 2, "GOLD")).isLessThanOrEqualTo(PAYMENT_LIMIT);
        long st = newShowtime(price, 10);
        book(newCustomer("GOLD"), st, 2).andExpect(status().isCreated());
        assertThat(seats(st)).isEqualTo(8);
    }

    // ---------- 409 ----------

    @Test
    @DisplayName("Không đủ ghế -> 409 NOT_ENOUGH_SEATS, ghế và booking không đổi")
    void khongDuGhe_409_khongDoiDuLieu() throws Exception {
        long st = newShowtime(80_000, 1);
        book(newCustomer("STANDARD"), st, 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));
        assertThat(seats(st)).isEqualTo(1);
        assertThat(bookingCount(st)).isZero();
    }

    @Test
    @DisplayName("Vừa thiếu ghế vừa vượt hạn mức -> 409 (kiểm tra ghế trước khi gọi thanh toán)")
    void khongDuGhe_uuTienHon402() throws Exception {
        long st = newShowtime(PAYMENT_LIMIT, 1);
        book(newCustomer("STANDARD"), st, 2).andExpect(status().isConflict());
        assertThat(seats(st)).isEqualTo(1);
    }

    // ---------- 400 ----------

    @ParameterizedTest(name = "{3} sai: customerId={0}, showtimeId={1}, quantity={2}")
    @CsvSource(delimiter = '|', value = {
            "null | 1    | 2    | customerId",
            "1    | null | 2    | showtimeId",
            "1    | 1    | null | quantity",
            "1    | 1    | 0    | quantity",
            "1    | 1    | 11   | quantity",
            "1    | 1    | -1   | quantity",
    })
    @DisplayName("Thiếu trường / quantity ngoài 1..10 -> 400 VALIDATION_FAILED có field, không tạo booking")
    void duLieuSai_400_VALIDATION_FAILED(String customerId, String showtimeId, String quantity, String field)
            throws Exception {
        long before = totalBookingCount();
        book(customerId, showtimeId, quantity)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[*].field").value(hasItem(field)));
        assertThat(totalBookingCount()).isEqualTo(before);
    }

    @Test
    @DisplayName("Body rỗng {} -> 400 VALIDATION_FAILED liệt kê đủ 3 trường")
    void bodyRong_400_lietKeCa3Truong() throws Exception {
        postBooking("{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[*].field").value(hasItem("customerId")))
                .andExpect(jsonPath("$.details[*].field").value(hasItem("showtimeId")))
                .andExpect(jsonPath("$.details[*].field").value(hasItem("quantity")));
    }

    @ParameterizedTest(name = "body = {0}")
    @ValueSource(strings = {
            "khong phai json",
            "{\"customerId\":1,\"showtimeId\":1,",
            "{\"customerId\":1,\"showtimeId\":1,\"quantity\":\"abc\"}",
            "{\"customerId\":1,\"showtimeId\":1,\"quantity\":1.5}",
            "{\"customerId\":\"x\",\"showtimeId\":1,\"quantity\":1}",
    })
    @DisplayName("JSON hỏng / sai kiểu -> 400 BAD_REQUEST đúng định dạng lỗi chung (không 500)")
    void jsonHongHoacSaiKieu_400_BAD_REQUEST(String body) throws Exception {
        postBooking(body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.path").value("/api/bookings"))
                .andExpect(jsonPath("$.timestamp").isString());
    }

    // ---------- 404 ----------

    @Test
    @DisplayName("Khách hàng không tồn tại -> 404 NOT_FOUND, ghế không đổi")
    void khachKhongTonTai_404() throws Exception {
        long st = newShowtime(80_000, 10);
        book(missingId("customers"), st, 1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
        assertThat(seats(st)).isEqualTo(10);
        assertThat(bookingCount(st)).isZero();
    }

    @Test
    @DisplayName("Suất chiếu không tồn tại -> 404 NOT_FOUND")
    void suatChieuKhongTonTai_404() throws Exception {
        book(newCustomer("STANDARD"), missingId("showtimes"), 1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("Thứ tự quy tắc: khách không tồn tại + suất hết ghế -> 404 trước 409")
    void thuTuQuyTac_404TruocKhi409() throws Exception {
        long st = newShowtime(80_000, 0);
        book(missingId("customers"), st, 1).andExpect(status().isNotFound());
    }

    // ---------- lớp bảo vệ ở DB ----------

    @Test
    @DisplayName("Ràng buộc CHECK trong schema: DB từ chối available_seats âm")
    void schemaCheckConstraint_khongChoAvailableSeatsAm() {
        long st = newShowtime(80_000, 1);
        assertThatThrownBy(() -> jdbc.update("UPDATE showtimes SET available_seats = -1 WHERE id = ?", st))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(seats(st)).isEqualTo(1);
    }
}
