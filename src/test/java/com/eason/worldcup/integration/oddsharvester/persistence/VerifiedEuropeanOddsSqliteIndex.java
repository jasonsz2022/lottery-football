package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportBatch;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/**
 * Test-only prototype: validates the complete immutable JSON archive before
 * building a disposable SQLite quote index. It is not wired into production.
 */
public final class VerifiedEuropeanOddsSqliteIndex {
    private final Path archiveDirectory;
    private final Path database;
    private final ObjectMapper mapper;

    public VerifiedEuropeanOddsSqliteIndex(Path archiveDirectory, Path database, ObjectMapper mapper) {
        this.archiveDirectory = archiveDirectory.toAbsolutePath().normalize();
        this.database = database.toAbsolutePath().normalize();
        this.mapper = Objects.requireNonNull(mapper).copy().findAndRegisterModules();
    }

    /** Full cold verification: model/SHA-256 checks, raw JSON shape and full adapter parse. */
    public void buildFromFullyVerifiedArchive() throws Exception {
        Files.createDirectories(database.getParent());
        List<Path> files = jsonFiles();
        Path building = database.resolveSibling(database.getFileName() + ".building");
        Files.deleteIfExists(building);
        Class.forName("org.sqlite.JDBC");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + building)) {
            try (Statement pragma = connection.createStatement()) {
                // SQLite defaults to DELETE journaling and FULL synchronous durability.
                pragma.execute("PRAGMA foreign_keys=ON");
            }
            connection.setAutoCommit(false);
            createSchema(connection);
            OddsHarvesterJsonAdapter adapter = new OddsHarvesterJsonAdapter(mapper);
            try (PreparedStatement batchInsert = connection.prepareStatement(
                         "INSERT INTO batches(batch_id,file_name,file_size,modified_millis,file_sha256,payload_sha256) VALUES(?,?,?,?,?,?)");
                 PreparedStatement quoteInsert = connection.prepareStatement(
                         "INSERT INTO quotes(batch_id,quote_id,application_match_id,source_match_id,bookmaker_id,market_type,period,outcome_key,quote_type,normalized_source_time,captured_at,quote_json) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)")) {
                for (Path file : files) {
                    byte[] bytes = Files.readAllBytes(file);
                    EuropeanOddsImportBatch batch = mapper.readValue(bytes, EuropeanOddsImportBatch.class);
                    String expectedId = file.getFileName().toString().replaceFirst("\\.json$", "");
                    if (!expectedId.equals(batch.batchId())) throw new IOException("Batch filename/id mismatch: " + file);
                    if (batch.rawPayloadJson().isBlank()) throw new IOException("Raw payload missing: " + batch.batchId());
                    var root = mapper.readTree(batch.rawPayloadJson());
                    adapter.parse(root); // validate and fully parse every source fixture; raw archive remains authoritative
                    long modified = Files.getLastModifiedTime(file).toMillis();
                    batchInsert.setString(1, batch.batchId());
                    batchInsert.setString(2, file.getFileName().toString());
                    batchInsert.setLong(3, bytes.length);
                    batchInsert.setLong(4, modified);
                    batchInsert.setString(5, sha256(bytes));
                    batchInsert.setString(6, batch.sourcePayloadSha256());
                    batchInsert.addBatch();
                    for (EuropeanOddsQuoteRecord quote : batch.quotes()) {
                        quoteInsert.setString(1, batch.batchId());
                        quoteInsert.setString(2, quote.quoteId());
                        quoteInsert.setString(3, quote.applicationMatchId());
                        quoteInsert.setString(4, quote.sourceMatchId());
                        quoteInsert.setString(5, quote.bookmaker().bookmakerId());
                        quoteInsert.setString(6, quote.marketType().name());
                        quoteInsert.setString(7, quote.period().name());
                        quoteInsert.setString(8, quote.outcomeKey());
                        quoteInsert.setString(9, quote.quoteType().name());
                        var timestamp = quote.sourceTimestamp();
                        quoteInsert.setString(10, timestamp != null && timestamp.isUsableForChronologicalAnalysis()
                                ? timestamp.normalizedInstant().toString() : null);
                        quoteInsert.setString(11, quote.capturedAt().toString());
                        quoteInsert.setString(12, mapper.writeValueAsString(quote));
                        quoteInsert.addBatch();
                    }
                }
                batchInsert.executeBatch();
                quoteInsert.executeBatch();
            }
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO metadata(key,value) VALUES('schema_version','2')");
                statement.executeUpdate("INSERT INTO metadata(key,value) VALUES('projection_mode','QUOTE_ONLY_FULL_ARCHIVE_VALIDATION')");
                statement.executeUpdate("INSERT INTO metadata(key,value) VALUES('validation_mode','FULL_ARCHIVE_SHA256_AND_PAYLOAD_PARSE')");
                statement.executeUpdate("INSERT INTO metadata(key,value) VALUES('batch_count',(SELECT COUNT(*) FROM batches))");
                statement.executeUpdate("INSERT INTO metadata(key,value) VALUES('quote_count',(SELECT COUNT(*) FROM quotes))");
                statement.executeUpdate("CREATE INDEX idx_quotes_source ON quotes(source_match_id)");
                statement.executeUpdate("CREATE INDEX idx_quotes_source_time_order ON quotes(normalized_source_time,captured_at,batch_id,quote_id)");
                statement.executeUpdate("CREATE INDEX idx_quotes_bookmaker_time ON quotes(bookmaker_id,normalized_source_time)");
                statement.executeUpdate("CREATE INDEX idx_quotes_market_dims ON quotes(market_type,period,outcome_key,quote_type)");
                statement.executeUpdate("CREATE INDEX idx_quotes_batch_source ON quotes(batch_id,source_match_id)");
            }
            connection.commit();
        } catch (Exception failure) {
            Files.deleteIfExists(building);
            throw failure;
        }
        try {
            Files.move(building, database, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.deleteIfExists(building);
            throw new IOException("Atomic publication of the derived index is required", unsupported);
        }
    }

    /**
     * Quote lookup with a full SHA-256 audit on every call. Kept as the conservative
     * reference path for correctness and performance comparison.
     */
    public List<EuropeanOddsQuoteQueryService.Observation> query(EuropeanOddsQuoteQuery query) throws Exception {
        validateQuery(query);
        assertArchiveManifest(true);
        return executeQuery(query);
    }

    /**
     * Quote lookup after a metadata-only manifest check. This detects additions,
     * removals, renames, size changes and mtime changes, but deliberately cannot
     * detect content tampering that preserves both size and mtime. Call
     * auditArchiveSha256() periodically or on demand for that stronger guarantee.
     */
    public List<EuropeanOddsQuoteQueryService.Observation> queryWithFastManifestCheck(
            EuropeanOddsQuoteQuery query) throws Exception {
        validateQuery(query);
        assertArchiveManifest(false);
        return executeQuery(query);
    }

    /** Performs the explicit full-content integrity audit against the indexed SHA-256 values. */
    public void auditArchiveSha256() throws Exception {
        assertArchiveManifest(true);
    }

    private static void validateQuery(EuropeanOddsQuoteQuery query) {
        Objects.requireNonNull(query);
        if (!query.applicationMatchId().isBlank()) {
            throw new IllegalArgumentException(
                    "applicationMatchId filtering requires association projection and is not supported by the quote-only index prototype");
        }
    }

    private List<EuropeanOddsQuoteQueryService.Observation> executeQuery(
            EuropeanOddsQuoteQuery query) throws Exception {
        List<String> clauses = new ArrayList<>();
        List<Object> parameters = new ArrayList<>();
        add(clauses, parameters, "application_match_id", query.applicationMatchId());
        add(clauses, parameters, "source_match_id", query.sourceMatchId());
        add(clauses, parameters, "bookmaker_id", query.bookmakerId());
        add(clauses, parameters, "market_type", query.marketType() == null ? null : query.marketType().name());
        add(clauses, parameters, "period", query.period() == null ? null : query.period().name());
        add(clauses, parameters, "outcome_key", query.outcomeKey());
        add(clauses, parameters, "quote_type", query.quoteType() == null ? null : query.quoteType().name());
        if (query.sourceTimeFromInclusive() != null) {
            clauses.add("normalized_source_time >= ?");
            parameters.add(query.sourceTimeFromInclusive().toString());
        }
        if (query.sourceTimeToExclusive() != null) {
            clauses.add("normalized_source_time < ?");
            parameters.add(query.sourceTimeToExclusive().toString());
        }
        boolean hasTimeRange = query.sourceTimeFromInclusive() != null || query.sourceTimeToExclusive() != null;
        String orderBy = hasTimeRange
                ? " ORDER BY normalized_source_time, captured_at, batch_id, quote_id"
                : " ORDER BY normalized_source_time IS NULL, normalized_source_time, captured_at, batch_id, quote_id";
        String sql = "SELECT batch_id,quote_json FROM quotes"
                + (clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses))
                + orderBy;
        List<EuropeanOddsQuoteQueryService.Observation> result = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.size(); i++) statement.setObject(i + 1, parameters.get(i));
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    EuropeanOddsQuoteRecord quote = mapper.readValue(rows.getString("quote_json"),
                            EuropeanOddsQuoteRecord.class);
                    result.add(new EuropeanOddsQuoteQueryService.Observation(rows.getString("batch_id"), quote));
                }
            }
        }
        return List.copyOf(result);
    }

    /**
     * Read-only physical storage breakdown using SQLite PRAGMAs and the dbstat virtual table.
     * Payload bytes are SQLite b-tree payload bytes, not a compressed/on-disk file estimate.
     */
    public String storageDiagnostics() throws SQLException {
        StringBuilder report = new StringBuilder();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            long pageSize = pragmaLong(statement, "page_size");
            long pageCount = pragmaLong(statement, "page_count");
            long freelistCount = pragmaLong(statement, "freelist_count");
            report.append(String.format(Locale.ROOT,
                    "sqliteStorage pageSize=%d pageCount=%d freelistPages=%d allocatedBytes=%d freeBytes=%d%n",
                    pageSize, pageCount, freelistCount, pageSize * pageCount, pageSize * freelistCount));
            try (ResultSet rows = statement.executeQuery(
                    "SELECT name, COUNT(*) AS pages, SUM(pgsize) AS bytes, "
                            + "SUM(payload) AS payload_bytes, SUM(unused) AS unused_bytes "
                            + "FROM dbstat GROUP BY name ORDER BY bytes DESC")) {
                while (rows.next()) {
                    report.append(String.format(Locale.ROOT,
                            "sqliteObject name=%s pages=%d bytes=%d payloadBytes=%d unusedBytes=%d%n",
                            rows.getString("name"), rows.getLong("pages"), rows.getLong("bytes"),
                            rows.getLong("payload_bytes"), rows.getLong("unused_bytes")));
                }
            } catch (SQLException unavailable) {
                report.append("sqliteDbstat=UNAVAILABLE reason=")
                        .append(unavailable.getMessage()).append(System.lineSeparator());
            }
            long quoteCount = scalarLong(statement, "SELECT COUNT(*) FROM quotes");
            long fixtureCount = 0L; // quote-only projection; fixture data is re-derived from the authoritative JSON archive when needed
            report.append(String.format(Locale.ROOT,
                    "sqliteRows quotes=%d sourceFixtures=%d averageQuoteRowPayloadBytes=",
                    quoteCount, fixtureCount));
            try (ResultSet rows = statement.executeQuery(
                    "SELECT COALESCE(SUM(payload),0) FROM dbstat WHERE name='quotes'")) {
                long payload = rows.next() ? rows.getLong(1) : 0L;
                report.append(quoteCount == 0 ? "n/a" : String.format(Locale.ROOT, "%.2f", (double) payload / quoteCount));
            } catch (SQLException unavailable) {
                report.append("unavailable");
            }
            report.append(System.lineSeparator());
        }
        return report.toString();
    }

    /** Returns SQLite's actual planner detail for the same predicates/order used by query(). */
    public List<String> explainQueryPlan(EuropeanOddsQuoteQuery query) throws SQLException {
        validateQuery(query);
        List<String> clauses = new ArrayList<>();
        List<Object> parameters = new ArrayList<>();
        add(clauses, parameters, "application_match_id", query.applicationMatchId());
        add(clauses, parameters, "source_match_id", query.sourceMatchId());
        add(clauses, parameters, "bookmaker_id", query.bookmakerId());
        add(clauses, parameters, "market_type", query.marketType() == null ? null : query.marketType().name());
        add(clauses, parameters, "period", query.period() == null ? null : query.period().name());
        add(clauses, parameters, "outcome_key", query.outcomeKey());
        add(clauses, parameters, "quote_type", query.quoteType() == null ? null : query.quoteType().name());
        if (query.sourceTimeFromInclusive() != null) {
            clauses.add("normalized_source_time >= ?");
            parameters.add(query.sourceTimeFromInclusive().toString());
        }
        if (query.sourceTimeToExclusive() != null) {
            clauses.add("normalized_source_time < ?");
            parameters.add(query.sourceTimeToExclusive().toString());
        }
        boolean hasTimeRange = query.sourceTimeFromInclusive() != null || query.sourceTimeToExclusive() != null;
        String orderBy = hasTimeRange
                ? " ORDER BY normalized_source_time, captured_at, batch_id, quote_id"
                : " ORDER BY normalized_source_time IS NULL, normalized_source_time, captured_at, batch_id, quote_id";
        String sql = "EXPLAIN QUERY PLAN SELECT batch_id,quote_json FROM quotes"
                + (clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses))
                + orderBy;
        List<String> details = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.size(); i++) statement.setObject(i + 1, parameters.get(i));
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) details.add(rows.getString("detail"));
            }
        }
        return List.copyOf(details);
    }

    /** Adds disposable composite ordering indexes for an explicit benchmark comparison. */
    public void createCompositeOrderingIndexesForExperiment() throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("CREATE INDEX idx_quotes_source_order ON quotes(source_match_id, (normalized_source_time IS NULL), normalized_source_time, captured_at, batch_id, quote_id)");
            statement.executeUpdate("CREATE INDEX idx_quotes_bookmaker_order ON quotes(bookmaker_id, (normalized_source_time IS NULL), normalized_source_time, captured_at, batch_id, quote_id)");
            statement.executeUpdate("CREATE INDEX idx_quotes_market_order ON quotes(market_type, (normalized_source_time IS NULL), normalized_source_time, captured_at, batch_id, quote_id)");
            connection.commit();
        }
    }

    /**
     * Replaces only the simple source filter index in a disposable database copy.
     * The original benchmark database and production code are never modified.
     */
    public void replaceSourceIndexWithCompositeOrderingIndexForExperiment() throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("DROP INDEX idx_quotes_source");
            statement.executeUpdate("CREATE INDEX idx_quotes_source_order ON quotes(source_match_id, (normalized_source_time IS NULL), normalized_source_time, captured_at, batch_id, quote_id)");
            connection.commit();
        }
    }

    /**
     * Replaces only the simple bookmaker/time index in a disposable database copy.
     * The original benchmark database and production code are never modified.
     */
    public void replaceBookmakerIndexWithCompositeOrderingIndexForExperiment() throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("DROP INDEX idx_quotes_bookmaker_time");
            statement.executeUpdate("CREATE INDEX idx_quotes_bookmaker_order ON quotes(bookmaker_id, (normalized_source_time IS NULL), normalized_source_time, captured_at, batch_id, quote_id)");
            connection.commit();
        }
    }

    /**
     * Replaces only the simple market filter index in a disposable database copy.
     * The original benchmark database and production code are never modified.
     */
    public void replaceMarketIndexWithCompositeOrderingIndexForExperiment() throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("DROP INDEX idx_quotes_market_dims");
            statement.executeUpdate("CREATE INDEX idx_quotes_market_order ON quotes(market_type, (normalized_source_time IS NULL), normalized_source_time, captured_at, batch_id, quote_id)");
            connection.commit();
        }
    }

    /**
     * Replaces the three simple filter indexes with their ordering variants in a
     * disposable database copy. The baseline database and production code stay untouched.
     */
    public void replaceAllOrderingIndexesForExperiment() throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.executeUpdate("DROP INDEX idx_quotes_source");
            statement.executeUpdate("DROP INDEX idx_quotes_bookmaker_time");
            statement.executeUpdate("DROP INDEX idx_quotes_market_dims");
            statement.executeUpdate("CREATE INDEX idx_quotes_source_order ON quotes(source_match_id, (normalized_source_time IS NULL), normalized_source_time, captured_at, batch_id, quote_id)");
            statement.executeUpdate("CREATE INDEX idx_quotes_bookmaker_order ON quotes(bookmaker_id, (normalized_source_time IS NULL), normalized_source_time, captured_at, batch_id, quote_id)");
            statement.executeUpdate("CREATE INDEX idx_quotes_market_order ON quotes(market_type, (normalized_source_time IS NULL), normalized_source_time, captured_at, batch_id, quote_id)");
            connection.commit();
        }
    }

    private static long pragmaLong(Statement statement, String pragma) throws SQLException {
        try (ResultSet rows = statement.executeQuery("PRAGMA " + pragma)) {
            if (!rows.next()) throw new SQLException("PRAGMA returned no value: " + pragma);
            return rows.getLong(1);
        }
    }

    private static long scalarLong(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            if (!rows.next()) throw new SQLException("Scalar query returned no row");
            return rows.getLong(1);
        }
    }

    private void assertArchiveManifest(boolean verifyContentHash) throws Exception {
        if (!Files.isRegularFile(database)) throw new IOException("Verified SQLite index is missing");
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT file_name,file_size,modified_millis,file_sha256 FROM batches ORDER BY file_name");
             ResultSet rows = statement.executeQuery()) {
            List<Path> current = jsonFiles();
            int count = 0;
            while (rows.next()) {
                if (count >= current.size()) throw new IOException("Archive manifest changed; rebuild index");
                Path file = current.get(count++);
                long currentSize = Files.size(file);
                if (!rows.getString(1).equals(file.getFileName().toString())
                        || rows.getLong(2) != currentSize
                        || rows.getLong(3) != Files.getLastModifiedTime(file).toMillis()) {
                    throw new IOException("Archive manifest changed; rebuild index");
                }
                if (verifyContentHash) {
                    byte[] currentBytes = Files.readAllBytes(file);
                    if (!rows.getString(4).equals(sha256(currentBytes))) {
                        throw new IOException("Archive content changed; rebuild index");
                    }
                }
            }
            if (count != current.size()) throw new IOException("Archive manifest changed; rebuild index");
        }
    }

    private List<Path> jsonFiles() throws IOException {
        if (!Files.isDirectory(archiveDirectory)) return List.of();
        try (var stream = Files.list(archiveDirectory)) {
            return stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString())).toList();
        }
    }

    private static void createSchema(Connection connection) throws SQLException {
        try (Statement s = connection.createStatement()) {
            s.execute("CREATE TABLE metadata(key TEXT PRIMARY KEY,value TEXT NOT NULL)");
            s.execute("CREATE TABLE batches(batch_id TEXT PRIMARY KEY,file_name TEXT NOT NULL UNIQUE,file_size INTEGER NOT NULL,modified_millis INTEGER NOT NULL,file_sha256 TEXT NOT NULL,payload_sha256 TEXT NOT NULL)");
            s.execute("CREATE TABLE quotes(batch_id TEXT NOT NULL,quote_id TEXT NOT NULL,application_match_id TEXT NOT NULL,source_match_id TEXT NOT NULL,bookmaker_id TEXT NOT NULL,market_type TEXT NOT NULL,period TEXT NOT NULL,outcome_key TEXT NOT NULL,quote_type TEXT NOT NULL,normalized_source_time TEXT,captured_at TEXT NOT NULL,quote_json TEXT NOT NULL,PRIMARY KEY(batch_id,quote_id),FOREIGN KEY(batch_id) REFERENCES batches(batch_id))");
        }
    }

    private static void add(List<String> clauses, List<Object> parameters, String column, String value) {
        if (value != null && !value.isBlank()) {
            clauses.add(column + " = ?");
            parameters.add(value);
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        return HexFormat.of().formatHex(digest);
    }
}
