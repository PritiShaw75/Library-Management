package com.library.test;

import com.library.service.LibrarySystemFacade;
import com.library.util.JsonCodec;
import com.library.util.LibraryConfig;
import com.library.web.LibraryWebServer;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Live HTTP integration tests exercising LibraryWebServer, CSRF, HttpOnly cookies, RBAC, and workflows.
 */
public final class WebServerApiTest {
    public static void runAll() throws Exception {
        Path temp = TestHarness.createTempWorkspace("webserver");
        TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
        LibrarySystemFacade facade = new LibrarySystemFacade(LibraryConfig.defaultConfig(temp), clock);
        LibraryWebServer server = new LibraryWebServer(facade, 0);
        server.start();

        try {
            String baseUrl = server.getBaseUrl();
            CookieManager cookies = new CookieManager();
            HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

            // 1. Static files & security headers
            HttpResponse<String> indexResp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            Assert.assertEquals(200, indexResp.statusCode(), "GET / must return 200");
            Assert.assertTrue(indexResp.body().contains("Libra"), "HTML must render LibraBooks UI");
            Assert.assertEquals("DENY", indexResp.headers().firstValue("X-Frame-Options").orElse(""),
                    "X-Frame-Options must be DENY");
            Assert.assertTrue(indexResp.headers().firstValue("Content-Security-Policy").orElse("").contains("default-src 'self'"),
                    "CSP header must restrict to 'self'");

            HttpResponse<String> traversalResp = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/../../secrets.txt")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            Assert.assertEquals(404, traversalResp.statusCode(), "Unknown/traversal static path must return 404");

            // 2. Health & unauthenticated protection
            HttpResponse<String> healthResp = get(client, baseUrl + "/api/health");
            Assert.assertEquals(200, healthResp.statusCode(), "Health endpoint must return 200");
            Map<String, Object> healthJson = JsonCodec.parseObject(healthResp.body());
            Assert.assertEquals(Boolean.TRUE, healthJson.get("needsSetup"), "Initial setup flag must be true");

            HttpResponse<String> unauthBooks = get(client, baseUrl + "/api/books");
            Assert.assertEquals(401, unauthBooks.statusCode(), "Unauthenticated /api/books must return 401");

            // 3. First-time bootstrap sets HttpOnly cookie & returns CSRF token
            HttpResponse<String> bootResp = postJson(client, baseUrl + "/api/auth/bootstrap", Map.of(
                    "username", "admin",
                    "fullName", "Web Admin",
                    "email", "admin@uni.edu",
                    "phone", "+15551234567",
                    "password", "WebAdmin@2026!",
                    "seedSampleData", true), null);
            Assert.assertEquals(201, bootResp.statusCode(), "Bootstrap must return 201: " + bootResp.body());
            String setCookie = bootResp.headers().firstValue("Set-Cookie").orElse("");
            Assert.assertTrue(setCookie.contains("HttpOnly") && setCookie.contains("SameSite=Strict"),
                    "Session cookie must set HttpOnly and SameSite=Strict");
            String csrfToken = (String) JsonCodec.parseObject(bootResp.body()).get("csrfToken");
            Assert.assertNotNull(csrfToken, "CSRF token must be returned");

            // 4. Missing CSRF token on state-changing request must fail with 403
            HttpResponse<String> noCsrfResp = postJson(client, baseUrl + "/api/books", Map.of(
                    "bookId", "BK-3001",
                    "isbn", "9780201616224",
                    "title", "The Pragmatic Programmer",
                    "author", "Andrew Hunt",
                    "category", "Software",
                    "publicationYear", 1999,
                    "totalCopies", 2), null);
            Assert.assertEquals(403, noCsrfResp.statusCode(), "Missing CSRF token must return 403");

            // 5. Valid CSRF adds book, registers student, issues & returns loan
            HttpResponse<String> addBookResp = postJson(client, baseUrl + "/api/books", Map.of(
                    "bookId", "BK-3001",
                    "isbn", "9780201616224",
                    "title", "=DangerousFormulaTitle",
                    "author", "Andrew Hunt",
                    "category", "Software",
                    "publicationYear", 1999,
                    "totalCopies", 2), csrfToken);
            Assert.assertEquals(201, addBookResp.statusCode(), "Add book with CSRF must return 201: " + addBookResp.body());

            HttpResponse<String> searchResp = get(client, baseUrl + "/api/books?q=Effective&availability=AVAILABLE_ONLY");
            Assert.assertEquals(200, searchResp.statusCode(), "Search books must return 200");
            @SuppressWarnings("unchecked")
            List<Object> foundBooks = (List<Object>) JsonCodec.parseObject(searchResp.body()).get("books");
            Assert.assertEquals(1, foundBooks.size(), "Expected 1 search match for Effective");

            HttpResponse<String> regStudentResp = postJson(client, baseUrl + "/api/students", Map.of(
                    "studentId", "STU-3001",
                    "fullName", "Kavya Rao",
                    "email", "kavya@uni.edu",
                    "phone", "+919876543219",
                    "department", "CSE",
                    "enrollmentYear", 2025,
                    "maxBorrowLimit", 4), csrfToken);
            Assert.assertEquals(201, regStudentResp.statusCode(), "Register student must return 201");

            HttpResponse<String> issueResp = postJson(client, baseUrl + "/api/loans/issue", Map.of(
                    "studentId", "STU-3001",
                    "bookId", "BK-3001"), csrfToken);
            Assert.assertEquals(201, issueResp.statusCode(), "Issue book must return 201");
            @SuppressWarnings("unchecked")
            Map<String, Object> issuedLoan = (Map<String, Object>) JsonCodec.parseObject(issueResp.body()).get("loan");
            String loanId = (String) issuedLoan.get("loanId");

            HttpResponse<String> activeLoansResp = get(client, baseUrl + "/api/loans?filter=active");
            Assert.assertTrue(activeLoansResp.body().contains("Kavya Rao"), "Active loans must include studentName");

            HttpResponse<String> returnResp = postJson(client, baseUrl + "/api/loans/return", Map.of(
                    "loanId", loanId), csrfToken);
            Assert.assertEquals(200, returnResp.statusCode(), "Return book must return 200");

            // 6. CSV export neutralizes formula injection
            HttpResponse<String> csvResp = get(client, baseUrl + "/api/export/catalog.csv");
            Assert.assertEquals(200, csvResp.statusCode(), "Catalog CSV export must succeed");
            Assert.assertTrue(csvResp.body().contains("\"'=DangerousFormulaTitle\""),
                    "CSV export over HTTP must neutralize '=' formula prefix");

            // 7. RBAC enforcement over HTTP for ASSISTANT role
            HttpResponse<String> staffResp = postJson(client, baseUrl + "/api/staff", Map.of(
                    "username", "asst1",
                    "fullName", "Desk Assistant",
                    "email", "asst1@uni.edu",
                    "phone", "+15552223333",
                    "role", "ASSISTANT",
                    "password", "AsstPass@2026!"), csrfToken);
            Assert.assertEquals(201, staffResp.statusCode(), "Create assistant staff must return 201");

            HttpResponse<String> logoutResp = postJson(client, baseUrl + "/api/auth/logout", Map.of(), csrfToken);
            Assert.assertEquals(200, logoutResp.statusCode(), "Logout must succeed");
            Assert.assertEquals(401, get(client, baseUrl + "/api/auth/me").statusCode(),
                    "Session must be invalid after logout");

            HttpResponse<String> asstLogin = postJson(client, baseUrl + "/api/auth/login", Map.of(
                    "username", "asst1",
                    "password", "AsstPass@2026!"), null);
            Assert.assertEquals(200, asstLogin.statusCode(), "Assistant login must succeed");
            String asstCsrf = (String) JsonCodec.parseObject(asstLogin.body()).get("csrfToken");

            Assert.assertEquals(200, get(client, baseUrl + "/api/books").statusCode(),
                    "Assistant can browse books");
            HttpResponse<String> forbiddenAdd = postJson(client, baseUrl + "/api/books", Map.of(
                    "bookId", "BK-9999",
                    "isbn", "9780134685991",
                    "title", "Blocked",
                    "author", "None",
                    "category", "None",
                    "publicationYear", 2020,
                    "totalCopies", 1), asstCsrf);
            Assert.assertEquals(403, forbiddenAdd.statusCode(), "Assistant must get 403 on POST /api/books");

            // 8. Cross-site unauthenticated auth request must be blocked
            HttpResponse<String> crossSite = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/auth/request-recovery"))
                            .header("Content-Type", "application/json")
                            .header("Sec-Fetch-Site", "cross-site")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"admin\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            Assert.assertEquals(403, crossSite.statusCode(), "Cross-site auth POST must be rejected");

            // 9. Forgot Password & Create ID via HTTP API + local recovery file
            HttpResponse<String> reqRec = postJson(client, baseUrl + "/api/auth/request-recovery",
                    Map.of("username", "admin"), null);
            Assert.assertEquals(200, reqRec.statusCode(), "Request recovery must return 200");
            String recCode = readRecoveryCode(temp.resolve("data").resolve("recovery-code.txt"));

            HttpResponse<String> resetResp = postJson(client, baseUrl + "/api/auth/reset-password", Map.of(
                    "username", "admin",
                    "recoveryCode", recCode,
                    "newPassword", "ResetAdmin@2026!"), null);
            Assert.assertEquals(200, resetResp.statusCode(), "Reset password must succeed: " + resetResp.body());

            HttpResponse<String> reqRegCode = postJson(client, baseUrl + "/api/auth/request-registration-code",
                    Map.of(), null);
            Assert.assertEquals(200, reqRegCode.statusCode(), "Request registration code must return 200");
            String regCode = readRecoveryCode(temp.resolve("data").resolve("recovery-code.txt"));

            HttpResponse<String> createIdResp = postJson(client, baseUrl + "/api/auth/register", Map.of(
                    "authMode", "code",
                    "authorizationCode", regCode,
                    "username", "webstaff2",
                    "fullName", "Web Staff Two",
                    "email", "staff2@uni.edu",
                    "phone", "+15559998888",
                    "role", "LIBRARIAN",
                    "password", "StaffTwo@2026!"), null);
            Assert.assertEquals(201, createIdResp.statusCode(), "Create ID via local code must return 201: " + createIdResp.body());

            // 10. Favicon routes return 200 (zero browser 404s)
            Assert.assertEquals(200, get(client, baseUrl + "/favicon.svg").statusCode(), "favicon.svg must return 200");
            Assert.assertEquals(200, get(client, baseUrl + "/favicon.ico").statusCode(), "favicon.ico must return 200");

            // 11. Cross-origin Origin header and DNS-rebinding Host header must return 403
            HttpResponse<String> badOrigin = client.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/health"))
                            .header("Origin", "http://evil.com")
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            Assert.assertEquals(403, badOrigin.statusCode(), "Cross-origin Origin header must return 403");

            try (java.net.Socket sock = new java.net.Socket("127.0.0.1", server.getPort())) {
                String rawHttp = "GET /api/health HTTP/1.1\r\nHost: evil.com:" + server.getPort()
                        + "\r\nConnection: close\r\n\r\n";
                sock.getOutputStream().write(rawHttp.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                String rawResp = new String(sock.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                Assert.assertTrue(rawResp.startsWith("HTTP/1.1 403"),
                        "DNS rebinding Host header must be rejected with 403, got: " + rawResp);
            }
        } finally {
            server.stop();
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static String readRecoveryCode(Path file) throws Exception {
        String text = java.nio.file.Files.readString(file, java.nio.charset.StandardCharsets.UTF_8);
        for (String line : text.split("\\R")) {
            if (line.startsWith("Code: ")) {
                return line.substring("Code: ".length()).trim();
            }
        }
        throw new AssertionError("Missing Code line in " + file);
    }

    private static HttpResponse<String> get(HttpClient client, String url) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> postJson(
            HttpClient client,
            String url,
            Map<String, Object> body,
            String csrfToken) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonCodec.stringify(body)));
        if (csrfToken != null) {
            builder.header("X-CSRF-Token", csrfToken);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
