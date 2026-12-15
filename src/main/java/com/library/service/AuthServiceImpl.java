package com.library.service;

import com.library.exception.AuthenticationException;
import com.library.exception.AuthorizationException;
import com.library.exception.BusinessRuleException;
import com.library.exception.DuplicateEntityException;
import com.library.exception.EntityNotFoundException;
import com.library.exception.ErrorCode;
import com.library.exception.LibraryException;
import com.library.exception.ValidationException;
import com.library.model.AuditEvent;
import com.library.model.StaffRole;
import com.library.model.StaffUser;
import com.library.repository.LibraryRepository;
import com.library.security.InputSanitizer;
import com.library.security.LocalVerificationManager;
import com.library.security.PasswordHasher;
import com.library.security.SecurityContext;
import com.library.util.AppLogger;
import com.library.util.LibraryConfig;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Default implementation of {@link AuthService} with PBKDF2 hashing, lockout, local recovery, and RBAC.
 */
public final class AuthServiceImpl implements AuthService {
    private final LibraryRepository repository;
    private final LibraryConfig config;
    private final Clock clock;
    private final AppLogger logger;
    private final LocalVerificationManager verificationManager;

    public AuthServiceImpl(
            LibraryRepository repository,
            LibraryConfig config,
            Clock clock,
            AppLogger logger) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.logger = Objects.requireNonNull(logger, "logger must not be null");
        this.verificationManager = new LocalVerificationManager(config.getDataDirectory(), clock);
    }

    @Override
    public boolean needsInitialSetup() {
        return !repository.hasAnyStaffUsers();
    }

    @Override
    public StaffUser bootstrapInitialAdmin(
            String username,
            String fullName,
            String email,
            String phone,
            char[] password) throws LibraryException {
        try {
            String validUsername = InputSanitizer.validateUsername(username);
            PasswordHasher.HashedPassword hashed = PasswordHasher.hashNew(password);

            StaffUser created = repository.executeWriteTransaction(tx -> {
                if (!tx.getStaffUsers().isEmpty()) {
                    throw new AuthorizationException(
                            "Initial administrator setup is already completed.");
                }
                StaffUser admin = new StaffUser(
                        tx.nextStaffId(),
                        validUsername,
                        fullName,
                        email,
                        phone,
                        StaffRole.ADMIN,
                        hashed);
                tx.saveStaffUser(admin);
                tx.appendAuditEvent(new AuditEvent(
                        tx.nextAuditEventId(),
                        clock.instant(),
                        validUsername,
                        "BOOTSTRAP_ADMIN",
                        "STAFF",
                        admin.getId(),
                        "SUCCESS",
                        "Initial administrator account created"));
                return new StaffUser(admin);
            });
            logger.info("AUTH", "Initial administrator bootstrapped: " + created.getUsername());
            return created;
        } finally {
            PasswordHasher.wipe(password);
        }
    }

    @Override
    public SecurityContext login(String username, char[] password) throws LibraryException {
        try {
            if (password == null || password.length == 0) {
                throw new AuthenticationException(ErrorCode.AUTHENTICATION_FAILED, "Username and password are required.");
            }
            String validUsername;
            try {
                validUsername = InputSanitizer.validateUsername(username);
            } catch (ValidationException ex) {
                throw new AuthenticationException(ErrorCode.AUTHENTICATION_FAILED, "Invalid username or password.");
            }

            Instant now = clock.instant();
            LoginOutcome outcome = repository.executeWriteTransaction(tx -> {
                StaffUser user = tx.findStaffByUsername(validUsername).orElse(null);
                if (user == null) {
                    tx.appendAuditEvent(new AuditEvent(
                            tx.nextAuditEventId(),
                            now,
                            validUsername,
                            "LOGIN",
                            "STAFF",
                            "",
                            "FAILURE",
                            "Unknown username"));
                    return LoginOutcome.failure(
                            ErrorCode.AUTHENTICATION_FAILED,
                            "Invalid username or password.");
                }
                if (!user.isActive()) {
                    tx.appendAuditEvent(new AuditEvent(
                            tx.nextAuditEventId(),
                            now,
                            validUsername,
                            "LOGIN",
                            "STAFF",
                            user.getId(),
                            "FAILURE",
                            "Inactive staff account"));
                    return LoginOutcome.failure(
                            ErrorCode.AUTHENTICATION_FAILED,
                            "Invalid username or password.");
                }
                if (user.isLocked(now)) {
                    long secondsLeft = Math.max(1L, Duration.between(now, user.getLockedUntil()).getSeconds());
                    tx.appendAuditEvent(new AuditEvent(
                            tx.nextAuditEventId(),
                            now,
                            validUsername,
                            "LOGIN",
                            "STAFF",
                            user.getId(),
                            "LOCKED",
                            "Attempt while account locked"));
                    return LoginOutcome.failure(
                            ErrorCode.ACCOUNT_LOCKED,
                            "Account is temporarily locked due to repeated failed attempts. Retry in "
                                    + secondsLeft + " second(s).");
                }

                boolean verified = PasswordHasher.verify(
                        password,
                        user.getPasswordHash(),
                        user.getSalt(),
                        user.getIterations());
                if (!verified) {
                    user.recordFailedLogin(now, config.getMaxFailedLoginAttempts(), config.getLockoutDuration());
                    tx.saveStaffUser(user);
                    boolean nowLocked = user.isLocked(now);
                    tx.appendAuditEvent(new AuditEvent(
                            tx.nextAuditEventId(),
                            now,
                            validUsername,
                            "LOGIN",
                            "STAFF",
                            user.getId(),
                            nowLocked ? "LOCKED" : "FAILURE",
                            "Bad password (attempts=" + user.getFailedLoginAttempts() + ")"));
                    if (nowLocked) {
                        return LoginOutcome.failure(
                                ErrorCode.ACCOUNT_LOCKED,
                                "Too many failed login attempts. Account locked for "
                                        + config.getLockoutDuration().toMinutes() + " minute(s).");
                    }
                    int remaining = Math.max(0, config.getMaxFailedLoginAttempts() - user.getFailedLoginAttempts());
                    return LoginOutcome.failure(
                            ErrorCode.AUTHENTICATION_FAILED,
                            "Invalid username or password. Remaining attempts before lockout: " + remaining + ".");
                }

                user.recordSuccessfulLogin();
                tx.saveStaffUser(user);
                tx.appendAuditEvent(new AuditEvent(
                        tx.nextAuditEventId(),
                        now,
                        validUsername,
                        "LOGIN",
                        "STAFF",
                        user.getId(),
                        "SUCCESS",
                        "Authenticated with role " + user.getStaffRole()));
                return LoginOutcome.success(new StaffUser(user));
            });

            if (!outcome.authenticated) {
                logger.warn("AUTH", "Login denied for '" + validUsername + "': " + outcome.errorCode);
                throw new AuthenticationException(outcome.errorCode, outcome.message);
            }

            logger.info("AUTH", "User signed in: " + outcome.user.getUsername());
            return new SecurityContext(outcome.user, config.getSessionTimeout(), clock);
        } finally {
            PasswordHasher.wipe(password);
        }
    }

    @Override
    public Path requestPasswordRecovery(String username) throws LibraryException {
        String validUsername = InputSanitizer.validateUsername(username);
        StaffUser existing = repository.findStaffByUsername(validUsername).orElse(null);
        Path generatedFile = null;
        if (existing != null && existing.isActive()) {
            generatedFile = verificationManager.issueCode(
                    LocalVerificationManager.Purpose.PASSWORD_RESET, validUsername);
        }
        final boolean issued = generatedFile != null;
        repository.executeWriteTransaction(tx -> {
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    validUsername,
                    "RECOVERY_REQUEST",
                    "STAFF",
                    existing != null ? existing.getId() : "",
                    issued ? "SUCCESS" : "IGNORED",
                    issued ? "One-time recovery code issued" : "Unknown or inactive account"));
            return null;
        });
        logger.info("AUTH", "Password recovery requested for username=" + validUsername + " issued=" + issued);
        return generatedFile != null
                ? generatedFile
                : config.getDataDirectory().resolve("recovery-code.txt");
    }

    @Override
    public void resetPasswordWithRecoveryCode(String username, String recoveryCode, char[] newPassword)
            throws LibraryException {
        try {
            String validUsername = InputSanitizer.validateUsername(username);
            PasswordHasher.HashedPassword hashed = PasswordHasher.hashNew(newPassword);
            verificationManager.verifyAndConsume(
                    LocalVerificationManager.Purpose.PASSWORD_RESET, validUsername, recoveryCode);

            repository.executeWriteTransaction(tx -> {
                StaffUser user = tx.findStaffByUsername(validUsername)
                        .orElseThrow(() -> new EntityNotFoundException("Staff account '" + validUsername + "' not found."));
                if (!user.isActive()) {
                    throw new AuthenticationException(
                            ErrorCode.AUTHENTICATION_FAILED,
                            "Staff account '" + validUsername + "' is inactive.");
                }
                user.updatePassword(hashed);
                user.recordSuccessfulLogin();
                tx.saveStaffUser(user);
                tx.appendAuditEvent(new AuditEvent(
                        tx.nextAuditEventId(),
                        clock.instant(),
                        validUsername,
                        "PASSWORD_RESET",
                        "STAFF",
                        user.getId(),
                        "SUCCESS",
                        "Password reset via verified local recovery code"));
                return null;
            });
            logger.info("AUTH", "Password reset completed for user: " + validUsername);
        } finally {
            PasswordHasher.wipe(newPassword);
        }
    }

    @Override
    public Path requestRegistrationCode() throws LibraryException {
        Path path = verificationManager.issueCode(LocalVerificationManager.Purpose.STAFF_REGISTRATION, "");
        repository.executeWriteTransaction(tx -> {
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    "system",
                    "REGISTRATION_CODE_REQUEST",
                    "STAFF",
                    "",
                    "SUCCESS",
                    "Local staff registration code issued"));
            return null;
        });
        logger.info("AUTH", "Local staff registration code generated");
        return path;
    }

    @Override
    public StaffUser registerStaffWithLocalCode(
            String registrationCode,
            String username,
            String fullName,
            String email,
            String phone,
            StaffRole role,
            char[] password) throws LibraryException {
        try {
            Objects.requireNonNull(role, "role must not be null");
            String validUsername = InputSanitizer.validateUsername(username);
            if (repository.findStaffByUsername(validUsername).isPresent()) {
                throw new DuplicateEntityException("Staff username '" + validUsername + "' already exists.");
            }
            PasswordHasher.HashedPassword hashed = PasswordHasher.hashNew(password);
            verificationManager.verifyAndConsume(
                    LocalVerificationManager.Purpose.STAFF_REGISTRATION, "", registrationCode);

            StaffUser created = repository.executeWriteTransaction(tx -> {
                if (tx.findStaffByUsername(validUsername).isPresent()) {
                    throw new DuplicateEntityException("Staff username '" + validUsername + "' already exists.");
                }
                StaffUser user = new StaffUser(
                        tx.nextStaffId(),
                        validUsername,
                        fullName,
                        email,
                        phone,
                        role,
                        hashed);
                tx.saveStaffUser(user);
                tx.appendAuditEvent(new AuditEvent(
                        tx.nextAuditEventId(),
                        clock.instant(),
                        validUsername,
                        "CREATE_ID_LOCAL_CODE",
                        "STAFF",
                        user.getId(),
                        "SUCCESS",
                        "Registered staff '" + validUsername + "' with role " + role));
                return new StaffUser(user);
            });
            logger.info("AUTH", "New staff ID registered via local code: " + created.getUsername());
            return created;
        } finally {
            PasswordHasher.wipe(password);
        }
    }

    @Override
    public StaffUser registerStaffWithAdminApproval(
            String adminUsername,
            char[] adminPassword,
            String username,
            String fullName,
            String email,
            String phone,
            StaffRole role,
            char[] password) throws LibraryException {
        try {
            SecurityContext adminSession = login(adminUsername, adminPassword);
            try {
                adminSession.requireAdminPermission();
                return createStaffAccount(adminSession, username, fullName, email, phone, role, password);
            } finally {
                adminSession.invalidate();
            }
        } finally {
            PasswordHasher.wipe(adminPassword);
            PasswordHasher.wipe(password);
        }
    }

    @Override
    public StaffUser createStaffAccount(
            SecurityContext context,
            String username,
            String fullName,
            String email,
            String phone,
            StaffRole role,
            char[] password) throws LibraryException {
        try {
            requireContext(context).requireAdminPermission();
            Objects.requireNonNull(role, "role must not be null");
            String validUsername = InputSanitizer.validateUsername(username);
            PasswordHasher.HashedPassword hashed = PasswordHasher.hashNew(password);

            StaffUser created = repository.executeWriteTransaction(tx -> {
                if (tx.findStaffByUsername(validUsername).isPresent()) {
                    throw new DuplicateEntityException("Staff username '" + validUsername + "' already exists.");
                }
                StaffUser user = new StaffUser(
                        tx.nextStaffId(),
                        validUsername,
                        fullName,
                        email,
                        phone,
                        role,
                        hashed);
                tx.saveStaffUser(user);
                tx.appendAuditEvent(new AuditEvent(
                        tx.nextAuditEventId(),
                        clock.instant(),
                        context.getUsername(),
                        "CREATE_STAFF",
                        "STAFF",
                        user.getId(),
                        "SUCCESS",
                        "Created staff '" + validUsername + "' with role " + role));
                return new StaffUser(user);
            });
            logger.info("AUTH", "Staff created by " + context.getUsername() + ": " + created.getUsername());
            return created;
        } finally {
            PasswordHasher.wipe(password);
        }
    }

    @Override
    public void setStaffActive(SecurityContext context, String username, boolean active) throws LibraryException {
        requireContext(context).requireAdminPermission();
        String validUsername = InputSanitizer.validateUsername(username);

        repository.executeWriteTransaction(tx -> {
            StaffUser target = tx.findStaffByUsername(validUsername)
                    .orElseThrow(() -> new EntityNotFoundException("Staff account '" + validUsername + "' not found."));
            if (!active && target.getStaffRole() == StaffRole.ADMIN) {
                long activeAdmins = tx.getStaffUsers().stream()
                        .filter(u -> u.isActive() && u.getStaffRole() == StaffRole.ADMIN)
                        .count();
                if (activeAdmins <= 1 && target.isActive()) {
                    throw new BusinessRuleException(
                            ErrorCode.VALIDATION_ERROR,
                            "Cannot deactivate the last active administrator account.");
                }
            }
            target.setActive(active);
            if (active) {
                target.recordSuccessfulLogin();
            }
            tx.saveStaffUser(target);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    active ? "ACTIVATE_STAFF" : "DEACTIVATE_STAFF",
                    "STAFF",
                    target.getId(),
                    "SUCCESS",
                    "Target username=" + validUsername));
            return null;
        });
        logger.info("AUTH", "Staff active=" + active + " set for " + validUsername + " by " + context.getUsername());
    }

    @Override
    public void changeOwnPassword(SecurityContext context, char[] currentPassword, char[] newPassword)
            throws LibraryException {
        try {
            requireContext(context).validateActive();
            if (currentPassword == null || currentPassword.length == 0) {
                throw new ValidationException("Current password is required.");
            }
            PasswordHasher.HashedPassword newHashed = PasswordHasher.hashNew(newPassword);

            boolean passwordUpdated = repository.executeWriteTransaction(tx -> {
                StaffUser user = tx.findStaffByUsername(context.getUsername())
                        .orElseThrow(() -> new EntityNotFoundException("Authenticated user record not found."));
                if (!PasswordHasher.verify(currentPassword, user.getPasswordHash(), user.getSalt(), user.getIterations())) {
                    tx.appendAuditEvent(new AuditEvent(
                            tx.nextAuditEventId(),
                            clock.instant(),
                            context.getUsername(),
                            "CHANGE_PASSWORD",
                            "STAFF",
                            user.getId(),
                            "FAILURE",
                            "Current password mismatch"));
                    return false;
                }
                user.updatePassword(newHashed);
                tx.saveStaffUser(user);
                tx.appendAuditEvent(new AuditEvent(
                        tx.nextAuditEventId(),
                        clock.instant(),
                        context.getUsername(),
                        "CHANGE_PASSWORD",
                        "STAFF",
                        user.getId(),
                        "SUCCESS",
                        "Password updated"));
                return true;
            });

            if (!passwordUpdated) {
                throw new AuthenticationException(ErrorCode.AUTHENTICATION_FAILED, "Current password is incorrect.");
            }
            logger.info("AUTH", "Password changed for user: " + context.getUsername());
        } finally {
            PasswordHasher.wipe(currentPassword);
            PasswordHasher.wipe(newPassword);
        }
    }

    @Override
    public List<StaffUser> listStaffUsers(SecurityContext context) throws LibraryException {
        requireContext(context).requireAdminPermission();
        return repository.getAllStaffUsers().stream()
                .sorted(Comparator.comparing(StaffUser::getUsername))
                .toList();
    }

    private static SecurityContext requireContext(SecurityContext context) throws AuthorizationException {
        if (context == null) {
            throw new AuthorizationException("Authentication is required.");
        }
        return context;
    }

    private static final class LoginOutcome {
        final boolean authenticated;
        final StaffUser user;
        final ErrorCode errorCode;
        final String message;

        private LoginOutcome(boolean authenticated, StaffUser user, ErrorCode errorCode, String message) {
            this.authenticated = authenticated;
            this.user = user;
            this.errorCode = errorCode;
            this.message = message;
        }

        static LoginOutcome success(StaffUser user) {
            return new LoginOutcome(true, user, null, null);
        }

        static LoginOutcome failure(ErrorCode errorCode, String message) {
            return new LoginOutcome(false, null, errorCode, message);
        }
    }
}
