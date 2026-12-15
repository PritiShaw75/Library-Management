package com.library.service;

import com.library.exception.LibraryException;
import com.library.model.Book;
import com.library.model.BookSearchCriteria;
import com.library.security.SecurityContext;

import java.util.List;

/**
 * Catalog service for adding, updating, removing, searching, and listing books.
 */
public interface BookService {
    Book addBook(
            SecurityContext context,
            String bookId,
            String isbn,
            String title,
            String author,
            String category,
            int publicationYear,
            int totalCopies) throws LibraryException;

    Book updateBookDetails(
            SecurityContext context,
            String bookId,
            String title,
            String author,
            String category,
            int publicationYear) throws LibraryException;

    Book addBookCopies(SecurityContext context, String bookId, int additionalCopies) throws LibraryException;

    Book removeBookCopies(SecurityContext context, String bookId, int copiesToRemove) throws LibraryException;

    void removeBook(SecurityContext context, String bookId) throws LibraryException;

    Book getBookById(SecurityContext context, String bookId) throws LibraryException;

    List<Book> searchBooks(SecurityContext context, String keyword) throws LibraryException;

    List<Book> searchBooks(SecurityContext context, BookSearchCriteria criteria) throws LibraryException;

    List<Book> getAvailableBooks(SecurityContext context) throws LibraryException;

    List<Book> getAllBooks(SecurityContext context) throws LibraryException;
}
