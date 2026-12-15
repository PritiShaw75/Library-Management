package com.library.exception;

import java.util.Objects;

/**
 * Base exception for all domain, security, and persistence failures in the library system.
 */
public class LibraryException extends Exception {
    private static final long serialVersionUID = 1L;

    private final ErrorCode errorCode;

    public LibraryException(ErrorCode errorCode, String message) {
        super(requireMessage(message));
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
    }

    public LibraryException(ErrorCode errorCode, String message, Throwable cause) {
        super(requireMessage(message), cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    private static String requireMessage(String message) {
        if (message == null || message.isBlank()) {
            return "An unexpected library system error occurred.";
        }
        return message;
    }
}
