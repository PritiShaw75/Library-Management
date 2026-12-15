package com.library.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Objects;

/**
 * Immutable runtime configuration for storage paths, circulation policies, and security thresholds.
 */
public final class LibraryConfig {
    private final Path dataDirectory;
    private final Path logDirectory;
    private final Path exportDirectory;
    private final int defaultLoanDays;
    private final int maxRenewals;
    private final int renewalExtensionDays;
    private final int defaultStudentBorrowLimit;
    private final BigDecimal dailyFineRate;
    private final int maxFailedLoginAttempts;
    private final Duration lockoutDuration;
    private final Duration sessionTimeout;

    private LibraryConfig(Builder builder) {
        this.dataDirectory = Objects.requireNonNull(builder.dataDirectory, "dataDirectory must not be null")
                .toAbsolutePath().normalize();
        this.logDirectory = Objects.requireNonNull(builder.logDirectory, "logDirectory must not be null")
                .toAbsolutePath().normalize();
        this.exportDirectory = Objects.requireNonNull(builder.exportDirectory, "exportDirectory must not be null")
                .toAbsolutePath().normalize();
        if (builder.defaultLoanDays < 1 || builder.defaultLoanDays > 365) {
            throw new IllegalArgumentException("defaultLoanDays must be between 1 and 365");
        }
        if (builder.maxRenewals < 0 || builder.maxRenewals > 10) {
            throw new IllegalArgumentException("maxRenewals must be between 0 and 10");
        }
        if (builder.renewalExtensionDays < 1 || builder.renewalExtensionDays > 90) {
            throw new IllegalArgumentException("renewalExtensionDays must be between 1 and 90");
        }
        if (builder.defaultStudentBorrowLimit < 1 || builder.defaultStudentBorrowLimit > 50) {
            throw new IllegalArgumentException("defaultStudentBorrowLimit must be between 1 and 50");
        }
        if (builder.dailyFineRate == null || builder.dailyFineRate.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("dailyFineRate must be non-negative");
        }
        if (builder.maxFailedLoginAttempts < 1 || builder.maxFailedLoginAttempts > 20) {
            throw new IllegalArgumentException("maxFailedLoginAttempts must be between 1 and 20");
        }
        if (builder.lockoutDuration == null || builder.lockoutDuration.isNegative() || builder.lockoutDuration.isZero()) {
            throw new IllegalArgumentException("lockoutDuration must be positive");
        }
        if (builder.sessionTimeout == null || builder.sessionTimeout.isNegative() || builder.sessionTimeout.isZero()) {
            throw new IllegalArgumentException("sessionTimeout must be positive");
        }
        this.defaultLoanDays = builder.defaultLoanDays;
        this.maxRenewals = builder.maxRenewals;
        this.renewalExtensionDays = builder.renewalExtensionDays;
        this.defaultStudentBorrowLimit = builder.defaultStudentBorrowLimit;
        this.dailyFineRate = builder.dailyFineRate.setScale(2, RoundingMode.HALF_UP);
        this.maxFailedLoginAttempts = builder.maxFailedLoginAttempts;
        this.lockoutDuration = builder.lockoutDuration;
        this.sessionTimeout = builder.sessionTimeout;
    }

    public static LibraryConfig defaultConfig(Path baseDirectory) {
        Path normalizedBase = Objects.requireNonNull(baseDirectory, "baseDirectory must not be null")
                .toAbsolutePath().normalize();
        return builder()
                .dataDirectory(normalizedBase.resolve("data"))
                .logDirectory(normalizedBase.resolve("logs"))
                .exportDirectory(normalizedBase.resolve("exports"))
                .build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public Path getDataDirectory() {
        return dataDirectory;
    }

    public Path getLogDirectory() {
        return logDirectory;
    }

    public Path getExportDirectory() {
        return exportDirectory;
    }

    public int getDefaultLoanDays() {
        return defaultLoanDays;
    }

    public int getMaxRenewals() {
        return maxRenewals;
    }

    public int getRenewalExtensionDays() {
        return renewalExtensionDays;
    }

    public int getDefaultStudentBorrowLimit() {
        return defaultStudentBorrowLimit;
    }

    public BigDecimal getDailyFineRate() {
        return dailyFineRate;
    }

    public int getMaxFailedLoginAttempts() {
        return maxFailedLoginAttempts;
    }

    public Duration getLockoutDuration() {
        return lockoutDuration;
    }

    public Duration getSessionTimeout() {
        return sessionTimeout;
    }

    public static final class Builder {
        private Path dataDirectory = Path.of("data");
        private Path logDirectory = Path.of("logs");
        private Path exportDirectory = Path.of("exports");
        private int defaultLoanDays = 14;
        private int maxRenewals = 2;
        private int renewalExtensionDays = 7;
        private int defaultStudentBorrowLimit = 5;
        private BigDecimal dailyFineRate = new BigDecimal("0.50");
        private int maxFailedLoginAttempts = 5;
        private Duration lockoutDuration = Duration.ofMinutes(5);
        private Duration sessionTimeout = Duration.ofMinutes(30);

        public Builder dataDirectory(Path dataDirectory) {
            this.dataDirectory = dataDirectory;
            return this;
        }

        public Builder logDirectory(Path logDirectory) {
            this.logDirectory = logDirectory;
            return this;
        }

        public Builder exportDirectory(Path exportDirectory) {
            this.exportDirectory = exportDirectory;
            return this;
        }

        public Builder defaultLoanDays(int defaultLoanDays) {
            this.defaultLoanDays = defaultLoanDays;
            return this;
        }

        public Builder maxRenewals(int maxRenewals) {
            this.maxRenewals = maxRenewals;
            return this;
        }

        public Builder renewalExtensionDays(int renewalExtensionDays) {
            this.renewalExtensionDays = renewalExtensionDays;
            return this;
        }

        public Builder defaultStudentBorrowLimit(int defaultStudentBorrowLimit) {
            this.defaultStudentBorrowLimit = defaultStudentBorrowLimit;
            return this;
        }

        public Builder dailyFineRate(BigDecimal dailyFineRate) {
            this.dailyFineRate = dailyFineRate;
            return this;
        }

        public Builder maxFailedLoginAttempts(int maxFailedLoginAttempts) {
            this.maxFailedLoginAttempts = maxFailedLoginAttempts;
            return this;
        }

        public Builder lockoutDuration(Duration lockoutDuration) {
            this.lockoutDuration = lockoutDuration;
            return this;
        }

        public Builder sessionTimeout(Duration sessionTimeout) {
            this.sessionTimeout = sessionTimeout;
            return this;
        }

        public LibraryConfig build() {
            return new LibraryConfig(this);
        }
    }
}
