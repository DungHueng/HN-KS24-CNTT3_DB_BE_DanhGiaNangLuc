package vn.rikkei.cinemabox.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntUnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Mục 4.3.2 / 4.3.3: nhiều request HTTP THẬT, song song (RANDOM_PORT + TestRestTemplate), vào CÙNG một suất chiếu.
 * Không dùng @Transactional quanh test: mỗi request tự commit, các luồng thấy dữ liệu của nhau như thực tế.
 *
 * <p>Dùng CSDL H2 riêng (cinemabox_concurrency) để context web thật này không chạy lại schema.sql
 * lên CSDL của các lớp test khác.
 *
 * <p>Mọi test kiểm tra các bất biến (xem assertInvariants):
 * available_seats >= 0; ghế ban đầu = ghế còn + tổng quantity CONFIRMED mới; số response 201 = số booking
 * CONFIRMED mới; tổng quantity của các 201 = số ghế bán ra; mọi CONFIRMED có payment_ref; không còn PENDING; không 5xx.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties =
        "spring.datasource.url=jdbc:h2:mem:cinemabox_concurrency;DB_CLOSE_DELAY=-1;MODE=MySQL;LOCK_TIMEOUT=10000")
@DisplayName("POST /api/bookings – nhiều request đồng thời")
class BookingConcurrencyTest extends BookingTestSupport {

    @Autowired
    private TestRestTemplate rest;

    /** Một request đặt vé: số vé yêu cầu, mã HTTP và mã lỗi (nếu có) nhận về. */
    private record Outcome(int quantity, int status, String error) {
    }

    @RepeatedTest(3)
    @DisplayName("20 luồng x 2 vé vào suất 10 ghế -> đúng 5 x 201, 15 x 409, ghế còn 0")
    void haiMuoiLuong_x2Ve_10Ghe_dungNamThanhCong() throws Exception {
        int initialSeats = 10;
        int threads = 20;
        int qty = 2;
        long st = newShowtime(80_000, initialSeats);
        long cus = newCustomer("STANDARD");

        List<Outcome> outcomes = fireConcurrently(threads, i -> qty, st, cus);

        assertThat(outcomes).filteredOn(o -> o.status() == 201).hasSize(initialSeats / qty);
        assertThat(outcomes).filteredOn(o -> o.status() == 409)
                .hasSize(threads - initialSeats / qty)
                .allMatch(o -> "NOT_ENOUGH_SEATS".equals(o.error()));
        assertInvariants(st, initialSeats, outcomes);
        assertThat(seats(st)).isZero();
    }

    @RepeatedTest(3)
    @DisplayName("Đủ ghế cho tất cả (10 luồng x 1 vé / 10 ghế) -> cả 10 đều 201, không 409 vì tranh khoá")
    void duGheChoTatCa_khongRequestNaoBi409() throws Exception {
        int initialSeats = 10;
        long st = newShowtime(80_000, initialSeats);
        long cus = newCustomer("STANDARD");

        List<Outcome> outcomes = fireConcurrently(initialSeats, i -> 1, st, cus);

        assertThat(outcomes).allMatch(o -> o.status() == 201);
        assertInvariants(st, initialSeats, outcomes);
        assertThat(seats(st)).isZero();
    }

    /**
     * Tổng cầu (8 x 1 + 8 x 2 = 24) > 10 ghế, nhưng ghế đủ cho mọi request HỢP LỆ (8 vé).
     * Request vượt hạn mức giữ ghế tạm rồi bị từ chối: tất cả phải ra 402 và trả ghế;
     * request hợp lệ không được nhận 409 sai trong lúc ghế đang bị giữ tạm.
     */
    @RepeatedTest(3)
    @DisplayName("Lẫn thanh toán bị từ chối, đủ ghế cho request hợp lệ -> hợp lệ đều 201, vượt hạn mức đều 402")
    void lanThanhToanBiTuChoi_hopLeDeu201_tuChoiDeu402() throws Exception {
        int initialSeats = 10;
        int threads = 16;
        long price = PAYMENT_LIMIT / 2 + 1; // 1 vé <= hạn mức, 2 vé > hạn mức
        assertThat(expectedTotal(price, 1, "STANDARD")).isLessThanOrEqualTo(PAYMENT_LIMIT);
        assertThat(expectedTotal(price, 2, "STANDARD")).isGreaterThan(PAYMENT_LIMIT);
        long st = newShowtime(price, initialSeats);
        long cus = newCustomer("STANDARD");

        List<Outcome> outcomes = fireConcurrently(threads, i -> i % 2 == 0 ? 1 : 2, st, cus);

        assertThat(outcomes).filteredOn(o -> o.quantity() == 1).hasSize(8).allMatch(o -> o.status() == 201);
        assertThat(outcomes).filteredOn(o -> o.quantity() == 2).hasSize(8)
                .allMatch(o -> o.status() == 402 && "PAYMENT_FAILED".equals(o.error()));
        assertInvariants(st, initialSeats, outcomes);
        assertThat(seats(st)).isEqualTo(initialSeats - 8); // ghế của 8 request 402 đã được trả hết
    }

