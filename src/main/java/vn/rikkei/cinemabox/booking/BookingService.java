package vn.rikkei.cinemabox.booking;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.customer.MemberLevel;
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

    /** Khách GOLD trả 85% (giảm 15%). */
    private static final BigDecimal GOLD_RATE = new BigDecimal("0.85");

    private final BookingRepository bookingRepository;
    private final CustomerRepository customerRepository;
    private final ShowtimeRepository showtimeRepository;
    private final PaymentGateway paymentGateway;
    private final BookingTxSteps txSteps;

    public BookingService(BookingRepository bookingRepository, CustomerRepository customerRepository,
                          ShowtimeRepository showtimeRepository, PaymentGateway paymentGateway,
                          BookingTxSteps txSteps) {
        this.bookingRepository = bookingRepository;
        this.customerRepository = customerRepository;
        this.showtimeRepository = showtimeRepository;
        this.paymentGateway = paymentGateway;
        this.txSteps = txSteps;
    }

    @Transactional(readOnly = true)
    public BookingDetailResponse getById(Long id) {
        Booking booking = bookingRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy mã đặt vé " + id));
        return BookingDetailResponse.from(booking);
    }

    /**
     * Đặt vé: giữ ghế (tx ngắn) -> thanh toán (ngoài tx) -> lưu CONFIRMED (tx ngắn).
     * Bất kỳ lỗi nào sau khi đã giữ ghế (thanh toán bị từ chối, lỗi lưu...) đều hoàn ghế trong finally.
     */
    public BookingResponse create(CreateBookingRequest req) {
        Long customerId = req.customerId();
        Long showtimeId = req.showtimeId();
        int quantity = req.quantity();

        // Quy tắc 2: khách hàng và suất chiếu phải tồn tại (chỉ đọc, không khoá).
        Customer customer = customerRepository.findById(customerId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khách hàng id=" + customerId));
        Showtime showtime = showtimeRepository.findById(showtimeId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy suất chiếu id=" + showtimeId));

        long totalAmount = calculateTotal(showtime.getPrice(), quantity, customer.getMemberLevel());

        // Quy tắc 3 / bước a: kiểm tra và trừ ghế trong cùng một câu UPDATE nguyên tử.
        if (!txSteps.reserveSeats(showtimeId, quantity)) {
            throw new NotEnoughSeatsException(
                    "Suất chiếu id=" + showtimeId + " không còn đủ " + quantity + " ghế");
        }

        boolean confirmed = false;
        try {
            // Bước b: ngoài transaction. PaymentFailedException -> finally hoàn ghế -> handler trả 402.
            String paymentRef = paymentGateway.charge(customerId, totalAmount);
            // Bước c: thành công -> lưu booking CONFIRMED.
            BookingResponse response = txSteps.saveConfirmed(customerId, showtimeId, quantity, totalAmount, paymentRef);
            confirmed = true;
            return response;
        } finally {
            if (!confirmed) {
                // Bước c (thất bại) / d: mọi lối thoát bằng exception đều trả ghế, không rò ghế.
                releaseQuietly(showtimeId, quantity);
            }
        }
    }

    /** giá × số lượng; GOLD giảm 15%, làm tròn XUỐNG tới đồng. Không dùng double. */
    static long calculateTotal(long price, int quantity, String memberLevel) {
        BigDecimal total = BigDecimal.valueOf(price).multiply(BigDecimal.valueOf(quantity));
        if (MemberLevel.GOLD.name().equals(memberLevel)) {
            total = total.multiply(GOLD_RATE);
        }
        return total.setScale(0, RoundingMode.FLOOR).longValueExact();
    }

    /** Hoàn ghế; nếu chính việc hoàn ghế lỗi thì ghi log chứ không che mất lỗi gốc. */
    private void releaseQuietly(Long showtimeId, int quantity) {
        try {
            txSteps.releaseSeats(showtimeId, quantity);
        } catch (RuntimeException ex) {
            log.error("KHÔNG hoàn được {} ghế cho suất chiếu id={}, cần xử lý thủ công", quantity, showtimeId, ex);
        }
    }
}
