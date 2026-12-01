package vn.rikkei.cinemabox.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/** Mỗi test tự tạo suất chiếu / khách hàng riêng nên không phụ thuộc thứ tự chạy hay dữ liệu mẫu. */
@SpringBootTest
@AutoConfigureMockMvc
class BookingApiTest {

    @Autowired private MockMvc mvc;
    @Autowired private ShowtimeRepository showtimeRepository;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private JdbcTemplate jdbc;

    // ---------- helpers ----------

    private long newShowtime(long price, int seats) {
        Showtime s = new Showtime();
        s.setMovie(movieRepository.findById(1L).orElseThrow());
        s.setRoom(roomRepository.findById(1L).orElseThrow());
        s.setStartTime(LocalDateTime.of(2026, 12, 20, 19, 0));
        s.setPrice(price);
        s.setAvailableSeats(seats);
        return showtimeRepository.save(s).getId();
    }

    private long newCustomer(String level) {
        Customer c = new Customer();
        c.setFullName("Test " + level);
        c.setEmail("b" + UUID.randomUUID().toString().substring(0, 8) + "@example.com");
        c.setMemberLevel(level);
        return customerRepository.save(c).getId();
    }

    private int seats(long showtimeId) {
        return jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
    }

    private int bookingCount(long showtimeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bookings WHERE showtime_id = ?", Integer.class, showtimeId);
    }

