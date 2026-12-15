package com.library.cli;

import com.library.exception.AuthenticationException;
import com.library.exception.AuthorizationException;
import com.library.exception.ErrorCode;
import com.library.exception.LibraryException;
import com.library.model.AuditEvent;
import com.library.model.Book;
import com.library.model.BookAvailabilityFilter;
import com.library.model.BookSearchCriteria;
import com.library.model.LibrarySummary;
import com.library.model.LoanRecord;
import com.library.model.LoanStatus;
import com.library.model.StaffRole;
import com.library.model.StaffUser;
import com.library.model.Student;
import com.library.model.StudentStatus;
import com.library.security.InputSanitizer;
import com.library.security.PasswordHasher;
import com.library.security.SecurityContext;
import com.library.service.LibrarySystemFacade;
import com.library.util.TableFormatter;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Interactive console application driving all library catalog, student, circulation, and admin workflows.
 */
public final class LibraryCliApp {
    private static final DateTimeFormatter AUDIT_TIME_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private final LibrarySystemFacade system;
    private final ConsoleIO io;
    private SecurityContext session;

    public LibraryCliApp(LibrarySystemFacade system, ConsoleIO io) {
        this.system = Objects.requireNonNull(system, "system must not be null");
        this.io = Objects.requireNonNull(io, "io must not be null");
    }

    public int run() {
        try {
            system.initialize();
        } catch (LibraryException ex) {
            io.println("[CRITICAL ERROR] Unable to initialize library storage: "
                    + InputSanitizer.sanitizeForLog(ex.getMessage()));
            return 1;
        }

        io.printHeader("ENTERPRISE LIBRARY MANAGEMENT SYSTEM");
        io.println("  Type 'cancel' inside any entry form to abort cleanly.");

        try {
            if (system.auth().needsInitialSetup()) {
                if (!runFirstTimeSetup()) {
                    return 0;
                }
            }

            while (true) {
                if (session == null) {
                    if (!runLoginFlow()) {
                        io.println("Goodbye.");
                        return 0;
                    }
                }
                runMainMenuLoop();
            }
        } catch (ConsoleIO.EndOfInputException ex) {
            io.println();
            io.println("Input stream closed. Exiting safely.");
            return 0;
        } finally {
            if (session != null) {
                session.invalidate();
                session = null;
            }
        }
    }

    private boolean runFirstTimeSetup() {
        io.printHeader("FIRST-TIME SETUP: CREATE ADMINISTRATOR ACCOUNT");
        io.println("  Password policy: 10+ chars with uppercase, lowercase, digit, and special character (no spaces).");
        while (true) {
            try {
                String username = io.readRequiredString("  Admin Username (e.g. admin): ");
                String fullName = io.readRequiredString("  Full Name: ");
                String email = io.readRequiredString("  Email Address: ");
                String phone = io.readRequiredString("  Phone Number: ");
                char[] password = io.readConfirmedNewPassword("  Password: ", "  Confirm Password: ");
                char[] loginCopy = Arrays.copyOf(password, password.length);
                try {
                    StaffUser admin = system.auth().bootstrapInitialAdmin(username, fullName, email, phone, password);
                    io.println("  [OK] Administrator account created: " + admin.getUsername());
                    session = system.auth().login(admin.getUsername(), loginCopy);

                    boolean seedDemo = io.readYesNo(
                            "  Load sample library data (6 books + 3 students) for quick start? [Y/n]: ",
                            true);
                    if (seedDemo) {
                        int count = system.seedSampleCatalogAndStudents(session);
                        io.println("  [OK] Loaded " + count + " sample records.");
                    }
                    return true;
                } finally {
                    PasswordHasher.wipe(loginCopy);
                }
            } catch (ConsoleIO.OperationCancelledException ex) {
                io.println("  Setup cancelled. Exiting.");
                return false;
            } catch (LibraryException ex) {
                printError(ex);
            }
        }
    }

    private boolean runLoginFlow() {
        while (true) {
            io.printHeader("STAFF SIGN IN");
            io.println("  1. Sign In");
            io.println("  2. Forgot Password");
            io.println("  3. Create New Staff ID");
            io.println("  0. Exit");
            int choice = io.readMenuChoice("Select option [0-3]: ", 0, 3);
            if (choice == 0) {
                return false;
            }
            try {
                switch (choice) {
                    case 1 -> {
                        String username = io.readRequiredString("  Username: ");
                        char[] password = io.readPassword("  Password: ");
                        try {
                            session = system.auth().login(username, password);
                            io.println("  [OK] Welcome, " + InputSanitizer.sanitizeForLog(session.getFullName())
                                    + " [" + session.getRole().getDisplayName() + "]");
                            return true;
                        } finally {
                            PasswordHasher.wipe(password);
                        }
                    }
                    case 2 -> handleForgotPasswordCli();
                    case 3 -> {
                        if (handleCreateIdCli()) {
                            return true;
                        }
                    }
                    default -> {
                    }
                }
            } catch (ConsoleIO.OperationCancelledException ex) {
                io.println("  [Cancelled]");
            } catch (LibraryException ex) {
                printError(ex);
            }
        }
    }

