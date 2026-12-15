package com.library.model;

import com.library.exception.ValidationException;
import com.library.security.InputSanitizer;

import java.util.Objects;

/**
 * Encapsulated search specification for querying books in the catalog.
 */
public final class BookSearchCriteria {
    private final String keyword;
    private final String category;
    private final BookAvailabilityFilter availabilityFilter;

    public BookSearchCriteria(String keyword, String category, BookAvailabilityFilter availabilityFilter)
            throws ValidationException {
        this.keyword = InputSanitizer.sanitizeOptionalText(keyword, "Search keyword", 120);
        this.category = InputSanitizer.sanitizeOptionalText(category, "Category filter", 60);
        this.availabilityFilter = Objects.requireNonNullElse(availabilityFilter, BookAvailabilityFilter.ALL);
    }

    public String getKeyword() {
        return keyword;
    }

    public String getCategory() {
        return category;
    }

    public BookAvailabilityFilter getAvailabilityFilter() {
        return availabilityFilter;
    }
}
