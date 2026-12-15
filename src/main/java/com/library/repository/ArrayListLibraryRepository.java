package com.library.repository;

import com.library.exception.LibraryException;
import com.library.exception.PersistenceException;
import com.library.model.AuditEvent;
import com.library.model.Book;
import com.library.model.LoanRecord;
import com.library.model.StaffUser;
import com.library.model.Student;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Thread-safe, strictly encapsulated ArrayList-backed repository with atomic transactional persistence.
 */
public final class ArrayListLibraryRepository implements LibraryRepository {
    private static final String BOOKS_FILE = "books.json";
    private static final String STUDENTS_FILE = "students.json";
    private static final String LOANS_FILE = "loans.json";
    private static final String STAFF_FILE = "staff.json";
    private static final String AUDIT_FILE = "audit.json";
    private static final List<String> ALL_LOGICAL_FILES = List.of(
            BOOKS_FILE, STUDENTS_FILE, LOANS_FILE, STAFF_FILE, AUDIT_FILE);
    private static final int MAX_AUDIT_EVENTS = 5_000;

    private final StorageBackend storageBackend;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);

    private final ArrayList<Book> books = new ArrayList<>();
    private final ArrayList<Student> students = new ArrayList<>();
    private final ArrayList<LoanRecord> loans = new ArrayList<>();
    private final ArrayList<StaffUser> staffUsers = new ArrayList<>();
    private final ArrayList<AuditEvent> auditEvents = new ArrayList<>();

    private long loanCounter = 0L;
    private long staffCounter = 0L;
    private long auditCounter = 0L;

    public ArrayListLibraryRepository(StorageBackend storageBackend) {
        this.storageBackend = Objects.requireNonNull(storageBackend, "storageBackend must not be null");
    }

    @Override
    public void initialize() throws PersistenceException {
        lock.writeLock().lock();
        try {
            storageBackend.initialize(ALL_LOGICAL_FILES);

            ArrayList<Book> loadedBooks = loadOrEmpty(BOOKS_FILE, EntityJsonMapper::deserializeBooks);
            ArrayList<Student> loadedStudents = loadOrEmpty(STUDENTS_FILE, EntityJsonMapper::deserializeStudents);
            ArrayList<LoanRecord> loadedLoans = loadOrEmpty(LOANS_FILE, EntityJsonMapper::deserializeLoans);
            ArrayList<StaffUser> loadedStaff = loadOrEmpty(STAFF_FILE, EntityJsonMapper::deserializeStaff);
            ArrayList<AuditEvent> loadedAudit = loadOrEmpty(AUDIT_FILE, EntityJsonMapper::deserializeAuditEvents);

            books.clear();
            books.addAll(loadedBooks);
            students.clear();
            students.addAll(loadedStudents);
            loans.clear();
            loans.addAll(loadedLoans);
            staffUsers.clear();
            staffUsers.addAll(loadedStaff);
            auditEvents.clear();
            auditEvents.addAll(loadedAudit);

            loanCounter = computeMaxSequence(loans.stream().map(LoanRecord::getLoanId).toList(), "LOAN-");
            staffCounter = computeMaxSequence(staffUsers.stream().map(StaffUser::getId).toList(), "STF-");
            auditCounter = computeMaxSequence(auditEvents.stream().map(AuditEvent::getEventId).toList(), "AUD-");
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public void ensureAllStoresInitialized() throws PersistenceException {
        lock.writeLock().lock();
        try {
            Map<String, String> missingBatch = new LinkedHashMap<>();
            if (!storageBackend.exists(BOOKS_FILE)) {
                missingBatch.put(BOOKS_FILE, EntityJsonMapper.serializeBooks(books));
            }
            if (!storageBackend.exists(STUDENTS_FILE)) {
                missingBatch.put(STUDENTS_FILE, EntityJsonMapper.serializeStudents(students));
            }
            if (!storageBackend.exists(LOANS_FILE)) {
                missingBatch.put(LOANS_FILE, EntityJsonMapper.serializeLoans(loans));
            }
            if (!storageBackend.exists(STAFF_FILE)) {
                missingBatch.put(STAFF_FILE, EntityJsonMapper.serializeStaff(staffUsers));
            }
            if (!storageBackend.exists(AUDIT_FILE)) {
                missingBatch.put(AUDIT_FILE, EntityJsonMapper.serializeAuditEvents(auditEvents));
            }
            if (!missingBatch.isEmpty()) {
                storageBackend.writeSignedBatch(missingBatch);
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public void verifyStorageIntegrity() throws PersistenceException {
        lock.readLock().lock();
        try {
            storageBackend.verifyAll(ALL_LOGICAL_FILES);
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public List<Book> getAllBooks() {
        lock.readLock().lock();
        try {
            return copyBooks(books);
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public Optional<Book> findBookById(String bookId) {
        lock.readLock().lock();
        try {
            for (Book b : books) {
                if (b.getId().equalsIgnoreCase(bookId)) {
                    return Optional.of(new Book(b));
                }
            }
            return Optional.empty();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public Optional<Book> findBookByIsbn(String isbn) {
        lock.readLock().lock();
        try {
            for (Book b : books) {
                if (b.getIsbn().equalsIgnoreCase(isbn)) {
                    return Optional.of(new Book(b));
                }
            }
            return Optional.empty();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public List<Student> getAllStudents() {
        lock.readLock().lock();
        try {
            return copyStudents(students);
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public Optional<Student> findStudentById(String studentId) {
        lock.readLock().lock();
        try {
            for (Student s : students) {
                if (s.getId().equalsIgnoreCase(studentId)) {
                    return Optional.of(new Student(s));
                }
            }
            return Optional.empty();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public Optional<Student> findStudentByEmail(String email) {
        lock.readLock().lock();
        try {
            for (Student s : students) {
                if (s.getEmail().equalsIgnoreCase(email)) {
                    return Optional.of(new Student(s));
                }
            }
            return Optional.empty();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public List<LoanRecord> getAllLoans() {
        lock.readLock().lock();
        try {
            return copyLoans(loans);
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public Optional<LoanRecord> findLoanById(String loanId) {
        lock.readLock().lock();
        try {
            for (LoanRecord l : loans) {
                if (l.getLoanId().equalsIgnoreCase(loanId)) {
                    return Optional.of(new LoanRecord(l));
                }
            }
            return Optional.empty();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public List<StaffUser> getAllStaffUsers() {
        lock.readLock().lock();
        try {
            return copyStaff(staffUsers);
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public Optional<StaffUser> findStaffByUsername(String username) {
        lock.readLock().lock();
        try {
            for (StaffUser u : staffUsers) {
                if (u.getUsername().equalsIgnoreCase(username)) {
                    return Optional.of(new StaffUser(u));
                }
            }
            return Optional.empty();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public Optional<StaffUser> findStaffById(String staffId) {
        lock.readLock().lock();
        try {
            for (StaffUser u : staffUsers) {
                if (u.getId().equalsIgnoreCase(staffId)) {
                    return Optional.of(new StaffUser(u));
                }
            }
            return Optional.empty();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public List<AuditEvent> getAllAuditEvents() {
        lock.readLock().lock();
        try {
            ArrayList<AuditEvent> copy = new ArrayList<>(auditEvents.size());
            for (AuditEvent event : auditEvents) {
                copy.add(new AuditEvent(event));
            }
            return Collections.unmodifiableList(copy);
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public boolean hasAnyStaffUsers() {
        lock.readLock().lock();
        try {
            return !staffUsers.isEmpty();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public <T> T executeWriteTransaction(WriteTransaction<T> action) throws LibraryException {
        Objects.requireNonNull(action, "action must not be null");
        lock.writeLock().lock();
        try {
            // Snapshot all in-memory ArrayLists and counters so failures roll back cleanly.
            ArrayList<Book> booksSnapshot = deepCopyBookList(books);
            ArrayList<Student> studentsSnapshot = deepCopyStudentList(students);
            ArrayList<LoanRecord> loansSnapshot = deepCopyLoanList(loans);
            ArrayList<StaffUser> staffSnapshot = deepCopyStaffList(staffUsers);
            ArrayList<AuditEvent> auditSnapshot = deepCopyAuditList(auditEvents);
            long prevLoanCounter = loanCounter;
            long prevStaffCounter = staffCounter;
            long prevAuditCounter = auditCounter;

            DirtyTracker tracker = new DirtyTracker();
            InternalTransactionContext txContext = new InternalTransactionContext(tracker);
            try {
                T result = action.apply(txContext);
                if (tracker.anyDirty()) {
                    Map<String, String> batch = new LinkedHashMap<>();
                    if (tracker.booksDirty) {
                        batch.put(BOOKS_FILE, EntityJsonMapper.serializeBooks(books));
                    }
                    if (tracker.studentsDirty) {
                        batch.put(STUDENTS_FILE, EntityJsonMapper.serializeStudents(students));
                    }
                    if (tracker.loansDirty) {
                        batch.put(LOANS_FILE, EntityJsonMapper.serializeLoans(loans));
                    }
                    if (tracker.staffDirty) {
                        batch.put(STAFF_FILE, EntityJsonMapper.serializeStaff(staffUsers));
                    }
                    if (tracker.auditDirty) {
                        batch.put(AUDIT_FILE, EntityJsonMapper.serializeAuditEvents(auditEvents));
                    }
                    storageBackend.writeSignedBatch(batch);
                }
                return result;
            } catch (LibraryException | RuntimeException ex) {
                restoreLists(booksSnapshot, studentsSnapshot, loansSnapshot, staffSnapshot, auditSnapshot);
                loanCounter = prevLoanCounter;
                staffCounter = prevStaffCounter;
                auditCounter = prevAuditCounter;
                throw ex;
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void restoreLists(
            ArrayList<Book> booksSnapshot,
            ArrayList<Student> studentsSnapshot,
            ArrayList<LoanRecord> loansSnapshot,
            ArrayList<StaffUser> staffSnapshot,
            ArrayList<AuditEvent> auditSnapshot) {
        books.clear();
        books.addAll(booksSnapshot);
        students.clear();
        students.addAll(studentsSnapshot);
        loans.clear();
        loans.addAll(loansSnapshot);
        staffUsers.clear();
        staffUsers.addAll(staffSnapshot);
        auditEvents.clear();
        auditEvents.addAll(auditSnapshot);
    }

    private <T> ArrayList<T> loadOrEmpty(String logicalFile, JsonDeserializer<T> deserializer)
            throws PersistenceException {
        if (!storageBackend.exists(logicalFile)) {
            // Still call verifyAll/readVerified semantics if orphaned .hmac exists
            storageBackend.readVerified(logicalFile);
            return new ArrayList<>();
        }
        String rawJson = storageBackend.readVerified(logicalFile);
        if (rawJson == null) {
            return new ArrayList<>();
        }
        return deserializer.deserialize(rawJson);
    }

    private static long computeMaxSequence(List<String> ids, String prefix) {
        long max = 0L;
        for (String id : ids) {
            if (id != null && id.startsWith(prefix)) {
                String suffix = id.substring(prefix.length());
                try {
                    long parsed = Long.parseLong(suffix);
                    if (parsed > max) {
                        max = parsed;
                    }
                } catch (NumberFormatException ignored) {
                    // Non-numeric custom ID suffix ignored
                }
            }
        }
        return max;
    }

    private static List<Book> copyBooks(ArrayList<Book> source) {
        return Collections.unmodifiableList(deepCopyBookList(source));
    }

    private static ArrayList<Book> deepCopyBookList(ArrayList<Book> source) {
        ArrayList<Book> copy = new ArrayList<>(source.size());
        for (Book b : source) {
            copy.add(new Book(b));
        }
        return copy;
    }

    private static List<Student> copyStudents(ArrayList<Student> source) {
        return Collections.unmodifiableList(deepCopyStudentList(source));
    }

    private static ArrayList<Student> deepCopyStudentList(ArrayList<Student> source) {
        ArrayList<Student> copy = new ArrayList<>(source.size());
        for (Student s : source) {
            copy.add(new Student(s));
        }
        return copy;
    }

    private static List<LoanRecord> copyLoans(ArrayList<LoanRecord> source) {
        return Collections.unmodifiableList(deepCopyLoanList(source));
    }

    private static ArrayList<LoanRecord> deepCopyLoanList(ArrayList<LoanRecord> source) {
        ArrayList<LoanRecord> copy = new ArrayList<>(source.size());
        for (LoanRecord l : source) {
            copy.add(new LoanRecord(l));
        }
        return copy;
    }

    private static List<StaffUser> copyStaff(ArrayList<StaffUser> source) {
        return Collections.unmodifiableList(deepCopyStaffList(source));
    }

    private static ArrayList<StaffUser> deepCopyStaffList(ArrayList<StaffUser> source) {
        ArrayList<StaffUser> copy = new ArrayList<>(source.size());
        for (StaffUser u : source) {
            copy.add(new StaffUser(u));
        }
        return copy;
    }

    private static ArrayList<AuditEvent> deepCopyAuditList(ArrayList<AuditEvent> source) {
        ArrayList<AuditEvent> copy = new ArrayList<>(source.size());
        for (AuditEvent e : source) {
            copy.add(new AuditEvent(e));
        }
        return copy;
    }

    @FunctionalInterface
    private interface JsonDeserializer<T> {
        ArrayList<T> deserialize(String json) throws PersistenceException;
    }

    private static final class DirtyTracker {
        boolean booksDirty;
        boolean studentsDirty;
        boolean loansDirty;
        boolean staffDirty;
        boolean auditDirty;

        boolean anyDirty() {
            return booksDirty || studentsDirty || loansDirty || staffDirty || auditDirty;
        }
    }

    private final class InternalTransactionContext implements TransactionContext {
        private final DirtyTracker tracker;

        private InternalTransactionContext(DirtyTracker tracker) {
            this.tracker = tracker;
        }

        @Override
        public List<Book> getBooks() {
            return copyBooks(books);
        }

        @Override
        public Optional<Book> findBookById(String bookId) {
            for (Book b : books) {
                if (b.getId().equalsIgnoreCase(bookId)) {
                    return Optional.of(new Book(b));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<Book> findBookByIsbn(String isbn) {
            for (Book b : books) {
                if (b.getIsbn().equalsIgnoreCase(isbn)) {
                    return Optional.of(new Book(b));
                }
            }
            return Optional.empty();
        }

        @Override
        public void saveBook(Book book) {
            Objects.requireNonNull(book, "book must not be null");
            Book clone = new Book(book);
            for (int i = 0; i < books.size(); i++) {
                if (books.get(i).getId().equalsIgnoreCase(clone.getId())) {
                    books.set(i, clone);
                    tracker.booksDirty = true;
                    return;
                }
            }
            books.add(clone);
            tracker.booksDirty = true;
        }

        @Override
        public boolean removeBookById(String bookId) {
            Iterator<Book> it = books.iterator();
            while (it.hasNext()) {
                if (it.next().getId().equalsIgnoreCase(bookId)) {
                    it.remove();
                    tracker.booksDirty = true;
                    return true;
                }
            }
            return false;
        }

        @Override
        public List<Student> getStudents() {
            return copyStudents(students);
        }

        @Override
        public Optional<Student> findStudentById(String studentId) {
            for (Student s : students) {
                if (s.getId().equalsIgnoreCase(studentId)) {
                    return Optional.of(new Student(s));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<Student> findStudentByEmail(String email) {
            for (Student s : students) {
                if (s.getEmail().equalsIgnoreCase(email)) {
                    return Optional.of(new Student(s));
                }
            }
            return Optional.empty();
        }

        @Override
        public void saveStudent(Student student) {
            Objects.requireNonNull(student, "student must not be null");
            Student clone = new Student(student);
            for (int i = 0; i < students.size(); i++) {
                if (students.get(i).getId().equalsIgnoreCase(clone.getId())) {
                    students.set(i, clone);
                    tracker.studentsDirty = true;
                    return;
                }
            }
            students.add(clone);
            tracker.studentsDirty = true;
        }

        @Override
        public boolean removeStudentById(String studentId) {
            Iterator<Student> it = students.iterator();
            while (it.hasNext()) {
                if (it.next().getId().equalsIgnoreCase(studentId)) {
                    it.remove();
                    tracker.studentsDirty = true;
                    return true;
                }
            }
            return false;
        }

        @Override
        public List<LoanRecord> getLoans() {
            return copyLoans(loans);
        }

        @Override
        public Optional<LoanRecord> findLoanById(String loanId) {
            for (LoanRecord l : loans) {
                if (l.getLoanId().equalsIgnoreCase(loanId)) {
                    return Optional.of(new LoanRecord(l));
                }
            }
            return Optional.empty();
        }

        @Override
        public void saveLoan(LoanRecord loan) {
            Objects.requireNonNull(loan, "loan must not be null");
            LoanRecord clone = new LoanRecord(loan);
            for (int i = 0; i < loans.size(); i++) {
                if (loans.get(i).getLoanId().equalsIgnoreCase(clone.getLoanId())) {
                    loans.set(i, clone);
                    tracker.loansDirty = true;
                    return;
                }
            }
            loans.add(clone);
            tracker.loansDirty = true;
        }

        @Override
        public String nextLoanId() {
            loanCounter++;
            return String.format("LOAN-%06d", loanCounter);
        }

        @Override
        public List<StaffUser> getStaffUsers() {
            return copyStaff(staffUsers);
        }

        @Override
        public Optional<StaffUser> findStaffByUsername(String username) {
            for (StaffUser u : staffUsers) {
                if (u.getUsername().equalsIgnoreCase(username)) {
                    return Optional.of(new StaffUser(u));
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<StaffUser> findStaffById(String staffId) {
            for (StaffUser u : staffUsers) {
                if (u.getId().equalsIgnoreCase(staffId)) {
                    return Optional.of(new StaffUser(u));
                }
            }
            return Optional.empty();
        }

        @Override
        public void saveStaffUser(StaffUser staffUser) {
            Objects.requireNonNull(staffUser, "staffUser must not be null");
            StaffUser clone = new StaffUser(staffUser);
            for (int i = 0; i < staffUsers.size(); i++) {
                if (staffUsers.get(i).getId().equalsIgnoreCase(clone.getId())) {
                    staffUsers.set(i, clone);
                    tracker.staffDirty = true;
                    return;
                }
            }
            staffUsers.add(clone);
            tracker.staffDirty = true;
        }

        @Override
        public String nextStaffId() {
            staffCounter++;
            return String.format("STF-%04d", staffCounter);
        }

        @Override
        public void appendAuditEvent(AuditEvent event) {
            Objects.requireNonNull(event, "event must not be null");
            auditEvents.add(new AuditEvent(event));
            if (auditEvents.size() > MAX_AUDIT_EVENTS) {
                auditEvents.remove(0);
            }
            tracker.auditDirty = true;
        }

        @Override
        public String nextAuditEventId() {
            auditCounter++;
            return String.format("AUD-%06d", auditCounter);
        }
    }
}