    private void handleForgotPasswordCli() throws LibraryException {
        io.printHeader("RESET PASSWORD");
        String username = io.readRequiredString("  Staff Username: ");
        Path codeFile = system.auth().requestPasswordRecovery(username);
        io.println("  [INFO] If the account is active, a one-time recovery code was printed above and saved to:");
        io.println("         " + codeFile);
        String code = io.readRequiredString("  Enter Recovery Code: ");
        char[] newPw = io.readConfirmedNewPassword("  New Password: ", "  Confirm New Password: ");
        system.auth().resetPasswordWithRecoveryCode(username, code, newPw);
        io.println("  [OK] Password reset successfully. Please sign in with your new password.");
    }

    private boolean handleCreateIdCli() throws LibraryException {
        io.printHeader("CREATE NEW STAFF ID");
        io.println("  Authorization method: 1. Local Verification Code   2. Existing Admin Approval");
        int mode = io.readMenuChoice("  Select [1-2]: ", 1, 2);
        String code = null;
        String adminUser = null;
        char[] adminPw = null;
        if (mode == 1) {
            Path codeFile = system.auth().requestRegistrationCode();
            io.println("  [INFO] Authorization code printed above and saved to: " + codeFile);
            code = io.readRequiredString("  Enter Authorization Code: ");
        } else {
            adminUser = io.readRequiredString("  Existing Admin Username: ");
            adminPw = io.readPassword("  Existing Admin Password: ");
        }
        char[] newPw = null;
        char[] loginCopy = null;
        try {
            String username = io.readRequiredString("  New Username: ");
            String fullName = io.readRequiredString("  Full Name: ");
            String email = io.readRequiredString("  Email: ");
            String phone = io.readRequiredString("  Phone: ");
            io.println("  Role: 1. ADMIN   2. LIBRARIAN   3. ASSISTANT");
            int roleChoice = io.readMenuChoice("  Select role [1-3]: ", 1, 3);
            StaffRole role = switch (roleChoice) {
                case 1 -> StaffRole.ADMIN;
                case 2 -> StaffRole.LIBRARIAN;
                default -> StaffRole.ASSISTANT;
            };
            newPw = io.readConfirmedNewPassword("  Password: ", "  Confirm Password: ");
            loginCopy = Arrays.copyOf(newPw, newPw.length);

            StaffUser created = mode == 1
                    ? system.auth().registerStaffWithLocalCode(code, username, fullName, email, phone, role, newPw)
                    : system.auth().registerStaffWithAdminApproval(adminUser, adminPw, username, fullName, email, phone, role, newPw);
            session = system.auth().login(created.getUsername(), loginCopy);
            io.println("  [OK] Created staff ID '" + created.getUsername() + "' and signed in.");
            return true;
        } finally {
            PasswordHasher.wipe(adminPw);
            PasswordHasher.wipe(newPw);
            PasswordHasher.wipe(loginCopy);
        }
    }

    private void runMainMenuLoop() {
        while (session != null) {
            try {
                LibrarySummary summary = system.reports().getLibrarySummary(session);
                io.printHeader("MAIN DASHBOARD");
                io.println("  Signed in: " + InputSanitizer.sanitizeForLog(session.getFullName())
                        + " (" + session.getUsername() + " - " + session.getRole().getDisplayName() + ")");
                io.println(String.format(
                        "  Catalog: %d titles (%d/%d copies available) | Students: %d (%d active) | Loans: %d active (%d overdue)",
                        summary.getTotalTitles(),
                        summary.getAvailableCopies(),
                        summary.getTotalCopies(),
                        summary.getTotalStudents(),
                        summary.getActiveStudents(),
                        summary.getActiveLoans(),
                        summary.getOverdueLoans()));
                io.println("--------------------------------------------------------------------");
                io.println("  1. Book Catalog & Search");
                io.println("  2. Issue & Return Books (Circulation)");
                io.println("  3. Student Management");
                io.println("  4. Reports, Audit & Security");
                io.println("  5. Logout / Switch User");
                io.println("  0. Exit");

                int choice = io.readMenuChoice("Select option [0-5]: ", 0, 5);
                switch (choice) {
                    case 1 -> runBookMenu();
                    case 2 -> runCirculationMenu();
                    case 3 -> runStudentMenu();
                    case 4 -> runReportsAndAdminMenu();
                    case 5 -> {
                        session.invalidate();
                        session = null;
                        io.println("  [OK] Signed out.");
                        return;
                    }
                    case 0 -> {
                        session.invalidate();
                        session = null;
                        throw new ConsoleIO.EndOfInputException();
                    }
                    default -> {
                    }
                }
            } catch (AuthorizationException ex) {
                handleAuthError(ex);
            } catch (LibraryException ex) {
                printError(ex);
            }
        }
    }

