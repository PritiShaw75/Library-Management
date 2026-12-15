package com.library.test;

import com.library.exception.AuthorizationException;
import com.library.exception.ErrorCode;
import com.library.exception.PersistenceException;
import com.library.exception.ValidationException;
import com.library.model.StaffRole;
import com.library.security.InputSanitizer;
import com.library.security.PasswordHasher;
import com.library.security.SecurityContext;
import com.library.service.LibrarySystemFacade;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

/**
 * Verifies PBKDF2 auth, lockout, RBAC, session timeout, injection neutralization, HMAC tamper detection,
 * and local recovery/Create-ID workflows.
 */
public final class SecurityAndIntegrityTest {
    public static void runAll() throws Exception {
        testPasswordPolicyAndWiping();
        testBruteForceLockoutAndRecovery();
        testRbacAndSessionTimeout();
        testInjectionAndPathTraversalDefenses();
        testHmacTamperDetection();
        testLocalRecoveryAndCreateIdSecurity();
    }

    private static void testPasswordPolicyAndWiping() throws Exception {
        Assert.assertThrows(ValidationException.class,
                () -> PasswordHasher.hashNew("short1!A".toCharArray()),
                "Password shorter than 10 chars must fail");
        Assert.assertThrows(ValidationException.class,
                () -> PasswordHasher.hashNew("alllowercase1!".toCharArray()),
                "Password without uppercase must fail");
        Assert.assertThrows(ValidationException.class,
                () -> PasswordHasher.hashNew("NoDigitsHere!!".toCharArray()),
                "Password without digit must fail");
        Assert.assertThrows(ValidationException.class,
                () -> PasswordHasher.hashNew("Has Space123!".toCharArray()),
                "Password with whitespace must fail");

        Path temp = TestHarness.createTempWorkspace("pw-wipe");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            char[] bootstrapPw = "StrongAdmin!123".toCharArray();
            facade.auth().bootstrapInitialAdmin("admin", "Admin User", "admin@lib.edu", "+15551234567", bootstrapPw);
            for (char c : bootstrapPw) {
                Assert.assertEquals('\0', c, "Password char[] buffer must be wiped after bootstrap");
            }

            char[] loginPw = "StrongAdmin!123".toCharArray();
            SecurityContext ctx = facade.auth().login("admin", loginPw);
            for (char c : loginPw) {
                Assert.assertEquals('\0', c, "Password char[] buffer must be wiped after login");
            }

            char[] wrongCurrent = "WrongPass!1234".toCharArray();
            char[] nextPw = "StrongAdmin!123".toCharArray();
            Assert.assertLibraryError(ErrorCode.AUTHENTICATION_FAILED,
                    () -> facade.auth().changeOwnPassword(ctx, wrongCurrent, nextPw),
                    "Wrong current password must fail even if newPassword equals stored password");

            facade.auth().changeOwnPassword(ctx, "StrongAdmin!123".toCharArray(), "UpdatedAdmin#999".toCharArray());
            Assert.assertLibraryError(ErrorCode.AUTHENTICATION_FAILED,
                    () -> facade.auth().login("admin", "StrongAdmin!123".toCharArray()),
                    "Old password must stop working after change");
            SecurityContext relogin = facade.auth().login("admin", "UpdatedAdmin#999".toCharArray());
            Assert.assertEquals("admin", relogin.getUsername(), "New password login must succeed");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testBruteForceLockoutAndRecovery() throws Exception {
        Path temp = TestHarness.createTempWorkspace("lockout");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            TestHarness.bootstrapAndLoginAdmin(facade);

            for (int i = 0; i < 4; i++) {
                Assert.assertLibraryError(ErrorCode.AUTHENTICATION_FAILED,
                        () -> facade.auth().login("admin", "WrongPassword!9".toCharArray()),
                        "Attempt " + (i + 1) + " should report AUTHENTICATION_FAILED");
            }
            Assert.assertLibraryError(ErrorCode.ACCOUNT_LOCKED,
                    () -> facade.auth().login("admin", "WrongPassword!9".toCharArray()),
                    "5th failed attempt must lock account");

            Assert.assertLibraryError(ErrorCode.ACCOUNT_LOCKED,
                    () -> facade.auth().login("admin", "Admin@123456!".toCharArray()),
                    "Valid password must be rejected during lockout");

            clock.advance(Duration.ofMinutes(6));
            SecurityContext recovered = facade.auth().login("admin", "Admin@123456!".toCharArray());
            Assert.assertEquals("admin", recovered.getUsername(), "Login must succeed after lockout expires");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testRbacAndSessionTimeout() throws Exception {
        Path temp = TestHarness.createTempWorkspace("rbac");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);

            facade.auth().createStaffAccount(admin, "lib1", "Librarian One", "lib1@lib.edu", "+15551112222",
                    StaffRole.LIBRARIAN, "LibPass@2026!".toCharArray());
            facade.auth().createStaffAccount(admin, "asst1", "Assistant One", "asst1@lib.edu", "+15551113333",
                    StaffRole.ASSISTANT, "AsstPass@2026!".toCharArray());

            SecurityContext librarian = facade.auth().login("lib1", "LibPass@2026!".toCharArray());
            SecurityContext assistant = facade.auth().login("asst1", "AsstPass@2026!".toCharArray());

            facade.books().getAvailableBooks(assistant);
            Assert.assertThrows(AuthorizationException.class,
                    () -> facade.books().addBook(assistant, "BK-1", "9780134685991", "Title", "Author", "Tech", 2020, 1),
                    "Assistant must not add books");
            Assert.assertThrows(AuthorizationException.class,
                    () -> facade.reports().exportCatalogCsv(assistant, "catalog.csv"),
                    "Assistant must not export CSV");

            facade.books().addBook(librarian, "BK-1", "9780134685991", "Effective Java", "Joshua Bloch", "SE", 2018, 2);
            facade.reports().exportCatalogCsv(librarian, "catalog.csv");
            Assert.assertThrows(AuthorizationException.class,
                    () -> facade.auth().createStaffAccount(librarian, "hacker", "H", "h@lib.edu", "+15550009999",
                            StaffRole.ADMIN, "HackPass@2026!".toCharArray()),
                    "Librarian must not create staff");
            Assert.assertThrows(AuthorizationException.class,
                    () -> facade.reports().verifyIntegrity(librarian),
                    "Librarian must not invoke admin integrity command");

            Assert.assertLibraryError(ErrorCode.VALIDATION_ERROR,
                    () -> facade.auth().setStaffActive(admin, "admin", false),
                    "Must prevent deactivating last active admin");

            clock.advance(Duration.ofMinutes(31));
            Assert.assertThrows(AuthorizationException.class,
                    () -> facade.books().getAvailableBooks(librarian),
                    "Session must expire after inactivity timeout");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testInjectionAndPathTraversalDefenses() throws Exception {
        Path temp = TestHarness.createTempWorkspace("injection");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);

            Assert.assertThrows(ValidationException.class,
                    () -> facade.books().addBook(admin, "BK-1", "9780134685991", "Title\u001B[31mEvil", "Author", "Cat", 2020, 1),
                    "ANSI escape sequence in title must be rejected");
            Assert.assertThrows(ValidationException.class,
                    () -> facade.students().registerStudent(admin, "STU-1", "Alice\nFAKE LOG", "a@uni.edu", "+15551234567", "CS", 2024, 3),
                    "Newline log injection in student name must be rejected");

            Assert.assertThrows(ValidationException.class,
                    () -> facade.reports().exportCatalogCsv(admin, "../outside.csv"),
                    "Parent traversal in export filename must be rejected");
            Assert.assertThrows(ValidationException.class,
                    () -> facade.reports().exportCatalogCsv(admin, "sub\\outside.csv"),
                    "Backslash in export filename must be rejected");

            facade.books().addBook(admin, "BK-CSV", "9780134685991", "=CMD('calc')", "Joshua Bloch", "SE", 2018, 1);
            Path exported = facade.reports().exportCatalogCsv(admin, "safe_export.csv");
            String csvContent = Files.readString(exported, StandardCharsets.UTF_8);
            Assert.assertTrue(csvContent.contains("\"'=CMD('calc')\""),
                    "Leading '=' in CSV cell must be neutralized against formula injection");
            Assert.assertEquals("hello  world", InputSanitizer.sanitizeForLog("hello\n\u001B[31m world"),
                    "sanitizeForLog must strip ANSI and newlines");
            Assert.assertThrows(PersistenceException.class,
                    () -> com.library.util.JsonCodec.parse("{\"n\": 1e99999}"),
                    "Infinite JSON numbers must be rejected");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testHmacTamperDetection() throws Exception {
        Path temp = TestHarness.createTempWorkspace("tamper");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);
            facade.books().addBook(admin, "BK-1", "9780134685991", "Effective Java", "Joshua Bloch", "SE", 2018, 3);
            facade.reports().verifyIntegrity(admin);

            Path booksFile = temp.resolve("data").resolve("books.json");
            String original = Files.readString(booksFile, StandardCharsets.UTF_8);
            String tampered = original.replace("\"availableCopies\": 3", "\"availableCopies\": 999");
            Files.writeString(booksFile, tampered, StandardCharsets.UTF_8);

            LibrarySystemFacade reloaded = new LibrarySystemFacade(facade.getConfig(), clock);
            PersistenceException ex = Assert.assertThrows(PersistenceException.class,
                    reloaded::initialize,
                    "Tampered books.json must trigger INTEGRITY_VIOLATION on load");
            Assert.assertEquals(ErrorCode.INTEGRITY_VIOLATION, ex.getErrorCode(), "Expected INTEGRITY_VIOLATION");

            Files.writeString(booksFile, original, StandardCharsets.UTF_8);
            byte[] booksBytes = Files.readAllBytes(booksFile);
            byte[] booksTag = Files.readAllBytes(temp.resolve("data").resolve("books.json.hmac"));
            Files.write(temp.resolve("data").resolve("students.json"), booksBytes);
            Files.write(temp.resolve("data").resolve("students.json.hmac"), booksTag);

            LibrarySystemFacade swapped = new LibrarySystemFacade(facade.getConfig(), clock);
            PersistenceException swapEx = Assert.assertThrows(PersistenceException.class,
                    swapped::initialize,
                    "Swapped file/tag pair must fail filename-bound HMAC check");
            Assert.assertEquals(ErrorCode.INTEGRITY_VIOLATION, swapEx.getErrorCode(), "Expected INTEGRITY_VIOLATION on swap");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testLocalRecoveryAndCreateIdSecurity() throws Exception {
        Path temp = TestHarness.createTempWorkspace("recovery");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            TestHarness.bootstrapAndLoginAdmin(facade);

            for (int i = 0; i < 5; i++) {
                try {
                    facade.auth().login("admin", "WrongPass@123!".toCharArray());
                } catch (Exception ignored) {
                    // Expected lockout sequence
                }
            }
            Assert.assertLibraryError(ErrorCode.ACCOUNT_LOCKED,
                    () -> facade.auth().login("admin", "Admin@123456!".toCharArray()),
                    "Admin must be locked before recovery");

            Path codeFile = facade.auth().requestPasswordRecovery("admin");
            Assert.assertTrue(Files.exists(codeFile), "Recovery code file must be created for active user");
            String recoveryCode = extractCodeFromFile(codeFile);

            Assert.assertLibraryError(ErrorCode.AUTHENTICATION_FAILED,
                    () -> facade.auth().registerStaffWithLocalCode(
                            recoveryCode, "badguy", "Bad Guy", "b@uni.edu", "+15551234567",
                            StaffRole.ADMIN, "StrongPass@2026!".toCharArray()),
                    "Purpose mismatch must reject PASSWORD_RESET code during registration");

            facade.auth().resetPasswordWithRecoveryCode("admin", recoveryCode, "Recovered@2026!".toCharArray());
            Assert.assertFalse(Files.exists(codeFile), "Recovery code file must be deleted after consumption");

            SecurityContext relogin = facade.auth().login("admin", "Recovered@2026!".toCharArray());
            Assert.assertEquals("admin", relogin.getUsername(), "Recovered password must unlock and authenticate");

            Path regFile = facade.auth().requestRegistrationCode();
            String expiredRegCode = extractCodeFromFile(regFile);
            clock.advance(Duration.ofMinutes(11));
            Assert.assertLibraryError(ErrorCode.AUTHENTICATION_FAILED,
                    () -> facade.auth().registerStaffWithLocalCode(
                            expiredRegCode, "lateuser", "Late User", "late@uni.edu", "+15551234568",
                            StaffRole.LIBRARIAN, "StrongPass@2026!".toCharArray()),
                    "Expired code must be rejected");

            Path regFile2 = facade.auth().requestRegistrationCode();
            Assert.assertTrue(Files.exists(regFile2), "Second registration code file should exist");
            for (int i = 0; i < 4; i++) {
                Assert.assertLibraryError(ErrorCode.AUTHENTICATION_FAILED,
                        () -> facade.auth().registerStaffWithLocalCode(
                                "AAAA-BBBB-CCCC", "newlib", "New Lib", "lib@uni.edu", "+15551234569",
                                StaffRole.LIBRARIAN, "StrongPass@2026!".toCharArray()),
                        "Wrong code attempt " + (i + 1));
            }
            Assert.assertLibraryError(ErrorCode.ACCOUNT_LOCKED,
                    () -> facade.auth().registerStaffWithLocalCode(
                            "AAAA-BBBB-CCCC", "newlib", "New Lib", "lib@uni.edu", "+15551234569",
                            StaffRole.LIBRARIAN, "StrongPass@2026!".toCharArray()),
                    "5th wrong code attempt must invalidate code");
            Assert.assertFalse(Files.exists(regFile2), "Invalidated code file must be deleted");

            Path regFile3 = facade.auth().requestRegistrationCode();
            String validRegCode = extractCodeFromFile(regFile3);
            facade.auth().registerStaffWithLocalCode(
                    validRegCode, "newlib", "New Librarian", "lib@uni.edu", "+15551234569",
                    StaffRole.LIBRARIAN, "LibPass@2026!".toCharArray());
            SecurityContext libCtx = facade.auth().login("newlib", "LibPass@2026!".toCharArray());
            Assert.assertEquals(StaffRole.LIBRARIAN, libCtx.getRole(), "Created staff role must match");

            // Admin approval mode checks RBAC + admin credentials
            Assert.assertLibraryError(ErrorCode.AUTHORIZATION_DENIED,
                    () -> facade.auth().registerStaffWithAdminApproval(
                            "newlib", "LibPass@2026!".toCharArray(),
                            "blockeduser", "Blocked", "blk@uni.edu", "+15551234570",
                            StaffRole.ASSISTANT, "AsstPass@2026!".toCharArray()),
                    "Non-admin must not approve staff creation");

            facade.auth().registerStaffWithAdminApproval(
                    "admin", "Recovered@2026!".toCharArray(),
                    "approvedasst", "Approved Assistant", "app@uni.edu", "+15551234571",
                    StaffRole.ASSISTANT, "AsstPass@2026!".toCharArray());
            SecurityContext asstCtx = facade.auth().login("approvedasst", "AsstPass@2026!".toCharArray());
            Assert.assertEquals(StaffRole.ASSISTANT, asstCtx.getRole(), "Admin-approved account role must match");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static String extractCodeFromFile(Path codeFile) throws Exception {
        String content = Files.readString(codeFile, StandardCharsets.UTF_8);
        for (String line : content.split("\\R")) {
            if (line.startsWith("Code: ")) {
                return line.substring("Code: ".length()).trim();
            }
        }
        throw new AssertionError("Missing 'Code: ' line in " + codeFile);
    }
}
