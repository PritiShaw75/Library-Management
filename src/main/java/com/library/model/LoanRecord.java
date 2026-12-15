package com.library.model;

import com.library.exception.BusinessRuleException;
import com.library.exception.ErrorCode;
import com.library.exception.ValidationException;
import com.library.security.InputSanitizer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Circulation loan record tracking issuance, renewals, returns, and late fines.
 */
public final class LoanRecord {
    private final String loanId;
    private final String bookId;
    private final String studentId;
    private final LocalDate issueDate;
    private LocalDate dueDate;
    private LocalDate returnDate;
    private LoanStatus status;
    private int renewalCount;
    private BigDecimal fineAssessed;
    private final String issuedBy;
    private String returnedBy;

    public LoanRecord(
            String loanId,
            String bookId,
            String studentId,
            LocalDate issueDate,
            LocalDate dueDate,
            String issuedBy) throws ValidationException {
        this(
                loanId,
                bookId,
                studentId,
                issueDate,
                dueDate,
                null,
                LoanStatus.ISSUED,
                0,
                BigDecimal.ZERO,
                issuedBy,
                null);
    }

    public LoanRecord(
            String loanId,
            String bookId,
            String studentId,
            LocalDate issueDate,
            LocalDate dueDate,
            LocalDate returnDate,
            LoanStatus status,
            int renewalCount,
            BigDecimal fineAssessed,
            String issuedBy,
            String returnedBy) throws ValidationException {
        this.loanId = InputSanitizer.validateId(loanId, "Loan ID");
        this.bookId = InputSanitizer.validateId(bookId, "Book ID");
        this.studentId = InputSanitizer.validateId(studentId, "Student ID");
        this.issueDate = Objects.requireNonNull(issueDate, "issueDate must not be null");
        this.dueDate = Objects.requireNonNull(dueDate, "dueDate must not be null");
        if (dueDate.isBefore(issueDate)) {
            throw new ValidationException("Due date cannot precede issue date.");
        }
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.returnDate = returnDate;
        if (status == LoanStatus.RETURNED && returnDate == null) {
            throw new ValidationException("Return date is required for returned loans.");
        }
        if (returnDate != null && returnDate.isBefore(issueDate)) {
            throw new ValidationException("Return date cannot precede issue date.");
        }
        this.renewalCount = InputSanitizer.validateIntRange(renewalCount, "Renewal count", 0, 50);
        this.fineAssessed = InputSanitizer.validateMoney(fineAssessed, "Fine assessed", true);
        this.issuedBy = InputSanitizer.validateUsername(issuedBy);
        this.returnedBy = (returnedBy == null || returnedBy.isBlank()) ? null : InputSanitizer.validateUsername(returnedBy);
    }

    public LoanRecord(LoanRecord other) {
        Objects.requireNonNull(other, "other LoanRecord must not be null");
        this.loanId = other.loanId;
        this.bookId = other.bookId;
        this.studentId = other.studentId;
        this.issueDate = other.issueDate;
        this.dueDate = other.dueDate;
        this.returnDate = other.returnDate;
        this.status = other.status;
        this.renewalCount = other.renewalCount;
        this.fineAssessed = other.fineAssessed;
        this.issuedBy = other.issuedBy;
        this.returnedBy = other.returnedBy;
    }

    public boolean isOverdue(LocalDate asOfDate) {
        Objects.requireNonNull(asOfDate, "asOfDate must not be null");
        if (status == LoanStatus.RETURNED) {
            return returnDate != null && returnDate.isAfter(dueDate);
        }
        return asOfDate.isAfter(dueDate);
    }

    public long calculateOverdueDays(LocalDate asOfDate) {
        Objects.requireNonNull(asOfDate, "asOfDate must not be null");
        LocalDate effectiveDate = (status == LoanStatus.RETURNED && returnDate != null) ? returnDate : asOfDate;
        if (!effectiveDate.isAfter(dueDate)) {
            return 0L;
        }
        return ChronoUnit.DAYS.between(dueDate, effectiveDate);
    }

    public BigDecimal calculateFineForDate(LocalDate asOfDate, BigDecimal dailyRate) {
        Objects.requireNonNull(dailyRate, "dailyRate must not be null");
        if (status == LoanStatus.RETURNED) {
            return fineAssessed;
        }
        long overdueDays = calculateOverdueDays(asOfDate);
        if (overdueDays <= 0L) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return dailyRate.multiply(BigDecimal.valueOf(overdueDays)).setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal markReturned(LocalDate returnDate, BigDecimal dailyRate, String actorUsername)
            throws ValidationException, BusinessRuleException {
        Objects.requireNonNull(returnDate, "returnDate must not be null");
        Objects.requireNonNull(dailyRate, "dailyRate must not be null");
        if (this.status == LoanStatus.RETURNED) {
            throw new BusinessRuleException(
                    ErrorCode.INVALID_LOAN_STATE,
                    "Loan '" + loanId + "' has already been returned on " + this.returnDate + ".");
        }
        if (returnDate.isBefore(issueDate)) {
            throw new ValidationException("Return date (" + returnDate + ") cannot precede issue date (" + issueDate + ").");
        }
        this.returnedBy = InputSanitizer.validateUsername(actorUsername);
        this.returnDate = returnDate;
        this.status = LoanStatus.RETURNED;
        long overdueDays = returnDate.isAfter(dueDate) ? ChronoUnit.DAYS.between(dueDate, returnDate) : 0L;
        this.fineAssessed = overdueDays > 0
                ? dailyRate.multiply(BigDecimal.valueOf(overdueDays)).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        return this.fineAssessed;
    }

    public void renew(LocalDate today, int maxRenewals, int extensionDays)
            throws ValidationException, BusinessRuleException {
        Objects.requireNonNull(today, "today must not be null");
        if (this.status != LoanStatus.ISSUED) {
            throw new BusinessRuleException(
                    ErrorCode.INVALID_LOAN_STATE,
                    "Loan '" + loanId + "' is already returned and cannot be renewed.");
        }
        if (today.isAfter(dueDate)) {
            throw new BusinessRuleException(
                    ErrorCode.INVALID_LOAN_STATE,
                    "Loan '" + loanId + "' is already overdue and must be returned rather than renewed.");
        }
        if (this.renewalCount >= maxRenewals) {
            throw new BusinessRuleException(
                    ErrorCode.INVALID_LOAN_STATE,
                    "Loan '" + loanId + "' has reached the maximum renewal limit (" + maxRenewals + ").");
        }
        int validDays = InputSanitizer.validateIntRange(extensionDays, "Extension days", 1, 90);
        this.dueDate = this.dueDate.plusDays(validDays);
        this.renewalCount++;
    }

    public String getLoanId() {
        return loanId;
    }

    public String getBookId() {
        return bookId;
    }

    public String getStudentId() {
        return studentId;
    }

    public LocalDate getIssueDate() {
        return issueDate;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public LocalDate getReturnDate() {
        return returnDate;
    }

    public LoanStatus getStatus() {
        return status;
    }

    public int getRenewalCount() {
        return renewalCount;
    }

    public BigDecimal getFineAssessed() {
        return fineAssessed;
    }

    public String getIssuedBy() {
        return issuedBy;
    }

    public String getReturnedBy() {
        return returnedBy;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof LoanRecord other)) {
            return false;
        }
        return loanId.equals(other.loanId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(loanId);
    }
}
