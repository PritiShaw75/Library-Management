package com.library.security;

import com.library.exception.ValidationException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Year;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Centralized input validation, normalization, and injection-prevention utilities.
 */
public final class InputSanitizer {
    private static final Pattern ID_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{1,31}$");
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9._-]{2,31}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[A-Za-z0-9+_.-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,24}$");
    private static final Pattern SAFE_FILENAME_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$");
    private static final Pattern ANSI_ESCAPE_PATTERN = Pattern.compile("\\u001B\\[[0-9;?]*[ -/]*[@-~]");
    private static final BigDecimal MAX_MONEY = new BigDecimal("1000000.00");

    private InputSanitizer() {
    }

    public static String requireCleanText(String raw, String fieldName, int maxLength) throws ValidationException {
        if (raw == null) {
            throw new ValidationException(fieldName + " is required.");
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new ValidationException(fieldName + " must not be blank.");
        }
        if (trimmed.length() > maxLength) {
            throw new ValidationException(fieldName + " must not exceed " + maxLength + " characters.");
        }
        if (containsControlOrEscape(trimmed)) {
            throw new ValidationException(fieldName + " contains disallowed control or escape characters.");
        }
        return collapseInternalWhitespace(trimmed);
    }

    public static String sanitizeOptionalText(String raw, String fieldName, int maxLength) throws ValidationException {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (trimmed.length() > maxLength) {
            throw new ValidationException(fieldName + " must not exceed " + maxLength + " characters.");
        }
        if (containsControlOrEscape(trimmed)) {
            throw new ValidationException(fieldName + " contains disallowed control or escape characters.");
        }
        return collapseInternalWhitespace(trimmed);
    }

    public static String validateId(String raw, String fieldName) throws ValidationException {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException(fieldName + " is required.");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!ID_PATTERN.matcher(normalized).matches()) {
            throw new ValidationException(
                    fieldName + " must be 2-32 alphanumeric characters (letters, digits, '-' or '_').");
        }
        return normalized;
    }

    public static String validateUsername(String raw) throws ValidationException {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException("Username is required.");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (!USERNAME_PATTERN.matcher(normalized).matches()) {
            throw new ValidationException(
                    "Username must be 3-32 characters starting with a letter/digit and using [a-z0-9._-].");
        }
        return normalized;
    }

    public static String validateEmail(String raw) throws ValidationException {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException("Email address is required.");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() > 150 || containsControlOrEscape(normalized)) {
            throw new ValidationException("Email address is invalid or exceeds 150 characters.");
        }
        if (normalized.contains("..") || normalized.startsWith(".") || normalized.contains(".@")
                || normalized.contains("@.") || !EMAIL_PATTERN.matcher(normalized).matches()) {
            throw new ValidationException("Email address format is invalid.");
        }
        return normalized;
    }

    public static String validatePhone(String raw) throws ValidationException {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException("Phone number is required.");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 25 || containsControlOrEscape(trimmed)) {
            throw new ValidationException("Phone number is invalid.");
        }
        StringBuilder compact = new StringBuilder();
        int digits = 0;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '+' && i == 0) {
                compact.append(c);
            } else if (Character.isDigit(c)) {
                compact.append(c);
                digits++;
            } else if (c == ' ' || c == '-' || c == '(' || c == ')') {
                // Allowed formatting separator
            } else {
                throw new ValidationException("Phone number contains invalid characters.");
            }
        }
        if (digits < 7 || digits > 15) {
            throw new ValidationException("Phone number must contain between 7 and 15 digits.");
        }
        return compact.toString();
    }

    public static String validateAndNormalizeIsbn(String raw) throws ValidationException {
        if (raw == null || raw.isBlank()) {
            throw new ValidationException("ISBN is required.");
        }
        String trimmed = raw.trim().toUpperCase(Locale.ROOT);
        if (trimmed.length() > 32 || containsControlOrEscape(trimmed)) {
            throw new ValidationException("ISBN is invalid.");
        }
        StringBuilder cleaned = new StringBuilder(13);
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '-' || c == ' ') {
                continue;
            }
            if ((c >= '0' && c <= '9') || c == 'X') {
                cleaned.append(c);
            } else {
                throw new ValidationException("ISBN contains invalid character: '" + sanitizeForLog(String.valueOf(c)) + "'.");
            }
        }
        String candidate = cleaned.toString();
        if (candidate.length() == 10 && isValidIsbn10(candidate)) {
            return candidate;
        }
        if (candidate.length() == 13 && isValidIsbn13(candidate)) {
            return candidate;
        }
        throw new ValidationException("ISBN must be a valid ISBN-10 or ISBN-13 with a valid check digit.");
    }

    public static boolean isValidIsbn10(String isbn10) {
        if (isbn10 == null || isbn10.length() != 10) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 10; i++) {
            char c = isbn10.charAt(i);
            int value;
            if (i == 9 && c == 'X') {
                value = 10;
            } else if (c >= '0' && c <= '9') {
                value = c - '0';
            } else {
                return false;
            }
            sum += (10 - i) * value;
        }
        return sum % 11 == 0;
    }

    public static boolean isValidIsbn13(String isbn13) {
        if (isbn13 == null || isbn13.length() != 13) {
            return false;
        }
        if (!isbn13.startsWith("978") && !isbn13.startsWith("979")) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 13; i++) {
            char c = isbn13.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            int digit = c - '0';
            sum += (i % 2 == 0) ? digit : digit * 3;
        }
        return sum % 10 == 0;
    }

    public static int validateIntRange(int value, String fieldName, int min, int max) throws ValidationException {
        if (value < min || value > max) {
            throw new ValidationException(fieldName + " must be between " + min + " and " + max + ".");
        }
        return value;
    }

    public static int validatePublicationYear(int year) throws ValidationException {
        int maxYear = Year.now().getValue() + 1;
        return validateIntRange(year, "Publication year", 1450, maxYear);
    }

    public static int validateEnrollmentYear(int year) throws ValidationException {
        int maxYear = Year.now().getValue() + 1;
        return validateIntRange(year, "Enrollment year", 1950, maxYear);
    }

    public static BigDecimal validateMoney(BigDecimal amount, String fieldName, boolean allowZero)
            throws ValidationException {
        if (amount == null) {
            throw new ValidationException(fieldName + " is required.");
        }
        BigDecimal scaled = amount.setScale(2, RoundingMode.HALF_UP);
        int cmpZero = scaled.compareTo(BigDecimal.ZERO);
        if (allowZero ? cmpZero < 0 : cmpZero <= 0) {
            throw new ValidationException(fieldName + (allowZero ? " must not be negative." : " must be positive."));
        }
        if (scaled.compareTo(MAX_MONEY) > 0) {
            throw new ValidationException(fieldName + " exceeds maximum allowed limit.");
        }
        return scaled;
    }

    public static Path resolveSafeExportPath(Path exportDir, String fileName) throws ValidationException {
        if (exportDir == null || fileName == null || fileName.isBlank()) {
            throw new ValidationException("Export file name is required.");
        }
        String trimmed = fileName.trim();
        if (trimmed.contains("..") || trimmed.contains("/") || trimmed.contains("\\") || trimmed.indexOf('\0') >= 0) {
            throw new ValidationException("Invalid export file name: path separators and traversal are not allowed.");
        }
        if (!SAFE_FILENAME_PATTERN.matcher(trimmed).matches()) {
            throw new ValidationException(
                    "Export file name must be 1-64 characters using only letters, digits, '.', '-', and '_'.");
        }
        if (!trimmed.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            trimmed = trimmed + ".csv";
        }
        Path normalizedBase = exportDir.toAbsolutePath().normalize();
        Path resolved = normalizedBase.resolve(trimmed).normalize();
        if (!resolved.startsWith(normalizedBase) || resolved.equals(normalizedBase)) {
            throw new ValidationException("Resolved export path escapes the designated export directory.");
        }
        return resolved;
    }

    /**
     * Neutralizes terminal ANSI escape codes and control characters for safe display and logging (CWE-117).
     */
    public static String sanitizeForLog(String value) {
        if (value == null) {
            return "";
        }
        String withoutAnsi = ANSI_ESCAPE_PATTERN.matcher(value).replaceAll("");
        StringBuilder sb = new StringBuilder(withoutAnsi.length());
        for (int i = 0; i < withoutAnsi.length(); i++) {
            char c = withoutAnsi.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t' || Character.isISOControl(c)) {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Escapes CSV fields and guards against spreadsheet formula injection (CWE-1236).
     */
    public static String sanitizeCsvCell(String value) {
        String safe = sanitizeForLog(value == null ? "" : value);
        if (!safe.isEmpty()) {
            String trimmedLeading = safe.stripLeading();
            if (!trimmedLeading.isEmpty()) {
                char first = trimmedLeading.charAt(0);
                if (first == '=' || first == '+' || first == '-' || first == '@') {
                    safe = "'" + safe;
                }
            }
        }
        boolean needsQuotes = safe.contains(",") || safe.contains("\"") || safe.contains("'");
        if (needsQuotes) {
            return "\"" + safe.replace("\"", "\"\"") + "\"";
        }
        return safe;
    }

    private static boolean containsControlOrEscape(String value) {
        if (ANSI_ESCAPE_PATTERN.matcher(value).find()) {
            return true;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c)) {
                return true;
            }
        }
        return false;
    }

    private static String collapseInternalWhitespace(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        boolean inSpace = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!inSpace) {
                    sb.append(' ');
                    inSpace = true;
                }
            } else {
                sb.append(c);
                inSpace = false;
            }
        }
        return sb.toString();
    }
}
