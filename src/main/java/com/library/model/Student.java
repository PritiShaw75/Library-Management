package com.library.model;

import com.library.exception.BusinessRuleException;
import com.library.exception.ErrorCode;
import com.library.exception.ValidationException;
import com.library.security.InputSanitizer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Student patron entity with encapsulated membership rules, borrow quota, and fine ledger.
 */
public final class Student extends Person {
    public static final BigDecimal MAX_FINE_HOLD_THRESHOLD = new BigDecimal("20.00");
    public static final int MAX_BORROW_LIMIT = 20;

    private String department;
    private int enrollmentYear;
    private StudentStatus status;
    private int maxBorrowLimit;
    private BigDecimal outstandingFine;

    public Student(
            String studentId,
            String fullName,
            String email,
            String phone,
            String department,
            int enrollmentYear,
            int maxBorrowLimit) throws ValidationException {
        this(
                studentId,
                fullName,
                email,
                phone,
                department,
                enrollmentYear,
                StudentStatus.ACTIVE,
                maxBorrowLimit,
                BigDecimal.ZERO,
                Instant.now(),
                Instant.now());
    }

    public Student(
            String studentId,
            String fullName,
            String email,
            String phone,
            String department,
            int enrollmentYear,
            StudentStatus status,
            int maxBorrowLimit,
            BigDecimal outstandingFine,
            Instant createdAt,
            Instant updatedAt) throws ValidationException {
        super(studentId, fullName, email, phone, createdAt, updatedAt);
        this.department = InputSanitizer.requireCleanText(department, "Department", 80);
        this.enrollmentYear = InputSanitizer.validateEnrollmentYear(enrollmentYear);
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.maxBorrowLimit = InputSanitizer.validateIntRange(maxBorrowLimit, "Max borrow limit", 1, MAX_BORROW_LIMIT);
        this.outstandingFine = InputSanitizer.validateMoney(outstandingFine, "Outstanding fine", true);
    }

    public Student(Student other) {
        super(other);
        this.department = other.department;
        this.enrollmentYear = other.enrollmentYear;
        this.status = other.status;
        this.maxBorrowLimit = other.maxBorrowLimit;
        this.outstandingFine = other.outstandingFine;
    }

    @Override
    public String getRole() {
        return "STUDENT";
    }

    public void ensureEligibleToBorrow(int currentActiveLoans) throws BusinessRuleException {
        if (status != StudentStatus.ACTIVE) {
            throw new BusinessRuleException(
                    ErrorCode.STUDENT_INACTIVE,
                    "Student '" + getId() + "' is " + status + " and cannot borrow books.");
        }
        if (outstandingFine.compareTo(MAX_FINE_HOLD_THRESHOLD) > 0) {
            throw new BusinessRuleException(
                    ErrorCode.OUTSTANDING_FINE_EXISTS,
                    "Student '" + getId() + "' has unpaid fines of $" + outstandingFine.toPlainString()
                            + " exceeding the $" + MAX_FINE_HOLD_THRESHOLD.toPlainString() + " borrowing threshold.");
        }
        if (currentActiveLoans >= maxBorrowLimit) {
            throw new BusinessRuleException(
                    ErrorCode.BORROW_LIMIT_EXCEEDED,
                    "Student '" + getId() + "' already holds " + currentActiveLoans
                            + " active book(s) (limit: " + maxBorrowLimit + ").");
        }
    }

    public void updateProfile(
            String fullName,
            String email,
            String phone,
            String department,
            int enrollmentYear,
            int maxBorrowLimit) throws ValidationException {
        setFullName(fullName);
        setEmail(email);
        setPhone(phone);
        this.department = InputSanitizer.requireCleanText(department, "Department", 80);
        this.enrollmentYear = InputSanitizer.validateEnrollmentYear(enrollmentYear);
        this.maxBorrowLimit = InputSanitizer.validateIntRange(maxBorrowLimit, "Max borrow limit", 1, MAX_BORROW_LIMIT);
        touch();
    }

    public void changeStatus(StudentStatus newStatus) {
        this.status = Objects.requireNonNull(newStatus, "newStatus must not be null");
        touch();
    }

    public void addFine(BigDecimal amount) throws ValidationException {
        BigDecimal validated = InputSanitizer.validateMoney(amount, "Fine amount", false);
        this.outstandingFine = this.outstandingFine.add(validated);
        touch();
    }

    public void payFine(BigDecimal paymentAmount) throws ValidationException, BusinessRuleException {
        BigDecimal validated = InputSanitizer.validateMoney(paymentAmount, "Payment amount", false);
        if (this.outstandingFine.compareTo(BigDecimal.ZERO) == 0) {
            throw new BusinessRuleException(
                    ErrorCode.VALIDATION_ERROR,
                    "Student '" + getId() + "' has no outstanding fine balance.");
        }
        if (validated.compareTo(this.outstandingFine) > 0) {
            throw new ValidationException(
                    "Payment amount ($" + validated.toPlainString() + ") exceeds outstanding fine ($"
                            + this.outstandingFine.toPlainString() + ").");
        }
        this.outstandingFine = this.outstandingFine.subtract(validated);
        touch();
    }

    public String getDepartment() {
        return department;
    }

    public int getEnrollmentYear() {
        return enrollmentYear;
    }

    public StudentStatus getStatus() {
        return status;
    }

    public int getMaxBorrowLimit() {
        return maxBorrowLimit;
    }

    public BigDecimal getOutstandingFine() {
        return outstandingFine;
    }

    @Override
    public String toString() {
        return String.format("%s | %s (%s, %d) [%s] | Fine: $%s",
                getId(), getFullName(), department, enrollmentYear, status, outstandingFine.toPlainString());
    }
}
