package com.library.exception;

/**
 * Machine-readable error categories for domain, security, and storage failures.
 */
public enum ErrorCode {
    VALIDATION_ERROR("Validation failed"),
    ENTITY_NOT_FOUND("Requested record was not found"),
    DUPLICATE_ENTITY("Record already exists"),
    BOOK_UNAVAILABLE("No copies available for borrowing"),
    BORROW_LIMIT_EXCEEDED("Student has reached the active borrow limit"),
    DUPLICATE_LOAN("Student already has an active loan for this book"),
    ACTIVE_LOAN_EXISTS("Operation blocked by active loan records"),
    OUTSTANDING_FINE_EXISTS("Operation blocked by unpaid fine balance"),
    STUDENT_INACTIVE("Student membership is not active"),
    INVALID_LOAN_STATE("Loan is not in a valid state for this operation"),
    AUTHENTICATION_FAILED("Authentication failed"),
    ACCOUNT_LOCKED("Account is temporarily locked due to failed attempts"),
    AUTHORIZATION_DENIED("Insufficient permissions for this operation"),
    PERSISTENCE_ERROR("Failed to read or write persistent storage"),
    INTEGRITY_VIOLATION("Storage integrity verification failed");

    private final String defaultSummary;

    ErrorCode(String defaultSummary) {
        this.defaultSummary = defaultSummary;
    }

    public String getDefaultSummary() {
        return defaultSummary;
    }
}
