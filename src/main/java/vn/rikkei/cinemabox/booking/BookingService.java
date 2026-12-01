package vn.rikkei.cinemabox.booking;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.customer.MemberLevel;
import vn.rikkei.cinemabox.payment.PaymentFailedException;
import vn.rikkei.cinemabox.payment.PaymentGateway;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * KHÔNG đặt @Transactional ở mức lớp: create(...) phải chạy ngoài transaction để lời gọi
 * cổng thanh toán (~80 ms) không giữ kết nối/khoá DB. Các bước có transaction nằm ở BookingTxSteps.
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    /** Khách GOLD trả 90% (giảm 10%). */
    private static final BigDecimal GOLD_RATE = new BigDecimal("0.90");

    private final BookingRepository bookingRepository;
    private final CustomerRepository customerRepository;
    private final ShowtimeRepository showtimeRepository;
    private final PaymentGateway paymentGateway;
    private final BookingTxSteps txSteps;
    private final long maxWaitMillis;
    private final long retryDelayMillis;

    public BookingService(BookingRepository bookingRepository, CustomerRepository customerRepository,
                          ShowtimeRepository showtimeRepository, PaymentGateway paymentGateway,
                          BookingTxSteps txSteps,
                          @Value("${cinemabox.booking.reserve-max-wait-ms:10000}") long maxWaitMillis,
                          @Value("${cinemabox.booking.reserve-retry-delay-ms:20}") long retryDelayMillis) {
        this.bookingRepository = bookingRepository;
        this.customerRepository = customerRepository;
        this.showtimeRepository = showtimeRepository;
        this.paymentGateway = paymentGateway;
        this.txSteps = txSteps;
        this.maxWaitMillis = maxWaitMillis;
        this.retryDelayMillis = retryDelayMillis;
    }

    @Transactional(readOnly = true)
    public BookingDetailResponse getById(Long id) {
        Booking booking = bookingRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy mã đặt vé " + id));
        return BookingDetailResponse.from(booking);
    }

    /**
     * Đặt vé: giữ ghế + tạo PENDING (tx ngắn) -> thanh toán (ngoài tx) -> CONFIRMED (tx ngắn).
     * Mọi lối thoát bằng exception sau khi đã giữ ghế đều xoá PENDING + hoàn ghế trong finally.
     */
    public BookingResponse create(CreateBookingRequest req) {
        Long customerId = req.customerId();
        Long showtimeId = req.showtimeId();
        int quantity = req.quantity();

        // Quy tắc 2: 404 phân biệt rõ với 409 (kiểm tra tồn tại trước khi giữ ghế).
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khách hàng id=" + customerId));
        Showtime showtime = showtimeRepository.findById(showtimeId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy suất chiếu id=" + showtimeId));

        long totalAmount = calculateTotal(showtime.getPrice(), quantity, customer.getMemberLevel());

        // Quy tắc 3: giữ ghế nguyên tử; chỉ 409 khi thật sự hết ghế.
        Long bookingId = reserve(customerId, showtimeId, quantity, totalAmount);

        boolean confirmed = false;
        String paymentRef = null;
        try {
            // Ngoài transaction. PaymentFailedException -> finally hoàn ghế -> handler trả 402.
            paymentRef = paymentGateway.charge(customerId, totalAmount);
            BookingResponse response = txSteps.confirm(bookingId, paymentRef);
            confirmed = true;
            return response;
        } catch (PaymentFailedException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            if (paymentRef != null) {
                // Ca đặc biệt: đã trừ tiền nhưng không lưu được CONFIRMED. Ghế vẫn được hoàn ở finally;
                // cổng thanh toán không có API hoàn tiền nên ghi log để đối soát/hoàn tiền thủ công.
                log.error("Đã thu tiền (paymentRef={}, customerId={}, amount={}) nhưng không xác nhận được booking id={}"
                        + " — cần hoàn tiền thủ công", paymentRef, customerId, totalAmount, bookingId, ex);
            }
            throw ex;
        } finally {
            if (!confirmed) {
                cancelQuietly(bookingId, showtimeId, quantity);
            }
        }
    }

    /**
     * Giữ ghế. Nếu UPDATE có điều kiện không trừ được ghế:
     * - ghế trống + ghế đang giữ tạm bởi request khác < quantity -> thật sự hết ghế -> 409;
     * - ngược lại, ghế có thể được trả lại (request kia bị từ chối thanh toán) -> chờ ngắn rồi thử lại,
     *   tránh trả 409 sai khi cuối cùng vẫn còn ghế.
     */
    private Long reserve(Long customerId, Long showtimeId, int quantity, long totalAmount) {
        long deadline = System.nanoTime() + maxWaitMillis * 1_000_000L;
        while (true) {
            Optional<Long> bookingId = txSteps.tryReserve(customerId, showtimeId, quantity, totalAmount);
            if (bookingId.isPresent()) {
                return bookingId.get();
            }
            if (!txSteps.couldStillFit(showtimeId, quantity)) {
                throw new NotEnoughSeatsException(
                        "Suất chiếu id=" + showtimeId + " không còn đủ " + quantity + " ghế");
            }
            if (System.nanoTime() > deadline) {
                throw new NotEnoughSeatsException("Suất chiếu id=" + showtimeId
                        + " hiện không đủ ghế trống (ghế còn lại đang được giữ chờ thanh toán)");
            }
            try {
                Thread.sleep(retryDelayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Bị ngắt khi chờ giữ ghế", e);
            }
        }
    }

    /** giá × số lượng; GOLD giảm 10%, làm tròn XUỐNG tới đồng. Không dùng double. */
    static long calculateTotal(long price, int quantity, String memberLevel) {
        BigDecimal total = BigDecimal.valueOf(price).multiply(BigDecimal.valueOf(quantity));
        if (MemberLevel.GOLD.name().equals(memberLevel)) {
            total = total.multiply(GOLD_RATE);
        }
        return total.setScale(0, RoundingMode.FLOOR).longValueExact();
    }

    /** Huỷ giữ chỗ; nếu chính bước này lỗi thì ghi log chứ không che mất lỗi gốc. */
    private void cancelQuietly(Long bookingId, Long showtimeId, int quantity) {
        try {
            txSteps.cancelPending(bookingId, showtimeId, quantity);
        } catch (RuntimeException ex) {
            log.error("KHÔNG huỷ được booking PENDING id={} (hoàn {} ghế suất chiếu id={}), cần xử lý thủ công",
                    bookingId, quantity, showtimeId, ex);
        }
    }
}
