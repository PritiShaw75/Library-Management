package com.library.service;

import com.library.exception.AuthorizationException;
import com.library.exception.BusinessRuleException;
import com.library.exception.DuplicateEntityException;
import com.library.exception.EntityNotFoundException;
import com.library.exception.ErrorCode;
import com.library.exception.LibraryException;
import com.library.model.AuditEvent;
import com.library.model.Book;
import com.library.model.BookAvailabilityFilter;
import com.library.model.BookSearchCriteria;
import com.library.model.LoanRecord;
import com.library.model.LoanStatus;
import com.library.repository.LibraryRepository;
import com.library.security.InputSanitizer;
import com.library.security.SecurityContext;
import com.library.util.AppLogger;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Default implementation of {@link BookService} enforcing catalog invariants and RBAC.
 */
public final class BookServiceImpl implements BookService {
    private final LibraryRepository repository;
    private final Clock clock;
    private final AppLogger logger;

    public BookServiceImpl(LibraryRepository repository, Clock clock, AppLogger logger) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.logger = Objects.requireNonNull(logger, "logger must not be null");
    }

    @Override
    public Book addBook(
            SecurityContext context,
            String bookId,
            String isbn,
            String title,
            String author,
            String category,
            int publicationYear,
            int totalCopies) throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        Book candidate = new Book(bookId, isbn, title, author, category, publicationYear, totalCopies);

        Book saved = repository.executeWriteTransaction(tx -> {
            if (tx.findBookById(candidate.getId()).isPresent()) {
                throw new DuplicateEntityException("Book ID '" + candidate.getId() + "' already exists.");
            }
            if (tx.findBookByIsbn(candidate.getIsbn()).isPresent()) {
                throw new DuplicateEntityException(
                        "ISBN '" + candidate.getIsbn() + "' is already registered in the catalog.");
            }
            tx.saveBook(candidate);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "ADD_BOOK",
                    "BOOK",
                    candidate.getId(),
                    "SUCCESS",
                    "Added '" + candidate.getTitle() + "' (" + candidate.getTotalCopies() + " copies)"));
            return new Book(candidate);
        });
        logger.info("CATALOG", "Book added: " + saved.getId() + " by " + context.getUsername());
        return saved;
    }

    @Override
    public Book updateBookDetails(
            SecurityContext context,
            String bookId,
            String title,
            String author,
            String category,
            int publicationYear) throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        String validId = InputSanitizer.validateId(bookId, "Book ID");

        Book updated = repository.executeWriteTransaction(tx -> {
            Book book = tx.findBookById(validId)
                    .orElseThrow(() -> new EntityNotFoundException("Book '" + validId + "' not found."));
            book.updateMetadata(title, author, category, publicationYear);
            tx.saveBook(book);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "UPDATE_BOOK",
                    "BOOK",
                    book.getId(),
                    "SUCCESS",
                    "Updated metadata for '" + book.getTitle() + "'"));
            return new Book(book);
        });
        logger.info("CATALOG", "Book updated: " + updated.getId() + " by " + context.getUsername());
        return updated;
    }

    @Override
    public Book addBookCopies(SecurityContext context, String bookId, int additionalCopies) throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        String validId = InputSanitizer.validateId(bookId, "Book ID");

        Book updated = repository.executeWriteTransaction(tx -> {
            Book book = tx.findBookById(validId)
                    .orElseThrow(() -> new EntityNotFoundException("Book '" + validId + "' not found."));
            book.addCopies(additionalCopies);
            tx.saveBook(book);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "ADD_BOOK_COPIES",
                    "BOOK",
                    book.getId(),
                    "SUCCESS",
                    "Added " + additionalCopies + " copies; total=" + book.getTotalCopies()));
            return new Book(book);
        });
        logger.info("CATALOG", "Copies added to " + updated.getId() + " total=" + updated.getTotalCopies());
        return updated;
    }

    @Override
    public Book removeBookCopies(SecurityContext context, String bookId, int copiesToRemove) throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        String validId = InputSanitizer.validateId(bookId, "Book ID");

        Book updated = repository.executeWriteTransaction(tx -> {
            Book book = tx.findBookById(validId)
                    .orElseThrow(() -> new EntityNotFoundException("Book '" + validId + "' not found."));
            book.removeCopies(copiesToRemove);
            tx.saveBook(book);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "REMOVE_BOOK_COPIES",
                    "BOOK",
                    book.getId(),
                    "SUCCESS",
                    "Removed " + copiesToRemove + " copies; total=" + book.getTotalCopies()));
            return new Book(book);
        });
        logger.info("CATALOG", "Copies removed from " + updated.getId() + " total=" + updated.getTotalCopies());
        return updated;
    }

    @Override
    public void removeBook(SecurityContext context, String bookId) throws LibraryException {
        requireContext(context).requireCatalogAndStudentPermission();
        String validId = InputSanitizer.validateId(bookId, "Book ID");

        repository.executeWriteTransaction(tx -> {
            Book book = tx.findBookById(validId)
                    .orElseThrow(() -> new EntityNotFoundException("Book '" + validId + "' not found."));
            boolean hasActiveLoans = false;
            for (LoanRecord loan : tx.getLoans()) {
                if (loan.getBookId().equalsIgnoreCase(validId) && loan.getStatus() == LoanStatus.ISSUED) {
                    hasActiveLoans = true;
                    break;
                }
            }
            if (hasActiveLoans || book.getIssuedCopies() > 0) {
                throw new BusinessRuleException(
                        ErrorCode.ACTIVE_LOAN_EXISTS,
                        "Cannot remove book '" + validId + "' while " + book.getIssuedCopies()
                                + " copy/copies are currently issued.");
            }
            tx.removeBookById(validId);
            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "REMOVE_BOOK",
                    "BOOK",
                    validId,
                    "SUCCESS",
                    "Removed '" + book.getTitle() + "'"));
            return null;
        });
        logger.info("CATALOG", "Book removed: " + validId + " by " + context.getUsername());
    }

    @Override
    public Book getBookById(SecurityContext context, String bookId) throws LibraryException {
        requireContext(context).validateActive();
        String validId = InputSanitizer.validateId(bookId, "Book ID");
        return repository.findBookById(validId)
                .orElseThrow(() -> new EntityNotFoundException("Book '" + validId + "' not found."));
    }

    @Override
    public List<Book> searchBooks(SecurityContext context, String keyword) throws LibraryException {
        return searchBooks(context, new BookSearchCriteria(keyword, "", BookAvailabilityFilter.ALL));
    }

    @Override
    public List<Book> searchBooks(SecurityContext context, BookSearchCriteria criteria) throws LibraryException {
        requireContext(context).validateActive();
        Objects.requireNonNull(criteria, "criteria must not be null");
        String keyword = criteria.getKeyword().toLowerCase(Locale.ROOT);
        String normalizedIsbnQuery = keyword.replace("-", "").replace(" ", "");
        String categoryFilter = criteria.getCategory().toLowerCase(Locale.ROOT);
        BookAvailabilityFilter availability = criteria.getAvailabilityFilter();

        List<Book> matches = new ArrayList<>();
        for (Book book : repository.getAllBooks()) {
            if (availability == BookAvailabilityFilter.AVAILABLE_ONLY && !book.isBorrowable()) {
                continue;
            }
            if (availability == BookAvailabilityFilter.OUT_OF_STOCK_ONLY && book.isBorrowable()) {
                continue;
            }
            if (!categoryFilter.isEmpty() && !book.getCategory().toLowerCase(Locale.ROOT).contains(categoryFilter)) {
                continue;
            }
            if (!keyword.isEmpty() && !matchesKeyword(book, keyword, normalizedIsbnQuery)) {
                continue;
            }
            matches.add(book);
        }
        matches.sort(Comparator.comparing(Book::getId));
        return matches;
    }

    @Override
    public List<Book> getAvailableBooks(SecurityContext context) throws LibraryException {
        return searchBooks(context, new BookSearchCriteria("", "", BookAvailabilityFilter.AVAILABLE_ONLY));
    }

    @Override
    public List<Book> getAllBooks(SecurityContext context) throws LibraryException {
        requireContext(context).validateActive();
        List<Book> books = new ArrayList<>(repository.getAllBooks());
        books.sort(Comparator.comparing(Book::getId));
        return books;
    }

    private static boolean matchesKeyword(Book book, String keyword, String normalizedIsbnQuery) {
        return book.getId().toLowerCase(Locale.ROOT).contains(keyword)
                || (!normalizedIsbnQuery.isEmpty()
                        && book.getIsbn().toLowerCase(Locale.ROOT).contains(normalizedIsbnQuery))
                || book.getTitle().toLowerCase(Locale.ROOT).contains(keyword)
                || book.getAuthor().toLowerCase(Locale.ROOT).contains(keyword)
                || book.getCategory().toLowerCase(Locale.ROOT).contains(keyword);
    }

    private static SecurityContext requireContext(SecurityContext context) throws AuthorizationException {
        if (context == null) {
            throw new AuthorizationException("Authentication is required.");
        }
        return context;
    }
}
