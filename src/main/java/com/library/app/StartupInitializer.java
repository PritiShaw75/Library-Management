package com.library.app;

import com.library.exception.PersistenceException;
import com.library.service.LibrarySystemFacade;
import com.library.util.LibraryConfig;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Verifies required workspace directories and HMAC-signed data files at startup,
 * prompting to create any missing files when launched interactively (e.g., from an IDE).
 */
public final class StartupInitializer {
    private static final List<String> STORE_FILES = List.of(
            "books.json",
            "students.json",
            "loans.json",
            "staff.json",
            "audit.json");

    private StartupInitializer() {
    }

    public static List<String> findMissingRuntimeItems(LibraryConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        List<String> missing = new ArrayList<>();
        if (!Files.isDirectory(config.getDataDirectory())) {
            missing.add("data/");
        }
        if (!Files.isDirectory(config.getLogDirectory())) {
            missing.add("logs/");
        }
        if (!Files.isDirectory(config.getExportDirectory())) {
            missing.add("exports/");
        }
        Path dataDir = config.getDataDirectory();
        if (!Files.exists(dataDir.resolve(".integrity.key"))) {
            missing.add("data/.integrity.key");
        }
        for (String store : STORE_FILES) {
            if (!Files.exists(dataDir.resolve(store)) || !Files.exists(dataDir.resolve(store + ".hmac"))) {
                missing.add("data/" + store + " (+ .hmac)");
            }
        }
        return missing;
    }

    public static boolean prepareWorkspace(
            LibrarySystemFacade facade,
            LibraryConfig config,
            boolean interactivePrompt,
            BufferedReader reader,
            PrintWriter out) throws PersistenceException, IOException {
        List<String> missing = findMissingRuntimeItems(config);
        if (missing.isEmpty()) {
            facade.initialize();
            return true;
        }

        if (interactivePrompt) {
            out.println();
            out.println("====================================================================");
            out.println("  LibraBooks - Project Files & Environment Check");
            out.println("====================================================================");
            out.println("  Missing runtime folders/files detected:");
            for (String item : missing) {
                out.println("   - " + item);
            }
            out.println();
            if (!askYesNo(reader, out, "  Create and initialize all missing project files now? [Y/n]: ")) {
                out.println("  Initialization declined. Exiting.");
                out.flush();
                return false;
            }
        }

        createAndInitialize(facade, config, out, interactivePrompt);
        return true;
    }

    public static LaunchChoice promptLaunchMode(BufferedReader reader, PrintWriter out) throws IOException {
        out.println();
        out.println("====================================================================");
        out.println("  Select How to Run LibraBooks");
        out.println("====================================================================");
        out.println("  1. Amazon-style Web Storefront Portal (http://127.0.0.1:8080) [Default]");
        out.println("  2. Terminal CLI Mode");
        out.println("  0. Exit");
        while (true) {
            out.print("Select option [1]: ");
            out.flush();
            String raw = reader.readLine();
            if (raw == null) {
                return LaunchChoice.EXIT;
            }
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || "1".equals(trimmed)) {
                return LaunchChoice.WEB;
            }
            if ("2".equals(trimmed)) {
                return LaunchChoice.CLI;
            }
            if ("0".equals(trimmed)) {
                return LaunchChoice.EXIT;
            }
            out.println("  [!] Enter 1, 2, or 0.");
        }
    }

    private static void createAndInitialize(
            LibrarySystemFacade facade,
            LibraryConfig config,
            PrintWriter out,
            boolean verbose) throws PersistenceException, IOException {
        Files.createDirectories(config.getDataDirectory());
        Files.createDirectories(config.getLogDirectory());
        Files.createDirectories(config.getExportDirectory());

        facade.initialize();
        facade.ensureAllDataFilesCreated();

        if (verbose) {
            out.println("  [ADDED] Directory: " + config.getDataDirectory());
            out.println("  [ADDED] Directory: " + config.getLogDirectory());
            out.println("  [ADDED] Directory: " + config.getExportDirectory());
            out.println("  [ADDED] HMAC key : " + config.getDataDirectory().resolve(".integrity.key"));
            for (String store : STORE_FILES) {
                out.println("  [ADDED] Store    : " + config.getDataDirectory().resolve(store) + " (+ .hmac)");
            }
            out.println("  [OK] Project runtime environment is ready.");
            out.flush();
        }
    }

    private static boolean askYesNo(BufferedReader reader, PrintWriter out, String prompt) throws IOException {
        while (true) {
            out.print(prompt);
            out.flush();
            String raw = reader.readLine();
            if (raw == null) {
                return false;
            }
            String trimmed = raw.trim().toLowerCase(Locale.ROOT);
            if (trimmed.isEmpty() || "y".equals(trimmed) || "yes".equals(trimmed)) {
                return true;
            }
            if ("n".equals(trimmed) || "no".equals(trimmed)) {
                return false;
            }
            out.println("  [!] Please answer 'y' or 'n'.");
        }
    }

    public enum LaunchChoice {
        WEB,
        CLI,
        EXIT
    }
}
