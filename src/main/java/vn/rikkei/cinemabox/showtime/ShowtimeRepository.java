package vn.rikkei.cinemabox.showtime;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShowtimeRepository extends JpaRepository<Showtime, Long> {

    /**
     * Giữ ghế nguyên tử: chỉ trừ khi còn đủ ghế. Việc kiểm tra và trừ nằm trong CÙNG một câu UPDATE
     * nên DB khoá dòng và tuần tự hoá các request đồng thời (không có race đọc -> kiểm tra -> ghi).
     *
     * @return 1 nếu giữ được ghế, 0 nếu không đủ ghế (hoặc không có suất chiếu)
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Showtime s SET s.availableSeats = s.availableSeats - :qty "
            + "WHERE s.id = :id AND s.availableSeats >= :qty")
    int reserveSeats(@Param("id") Long showtimeId, @Param("qty") int quantity);

    /** Trả lại ghế đã giữ (thanh toán thất bại hoặc lỗi sau khi đã giữ ghế). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Showtime s SET s.availableSeats = s.availableSeats + :qty WHERE s.id = :id")
    int releaseSeats(@Param("id") Long showtimeId, @Param("qty") int quantity);

    /**
     * Ghế trống + ghế đang giữ tạm (booking PENDING) của suất chiếu, tính trong MỘT câu lệnh để hai con số
     * thuộc cùng một snapshot. (Đọc bằng hai câu riêng sẽ sai: nếu giữa hai lần đọc có request trả ghế
     * — xoá PENDING và cộng ghế — thì số ghế đó lọt khỏi cả hai lần đọc.)
     *
     * @return empty nếu suất chiếu không tồn tại
     */
    @Query(nativeQuery = true, value = "SELECT s.available_seats + COALESCE((SELECT SUM(b.quantity) FROM bookings b "
            + "WHERE b.showtime_id = s.id AND b.status = 'PENDING'), 0) FROM showtimes s WHERE s.id = :id")
    Optional<Long> findAvailablePlusHeldSeats(@Param("id") Long showtimeId);
}
