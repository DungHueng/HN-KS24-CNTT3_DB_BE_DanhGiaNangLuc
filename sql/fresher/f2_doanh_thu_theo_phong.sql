-- F2. Doanh thu theo phòng chiếu (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
SELECT r.name AS room_name, SUM(quantily) AS so_suat, SUM(total_amount) AS doanh_thu
FROM bookings b
JOIN showtimes s ON b.showtime_id = s.id
JOIN rooms r ON s.room_id = r.id
WHERE b.status = 'CONFIRMED'
GROUP BY r.name
ORDER BY doanh_thu DESC, room_name ASC;