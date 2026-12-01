-- I1. Phim chính kịch, hài dài từ 100 phút (xem đề).
-- Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
SELECT title, genre, duration_min
FROM movies
WHERE genre = 'DRAMA'
   OR genre = 'COMEDY'
   AND duration >= 100
ORDER BY duration_min DESC, title ASC;