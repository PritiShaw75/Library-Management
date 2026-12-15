package com.library.exception;

/**
 * Thrown when input fields or invariant preconditions fail validation.
 */
public class ValidationException extends LibraryException {
    private static final long serialVersionUID = 1L;

    public ValidationException(String message) {
        super(ErrorCode.VALIDATION_ERROR, message);
    }

    public ValidationException(String message, Throwable cause) {
        super(ErrorCode.VALIDATION_ERROR, message, cause);
    }
}
