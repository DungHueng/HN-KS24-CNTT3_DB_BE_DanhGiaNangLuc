package vn.rikkei.cinemabox.booking;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Các bước có transaction của luồng đặt vé, tách thành bean riêng để BookingService gọi qua proxy
 * (tránh self-invocation làm @Transactional mất tác dụng). Mỗi method là một transaction NGẮN
 * (REQUIRES_NEW, commit ngay khi trả về): không transaction/khoá nào bao quanh lời gọi cổng thanh toán.
 *
 * <p>Bất biến được giữ tại MỌI thời điểm commit:
 * ghế ban đầu = available_seats + SUM(quantity của booking PENDING và CONFIRMED bán thêm),
 * vì trừ ghế + tạo PENDING nằm cùng một transaction, và xoá PENDING + hoàn ghế cũng nằm cùng một transaction.
 */
@Component
public class BookingTxSteps {

    /** Đang giữ ghế, chờ cổng thanh toán. Chỉ tồn tại trong ~thời gian một lần charge(). */
    public static final String STATUS_PENDING = "PENDING";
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

    /**
     * Transaction 1: trừ ghế có điều kiện, thành công thì tạo booking PENDING trong CÙNG transaction.
     *
     * @return id booking PENDING, hoặc empty nếu hiện không đủ ghế trống
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Long> tryReserve(Long customerId, Long showtimeId, int quantity, long totalAmount) {
        if (showtimeRepository.reserveSeats(showtimeId, quantity) == 0) {
            return Optional.empty();
        }
        Booking b = new Booking();
        b.setCustomer(customerRepository.getReferenceById(customerId));
        b.setShowtime(showtimeRepository.getReferenceById(showtimeId));
        b.setQuantity(quantity);
        b.setTotalAmount(totalAmount);
        b.setStatus(STATUS_PENDING);
        b.setCreatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        return Optional.of(bookingRepository.saveAndFlush(b).getId());
    }

    /**
     * Khi tryReserve thất bại: còn hy vọng không? = ghế trống + ghế đang giữ tạm bởi request khác >= quantity.
     * Nếu false thì dù mọi request đang chờ thanh toán đều thất bại và trả ghế, vẫn không đủ -> thật sự hết ghế.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean couldStillFit(Long showtimeId, int quantity) {
        long availablePlusHeld = showtimeRepository.findAvailablePlusHeldSeats(showtimeId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy suất chiếu id=" + showtimeId));
        return availablePlusHeld >= quantity;
    }

    /** Transaction 2 (thanh toán thành công): PENDING -> CONFIRMED + payment_ref. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public BookingResponse confirm(Long bookingId, String paymentRef) {
        if (bookingRepository.confirmPending(bookingId, paymentRef) != 1) {
            throw new IllegalStateException("Booking id=" + bookingId + " không còn ở trạng thái PENDING");
        }
        return BookingResponse.from(bookingRepository.findById(bookingId).orElseThrow());
    }

    /**
     * Transaction 2 (thất bại / lỗi): xoá booking PENDING và hoàn ghế, cả hai trong CÙNG transaction.
     * Chỉ hoàn ghế nếu thật sự xoá được PENDING: gọi lại nhiều lần, hoặc gọi khi booking đã CONFIRMED,
     * cũng không cộng ghế sai.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void cancelPending(Long bookingId, Long showtimeId, int quantity) {
        if (bookingRepository.deletePending(bookingId) == 1) {
            showtimeRepository.releaseSeats(showtimeId, quantity);
        }
    }
}
