package com.library.test;

import com.library.exception.ErrorCode;
import com.library.exception.LibraryException;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Zero-dependency assertion helpers for the Library Management System test suite.
 */
public final class Assert {
    private Assert() {
    }

    public static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Expected true: " + message);
        }
    }

    public static void assertFalse(boolean condition, String message) {
        if (condition) {
            throw new AssertionError("Expected false: " + message);
        }
    }

    public static void assertEquals(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + " | expected=<" + expected + "> actual=<" + actual + ">");
        }
    }

    public static void assertMoneyEquals(String expected, BigDecimal actual, String message) {
        BigDecimal exp = new BigDecimal(expected);
        if (actual == null || exp.compareTo(actual) != 0) {
            throw new AssertionError(message + " | expected=$" + expected + " actual=$" + actual);
        }
    }

    public static void assertNotNull(Object value, String message) {
        if (value == null) {
            throw new AssertionError("Expected non-null: " + message);
        }
    }

    public static <T extends Throwable> T assertThrows(Class<T> expectedType, ThrowingRunnable action, String message) {
        try {
            action.run();
        } catch (Throwable ex) {
            if (expectedType.isInstance(ex)) {
                return expectedType.cast(ex);
            }
            throw new AssertionError(
                    message + " | expected exception " + expectedType.getSimpleName()
                            + " but threw " + ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                    ex);
        }
        throw new AssertionError(message + " | expected " + expectedType.getSimpleName() + " but nothing was thrown.");
    }

    public static LibraryException assertLibraryError(ErrorCode expectedCode, ThrowingRunnable action, String message) {
        LibraryException ex = assertThrows(LibraryException.class, action, message);
        assertEquals(expectedCode, ex.getErrorCode(), message + " (ErrorCode mismatch: " + ex.getMessage() + ")");
        return ex;
    }

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }
}
