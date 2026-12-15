package com.library.model;

import com.library.exception.BusinessRuleException;
import com.library.exception.ErrorCode;
import com.library.exception.ValidationException;
import com.library.security.InputSanitizer;

import java.time.Instant;

/**
 * Concrete cataloged book entity enforcing copy count invariants and strict validation.
 */
public final class Book extends LibraryItem {
    public static final int MAX_COPIES = 10_000;

    private String isbn;
    private String author;
    private String category;
    private int publicationYear;
    private int totalCopies;
    private int availableCopies;

    public Book(
            String id,
            String isbn,
            String title,
            String author,
            String category,
            int publicationYear,
            int totalCopies) throws ValidationException {
        this(
                id,
                isbn,
                title,
                author,
                category,
                publicationYear,
                totalCopies,
                totalCopies,
                Instant.now(),
                Instant.now());
    }

    public Book(
            String id,
            String isbn,
            String title,
            String author,
            String category,
            int publicationYear,
            int totalCopies,
            int availableCopies,
            Instant createdAt,
            Instant updatedAt) throws ValidationException {
        super(id, title, createdAt, updatedAt);
        this.isbn = InputSanitizer.validateAndNormalizeIsbn(isbn);
        this.author = InputSanitizer.requireCleanText(author, "Author", 120);
        this.category = InputSanitizer.requireCleanText(category, "Category", 60);
        this.publicationYear = InputSanitizer.validatePublicationYear(publicationYear);
        this.totalCopies = InputSanitizer.validateIntRange(totalCopies, "Total copies", 1, MAX_COPIES);
        this.availableCopies = InputSanitizer.validateIntRange(availableCopies, "Available copies", 0, this.totalCopies);
    }

    /**
     * Copy constructor used by repositories to preserve strict encapsulation.
     */
    public Book(Book other) {
        super(other);
        this.isbn = other.isbn;
        this.author = other.author;
        this.category = other.category;
        this.publicationYear = other.publicationYear;
        this.totalCopies = other.totalCopies;
        this.availableCopies = other.availableCopies;
    }

    @Override
    public String getItemType() {
        return "BOOK";
    }

    @Override
    public String getDisplaySummary() {
        return String.format("%s | %s by %s (%d) [ISBN: %s] - %d/%d available",
                getId(), getTitle(), author, publicationYear, isbn, availableCopies, totalCopies);
    }

    @Override
    public boolean isBorrowable() {
        return availableCopies > 0;
    }

    public void borrowCopy() throws BusinessRuleException {
        if (availableCopies <= 0) {
            throw new BusinessRuleException(
                    ErrorCode.BOOK_UNAVAILABLE,
                    "Book '" + getTitle() + "' (" + getId() + ") has no available copies.");
        }
        availableCopies--;
        touch();
    }

    public void returnCopy() throws BusinessRuleException {
        if (availableCopies >= totalCopies) {
            throw new BusinessRuleException(
                    ErrorCode.INVALID_LOAN_STATE,
                    "Cannot return copy for '" + getId() + "': all copies are already marked available.");
        }
        availableCopies++;
        touch();
    }

    public void addCopies(int additionalCopies) throws ValidationException {
        int count = InputSanitizer.validateIntRange(additionalCopies, "Additional copies", 1, MAX_COPIES);
        int newTotal = this.totalCopies + count;
        if (newTotal > MAX_COPIES) {
            throw new ValidationException("Total copies cannot exceed " + MAX_COPIES + ".");
        }
        this.totalCopies = newTotal;
        this.availableCopies += count;
        touch();
    }

    public void removeCopies(int copiesToRemove) throws ValidationException, BusinessRuleException {
        int count = InputSanitizer.validateIntRange(copiesToRemove, "Copies to remove", 1, MAX_COPIES);
        int issuedCount = getIssuedCopies();
        int newTotal = this.totalCopies - count;
        if (newTotal < 1) {
            throw new BusinessRuleException(
                    ErrorCode.VALIDATION_ERROR,
                    "Cannot reduce copies below 1; use remove book instead.");
        }
        if (newTotal < issuedCount) {
            throw new BusinessRuleException(
                    ErrorCode.ACTIVE_LOAN_EXISTS,
                    "Cannot remove " + count + " copies because " + issuedCount + " copies are currently issued.");
        }
        this.totalCopies = newTotal;
        this.availableCopies = newTotal - issuedCount;
        touch();
    }

    public void updateMetadata(String title, String author, String category, int publicationYear)
            throws ValidationException {
        setTitle(title);
        this.author = InputSanitizer.requireCleanText(author, "Author", 120);
        this.category = InputSanitizer.requireCleanText(category, "Category", 60);
        this.publicationYear = InputSanitizer.validatePublicationYear(publicationYear);
        touch();
    }

    public String getIsbn() {
        return isbn;
    }

    public String getAuthor() {
        return author;
    }

    public String getCategory() {
        return category;
    }

    public int getPublicationYear() {
        return publicationYear;
    }

    public int getTotalCopies() {
        return totalCopies;
    }

    public int getAvailableCopies() {
        return availableCopies;
    }

    public int getIssuedCopies() {
        return totalCopies - availableCopies;
    }

    @Override
    public String toString() {
        return getDisplaySummary();
    }
}
