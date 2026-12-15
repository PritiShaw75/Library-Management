package com.library.service;

import com.library.exception.AuthorizationException;
import com.library.exception.BusinessRuleException;
import com.library.exception.EntityNotFoundException;
import com.library.exception.ErrorCode;
import com.library.exception.LibraryException;
import com.library.model.AuditEvent;
import com.library.model.Book;
import com.library.model.LoanRecord;
import com.library.model.LoanStatus;
import com.library.model.Student;
import com.library.repository.LibraryRepository;
import com.library.security.InputSanitizer;
import com.library.security.SecurityContext;
import com.library.util.AppLogger;
import com.library.util.LibraryConfig;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Default implementation of {@link CirculationService} with atomic issue/return/renew transactions.
 */
public final class CirculationServiceImpl implements CirculationService {
    private final LibraryRepository repository;
    private final LibraryConfig config;
    private final Clock clock;
    private final AppLogger logger;

    public CirculationServiceImpl(
            LibraryRepository repository,
            LibraryConfig config,
            Clock clock,
            AppLogger logger) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.logger = Objects.requireNonNull(logger, "logger must not be null");
    }

    @Override
    public LoanRecord issueBook(SecurityContext context, String studentId, String bookId) throws LibraryException {
        requireContext(context).requireCirculationPermission();
        String validStudentId = InputSanitizer.validateId(studentId, "Student ID");
        String validBookId = InputSanitizer.validateId(bookId, "Book ID");

        LoanRecord issuedLoan = repository.executeWriteTransaction(tx -> {
            Student student = tx.findStudentById(validStudentId)
                    .orElseThrow(() -> new EntityNotFoundException("Student '" + validStudentId + "' not found."));
            Book book = tx.findBookById(validBookId)
                    .orElseThrow(() -> new EntityNotFoundException("Book '" + validBookId + "' not found."));

            int activeLoansForStudent = 0;
            for (LoanRecord loan : tx.getLoans()) {
                if (loan.getStudentId().equalsIgnoreCase(validStudentId) && loan.getStatus() == LoanStatus.ISSUED) {
                    activeLoansForStudent++;
                    if (loan.getBookId().equalsIgnoreCase(validBookId)) {
                        throw new BusinessRuleException(
                                ErrorCode.DUPLICATE_LOAN,
                                "Student '" + validStudentId + "' already has an active loan for book '"
                                        + validBookId + "' (" + loan.getLoanId() + ").");
                    }
                }
            }

            student.ensureEligibleToBorrow(activeLoansForStudent);
            book.borrowCopy();

            LocalDate issueDate = LocalDate.now(clock);
            LocalDate dueDate = issueDate.plusDays(config.getDefaultLoanDays());
            LoanRecord loan = new LoanRecord(
                    tx.nextLoanId(),
                    book.getId(),
                    student.getId(),
                    issueDate,
                    dueDate,
                    context.getUsername());

            tx.saveBook(book);
            tx.saveLoan(loan);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "ISSUE_BOOK",
                    "LOAN",
                    loan.getLoanId(),
                    "SUCCESS",
                    "Issued book=" + book.getId() + " to student=" + student.getId() + " due=" + dueDate));
            return new LoanRecord(loan);
        });

        logger.info("CIRCULATION", "Book issued: " + issuedLoan.getLoanId()
                + " book=" + issuedLoan.getBookId() + " student=" + issuedLoan.getStudentId());
        return issuedLoan;
    }

    @Override
    public LoanRecord returnBookByLoanId(SecurityContext context, String loanId) throws LibraryException {
        requireContext(context).requireCirculationPermission();
        String validLoanId = InputSanitizer.validateId(loanId, "Loan ID");

        LoanRecord returned = repository.executeWriteTransaction(tx -> {
            LoanRecord loan = tx.findLoanById(validLoanId)
                    .orElseThrow(() -> new EntityNotFoundException("Loan '" + validLoanId + "' not found."));
            return completeReturn(tx, context, loan);
        });

        logger.info("CIRCULATION", "Book returned by loanId=" + returned.getLoanId()
                + " fine=$" + returned.getFineAssessed().toPlainString());
        return returned;
    }

    @Override
    public LoanRecord returnBookByStudentAndBook(SecurityContext context, String studentId, String bookId)
            throws LibraryException {
        requireContext(context).requireCirculationPermission();
        String validStudentId = InputSanitizer.validateId(studentId, "Student ID");
        String validBookId = InputSanitizer.validateId(bookId, "Book ID");

        LoanRecord returned = repository.executeWriteTransaction(tx -> {
            LoanRecord matchingActiveLoan = null;
            for (LoanRecord loan : tx.getLoans()) {
                if (loan.getStudentId().equalsIgnoreCase(validStudentId)
                        && loan.getBookId().equalsIgnoreCase(validBookId)
                        && loan.getStatus() == LoanStatus.ISSUED) {
                    matchingActiveLoan = loan;
                    break;
                }
            }
            if (matchingActiveLoan == null) {
                throw new EntityNotFoundException(
                        "No active loan found for student '" + validStudentId + "' and book '" + validBookId + "'.");
            }
            return completeReturn(tx, context, matchingActiveLoan);
        });

        logger.info("CIRCULATION", "Book returned by student/book: " + returned.getLoanId()
                + " fine=$" + returned.getFineAssessed().toPlainString());
        return returned;
    }

    @Override
    public LoanRecord renewLoan(SecurityContext context, String loanId) throws LibraryException {
        requireContext(context).requireCirculationPermission();
        String validLoanId = InputSanitizer.validateId(loanId, "Loan ID");

        LoanRecord renewed = repository.executeWriteTransaction(tx -> {
            LoanRecord loan = tx.findLoanById(validLoanId)
                    .orElseThrow(() -> new EntityNotFoundException("Loan '" + validLoanId + "' not found."));
            Student student = tx.findStudentById(loan.getStudentId())
                    .orElseThrow(() -> new EntityNotFoundException("Student '" + loan.getStudentId() + "' not found."));
            // Ensure student is active and not over fine threshold when renewing; allow even at maxBorrowLimit.
            student.ensureEligibleToBorrow(0);

            LocalDate today = LocalDate.now(clock);
            loan.renew(today, config.getMaxRenewals(), config.getRenewalExtensionDays());
            tx.saveLoan(loan);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "RENEW_LOAN",
                    "LOAN",
                    loan.getLoanId(),
                    "SUCCESS",
                    "New due date=" + loan.getDueDate() + " renewalCount=" + loan.getRenewalCount()));
            return new LoanRecord(loan);
        });

        logger.info("CIRCULATION", "Loan renewed: " + renewed.getLoanId() + " due=" + renewed.getDueDate());
        return renewed;
    }

    @Override
    public List<LoanRecord> getActiveLoans(SecurityContext context) throws LibraryException {
        requireContext(context).validateActive();
        List<LoanRecord> active = new ArrayList<>();
        for (LoanRecord loan : repository.getAllLoans()) {
            if (loan.getStatus() == LoanStatus.ISSUED) {
                active.add(loan);
            }
        }
        active.sort(Comparator.comparing(LoanRecord::getDueDate).thenComparing(LoanRecord::getLoanId));
        return active;
    }

    @Override
    public List<LoanRecord> getOverdueLoans(SecurityContext context) throws LibraryException {
        requireContext(context).validateActive();
        LocalDate today = LocalDate.now(clock);
        List<LoanRecord> overdue = new ArrayList<>();
        for (LoanRecord loan : repository.getAllLoans()) {
            if (loan.getStatus() == LoanStatus.ISSUED && loan.isOverdue(today)) {
                overdue.add(loan);
            }
        }
        overdue.sort(Comparator.comparing(LoanRecord::getDueDate).thenComparing(LoanRecord::getLoanId));
        return overdue;
    }

    @Override
    public List<LoanRecord> getLoansForStudent(SecurityContext context, String studentId) throws LibraryException {
        requireContext(context).validateActive();
        String validId = InputSanitizer.validateId(studentId, "Student ID");
        if (repository.findStudentById(validId).isEmpty()) {
            throw new EntityNotFoundException("Student '" + validId + "' not found.");
        }
        List<LoanRecord> result = new ArrayList<>();
        for (LoanRecord loan : repository.getAllLoans()) {
            if (loan.getStudentId().equalsIgnoreCase(validId)) {
                result.add(loan);
            }
        }
        result.sort(Comparator.comparing(LoanRecord::getIssueDate).reversed().thenComparing(LoanRecord::getLoanId));
        return result;
    }

    @Override
    public List<LoanRecord> getAllLoans(SecurityContext context) throws LibraryException {
        requireContext(context).validateActive();
        List<LoanRecord> all = new ArrayList<>(repository.getAllLoans());
        all.sort(Comparator.comparing(LoanRecord::getLoanId).reversed());
        return all;
    }

    @Override
    public BigDecimal estimateCurrentFine(LoanRecord loan) {
        Objects.requireNonNull(loan, "loan must not be null");
        return loan.calculateFineForDate(LocalDate.now(clock), config.getDailyFineRate());
    }

    private LoanRecord completeReturn(
            LibraryRepository.TransactionContext tx,
            SecurityContext context,
            LoanRecord loan) throws LibraryException {
        Book book = tx.findBookById(loan.getBookId())
                .orElseThrow(() -> new EntityNotFoundException("Book '" + loan.getBookId() + "' not found."));
        Student student = tx.findStudentById(loan.getStudentId())
                .orElseThrow(() -> new EntityNotFoundException("Student '" + loan.getStudentId() + "' not found."));

        LocalDate returnDate = LocalDate.now(clock);
        BigDecimal fine = loan.markReturned(returnDate, config.getDailyFineRate(), context.getUsername());
        book.returnCopy();

        if (fine.compareTo(BigDecimal.ZERO) > 0) {
            student.addFine(fine);
            tx.saveStudent(student);
        }
        tx.saveBook(book);
        tx.saveLoan(loan);
        tx.appendAuditEvent(new AuditEvent(
                tx.nextAuditEventId(),
                clock.instant(),
                context.getUsername(),
                "RETURN_BOOK",
                "LOAN",
                loan.getLoanId(),
                "SUCCESS",
                "Returned book=" + book.getId() + " student=" + student.getId()
                        + " fine=$" + fine.toPlainString()));
        return new LoanRecord(loan);
    }

    private static SecurityContext requireContext(SecurityContext context) throws AuthorizationException {
        if (context == null) {
            throw new AuthorizationException("Authentication is required.");
        }
        return context;
    }
}
