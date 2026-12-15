package com.library.service;

import com.library.exception.AuthorizationException;
import com.library.exception.BusinessRuleException;
import com.library.exception.DuplicateEntityException;
import com.library.exception.EntityNotFoundException;
import com.library.exception.ErrorCode;
import com.library.exception.LibraryException;
import com.library.model.AuditEvent;
import com.library.model.LoanRecord;
import com.library.model.LoanStatus;
import com.library.model.Student;
import com.library.model.StudentStatus;
import com.library.repository.LibraryRepository;
import com.library.security.InputSanitizer;
import com.library.security.SecurityContext;
import com.library.util.AppLogger;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Default implementation of {@link StudentService} managing patron records and fine balances.
 */
public final class StudentServiceImpl implements StudentService {
    private final LibraryRepository repository;
    private final Clock clock;
    private final AppLogger logger;

    public StudentServiceImpl(LibraryRepository repository, Clock clock, AppLogger logger) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.logger = Objects.requireNonNull(logger, "logger must not be null");
    }

    @Override
    public Student registerStudent(
            SecurityContext context,
            String studentId,
            String fullName,
            String email,
            String phone,
            String department,
            int enrollmentYear,
            int maxBorrowLimit) throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        Student candidate = new Student(studentId, fullName, email, phone, department, enrollmentYear, maxBorrowLimit);

        Student saved = repository.executeWriteTransaction(tx -> {
            if (tx.findStudentById(candidate.getId()).isPresent()) {
                throw new DuplicateEntityException("Student ID '" + candidate.getId() + "' is already registered.");
            }
            if (tx.findStudentByEmail(candidate.getEmail()).isPresent()) {
                throw new DuplicateEntityException("Email '" + candidate.getEmail() + "' is already registered.");
            }
            tx.saveStudent(candidate);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "REGISTER_STUDENT",
                    "STUDENT",
                    candidate.getId(),
                    "SUCCESS",
                    "Registered student '" + candidate.getFullName() + "' (" + candidate.getDepartment() + ")"));
            return new Student(candidate);
        });
        logger.info("STUDENT", "Student registered: " + saved.getId() + " by " + context.getUsername());
        return saved;
    }

    @Override
    public Student updateStudentDetails(
            SecurityContext context,
            String studentId,
            String fullName,
            String email,
            String phone,
            String department,
            int enrollmentYear,
            int maxBorrowLimit) throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        String validId = InputSanitizer.validateId(studentId, "Student ID");
        String validEmail = InputSanitizer.validateEmail(email);

        Student updated = repository.executeWriteTransaction(tx -> {
            Student student = tx.findStudentById(validId)
                    .orElseThrow(() -> new EntityNotFoundException("Student '" + validId + "' not found."));
            var ownerOfEmail = tx.findStudentByEmail(validEmail);
            if (ownerOfEmail.isPresent() && !ownerOfEmail.get().getId().equalsIgnoreCase(validId)) {
                throw new DuplicateEntityException("Email '" + validEmail + "' belongs to another student.");
            }
            student.updateProfile(fullName, validEmail, phone, department, enrollmentYear, maxBorrowLimit);
            tx.saveStudent(student);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "UPDATE_STUDENT",
                    "STUDENT",
                    student.getId(),
                    "SUCCESS",
                    "Updated student profile"));
            return new Student(student);
        });
        logger.info("STUDENT", "Student updated: " + updated.getId() + " by " + context.getUsername());
        return updated;
    }

    @Override
    public Student changeStudentStatus(SecurityContext context, String studentId, StudentStatus newStatus)
            throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        String validId = InputSanitizer.validateId(studentId, "Student ID");
        Objects.requireNonNull(newStatus, "newStatus must not be null");

        Student updated = repository.executeWriteTransaction(tx -> {
            Student student = tx.findStudentById(validId)
                    .orElseThrow(() -> new EntityNotFoundException("Student '" + validId + "' not found."));
            student.changeStatus(newStatus);
            tx.saveStudent(student);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "CHANGE_STUDENT_STATUS",
                    "STUDENT",
                    student.getId(),
                    "SUCCESS",
                    "Status changed to " + newStatus));
            return new Student(student);
        });
        logger.info("STUDENT", "Student " + updated.getId() + " status=" + newStatus);
        return updated;
    }

    @Override
    public Student payFine(SecurityContext context, String studentId, BigDecimal paymentAmount)
            throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        String validId = InputSanitizer.validateId(studentId, "Student ID");

        Student updated = repository.executeWriteTransaction(tx -> {
            Student student = tx.findStudentById(validId)
                    .orElseThrow(() -> new EntityNotFoundException("Student '" + validId + "' not found."));
            BigDecimal paid = InputSanitizer.validateMoney(paymentAmount, "Payment amount", false);
            student.payFine(paid);
            tx.saveStudent(student);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "PAY_FINE",
                    "STUDENT",
                    student.getId(),
                    "SUCCESS",
                    "Paid $" + paid.toPlainString() + "; remaining=$" + student.getOutstandingFine().toPlainString()));
            return new Student(student);
        });
        logger.info("STUDENT", "Fine payment recorded for " + updated.getId());
        return updated;
    }

    @Override
    public void removeStudent(SecurityContext context, String studentId) throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        String validId = InputSanitizer.validateId(studentId, "Student ID");

        repository.executeWriteTransaction(tx -> {
            Student student = tx.findStudentById(validId)
                    .orElseThrow(() -> new EntityNotFoundException("Student '" + validId + "' not found."));
            for (LoanRecord loan : tx.getLoans()) {
                if (loan.getStudentId().equalsIgnoreCase(validId) && loan.getStatus() == LoanStatus.ISSUED) {
                    throw new BusinessRuleException(
                            ErrorCode.ACTIVE_LOAN_EXISTS,
                            "Cannot remove student '" + validId + "' while they hold unreturned books.");
                }
            }
            if (student.getOutstandingFine().compareTo(BigDecimal.ZERO) > 0) {
                throw new BusinessRuleException(
                        ErrorCode.OUTSTANDING_FINE_EXISTS,
                        "Cannot remove student '" + validId + "' with unpaid fine balance of $"
                                + student.getOutstandingFine().toPlainString() + ".");
            }
            tx.removeStudentById(validId);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "REMOVE_STUDENT",
                    "STUDENT",
                    validId,
                    "SUCCESS",
                    "Removed student '" + student.getFullName() + "'"));
            return null;
        });
        logger.info("STUDENT", "Student removed: " + validId + " by " + context.getUsername());
    }

    @Override
    public Student getStudentById(SecurityContext context, String studentId) throws LibraryException {
        requireContext(context).validateActive();
        String validId = InputSanitizer.validateId(studentId, "Student ID");
        return repository.findStudentById(validId)
                .orElseThrow(() -> new EntityNotFoundException("Student '" + validId + "' not found."));
    }

    @Override
    public List<Student> searchStudents(SecurityContext context, String keyword) throws LibraryException {
        requireContext(context).validateActive();
        String clean = InputSanitizer.sanitizeOptionalText(keyword, "Search keyword", 120).toLowerCase(Locale.ROOT);
        List<Student> matches = new ArrayList<>();
        for (Student student : repository.getAllStudents()) {
            if (clean.isEmpty()
                    || student.getId().toLowerCase(Locale.ROOT).contains(clean)
                    || student.getFullName().toLowerCase(Locale.ROOT).contains(clean)
                    || student.getEmail().toLowerCase(Locale.ROOT).contains(clean)
                    || student.getDepartment().toLowerCase(Locale.ROOT).contains(clean)) {
                matches.add(student);
            }
        }
        matches.sort(Comparator.comparing(Student::getId));
        return matches;
    }

    @Override
    public List<Student> getAllStudents(SecurityContext context) throws LibraryException {
        requireContext(context).validateActive();
        List<Student> students = new ArrayList<>(repository.getAllStudents());
        students.sort(Comparator.comparing(Student::getId));
        return students;
    }

    private static SecurityContext requireContext(SecurityContext context) throws AuthorizationException {
        if (context == null) {
            throw new AuthorizationException("Authentication is required.");
        }
        return context;
    }
}
