package vn.rikkei.cinemabox.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import vn.rikkei.cinemabox.payment.PaymentGateway;

/**
 * Ca lỗi sau khi charge() đã THÀNH CÔNG: giả lập bước lưu CONFIRMED bị lỗi bằng @SpyBean
 * (các bước khác vẫn chạy thật, kể cả FakePaymentGateway). Dùng CSDL H2 riêng vì context có spy là context khác.
 */
@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:cinemabox_compensation;DB_CLOSE_DELAY=-1;MODE=MySQL;LOCK_TIMEOUT=10000")
@AutoConfigureMockMvc
@DisplayName("POST /api/bookings – hoàn tác khi lỗi sau thanh toán")
class BookingCompensationTest extends BookingTestSupport {

    @Autowired private MockMvc mvc;
    @SpyBean private BookingTxSteps txSteps;
    @SpyBean private PaymentGateway paymentGateway;

    @AfterEach
    void restoreRealBehaviour() {
        doCallRealMethod().when(txSteps).confirm(anyLong(), anyString());
    }

    @Test
    @DisplayName("Charge thành công nhưng lưu CONFIRMED lỗi -> 500, ghế được hoàn, không còn booking nào")
    void chargeThanhCong_luuLoi_hoanGhe_khongConBooking() throws Exception {
        long price = 80_000;
        int qty = 3;
        long st = newShowtime(price, 10);
        long cus = newCustomer("STANDARD");
        doThrow(new IllegalStateException("Giả lập lỗi DB khi xác nhận booking"))
                .when(txSteps).confirm(anyLong(), anyString());

        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(bookingJson(cus, st, qty)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("INTERNAL_ERROR"));

        // Cổng thanh toán thật đã được gọi đúng 1 lần với đúng số tiền (và không từ chối vì dưới hạn mức).
        verify(paymentGateway, times(1)).charge(eq(cus), eq(expectedTotal(price, qty, "STANDARD")));
        assertThat(seats(st)).isEqualTo(10);
        assertThat(bookingCount(st)).isZero();
    }

    @Test
    @DisplayName("cancelPending gọi trên booking đã CONFIRMED -> không cộng ghế sai, booking giữ nguyên")
    void cancelPending_trenBookingDaConfirmed_khongCongGhe() throws Exception {
        long st = newShowtime(80_000, 10);
        String body = mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(newCustomer("STANDARD"), st, 2)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long bookingId = ((Number) JsonPath.read(body, "$.id")).longValue();

        txSteps.cancelPending(bookingId, st, 2);

        assertThat(seats(st)).isEqualTo(8);
        assertThat(countByStatus(st, "CONFIRMED")).isEqualTo(1);
    }
}
