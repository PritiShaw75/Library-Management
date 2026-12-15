package com.library.util;

import com.library.security.InputSanitizer;
import com.library.security.IntegrityService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Thread-safe structured file logger with log-injection sanitization and size-based rotation.
 */
public final class AppLogger {
    private static final long MAX_LOG_BYTES = 2 * 1024 * 1024;
    private static final DateTimeFormatter TS_FORMAT = DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC);

    private final Path logFile;
    private final Path rotatedLogFile;
    private final Object lock = new Object();

    public AppLogger(Path logDirectory) {
        Path normalizedDir = Objects.requireNonNull(logDirectory, "logDirectory must not be null")
                .toAbsolutePath().normalize();
        this.logFile = normalizedDir.resolve("library.log");
        this.rotatedLogFile = normalizedDir.resolve("library.log.1");
    }

    public void info(String category, String message) {
        write("INFO", category, message, null);
    }

    public void warn(String category, String message) {
        write("WARN", category, message, null);
    }

    public void error(String category, String message, Throwable throwable) {
        write("ERROR", category, message, throwable);
    }

    private void write(String level, String category, String message, Throwable throwable) {
        String safeCategory = InputSanitizer.sanitizeForLog(category);
        String safeMessage = InputSanitizer.sanitizeForLog(message);
        StringBuilder line = new StringBuilder(160);
        line.append(TS_FORMAT.format(Instant.now()))
                .append(" [").append(level).append(']')
                .append(" [").append(safeCategory).append("] ")
                .append(safeMessage);
        if (throwable != null) {
            line.append(" | cause=").append(throwable.getClass().getSimpleName())
                    .append(": ").append(InputSanitizer.sanitizeForLog(throwable.getMessage()));
        }
        line.append(System.lineSeparator());

        synchronized (lock) {
            try {
                Path parent = logFile.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                if (Files.exists(logFile) && Files.size(logFile) >= MAX_LOG_BYTES) {
                    Files.move(logFile, rotatedLogFile, StandardCopyOption.REPLACE_EXISTING);
                }
                boolean createdNew = !Files.exists(logFile);
                Files.writeString(
                        logFile,
                        line.toString(),
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
                if (createdNew) {
                    IntegrityService.restrictToOwner(logFile);
                }
            } catch (IOException ignored) {
                // Logging must never crash primary library operations.
            }
        }
    }
}
