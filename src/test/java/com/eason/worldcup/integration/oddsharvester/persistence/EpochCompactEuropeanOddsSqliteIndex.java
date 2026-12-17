package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.sql.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Test-only experiment that stores exact Instants as (epoch_second,nano) integer pairs.
 * It only transforms a disposable copy of the verified SQLite projection.
 */
public final class EpochCompactEuropeanOddsSqliteIndex {
    private final Path database;
    private final ObjectMapper mapper;

    public EpochCompactEuropeanOddsSqliteIndex(Path database, ObjectMapper mapper) {
        this.database = database.toAbsolutePath().normalize();
        this.mapper = Objects.requireNonNull(mapper).copy().findAndRegisterModules();
    }

    /** Rebuilds the three ordering indexes with exact integer timestamp pairs. */
    public void replaceAllOrderingIndexesForExperiment() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database)) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("ALTER TABLE quotes ADD COLUMN source_epoch_second INTEGER");
                statement.executeUpdate("ALTER TABLE quotes ADD COLUMN source_epoch_nano INTEGER");
                statement.executeUpdate("ALTER TABLE quotes ADD COLUMN captured_epoch_second INTEGER");
                statement.executeUpdate("ALTER TABLE quotes ADD COLUMN captured_epoch_nano INTEGER");
            }

            record TimestampRow(String batchId, String quoteId, String sourceTime, String capturedAt) {}
            List<TimestampRow> rows = new ArrayList<>();
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery(
                         "SELECT batch_id,quote_id,normalized_source_time,captured_at FROM quotes")) {
                while (result.next()) {
                    rows.add(new TimestampRow(result.getString(1), result.getString(2),
                            result.getString(3), result.getString(4)));
                }
            }
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE quotes SET source_epoch_second=?,source_epoch_nano=?,captured_epoch_second=?,captured_epoch_nano=? WHERE batch_id=? AND quote_id=?")) {
                for (TimestampRow row : rows) {
                    if (row.sourceTime() == null) {
                        update.setNull(1, Types.BIGINT);
                        update.setNull(2, Types.INTEGER);
                    } else {
                        Instant source = Instant.parse(row.sourceTime());
                        update.setLong(1, source.getEpochSecond());
                        update.setInt(2, source.getNano());
                    }
                    Instant captured = Instant.parse(row.capturedAt());
                    update.setLong(3, captured.getEpochSecond());
                    update.setInt(4, captured.getNano());
                    update.setString(5, row.batchId());
                    update.setString(6, row.quoteId());
                    update.addBatch();
                }
                update.executeBatch();
            }
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DROP INDEX idx_quotes_source");
                statement.executeUpdate("DROP INDEX idx_quotes_bookmaker_time");
                statement.executeUpdate("DROP INDEX idx_quotes_market_dims");
                statement.executeUpdate("CREATE INDEX idx_quotes_source_epoch_order ON quotes(source_match_id,(source_epoch_second IS NULL),source_epoch_second,source_epoch_nano,captured_epoch_second,captured_epoch_nano,batch_id,quote_id)");
                statement.executeUpdate("CREATE INDEX idx_quotes_bookmaker_epoch_order ON quotes(bookmaker_id,(source_epoch_second IS NULL),source_epoch_second,source_epoch_nano,captured_epoch_second,captured_epoch_nano,batch_id,quote_id)");
                statement.executeUpdate("CREATE INDEX idx_quotes_market_epoch_order ON quotes(market_type,(source_epoch_second IS NULL),source_epoch_second,source_epoch_nano,captured_epoch_second,captured_epoch_nano,batch_id,quote_id)");
            }
            connection.commit();
        }
    }

    public List<EuropeanOddsQuoteQueryService.Observation> query(EuropeanOddsQuoteQuery query) throws Exception {
        QuerySql prepared = buildQuery(query, false);
        List<EuropeanOddsQuoteQueryService.Observation> result = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             PreparedStatement statement = connection.prepareStatement(prepared.sql())) {
            bind(statement, prepared.parameters());
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    EuropeanOddsQuoteRecord quote = mapper.readValue(rows.getString("quote_json"), EuropeanOddsQuoteRecord.class);
                    result.add(new EuropeanOddsQuoteQueryService.Observation(rows.getString("batch_id"), quote));
                }
            }
        }
        return List.copyOf(result);
    }

    public List<String> explainQueryPlan(EuropeanOddsQuoteQuery query) throws SQLException {
        QuerySql prepared = buildQuery(query, true);
        List<String> details = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             PreparedStatement statement = connection.prepareStatement(prepared.sql())) {
            bind(statement, prepared.parameters());
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) details.add(rows.getString("detail"));
            }
        }
        return List.copyOf(details);
    }

    public String storageDiagnostics() throws SQLException {
        StringBuilder report = new StringBuilder();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             Statement statement = connection.createStatement()) {
            long pageSize = scalar(statement, "PRAGMA page_size");
            long pageCount = scalar(statement, "PRAGMA page_count");
            long freePages = scalar(statement, "PRAGMA freelist_count");
            report.append(String.format(Locale.ROOT,
                    "epochSqliteStorage pageSize=%d pageCount=%d freelistPages=%d allocatedBytes=%d freeBytes=%d%n",
                    pageSize, pageCount, freePages, pageSize * pageCount, pageSize * freePages));
            try (ResultSet rows = statement.executeQuery(
                    "SELECT name,COUNT(*) pages,SUM(pgsize) bytes,SUM(payload) payload_bytes,SUM(unused) unused_bytes FROM dbstat GROUP BY name ORDER BY bytes DESC")) {
                while (rows.next()) report.append(String.format(Locale.ROOT,
                        "epochSqliteObject name=%s pages=%d bytes=%d payloadBytes=%d unusedBytes=%d%n",
                        rows.getString(1), rows.getLong(2), rows.getLong(3), rows.getLong(4), rows.getLong(5)));
            }
        }
        return report.toString();
    }

    private static QuerySql buildQuery(EuropeanOddsQuoteQuery query, boolean explain) {
        Objects.requireNonNull(query, "query");
        if (!query.applicationMatchId().isBlank()) {
            throw new IllegalArgumentException("applicationMatchId requires association projection and is unsupported by this quote-only experiment");
        }
        List<String> clauses = new ArrayList<>();
        List<Object> parameters = new ArrayList<>();
        add(clauses, parameters, "source_match_id", query.sourceMatchId());
        add(clauses, parameters, "bookmaker_id", query.bookmakerId());
        add(clauses, parameters, "market_type", query.marketType() == null ? null : query.marketType().name());
        add(clauses, parameters, "period", query.period() == null ? null : query.period().name());
        add(clauses, parameters, "outcome_key", query.outcomeKey());
        add(clauses, parameters, "quote_type", query.quoteType() == null ? null : query.quoteType().name());
        if (query.sourceTimeFromInclusive() != null) {
            Instant from = query.sourceTimeFromInclusive();
            clauses.add("(source_epoch_second > ? OR (source_epoch_second = ? AND source_epoch_nano >= ?))");
            parameters.add(from.getEpochSecond());
            parameters.add(from.getEpochSecond());
            parameters.add(from.getNano());
        }
        if (query.sourceTimeToExclusive() != null) {
            Instant to = query.sourceTimeToExclusive();
            clauses.add("(source_epoch_second < ? OR (source_epoch_second = ? AND source_epoch_nano < ?))");
            parameters.add(to.getEpochSecond());
            parameters.add(to.getEpochSecond());
            parameters.add(to.getNano());
        }
        String sql = (explain ? "EXPLAIN QUERY PLAN " : "")
                + "SELECT batch_id,quote_json FROM quotes"
                + (clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses))
                + " ORDER BY source_epoch_second IS NULL,source_epoch_second,source_epoch_nano,captured_epoch_second,captured_epoch_nano,batch_id,quote_id";
        return new QuerySql(sql, List.copyOf(parameters));
    }

    private record QuerySql(String sql, List<Object> parameters) {}

    private static void add(List<String> clauses, List<Object> parameters, String column, String value) {
        if (value != null && !value.isBlank()) {
            clauses.add(column + " = ?");
            parameters.add(value);
        }
    }

    private static void bind(PreparedStatement statement, List<Object> parameters) throws SQLException {
        for (int i = 0; i < parameters.size(); i++) statement.setObject(i + 1, parameters.get(i));
    }

    private static long scalar(Statement statement, String sql) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            if (!rows.next()) throw new SQLException("No result for " + sql);
            return rows.getLong(1);
        }
    }
}