    private int confirmedQuantity(long showtimeId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(quantity), 0) FROM bookings "
                + "WHERE showtime_id = ? AND status = 'CONFIRMED'", Integer.class, showtimeId);
    }

    private ResultActions book(Object customerId, Object showtimeId, Object quantity) throws Exception {
        String body = "{\"customerId\":%s,\"showtimeId\":%s,\"quantity\":%s}".formatted(customerId, showtimeId, quantity);
        return mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // ---------- thành công ----------

    @Test
    void standard_201_tinhTienVaTruGhe() throws Exception {
        long st = newShowtime(80_000, 50);
        long cus = newCustomer("STANDARD");
        book(cus, st, 2)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.customerId").value(cus))
                .andExpect(jsonPath("$.showtimeId").value(st))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(160_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").value(startsWith("PAY-")))
                .andExpect(jsonPath("$.createdAt").isString());
        assertThat(seats(st)).isEqualTo(48);
        assertThat(confirmedQuantity(st)).isEqualTo(2);
    }

    @ParameterizedTest(name = "GOLD giá {0} x {1} = {2}")
    @CsvSource({
            "80000, 2, 136000",
            "75500, 3, 192525",
            "75501, 1, 64175",   // 64175.85 -> làm tròn xuống
            "99999, 1, 84999",   // 84999.15 -> 84999
    })
    void gold_giam15_lamTronXuong(long price, int qty, long expected) throws Exception {
        long st = newShowtime(price, 20);
        book(newCustomer("GOLD"), st, qty)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(expected));
        assertThat(seats(st)).isEqualTo(20 - qty);
    }

    // ---------- 400 ----------

    @ParameterizedTest(name = "{3}")
    @CsvSource(delimiter = '|', value = {
            "null | 1    | 2    | customerId",
            "1    | null | 2    | showtimeId",
            "1    | 1    | null | quantity",
            "1    | 1    | 0    | quantity",
            "1    | 1    | 9    | quantity",
            "1    | 1    | -1   | quantity",
            "1    | 1    | 1.5  | quantity",
            "1    | 1    | \"abc\" | quantity",
    })
    void duLieuSai_400_coField(String customerId, String showtimeId, String quantity, String field) throws Exception {
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM bookings", Long.class);
        book(customerId, showtimeId, quantity)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[*].field").value(hasItem(field)));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bookings", Long.class)).isEqualTo(before);
    }

    @Test
    void thieuCaBody_400_liệtKeCa3Truong() throws Exception {
        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[*].field").value(hasItem("customerId")))
                .andExpect(jsonPath("$.details[*].field").value(hasItem("showtimeId")))
                .andExpect(jsonPath("$.details[*].field").value(hasItem("quantity")));
    }

    @Test
    void bodyKhongPhaiJson_400() throws Exception {
        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content("khong phai json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"))
                .andExpect(jsonPath("$.path").value("/api/bookings"));
    }

    // ---------- 404 ----------

    @Test
    void khachKhongTonTai_404() throws Exception {
        long st = newShowtime(80_000, 10);
        book(999_999, st, 1).andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("NOT_FOUND"));
        assertThat(seats(st)).isEqualTo(10);
    }

    @Test
    void suatChieuKhongTonTai_404() throws Exception {
        book(newCustomer("STANDARD"), 999_999, 1)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void thuTuKiemTra_404TruocKhongDuGhe() throws Exception {
        long st = newShowtime(80_000, 0);
        book(999_999, st, 1).andExpect(status().isNotFound());
    }

    // ---------- 409 ----------

    @Test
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
    void khongDuGhe_uuTienHon402_khongGoiThanhToan() throws Exception {
        // tổng tiền > 1.000.000 nhưng thiếu ghế -> phải là 409 (kiểm tra ghế trước khi thanh toán).
        long st = newShowtime(600_000, 1);
        book(newCustomer("STANDARD"), st, 2).andExpect(status().isConflict());
        assertThat(seats(st)).isEqualTo(1);
    }

    // ---------- 402 ----------

    @Test
    void thanhToanBiTuChoi_402_hoanGhe_khongCoBookingConfirmed() throws Exception {
        long st = newShowtime(600_000, 10);
        book(newCustomer("STANDARD"), st, 2) // 1.200.000 > hạn mức
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));
        assertThat(seats(st)).isEqualTo(10);
        assertThat(confirmedQuantity(st)).isZero();
        assertThat(bookingCount(st)).isZero();
    }

    @Test
    void goldDuoiHanMucSauGiamGia_201() throws Exception {
        // 600.000 x 2 = 1.200.000; GOLD -> 1.020.000 vẫn > hạn mức -> 402. Thử 550.000 x 2 = 1.100.000 -> 935.000 -> 201.
        long st = newShowtime(550_000, 10);
        book(newCustomer("GOLD"), st, 2)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(935_000));
        assertThat(seats(st)).isEqualTo(8);
    }

    // ---------- đồng thời ----------

    @Test
    void dongThoi_20Luong_x2Ve_10Ghe_dungNamThanhCong() throws Exception {
        int initialSeats = 10;
        int threads = 20;
        long st = newShowtime(80_000, initialSeats);
        long cus = newCustomer("STANDARD");

        List<Integer> statuses = fireConcurrently(threads, i -> book(cus, st, 2));

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(initialSeats / 2);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - initialSeats / 2);
        assertThat(seats(st)).isZero();
        assertThat(confirmedQuantity(st)).isEqualTo(initialSeats);
        assertThat(bookingCount(st)).isEqualTo(initialSeats / 2);
    }

    @Test
    void dongThoi_tronLanThanhToanLoi_khongRoGhe_khongBanVuot() throws Exception {
        // giá 600.000: quantity 1 -> thanh toán OK; quantity 2 -> 1.200.000 bị từ chối (402) và phải hoàn ghế.
        int initialSeats = 5;
        long st = newShowtime(600_000, initialSeats);
        long cus = newCustomer("STANDARD");

        List<Integer> statuses = fireConcurrently(16, i -> book(cus, st, i % 2 == 0 ? 1 : 2));

        long ok = statuses.stream().filter(s -> s == 201).count();
        assertThat(statuses).allMatch(s -> s == 201 || s == 402 || s == 409);
        // Số lượng 201 phụ thuộc thời điểm (request 402 giữ ghế tạm ~80 ms rồi trả lại), nhưng các bất biến
        // sau luôn phải đúng: không bán vượt, không âm, và ghế của request 402 đã được trả đủ.
        assertThat(ok).isBetween(1L, (long) initialSeats);
        assertThat(seats(st)).isGreaterThanOrEqualTo(0);
        assertThat(confirmedQuantity(st)).isEqualTo((int) ok);
        assertThat(seats(st) + confirmedQuantity(st)).isEqualTo(initialSeats);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND quantity = 2",
                Integer.class, st)).isZero();
    }

    @FunctionalInterface
    private interface Call {
        ResultActions run(int i) throws Exception;
    }

    private List<Integer> fireConcurrently(int threads, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return call.run(idx).andReturn().getResponse().getStatus();
                }));
            }
            ready.await();
            start.countDown();
            List<Integer> result = new ArrayList<>();
            for (Future<Integer> f : futures) {
                result.add(f.get());
            }
            return result;
        } finally {
            pool.shutdownNow();
        }
    }
}
