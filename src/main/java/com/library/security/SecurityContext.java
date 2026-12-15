package com.library.security;

import com.library.exception.AuthorizationException;
import com.library.model.StaffRole;
import com.library.model.StaffUser;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Represents an authenticated user session with sliding inactivity timeout and RBAC enforcement.
 */
public final class SecurityContext {
    private final String staffId;
    private final String username;
    private final String fullName;
    private final StaffRole role;
    private final Duration sessionTimeout;
    private final Clock clock;
    private volatile Instant lastActivityAt;
    private volatile boolean terminated;

    public SecurityContext(StaffUser user, Duration sessionTimeout, Clock clock) {
        Objects.requireNonNull(user, "user must not be null");
        this.staffId = user.getId();
        this.username = user.getUsername();
        this.fullName = user.getFullName();
        this.role = user.getStaffRole();
        this.sessionTimeout = Objects.requireNonNull(sessionTimeout, "sessionTimeout must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.lastActivityAt = clock.instant();
        this.terminated = false;
    }

    public void validateActive() throws AuthorizationException {
        if (terminated) {
            throw new AuthorizationException("Session has been logged out. Please sign in again.", true);
        }
        Instant now = clock.instant();
        if (Duration.between(lastActivityAt, now).compareTo(sessionTimeout) > 0) {
            terminated = true;
            throw new AuthorizationException("Session expired due to inactivity. Please sign in again.", true);
        }
        lastActivityAt = now;
    }

    public void requireCatalogAndStudentPermission() throws AuthorizationException {
        validateActive();
        if (!role.canManageCatalogAndStudents()) {
            throw new AuthorizationException(
                    "Access denied: role '" + role.getDisplayName() + "' cannot modify catalog or student records.");
        }
    }

    public void requireCirculationPermission() throws AuthorizationException {
        validateActive();
        if (!role.canCirculateBooks()) {
            throw new AuthorizationException(
                    "Access denied: role '" + role.getDisplayName() + "' cannot perform book circulation.");
        }
    }

    public void requireAuditAndExportPermission() throws AuthorizationException {
        validateActive();
        if (!role.canViewAuditAndExport()) {
            throw new AuthorizationException(
                    "Access denied: role '" + role.getDisplayName() + "' cannot view audit logs or export reports.");
        }
    }

    public void requireAdminPermission() throws AuthorizationException {
        validateActive();
        if (!role.canManageStaff()) {
            throw new AuthorizationException("Access denied: administrator privileges required.");
        }
    }

    public void invalidate() {
        this.terminated = true;
    }

    public String getStaffId() {
        return staffId;
    }

    public String getUsername() {
        return username;
    }

    public String getFullName() {
        return fullName;
    }

    public StaffRole getRole() {
        return role;
    }
}
