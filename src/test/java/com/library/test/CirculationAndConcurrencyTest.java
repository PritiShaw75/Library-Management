package com.library.test;

import com.library.exception.ErrorCode;
import com.library.model.Book;
import com.library.model.LoanRecord;
import com.library.model.LoanStatus;
import com.library.model.StudentStatus;
import com.library.security.SecurityContext;
import com.library.service.LibrarySystemFacade;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Verifies issue/return/renew policies, overdue fine math, and multi-threaded circulation safety.
 */
public final class CirculationAndConcurrencyTest {
    public static void runAll() throws Exception {
        testIssueRenewOverdueAndReturnFlow();
        testBorrowLimitsDuplicateLoanAndStatusGuards();
        testConcurrentIssueRespectsExactInventory();
    }

    private static void testIssueRenewOverdueAndReturnFlow() throws Exception {
        Path temp = TestHarness.createTempWorkspace("circ-flow");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);

            facade.books().addBook(admin, "BK-1", "9780134685991", "Effective Java", "Joshua Bloch", "SE", 2018, 1);
            facade.students().registerStudent(admin, "STU-1", "Aarav", "aarav@uni.edu", "+919876543210", "CS", 2024, 5);

            LoanRecord issued = facade.circulation().issueBook(admin, "STU-1", "BK-1");
            Assert.assertEquals("LOAN-000001", issued.getLoanId(), "First loan ID");
            Assert.assertEquals(LocalDate.of(2026, 6, 1), issued.getIssueDate(), "Issue date");
            Assert.assertEquals(LocalDate.of(2026, 6, 15), issued.getDueDate(), "Due date (+14 days)");
            Assert.assertEquals(0, facade.books().getBookById(admin, "BK-1").getAvailableCopies(), "Copies decremented");

            // Renew twice (maxRenewals=2)
            LoanRecord r1 = facade.circulation().renewLoan(admin, issued.getLoanId());
            Assert.assertEquals(LocalDate.of(2026, 6, 22), r1.getDueDate(), "First renewal (+7 days)");
            LoanRecord r2 = facade.circulation().renewLoan(admin, issued.getLoanId());
            Assert.assertEquals(LocalDate.of(2026, 6, 29), r2.getDueDate(), "Second renewal (+7 days)");

            // 3rd renewal fails
            Assert.assertLibraryError(ErrorCode.INVALID_LOAN_STATE,
                    () -> facade.circulation().renewLoan(admin, issued.getLoanId()),
                    "3rd renewal must fail");

            // Advance 4 days past due date (2026-07-03 -> 4 days overdue * $0.50 = $2.00)
            clock.advanceDays(32);
            SecurityContext adminLater = facade.auth().login("admin", "Admin@123456!".toCharArray());
            List<LoanRecord> overdue = facade.circulation().getOverdueLoans(adminLater);
            Assert.assertEquals(1, overdue.size(), "Expected 1 overdue loan");
            Assert.assertMoneyEquals("2.00", facade.circulation().estimateCurrentFine(overdue.get(0)), "Live fine estimate");

            LoanRecord returned = facade.circulation().returnBookByLoanId(adminLater, issued.getLoanId());
            Assert.assertEquals(LoanStatus.RETURNED, returned.getStatus(), "Status must be RETURNED");
            Assert.assertMoneyEquals("2.00", returned.getFineAssessed(), "Assessed fine mismatch");
            Assert.assertEquals(1, facade.books().getBookById(adminLater, "BK-1").getAvailableCopies(), "Available copies restored");
            Assert.assertMoneyEquals("2.00", facade.students().getStudentById(adminLater, "STU-1").getOutstandingFine(), "Student fine updated");

            // Double return fails
            Assert.assertLibraryError(ErrorCode.INVALID_LOAN_STATE,
                    () -> facade.circulation().returnBookByLoanId(adminLater, issued.getLoanId()),
                    "Returning an already returned loan must fail");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testBorrowLimitsDuplicateLoanAndStatusGuards() throws Exception {
        Path temp = TestHarness.createTempWorkspace("circ-guards");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);

            facade.books().addBook(admin, "BK-1", "9780134685991", "Book 1", "Author", "SE", 2018, 3);
            facade.books().addBook(admin, "BK-2", "9780132350884", "Book 2", "Author", "SE", 2018, 3);
            facade.books().addBook(admin, "BK-3", "9780201633610", "Book 3", "Author", "SE", 2018, 3);

