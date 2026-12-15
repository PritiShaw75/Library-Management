package com.library.repository;

import com.library.exception.LibraryException;
import com.library.exception.PersistenceException;
import com.library.model.AuditEvent;
import com.library.model.Book;
import com.library.model.LoanRecord;
import com.library.model.StaffUser;
import com.library.model.Student;

import java.util.List;
import java.util.Optional;

/**
 * Repository contract providing encapsulated reads and atomic write transactions.
 */
public interface LibraryRepository {
    void initialize() throws PersistenceException;

    void ensureAllStoresInitialized() throws PersistenceException;

    void verifyStorageIntegrity() throws PersistenceException;

    List<Book> getAllBooks();

    Optional<Book> findBookById(String bookId);

    Optional<Book> findBookByIsbn(String isbn);

    List<Student> getAllStudents();

    Optional<Student> findStudentById(String studentId);

    Optional<Student> findStudentByEmail(String email);

    List<LoanRecord> getAllLoans();

    Optional<LoanRecord> findLoanById(String loanId);

    List<StaffUser> getAllStaffUsers();

    Optional<StaffUser> findStaffByUsername(String username);

    Optional<StaffUser> findStaffById(String staffId);

    List<AuditEvent> getAllAuditEvents();

    boolean hasAnyStaffUsers();

    <T> T executeWriteTransaction(WriteTransaction<T> action) throws LibraryException;

    @FunctionalInterface
    interface WriteTransaction<T> {
        T apply(TransactionContext tx) throws LibraryException;
    }

    interface TransactionContext {
        List<Book> getBooks();

        Optional<Book> findBookById(String bookId);

        Optional<Book> findBookByIsbn(String isbn);

        void saveBook(Book book);

        boolean removeBookById(String bookId);

        List<Student> getStudents();

        Optional<Student> findStudentById(String studentId);

        Optional<Student> findStudentByEmail(String email);

        void saveStudent(Student student);

        boolean removeStudentById(String studentId);

        List<LoanRecord> getLoans();

        Optional<LoanRecord> findLoanById(String loanId);

        void saveLoan(LoanRecord loan);

        String nextLoanId();

        List<StaffUser> getStaffUsers();

        Optional<StaffUser> findStaffByUsername(String username);

        Optional<StaffUser> findStaffById(String staffId);

        void saveStaffUser(StaffUser staffUser);

        String nextStaffId();

        void appendAuditEvent(AuditEvent event);

        String nextAuditEventId();
    }
}
