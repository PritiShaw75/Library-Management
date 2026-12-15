package com.library.test;

import com.library.exception.ErrorCode;
import com.library.exception.PersistenceException;
import com.library.model.Book;
import com.library.model.LoanRecord;
import com.library.repository.ArrayListLibraryRepository;
import com.library.repository.StorageBackend;
import com.library.security.SecurityContext;
import com.library.service.LibrarySystemFacade;
import com.library.util.LibraryConfig;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Verifies persistence across restarts and full in-memory rollback on disk write failures.
 */
public final class PersistenceAndRollbackTest {
    public static void runAll() throws Exception {
        testRoundTripAcrossRestart();
        testTransactionalRollbackOnStorageFailure();
    }

    private static void testRoundTripAcrossRestart() throws Exception {
        Path temp = TestHarness.createTempWorkspace("persist");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade first = TestHarness.createInitializedFacade(temp, clock);
            SecurityContext admin1 = TestHarness.bootstrapAndLoginAdmin(first);

            first.books().addBook(admin1, "BK-1", "9780134685991", "Effective Java", "Joshua Bloch", "SE", 2018, 2);
            first.students().registerStudent(admin1, "STU-1", "Priya Nair", "priya@uni.edu", "+919876543210", "CS", 2024, 5);
            LoanRecord l1 = first.circulation().issueBook(admin1, "STU-1", "BK-1");
            Assert.assertEquals("LOAN-000001", l1.getLoanId(), "Initial loan ID");

            // Simulate process restart with new facade reading the same directory
            LibrarySystemFacade restarted = new LibrarySystemFacade(LibraryConfig.defaultConfig(temp), clock);
            restarted.initialize();
            Assert.assertFalse(restarted.auth().needsInitialSetup(), "Reloaded system must have staff account");
            SecurityContext admin2 = restarted.auth().login("admin", "Admin@123456!".toCharArray());

            Book reloadedBook = restarted.books().getBookById(admin2, "BK-1");
            Assert.assertEquals(1, reloadedBook.getAvailableCopies(), "Available copies must persist across restart");
            LoanRecord returned = restarted.circulation().returnBookByLoanId(admin2, "LOAN-000001");
            Assert.assertEquals("LOAN-000001", returned.getLoanId(), "Reloaded loan return");

            LoanRecord l2 = restarted.circulation().issueBook(admin2, "STU-1", "BK-1");
            Assert.assertEquals("LOAN-000002", l2.getLoanId(), "Loan sequence counter must continue monotonically");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testTransactionalRollbackOnStorageFailure() throws Exception {
        Path temp = TestHarness.createTempWorkspace("rollback");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            FaultInjectingBackend backend = new FaultInjectingBackend();
            ArrayListLibraryRepository repo = new ArrayListLibraryRepository(backend);
            LibrarySystemFacade facade = new LibrarySystemFacade(LibraryConfig.defaultConfig(temp), clock, repo);
            facade.initialize();

            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);
            facade.books().addBook(admin, "BK-1", "9780134685991", "Effective Java", "Joshua Bloch", "SE", 2018, 2);
            facade.students().registerStudent(admin, "STU-1", "Aarav", "aarav@uni.edu", "+919876543210", "CS", 2024, 5);
            int auditCountBefore = repo.getAllAuditEvents().size();

            // Inject disk write failure on next transaction
            backend.failNextWrite = true;
            Assert.assertThrows(PersistenceException.class,
                    () -> facade.circulation().issueBook(admin, "STU-1", "BK-1"),
                    "Failed persistence write must throw PersistenceException");

            // Memory state must be 100% rolled back!
            Assert.assertEquals(2, facade.books().getBookById(admin, "BK-1").getAvailableCopies(),
                    "Book availableCopies must roll back when persistence fails");
            Assert.assertEquals(0, facade.circulation().getAllLoans(admin).size(),
                    "Loan list must roll back when persistence fails");
            Assert.assertEquals(auditCountBefore, repo.getAllAuditEvents().size(),
                    "Audit events must roll back when transaction fails");

            // Subsequent healthy write still assigns LOAN-000001 cleanly
            LoanRecord okLoan = facade.circulation().issueBook(admin, "STU-1", "BK-1");
            Assert.assertEquals("LOAN-000001", okLoan.getLoanId(), "Loan counter must also have rolled back");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static final class FaultInjectingBackend implements StorageBackend {
        boolean failNextWrite = false;

        @Override
        public void initialize(List<String> logicalFileNames) {
        }

        @Override
        public boolean exists(String logicalFileName) {
            return false;
        }

        @Override
        public String readVerified(String logicalFileName) {
            return null;
        }

        @Override
        public void writeSignedBatch(Map<String, String> contentsByLogicalFile) throws PersistenceException {
            if (failNextWrite) {
                failNextWrite = false;
                throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Simulated I/O failure");
            }
        }

        @Override
        public void verifyAll(List<String> logicalFileNames) {
        }
    }
}
