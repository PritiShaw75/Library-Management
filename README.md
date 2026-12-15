# Enterprise Library Management System (Java 21)

An industry-grade, thread-safe, security-hardened console Library Management System built in pure Java with zero external dependencies.

## Features
- **Book Catalog Management**: Add books (with real ISBN-10 / ISBN-13 check-digit validation), update metadata, adjust physical copy counts, safely remove books (blocked while copies are loaned), search across ID / normalized ISBN / title / author / category + availability filter, and display available books in aligned ASCII tables.
- **Book Circulation**: Issue books to eligible active students, return books by Loan ID or Student ID + Book ID, renew eligible loans, view active/overdue loans, and compute exact overdue fines (`BigDecimal`, `$0.50/day` default after 14-day loan window).
- **Student Management**: Register students, search & view profiles with active loans and history, update profile details, manage `ACTIVE` / `SUSPENDED` / `GRADUATED` statuses, record fine payments, and guard removal against active loans or unpaid fines.
- **Reports & Audit**: Dashboard summary metrics, safe CSV catalog/loan exports, and immutable audit trail viewer.

## Core Concepts Demonstrated
- **OOP & SOLID**:
  - Abstract base classes `LibraryItem` -> `Book` and `Person` -> `Student` / `StaffUser`
  - Service & repository interfaces (`AuthService`, `BookService`, `StudentService`, `CirculationService`, `ReportAndAuditService`, `LibraryRepository`, `StorageBackend`)
  - Method overriding & method overloading (`searchBooks(ctx, keyword)` vs `searchBooks(ctx, criteria)`)
- **Encapsulation**: `private` fields, domain invariants enforced in constructors and mutators, defensive copy constructors (`Book(Book)`, `Student(Student)`, `LoanRecord(LoanRecord)`), and unmodifiable `List` views returned from `ArrayList` collections.
- **`ArrayList` Backing Store**: Explicitly backed by encapsulated `ArrayList<Book>`, `ArrayList<Student>`, `ArrayList<LoanRecord>`, `ArrayList<StaffUser>`, and `ArrayList<AuditEvent>` inside `ArrayListLibraryRepository` protected by `ReentrantReadWriteLock` and transactional rollback.
- **Constructors**: Parameterized constructors, constructor chaining (`this(...)`, `super(...)`), and copy constructors.
- **Exception Handling**: Typed exception hierarchy (`LibraryException`, `ErrorCode`, `ValidationException`, `EntityNotFoundException`, `DuplicateEntityException`, `BusinessRuleException`, `AuthenticationException`, `AuthorizationException`, `PersistenceException`).

## Security Controls
- **Authentication, Recovery & PBKDF2**: Strong password policy (10+ chars with uppercase, lowercase, digit, special char), `PBKDF2WithHmacSHA256` (210,000 iterations, 16-byte `SecureRandom` per-user salt), constant-time verification (`MessageDigest.isEqual`), `char[]` buffer wiping, brute-force account lockout (5 attempts -> 5-minute lock), 30-minute session inactivity timeout, **Forgot Password** recovery and **Create ID** staff registration via local one-time codes (`data/recovery-code.txt`) or existing Admin approval.
- **Web Security**: Loopback `127.0.0.1` binding, DNS-rebinding `Host` & `Origin` validation, `HttpOnly; SameSite=Strict` cookies, constant-time `X-CSRF-Token` verification, `Content-Security-Policy: default-src 'self'`, `X-Frame-Options: DENY`, and zero-`innerHTML` XSS-safe DOM rendering.
- **RBAC**: `ADMIN`, `LIBRARIAN`, and `ASSISTANT` roles enforced in the service layer and reflected in the CLI and Web UI.
- **Tamper-Evident Atomic Storage**: Custom schema-versioned `JsonCodec` (avoiding insecure Java `ObjectInputStream` deserialization), atomic temp-file-and-move writes, owner-only file permission hardening, and filename-bound `HmacSHA256` verification tags (`.hmac`).
- **Injection & Traversal Defenses**: Rejects ANSI escape / control characters (CWE-117), prevents path traversal on CSV exports (CWE-22), and neutralizes CSV formula prefixes `=`, `+`, `-`, `@` (CWE-1236).

## Project Structure
```text
src/main/java/com/library/
  app/         Main entry point
  cli/         ConsoleIO and interactive LibraryCliApp
  exception/   ErrorCode and typed LibraryException hierarchy
  model/       LibraryItem, Book, Person, Student, StaffUser, LoanRecord, AuditEvent, enums
  repository/  LibraryRepository, ArrayListLibraryRepository, FileStorageBackend, EntityJsonMapper
  security/    PasswordHasher, IntegrityService, InputSanitizer, SecurityContext
  service/     AuthService, BookService, StudentService, CirculationService, ReportAndAuditService, LibrarySystemFacade
  util/        JsonCodec, AppLogger, TableFormatter, LibraryConfig
src/test/java/com/library/test/
  Automated unit, security, concurrency, persistence-rollback, and end-to-end CLI tests
scripts/
  build.ps1, test.ps1, run.ps1, resolve-jdk.ps1
```

## Quick Start (Windows PowerShell / CMD)
- **Web Storefront Portal (Amazon Books-Style UI — Build + Tests + Live Web Server):**
  ```bat
  .\start-web.bat
  ```
  Or in PowerShell:
  ```powershell
  powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\start-web.ps1 -OpenBrowser
  ```
- **Terminal CLI Master Command (Compile + Run All Tests + Launch CLI):**
  ```bat
  .\start.bat
  ```
- **Compile & Run All Automated Tests:**
  ```powershell
  powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\test.ps1
  ```
- **Run Interactive Application (without re-running tests):**
  ```powershell
  .\run.bat
  ```
  Or with a custom storage directory:
  ```powershell
  powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\run.ps1 -BaseDir "E:\library-data"
  ```
- **Compile Only:**
  ```powershell
  powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build.ps1
  ```
- **Build Clean Customer Distribution Package (`dist\LibraBooks-v1.0.0.zip` without local `data/` or `logs/`):**
  ```powershell
  powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\package-release.ps1
  ```

## Valid Sample ISBN-13s for Testing
- `9780134685991` (*Effective Java*)
- `9780132350884` (*Clean Code*)
- `9780201633610` (*Design Patterns*)
- `9780262046305` (*Introduction to Algorithms*)
- `9780134757599` (*Refactoring*)
- `9781449373320` (*Designing Data-Intensive Applications*)
