package com.library.model;

import com.library.exception.ValidationException;
import com.library.security.InputSanitizer;
import com.library.security.PasswordHasher;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Authenticated staff operator account with RBAC role and brute-force lockout state.
 */
public final class StaffUser extends Person {
    private final String username;
    private String passwordHash;
    private String salt;
    private int iterations;
    private StaffRole staffRole;
    private boolean active;
    private int failedLoginAttempts;
    private Instant lockedUntil;

    public StaffUser(
            String staffId,
            String username,
            String fullName,
            String email,
            String phone,
            StaffRole staffRole,
            PasswordHasher.HashedPassword hashedPassword) throws ValidationException {
        this(
                staffId,
                username,
                fullName,
                email,
                phone,
                staffRole,
                hashedPassword.getHashBase64(),
                hashedPassword.getSaltBase64(),
                hashedPassword.getIterations(),
                true,
                0,
                null,
                Instant.now(),
                Instant.now());
    }

    public StaffUser(
            String staffId,
            String username,
            String fullName,
            String email,
            String phone,
            StaffRole staffRole,
            String passwordHash,
            String salt,
            int iterations,
            boolean active,
            int failedLoginAttempts,
            Instant lockedUntil,
            Instant createdAt,
            Instant updatedAt) throws ValidationException {
        super(staffId, fullName, email, phone, createdAt, updatedAt);
        this.username = InputSanitizer.validateUsername(username);
        this.staffRole = Objects.requireNonNull(staffRole, "staffRole must not be null");
        if (passwordHash == null || passwordHash.isBlank() || salt == null || salt.isBlank()) {
            throw new ValidationException("Password credentials are invalid.");
        }
        if (iterations < 10_000) {
            throw new ValidationException("Password hashing iteration count is below security minimum.");
        }
        this.passwordHash = passwordHash;
        this.salt = salt;
        this.iterations = iterations;
        this.active = active;
        this.failedLoginAttempts = Math.max(0, failedLoginAttempts);
        this.lockedUntil = lockedUntil;
    }

    public StaffUser(StaffUser other) {
        super(other);
        this.username = other.username;
        this.passwordHash = other.passwordHash;
        this.salt = other.salt;
        this.iterations = other.iterations;
        this.staffRole = other.staffRole;
        this.active = other.active;
        this.failedLoginAttempts = other.failedLoginAttempts;
        this.lockedUntil = other.lockedUntil;
    }

    @Override
    public String getRole() {
        return staffRole.name();
    }

    public boolean isLocked(Instant now) {
        return lockedUntil != null && now.isBefore(lockedUntil);
    }

    public void recordFailedLogin(Instant now, int maxAttempts, Duration lockoutDuration) {
        if (lockedUntil != null && !now.isBefore(lockedUntil)) {
            failedLoginAttempts = 0;
            lockedUntil = null;
        }
        failedLoginAttempts++;
        if (failedLoginAttempts >= maxAttempts) {
            lockedUntil = now.plus(lockoutDuration);
        }
        touch();
    }

    public void recordSuccessfulLogin() {
        this.failedLoginAttempts = 0;
        this.lockedUntil = null;
        touch();
    }

    public void updatePassword(PasswordHasher.HashedPassword newHashedPassword) {
        Objects.requireNonNull(newHashedPassword, "newHashedPassword must not be null");
        this.passwordHash = newHashedPassword.getHashBase64();
        this.salt = newHashedPassword.getSaltBase64();
        this.iterations = newHashedPassword.getIterations();
        touch();
    }

    public void setStaffRole(StaffRole staffRole) {
        this.staffRole = Objects.requireNonNull(staffRole, "staffRole must not be null");
        touch();
    }

    public void setActive(boolean active) {
        this.active = active;
        touch();
    }

    public String getUsername() {
        return username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getSalt() {
        return salt;
    }

    public int getIterations() {
        return iterations;
    }

    public StaffRole getStaffRole() {
        return staffRole;
    }

    public boolean isActive() {
        return active;
    }

    public int getFailedLoginAttempts() {
        return failedLoginAttempts;
    }

    public Instant getLockedUntil() {
        return lockedUntil;
    }

    @Override
    public String toString() {
        // Deliberately omit password hash and salt from string representation.
        return String.format("%s | %s (%s) [%s] active=%s",
                getId(), username, getFullName(), staffRole, active);
    }
}
