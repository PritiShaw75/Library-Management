package com.library.exception;

/**
 * Thrown when a requested book, student, loan, or staff user cannot be located.
 */
public class EntityNotFoundException extends LibraryException {
    private static final long serialVersionUID = 1L;

    public EntityNotFoundException(String message) {
        super(ErrorCode.ENTITY_NOT_FOUND, message);
    }
}
