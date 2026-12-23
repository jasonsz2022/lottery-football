package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportBatch;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Isolated append-only JSON archive. Deliberately not a Spring bean and not
 * connected to DataRepository or prediction execution in PR A.
 */
public final class EuropeanOddsBatchArchive {
    private static final ConcurrentMap<Path, Object> JVM_LOCKS = new ConcurrentHashMap<>();

    private final ObjectMapper mapper;
    private final Path archiveDirectory;

    public EuropeanOddsBatchArchive(ObjectMapper mapper, Path archiveDirectory) {
        if (mapper == null) throw new IllegalArgumentException("mapper must not be null");
        if (archiveDirectory == null) throw new IllegalArgumentException("archiveDirectory must not be null");
        this.mapper = mapper.copy().findAndRegisterModules();
        this.archiveDirectory = archiveDirectory.toAbsolutePath().normalize();
    }

    /** Publishes a complete batch with an atomic rename; an existing ID is never overwritten. */
    public Path append(EuropeanOddsImportBatch batch) throws IOException {
        if (batch == null) throw new IllegalArgumentException("batch must not be null");
        Files.createDirectories(archiveDirectory);
        Path target = resolveBatchPath(batch.batchId());
        Path lockPath = archiveDirectory.resolve(batch.batchId() + ".lock");
        Object monitor = JVM_LOCKS.computeIfAbsent(target, ignored -> new Object());

        synchronized (monitor) {
            try (FileChannel channel = FileChannel.open(
                    lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock ignored = channel.lock()) {
                if (Files.exists(target)) throw new FileAlreadyExistsException(target.toString());
                Path temporary = Files.createTempFile(archiveDirectory, "." + batch.batchId() + "-", ".tmp");
                try {
                    mapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), batch);
                    try {
                        return Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException ex) {
                        throw new IOException("Atomic archive publication is not supported by this filesystem", ex);
                    }
                } finally {
                    Files.deleteIfExists(temporary);
                }
            }
        }
    }

    public Optional<EuropeanOddsImportBatch> read(String batchId) throws IOException {
        requireReadableArchiveDirectory();
        Path path = resolveBatchPath(batchId);
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Archive batch path is not a regular, non-symlink file: " + path.getFileName());
        }
        return Optional.of(readAndVerify(path, batchId));
    }

    public List<EuropeanOddsImportBatch> readAll() throws IOException {
        requireReadableArchiveDirectory();
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(archiveDirectory, "*.json")) {
            for (Path path : stream) {
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Archive JSON entry is not a regular, non-symlink file: "
                            + path.getFileName());
                }
                files.add(path);
            }
        }
        files.sort(Comparator.comparing(path -> path.getFileName().toString()));

        List<EuropeanOddsImportBatch> batches = new ArrayList<>();
        Set<String> batchIds = new HashSet<>();
        for (Path path : files) {
            String filename = path.getFileName().toString();
            String filenameBatchId = filename.substring(0, filename.length() - ".json".length());
            try {
                resolveBatchPath(filenameBatchId);
            } catch (IllegalArgumentException invalidFilename) {
                throw new IOException("Archive contains an invalid batch filename: " + filename, invalidFilename);
            }
            EuropeanOddsImportBatch batch = mapper.readValue(path.toFile(), EuropeanOddsImportBatch.class);
            if (batch == null) {
                throw new IOException("Archive entry contains a null batch: " + filename);
            }
            if (!batchIds.add(batch.batchId())) {
                throw new IOException("Archive contains duplicate internal batchId: " + batch.batchId());
            }
            if (!filenameBatchId.equals(batch.batchId())) {
                throw new IOException("Archive filename/batchId mismatch for " + filename
                        + ": expected " + filenameBatchId + " but found " + batch.batchId());
            }
            batches.add(batch);
        }
        return List.copyOf(batches);
    }

    private void requireReadableArchiveDirectory() throws IOException {
        if (!Files.exists(archiveDirectory, LinkOption.NOFOLLOW_LINKS)) {
            throw new java.nio.file.NoSuchFileException(archiveDirectory.toString(),
                    null, "OddsHarvester archive directory is missing; refusing to treat it as an empty archive");
        }
        if (!Files.isDirectory(archiveDirectory, LinkOption.NOFOLLOW_LINKS)) {
            throw new java.nio.file.NotDirectoryException(archiveDirectory.toString());
        }
    }

    private EuropeanOddsImportBatch readAndVerify(Path path, String expectedBatchId) throws IOException {
        EuropeanOddsImportBatch batch = mapper.readValue(path.toFile(), EuropeanOddsImportBatch.class);
        if (batch == null || !expectedBatchId.equals(batch.batchId())) {
            throw new IOException("Archive filename/batchId mismatch for " + path.getFileName()
                    + ": expected " + expectedBatchId + " but found "
                    + (batch == null ? "null batch" : batch.batchId()));
        }
        return batch;
    }

    private Path resolveBatchPath(String batchId) {
        if (batchId == null || !batchId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("batchId must be a safe 1-128 character identifier");
        Path path = archiveDirectory.resolve(batchId + ".json").normalize();
        if (!path.getParent().equals(archiveDirectory))
            throw new IllegalArgumentException("batchId resolves outside the archive directory");
        return path;
    }
}
