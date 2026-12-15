package com.library.web;

import com.library.security.SecurityContext;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe HTTP session store associating opaque HttpOnly session tokens with SecurityContext and CSRF tokens.
 */
public final class WebSessionManager {
    public static final String SESSION_COOKIE_NAME = "LMS_SESSION";
    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final ConcurrentHashMap<String, SessionEntry> sessions = new ConcurrentHashMap<>();
    private final Duration sessionTimeout;
    private final Clock clock;

    public WebSessionManager(Duration sessionTimeout, Clock clock) {
        this.sessionTimeout = Objects.requireNonNull(sessionTimeout, "sessionTimeout must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public SessionEntry createSession(SecurityContext securityContext) {
        Objects.requireNonNull(securityContext, "securityContext must not be null");
        purgeExpired();
        String sessionId = randomToken();
        String csrfToken = randomToken();
        SessionEntry entry = new SessionEntry(sessionId, csrfToken, securityContext, clock.instant());
        sessions.put(sessionId, entry);
        return entry;
    }

    public Optional<SessionEntry> findValidSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        SessionEntry entry = sessions.get(sessionId);
        if (entry == null) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        if (Duration.between(entry.lastSeenAt, now).compareTo(sessionTimeout) > 0) {
            sessions.remove(sessionId);
            entry.securityContext.invalidate();
            return Optional.empty();
        }
        try {
            entry.securityContext.validateActive();
        } catch (Exception ex) {
            sessions.remove(sessionId);
            return Optional.empty();
        }
        entry.lastSeenAt = now;
        return Optional.of(entry);
    }

    public void invalidateSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        SessionEntry removed = sessions.remove(sessionId);
        if (removed != null) {
            removed.securityContext.invalidate();
        }
    }

    public void invalidateAll() {
        for (SessionEntry entry : sessions.values()) {
            entry.securityContext.invalidate();
        }
        sessions.clear();
    }

    private void purgeExpired() {
        Instant now = clock.instant();
        Iterator<Map.Entry<String, SessionEntry>> it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, SessionEntry> kv = it.next();
            if (Duration.between(kv.getValue().lastSeenAt, now).compareTo(sessionTimeout) > 0) {
                kv.getValue().securityContext.invalidate();
                it.remove();
            }
        }
    }

    private static String randomToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static final class SessionEntry {
        private final String sessionId;
        private final String csrfToken;
        private final SecurityContext securityContext;
        private volatile Instant lastSeenAt;

        private SessionEntry(
                String sessionId,
                String csrfToken,
                SecurityContext securityContext,
                Instant lastSeenAt) {
            this.sessionId = sessionId;
            this.csrfToken = csrfToken;
            this.securityContext = securityContext;
            this.lastSeenAt = lastSeenAt;
        }

        public String getSessionId() {
            return sessionId;
        }

        public String getCsrfToken() {
            return csrfToken;
        }

        public SecurityContext getSecurityContext() {
            return securityContext;
        }

        public boolean matchesCsrf(String candidateToken) {
            if (candidateToken == null || candidateToken.isBlank()) {
                return false;
            }
            return MessageDigest.isEqual(
                    csrfToken.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    candidateToken.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }
}
