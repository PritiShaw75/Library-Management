package com.library.test;

import com.library.exception.BusinessRuleException;
import com.library.exception.ErrorCode;
import com.library.exception.ValidationException;
import com.library.model.Book;
import com.library.model.LibraryItem;
import com.library.model.Person;
import com.library.model.StaffRole;
import com.library.model.StaffUser;
import com.library.model.Student;
import com.library.repository.ArrayListLibraryRepository;
import com.library.repository.FileStorageBackend;
import com.library.security.PasswordHasher;
import com.library.security.SecurityContext;
import com.library.service.LibrarySystemFacade;
import com.library.util.LibraryConfig;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * Verifies OOP inheritance, constructors, validation invariants, and ArrayList encapsulation.
 */
public final class ModelAndEncapsulationTest {
    public static void runAll() throws Exception {
        testOopPolymorphismAndConstructors();
        testIsbn10AndIsbn13Validation();
        testRepositoryEncapsulationAndDefensiveCopies();
        testStaffToStringNeverExposesSecrets();
    }

    private static void testOopPolymorphismAndConstructors() throws Exception {
        Book book = new Book("bk-1", "978-0-13-468599-1", "Effective Java", "Joshua Bloch", "Programming", 2018, 2);
        LibraryItem item = book;
        Assert.assertEquals("BK-1", item.getId(), "ID should normalize to uppercase");
        Assert.assertEquals("BOOK", item.getItemType(), "Polymorphic item type mismatch");
        Assert.assertTrue(item.isBorrowable(), "New book with 2 copies must be borrowable");
        Assert.assertEquals("9780134685991", book.getIsbn(), "ISBN should normalize cleanly");

        book.borrowCopy();
        book.borrowCopy();
        Assert.assertFalse(item.isBorrowable(), "Book with 0 available copies must not be borrowable");
        Assert.assertLibraryError(ErrorCode.BOOK_UNAVAILABLE, book::borrowCopy, "Borrowing at 0 copies must fail");

        book.returnCopy();
        Assert.assertEquals(1, book.getAvailableCopies(), "Return should restore 1 copy");
        book.returnCopy();
        Assert.assertThrows(BusinessRuleException.class, book::returnCopy, "Returning above totalCopies must fail");

        Student student = new Student("stu-10", "Priya Nair", "PRIYA@UNI.EDU", "+91 98765-43210", "CS", 2024, 5);
        Person person = student;
        Assert.assertEquals("STUDENT", person.getRole(), "Polymorphic student role mismatch");
        Assert.assertEquals("priya@uni.edu", person.getEmail(), "Email should normalize lowercase");
        Assert.assertEquals("+919876543210", person.getPhone(), "Phone should normalize compact");

        Assert.assertThrows(ValidationException.class,
                () -> new Book("BK-2", "9780134685991", "Bad Copies", "Author", "Tech", 2020, 0),
                "0 total copies must fail constructor validation");
        Assert.assertThrows(ValidationException.class,
                () -> new Book("BK-2", "9780134685991", "Bad Avail", "Author", "Tech", 2020, 2, 3, Instant.now(), Instant.now()),
                "availableCopies > totalCopies must fail constructor validation");
        Assert.assertThrows(ValidationException.class,
                () -> new Student("STU-2", "Name", "bad-email", "1234567", "CS", 2024, 3),
                "Malformed email must fail constructor validation");
    }

    private static void testIsbn10AndIsbn13Validation() throws Exception {
        // Valid ISBN-10 ending in 'X'
        Book isbn10Book = new Book("BK-10", "0-201-61622-X", "The Pragmatic Programmer", "Hunt & Thomas", "SE", 1999, 1);
        Assert.assertEquals("020161622X", isbn10Book.getIsbn(), "Valid ISBN-10 with X should pass");

        // Invalid check digit on ISBN-13
        Assert.assertThrows(ValidationException.class,
                () -> new Book("BK-11", "9780134685992", "Invalid Checksum", "Author", "SE", 2020, 1),
                "Bad ISBN-13 checksum must be rejected");

        // Invalid check digit on ISBN-10
        Assert.assertThrows(ValidationException.class,
                () -> new Book("BK-12", "0201616229", "Invalid ISBN10", "Author", "SE", 2020, 1),
                "Bad ISBN-10 checksum must be rejected");
    }

    private static void testRepositoryEncapsulationAndDefensiveCopies() throws Exception {
        Path temp = TestHarness.createTempWorkspace("encap");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            ArrayListLibraryRepository repo = new ArrayListLibraryRepository(new FileStorageBackend(temp.resolve("data")));
            LibrarySystemFacade facade = new LibrarySystemFacade(LibraryConfig.defaultConfig(temp), clock, repo);
            facade.initialize();
            SecurityContext admin = TestHarness.bootstrapAndLoginAdmin(facade);

            facade.books().addBook(admin, "BK-201", "9780132350884", "Clean Code", "Robert Martin", "SE", 2008, 3);

            List<Book> snapshot = repo.getAllBooks();
            Assert.assertThrows(UnsupportedOperationException.class,
                    () -> snapshot.add(new Book("BK-999", "9780201633610", "Hack", "None", "SE", 2000, 1)),
                    "Repository must return unmodifiable list");

            // Mutating a returned Book copy must not affect stored state
            Book fetched = facade.books().getBookById(admin, "BK-201");
            fetched.borrowCopy();
            fetched.borrowCopy();
            Assert.assertEquals(1, fetched.getAvailableCopies(), "Local copy mutated");
            Book storedAfter = facade.books().getBookById(admin, "BK-201");
            Assert.assertEquals(3, storedAfter.getAvailableCopies(),
                    "Repository internal ArrayList must remain unaffected by caller mutations");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }

    private static void testStaffToStringNeverExposesSecrets() throws Exception {
        PasswordHasher.HashedPassword hashed = PasswordHasher.hashNew("SecretPass@2026!".toCharArray());
        StaffUser staff = new StaffUser(
                "STF-0001", "librarian1", "Jane Doe", "jane@lib.edu", "+15551234567", StaffRole.LIBRARIAN, hashed);
        Person p = staff;
        Assert.assertEquals("LIBRARIAN", p.getRole(), "Staff polymorphic role");
        String rendered = staff.toString();
        Assert.assertFalse(rendered.contains(hashed.getHashBase64()), "toString must never expose password hash");
        Assert.assertFalse(rendered.contains(hashed.getSaltBase64()), "toString must never expose salt");
    }
}
