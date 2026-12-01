package vn.rikkei.cinemabox.showtime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShowtimeRepository extends JpaRepository<Showtime, Long> {

    /**
     * Giữ ghế nguyên tử: chỉ trừ khi còn đủ ghế. Việc kiểm tra và trừ nằm trong CÙNG một câu UPDATE
     * nên DB tự tuần tự hoá các request đồng thời trên cùng dòng (không có race đọc -> kiểm tra -> ghi).
     *
     * @return 1 nếu giữ được ghế, 0 nếu không đủ ghế (hoặc không có suất chiếu)
     */
    @Modifying
    @Query("UPDATE Showtime s SET s.availableSeats = s.availableSeats - :qty "
            + "WHERE s.id = :id AND s.availableSeats >= :qty")
    int reserveSeats(@Param("id") Long showtimeId, @Param("qty") int quantity);

    /** Trả lại ghế đã giữ (khi thanh toán thất bại hoặc lỗi bất ngờ sau khi đã giữ ghế). */
    @Modifying
    @Query("UPDATE Showtime s SET s.availableSeats = s.availableSeats + :qty WHERE s.id = :id")
    int releaseSeats(@Param("id") Long showtimeId, @Param("qty") int quantity);
}
