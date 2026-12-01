package vn.rikkei.cinemabox.common;

/** Dữ liệu bị trùng (vd email đã tồn tại). GlobalExceptionHandler chuyển thành 409 CONFLICT. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
