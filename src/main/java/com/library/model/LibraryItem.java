package com.library.model;

import com.library.exception.ValidationException;
import com.library.security.InputSanitizer;

import java.time.Instant;
import java.util.Objects;

/**
 * Abstract base class representing any cataloged item held by the library.
 * Demonstrates OOP abstraction, encapsulation, and constructor chaining.
 */
public abstract class LibraryItem {
    private final String id;
    private String title;
    private final Instant createdAt;
    private Instant updatedAt;

    protected LibraryItem(String id, String title) throws ValidationException {
        this(id, title, Instant.now(), Instant.now());
    }

    protected LibraryItem(String id, String title, Instant createdAt, Instant updatedAt) throws ValidationException {
        this.id = InputSanitizer.validateId(id, "Item ID");
        this.title = InputSanitizer.requireCleanText(title, "Title", 200);
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    protected LibraryItem(LibraryItem other) {
        Objects.requireNonNull(other, "other LibraryItem must not be null");
        this.id = other.id;
        this.title = other.title;
        this.createdAt = other.createdAt;
        this.updatedAt = other.updatedAt;
    }

    public abstract String getItemType();

    public abstract String getDisplaySummary();

    public abstract boolean isBorrowable();

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    protected void setTitle(String title) throws ValidationException {
        this.title = InputSanitizer.requireCleanText(title, "Title", 200);
        touch();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    protected void touch() {
        this.updatedAt = Instant.now();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null || getClass() != obj.getClass()) {
            return false;
        }
        LibraryItem other = (LibraryItem) obj;
        return id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(getClass(), id);
    }
}
