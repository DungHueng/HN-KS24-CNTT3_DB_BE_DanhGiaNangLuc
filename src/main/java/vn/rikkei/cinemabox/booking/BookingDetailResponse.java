package vn.rikkei.cinemabox.booking;

import java.time.LocalDateTime;

public record BookingDetailResponse(
        Long id,
        String customerName,
        String movieTitle,
        LocalDateTime startTime,
        Integer quantity,
        Long totalAmount,
        String status) {

    public static BookingDetailResponse from(Booking b) {
        return new BookingDetailResponse(b.getId(), b.getCustomer().getFullName(),
                b.getShowtime().getMovie().getTitle(), b.getShowtime().getStartTime(),
                b.getQuantity(), b.getTotalAmount(), b.getStatus());
    }
}

