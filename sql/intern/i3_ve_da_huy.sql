-- I3. Danh sách vé đã huỷ (xem đề).
-- Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
SELECT b.booking_id, c.full_name, c.email, m.title, b.created_at
FROM bookings b
JOIN customers c ON b.user_id = c.id
JOIN movies m ON b.movie_id = m.id

WHERE b.status = 'CANCELLED'
ORDER BY b.created DESC;
