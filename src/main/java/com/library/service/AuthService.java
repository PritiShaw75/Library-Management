package com.library.service;

import com.library.exception.LibraryException;
import com.library.model.StaffRole;
import com.library.model.StaffUser;
import com.library.security.SecurityContext;

import java.nio.file.Path;
import java.util.List;

/**
 * Authentication, initial admin bootstrap, local recovery/registration, and RBAC staff management service.
 */
public interface AuthService {
    boolean needsInitialSetup();

    StaffUser bootstrapInitialAdmin(
            String username,
            String fullName,
            String email,
            String phone,
            char[] password) throws LibraryException;

    SecurityContext login(String username, char[] password) throws LibraryException;

    Path requestPasswordRecovery(String username) throws LibraryException;

    void resetPasswordWithRecoveryCode(String username, String recoveryCode, char[] newPassword)
            throws LibraryException;

    Path requestRegistrationCode() throws LibraryException;

    StaffUser registerStaffWithLocalCode(
            String registrationCode,
            String username,
            String fullName,
            String email,
            String phone,
            StaffRole role,
            char[] password) throws LibraryException;

    StaffUser registerStaffWithAdminApproval(
            String adminUsername,
            char[] adminPassword,
            String username,
            String fullName,
            String email,
            String phone,
            StaffRole role,
            char[] password) throws LibraryException;

    StaffUser createStaffAccount(
            SecurityContext context,
            String username,
            String fullName,
            String email,
            String phone,
            StaffRole role,
            char[] password) throws LibraryException;

    void setStaffActive(SecurityContext context, String username, boolean active) throws LibraryException;

    void changeOwnPassword(SecurityContext context, char[] currentPassword, char[] newPassword)
            throws LibraryException;

    List<StaffUser> listStaffUsers(SecurityContext context) throws LibraryException;
}
