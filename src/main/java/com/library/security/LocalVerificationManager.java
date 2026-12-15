package com.library.security;

import com.library.exception.AuthenticationException;
import com.library.exception.ErrorCode;
import com.library.exception.PersistenceException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Issues and verifies time-limited, single-use local recovery/registration codes
 * bound to a purpose and optional subject, written strictly with owner-only file permissions.
 */
public final class LocalVerificationManager {
    public enum Purpose {
        PASSWORD_RESET,
        STAFF_REGISTRATION
    }

    private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final int CODE_LENGTH = 12;
    private static final int MAX_ATTEMPTS = 5;
    private static final Duration CODE_TTL = Duration.ofMinutes(10);
    private static final String CODE_FILE_NAME = "recovery-code.txt";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final Path dataDirectory;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();

    private ActiveChallenge activeChallenge;

    public LocalVerificationManager(Path dataDirectory, Clock clock) {
        this.dataDirectory = Objects.requireNonNull(dataDirectory, "dataDirectory must not be null")
                .toAbsolutePath().normalize();
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public Path issueCode(Purpose purpose, String subject) throws PersistenceException {
        Objects.requireNonNull(purpose, "purpose must not be null");
        String normalizedSubject = subject == null ? "" : subject.trim().toLowerCase(java.util.Locale.ROOT);
        String rawCode = generateReadableCode();
        byte[] digest = hashChallenge(purpose, normalizedSubject, normalizeInputCode(rawCode));

        lock.lock();
        try {
            Path target = dataDirectory.resolve(CODE_FILE_NAME);
            String fileContent = "LibraBooks One-Time " + purpose.name() + " Code" + System.lineSeparator()
                    + (normalizedSubject.isEmpty() ? "" : "Account: " + normalizedSubject + System.lineSeparator())
                    + "Code: " + rawCode + System.lineSeparator()
                    + "Expires: " + clock.instant().plus(CODE_TTL) + System.lineSeparator();
            try {
                IntegrityService.atomicWriteString(target, fileContent);
                IntegrityService.restrictToOwner(target);
            } catch (IOException ex) {
                throw new PersistenceException(
                        ErrorCode.PERSISTENCE_ERROR,
                        "Failed to write local verification code file.",
                        ex);
            }
            this.activeChallenge = new ActiveChallenge(
                    purpose,
                    normalizedSubject,
                    digest,
                    clock.instant().plus(CODE_TTL));

            System.out.println();
            System.out.println("====================================================================");
            System.out.println("  [SECURITY] ONE-TIME " + purpose.name() + " CODE: " + rawCode);
            if (!normalizedSubject.isEmpty()) {
                System.out.println("  Account: " + normalizedSubject);
            }
            System.out.println("  Also saved to: " + target + " (expires in 10 minutes)");
            System.out.println("====================================================================");
            return target;
        } finally {
            lock.unlock();
        }
    }

    public void verifyAndConsume(Purpose expectedPurpose, String expectedSubject, String candidateCode)
            throws AuthenticationException {
        Objects.requireNonNull(expectedPurpose, "expectedPurpose must not be null");
        String normalizedSubject = expectedSubject == null
                ? ""
                : expectedSubject.trim().toLowerCase(java.util.Locale.ROOT);
        String normalizedInput = normalizeInputCode(candidateCode);
        if (normalizedInput.isEmpty()) {
            throw new AuthenticationException(
                    ErrorCode.AUTHENTICATION_FAILED,
                    "Verification code is required.");
        }

        lock.lock();
        try {
            if (activeChallenge == null) {
                throw new AuthenticationException(
                        ErrorCode.AUTHENTICATION_FAILED,
                        "No active verification code. Please generate a new code first.");
            }
            Instant now = clock.instant();
            if (now.isAfter(activeChallenge.expiresAt)) {
                clearChallengeLocked();
                throw new AuthenticationException(
                        ErrorCode.AUTHENTICATION_FAILED,
                        "Verification code has expired. Please generate a new code.");
            }
            if (activeChallenge.purpose != expectedPurpose
                    || !activeChallenge.subject.equals(normalizedSubject)) {
                recordFailedAttemptLocked();
                throw new AuthenticationException(
                        ErrorCode.AUTHENTICATION_FAILED,
                        "Invalid verification code for this operation.");
            }

            byte[] candidateDigest = hashChallenge(expectedPurpose, normalizedSubject, normalizedInput);
            if (!MessageDigest.isEqual(activeChallenge.digest, candidateDigest)) {
                int remaining = recordFailedAttemptLocked();
                if (remaining == 0) {
                    throw new AuthenticationException(
                            ErrorCode.ACCOUNT_LOCKED,
                            "Too many invalid code attempts. Verification code invalidated; request a new one.");
                }
                throw new AuthenticationException(
                        ErrorCode.AUTHENTICATION_FAILED,
                        "Invalid verification code. Remaining attempts: " + remaining + ".");
            }

            clearChallengeLocked();
        } finally {
            lock.unlock();
        }
    }

    public void clearActiveChallenge() {
        lock.lock();
        try {
            clearChallengeLocked();
        } finally {
            lock.unlock();
        }
    }

    private int recordFailedAttemptLocked() {
        activeChallenge.attempts++;
        int remaining = Math.max(0, MAX_ATTEMPTS - activeChallenge.attempts);
        if (remaining == 0) {
            clearChallengeLocked();
        }
        return remaining;
    }

    private void clearChallengeLocked() {
        activeChallenge = null;
        try {
            Files.deleteIfExists(dataDirectory.resolve(CODE_FILE_NAME));
        } catch (IOException ignored) {
            // Best-effort cleanup
        }
    }

    private static String generateReadableCode() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH + 2);
        for (int i = 0; i < CODE_LENGTH; i++) {
            if (i > 0 && i % 4 == 0) {
                sb.append('-');
            }
            sb.append(CODE_ALPHABET.charAt(SECURE_RANDOM.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String normalizeInputCode(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = Character.toUpperCase(raw.charAt(i));
            if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static byte[] hashChallenge(Purpose purpose, String subject, String normalizedCode) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String payload = purpose.name() + "|" + subject + "|" + normalizedCode;
            return md.digest(payload.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable in this JVM.", ex);
        }
    }

    private static final class ActiveChallenge {
        final Purpose purpose;
        final String subject;
        final byte[] digest;
        final Instant expiresAt;
        int attempts;

        private ActiveChallenge(Purpose purpose, String subject, byte[] digest, Instant expiresAt) {
            this.purpose = purpose;
            this.subject = subject;
            this.digest = digest;
            this.expiresAt = expiresAt;
            this.attempts = 0;
        }
    }
}
