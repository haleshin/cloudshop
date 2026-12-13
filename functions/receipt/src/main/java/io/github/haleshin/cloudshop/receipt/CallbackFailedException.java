package io.github.haleshin.cloudshop.receipt;

/** The callback may work on a retry (5xx, timeout, I/O error). Thrown out of the handler, so Lambda retries. */
final class CallbackFailedException extends RuntimeException {

    CallbackFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
