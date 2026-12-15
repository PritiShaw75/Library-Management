package com.library.web;

import com.library.exception.ErrorCode;
import com.library.exception.LibraryException;
import com.library.exception.PersistenceException;
import com.library.exception.ValidationException;
import com.library.model.AuditEvent;
import com.library.model.Book;
import com.library.model.BookAvailabilityFilter;
import com.library.model.BookSearchCriteria;
import com.library.model.LibrarySummary;
import com.library.model.LoanRecord;
import com.library.model.StaffRole;
import com.library.model.StaffUser;
import com.library.model.Student;
import com.library.model.StudentStatus;
import com.library.security.InputSanitizer;
import com.library.security.PasswordHasher;
import com.library.security.SecurityContext;
import com.library.service.LibrarySystemFacade;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Embedded HTTP server exposing the Amazon-style Bookstore & Library Portal and secure REST API.
 */
public final class LibraryWebServer {
    private static final Map<String, StaticAsset> STATIC_ROUTES = Map.of(
            "/", new StaticAsset("web/index.html", "text/html; charset=UTF-8"),
            "/index.html", new StaticAsset("web/index.html", "text/html; charset=UTF-8"),
            "/styles.css", new StaticAsset("web/styles.css", "text/css; charset=UTF-8"),
            "/app.js", new StaticAsset("web/app.js", "application/javascript; charset=UTF-8"),
            "/favicon.svg", new StaticAsset("web/favicon.svg", "image/svg+xml"),
            "/favicon.ico", new StaticAsset("web/favicon.svg", "image/svg+xml"));

    private final LibrarySystemFacade system;
    private final WebSessionManager sessionManager;
    private final int configuredPort;
    private HttpServer server;
    private ExecutorService executor;

