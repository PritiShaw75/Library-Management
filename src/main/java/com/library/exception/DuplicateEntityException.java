package com.library.exception;

/**
 * Thrown when creating a record conflicts with an existing unique identifier or key.
 */
public class DuplicateEntityException extends LibraryException {
    private static final long serialVersionUID = 1L;

    public DuplicateEntityException(String message) {
        super(ErrorCode.DUPLICATE_ENTITY, message);
    }
}