    private void runBookMenu() {
        while (session != null) {
            io.printHeader("BOOK CATALOG & SEARCH");
            io.println("  1. Display Available Books");
            io.println("  2. Search Books");
            io.println("  3. Display All Books");
            io.println("  4. Add New Book");
            io.println("  5. Update Book Details");
            io.println("  6. Add / Remove Book Copies");
            io.println("  7. Remove Book");
            io.println("  0. Back to Main Dashboard");

            int choice = io.readMenuChoice("Select option [0-7]: ", 0, 7);
            if (choice == 0) {
                return;
            }
            try {
                switch (choice) {
                    case 1 -> displayBooksTable("AVAILABLE BOOKS", system.books().getAvailableBooks(session));
                    case 2 -> handleSearchBooks();
                    case 3 -> displayBooksTable("ALL CATALOGED BOOKS", system.books().getAllBooks(session));
                    case 4 -> {
                        session.requireCatalogAndStudentPermission();
                        handleAddBook();
                    }
                    case 5 -> {
                        session.requireCatalogAndStudentPermission();
                        handleUpdateBook();
                    }
                    case 6 -> {
                        session.requireCatalogAndStudentPermission();
                        handleAdjustBookCopies();
                    }
                    case 7 -> {
                        session.requireCatalogAndStudentPermission();
                        handleRemoveBook();
                    }
                    default -> {
                    }
                }
            } catch (ConsoleIO.OperationCancelledException ex) {
                io.println("  [Cancelled]");
            } catch (AuthorizationException ex) {
                handleAuthError(ex);
            } catch (LibraryException ex) {
                printError(ex);
            }
        }
    }

    private void runCirculationMenu() {
        while (session != null) {
            io.printHeader("CIRCULATION (ISSUE & RETURN BOOKS)");
            io.println("  1. Issue Book to Student");
            io.println("  2. Return Book");
            io.println("  3. Renew Loan");
            io.println("  4. View Active Loans");
            io.println("  5. View Overdue Loans");
            io.println("  6. View Student Loan History");
            io.println("  0. Back to Main Dashboard");

            int choice = io.readMenuChoice("Select option [0-6]: ", 0, 6);
            if (choice == 0) {
                return;
            }
            try {
                switch (choice) {
                    case 1 -> handleIssueBook();
                    case 2 -> handleReturnBook();
                    case 3 -> handleRenewLoan();
                    case 4 -> displayLoansTable("ACTIVE LOANS", system.circulation().getActiveLoans(session));
                    case 5 -> displayLoansTable("OVERDUE LOANS", system.circulation().getOverdueLoans(session));
                    case 6 -> {
                        String studentId = io.readRequiredString("  Student ID: ");
                        displayLoansTable("LOAN HISTORY FOR " + studentId.toUpperCase(Locale.ROOT),
                                system.circulation().getLoansForStudent(session, studentId));
                    }
                    default -> {
                    }
                }
            } catch (ConsoleIO.OperationCancelledException ex) {
                io.println("  [Cancelled]");
            } catch (AuthorizationException ex) {
                handleAuthError(ex);
            } catch (LibraryException ex) {
                printError(ex);
            }
        }
    }

    private void runStudentMenu() {
        while (session != null) {
            io.printHeader("STUDENT MANAGEMENT");
            io.println("  1. Display All Students");
            io.println("  2. Search Students");
            io.println("  3. View Student Profile & Borrowed Books");
            io.println("  4. Register New Student");
            io.println("  5. Update Student Details");
            io.println("  6. Change Student Status (ACTIVE / SUSPENDED / GRADUATED)");
            io.println("  7. Record Fine Payment");
            io.println("  8. Remove Student");
            io.println("  0. Back to Main Dashboard");

            int choice = io.readMenuChoice("Select option [0-8]: ", 0, 8);
            if (choice == 0) {
                return;
            }
            try {
                switch (choice) {
                    case 1 -> displayStudentsTable("ALL STUDENTS", system.students().getAllStudents(session));
                    case 2 -> {
                        String query = io.readOptionalString("  Search keyword (ID/Name/Email/Department, Enter for all): ", "");
                        displayStudentsTable("STUDENT SEARCH RESULTS", system.students().searchStudents(session, query));
                    }
                    case 3 -> handleViewStudentProfile();
                    case 4 -> {
                        session.requireCatalogAndStudentPermission();
                        handleRegisterStudent();
                    }
                    case 5 -> {
                        session.requireCatalogAndStudentPermission();
                        handleUpdateStudent();
                    }
                    case 6 -> {
                        session.requireCatalogAndStudentPermission();
                        handleChangeStudentStatus();
                    }
                    case 7 -> {
                        session.requireCatalogAndStudentPermission();
                        handlePayFine();
                    }
                    case 8 -> {
                        session.requireCatalogAndStudentPermission();
                        handleRemoveStudent();
                    }
                    default -> {
                    }
                }
            } catch (ConsoleIO.OperationCancelledException ex) {
                io.println("  [Cancelled]");
            } catch (AuthorizationException ex) {
                handleAuthError(ex);
            } catch (LibraryException ex) {
                printError(ex);
            }
        }
    }

