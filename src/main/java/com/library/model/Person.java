package com.library.model;

import com.library.exception.ValidationException;
import com.library.security.InputSanitizer;

import java.time.Instant;
import java.util.Objects;

/**
 * Abstract base class representing a person interacting with the library system.
 */
public abstract class Person {
    private final String id;
    private String fullName;
    private String email;
    private String phone;
    private final Instant createdAt;
    private Instant updatedAt;

    protected Person(String id, String fullName, String email, String phone) throws ValidationException {
        this(id, fullName, email, phone, Instant.now(), Instant.now());
    }

    protected Person(
            String id,
            String fullName,
            String email,
            String phone,
            Instant createdAt,
            Instant updatedAt) throws ValidationException {
        this.id = InputSanitizer.validateId(id, "Person ID");
        this.fullName = InputSanitizer.requireCleanText(fullName, "Full name", 100);
        this.email = InputSanitizer.validateEmail(email);
        this.phone = InputSanitizer.validatePhone(phone);
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    protected Person(Person other) {
        Objects.requireNonNull(other, "other Person must not be null");
        this.id = other.id;
        this.fullName = other.fullName;
        this.email = other.email;
        this.phone = other.phone;
        this.createdAt = other.createdAt;
        this.updatedAt = other.updatedAt;
    }

    public abstract String getRole();

    public String getId() {
        return id;
    }

    public String getFullName() {
        return fullName;
    }

    protected void setFullName(String fullName) throws ValidationException {
        this.fullName = InputSanitizer.requireCleanText(fullName, "Full name", 100);
        touch();
    }

    public String getEmail() {
        return email;
    }

    protected void setEmail(String email) throws ValidationException {
        this.email = InputSanitizer.validateEmail(email);
        touch();
    }

    public String getPhone() {
        return phone;
    }

    protected void setPhone(String phone) throws ValidationException {
        this.phone = InputSanitizer.validatePhone(phone);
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
        Person other = (Person) obj;
        return id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(getClass(), id);
    }
}
