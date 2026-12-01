package vn.rikkei.cinemabox.common;

/** Tham số yêu cầu không hợp lệ (vd page/size sai). GlobalExceptionHandler chuyển thành 400 BAD_REQUEST. */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }
}