    private void runReportsAndAdminMenu() {
        while (session != null) {
            io.printHeader("REPORTS, AUDIT & SECURITY");
            io.println("  1. Library Summary & Statistics");
            io.println("  2. Export Book Catalog to CSV");
            io.println("  3. Export Loan Records to CSV");
            io.println("  4. View Recent Security & Audit Events");
            io.println("  5. Manage Staff Accounts (Admin)");
            io.println("  6. Change My Password");
            io.println("  7. Verify Storage HMAC Integrity (Admin)");
            io.println("  8. Load Sample Demo Data (Admin)");
            io.println("  0. Back to Main Dashboard");

            int choice = io.readMenuChoice("Select option [0-8]: ", 0, 8);
            if (choice == 0) {
                return;
            }
            try {
                switch (choice) {
                    case 1 -> handleShowSummary();
                    case 2 -> {
                        session.requireAuditAndExportPermission();
                        String name = io.readRequiredString("  Export filename (e.g. catalog_report.csv): ");
                        Path out = system.reports().exportCatalogCsv(session, name);
                        io.println("  [OK] Exported safely to: " + out);
                    }
                    case 3 -> {
                        session.requireAuditAndExportPermission();
                        String name = io.readRequiredString("  Export filename (e.g. loans_report.csv): ");
                        Path out = system.reports().exportLoansCsv(session, name);
                        io.println("  [OK] Exported safely to: " + out);
                    }
                    case 4 -> {
                        session.requireAuditAndExportPermission();
                        handleViewAuditEvents();
                    }
                    case 5 -> {
                        session.requireAdminPermission();
                        handleManageStaffMenu();
                    }
                    case 6 -> handleChangeOwnPassword();
                    case 7 -> {
                        session.requireAdminPermission();
                        system.reports().verifyIntegrity(session);
                        io.println("  [OK] Cryptographic HMAC-SHA256 verification passed for all data stores.");
                    }
                    case 8 -> {
                        session.requireAdminPermission();
                        int added = system.seedSampleCatalogAndStudents(session);
                        io.println("  [OK] Seeded " + added + " sample catalog and student records.");
                    }
                    default -> {
                    }
                }
            } catch (ConsoleIO.OperationCancelledException ex) {
                io.println("  [Cancelled]");
            } catch (AuthorizationException ex) {
                handleAuthError(ex);
            } catch (LibraryException ex) {
                printError(ex);
            }
        }
    }

    private void handleSearchBooks() throws LibraryException {
        String keyword = io.readOptionalString("  Keyword (ID / ISBN / Title / Author / Category, Enter for all): ", "");
        String category = io.readOptionalString("  Category filter (optional, Enter to skip): ", "");
        io.println("  Availability: 1=All, 2=Available Only, 3=Out of Stock Only");
        int filterChoice = io.readMenuChoice("  Select availability filter [1-3]: ", 1, 3);
        BookAvailabilityFilter filter = switch (filterChoice) {
            case 2 -> BookAvailabilityFilter.AVAILABLE_ONLY;
            case 3 -> BookAvailabilityFilter.OUT_OF_STOCK_ONLY;
            default -> BookAvailabilityFilter.ALL;
        };
        List<Book> results = system.books().searchBooks(session, new BookSearchCriteria(keyword, category, filter));
        displayBooksTable("BOOK SEARCH RESULTS", results);
    }

    private void handleAddBook() throws LibraryException {
        String bookId = io.readRequiredString("  Book ID (e.g. BK-1010): ");
        String isbn = io.readRequiredString("  ISBN-10 or ISBN-13 (e.g. 9780134685991): ");
        String title = io.readRequiredString("  Title: ");
        String author = io.readRequiredString("  Author: ");
        String category = io.readRequiredString("  Category: ");
        int year = io.readInt("  Publication Year (1450-current): ", 1450, LocalDate.now().getYear() + 1, null);
        int copies = io.readInt("  Total Copies (1-10000): ", 1, Book.MAX_COPIES, null);

        Book added = system.books().addBook(session, bookId, isbn, title, author, category, year, copies);
        io.println("  [OK] Book added: " + InputSanitizer.sanitizeForLog(added.getDisplaySummary()));
    }

