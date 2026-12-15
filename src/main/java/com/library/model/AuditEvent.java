package com.library.model;

import com.library.exception.ValidationException;
import com.library.security.InputSanitizer;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable security and domain audit trail entry.
 */
public final class AuditEvent {
    private final String eventId;
    private final Instant timestamp;
    private final String actorUsername;
    private final String action;
    private final String targetType;
    private final String targetId;
    private final String outcome;
    private final String details;

    public AuditEvent(
            String eventId,
            Instant timestamp,
            String actorUsername,
            String action,
            String targetType,
            String targetId,
            String outcome,
            String details) throws ValidationException {
        this.eventId = InputSanitizer.validateId(eventId, "Event ID");
        this.timestamp = Objects.requireNonNull(timestamp, "timestamp must not be null");
        this.actorUsername = InputSanitizer.sanitizeForLog(
                actorUsername == null || actorUsername.isBlank() ? "system" : actorUsername.trim());
        this.action = InputSanitizer.requireCleanText(action, "Action", 64);
        this.targetType = InputSanitizer.requireCleanText(targetType, "Target type", 40);
        this.targetId = InputSanitizer.sanitizeOptionalText(targetId, "Target ID", 64);
        this.outcome = InputSanitizer.requireCleanText(outcome, "Outcome", 24);
        this.details = InputSanitizer.sanitizeForLog(InputSanitizer.sanitizeOptionalText(details, "Details", 300));
    }

    public AuditEvent(AuditEvent other) {
        Objects.requireNonNull(other, "other AuditEvent must not be null");
        this.eventId = other.eventId;
        this.timestamp = other.timestamp;
        this.actorUsername = other.actorUsername;
        this.action = other.action;
        this.targetType = other.targetType;
        this.targetId = other.targetId;
        this.outcome = other.outcome;
        this.details = other.details;
    }

    public String getEventId() {
        return eventId;
    }

    public Instant getTimestamp() {
        return timestamp;
    }

    public String getActorUsername() {
        return actorUsername;
    }

    public String getAction() {
        return action;
    }

    public String getTargetType() {
        return targetType;
    }

    public String getTargetId() {
        return targetId;
    }

    public String getOutcome() {
        return outcome;
    }

    public String getDetails() {
        return details;
    }
}