            facade.students().registerStudent(admin, "STU-1", "Limit One", "s1@uni.edu", "+15550001111", "CS", 2024, 1);
            facade.students().registerStudent(admin, "STU-2", "Suspended", "s2@uni.edu", "+15550002222", "CS", 2024, 5);
            facade.students().changeStudentStatus(admin, "STU-2", StudentStatus.SUSPENDED);

            // Duplicate active loan of same book blocked
            facade.students().registerStudent(admin, "STU-3", "Regular", "s3@uni.edu", "+15550003333", "CS", 2024, 5);
            facade.circulation().issueBook(admin, "STU-3", "BK-1");
            Assert.assertLibraryError(ErrorCode.DUPLICATE_LOAN,
                    () -> facade.circulation().issueBook(admin, "STU-3", "BK-1"),
                    "Student cannot borrow two copies of the same book simultaneously");

            // Borrow limit of 1 enforced
            facade.circulation().issueBook(admin, "STU-1", "BK-1");
            Assert.assertLibraryError(ErrorCode.BORROW_LIMIT_EXCEEDED,
                    () -> facade.circulation().issueBook(admin, "STU-1", "BK-2"),
                    "Borrow limit of 1 must be enforced");

            // Suspended student blocked
            Assert.assertLibraryError(ErrorCode.STUDENT_INACTIVE,
                    () -> facade.circulation().issueBook(admin, "STU-2", "BK-2"),
                    "Suspended student must be blocked");

            // High unpaid fine (> $20.00) blocks borrowing until paid
            clock.advanceDays(60); // 46 days overdue -> $23.00 fine
            SecurityContext adminLater = facade.auth().login("admin", "Admin@123456!".toCharArray());
            facade.circulation().returnBookByStudentAndBook(adminLater, "STU-1", "BK-1");
            Assert.assertLibraryError(ErrorCode.OUTSTANDING_FINE_EXISTS,
                    () -> facade.circulation().issueBook(adminLater, "STU-1", "BK-2"),
                    "Fine > $20.00 must block borrowing");
            facade.students().payFine(adminLater, "STU-1", new java.math.BigDecimal("10.00")); // remaining $13.00 <= $20.00
            LoanRecord allowed = facade.circulation().issueBook(adminLater, "STU-1", "BK-2");
            Assert.assertEquals(LoanStatus.ISSUED, allowed.getStatus(), "Borrowing allowed after paying fine below hold threshold");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testConcurrentIssueRespectsExactInventory() throws Exception {
        Path temp = TestHarness.createTempWorkspace("concurrent");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);

            facade.books().addBook(admin, "BK-HOT", "9780134685991", "Hot Book", "Author", "SE", 2020, 3);
            int threadCount = 8;
            for (int i = 1; i <= threadCount; i++) {
                facade.students().registerStudent(
                        admin, "STU-" + i, "Student " + i, "s" + i + "@uni.edu", "+1555000000" + i, "CS", 2024, 5);
            }

            ExecutorService pool = Executors.newFixedThreadPool(threadCount);
            CountDownLatch ready = new CountDownLatch(threadCount);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger successes = new AtomicInteger();
            AtomicInteger unavailableErrors = new AtomicInteger();

            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 1; i <= threadCount; i++) {
                final String sid = "STU-" + i;
                tasks.add(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        facade.circulation().issueBook(admin, sid, "BK-HOT");
                        successes.incrementAndGet();
                    } catch (com.library.exception.BusinessRuleException ex) {
                        if (ex.getErrorCode() == ErrorCode.BOOK_UNAVAILABLE) {
                            unavailableErrors.incrementAndGet();
                        } else {
                            throw ex;
                        }
                    }
                    return null;
                });
            }

            List<Future<Void>> futures = new ArrayList<>();
            for (Callable<Void> t : tasks) {
                futures.add(pool.submit(t));
            }
            ready.await();
            start.countDown();
            for (Future<Void> f : futures) {
                f.get();
            }
            pool.shutdownNow();

            Assert.assertEquals(3, successes.get(), "Exactly 3 threads must succeed for 3 copies");
            Assert.assertEquals(5, unavailableErrors.get(), "Remaining 5 threads must see BOOK_UNAVAILABLE");
            Book hot = facade.books().getBookById(admin, "BK-HOT");
            Assert.assertEquals(0, hot.getAvailableCopies(), "Available copies must never become negative");
            Assert.assertEquals(3, facade.circulation().getActiveLoans(admin).size(), "Exactly 3 active loans");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }
}