    private void handleUpdateBook() throws LibraryException {
        String bookId = io.readRequiredString("  Book ID to update: ");
        Book existing = system.books().getBookById(session, bookId);
        io.println("  Press Enter to keep the existing value shown in brackets.");
        String title = io.readOptionalString("  Title [" + existing.getTitle() + "]: ", existing.getTitle());
        String author = io.readOptionalString("  Author [" + existing.getAuthor() + "]: ", existing.getAuthor());
        String category = io.readOptionalString("  Category [" + existing.getCategory() + "]: ", existing.getCategory());
        int year = io.readInt(
                "  Publication Year [" + existing.getPublicationYear() + "]: ",
                1450,
                LocalDate.now().getYear() + 1,
                existing.getPublicationYear());

        Book updated = system.books().updateBookDetails(session, bookId, title, author, category, year);
        io.println("  [OK] Book updated: " + InputSanitizer.sanitizeForLog(updated.getDisplaySummary()));
    }

    private void handleAdjustBookCopies() throws LibraryException {
        String bookId = io.readRequiredString("  Book ID: ");
        Book existing = system.books().getBookById(session, bookId);
        io.println("  Current copies: " + existing.getAvailableCopies() + " available / " + existing.getTotalCopies() + " total");
        io.println("  1. Add Copies   2. Remove Copies");
        int action = io.readMenuChoice("  Select [1-2]: ", 1, 2);
        int count = io.readInt("  Number of copies: ", 1, Book.MAX_COPIES, null);
        Book updated = action == 1
                ? system.books().addBookCopies(session, bookId, count)
                : system.books().removeBookCopies(session, bookId, count);
        io.println("  [OK] Updated stock: " + updated.getAvailableCopies() + "/" + updated.getTotalCopies() + " available.");
    }

    private void handleRemoveBook() throws LibraryException {
        String bookId = io.readRequiredString("  Book ID to remove: ");
        Book existing = system.books().getBookById(session, bookId);
        io.println("  Target: " + InputSanitizer.sanitizeForLog(existing.getDisplaySummary()));
        if (!io.readYesNo("  Confirm permanent removal? [y/N]: ", false)) {
            io.println("  [Cancelled]");
            return;
        }
        system.books().removeBook(session, bookId);
        io.println("  [OK] Book '" + existing.getId() + "' removed from catalog.");
    }

    private void handleIssueBook() throws LibraryException {
        String studentId = io.readRequiredString("  Student ID (e.g. STU-1001): ");
        String bookId = io.readRequiredString("  Book ID (e.g. BK-1001): ");
        LoanRecord loan = system.circulation().issueBook(session, studentId, bookId);
        Book book = system.books().getBookById(session, loan.getBookId());
        Student student = system.students().getStudentById(session, loan.getStudentId());
        io.println("  [OK] Book issued successfully!");
        io.println("       Loan ID : " + loan.getLoanId());
        io.println("       Book    : " + InputSanitizer.sanitizeForLog(book.getTitle())
                + " (" + book.getAvailableCopies() + "/" + book.getTotalCopies() + " remaining)");
        io.println("       Student : " + InputSanitizer.sanitizeForLog(student.getFullName()) + " (" + student.getId() + ")");
        io.println("       Due Date: " + loan.getDueDate());
    }

    private void handleReturnBook() throws LibraryException {
        io.println("  Return by: 1. Loan ID   2. Student ID + Book ID");
        int mode = io.readMenuChoice("  Select [1-2]: ", 1, 2);
        LoanRecord returned;
        if (mode == 1) {
            String loanId = io.readRequiredString("  Loan ID (e.g. LOAN-000001): ");
            returned = system.circulation().returnBookByLoanId(session, loanId);
        } else {
            String studentId = io.readRequiredString("  Student ID: ");
            String bookId = io.readRequiredString("  Book ID: ");
            returned = system.circulation().returnBookByStudentAndBook(session, studentId, bookId);
        }
        io.println("  [OK] Book returned successfully!");
        io.println("       Loan ID     : " + returned.getLoanId());
        io.println("       Return Date : " + returned.getReturnDate());
        if (returned.getFineAssessed().compareTo(BigDecimal.ZERO) > 0) {
            io.println("       Late Fine   : $" + returned.getFineAssessed().toPlainString()
                    + " (added to student balance)");
        } else {
            io.println("       Late Fine   : $0.00 (on time)");
        }
    }

