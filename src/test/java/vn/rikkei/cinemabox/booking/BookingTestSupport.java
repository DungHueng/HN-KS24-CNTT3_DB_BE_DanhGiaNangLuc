package vn.rikkei.cinemabox.booking;

import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.payment.FakePaymentGateway;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Hạ tầng DB chung cho test đặt vé (không gắn @SpringBootTest: mỗi lớp con tự chọn môi trường web).
 * Mỗi test tự tạo suất chiếu / khách hàng RIÊNG hoặc so sánh chênh lệch trước/sau, nên:
 * không phụ thuộc thứ tự chạy, không làm hỏng dữ liệu của test khác, không giả định id/ghế/giá trong data.sql.
 */
abstract class BookingTestSupport {

    /** Hạn mức của cổng thanh toán, đọc từ hằng số public của lớp có sẵn (không tự hardcode 1.000.000). */
    static final long PAYMENT_LIMIT = FakePaymentGateway.HAN_MUC;

    @Autowired protected ShowtimeRepository showtimeRepository;
    @Autowired protected CustomerRepository customerRepository;
    @Autowired protected MovieRepository movieRepository;
    @Autowired protected RoomRepository roomRepository;
    @Autowired protected JdbcTemplate jdbc;

    /** Tổng tiền mong đợi, tính độc lập với code sản phẩm: GOLD trả 9/10, chia nguyên = làm tròn xuống. */
    static long expectedTotal(long price, int quantity, String memberLevel) {
        long total = price * quantity;
        return "GOLD".equals(memberLevel) ? total * 9 / 10 : total;
    }

    protected long newShowtime(long price, int seats) {
        Showtime s = new Showtime();
        s.setMovie(movieRepository.findAll().get(0));
        s.setRoom(roomRepository.findAll().get(0));
        s.setStartTime(LocalDateTime.now().plusDays(7).withNano(0));
        s.setPrice(price);
        s.setAvailableSeats(seats);
        return showtimeRepository.save(s).getId();
    }

    protected long newCustomer(String level) {
        Customer c = new Customer();
        c.setFullName("Test " + level);
        c.setEmail("bk-" + UUID.randomUUID() + "@example.com");
        c.setMemberLevel(level);
        return customerRepository.save(c).getId();
    }

    /** id chắc chắn không tồn tại trong bảng (đọc từ DB, không đoán). */
    protected long missingId(String table) {
        return jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) + 1000 FROM " + table, Long.class);
    }

    protected int seats(long showtimeId) {
        return jdbc.queryForObject("SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
    }

    protected int bookingCount(long showtimeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bookings WHERE showtime_id = ?", Integer.class, showtimeId);
    }

    protected long totalBookingCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bookings", Long.class);
    }

    protected int countByStatus(long showtimeId, String status) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = ?",
                Integer.class, showtimeId, status);
    }

    protected int confirmedQuantity(long showtimeId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(quantity), 0) FROM bookings "
                + "WHERE showtime_id = ? AND status = 'CONFIRMED'", Integer.class, showtimeId);
    }

    protected int confirmedWithoutPaymentRef(long showtimeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED' "
                + "AND (payment_ref IS NULL OR payment_ref = '')", Integer.class, showtimeId);
    }

    protected static String bookingJson(Object customerId, Object showtimeId, Object quantity) {
        return "{\"customerId\":%s,\"showtimeId\":%s,\"quantity\":%s}".formatted(customerId, showtimeId, quantity);
    }
}
