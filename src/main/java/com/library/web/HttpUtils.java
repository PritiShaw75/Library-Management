package com.library.web;

import com.library.exception.AuthenticationException;
import com.library.exception.AuthorizationException;
import com.library.exception.BusinessRuleException;
import com.library.exception.DuplicateEntityException;
import com.library.exception.EntityNotFoundException;
import com.library.exception.ErrorCode;
import com.library.exception.LibraryException;
import com.library.exception.PersistenceException;
import com.library.exception.ValidationException;
import com.library.security.InputSanitizer;
import com.library.util.JsonCodec;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HTTP request/response utilities enforcing bounded payloads, security headers, cookies, and JSON formatting.
 */
public final class HttpUtils {
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final String CSP_HEADER =
            "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
                    + "font-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'";

    private HttpUtils() {
    }

    public static void applySecurityHeaders(Headers headers, boolean isApiResponse) {
        headers.set("Content-Security-Policy", CSP_HEADER);
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("X-Frame-Options", "DENY");
        headers.set("Referrer-Policy", "no-referrer");
        headers.set("Cross-Origin-Opener-Policy", "same-origin");
        if (isApiResponse) {
            headers.set("Cache-Control", "no-store, no-cache, must-revalidate");
            headers.set("Pragma", "no-cache");
        } else {
            headers.set("Cache-Control", "no-cache");
        }
    }

    public static Map<String, Object> readJsonObject(HttpExchange exchange)
            throws IOException, ValidationException, PayloadTooLargeException {
        byte[] bytes = readBoundedBody(exchange, MAX_BODY_BYTES);
        if (bytes.length == 0) {
            return new LinkedHashMap<>();
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        try {
            return JsonCodec.parseObject(text);
        } catch (PersistenceException ex) {
            throw new ValidationException("Malformed JSON request body.");
        }
    }

    private static byte[] readBoundedBody(HttpExchange exchange, int maxBytes)
            throws IOException, PayloadTooLargeException {
        try (InputStream in = exchange.getRequestBody()) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int total = 0;
            int read;
            while ((read = in.read(chunk)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new PayloadTooLargeException();
                }
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        }
    }

    public static void sendJson(HttpExchange exchange, int statusCode, Object payload) throws IOException {
        applySecurityHeaders(exchange.getResponseHeaders(), true);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        byte[] body = JsonCodec.stringify(payload).getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(statusCode, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    public static void sendBytes(HttpExchange exchange, int statusCode, String contentType, byte[] body, boolean isApi)
            throws IOException {
        applySecurityHeaders(exchange.getResponseHeaders(), isApi);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(statusCode, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    public static void sendError(HttpExchange exchange, int statusCode, String errorCode, String message)
            throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("errorCode", errorCode);
        body.put("message", InputSanitizer.sanitizeForLog(message));
        sendJson(exchange, statusCode, body);
    }

    public static void sendLibraryException(HttpExchange exchange, LibraryException ex) throws IOException {
        int status;
        if (ex instanceof ValidationException) {
            status = 400;
        } else if (ex instanceof AuthenticationException) {
            status = ex.getErrorCode() == ErrorCode.ACCOUNT_LOCKED ? 423 : 401;
        } else if (ex instanceof AuthorizationException) {
            status = ((AuthorizationException) ex).isSessionExpired() ? 401 : 403;
        } else if (ex instanceof EntityNotFoundException) {
            status = 404;
        } else if (ex instanceof DuplicateEntityException || ex instanceof BusinessRuleException) {
            status = 409;
        } else {
            status = 500;
        }
        sendError(exchange, status, ex.getErrorCode().name(), ex.getMessage());
    }

    public static String extractCookie(HttpExchange exchange, String cookieName) {
        List<String> cookieHeaders = exchange.getRequestHeaders().get("Cookie");
        if (cookieHeaders == null) {
            return null;
        }
        for (String header : cookieHeaders) {
            String[] parts = header.split(";");
            for (String part : parts) {
                int eq = part.indexOf('=');
                if (eq > 0) {
                    String name = part.substring(0, eq).trim();
                    if (cookieName.equals(name)) {
                        String val = part.substring(eq + 1).trim();
                        if (val.length() >= 2 && val.startsWith("\"") && val.endsWith("\"")) {
                            val = val.substring(1, val.length() - 1);
                        }
                        return val;
                    }
                }
            }
        }
        return null;
    }

    public static void setSessionCookie(HttpExchange exchange, String token, int maxAgeSeconds) {
        String cookie = WebSessionManager.SESSION_COOKIE_NAME + "=" + token
                + "; HttpOnly; SameSite=Strict; Path=/; Max-Age=" + maxAgeSeconds;
        exchange.getResponseHeaders().add("Set-Cookie", cookie);
    }

    public static void clearSessionCookie(HttpExchange exchange) {
        String cookie = WebSessionManager.SESSION_COOKIE_NAME
                + "=; HttpOnly; SameSite=Strict; Path=/; Max-Age=0";
        exchange.getResponseHeaders().add("Set-Cookie", cookie);
    }

    public static Map<String, String> parseQueryParams(String rawQuery) {
        Map<String, String> params = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String key = idx >= 0 ? urlDecode(pair.substring(0, idx)) : urlDecode(pair);
            String val = idx >= 0 ? urlDecode(pair.substring(idx + 1)) : "";
            params.put(key, val);
        }
        return params;
    }

    public static String urlDecode(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return raw;
        }
    }

    public static String requireJsonString(Map<String, Object> body, String field) throws ValidationException {
        Object val = body.get(field);
        if (!(val instanceof String s) || s.isBlank()) {
            throw new ValidationException("Field '" + field + "' is required.");
        }
        return s;
    }

    public static String optionalJsonString(Map<String, Object> body, String field) throws ValidationException {
        Object val = body.get(field);
        if (val == null) {
            return "";
        }
        if (!(val instanceof String s)) {
            throw new ValidationException("Field '" + field + "' must be a string.");
        }
        return s;
    }

    public static int requireJsonInt(Map<String, Object> body, String field) throws ValidationException {
        Object val = body.get(field);
        if (val instanceof Number n) {
            long l = n.longValue();
            if (l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) {
                throw new ValidationException("Field '" + field + "' is out of integer range.");
            }
            return (int) l;
        }
        if (val instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ex) {
                throw new ValidationException("Field '" + field + "' must be an integer.");
            }
        }
        throw new ValidationException("Field '" + field + "' must be an integer.");
    }

    public static boolean optionalJsonBoolean(Map<String, Object> body, String field, boolean defaultVal)
            throws ValidationException {
        Object val = body.get(field);
        if (val == null) {
            return defaultVal;
        }
        if (val instanceof Boolean b) {
            return b;
        }
        throw new ValidationException("Field '" + field + "' must be a boolean.");
    }

    public static final class PayloadTooLargeException extends Exception {
        private static final long serialVersionUID = 1L;
    }
}
