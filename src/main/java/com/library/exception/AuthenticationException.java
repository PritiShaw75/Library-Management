package com.library.exception;

/**
 * Thrown when credential verification fails or an account is locked.
 */
public class AuthenticationException extends LibraryException {
    private static final long serialVersionUID = 1L;

    public AuthenticationException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }
}
