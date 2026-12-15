package com.library.exception;

/**
 * Thrown when persistent storage fails I/O, parsing, or cryptographic integrity verification.
 */
public class PersistenceException extends LibraryException {
    private static final long serialVersionUID = 1L;

    public PersistenceException(ErrorCode errorCode, String message) {
        super(errorCode, message);
    }

    public PersistenceException(ErrorCode errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
