package com.library.service;

import com.library.exception.LibraryException;
import com.library.model.LoanRecord;
import com.library.security.SecurityContext;

import java.math.BigDecimal;
import java.util.List;

/**
 * Book circulation service governing issuing, returning, renewing, and loan queries.
 */
public interface CirculationService {
    LoanRecord issueBook(SecurityContext context, String studentId, String bookId) throws LibraryException;

    LoanRecord returnBookByLoanId(SecurityContext context, String loanId) throws LibraryException;

    LoanRecord returnBookByStudentAndBook(SecurityContext context, String studentId, String bookId)
            throws LibraryException;

    LoanRecord renewLoan(SecurityContext context, String loanId) throws LibraryException;

    List<LoanRecord> getActiveLoans(SecurityContext context) throws LibraryException;

    List<LoanRecord> getOverdueLoans(SecurityContext context) throws LibraryException;

    List<LoanRecord> getLoansForStudent(SecurityContext context, String studentId) throws LibraryException;

    List<LoanRecord> getAllLoans(SecurityContext context) throws LibraryException;

    BigDecimal estimateCurrentFine(LoanRecord loan);
}
