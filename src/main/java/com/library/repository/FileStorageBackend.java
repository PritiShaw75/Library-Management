package com.library.repository;

import com.library.exception.ErrorCode;
import com.library.exception.PersistenceException;
import com.library.security.IntegrityService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Atomic UTF-8 filesystem storage protected by per-file HMAC-SHA256 integrity tags.
 */
public final class FileStorageBackend implements StorageBackend {
    private final Path dataDirectory;
    private final IntegrityService integrityService;
    private byte[] hmacKey;

    public FileStorageBackend(Path dataDirectory) {
        this.dataDirectory = Objects.requireNonNull(dataDirectory, "dataDirectory must not be null")
                .toAbsolutePath().normalize();
        this.integrityService = new IntegrityService(this.dataDirectory);
    }

    @Override
    public void initialize(List<String> logicalFileNames) throws PersistenceException {
        boolean anyDataPresent = false;
        for (String name : logicalFileNames) {
            Path dataFile = dataDirectory.resolve(name);
            Path tagFile = dataDirectory.resolve(name + ".hmac");
            if (Files.exists(dataFile) || Files.exists(tagFile)) {
                anyDataPresent = true;
                break;
            }
        }
        this.hmacKey = integrityService.loadOrCreateKey(anyDataPresent);
    }

    @Override
    public boolean exists(String logicalFileName) {
        return Files.exists(dataDirectory.resolve(logicalFileName));
    }

    @Override
    public String readVerified(String logicalFileName) throws PersistenceException {
        ensureInitialized();
        Path dataFile = dataDirectory.resolve(logicalFileName);
        Path tagFile = dataDirectory.resolve(logicalFileName + ".hmac");
        if (!Files.exists(dataFile)) {
            if (Files.exists(tagFile)) {
                throw new PersistenceException(
                        ErrorCode.INTEGRITY_VIOLATION,
                        "Signature file exists without data file for '" + logicalFileName + "'.");
            }
            return null;
        }
        if (!Files.exists(tagFile)) {
            throw new PersistenceException(
                    ErrorCode.INTEGRITY_VIOLATION,
                    "Missing HMAC integrity signature for '" + logicalFileName + "'. Possible tampering.");
        }
        try {
            byte[] payloadBytes = Files.readAllBytes(dataFile);
            String tagLine = Files.readString(tagFile, StandardCharsets.UTF_8);
            if (!integrityService.verifyTag(hmacKey, logicalFileName, payloadBytes, tagLine)) {
                throw new PersistenceException(
                        ErrorCode.INTEGRITY_VIOLATION,
                        "Integrity check failed for '" + logicalFileName + "'. File may have been modified externally.");
            }
            return new String(payloadBytes, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new PersistenceException(
                    ErrorCode.PERSISTENCE_ERROR,
                    "Failed to read data file '" + logicalFileName + "'.",
                    ex);
        }
    }

    @Override
    public void writeSignedBatch(Map<String, String> contentsByLogicalFile) throws PersistenceException {
        ensureInitialized();
        if (contentsByLogicalFile == null || contentsByLogicalFile.isEmpty()) {
            return;
        }
        List<PendingMove> staged = new ArrayList<>();
        try {
            Files.createDirectories(dataDirectory);
            for (Map.Entry<String, String> entry : contentsByLogicalFile.entrySet()) {
                String logicalName = entry.getKey();
                byte[] payloadBytes = entry.getValue().getBytes(StandardCharsets.UTF_8);
                String tag = integrityService.computeTag(hmacKey, logicalName, payloadBytes);

                Path dataTarget = dataDirectory.resolve(logicalName);
                Path tagTarget = dataDirectory.resolve(logicalName + ".hmac");
                Path dataTemp = Files.createTempFile(dataDirectory, logicalName + ".", ".tmp");
                Path tagTemp = Files.createTempFile(dataDirectory, logicalName + ".hmac.", ".tmp");

                Files.write(dataTemp, payloadBytes);
                Files.writeString(tagTemp, tag + System.lineSeparator(), StandardCharsets.UTF_8);

                staged.add(new PendingMove(dataTemp, dataTarget));
                staged.add(new PendingMove(tagTemp, tagTarget));
            }
            for (PendingMove move : staged) {
                moveAtomic(move.tempFile, move.targetFile);
                IntegrityService.restrictToOwner(move.targetFile);
            }
        } catch (IOException ex) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Failed to write storage batch.", ex);
        } finally {
            for (PendingMove move : staged) {
                try {
                    Files.deleteIfExists(move.tempFile);
                } catch (IOException ignored) {
                    // Best effort temp cleanup
                }
            }
        }
    }

    @Override
    public void verifyAll(List<String> logicalFileNames) throws PersistenceException {
        ensureInitialized();
        for (String name : logicalFileNames) {
            if (exists(name) || Files.exists(dataDirectory.resolve(name + ".hmac"))) {
                readVerified(name);
            }
        }
    }

    private void ensureInitialized() throws PersistenceException {
        if (hmacKey == null) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Storage backend has not been initialized.");
        }
    }

    private static void moveAtomic(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static final class PendingMove {
        private final Path tempFile;
        private final Path targetFile;

        private PendingMove(Path tempFile, Path targetFile) {
            this.tempFile = tempFile;
            this.targetFile = targetFile;
        }
    }
}
