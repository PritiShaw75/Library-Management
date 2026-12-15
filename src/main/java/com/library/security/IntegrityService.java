package com.library.security;

import com.library.exception.ErrorCode;
import com.library.exception.PersistenceException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.UserPrincipal;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Provides HMAC-SHA256 tamper detection, atomic file writes, and owner-only file permission hardening.
 */
public final class IntegrityService {
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String KEY_FILE_NAME = ".integrity.key";
    private static final String TAG_PREFIX = "v1:";
    private static final int KEY_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final Path dataDirectory;

    public IntegrityService(Path dataDirectory) {
        this.dataDirectory = dataDirectory.toAbsolutePath().normalize();
    }

    public byte[] loadOrCreateKey(boolean existingSignedDataPresent) throws PersistenceException {
        Path keyFile = dataDirectory.resolve(KEY_FILE_NAME);
        try {
            Files.createDirectories(dataDirectory);
            if (Files.exists(keyFile)) {
                String encoded = Files.readString(keyFile, StandardCharsets.UTF_8).trim();
                byte[] decoded = Base64.getDecoder().decode(encoded);
                if (decoded.length != KEY_BYTES) {
                    throw new PersistenceException(
                            ErrorCode.INTEGRITY_VIOLATION,
                            "Integrity key length is invalid; storage cannot be trusted.");
                }
                return decoded;
            }
            if (existingSignedDataPresent) {
                throw new PersistenceException(
                        ErrorCode.INTEGRITY_VIOLATION,
                        "Persisted data exists without an integrity key (.integrity.key). Refusing unverified load.");
            }
            byte[] key = new byte[KEY_BYTES];
            SECURE_RANDOM.nextBytes(key);
            String encoded = Base64.getEncoder().encodeToString(key);
            atomicWriteString(keyFile, encoded);
            restrictToOwner(keyFile);
            return key;
        } catch (IllegalArgumentException ex) {
            throw new PersistenceException(ErrorCode.INTEGRITY_VIOLATION, "Integrity key is malformed.", ex);
        } catch (IOException ex) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Failed to initialize integrity key.", ex);
        }
    }

    public String computeTag(byte[] key, String logicalFileName, byte[] payloadBytes) throws PersistenceException {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(key, HMAC_ALGORITHM));
            mac.update(logicalFileName.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '\n');
            byte[] digest = mac.doFinal(payloadBytes);
            return TAG_PREFIX + Base64.getEncoder().encodeToString(digest);
        } catch (GeneralSecurityException ex) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Failed to compute HMAC tag.", ex);
        }
    }

    public boolean verifyTag(byte[] key, String logicalFileName, byte[] payloadBytes, String tagLine)
            throws PersistenceException {
        if (tagLine == null) {
            return false;
        }
        String trimmed = tagLine.trim();
        if (!trimmed.startsWith(TAG_PREFIX)) {
            return false;
        }
        String expected = computeTag(key, logicalFileName, payloadBytes);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                trimmed.getBytes(StandardCharsets.UTF_8));
    }

    public static void atomicWriteString(Path targetFile, String content) throws IOException {
        Path parent = targetFile.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tempFile = Files.createTempFile(parent, targetFile.getFileName().toString() + ".", ".tmp");
        try {
            Files.writeString(tempFile, content, StandardCharsets.UTF_8);
            try {
                Files.move(tempFile, targetFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    public static void restrictToOwner(Path path) {
        try {
            if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
                Set<PosixFilePermission> perms = EnumSet.of(
                        PosixFilePermission.OWNER_READ,
                        PosixFilePermission.OWNER_WRITE);
                Files.setPosixFilePermissions(path, perms);
                return;
            }
            AclFileAttributeView aclView = Files.getFileAttributeView(path, AclFileAttributeView.class);
            if (aclView != null) {
                UserPrincipal owner = aclView.getOwner();
                AclEntry entry = AclEntry.newBuilder()
                        .setType(AclEntryType.ALLOW)
                        .setPrincipal(owner)
                        .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                        .build();
                aclView.setAcl(Collections.singletonList(entry));
            }
        } catch (IOException | UnsupportedOperationException | SecurityException ignored) {
            // Best-effort hardening across filesystems; do not crash if ACL modification is restricted.
        }
    }
}
