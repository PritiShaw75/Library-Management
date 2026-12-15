package com.library.exception;

/**
 * Thrown when an authenticated principal lacks permission or has an expired session.
 */
public class AuthorizationException extends LibraryException {
    private static final long serialVersionUID = 1L;

    private final boolean sessionExpired;

    public AuthorizationException(String message) {
        this(message, false);
    }

    public AuthorizationException(String message, boolean sessionExpired) {
        super(ErrorCode.AUTHORIZATION_DENIED, message);
        this.sessionExpired = sessionExpired;
    }

    public boolean isSessionExpired() {
        return sessionExpired;
    }
}
