package vn.rikkei.cinemabox.booking;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Các bước có transaction của luồng đặt vé, tách thành bean riêng để BookingService gọi qua proxy
 * (tránh self-invocation làm @Transactional mất tác dụng). Mỗi method là một transaction NGẮN,
 * tự commit khi trả về — không có transaction nào bao quanh lời gọi cổng thanh toán.
 */
@Component
public class BookingTxSteps {

    public static final String STATUS_CONFIRMED = "CONFIRMED";

    private final ShowtimeRepository showtimeRepository;
    private final CustomerRepository customerRepository;
    private final BookingRepository bookingRepository;

    public BookingTxSteps(ShowtimeRepository showtimeRepository, CustomerRepository customerRepository,
                          BookingRepository bookingRepository) {
        this.showtimeRepository = showtimeRepository;
        this.customerRepository = customerRepository;
        this.bookingRepository = bookingRepository;
    }

    /** Transaction 1: trừ ghế có điều kiện. @return true nếu giữ được ghế. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean reserveSeats(Long showtimeId, int quantity) {
        return showtimeRepository.reserveSeats(showtimeId, quantity) == 1;
    }

    /** Transaction 2 (thất bại): hoàn ghế đã giữ. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void releaseSeats(Long showtimeId, int quantity) {
        showtimeRepository.releaseSeats(showtimeId, quantity);
    }

    /** Transaction 2 (thành công): lưu booking CONFIRMED kèm mã thanh toán. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BookingResponse saveConfirmed(Long customerId, Long showtimeId, int quantity,
                                         long totalAmount, String paymentRef) {
        Booking b = new Booking();
        b.setCustomer(customerRepository.getReferenceById(customerId));
        b.setShowtime(showtimeRepository.getReferenceById(showtimeId));
        b.setQuantity(quantity);
        b.setTotalAmount(totalAmount);
        b.setStatus(STATUS_CONFIRMED);
        b.setPaymentRef(paymentRef);
        b.setCreatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        return BookingResponse.from(bookingRepository.saveAndFlush(b));
    }
}
