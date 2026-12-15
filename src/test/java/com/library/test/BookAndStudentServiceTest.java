package com.library.test;

import com.library.exception.ErrorCode;
import com.library.model.Book;
import com.library.model.BookAvailabilityFilter;
import com.library.model.BookSearchCriteria;
import com.library.model.Student;
import com.library.model.StudentStatus;
import com.library.security.SecurityContext;
import com.library.service.LibrarySystemFacade;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * Verifies BookService and StudentService operations, searching, availability views, and deletion guards.
 */
public final class BookAndStudentServiceTest {
    public static void runAll() throws Exception {
        testBookCrudSearchAndAvailableFilter();
        testStudentCrudFineAndDeletionGuards();
    }

    private static void testBookCrudSearchAndAvailableFilter() throws Exception {
        Path temp = TestHarness.createTempWorkspace("books");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);

            facade.books().addBook(admin, "BK-101", "978-0-13-468599-1", "Effective Java", "Joshua Bloch", "Programming", 2018, 2);
            facade.books().addBook(admin, "BK-102", "978-0-13-235088-4", "Clean Code", "Robert C. Martin", "Software Engineering", 2008, 1);

            // Duplicate ID or normalized ISBN rejected
            Assert.assertLibraryError(ErrorCode.DUPLICATE_ENTITY,
                    () -> facade.books().addBook(admin, "BK-101", "9780201633610", "Other", "Author", "Cat", 2020, 1),
                    "Duplicate Book ID must fail");
            Assert.assertLibraryError(ErrorCode.DUPLICATE_ENTITY,
                    () -> facade.books().addBook(admin, "BK-103", "9780134685991", "Dup ISBN", "Author", "Cat", 2020, 1),
                    "Duplicate normalized ISBN must fail");

            // Search by keyword & category & availability
            facade.students().registerStudent(admin, "STU-1", "Aarav", "aarav@uni.edu", "+919876543210", "CS", 2024, 5);
            facade.circulation().issueBook(admin, "STU-1", "BK-102");

            List<Book> available = facade.books().getAvailableBooks(admin);
            Assert.assertEquals(1, available.size(), "Only BK-101 should be available");
            Assert.assertEquals("BK-101", available.get(0).getId(), "Expected BK-101 in available list");

            List<Book> outOfStock = facade.books().searchBooks(admin,
                    new BookSearchCriteria("", "", BookAvailabilityFilter.OUT_OF_STOCK_ONLY));
            Assert.assertEquals(1, outOfStock.size(), "Only BK-102 should be out of stock");
            Assert.assertEquals("BK-102", outOfStock.get(0).getId(), "Expected BK-102 out of stock");

            List<Book> byIsbn = facade.books().searchBooks(admin, "978-0-13-235088-4");
            Assert.assertEquals(1, byIsbn.size(), "Search by hyphenated ISBN should match");

            // Cannot remove book or reduce copies below issued count while active loan exists
            Assert.assertLibraryError(ErrorCode.ACTIVE_LOAN_EXISTS,
                    () -> facade.books().removeBook(admin, "BK-102"),
                    "Cannot remove book with active loan");

