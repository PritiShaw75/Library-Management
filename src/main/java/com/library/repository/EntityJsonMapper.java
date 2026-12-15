package com.library.repository;

import com.library.exception.ErrorCode;
import com.library.exception.PersistenceException;
import com.library.exception.ValidationException;
import com.library.model.AuditEvent;
import com.library.model.Book;
import com.library.model.LoanRecord;
import com.library.model.LoanStatus;
import com.library.model.StaffRole;
import com.library.model.StaffUser;
import com.library.model.Student;
import com.library.model.StudentStatus;
import com.library.util.JsonCodec;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Maps domain entities to and from schema-versioned JSON snapshots with strict validation.
 */
public final class EntityJsonMapper {
    private static final long SCHEMA_VERSION = 1L;

    private EntityJsonMapper() {
    }

    public static String serializeBooks(List<Book> books) {
        List<Map<String, Object>> items = new ArrayList<>(books.size());
        for (Book b : books) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", b.getId());
            row.put("isbn", b.getIsbn());
            row.put("title", b.getTitle());
            row.put("author", b.getAuthor());
            row.put("category", b.getCategory());
            row.put("publicationYear", b.getPublicationYear());
            row.put("totalCopies", b.getTotalCopies());
            row.put("availableCopies", b.getAvailableCopies());
            row.put("createdAt", b.getCreatedAt().toString());
            row.put("updatedAt", b.getUpdatedAt().toString());
            items.add(row);
        }
        return wrapEnvelope("books", items);
    }

    public static ArrayList<Book> deserializeBooks(String json) throws PersistenceException {
        List<Map<String, Object>> rows = unwrapEnvelope(json, "books");
        ArrayList<Book> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            try {
                result.add(new Book(
                        requireString(row, "id"),
                        requireString(row, "isbn"),
                        requireString(row, "title"),
                        requireString(row, "author"),
                        requireString(row, "category"),
                        requireInt(row, "publicationYear"),
                        requireInt(row, "totalCopies"),
                        requireInt(row, "availableCopies"),
                        requireInstant(row, "createdAt"),
                        requireInstant(row, "updatedAt")));
            } catch (ValidationException ex) {
                throw new PersistenceException(ErrorCode.INTEGRITY_VIOLATION, "Invalid book record in storage.", ex);
            }
        }
        return result;
    }

    public static String serializeStudents(List<Student> students) {
        List<Map<String, Object>> items = new ArrayList<>(students.size());
        for (Student s : students) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", s.getId());
            row.put("fullName", s.getFullName());
            row.put("email", s.getEmail());
            row.put("phone", s.getPhone());
            row.put("department", s.getDepartment());
            row.put("enrollmentYear", s.getEnrollmentYear());
            row.put("status", s.getStatus().name());
            row.put("maxBorrowLimit", s.getMaxBorrowLimit());
            row.put("outstandingFine", s.getOutstandingFine().toPlainString());
            row.put("createdAt", s.getCreatedAt().toString());
            row.put("updatedAt", s.getUpdatedAt().toString());
            items.add(row);
        }
        return wrapEnvelope("students", items);
    }

    public static ArrayList<Student> deserializeStudents(String json) throws PersistenceException {
        List<Map<String, Object>> rows = unwrapEnvelope(json, "students");
        ArrayList<Student> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            try {
                result.add(new Student(
                        requireString(row, "id"),
                        requireString(row, "fullName"),
                        requireString(row, "email"),
                        requireString(row, "phone"),
                        requireString(row, "department"),
                        requireInt(row, "enrollmentYear"),
                        requireEnum(row, "status", StudentStatus.class),
                        requireInt(row, "maxBorrowLimit"),
                        requireMoney(row, "outstandingFine"),
                        requireInstant(row, "createdAt"),
                        requireInstant(row, "updatedAt")));
            } catch (ValidationException ex) {
                throw new PersistenceException(ErrorCode.INTEGRITY_VIOLATION, "Invalid student record in storage.", ex);
            }
        }
        return result;
    }

    public static String serializeLoans(List<LoanRecord> loans) {
        List<Map<String, Object>> items = new ArrayList<>(loans.size());
        for (LoanRecord l : loans) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("loanId", l.getLoanId());
            row.put("bookId", l.getBookId());
            row.put("studentId", l.getStudentId());
            row.put("issueDate", l.getIssueDate().toString());
            row.put("dueDate", l.getDueDate().toString());
            row.put("returnDate", l.getReturnDate() != null ? l.getReturnDate().toString() : null);
            row.put("status", l.getStatus().name());
            row.put("renewalCount", l.getRenewalCount());
            row.put("fineAssessed", l.getFineAssessed().toPlainString());
            row.put("issuedBy", l.getIssuedBy());
            row.put("returnedBy", l.getReturnedBy());
            items.add(row);
        }
        return wrapEnvelope("loans", items);
    }

    public static ArrayList<LoanRecord> deserializeLoans(String json) throws PersistenceException {
        List<Map<String, Object>> rows = unwrapEnvelope(json, "loans");
        ArrayList<LoanRecord> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            try {
                result.add(new LoanRecord(
                        requireString(row, "loanId"),
                        requireString(row, "bookId"),
                        requireString(row, "studentId"),
                        requireLocalDate(row, "issueDate"),
                        requireLocalDate(row, "dueDate"),
                        optionalLocalDate(row, "returnDate"),
                        requireEnum(row, "status", LoanStatus.class),
                        requireInt(row, "renewalCount"),
                        requireMoney(row, "fineAssessed"),
                        requireString(row, "issuedBy"),
                        optionalString(row, "returnedBy")));
            } catch (ValidationException ex) {
                throw new PersistenceException(ErrorCode.INTEGRITY_VIOLATION, "Invalid loan record in storage.", ex);
            }
        }
        return result;
    }

    public static String serializeStaff(List<StaffUser> staffUsers) {
        List<Map<String, Object>> items = new ArrayList<>(staffUsers.size());
        for (StaffUser u : staffUsers) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", u.getId());
            row.put("username", u.getUsername());
            row.put("fullName", u.getFullName());
            row.put("email", u.getEmail());
            row.put("phone", u.getPhone());
            row.put("staffRole", u.getStaffRole().name());
            row.put("passwordHash", u.getPasswordHash());
            row.put("salt", u.getSalt());
            row.put("iterations", u.getIterations());
            row.put("active", u.isActive());
            row.put("failedLoginAttempts", u.getFailedLoginAttempts());
            row.put("lockedUntil", u.getLockedUntil() != null ? u.getLockedUntil().toString() : null);
            row.put("createdAt", u.getCreatedAt().toString());
            row.put("updatedAt", u.getUpdatedAt().toString());
            items.add(row);
        }
        return wrapEnvelope("staffUsers", items);
    }

    public static ArrayList<StaffUser> deserializeStaff(String json) throws PersistenceException {
        List<Map<String, Object>> rows = unwrapEnvelope(json, "staffUsers");
        ArrayList<StaffUser> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            try {
                result.add(new StaffUser(
                        requireString(row, "id"),
                        requireString(row, "username"),
                        requireString(row, "fullName"),
                        requireString(row, "email"),
                        requireString(row, "phone"),
                        requireEnum(row, "staffRole", StaffRole.class),
                        requireString(row, "passwordHash"),
                        requireString(row, "salt"),
                        requireInt(row, "iterations"),
                        requireBoolean(row, "active"),
                        requireInt(row, "failedLoginAttempts"),
                        optionalInstant(row, "lockedUntil"),
                        requireInstant(row, "createdAt"),
                        requireInstant(row, "updatedAt")));
            } catch (ValidationException ex) {
                throw new PersistenceException(ErrorCode.INTEGRITY_VIOLATION, "Invalid staff record in storage.", ex);
            }
        }
        return result;
    }

    public static String serializeAuditEvents(List<AuditEvent> events) {
        List<Map<String, Object>> items = new ArrayList<>(events.size());
        for (AuditEvent e : events) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("eventId", e.getEventId());
            row.put("timestamp", e.getTimestamp().toString());
            row.put("actorUsername", e.getActorUsername());
            row.put("action", e.getAction());
            row.put("targetType", e.getTargetType());
            row.put("targetId", e.getTargetId());
            row.put("outcome", e.getOutcome());
            row.put("details", e.getDetails());
            items.add(row);
        }
        return wrapEnvelope("auditEvents", items);
    }

    public static ArrayList<AuditEvent> deserializeAuditEvents(String json) throws PersistenceException {
        List<Map<String, Object>> rows = unwrapEnvelope(json, "auditEvents");
        ArrayList<AuditEvent> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            try {
                result.add(new AuditEvent(
                        requireString(row, "eventId"),
                        requireInstant(row, "timestamp"),
                        requireString(row, "actorUsername"),
                        requireString(row, "action"),
                        requireString(row, "targetType"),
                        optionalString(row, "targetId"),
                        requireString(row, "outcome"),
                        optionalString(row, "details")));
            } catch (ValidationException ex) {
                throw new PersistenceException(ErrorCode.INTEGRITY_VIOLATION, "Invalid audit record in storage.", ex);
            }
        }
        return result;
    }

    private static String wrapEnvelope(String key, List<Map<String, Object>> items) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put(key, items);
        return JsonCodec.stringify(root);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> unwrapEnvelope(String json, String key) throws PersistenceException {
        Map<String, Object> root = JsonCodec.parseObject(json);
        Object versionObj = root.get("schemaVersion");
        if (!(versionObj instanceof Number) || ((Number) versionObj).longValue() != SCHEMA_VERSION) {
            throw new PersistenceException(
                    ErrorCode.PERSISTENCE_ERROR,
                    "Unsupported or missing schemaVersion in '" + key + "' storage.");
        }
        Object itemsObj = root.get(key);
        if (!(itemsObj instanceof List<?> rawList)) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Missing list '" + key + "' in storage.");
        }
        List<Map<String, Object>> rows = new ArrayList<>(rawList.size());
        for (Object item : rawList) {
            if (!(item instanceof Map<?, ?>)) {
                throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Malformed object element in '" + key + "'.");
            }
            rows.add((Map<String, Object>) item);
        }
        return rows;
    }

    private static String requireString(Map<String, Object> map, String field) throws PersistenceException {
        Object val = map.get(field);
        if (!(val instanceof String s)) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Missing string field '" + field + "'.");
        }
        return s;
    }

    private static String optionalString(Map<String, Object> map, String field) throws PersistenceException {
        Object val = map.get(field);
        if (val == null) {
            return null;
        }
        if (!(val instanceof String s)) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Expected string or null for '" + field + "'.");
        }
        return s;
    }

    private static int requireInt(Map<String, Object> map, String field) throws PersistenceException {
        Object val = map.get(field);
        if (!(val instanceof Number n)) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Missing integer field '" + field + "'.");
        }
        long l = n.longValue();
        if (l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Integer overflow in field '" + field + "'.");
        }
        return (int) l;
    }

    private static boolean requireBoolean(Map<String, Object> map, String field) throws PersistenceException {
        Object val = map.get(field);
        if (!(val instanceof Boolean b)) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Missing boolean field '" + field + "'.");
        }
        return b;
    }

    private static Instant requireInstant(Map<String, Object> map, String field) throws PersistenceException {
        String raw = requireString(map, field);
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException ex) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid timestamp in '" + field + "'.", ex);
        }
    }

    private static Instant optionalInstant(Map<String, Object> map, String field) throws PersistenceException {
        String raw = optionalString(map, field);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException ex) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid timestamp in '" + field + "'.", ex);
        }
    }

    private static LocalDate requireLocalDate(Map<String, Object> map, String field) throws PersistenceException {
        String raw = requireString(map, field);
        try {
            return LocalDate.parse(raw);
        } catch (DateTimeParseException ex) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid date in '" + field + "'.", ex);
        }
    }

    private static LocalDate optionalLocalDate(Map<String, Object> map, String field) throws PersistenceException {
        String raw = optionalString(map, field);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw);
        } catch (DateTimeParseException ex) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid date in '" + field + "'.", ex);
        }
    }

    private static BigDecimal requireMoney(Map<String, Object> map, String field) throws PersistenceException {
        String raw = requireString(map, field);
        try {
            return new BigDecimal(raw);
        } catch (NumberFormatException ex) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid monetary value in '" + field + "'.", ex);
        }
    }

    private static <E extends Enum<E>> E requireEnum(Map<String, Object> map, String field, Class<E> enumType)
            throws PersistenceException {
        String raw = requireString(map, field);
        try {
            return Enum.valueOf(enumType, raw);
        } catch (IllegalArgumentException ex) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid enum value in '" + field + "'.", ex);
        }
    }
}