    public LibraryWebServer(LibrarySystemFacade system, int port) {
        this.system = Objects.requireNonNull(system, "system must not be null");
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 0 and 65535.");
        }
        this.configuredPort = port;
        this.sessionManager = new WebSessionManager(system.getConfig().getSessionTimeout(), system.getClock());
    }

    public void start() throws IOException, PersistenceException {
        system.initialize();
        InetSocketAddress bindAddr = new InetSocketAddress(InetAddress.getLoopbackAddress(), configuredPort);
        server = HttpServer.create(bindAddr, 64);
        executor = Executors.newFixedThreadPool(16);
        server.setExecutor(executor);
        server.createContext("/api/", this::handleApi);
        server.createContext("/", this::handleStatic);
        server.start();
    }

    public void stop() {
        sessionManager.invalidateAll();
        if (server != null) {
            server.stop(1);
            server = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    public int getPort() {
        if (server == null) {
            return configuredPort;
        }
        return server.getAddress().getPort();
    }

    public String getBaseUrl() {
        return "http://127.0.0.1:" + getPort();
    }

    private void handleStatic(HttpExchange exchange) throws IOException {
        try {
            if (!isAllowedLocalOriginAndHost(exchange, false)) {
                HttpUtils.sendError(exchange, 403, ErrorCode.AUTHORIZATION_DENIED.name(),
                        "Host or Origin header is not permitted.");
                return;
            }
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                HttpUtils.sendError(exchange, 405, "METHOD_NOT_ALLOWED", "Only GET is allowed for static assets.");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            StaticAsset asset = STATIC_ROUTES.get(path);
            if (asset == null) {
                HttpUtils.sendBytes(exchange, 404, "text/plain; charset=UTF-8",
                        "Not Found".getBytes(StandardCharsets.UTF_8), false);
                return;
            }
            byte[] content = loadAssetBytes(asset.resourcePath);
            if (content == null) {
                HttpUtils.sendBytes(exchange, 404, "text/plain; charset=UTF-8",
                        "Static resource missing".getBytes(StandardCharsets.UTF_8), false);
                return;
            }
            HttpUtils.sendBytes(exchange, 200, asset.contentType, content, false);
        } catch (Exception ex) {
            HttpUtils.sendBytes(exchange, 500, "text/plain; charset=UTF-8",
                    "Internal Server Error".getBytes(StandardCharsets.UTF_8), false);
        }
    }

    private byte[] loadAssetBytes(String resourcePath) throws IOException {
        try (InputStream stream = LibraryWebServer.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (stream != null) {
                return stream.readAllBytes();
            }
        }
        // Fallback when running directly from source tree during development
        Path devPath = Path.of("src", "main", "resources").resolve(resourcePath).normalize();
        if (Files.exists(devPath) && Files.isRegularFile(devPath)) {
            return Files.readAllBytes(devPath);
        }
        return null;
    }

    private void handleApi(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod().toUpperCase(Locale.ROOT);
        String path = exchange.getRequestURI().getPath();
        Map<String, String> query = HttpUtils.parseQueryParams(exchange.getRequestURI().getRawQuery());

        try {
            if (!isAllowedLocalOriginAndHost(exchange, true)) {
                HttpUtils.sendError(exchange, 403, ErrorCode.AUTHORIZATION_DENIED.name(),
                        "Host or Origin header is not permitted.");
                return;
            }
            if ("GET".equals(method) && "/api/health".equals(path)) {
                Map<String, Object> res = new LinkedHashMap<>();
                res.put("ok", true);
                res.put("needsSetup", system.auth().needsInitialSetup());
                HttpUtils.sendJson(exchange, 200, res);
                return;
            }

            if ("POST".equals(method) && "/api/auth/bootstrap".equals(path)) {
                rejectCrossSite(exchange);
                handleBootstrap(exchange);
                return;
            }
            if ("POST".equals(method) && "/api/auth/login".equals(path)) {
                rejectCrossSite(exchange);
                handleLogin(exchange);
                return;
            }
            if ("POST".equals(method) && "/api/auth/request-recovery".equals(path)) {
                rejectCrossSite(exchange);
                handleRequestRecovery(exchange);
                return;
            }
            if ("POST".equals(method) && "/api/auth/reset-password".equals(path)) {
                rejectCrossSite(exchange);
                handleResetPassword(exchange);
                return;
            }
            if ("POST".equals(method) && "/api/auth/request-registration-code".equals(path)) {
                rejectCrossSite(exchange);
                handleRequestRegistrationCode(exchange);
                return;
            }
            if ("POST".equals(method) && "/api/auth/register".equals(path)) {
                rejectCrossSite(exchange);
                handleRegisterWithAuth(exchange);
                return;
            }
            if ("POST".equals(method) && "/api/auth/logout".equals(path)) {
                String sessionId = HttpUtils.extractCookie(exchange, WebSessionManager.SESSION_COOKIE_NAME);
                sessionManager.invalidateSession(sessionId);
                HttpUtils.clearSessionCookie(exchange);
                HttpUtils.sendJson(exchange, 200, Map.of("ok", true));
                return;
            }

            // All remaining endpoints require an authenticated session
            String sessionId = HttpUtils.extractCookie(exchange, WebSessionManager.SESSION_COOKIE_NAME);
            Optional<WebSessionManager.SessionEntry> sessionOpt = sessionManager.findValidSession(sessionId);
            if (sessionOpt.isEmpty()) {
                HttpUtils.clearSessionCookie(exchange);
                HttpUtils.sendError(exchange, 401, ErrorCode.AUTHORIZATION_DENIED.name(),
                        "Authentication required or session expired.");
                return;
            }
            WebSessionManager.SessionEntry session = sessionOpt.get();

            // CSRF protection on all state-changing routes
            if (!"GET".equals(method)) {
                String csrfHeader = exchange.getRequestHeaders().getFirst("X-CSRF-Token");
                if (!session.matchesCsrf(csrfHeader)) {
                    HttpUtils.sendError(exchange, 403, ErrorCode.AUTHORIZATION_DENIED.name(),
                            "Invalid or missing CSRF token.");
                    return;
                }
            }

            SecurityContext ctx = session.getSecurityContext();
            routeAuthenticatedApi(exchange, method, path, query, session, ctx);
        } catch (HttpUtils.PayloadTooLargeException ex) {
            HttpUtils.sendError(exchange, 413, "PAYLOAD_TOO_LARGE", "Request body exceeds 64 KB limit.");
        } catch (LibraryException ex) {
            HttpUtils.sendLibraryException(exchange, ex);
        } catch (Exception ex) {
            HttpUtils.sendError(exchange, 500, "INTERNAL_ERROR", "Unexpected server error occurred.");
        }
    }

    private void routeAuthenticatedApi(
            HttpExchange exchange,
            String method,
            String path,
            Map<String, String> query,
            WebSessionManager.SessionEntry session,
            SecurityContext ctx) throws IOException, LibraryException, HttpUtils.PayloadTooLargeException {

        if ("GET".equals(method) && "/api/auth/me".equals(path)) {
            HttpUtils.sendJson(exchange, 200, buildAuthPayload(ctx, session.getCsrfToken()));
            return;
        }
        if ("POST".equals(method) && "/api/auth/change-password".equals(path)) {
            Map<String, Object> body = HttpUtils.readJsonObject(exchange);
            char[] current = HttpUtils.requireJsonString(body, "currentPassword").toCharArray();
            char[] next = HttpUtils.requireJsonString(body, "newPassword").toCharArray();
            try {
                system.auth().changeOwnPassword(ctx, current, next);
            } finally {
                PasswordHasher.wipe(current);
                PasswordHasher.wipe(next);
            }
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true));
            return;
        }

        if ("GET".equals(method) && "/api/summary".equals(path)) {
            LibrarySummary summary = system.reports().getLibrarySummary(ctx);
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "summary", summaryToMap(summary)));
            return;
        }

        // Books routes
        if ("GET".equals(method) && "/api/books".equals(path)) {
            String keyword = query.getOrDefault("q", "");
            String category = query.getOrDefault("category", "");
            String avail = query.getOrDefault("availability", "ALL").toUpperCase(Locale.ROOT);
            BookAvailabilityFilter filter = switch (avail) {
                case "AVAILABLE_ONLY" -> BookAvailabilityFilter.AVAILABLE_ONLY;
                case "OUT_OF_STOCK_ONLY" -> BookAvailabilityFilter.OUT_OF_STOCK_ONLY;
                default -> BookAvailabilityFilter.ALL;
            };
            List<Book> matches = system.books().searchBooks(ctx, new BookSearchCriteria(keyword, category, filter));
            List<Book> allBooks = system.books().getAllBooks(ctx);
            Set<String> categories = new LinkedHashSet<>();
            for (Book b : allBooks) {
                categories.add(b.getCategory());
            }
            List<Map<String, Object>> serialized = new ArrayList<>(matches.size());
            for (Book b : matches) {
                serialized.add(bookToMap(b));
            }
            HttpUtils.sendJson(exchange, 200, Map.of(
                    "ok", true,
                    "books", serialized,
                    "categories", new ArrayList<>(categories)));
            return;
        }
        if ("POST".equals(method) && "/api/books".equals(path)) {
            Map<String, Object> body = HttpUtils.readJsonObject(exchange);
            Book created = system.books().addBook(
                    ctx,
                    HttpUtils.requireJsonString(body, "bookId"),
                    HttpUtils.requireJsonString(body, "isbn"),
                    HttpUtils.requireJsonString(body, "title"),
                    HttpUtils.requireJsonString(body, "author"),
                    HttpUtils.requireJsonString(body, "category"),
                    HttpUtils.requireJsonInt(body, "publicationYear"),
                    HttpUtils.requireJsonInt(body, "totalCopies"));
            HttpUtils.sendJson(exchange, 201, Map.of("ok", true, "book", bookToMap(created)));
            return;
        }
        if (path.startsWith("/api/books/")) {
            String remainder = path.substring("/api/books/".length());
            if ("PUT".equals(method) && !remainder.contains("/")) {
                String bookId = HttpUtils.urlDecode(remainder);
                Map<String, Object> body = HttpUtils.readJsonObject(exchange);
                Book updated = system.books().updateBookDetails(
                        ctx,
                        bookId,
                        HttpUtils.requireJsonString(body, "title"),
                        HttpUtils.requireJsonString(body, "author"),
                        HttpUtils.requireJsonString(body, "category"),
                        HttpUtils.requireJsonInt(body, "publicationYear"));
                HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "book", bookToMap(updated)));
                return;
            }
            if ("DELETE".equals(method) && !remainder.contains("/")) {
                String bookId = HttpUtils.urlDecode(remainder);
                system.books().removeBook(ctx, bookId);
                HttpUtils.sendJson(exchange, 200, Map.of("ok", true));
                return;
            }
            if ("POST".equals(method) && remainder.endsWith("/copies")) {
                String bookId = HttpUtils.urlDecode(remainder.substring(0, remainder.length() - "/copies".length()));
                Map<String, Object> body = HttpUtils.readJsonObject(exchange);
                int delta = HttpUtils.requireJsonInt(body, "delta");
                Book updated = delta >= 0
                        ? system.books().addBookCopies(ctx, bookId, delta)
                        : system.books().removeBookCopies(ctx, bookId, Math.abs(delta));
                HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "book", bookToMap(updated)));
                return;
            }
        }

        // Students routes
        if ("GET".equals(method) && "/api/students".equals(path)) {
            String keyword = query.getOrDefault("q", "");
            List<Student> list = keyword.isBlank()
                    ? system.students().getAllStudents(ctx)
                    : system.students().searchStudents(ctx, keyword);
            List<LoanRecord> activeLoans = system.circulation().getActiveLoans(ctx);
            List<Map<String, Object>> serialized = new ArrayList<>(list.size());
            for (Student s : list) {
                long activeCount = activeLoans.stream()
                        .filter(l -> l.getStudentId().equalsIgnoreCase(s.getId()))
                        .count();
                serialized.add(studentToMap(s, (int) activeCount));
            }
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "students", serialized));
            return;
        }
        if ("POST".equals(method) && "/api/students".equals(path)) {
            Map<String, Object> body = HttpUtils.readJsonObject(exchange);
            int defaultLimit = system.getConfig().getDefaultStudentBorrowLimit();
            int limit = body.containsKey("maxBorrowLimit")
                    ? HttpUtils.requireJsonInt(body, "maxBorrowLimit")
                    : defaultLimit;
            Student created = system.students().registerStudent(
                    ctx,
                    HttpUtils.requireJsonString(body, "studentId"),
                    HttpUtils.requireJsonString(body, "fullName"),
                    HttpUtils.requireJsonString(body, "email"),
                    HttpUtils.requireJsonString(body, "phone"),
                    HttpUtils.requireJsonString(body, "department"),
                    HttpUtils.requireJsonInt(body, "enrollmentYear"),
                    limit);
            HttpUtils.sendJson(exchange, 201, Map.of("ok", true, "student", studentToMap(created, 0)));
            return;
        }
        if (path.startsWith("/api/students/")) {
            String remainder = path.substring("/api/students/".length());
            if ("GET".equals(method) && !remainder.contains("/")) {
                String studentId = HttpUtils.urlDecode(remainder);
                Student s = system.students().getStudentById(ctx, studentId);
                List<LoanRecord> history = system.circulation().getLoansForStudent(ctx, studentId);
                int activeCount = (int) history.stream()
                        .filter(l -> l.getStatus() == com.library.model.LoanStatus.ISSUED)
                        .count();
                List<Map<String, Object>> loansJson = serializeLoansEnriched(ctx, history);
                HttpUtils.sendJson(exchange, 200, Map.of(
                        "ok", true,
                        "student", studentToMap(s, activeCount),
                        "loans", loansJson));
                return;
            }
            if ("PUT".equals(method) && !remainder.contains("/")) {
                String studentId = HttpUtils.urlDecode(remainder);
                Map<String, Object> body = HttpUtils.readJsonObject(exchange);
                Student updated = system.students().updateStudentDetails(
                        ctx,
                        studentId,
                        HttpUtils.requireJsonString(body, "fullName"),
                        HttpUtils.requireJsonString(body, "email"),
                        HttpUtils.requireJsonString(body, "phone"),
                        HttpUtils.requireJsonString(body, "department"),
                        HttpUtils.requireJsonInt(body, "enrollmentYear"),
                        HttpUtils.requireJsonInt(body, "maxBorrowLimit"));
                HttpUtils.sendJson(exchange, 200, Map.of(
                        "ok", true, "student", studentToMap(updated, countActiveLoans(ctx, updated.getId()))));
                return;
            }
            if ("DELETE".equals(method) && !remainder.contains("/")) {
                String studentId = HttpUtils.urlDecode(remainder);
                system.students().removeStudent(ctx, studentId);
                HttpUtils.sendJson(exchange, 200, Map.of("ok", true));
                return;
            }
            if ("POST".equals(method) && remainder.endsWith("/status")) {
                String studentId = HttpUtils.urlDecode(remainder.substring(0, remainder.length() - "/status".length()));
                Map<String, Object> body = HttpUtils.readJsonObject(exchange);
                String statusRaw = HttpUtils.requireJsonString(body, "status").trim().toUpperCase(Locale.ROOT);
                StudentStatus newStatus;
                try {
                    newStatus = StudentStatus.valueOf(statusRaw);
                } catch (IllegalArgumentException ex) {
                    throw new ValidationException("Invalid student status: " + statusRaw);
                }
                Student updated = system.students().changeStudentStatus(ctx, studentId, newStatus);
                HttpUtils.sendJson(exchange, 200, Map.of(
                        "ok", true, "student", studentToMap(updated, countActiveLoans(ctx, updated.getId()))));
                return;
            }
            if ("POST".equals(method) && remainder.endsWith("/pay-fine")) {
                String studentId = HttpUtils.urlDecode(remainder.substring(0, remainder.length() - "/pay-fine".length()));
                Map<String, Object> body = HttpUtils.readJsonObject(exchange);
                String amountRaw = HttpUtils.requireJsonString(body, "amount");
                BigDecimal amount;
                try {
                    amount = new BigDecimal(amountRaw.trim());
                } catch (NumberFormatException ex) {
                    throw new ValidationException("Invalid payment amount.");
                }
                Student updated = system.students().payFine(ctx, studentId, amount);
                HttpUtils.sendJson(exchange, 200, Map.of(
                        "ok", true, "student", studentToMap(updated, countActiveLoans(ctx, updated.getId()))));
                return;
            }
        }

        // Circulation routes
        if ("GET".equals(method) && "/api/loans".equals(path)) {
            String filter = query.getOrDefault("filter", "active").toLowerCase(Locale.ROOT);
            String studentId = query.getOrDefault("studentId", "");
            List<LoanRecord> list;
            if (!studentId.isBlank()) {
                list = system.circulation().getLoansForStudent(ctx, studentId);
            } else if ("overdue".equals(filter)) {
                list = system.circulation().getOverdueLoans(ctx);
            } else if ("all".equals(filter)) {
                list = system.circulation().getAllLoans(ctx);
            } else {
                list = system.circulation().getActiveLoans(ctx);
            }
            List<Map<String, Object>> serialized = serializeLoansEnriched(ctx, list);
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "loans", serialized));
            return;
        }
        if ("POST".equals(method) && "/api/loans/issue".equals(path)) {
            Map<String, Object> body = HttpUtils.readJsonObject(exchange);
            LoanRecord issued = system.circulation().issueBook(
                    ctx,
                    HttpUtils.requireJsonString(body, "studentId"),
                    HttpUtils.requireJsonString(body, "bookId"));
            HttpUtils.sendJson(exchange, 201, Map.of("ok", true, "loan", loanToMap(issued)));
            return;
        }
        if ("POST".equals(method) && "/api/loans/return".equals(path)) {
            Map<String, Object> body = HttpUtils.readJsonObject(exchange);
            String loanId = HttpUtils.optionalJsonString(body, "loanId");
            LoanRecord returned;
            if (!loanId.isBlank()) {
                returned = system.circulation().returnBookByLoanId(ctx, loanId);
            } else {
                returned = system.circulation().returnBookByStudentAndBook(
                        ctx,
                        HttpUtils.requireJsonString(body, "studentId"),
                        HttpUtils.requireJsonString(body, "bookId"));
            }
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "loan", loanToMap(returned)));
            return;
        }
        if ("POST".equals(method) && path.startsWith("/api/loans/") && path.endsWith("/renew")) {
            String loanId = HttpUtils.urlDecode(path.substring(
                    "/api/loans/".length(), path.length() - "/renew".length()));
            LoanRecord renewed = system.circulation().renewLoan(ctx, loanId);
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "loan", loanToMap(renewed)));
            return;
        }

        // Reports, Audit, Staff & Admin routes
        if ("GET".equals(method) && "/api/audit".equals(path)) {
            int limit = 50;
            if (query.containsKey("limit") && !query.get("limit").isBlank()) {
                try {
                    limit = Integer.parseInt(query.get("limit"));
                } catch (NumberFormatException ex) {
                    throw new ValidationException("Invalid limit query parameter.");
                }
            }
            List<AuditEvent> events = system.reports().getRecentAuditEvents(ctx, limit);
            List<Map<String, Object>> serialized = new ArrayList<>(events.size());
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
                serialized.add(row);
            }
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "events", serialized));
            return;
        }
        if ("GET".equals(method) && "/api/export/catalog.csv".equals(path)) {
            Path exported = system.reports().exportCatalogCsv(ctx, "catalog_web_export.csv");
            byte[] csvBytes = Files.readAllBytes(exported);
            exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"catalog.csv\"");
            HttpUtils.sendBytes(exchange, 200, "text/csv; charset=UTF-8", csvBytes, true);
            return;
        }
        if ("GET".equals(method) && "/api/export/loans.csv".equals(path)) {
            Path exported = system.reports().exportLoansCsv(ctx, "loans_web_export.csv");
            byte[] csvBytes = Files.readAllBytes(exported);
            exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"loans.csv\"");
            HttpUtils.sendBytes(exchange, 200, "text/csv; charset=UTF-8", csvBytes, true);
            return;
        }
        if ("GET".equals(method) && "/api/staff".equals(path)) {
            List<StaffUser> staff = system.auth().listStaffUsers(ctx);
            List<Map<String, Object>> serialized = new ArrayList<>(staff.size());
            for (StaffUser u : staff) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", u.getId());
                row.put("username", u.getUsername());
                row.put("fullName", u.getFullName());
                row.put("email", u.getEmail());
                row.put("phone", u.getPhone());
                row.put("role", u.getStaffRole().name());
                row.put("active", u.isActive());
                serialized.add(row);
            }
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "staff", serialized));
            return;
        }
        if ("POST".equals(method) && "/api/staff".equals(path)) {
            Map<String, Object> body = HttpUtils.readJsonObject(exchange);
            String roleRaw = HttpUtils.requireJsonString(body, "role").trim().toUpperCase(Locale.ROOT);
            StaffRole role;
            try {
                role = StaffRole.valueOf(roleRaw);
            } catch (IllegalArgumentException ex) {
                throw new ValidationException("Invalid staff role: " + roleRaw);
            }
            char[] password = HttpUtils.requireJsonString(body, "password").toCharArray();
            StaffUser created;
            try {
                created = system.auth().createStaffAccount(
                        ctx,
                        HttpUtils.requireJsonString(body, "username"),
                        HttpUtils.requireJsonString(body, "fullName"),
                        HttpUtils.requireJsonString(body, "email"),
                        HttpUtils.requireJsonString(body, "phone"),
                        role,
                        password);
            } finally {
                PasswordHasher.wipe(password);
            }
            HttpUtils.sendJson(exchange, 201, Map.of(
                    "ok", true,
                    "username", created.getUsername(),
                    "role", created.getStaffRole().name()));
            return;
        }
        if ("POST".equals(method) && path.startsWith("/api/staff/") && path.endsWith("/status")) {
            String username = HttpUtils.urlDecode(path.substring(
                    "/api/staff/".length(), path.length() - "/status".length()));
            Map<String, Object> body = HttpUtils.readJsonObject(exchange);
            boolean active = HttpUtils.optionalJsonBoolean(body, "active", true);
            system.auth().setStaffActive(ctx, username, active);
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true));
            return;
        }
        if ("POST".equals(method) && "/api/admin/seed".equals(path)) {
            int added = system.seedSampleCatalogAndStudents(ctx);
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "added", added));
            return;
        }
        if ("POST".equals(method) && "/api/admin/verify-integrity".equals(path)) {
            system.reports().verifyIntegrity(ctx);
            HttpUtils.sendJson(exchange, 200, Map.of("ok", true, "verifiedAt", Instant.now(system.getClock()).toString()));
            return;
        }

        HttpUtils.sendError(exchange, 404, ErrorCode.ENTITY_NOT_FOUND.name(), "API endpoint not found.");
    }

    private void handleRequestRecovery(HttpExchange exchange)
            throws IOException, LibraryException, HttpUtils.PayloadTooLargeException {
        Map<String, Object> body = HttpUtils.readJsonObject(exchange);
        String username = HttpUtils.requireJsonString(body, "username");
        system.auth().requestPasswordRecovery(username);
        HttpUtils.sendJson(exchange, 200, Map.of(
                "ok", true,
                "message", "If the account is active, a one-time recovery code was generated in the server terminal and data/recovery-code.txt (valid 10 minutes)."));
    }

    private void handleResetPassword(HttpExchange exchange)
            throws IOException, LibraryException, HttpUtils.PayloadTooLargeException {
        Map<String, Object> body = HttpUtils.readJsonObject(exchange);
        String username = HttpUtils.requireJsonString(body, "username");
        String recoveryCode = HttpUtils.requireJsonString(body, "recoveryCode");
        char[] newPassword = HttpUtils.requireJsonString(body, "newPassword").toCharArray();
        try {
            system.auth().resetPasswordWithRecoveryCode(username, recoveryCode, newPassword);
            HttpUtils.sendJson(exchange, 200, Map.of(
                    "ok", true,
                    "message", "Password reset successfully. Sign in with your new password."));
        } finally {
            PasswordHasher.wipe(newPassword);
        }
    }

    private void handleRequestRegistrationCode(HttpExchange exchange)
            throws IOException, LibraryException, HttpUtils.PayloadTooLargeException {
        HttpUtils.readJsonObject(exchange);
        system.auth().requestRegistrationCode();
        HttpUtils.sendJson(exchange, 200, Map.of(
                "ok", true,
                "message", "One-time registration authorization code generated in the server terminal and data/recovery-code.txt (valid 10 minutes)."));
    }

    private void handleRegisterWithAuth(HttpExchange exchange)
            throws IOException, LibraryException, HttpUtils.PayloadTooLargeException {
        Map<String, Object> body = HttpUtils.readJsonObject(exchange);
        String authMode = HttpUtils.optionalJsonString(body, "authMode").trim().toLowerCase(Locale.ROOT);
        if (authMode.isEmpty()) {
            authMode = "code";
        }
        String username = HttpUtils.requireJsonString(body, "username");
        String fullName = HttpUtils.requireJsonString(body, "fullName");
        String email = HttpUtils.requireJsonString(body, "email");
        String phone = HttpUtils.requireJsonString(body, "phone");
        String roleRaw = HttpUtils.requireJsonString(body, "role").trim().toUpperCase(Locale.ROOT);
        StaffRole role;
        try {
            role = StaffRole.valueOf(roleRaw);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("Invalid staff role: " + roleRaw);
        }
        char[] password = HttpUtils.requireJsonString(body, "password").toCharArray();
        char[] loginCopy = Arrays.copyOf(password, password.length);
        char[] adminPassword = null;

        try {
            StaffUser created;
            if ("admin".equals(authMode)) {
                String adminUsername = HttpUtils.requireJsonString(body, "adminUsername");
                adminPassword = HttpUtils.requireJsonString(body, "adminPassword").toCharArray();
                created = system.auth().registerStaffWithAdminApproval(
                        adminUsername, adminPassword, username, fullName, email, phone, role, password);
            } else if ("code".equals(authMode)) {
                String authorizationCode = HttpUtils.requireJsonString(body, "authorizationCode");
                created = system.auth().registerStaffWithLocalCode(
                        authorizationCode, username, fullName, email, phone, role, password);
            } else {
                throw new ValidationException("Unsupported authorization mode: " + authMode);
            }

            SecurityContext ctx = system.auth().login(created.getUsername(), loginCopy);
            WebSessionManager.SessionEntry session = sessionManager.createSession(ctx);
            HttpUtils.setSessionCookie(exchange, session.getSessionId(),
                    (int) system.getConfig().getSessionTimeout().toSeconds());
            HttpUtils.sendJson(exchange, 201, buildAuthPayload(ctx, session.getCsrfToken()));
        } finally {
            PasswordHasher.wipe(password);
            PasswordHasher.wipe(loginCopy);
            PasswordHasher.wipe(adminPassword);
        }
    }

    private boolean isAllowedLocalOriginAndHost(HttpExchange exchange, boolean checkOrigin) {
        int port = getPort();
        String hostHeader = exchange.getRequestHeaders().getFirst("Host");
        if (hostHeader != null && !hostHeader.isBlank()) {
            String normalizedHost = hostHeader.trim().toLowerCase(Locale.ROOT);
            boolean hostAllowed = normalizedHost.equals("127.0.0.1:" + port)
                    || normalizedHost.equals("localhost:" + port)
                    || normalizedHost.equals("[::1]:" + port)
                    || normalizedHost.equals("127.0.0.1")
                    || normalizedHost.equals("localhost");
            if (!hostAllowed) {
                return false;
            }
        }
        if (checkOrigin) {
            String origin = exchange.getRequestHeaders().getFirst("Origin");
            if (origin != null && !origin.isBlank()) {
                String normalizedOrigin = origin.trim().toLowerCase(Locale.ROOT);
                boolean originAllowed = normalizedOrigin.equals("http://127.0.0.1:" + port)
                        || normalizedOrigin.equals("http://localhost:" + port);
                if (!originAllowed) {
                    return false;
                }
            }
        }
        return true;
    }

    private int countActiveLoans(SecurityContext ctx, String studentId) throws LibraryException {
        int count = 0;
        for (LoanRecord l : system.circulation().getActiveLoans(ctx)) {
            if (l.getStudentId().equalsIgnoreCase(studentId)) {
                count++;
            }
        }
        return count;
    }

    private static void rejectCrossSite(HttpExchange exchange) throws com.library.exception.AuthorizationException {
        String fetchSite = exchange.getRequestHeaders().getFirst("Sec-Fetch-Site");
        if (fetchSite != null && "cross-site".equalsIgnoreCase(fetchSite.trim())) {
            throw new com.library.exception.AuthorizationException("Cross-site authentication requests are denied.");
        }
    }

    private void handleBootstrap(HttpExchange exchange)
            throws IOException, LibraryException, HttpUtils.PayloadTooLargeException {
        Map<String, Object> body = HttpUtils.readJsonObject(exchange);
        String username = HttpUtils.requireJsonString(body, "username");
        String fullName = HttpUtils.requireJsonString(body, "fullName");
        String email = HttpUtils.requireJsonString(body, "email");
        String phone = HttpUtils.requireJsonString(body, "phone");
        char[] password = HttpUtils.requireJsonString(body, "password").toCharArray();
        char[] loginCopy = Arrays.copyOf(password, password.length);
        boolean seedSample = HttpUtils.optionalJsonBoolean(body, "seedSampleData", true);

        try {
            system.auth().bootstrapInitialAdmin(username, fullName, email, phone, password);
            SecurityContext ctx = system.auth().login(username, loginCopy);
            if (seedSample) {
                system.seedSampleCatalogAndStudents(ctx);
            }
            WebSessionManager.SessionEntry session = sessionManager.createSession(ctx);
            HttpUtils.setSessionCookie(exchange, session.getSessionId(),
                    (int) system.getConfig().getSessionTimeout().toSeconds());
            HttpUtils.sendJson(exchange, 201, buildAuthPayload(ctx, session.getCsrfToken()));
        } finally {
            PasswordHasher.wipe(password);
            PasswordHasher.wipe(loginCopy);
        }
    }

    private void handleLogin(HttpExchange exchange)
            throws IOException, LibraryException, HttpUtils.PayloadTooLargeException {
        Map<String, Object> body = HttpUtils.readJsonObject(exchange);
        String username = HttpUtils.requireJsonString(body, "username");
        char[] password = HttpUtils.requireJsonString(body, "password").toCharArray();
        try {
            SecurityContext ctx = system.auth().login(username, password);
            WebSessionManager.SessionEntry session = sessionManager.createSession(ctx);
            HttpUtils.setSessionCookie(exchange, session.getSessionId(),
                    (int) system.getConfig().getSessionTimeout().toSeconds());
            HttpUtils.sendJson(exchange, 200, buildAuthPayload(ctx, session.getCsrfToken()));
        } finally {
            PasswordHasher.wipe(password);
        }
    }

    private static Map<String, Object> buildAuthPayload(SecurityContext ctx, String csrfToken) {
        Map<String, Object> permissions = new LinkedHashMap<>();
        permissions.put("manageStaff", ctx.getRole().canManageStaff());
        permissions.put("manageCatalogAndStudents", ctx.getRole().canManageCatalogAndStudents());
        permissions.put("circulateBooks", ctx.getRole().canCirculateBooks());
        permissions.put("viewAuditAndExport", ctx.getRole().canViewAuditAndExport());

        Map<String, Object> user = new LinkedHashMap<>();
        user.put("staffId", ctx.getStaffId());
        user.put("username", ctx.getUsername());
        user.put("fullName", ctx.getFullName());
        user.put("role", ctx.getRole().name());
        user.put("roleDisplayName", ctx.getRole().getDisplayName());
        user.put("permissions", permissions);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ok", true);
        payload.put("user", user);
        payload.put("csrfToken", csrfToken);
        return payload;
    }

    private static Map<String, Object> summaryToMap(LibrarySummary s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("totalTitles", s.getTotalTitles());
        map.put("availableTitles", s.getAvailableTitles());
        map.put("totalCopies", s.getTotalCopies());
        map.put("availableCopies", s.getAvailableCopies());
        map.put("issuedCopies", s.getIssuedCopies());
        map.put("totalStudents", s.getTotalStudents());
        map.put("activeStudents", s.getActiveStudents());
        map.put("activeLoans", s.getActiveLoans());
        map.put("overdueLoans", s.getOverdueLoans());
        return map;
    }

    private static Map<String, Object> bookToMap(Book b) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", b.getId());
        map.put("isbn", b.getIsbn());
        map.put("title", b.getTitle());
        map.put("author", b.getAuthor());
        map.put("category", b.getCategory());
        map.put("publicationYear", b.getPublicationYear());
        map.put("totalCopies", b.getTotalCopies());
        map.put("availableCopies", b.getAvailableCopies());
        map.put("issuedCopies", b.getIssuedCopies());
        map.put("borrowable", b.isBorrowable());
        return map;
    }

    private static Map<String, Object> studentToMap(Student s, int activeLoans) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", s.getId());
        map.put("fullName", s.getFullName());
        map.put("email", s.getEmail());
        map.put("phone", s.getPhone());
        map.put("department", s.getDepartment());
        map.put("enrollmentYear", s.getEnrollmentYear());
        map.put("status", s.getStatus().name());
        map.put("maxBorrowLimit", s.getMaxBorrowLimit());
        map.put("activeLoans", activeLoans);
        map.put("outstandingFine", s.getOutstandingFine().toPlainString());
        return map;
    }

    private List<Map<String, Object>> serializeLoansEnriched(SecurityContext ctx, List<LoanRecord> loans)
            throws LibraryException {
        Map<String, String> bookTitles = new LinkedHashMap<>();
        for (Book b : system.books().getAllBooks(ctx)) {
            bookTitles.put(b.getId(), b.getTitle());
        }
        Map<String, String> studentNames = new LinkedHashMap<>();
        for (Student s : system.students().getAllStudents(ctx)) {
            studentNames.put(s.getId(), s.getFullName());
        }
        List<Map<String, Object>> result = new ArrayList<>(loans.size());
        for (LoanRecord l : loans) {
            Map<String, Object> row = loanToMap(l);
            row.put("bookTitle", bookTitles.getOrDefault(l.getBookId(), "(Archived Book)"));
            row.put("studentName", studentNames.getOrDefault(l.getStudentId(), "(Removed Student)"));
            result.add(row);
        }
        return result;
    }

    private Map<String, Object> loanToMap(LoanRecord l) {
        java.time.LocalDate today = java.time.LocalDate.now(system.getClock());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("loanId", l.getLoanId());
        map.put("bookId", l.getBookId());
        map.put("studentId", l.getStudentId());
        map.put("issueDate", l.getIssueDate().toString());
        map.put("dueDate", l.getDueDate().toString());
        map.put("returnDate", l.getReturnDate() != null ? l.getReturnDate().toString() : null);
        map.put("status", l.getStatus().name());
        map.put("overdue", l.getStatus() == com.library.model.LoanStatus.ISSUED && l.isOverdue(today));
        map.put("overdueDays", l.calculateOverdueDays(today));
        map.put("renewalCount", l.getRenewalCount());
        map.put("fine", system.circulation().estimateCurrentFine(l).toPlainString());
        map.put("issuedBy", l.getIssuedBy());
        map.put("returnedBy", l.getReturnedBy());
        return map;
    }

    private static final class StaticAsset {
        final String resourcePath;
        final String contentType;

        private StaticAsset(String resourcePath, String contentType) {
            this.resourcePath = resourcePath;
            this.contentType = contentType;
        }
    }
}