            // Add copies & remove copies up to issued threshold
            Book moreCopies = facade.books().addBookCopies(admin, "BK-102", 2);
            Assert.assertEquals(3, moreCopies.getTotalCopies(), "Total copies should be 3");
            Assert.assertEquals(2, moreCopies.getAvailableCopies(), "Available copies should be 2");
            Book trimmed = facade.books().removeBookCopies(admin, "BK-102", 2);
            Assert.assertEquals(1, trimmed.getTotalCopies(), "Total copies should reduce to 1");
            Assert.assertEquals(0, trimmed.getAvailableCopies(), "Available copies should reduce to 0");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }

        // Clean separate block for exact copy-reduction & removal lifecycle
        Path temp2 = TestHarness.createTempWorkspace("books2");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp2, clock);
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);
            facade.books().addBook(admin, "BK-201", "9780134685991", "Effective Java", "Joshua Bloch", "SE", 2018, 2);
            facade.students().registerStudent(admin, "STU-1", "Aarav", "aarav@uni.edu", "+919876543210", "CS", 2024, 5);
            facade.students().registerStudent(admin, "STU-2", "Priya", "priya@uni.edu", "+919876543211", "CS", 2024, 5);

            facade.circulation().issueBook(admin, "STU-1", "BK-201");
            facade.circulation().issueBook(admin, "STU-2", "BK-201");
            facade.books().addBookCopies(admin, "BK-201", 1); // total=3, issued=2, avail=1

            Assert.assertLibraryError(ErrorCode.ACTIVE_LOAN_EXISTS,
                    () -> facade.books().removeBookCopies(admin, "BK-201", 2),
                    "Reducing total below 2 issued copies must fail");

            facade.books().removeBookCopies(admin, "BK-201", 1); // total=2, issued=2, avail=0
            facade.circulation().returnBookByStudentAndBook(admin, "STU-1", "BK-201");
            facade.circulation().returnBookByStudentAndBook(admin, "STU-2", "BK-201");

            facade.books().updateBookDetails(admin, "BK-201", "Effective Java 3rd Ed", "Joshua Bloch", "Java", 2019);
            Book updated = facade.books().getBookById(admin, "BK-201");
            Assert.assertEquals("Effective Java 3rd Ed", updated.getTitle(), "Title update mismatch");

            facade.books().removeBook(admin, "BK-201");
            Assert.assertEquals(0, facade.books().getAllBooks(admin).size(), "Book removal should succeed once returned");
            Assert.assertEquals(1, facade.circulation().getLoansForStudent(admin, "STU-1").size(),
                    "Historical student loans must remain readable after obsolete book removal");
            facade.reports().exportLoansCsv(admin, "loans_after_book_removal.csv");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp2);
        }
    }

    private static void testStudentCrudFineAndDeletionGuards() throws Exception {
        Path temp = TestHarness.createTempWorkspace("students");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);

            Student s1 = facade.students().registerStudent(
                    admin, "STU-10", "Rohan Verma", "rohan@uni.edu", "+919876543210", "IT", 2023, 3);
            facade.students().registerStudent(
                    admin, "STU-11", "Meera Iyer", "meera@uni.edu", "+919876543211", "CS", 2024, 3);

            // Duplicate ID or email rejected
            Assert.assertLibraryError(ErrorCode.DUPLICATE_ENTITY,
                    () -> facade.students().registerStudent(admin, "STU-10", "X", "x@uni.edu", "1234567", "CS", 2024, 3),
                    "Duplicate student ID must fail");
            Assert.assertLibraryError(ErrorCode.DUPLICATE_ENTITY,
                    () -> facade.students().registerStudent(admin, "STU-12", "X", "ROHAN@UNI.EDU", "1234567", "CS", 2024, 3),
                    "Duplicate student email must fail");

            // Updating own email succeeds, stealing another student's email fails
            facade.students().updateStudentDetails(admin, "STU-10", "Rohan V.", "rohan@uni.edu", "+919876543219", "CSE", 2023, 4);
            Assert.assertLibraryError(ErrorCode.DUPLICATE_ENTITY,
                    () -> facade.students().updateStudentDetails(admin, "STU-10", "Rohan V.", "meera@uni.edu", "+919876543219", "CSE", 2023, 4),
                    "Using another student's email must fail");

            // Issue & return overdue book to accumulate fine
            facade.books().addBook(admin, "BK-1", "9780134685991", "Effective Java", "Joshua Bloch", "SE", 2018, 2);
            facade.circulation().issueBook(admin, "STU-10", "BK-1");

            // Cannot remove student with active loan
            Assert.assertLibraryError(ErrorCode.ACTIVE_LOAN_EXISTS,
                    () -> facade.students().removeStudent(admin, "STU-10"),
                    "Cannot remove student with active loan");

            clock.advanceDays(20); // 6 days overdue -> $3.00 fine
            SecurityContext adminAfter20Days = facade.auth().login("admin", "Admin@123456!".toCharArray());
            facade.circulation().returnBookByStudentAndBook(adminAfter20Days, "STU-10", "BK-1");

            // Cannot remove student with unpaid fine
            Assert.assertLibraryError(ErrorCode.OUTSTANDING_FINE_EXISTS,
                    () -> facade.students().removeStudent(adminAfter20Days, "STU-10"),
                    "Cannot remove student with unpaid fine");

            // Overpayment rejected
            Assert.assertLibraryError(ErrorCode.VALIDATION_ERROR,
                    () -> facade.students().payFine(adminAfter20Days, "STU-10", new BigDecimal("5.00")),
                    "Overpaying fine must fail");

            Student afterPartial = facade.students().payFine(adminAfter20Days, "STU-10", new BigDecimal("1.25"));
            Assert.assertMoneyEquals("1.75", afterPartial.getOutstandingFine(), "Remaining fine after partial payment");

            Student afterFull = facade.students().payFine(adminAfter20Days, "STU-10", new BigDecimal("1.75"));
            Assert.assertMoneyEquals("0.00", afterFull.getOutstandingFine(), "Fine should be zero");

            // Status toggle
            Student suspended = facade.students().changeStudentStatus(adminAfter20Days, "STU-10", StudentStatus.SUSPENDED);
            Assert.assertEquals(StudentStatus.SUSPENDED, suspended.getStatus(), "Status should update to SUSPENDED");

            facade.students().removeStudent(adminAfter20Days, "STU-10");
            Assert.assertEquals(1, facade.students().getAllStudents(adminAfter20Days).size(), "Student removal should succeed after settlement");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }
}
