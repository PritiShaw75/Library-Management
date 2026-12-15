package com.library.service;

import com.library.exception.LibraryException;
import com.library.exception.PersistenceException;
import com.library.model.AuditEvent;
import com.library.model.Book;
import com.library.model.Student;
import com.library.repository.ArrayListLibraryRepository;
import com.library.repository.FileStorageBackend;
import com.library.repository.LibraryRepository;
import com.library.security.SecurityContext;
import com.library.util.AppLogger;
import com.library.util.LibraryConfig;

import java.time.Clock;
import java.util.Objects;

/**
 * Top-level facade assembling repositories, services, and optional demo data seeding.
 */
public final class LibrarySystemFacade {
    private final LibraryConfig config;
    private final Clock clock;
    private final AppLogger logger;
    private final LibraryRepository repository;
    private final AuthService authService;
    private final BookService bookService;
    private final StudentService studentService;
    private final CirculationService circulationService;
    private final ReportAndAuditService reportAndAuditService;

    public LibrarySystemFacade(LibraryConfig config) {
        this(config, Clock.systemUTC());
    }

    public LibrarySystemFacade(LibraryConfig config, Clock clock) {
        this(
                config,
                clock,
                new ArrayListLibraryRepository(new FileStorageBackend(config.getDataDirectory())));
    }

    public LibrarySystemFacade(LibraryConfig config, Clock clock, LibraryRepository repository) {
        this.config = Objects.requireNonNull(config, "config must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.logger = new AppLogger(config.getLogDirectory());
        this.authService = new AuthServiceImpl(repository, config, clock, logger);
        this.bookService = new BookServiceImpl(repository, clock, logger);
        this.studentService = new StudentServiceImpl(repository, clock, logger);
        this.circulationService = new CirculationServiceImpl(repository, config, clock, logger);
        this.reportAndAuditService = new ReportAndAuditServiceImpl(repository, config, clock, logger);
    }

    public void initialize() throws PersistenceException {
        repository.initialize();
        logger.info("SYSTEM", "Library system initialized at dataDir=" + config.getDataDirectory());
    }

    public void ensureAllDataFilesCreated() throws PersistenceException {
        repository.ensureAllStoresInitialized();
    }

    /**
     * Populates a realistic sample catalog and student roster without duplicating existing IDs.
     */
    public int seedSampleCatalogAndStudents(SecurityContext context) throws LibraryException {
        if (context == null) {
            throw new com.library.exception.AuthorizationException("Authentication is required.");
        }
        context.requireAdminPermission();

        return repository.executeWriteTransaction(tx -> {
            int added = 0;
            Book[] sampleBooks = new Book[]{
                    new Book("BK-1001", "9780134685991", "Effective Java", "Joshua Bloch",
                            "Software Engineering", 2018, 4),
                    new Book("BK-1002", "9780132350884", "Clean Code", "Robert C. Martin",
                            "Software Engineering", 2008, 3),
                    new Book("BK-1003", "9780201633610", "Design Patterns", "Erich Gamma",
                            "Architecture", 1994, 2),
                    new Book("BK-1004", "9780262046305", "Introduction to Algorithms", "Thomas H. Cormen",
                            "Algorithms", 2022, 3),
                    new Book("BK-1005", "9780134757599", "Refactoring", "Martin Fowler",
                            "Software Engineering", 2018, 2),
                    new Book("BK-1006", "9781449373320", "Designing Data-Intensive Applications", "Martin Kleppmann",
                            "Distributed Systems", 2017, 3)
            };
            for (Book b : sampleBooks) {
                if (tx.findBookById(b.getId()).isEmpty() && tx.findBookByIsbn(b.getIsbn()).isEmpty()) {
                    tx.saveBook(b);
                    added++;
                }
            }

            Student[] sampleStudents = new Student[]{
                    new Student("STU-1001", "Aarav Sharma", "aarav.sharma@university.edu", "+919876543210",
                            "Computer Science", 2024, config.getDefaultStudentBorrowLimit()),
                    new Student("STU-1002", "Priya Nair", "priya.nair@university.edu", "+919876543211",
                            "Data Science", 2025, config.getDefaultStudentBorrowLimit()),
                    new Student("STU-1003", "Rohan Verma", "rohan.verma@university.edu", "+919876543212",
                            "Information Security", 2023, config.getDefaultStudentBorrowLimit())
            };
            for (Student s : sampleStudents) {
                if (tx.findStudentById(s.getId()).isEmpty() && tx.findStudentByEmail(s.getEmail()).isEmpty()) {
                    tx.saveStudent(s);
                    added++;
                }
            }

            tx.appendAuditEvent(new AuditEvent(
                    tx.nextAuditEventId(),
                    clock.instant(),
                    context.getUsername(),
                    "SEED_SAMPLE_DATA",
                    "SYSTEM",
                    "SAMPLE",
                    "SUCCESS",
                    "Seeded " + added + " sample catalog and student records"));
            return added;
        });
    }

    public LibraryConfig getConfig() {
        return config;
    }

    public Clock getClock() {
        return clock;
    }

    public AuthService auth() {
        return authService;
    }

    public BookService books() {
        return bookService;
    }

    public StudentService students() {
        return studentService;
    }

    public CirculationService circulation() {
        return circulationService;
    }

    public ReportAndAuditService reports() {
        return reportAndAuditService;
    }
}
