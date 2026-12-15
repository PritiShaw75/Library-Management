package com.library.test;

import com.library.security.SecurityContext;
import com.library.service.LibrarySystemFacade;
import com.library.util.LibraryConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * Shared test fixtures including deterministic clock control and isolated temp directories.
 */
public final class TestHarness {
    private TestHarness() {
    }

    public static Path createTempWorkspace(String prefix) throws IOException {
        return Files.createTempDirectory("lms-test-" + prefix + "-");
    }

    public static void deleteDirectoryQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best-effort cleanup
                }
            });
        } catch (IOException ignored) {
            // Best-effort cleanup
        }
    }

    public static LibrarySystemFacade createInitializedFacade(Path baseDir, Clock clock) throws Exception {
        LibraryConfig config = LibraryConfig.defaultConfig(baseDir);
        LibrarySystemFacade facade = new LibrarySystemFacade(config, clock);
        facade.initialize();
        return facade;
    }

    public static SecurityContext bootstrapAndLoginAdmin(LibrarySystemFacade facade) throws Exception {
        facade.auth().bootstrapInitialAdmin(
                "admin",
                "System Administrator",
                "admin@library.edu",
                "+15550001111",
                "Admin@123456!".toCharArray());
        return facade.auth().login("admin", "Admin@123456!".toCharArray());
    }

    /**
     * Thread-safe mutable clock for deterministic date/time testing.
     */
    public static final class MutableClock extends Clock {
        private volatile Instant instant;
        private final ZoneId zone;

        public MutableClock(Instant initialInstant) {
            this(initialInstant, ZoneOffset.UTC);
        }

        public MutableClock(Instant initialInstant, ZoneId zone) {
            this.instant = initialInstant;
            this.zone = zone;
        }

        public void advanceDays(long days) {
            this.instant = this.instant.plus(Duration.ofDays(days));
        }

        public void advance(Duration duration) {
            this.instant = this.instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
