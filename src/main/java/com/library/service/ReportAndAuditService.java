package com.library.service;

import com.library.exception.LibraryException;
import com.library.model.AuditEvent;
import com.library.model.LibrarySummary;
import com.library.security.SecurityContext;

import java.nio.file.Path;
import java.util.List;

/**
 * Reporting, CSV export, integrity verification, and audit trail inspection service.
 */
public interface ReportAndAuditService {
    LibrarySummary getLibrarySummary(SecurityContext context) throws LibraryException;

    List<AuditEvent> getRecentAuditEvents(SecurityContext context, int limit) throws LibraryException;

    Path exportCatalogCsv(SecurityContext context, String fileName) throws LibraryException;

    Path exportLoansCsv(SecurityContext context, String fileName) throws LibraryException;

    void verifyIntegrity(SecurityContext context) throws LibraryException;
}
