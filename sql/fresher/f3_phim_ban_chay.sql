-- F3. Phim bán chạy (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
SELECT m.title AS ten_phim, COUNT(b.id) AS so_luot_dat, SUM(b.quantity) AS tong_ve
FROM bookings b
JOIN showtimes s ON b.showtime_id = s.id
JOIN movies m ON s.movie_id = m.id
WHERE b.status = 'CONFIRMED'
GROUP BY m.title
HAVING COUNT(b.id) >= 2
ORDER BY so_luot_dat DESC, tong_ve DESC, ten_phim ASC;