    private void handleRenewLoan() throws LibraryException {
        String loanId = io.readRequiredString("  Loan ID to renew: ");
        LoanRecord renewed = system.circulation().renewLoan(session, loanId);
        io.println("  [OK] Loan '" + renewed.getLoanId() + "' renewed. New due date: "
                + renewed.getDueDate() + " (renewals used: " + renewed.getRenewalCount() + ")");
    }

    private void handleViewStudentProfile() throws LibraryException {
        String studentId = io.readRequiredString("  Student ID: ");
        Student student = system.students().getStudentById(session, studentId);
        List<LoanRecord> history = system.circulation().getLoansForStudent(session, studentId);
        long activeCount = history.stream().filter(l -> l.getStatus() == LoanStatus.ISSUED).count();

        io.printHeader("STUDENT PROFILE: " + student.getId());
        io.println("  Full Name      : " + InputSanitizer.sanitizeForLog(student.getFullName()));
        io.println("  Email          : " + InputSanitizer.sanitizeForLog(student.getEmail()));
        io.println("  Phone          : " + InputSanitizer.sanitizeForLog(student.getPhone()));
        io.println("  Department     : " + InputSanitizer.sanitizeForLog(student.getDepartment()));
        io.println("  Enrollment Year: " + student.getEnrollmentYear());
        io.println("  Status         : " + student.getStatus());
        io.println("  Borrow Quota   : " + activeCount + " / " + student.getMaxBorrowLimit() + " active loans");
        io.println("  Unpaid Fine    : $" + student.getOutstandingFine().toPlainString());
        displayLoansTable("STUDENT LOAN RECORDS", history);
    }

    private void handleRegisterStudent() throws LibraryException {
        String studentId = io.readRequiredString("  Student ID (e.g. STU-1010): ");
        String fullName = io.readRequiredString("  Full Name: ");
        String email = io.readRequiredString("  Email Address: ");
        String phone = io.readRequiredString("  Phone Number: ");
        String department = io.readRequiredString("  Department: ");
        int year = io.readInt("  Enrollment Year: ", 1950, LocalDate.now().getYear() + 1, null);
        int defaultLimit = system.getConfig().getDefaultStudentBorrowLimit();
        int limit = io.readInt("  Max Borrow Limit [" + defaultLimit + "]: ", 1, Student.MAX_BORROW_LIMIT, defaultLimit);

        Student created = system.students().registerStudent(
                session, studentId, fullName, email, phone, department, year, limit);
        io.println("  [OK] Registered student: " + InputSanitizer.sanitizeForLog(created.toString()));
    }

    private void handleUpdateStudent() throws LibraryException {
        String studentId = io.readRequiredString("  Student ID to update: ");
        Student existing = system.students().getStudentById(session, studentId);
        io.println("  Press Enter to keep the existing value shown in brackets.");
        String fullName = io.readOptionalString("  Full Name [" + existing.getFullName() + "]: ", existing.getFullName());
        String email = io.readOptionalString("  Email [" + existing.getEmail() + "]: ", existing.getEmail());
        String phone = io.readOptionalString("  Phone [" + existing.getPhone() + "]: ", existing.getPhone());
        String dept = io.readOptionalString("  Department [" + existing.getDepartment() + "]: ", existing.getDepartment());
        int year = io.readInt("  Enrollment Year [" + existing.getEnrollmentYear() + "]: ",
                1950, LocalDate.now().getYear() + 1, existing.getEnrollmentYear());
        int limit = io.readInt("  Max Borrow Limit [" + existing.getMaxBorrowLimit() + "]: ",
                1, Student.MAX_BORROW_LIMIT, existing.getMaxBorrowLimit());

        Student updated = system.students().updateStudentDetails(
                session, studentId, fullName, email, phone, dept, year, limit);
        io.println("  [OK] Updated student: " + InputSanitizer.sanitizeForLog(updated.toString()));
    }

    private void handleChangeStudentStatus() throws LibraryException {
        String studentId = io.readRequiredString("  Student ID: ");
        Student existing = system.students().getStudentById(session, studentId);
        io.println("  Current status: " + existing.getStatus());
        io.println("  1. ACTIVE   2. SUSPENDED   3. GRADUATED");
        int choice = io.readMenuChoice("  New status [1-3]: ", 1, 3);
        StudentStatus newStatus = switch (choice) {
            case 1 -> StudentStatus.ACTIVE;
            case 2 -> StudentStatus.SUSPENDED;
            default -> StudentStatus.GRADUATED;
        };
        Student updated = system.students().changeStudentStatus(session, studentId, newStatus);
        io.println("  [OK] Student '" + updated.getId() + "' status updated to " + updated.getStatus() + ".");
    }

