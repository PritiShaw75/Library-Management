package com.library.repository;

import com.library.exception.PersistenceException;

import java.util.List;
import java.util.Map;

/**
 * Storage abstraction for reading, writing, and verifying persisted repository snapshots.
 */
public interface StorageBackend {
    void initialize(List<String> logicalFileNames) throws PersistenceException;

    boolean exists(String logicalFileName);

    String readVerified(String logicalFileName) throws PersistenceException;

    void writeSignedBatch(Map<String, String> contentsByLogicalFile) throws PersistenceException;

    void verifyAll(List<String> logicalFileNames) throws PersistenceException;
}
