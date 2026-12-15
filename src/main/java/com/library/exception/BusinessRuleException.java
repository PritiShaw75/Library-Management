package com.library.exception;

/**
 * Thrown when a library domain policy or state transition rule is violated.
 */
public class BusinessRuleException extends LibraryException {
    private static final long serialVersionUID = 1L;

    public BusinessRuleException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