    /**
     * Cầu hợp lệ (12 vé) > 6 ghế, lẫn 12 request vượt hạn mức. Phải bán ĐÚNG 6 vé cho request hợp lệ.
     * Request vượt hạn mức: 402 nếu kịp giữ ghế, hoặc 409 nếu lúc đến đã thật sự hết ghế (ghế kiểm tra trước thanh toán).
     */
    @RepeatedTest(3)
    @DisplayName("Cầu > cung, lẫn thanh toán bị từ chối -> bán đúng bằng số ghế, không bán vượt")
    void cauLonHonCung_lanThanhToanBiTuChoi_banDungSoGhe() throws Exception {
        int initialSeats = 6;
        int threads = 24;
        long st = newShowtime(PAYMENT_LIMIT / 2 + 1, initialSeats);
        long cus = newCustomer("STANDARD");

        List<Outcome> outcomes = fireConcurrently(threads, i -> i % 2 == 0 ? 1 : 2, st, cus);

        List<Outcome> valid = outcomes.stream().filter(o -> o.quantity() == 1).toList();
        assertThat(valid).allMatch(o -> o.status() == 201 || o.status() == 409);
        assertThat(valid).filteredOn(o -> o.status() == 201).hasSize(initialSeats);
        assertThat(outcomes).filteredOn(o -> o.quantity() == 2).allMatch(o -> o.status() == 402 || o.status() == 409);
        assertInvariants(st, initialSeats, outcomes);
        assertThat(seats(st)).isZero();
    }

    @Test
    @DisplayName("30 luồng, 1–4 vé mỗi request, khách GOLD, 15 ghế -> không bán vượt; 409 chỉ khi thật sự hết chỗ")
    void soVeKhacNhau_khongBanVuot_409ChiKhiHetCho() throws Exception {
        int initialSeats = 15;
        long st = newShowtime(50_000, initialSeats);
        long cus = newCustomer("GOLD");

        List<Outcome> outcomes = fireConcurrently(30, i -> 1 + i % 4, st, cus); // tổng cầu 75 vé

        assertThat(outcomes).allMatch(o -> o.status() == 201 || o.status() == 409);
        assertInvariants(st, initialSeats, outcomes);
        // Không có thanh toán lỗi nên ghế chỉ giảm: request nhận 409 phải cần nhiều hơn số ghế còn lại cuối cùng.
        int left = seats(st);
        assertThat(outcomes).filteredOn(o -> o.status() == 409).allMatch(o -> o.quantity() > left);
    }

    // ---------- helpers ----------

    private void assertInvariants(long st, int initialSeats, List<Outcome> outcomes) {
        int remaining = seats(st);
        long created = outcomes.stream().filter(o -> o.status() == 201).count();
        int soldByResponses = outcomes.stream().filter(o -> o.status() == 201).mapToInt(Outcome::quantity).sum();

        assertThat(outcomes).as("không có response 5xx").noneMatch(o -> o.status() >= 500);
        assertThat(remaining).as("available_seats >= 0").isGreaterThanOrEqualTo(0);
        assertThat(remaining + confirmedQuantity(st)).as("ghế ban đầu = còn lại + CONFIRMED").isEqualTo(initialSeats);
        assertThat(countByStatus(st, "CONFIRMED")).as("số 201 = số booking CONFIRMED mới").isEqualTo((int) created);
        assertThat(confirmedQuantity(st)).as("tổng vé các 201 = ghế bán ra").isEqualTo(soldByResponses);
        assertThat(confirmedWithoutPaymentRef(st)).as("mọi CONFIRMED có payment_ref").isZero();
        assertThat(countByStatus(st, "PENDING")).as("không còn booking giữ tạm").isZero();
        assertThat(bookingCount(st)).as("không có booking nào khác CONFIRMED").isEqualTo((int) created);
    }

    /** Bắn {@code threads} request cùng lúc: mọi luồng chờ ở CountDownLatch rồi được thả đồng thời. */
    private List<Outcome> fireConcurrently(int threads, IntUnaryOperator quantityOfThread, long showtimeId,
                                           long customerId) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Outcome>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int qty = quantityOfThread.applyAsInt(i);
                HttpEntity<String> request = new HttpEntity<>(bookingJson(customerId, showtimeId, qty), headers);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    ResponseEntity<String> res = rest.postForEntity("/api/bookings", request, String.class);
                    int status = res.getStatusCode().value();
                    String error = status >= 400 && res.getBody() != null ? JsonPath.read(res.getBody(), "$.error") : null;
                    return new Outcome(qty, status, error);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Outcome> result = new ArrayList<>();
            for (Future<Outcome> f : futures) {
                result.add(f.get(60, TimeUnit.SECONDS));
            }
            return result;
        } finally {
            pool.shutdownNow();
        }
    }
}
