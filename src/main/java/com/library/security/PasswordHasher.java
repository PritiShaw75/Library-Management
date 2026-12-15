package com.library.security;

import com.library.exception.ValidationException;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * PBKDF2WithHmacSHA256 password hashing and constant-time credential verification.
 */
public final class PasswordHasher {
    public static final int DEFAULT_ITERATIONS = 210_000;
    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;
    private static final int MIN_PASSWORD_LENGTH = 10;
    private static final int MAX_PASSWORD_LENGTH = 128;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private PasswordHasher() {
    }

    public static void validatePasswordStrength(char[] password) throws ValidationException {
        if (password == null || password.length < MIN_PASSWORD_LENGTH || password.length > MAX_PASSWORD_LENGTH) {
            throw new ValidationException(
                    "Password must be between " + MIN_PASSWORD_LENGTH + " and " + MAX_PASSWORD_LENGTH + " characters.");
        }
        boolean hasUpper = false;
        boolean hasLower = false;
        boolean hasDigit = false;
        boolean hasSpecial = false;
        for (char c : password) {
            if (Character.isISOControl(c) || Character.isWhitespace(c)) {
                throw new ValidationException("Password must not contain spaces or control characters.");
            }
            if (Character.isUpperCase(c)) {
                hasUpper = true;
            } else if (Character.isLowerCase(c)) {
                hasLower = true;
            } else if (Character.isDigit(c)) {
                hasDigit = true;
            } else {
                hasSpecial = true;
            }
        }
        if (!hasUpper || !hasLower || !hasDigit || !hasSpecial) {
            throw new ValidationException(
                    "Password must include at least one uppercase letter, lowercase letter, digit, and special character.");
        }
    }

    public static HashedPassword hashNew(char[] password) throws ValidationException {
        validatePasswordStrength(password);
        byte[] salt = new byte[SALT_BYTES];
        SECURE_RANDOM.nextBytes(salt);
        byte[] derived = derive(password, salt, DEFAULT_ITERATIONS);
        try {
            return new HashedPassword(
                    Base64.getEncoder().encodeToString(derived),
                    Base64.getEncoder().encodeToString(salt),
                    DEFAULT_ITERATIONS);
        } finally {
            Arrays.fill(derived, (byte) 0);
        }
    }

    public static boolean verify(char[] candidatePassword, String expectedHashBase64, String saltBase64, int iterations) {
        if (candidatePassword == null || candidatePassword.length == 0
                || expectedHashBase64 == null || saltBase64 == null || iterations < 10_000) {
            return false;
        }
        byte[] expectedBytes;
        byte[] saltBytes;
        try {
            expectedBytes = Base64.getDecoder().decode(expectedHashBase64);
            saltBytes = Base64.getDecoder().decode(saltBase64);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        byte[] candidateBytes = derive(candidatePassword, saltBytes, iterations);
        try {
            return MessageDigest.isEqual(expectedBytes, candidateBytes);
        } finally {
            Arrays.fill(candidateBytes, (byte) 0);
        }
    }

    public static void wipe(char[] sensitive) {
        if (sensitive != null) {
            Arrays.fill(sensitive, '\0');
        }
    }

    private static byte[] derive(char[] password, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, iterations, KEY_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return factory.generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("PBKDF2WithHmacSHA256 is unavailable in this JVM.", ex);
        } finally {
            spec.clearPassword();
        }
    }

    public static final class HashedPassword {
        private final String hashBase64;
        private final String saltBase64;
        private final int iterations;

        public HashedPassword(String hashBase64, String saltBase64, int iterations) {
            this.hashBase64 = hashBase64;
            this.saltBase64 = saltBase64;
            this.iterations = iterations;
        }

        public String getHashBase64() {
            return hashBase64;
        }

        public String getSaltBase64() {
            return saltBase64;
        }

        public int getIterations() {
            return iterations;
        }
    }
}
