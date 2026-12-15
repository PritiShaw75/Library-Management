package com.library.service;

import com.library.exception.AuthorizationException;
import com.library.exception.ErrorCode;
import com.library.exception.LibraryException;
import com.library.exception.PersistenceException;
import com.library.model.AuditEvent;
import com.library.model.Book;
import com.library.model.LibrarySummary;
import com.library.model.LoanRecord;
import com.library.model.LoanStatus;
import com.library.model.Student;
import com.library.model.StudentStatus;
import com.library.repository.LibraryRepository;
import com.library.security.InputSanitizer;
import com.library.security.IntegrityService;
import com.library.security.SecurityContext;
import com.library.util.AppLogger;
import com.library.util.LibraryConfig;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Default implementation of {@link ReportAndAuditService} with safe CSV export and integrity verification.
 */
public final class ReportAndAuditServiceImpl implements ReportAndAuditService {
    private final LibraryRepository repository;
    private final LibraryConfig config;
    private final Clock clock;
    private final AppLogger logger;

    public ReportAndAuditServiceImpl(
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
    public LibrarySummary getLibrarySummary(SecurityContext context) throws LibraryException {
        requireContext(context).validateActive();
        List<Book> books = repository.getAllBooks();
        List<Student> students = repository.getAllStudents();
        List<LoanRecord> loans = repository.getAllLoans();
        LocalDate today = LocalDate.now(clock);

        int availableTitles = 0;
        int totalCopies = 0;
        int availableCopies = 0;
        for (Book b : books) {
            if (b.isBorrowable()) {
                availableTitles++;
            }
            totalCopies += b.getTotalCopies();
            availableCopies += b.getAvailableCopies();
        }

        int activeStudents = 0;
        for (Student s : students) {
            if (s.getStatus() == StudentStatus.ACTIVE) {
                activeStudents++;
            }
        }

        int activeLoans = 0;
        int overdueLoans = 0;
        for (LoanRecord l : loans) {
            if (l.getStatus() == LoanStatus.ISSUED) {
                activeLoans++;
                if (l.isOverdue(today)) {
                    overdueLoans++;
                }
            }
        }

        return new LibrarySummary(
                books.size(),
                availableTitles,
                totalCopies,
                availableCopies,
                totalCopies - availableCopies,
                students.size(),
                activeStudents,
                activeLoans,
                overdueLoans);
    }

    @Override
    public List<AuditEvent> getRecentAuditEvents(SecurityContext context, int limit) throws LibraryException {
        requireContext(context).requireAuditAndExportPermission();
        int boundedLimit = InputSanitizer.validateIntRange(limit, "Audit limit", 1, 500);
        List<AuditEvent> all = repository.getAllAuditEvents();
        List<AuditEvent> recent = new ArrayList<>();
        int start = Math.max(0, all.size() - boundedLimit);
        for (int i = all.size() - 1; i >= start; i--) {
            recent.add(all.get(i));
        }
        return Collections.unmodifiableList(recent);
    }

    @Override
    public Path exportCatalogCsv(SecurityContext context, String fileName) throws LibraryException {
        requireContext(context).requireAuditAndExportPermission();
        Path target = InputSanitizer.resolveSafeExportPath(config.getExportDirectory(), fileName);

        StringBuilder csv = new StringBuilder();
        csv.append("BookID,ISBN,Title,Author,Category,PublicationYear,TotalCopies,AvailableCopies,Status\n");
        for (Book b : repository.getAllBooks()) {
            csv.append(InputSanitizer.sanitizeCsvCell(b.getId())).append(',')
                    .append(InputSanitizer.sanitizeCsvCell(b.getIsbn())).append(',')
                    .append(InputSanitizer.sanitizeCsvCell(b.getTitle())).append(',')
                    .append(InputSanitizer.sanitizeCsvCell(b.getAuthor())).append(',')
                    .append(InputSanitizer.sanitizeCsvCell(b.getCategory())).append(',')
                    .append(b.getPublicationYear()).append(',')
                    .append(b.getTotalCopies()).append(',')
                    .append(b.getAvailableCopies()).append(',')
                    .append(b.isBorrowable() ? "AVAILABLE" : "OUT_OF_STOCK")
                    .append('\n');
        }
        writeCsvSafely(target, csv.toString());
        recordExportAudit(context, "EXPORT_CATALOG_CSV", target.getFileName().toString());
        logger.info("REPORT", "Exported catalog CSV to " + target.getFileName() + " by " + context.getUsername());
        return target;
    }

    @Override
    public Path exportLoansCsv(SecurityContext context, String fileName) throws LibraryException {
        requireContext(context).requireAuditAndExportPermission();
        Path target = InputSanitizer.resolveSafeExportPath(config.getExportDirectory(), fileName);

        StringBuilder csv = new StringBuilder();
        csv.append("LoanID,BookID,StudentID,IssueDate,DueDate,ReturnDate,Status,Renewals,FineAssessed,IssuedBy,ReturnedBy\n");
        for (LoanRecord l : repository.getAllLoans()) {
            csv.append(InputSanitizer.sanitizeCsvCell(l.getLoanId())).append(',')
                    .append(InputSanitizer.sanitizeCsvCell(l.getBookId())).append(',')
                    .append(InputSanitizer.sanitizeCsvCell(l.getStudentId())).append(',')
                    .append(l.getIssueDate()).append(',')
                    .append(l.getDueDate()).append(',')
                    .append(l.getReturnDate() != null ? l.getReturnDate().toString() : "").append(',')
                    .append(l.getStatus().name()).append(',')
                    .append(l.getRenewalCount()).append(',')
                    .append(InputSanitizer.sanitizeCsvCell(l.getFineAssessed().toPlainString())).append(',')
                    .append(InputSanitizer.sanitizeCsvCell(l.getIssuedBy())).append(',')
                    .append(InputSanitizer.sanitizeCsvCell(l.getReturnedBy() != null ? l.getReturnedBy() : ""))
                    .append('\n');
        }
        writeCsvSafely(target, csv.toString());
        recordExportAudit(context, "EXPORT_LOANS_CSV", target.getFileName().toString());
        logger.info("REPORT", "Exported loans CSV to " + target.getFileName() + " by " + context.getUsername());
        return target;
    }

    @Override
    public void verifyIntegrity(SecurityContext context) throws LibraryException {
        requireContext(context).requireAdminPermission();
        repository.verifyStorageIntegrity();
        recordExportAudit(context, "VERIFY_INTEGRITY", "ALL_STORES");
        logger.info("SECURITY", "Storage integrity check passed by " + context.getUsername());
    }

    private void writeCsvSafely(Path target, String content) throws PersistenceException {
        try {
            IntegrityService.atomicWriteString(target, content);
        } catch (IOException ex) {
            throw new PersistenceException(
                    ErrorCode.PERSISTENCE_ERROR,
                    "Failed to export CSV report '" + target.getFileName() + "'.",
                    ex);
        }
    }

    private void recordExportAudit(SecurityContext context, String action, String targetName) throws LibraryException {
        repository.executeWriteTransaction(tx -> {
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    action,
                    "REPORT",
                    targetName,
                    "SUCCESS",
                    "Operation completed"));
            return null;
        });
    }

    private static SecurityContext requireContext(SecurityContext context) throws AuthorizationException {
        if (context == null) {
            throw new AuthorizationException("Authentication is required.");
        }
        return context;
    }
}
