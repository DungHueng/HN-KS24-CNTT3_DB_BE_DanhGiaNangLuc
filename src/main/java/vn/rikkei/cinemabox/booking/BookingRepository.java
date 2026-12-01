package vn.rikkei.cinemabox.booking;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    /** PENDING -> CONFIRMED kèm mã thanh toán. @return 1 nếu chuyển được, 0 nếu booking không còn ở PENDING. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Booking b SET b.status = '" + BookingTxSteps.STATUS_CONFIRMED + "', b.paymentRef = :paymentRef "
            + "WHERE b.id = :id AND b.status = '" + BookingTxSteps.STATUS_PENDING + "'")
    int confirmPending(@Param("id") Long id, @Param("paymentRef") String paymentRef);

    /** Xoá booking giữ tạm. @return 1 nếu xoá được, 0 nếu booking đã không còn ở PENDING (vd đã CONFIRMED). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM Booking b WHERE b.id = :id AND b.status = '" + BookingTxSteps.STATUS_PENDING + "'")
    int deletePending(@Param("id") Long id);
}
