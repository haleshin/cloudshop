package io.github.haleshin.cloudshop.web;

import org.springframework.http.HttpStatus;

/**
 * A request that ends with a known error: {@link ApiErrorHandler} turns it into
 * {@code {"status":"error","error":<code>,"message":<message>}} with the given HTTP status.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static ApiException notFound(String code, String message) {
        return new ApiException(HttpStatus.NOT_FOUND, code, message);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}