    private void handlePayFine() throws LibraryException {
        String studentId = io.readRequiredString("  Student ID: ");
        Student existing = system.students().getStudentById(session, studentId);
        io.println("  Current outstanding fine: $" + existing.getOutstandingFine().toPlainString());
        if (existing.getOutstandingFine().compareTo(BigDecimal.ZERO) == 0) {
            return;
        }
        BigDecimal payment = io.readPositiveMoney("  Payment amount ($): ");
        Student updated = system.students().payFine(session, studentId, payment);
        io.println("  [OK] Payment recorded. Remaining fine balance: $" + updated.getOutstandingFine().toPlainString());
    }

    private void handleRemoveStudent() throws LibraryException {
        String studentId = io.readRequiredString("  Student ID to remove: ");
        Student existing = system.students().getStudentById(session, studentId);
        io.println("  Target: " + InputSanitizer.sanitizeForLog(existing.toString()));
        if (!io.readYesNo("  Confirm permanent removal? [y/N]: ", false)) {
            io.println("  [Cancelled]");
            return;
        }
        system.students().removeStudent(session, studentId);
        io.println("  [OK] Student '" + existing.getId() + "' removed.");
    }

    private void handleShowSummary() throws LibraryException {
        LibrarySummary s = system.reports().getLibrarySummary(session);
        io.printHeader("LIBRARY SUMMARY");
        io.println("  Total Book Titles     : " + s.getTotalTitles());
        io.println("  Available Titles      : " + s.getAvailableTitles());
        io.println("  Total Physical Copies : " + s.getTotalCopies());
        io.println("  Available Copies      : " + s.getAvailableCopies());
        io.println("  Issued Copies         : " + s.getIssuedCopies());
        io.println("  Registered Students   : " + s.getTotalStudents() + " (" + s.getActiveStudents() + " active)");
        io.println("  Active Loans          : " + s.getActiveLoans());
        io.println("  Overdue Loans         : " + s.getOverdueLoans());
    }

    private void handleViewAuditEvents() throws LibraryException {
        int limit = io.readInt("  Number of recent events to display [25]: ", 1, 200, 25);
        List<AuditEvent> events = system.reports().getRecentAuditEvents(session, limit);
        if (events.isEmpty()) {
            io.println("  No audit events recorded.");
            return;
        }
        List<String[]> rows = new ArrayList<>(events.size());
        for (AuditEvent e : events) {
            rows.add(new String[]{
                    e.getEventId(),
                    AUDIT_TIME_FMT.format(e.getTimestamp()),
                    e.getActorUsername(),
                    e.getAction(),
                    e.getTargetType() + ":" + e.getTargetId(),
                    e.getOutcome(),
                    e.getDetails()
            });
        }
        io.println();
        io.println(TableFormatter.format(
                new String[]{"Event ID", "Timestamp", "Actor", "Action", "Target", "Outcome", "Details"},
                rows,
                new int[]{12, 24, 14, 20, 18, 10, 42}));
    }

    private void handleManageStaffMenu() throws LibraryException {
        while (session != null) {
            io.printHeader("STAFF ACCOUNT MANAGEMENT");
            io.println("  1. List Staff Accounts");
            io.println("  2. Create Staff Account");
            io.println("  3. Activate / Deactivate Staff Account");
            io.println("  0. Back");
            int choice = io.readMenuChoice("  Select [0-3]: ", 0, 3);
            if (choice == 0) {
                return;
            }
            try {
                switch (choice) {
                    case 1 -> {
                        List<StaffUser> staff = system.auth().listStaffUsers(session);
                        List<String[]> rows = new ArrayList<>(staff.size());
                        for (StaffUser u : staff) {
                            rows.add(new String[]{
                                    u.getId(),
                                    u.getUsername(),
                                    u.getFullName(),
                                    u.getStaffRole().name(),
                                    u.isActive() ? "ACTIVE" : "DISABLED",
                                    u.getEmail()
                            });
                        }
                        io.println(TableFormatter.format(
                                new String[]{"ID", "Username", "Full Name", "Role", "Status", "Email"},
                                rows,
                                new int[]{10, 16, 24, 12, 10, 28}));
                    }
                    case 2 -> {
                        String username = io.readRequiredString("  Username: ");
                        String fullName = io.readRequiredString("  Full Name: ");
                        String email = io.readRequiredString("  Email: ");
                        String phone = io.readRequiredString("  Phone: ");
                        io.println("  Role: 1. ADMIN   2. LIBRARIAN   3. ASSISTANT");
                        int roleChoice = io.readMenuChoice("  Select role [1-3]: ", 1, 3);
                        StaffRole role = switch (roleChoice) {
                            case 1 -> StaffRole.ADMIN;
                            case 2 -> StaffRole.LIBRARIAN;
                            default -> StaffRole.ASSISTANT;
                        };
                        char[] pw = io.readConfirmedNewPassword("  Password: ", "  Confirm Password: ");
                        StaffUser created = system.auth().createStaffAccount(
                                session, username, fullName, email, phone, role, pw);
                        io.println("  [OK] Created staff account: " + created.getUsername() + " [" + created.getStaffRole() + "]");
                    }
                    case 3 -> {
                        String username = io.readRequiredString("  Target Username: ");
                        boolean active = io.readYesNo("  Set account ACTIVE? (y=Activate, n=Deactivate): ", true);
                        system.auth().setStaffActive(session, username, active);
                        io.println("  [OK] Staff account '" + username + "' active=" + active + ".");
                    }
                    default -> {
                    }
                }
            } catch (ConsoleIO.OperationCancelledException ex) {
                io.println("  [Cancelled]");
            }
        }
    }

