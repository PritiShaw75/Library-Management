package com.library.test;

import com.library.cli.ConsoleIO;
import com.library.cli.LibraryCliApp;
import com.library.service.LibrarySystemFacade;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * End-to-end interactive CLI script test driving setup, book catalog, circulation, students, and CSV export.
 */
public final class EndToEndCliTest {
    public static void runAll() throws Exception {
        Path temp = TestHarness.createTempWorkspace("e2e-cli");
        try {
            TestHarness.MutableClock clock = new TestHarness.MutableClock(Instant.parse("2026-06-01T10:00:00Z"));
            LibrarySystemFacade facade = TestHarness.createInitializedFacade(temp, clock);

            String script = String.join("\n", List.of(
                    // First-run setup
                    "admin",
                    "Chief Librarian",
                    "admin@library.edu",
                    "+15551234567",
                    "StrongPass@2026!",
                    "StrongPass@2026!",
                    "y", // seed sample catalog (6 books + 3 students)
                    // Main menu -> 1: Book Catalog
                    "1",
                    "1", // Display Available Books
                    "2", "Bloch", "", "1", // Search Books
                    "4", "BK-2001", "9780201616224", "The Pragmatic Programmer", "Andrew Hunt", "Software", "1999", "3", // Add Book
                    "0", // Back to main
                    // Main menu -> 2: Circulation
                    "2",
                    "1", "STU-1001", "BK-2001", // Issue book
                    "4", // View Active Loans
                    "2", "2", "STU-1001", "BK-2001", // Return by Student+Book
                    "0", // Back to main
                    // Main menu -> 3: Students
                    "3",
                    "4", "STU-2001", "Neha Kulkarni", "neha@university.edu", "+919876543299", "AI", "2025", "4", // Register
                    "3", "STU-2001", // View Student Profile
                    "0", // Back to main
                    // Main menu -> 4: Reports & Security
                    "4",
                    "1", // Summary
                    "2", "e2e_catalog.csv", // Export CSV
                    "7", // Verify HMAC Integrity
                    "0", // Back to main
                    // Main menu -> 0: Exit
                    "0"
            )) + "\n";

            StringWriter outputBuffer = new StringWriter();
            ConsoleIO io = new ConsoleIO(
                    new BufferedReader(new StringReader(script)),
                    new PrintWriter(outputBuffer, true),
                    null);
            LibraryCliApp app = new LibraryCliApp(facade, io);
            int exitCode = app.run();

            String consoleOutput = outputBuffer.toString();
            Assert.assertEquals(0, exitCode, "CLI must exit with code 0. Output:\n" + consoleOutput);
            Assert.assertFalse(consoleOutput.contains("[ERROR"), "Unexpected error in E2E CLI flow:\n" + consoleOutput);
            Assert.assertTrue(consoleOutput.contains("The Pragmatic Programmer"), "Added book missing from CLI output");
            Assert.assertTrue(consoleOutput.contains("Book issued successfully!"), "Issue confirmation missing");
            Assert.assertTrue(consoleOutput.contains("Book returned successfully!"), "Return confirmation missing");
            Assert.assertTrue(consoleOutput.contains("Neha Kulkarni"), "Registered student profile missing");
            Assert.assertTrue(consoleOutput.contains("HMAC-SHA256 verification passed"), "Integrity verification missing");

            Path exportedCsv = temp.resolve("exports").resolve("e2e_catalog.csv");
            Assert.assertTrue(Files.exists(exportedCsv), "Exported CSV file must exist");
            String csvText = Files.readString(exportedCsv, StandardCharsets.UTF_8);
            Assert.assertTrue(csvText.contains("BK-2001"), "Exported CSV must contain BK-2001");
        } finally {
            TestHarness.deleteDirectoryQuietly(temp);
        }
    }
}
