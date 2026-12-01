package vn.rikkei.cinemabox.booking;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDateTime;

/** DTO trả về sau khi đặt vé thành công (đúng 8 trường). */
public record BookingResponse(
        Long id,
        Long customerId,
        Long showtimeId,
        Integer quantity,
        Long totalAmount,
        String status,
        String paymentRef,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime createdAt) {

    /** Gọi trong transaction (customer/showtime là LAZY; getId() trên proxy không cần nạp thêm). */
    public static BookingResponse from(Booking b) {
        return new BookingResponse(b.getId(), b.getCustomer().getId(), b.getShowtime().getId(),
                b.getQuantity(), b.getTotalAmount(), b.getStatus(), b.getPaymentRef(), b.getCreatedAt());
    }
}