    private void handleChangeOwnPassword() throws LibraryException {
        char[] current = io.readPassword("  Current Password: ");
        char[] updated = null;
        try {
            updated = io.readConfirmedNewPassword("  New Password: ", "  Confirm New Password: ");
            system.auth().changeOwnPassword(session, current, updated);
            io.println("  [OK] Password updated successfully.");
        } finally {
            PasswordHasher.wipe(current);
            PasswordHasher.wipe(updated);
        }
    }

    private void displayBooksTable(String heading, List<Book> books) {
        io.println();
        io.println("--- " + heading + " (" + books.size() + ") ---");
        if (books.isEmpty()) {
            io.println("  No matching books found.");
            return;
        }
        List<String[]> rows = new ArrayList<>(books.size());
        for (Book b : books) {
            rows.add(new String[]{
                    b.getId(),
                    b.getIsbn(),
                    b.getTitle(),
                    b.getAuthor(),
                    b.getCategory(),
                    String.valueOf(b.getPublicationYear()),
                    b.getAvailableCopies() + "/" + b.getTotalCopies(),
                    b.isBorrowable() ? "AVAILABLE" : "OUT OF STOCK"
            });
        }
        io.println(TableFormatter.format(
                new String[]{"Book ID", "ISBN", "Title", "Author", "Category", "Year", "Avail/Tot", "Status"},
                rows,
                new int[]{12, 15, 28, 22, 18, 6, 10, 12}));
    }

    private void displayStudentsTable(String heading, List<Student> students) {
        io.println();
        io.println("--- " + heading + " (" + students.size() + ") ---");
        if (students.isEmpty()) {
            io.println("  No matching students found.");
            return;
        }
        List<String[]> rows = new ArrayList<>(students.size());
        for (Student s : students) {
            rows.add(new String[]{
                    s.getId(),
                    s.getFullName(),
                    s.getDepartment(),
                    String.valueOf(s.getEnrollmentYear()),
                    s.getStatus().name(),
                    String.valueOf(s.getMaxBorrowLimit()),
                    "$" + s.getOutstandingFine().toPlainString(),
                    s.getEmail()
            });
        }
        io.println(TableFormatter.format(
                new String[]{"Student ID", "Name", "Department", "Year", "Status", "Limit", "Fine", "Email"},
                rows,
                new int[]{12, 22, 20, 6, 10, 6, 8, 26}));
    }

    private void displayLoansTable(String heading, List<LoanRecord> loans) {
        io.println();
        io.println("--- " + heading + " (" + loans.size() + ") ---");
        if (loans.isEmpty()) {
            io.println("  No matching loan records found.");
            return;
        }
        LocalDate today = LocalDate.now(system.getClock());
        List<String[]> rows = new ArrayList<>(loans.size());
        for (LoanRecord l : loans) {
            String statusLabel = l.getStatus() == LoanStatus.ISSUED && l.isOverdue(today)
                    ? "OVERDUE (" + l.calculateOverdueDays(today) + "d)"
                    : l.getStatus().name();
            BigDecimal fine = system.circulation().estimateCurrentFine(l);
            rows.add(new String[]{
                    l.getLoanId(),
                    l.getBookId(),
                    l.getStudentId(),
                    l.getIssueDate().toString(),
                    l.getDueDate().toString(),
                    l.getReturnDate() != null ? l.getReturnDate().toString() : "-",
                    statusLabel,
                    "$" + fine.toPlainString()
            });
        }
        io.println(TableFormatter.format(
                new String[]{"Loan ID", "Book ID", "Student ID", "Issued", "Due", "Returned", "Status", "Fine"},
                rows,
                new int[]{13, 12, 12, 12, 12, 12, 16, 9}));
    }

    private void handleAuthError(AuthorizationException ex) {
        printError(ex);
        if (ex.isSessionExpired()) {
            session = null;
        }
    }

    private void printError(LibraryException ex) {
        ErrorCode code = ex.getErrorCode();
        io.println("  [ERROR " + code + "] " + InputSanitizer.sanitizeForLog(ex.getMessage()));
    }
}
