package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Offline parser and field-projection boundary for football-data.co.uk season CSV artifacts.
 *
 * <p>This adapter never downloads data or authenticates a publisher. It accepts only an
 * explicitly described official archive URL and verifies the supplied bytes against an
 * independently recorded SHA-256 before parsing. Canonical fixture/team/competition IDs
 * must be supplied by a separately reviewed binding; names are never promoted to IDs.</p>
 */
public final class FootballDataUkH2HArtifactAdapter {
    public static final String SOURCE_ID = "football-data.co.uk";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter FOUR_DIGIT_DATE = new DateTimeFormatterBuilder()
            .appendPattern("dd/MM/uuuu").toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter TWO_DIGIT_DATE = new DateTimeFormatterBuilder()
            .appendPattern("dd/MM/")
            .appendValueReduced(ChronoField.YEAR, 2, 2, 1940)
            .toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    private static final Set<String> REQUIRED_COLUMNS =
            Set.of("Div", "Date", "HomeTeam", "AwayTeam", "FTHG", "FTAG");

    public record ArtifactDescriptor(
            String seasonCode,
            String divisionCode,
            String sourceUrl,
            String expectedSha256,
            String archiveReference,
            String sourceVersion) {
        public ArtifactDescriptor {
            requireText(seasonCode, "seasonCode");
            requireText(divisionCode, "divisionCode");
            requireText(sourceUrl, "sourceUrl");
            requireText(expectedSha256, "expectedSha256");
            requireText(archiveReference, "archiveReference");
            requireText(sourceVersion, "sourceVersion");
            if (!seasonCode.matches("[0-9]{4}")) {
                throw new IllegalArgumentException("seasonCode must be four digits");
            }
            if (!divisionCode.matches("[A-Z][A-Z0-9]{0,2}")) {
                throw new IllegalArgumentException("divisionCode is invalid");
            }
            if (!isSha256(expectedSha256)) {
                throw new IllegalArgumentException("expectedSha256 must be a 64-character SHA-256");
            }
            String base = "https://www.football-data.co.uk/mmz4281/" + seasonCode + "/" + divisionCode + ".csv";
            String alternate = "https://football-data.co.uk/mmz4281/" + seasonCode + "/" + divisionCode + ".csv";
            if (!base.equals(sourceUrl) && !alternate.equals(sourceUrl)) {
                throw new IllegalArgumentException("sourceUrl is not the pinned official season CSV URL");
            }
        }
    }

    /** Source-native row identity and values, before any canonical ID mapping. */
    public record SourceMatch(
            String sourceFixtureId,
            String sourceRecordId,
            int rowNumber,
            String seasonCode,
            String divisionCode,
            LocalDate date,
            String homeTeamName,
            String awayTeamName,
            int homeScore,
            int awayScore,
            String rawCsvRecord,
            String rawRecordSha256,
            String artifactSha256) { }

    /**
     * Independently curated binding from one source row to canonical application identities.
     * The source names, date and score are repeated intentionally so the projection can
     * detect stale or incorrectly joined mapping evidence.
     */
    public record CanonicalFixtureBinding(
            String sourceFixtureId,
            String sourceHomeTeamName,
            String sourceAwayTeamName,
            LocalDate sourceDate,
            int sourceHomeScore,
            int sourceAwayScore,
            String canonicalFixtureId,
            String canonicalCompetitionId,
            String canonicalHomeTeamId,
            String canonicalAwayTeamId,
            String evidenceReference,
            String verifier) { }

    private record CsvRecord(List<String> fields, String raw) { }

    /** A target-pair projection together with the exact retained source artifact. */
    public record ProjectedH2HArtifact(
            String retainedPagePayload,
            List<TrustedH2HHistoryImporter.SourceResult> results) {
        public ProjectedH2HArtifact {
            requireText(retainedPagePayload, "retainedPagePayload");
            results = List.copyOf(Objects.requireNonNull(results, "results"));
        }
    }

    /**
     * Resolves every played row in the rolling 24-month artifact window through the
     * reviewed source identity registry, then projects only rows belonging to the
     * current canonical home/away pair (in either orientation).
     *
     * <p>Unrelated league fixtures remain covered by the retained raw CSV and source
     * identity checks, but are not incorrectly treated as H2H results. Every selected
     * target row still requires its own independently reviewed canonical fixture
     * binding. No identity is inferred from a source name.</p>
     */
    ProjectedH2HArtifact projectHeadToHead(
            ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry,
            List<CanonicalFixtureBinding> canonicalBindings) {
        SeasonBounds bounds = defaultSeasonBounds(descriptor.seasonCode());
        return projectHeadToHead(descriptor, artifactBytes, current, sourceIdentityRegistry,
                canonicalBindings, bounds.startInclusive(), bounds.endExclusive());
    }

    /** Uses the exact independently reviewed date boundaries from the signed Inventory. */
    public ProjectedH2HArtifact projectHeadToHead(
            ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            FootballDataUkH2HSourceIdentityRegistry sourceIdentityRegistry,
            List<CanonicalFixtureBinding> canonicalBindings,
            LocalDate seasonStartInclusive,
            LocalDate seasonEndExclusive) {
        validateSeasonBounds(seasonStartInclusive, seasonEndExclusive);
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(artifactBytes, "artifactBytes");
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(sourceIdentityRegistry, "sourceIdentityRegistry");
        Objects.requireNonNull(canonicalBindings, "canonicalBindings");
        if (blank(current.fixtureId()) || blank(current.competitionId()) || current.date() == null
                || blank(current.homeTeamId()) || blank(current.awayTeamId())
                || current.homeTeamId().equals(current.awayTeamId())) {
            throw reject("CURRENT_FIXTURE_IDENTITY_INVALID");
        }

        LocalDate windowStart = current.date().minusMonths(24);
        LocalDate windowEnd = current.date();
        List<SourceMatch> sourceRows = parse(descriptor, artifactBytes, windowStart, windowEnd,
                seasonStartInclusive, seasonEndExclusive);

        Map<String, CanonicalFixtureBinding> bindingsBySourceId = new HashMap<>();
        for (CanonicalFixtureBinding binding : canonicalBindings) {
            if (binding == null || blank(binding.sourceFixtureId())
                    || bindingsBySourceId.putIfAbsent(binding.sourceFixtureId(), binding) != null) {
                throw reject("CANONICAL_BINDING_DUPLICATE_OR_INVALID");
            }
        }

        List<TrustedH2HHistoryImporter.SourceResult> projected = new ArrayList<>();
        Set<String> consumedBindings = new HashSet<>();
        for (SourceMatch source : sourceRows) {
            var competition = sourceIdentityRegistry.resolveCompetition(
                    source.seasonCode(), source.divisionCode(), source.date())
                    .orElseThrow(() -> reject("SOURCE_IDENTITY_COMPETITION_MAPPING_MISSING"));
            if (!current.competitionId().equals(competition.canonicalCompetitionId())) {
                throw reject("SOURCE_IDENTITY_COMPETITION_MISMATCH");
            }
            var home = sourceIdentityRegistry.resolveTeam(
                    source.seasonCode(), source.divisionCode(), source.homeTeamName(), source.date())
                    .orElseThrow(() -> reject("SOURCE_IDENTITY_HOME_TEAM_MAPPING_MISSING"));
            var away = sourceIdentityRegistry.resolveTeam(
                    source.seasonCode(), source.divisionCode(), source.awayTeamName(), source.date())
                    .orElseThrow(() -> reject("SOURCE_IDENTITY_AWAY_TEAM_MAPPING_MISSING"));

            String sourceHomeId = home.canonicalTeamId();
            String sourceAwayId = away.canonicalTeamId();
            boolean targetPair = (current.homeTeamId().equals(sourceHomeId)
                    && current.awayTeamId().equals(sourceAwayId))
                    || (current.homeTeamId().equals(sourceAwayId)
                    && current.awayTeamId().equals(sourceHomeId));
            if (!targetPair) {
                continue;
            }

            CanonicalFixtureBinding binding = bindingsBySourceId.get(source.sourceFixtureId());
            if (binding == null) {
                throw reject("CANONICAL_BINDING_TARGET_ROW_MISSING");
            }
            if (!sourceHomeId.equals(binding.canonicalHomeTeamId())
                    || !sourceAwayId.equals(binding.canonicalAwayTeamId())
                    || !current.competitionId().equals(binding.canonicalCompetitionId())) {
                throw reject("CANONICAL_BINDING_SOURCE_IDENTITY_MISMATCH");
            }
            projected.add(project(source, binding, current.competitionId()));
            consumedBindings.add(source.sourceFixtureId());
        }

        if (consumedBindings.size() != bindingsBySourceId.size()) {
            throw reject("CANONICAL_BINDING_NOT_FOR_TARGET_H2H_ROW");
        }
        String retained = retainedPagePayload(
                descriptor, artifactBytes, windowStart, windowEnd,
                seasonStartInclusive, seasonEndExclusive, projected);
        return new ProjectedH2HArtifact(retained, projected);
    }

    public List<SourceMatch> parse(
            ArtifactDescriptor descriptor, byte[] artifactBytes,
            LocalDate windowStartInclusive, LocalDate windowEndExclusive) {
        SeasonBounds bounds = defaultSeasonBounds(descriptor.seasonCode());
        return parse(descriptor, artifactBytes, windowStartInclusive, windowEndExclusive,
                bounds.startInclusive(), bounds.endExclusive());
    }

    /** Parses using independently reviewed Inventory season boundaries. */
    public List<SourceMatch> parse(
            ArtifactDescriptor descriptor, byte[] artifactBytes,
            LocalDate windowStartInclusive, LocalDate windowEndExclusive,
            LocalDate seasonStartInclusive, LocalDate seasonEndExclusive) {
        validateSeasonBounds(seasonStartInclusive, seasonEndExclusive);
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(windowStartInclusive, "windowStartInclusive");
        Objects.requireNonNull(windowEndExclusive, "windowEndExclusive");
        if (!windowStartInclusive.isBefore(windowEndExclusive)) {
            throw reject("HISTORY_WINDOW_INVALID");
        }
        Objects.requireNonNull(artifactBytes, "artifactBytes");
        String actualHash = sha256(artifactBytes);
        if (!actualHash.equalsIgnoreCase(descriptor.expectedSha256())) {
            throw reject("ARTIFACT_SHA256_MISMATCH");
        }
        String csv = decodeUtf8(artifactBytes);
        if (csv.startsWith("\uFEFF")) csv = csv.substring(1);
        List<CsvRecord> rows = parseCsv(csv);
        if (rows.isEmpty()) throw reject("CSV_HEADER_MISSING");

        List<String> header = rows.get(0).fields().stream().map(String::trim).toList();
        List<String> namedHeaders = header.stream().filter(name -> !name.isBlank()).toList();
        if (new HashSet<>(namedHeaders).size() != namedHeaders.size()) {
            throw reject("CSV_HEADER_INVALID_OR_DUPLICATE");
        }
        if (!header.containsAll(REQUIRED_COLUMNS)) throw reject("CSV_REQUIRED_COLUMN_MISSING");
        int div = header.indexOf("Div");
        int date = header.indexOf("Date");
        int home = header.indexOf("HomeTeam");
        int away = header.indexOf("AwayTeam");
        int homeGoals = header.indexOf("FTHG");
        int awayGoals = header.indexOf("FTAG");

        List<SourceMatch> matches = new ArrayList<>();
        Set<String> semanticKeys = new HashSet<>();
        for (int i = 1; i < rows.size(); i++) {
            CsvRecord row = rows.get(i);
            if (row.fields().size() == 1 && row.fields().get(0).isBlank()) continue;
            if (row.fields().size() != header.size()) throw reject("CSV_ROW_COLUMN_COUNT_MISMATCH");
            for (int column = 0; column < header.size(); column++) {
                if (header.get(column).isBlank() && !row.fields().get(column).isBlank()) {
                    throw reject("CSV_EMPTY_HEADER_COLUMN_NOT_EMPTY");
                }
            }
            String rowDivision = value(row, div);
            if (!descriptor.divisionCode().equals(rowDivision)) throw reject("CSV_DIVISION_MISMATCH");
            LocalDate matchDate = parseDate(value(row, date));
            // Every row in the pinned season artifact must belong to that season,
            // including rows later excluded by the requested H2H observation window.
            validateSeason(matchDate, seasonStartInclusive, seasonEndExclusive);
            if (matchDate.isBefore(windowStartInclusive) || !matchDate.isBefore(windowEndExclusive)) {
                continue;
            }
            String homeName = required(value(row, home), "CSV_HOME_TEAM_MISSING");
            String awayName = required(value(row, away), "CSV_AWAY_TEAM_MISSING");
            if (homeName.equals(awayName)) throw reject("CSV_TEAM_PAIR_INVALID");
            String rawHomeGoals = value(row, homeGoals);
            String rawAwayGoals = value(row, awayGoals);
            if (rawHomeGoals.isBlank() && rawAwayGoals.isBlank()) {
                continue;
            }
            int hg = parseScore(rawHomeGoals);
            int ag = parseScore(rawAwayGoals);
            String semanticKey = matchDate + "|" + normalize(homeName) + "|" + normalize(awayName);
            if (!semanticKeys.add(semanticKey)) throw reject("CSV_DUPLICATE_MATCH_ROW");

            int recordNumber = i + 1;
            String sourceFixtureId = SOURCE_ID + ":" + descriptor.seasonCode() + ":"
                    + descriptor.divisionCode() + ":row:" + recordNumber;
            String sourceRecordId = SOURCE_ID + ":sha256:" + actualHash + ":row:" + recordNumber;
            matches.add(new SourceMatch(sourceFixtureId, sourceRecordId, recordNumber,
                    descriptor.seasonCode(), rowDivision, matchDate, homeName, awayName, hg, ag, row.raw(),
                    sha256(row.raw().getBytes(StandardCharsets.UTF_8)), actualHash));
        }
        return List.copyOf(matches);
    }

    /**
     * Computes an order-independent digest of every completed source CSV row in the
     * exact season interval. Each raw row is SHA-256 hashed before sorting, so the
     * set digest detects a same-count row replacement as well as additions/removals.
     */
    public String playedMatchSetSha256(
            ArtifactDescriptor descriptor, byte[] artifactBytes,
            LocalDate seasonStartInclusive, LocalDate seasonEndExclusive) {
        List<SourceMatch> matches = parse(descriptor, artifactBytes,
                seasonStartInclusive, seasonEndExclusive,
                seasonStartInclusive, seasonEndExclusive);
        String canonical = matches.stream()
                .map(SourceMatch::rawRecordSha256)
                .sorted()
                .collect(java.util.stream.Collectors.joining("\n"));
        return sha256(canonical.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Creates the strict JSON page envelope consumed by H2HPagePayloadBinding.
     * The complete original CSV artifact is retained as base64, while each result
     * node preserves its exact raw CSV row and source artifact digest.
     */
    public String retainedPagePayload(
            ArtifactDescriptor descriptor, byte[] artifactBytes,
            List<TrustedH2HHistoryImporter.SourceResult> projectedResults) {
        return retainedPagePayload(descriptor, artifactBytes, null, null, projectedResults);
    }

    /**
     * Creates a retained page and proves that every projected H2H row is an exact
     * played source row inside the requested half-open observation window. The
     * projected result set is intentionally a subset: unrelated league fixtures
     * remain covered by the retained full artifact and the coordinator's signed
     * full-division count and row-set digest, not by canonical H2H result nodes.
     */
    public String retainedPagePayload(
            ArtifactDescriptor descriptor, byte[] artifactBytes,
            LocalDate windowStartInclusive, LocalDate windowEndExclusive,
            List<TrustedH2HHistoryImporter.SourceResult> projectedResults) {
        SeasonBounds bounds = defaultSeasonBounds(descriptor.seasonCode());
        return retainedPagePayload(descriptor, artifactBytes, windowStartInclusive, windowEndExclusive,
                bounds.startInclusive(), bounds.endExclusive(), projectedResults);
    }

    /** Uses the same independently reviewed season boundaries as the source projection. */
    public String retainedPagePayload(
            ArtifactDescriptor descriptor, byte[] artifactBytes,
            LocalDate windowStartInclusive, LocalDate windowEndExclusive,
            LocalDate seasonStartInclusive, LocalDate seasonEndExclusive,
            List<TrustedH2HHistoryImporter.SourceResult> projectedResults) {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(artifactBytes, "artifactBytes");
        Objects.requireNonNull(projectedResults, "projectedResults");
        validateSeasonBounds(seasonStartInclusive, seasonEndExclusive);
        if ((windowStartInclusive == null) != (windowEndExclusive == null)) {
            throw reject("HISTORY_WINDOW_INVALID");
        }
        if (windowStartInclusive != null) {
            List<SourceMatch> expectedRows = parse(
                    descriptor, artifactBytes, windowStartInclusive, windowEndExclusive,
                    seasonStartInclusive, seasonEndExclusive);
            Set<String> expectedFixtureIds = new HashSet<>();
            expectedRows.forEach(row -> expectedFixtureIds.add(row.sourceFixtureId()));
            if (expectedFixtureIds.size() != expectedRows.size()) {
                throw reject("PROJECTED_RESULT_WINDOW_INCOMPLETE");
            }
            Set<String> projectedFixtureIds = new HashSet<>();
            for (TrustedH2HHistoryImporter.SourceResult result : projectedResults) {
                if (result == null || !expectedFixtureIds.contains(result.sourceFixtureId())
                        || !projectedFixtureIds.add(result.sourceFixtureId())) {
                    throw reject("PROJECTED_RESULT_WINDOW_INCOMPLETE");
                }
            }
        }
        if (!sha256(artifactBytes).equalsIgnoreCase(descriptor.expectedSha256())) {
            throw reject("ARTIFACT_SHA256_MISMATCH");
        }
        List<com.fasterxml.jackson.databind.JsonNode> nodes = new ArrayList<>();
        try {
            for (TrustedH2HHistoryImporter.SourceResult result : projectedResults) {
                if (result == null || blank(result.rawRecordPayload())) throw reject("PROJECTED_RESULT_PAYLOAD_MISSING");
                var node = JSON.readTree(result.rawRecordPayload());
                verifyProjectedResult(descriptor, artifactBytes, result, node);
                nodes.add(node);
            }
            var page = JSON.createObjectNode();
            page.put("sourceId", SOURCE_ID);
            page.put("sourceVersion", descriptor.sourceVersion());
            page.put("seasonCode", descriptor.seasonCode());
            page.put("divisionCode", descriptor.divisionCode());
            page.put("sourceUrl", descriptor.sourceUrl());
            page.put("archiveReference", descriptor.archiveReference());
            page.put("artifactSha256", descriptor.expectedSha256().toLowerCase(Locale.ROOT));
            page.put("rawArtifactBase64", java.util.Base64.getEncoder().encodeToString(artifactBytes));
            var results = page.putArray("results");
            nodes.forEach(results::add);
            return JSON.writeValueAsString(page);
        } catch (JsonProcessingException invalid) {
            throw reject("PROJECTED_RESULT_PAYLOAD_INVALID");
        }
    }

    /**
     * Projects source fields only when an independently curated row binding repeats
     * the exact source date, oriented names and score. The JSON payload records every
     * source field used by the projection for later structural binding to retained evidence.
     */
    public TrustedH2HHistoryImporter.SourceResult project(
            SourceMatch source, CanonicalFixtureBinding binding, String canonicalCompetitionId) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(binding, "binding");
        requireText(canonicalCompetitionId, "canonicalCompetitionId");
        if (!source.sourceFixtureId().equals(binding.sourceFixtureId())
                || !source.homeTeamName().equals(binding.sourceHomeTeamName())
                || !source.awayTeamName().equals(binding.sourceAwayTeamName())
                || !source.date().equals(binding.sourceDate())
                || source.homeScore() != binding.sourceHomeScore()
                || source.awayScore() != binding.sourceAwayScore()) {
            throw reject("CANONICAL_BINDING_SOURCE_FIELDS_MISMATCH");
        }
        if (blank(binding.evidenceReference()) || blank(binding.verifier())
                || blank(binding.canonicalFixtureId()) || blank(binding.canonicalCompetitionId())
                || blank(binding.canonicalHomeTeamId()) || blank(binding.canonicalAwayTeamId())
                || binding.canonicalHomeTeamId().equals(binding.canonicalAwayTeamId())
                || !canonicalCompetitionId.equals(binding.canonicalCompetitionId())) {
            throw reject("CANONICAL_BINDING_INCOMPLETE");
        }
        String rawRecord;
        try {
            rawRecord = JSON.writeValueAsString(java.util.Map.ofEntries(
                    java.util.Map.entry("sourceId", SOURCE_ID),
                    java.util.Map.entry("sourceFixtureId", source.sourceFixtureId()),
                    java.util.Map.entry("sourceRecordId", source.sourceRecordId()),
                    java.util.Map.entry("rowNumber", source.rowNumber()),
                    java.util.Map.entry("seasonCode", source.seasonCode()),
                    java.util.Map.entry("divisionCode", source.divisionCode()),
                    java.util.Map.entry("date", source.date().toString()),
                    java.util.Map.entry("homeTeam", source.homeTeamName()),
                    java.util.Map.entry("awayTeam", source.awayTeamName()),
                    java.util.Map.entry("FTHG", source.homeScore()),
                    java.util.Map.entry("FTAG", source.awayScore()),
                    java.util.Map.entry("rawCsvRecord", source.rawCsvRecord()),
                    java.util.Map.entry("rawRecordSha256", source.rawRecordSha256()),
                    java.util.Map.entry("artifactSha256", source.artifactSha256()),
                    java.util.Map.entry("bindingEvidenceReference", binding.evidenceReference()),
                    java.util.Map.entry("bindingVerifier", binding.verifier()),
                    java.util.Map.entry("canonicalFixtureId", binding.canonicalFixtureId()),
                    java.util.Map.entry("canonicalCompetitionId", binding.canonicalCompetitionId()),
                    java.util.Map.entry("canonicalHomeTeamId", binding.canonicalHomeTeamId()),
                    java.util.Map.entry("canonicalAwayTeamId", binding.canonicalAwayTeamId())));
        } catch (JsonProcessingException impossible) {
            throw new IllegalStateException("Unable to serialize validated source row", impossible);
        }
        return new TrustedH2HHistoryImporter.SourceResult(
                source.sourceFixtureId(), binding.canonicalFixtureId(), source.sourceRecordId(),
                binding.canonicalCompetitionId(), source.date(), binding.canonicalHomeTeamId(),
                binding.canonicalAwayTeamId(), source.homeScore(), source.awayScore(), rawRecord);
    }

    static void verifyProjectedResult(
            ArtifactDescriptor descriptor,
            byte[] artifactBytes,
            TrustedH2HHistoryImporter.SourceResult result,
            com.fasterxml.jackson.databind.JsonNode node) {
        if (result.date() == null || node == null || !node.isObject()
                || !node.path("sourceId").asText().equals(SOURCE_ID)
                || !node.path("seasonCode").asText().equals(descriptor.seasonCode())
                || !node.path("divisionCode").asText().equals(descriptor.divisionCode())
                || !node.path("artifactSha256").asText().equalsIgnoreCase(descriptor.expectedSha256())
                || !node.path("sourceFixtureId").asText().equals(result.sourceFixtureId())
                || !node.path("sourceRecordId").asText().equals(result.sourceRecordId())
                || !node.path("canonicalFixtureId").asText().equals(result.fixtureId())
                || !node.path("canonicalCompetitionId").asText().equals(result.competitionId())
                || !node.path("canonicalHomeTeamId").asText().equals(result.homeTeamId())
                || !node.path("canonicalAwayTeamId").asText().equals(result.awayTeamId())
                || !node.path("date").asText().equals(result.date().toString())
                || !node.path("FTHG").canConvertToInt()
                || !node.path("FTAG").canConvertToInt()
                || node.path("FTHG").asInt() != result.homeScore()
                || node.path("FTAG").asInt() != result.awayScore()) {
            throw reject("PROJECTED_RESULT_NOT_FROM_ARTIFACT");
        }
        int rowNumber = node.path("rowNumber").asInt(-1);
        if (rowNumber < 2
                || !result.sourceFixtureId().equals(SOURCE_ID + ":" + descriptor.seasonCode()
                        + ":" + descriptor.divisionCode() + ":row:" + rowNumber)
                || !result.sourceRecordId().equals(SOURCE_ID + ":sha256:"
                        + descriptor.expectedSha256().toLowerCase(Locale.ROOT) + ":row:" + rowNumber)) {
            throw reject("PROJECTED_RESULT_ROW_LOCATOR_INVALID");
        }
        String rawCsvRecord = node.path("rawCsvRecord").asText(null);
        String rawRecordSha256 = node.path("rawRecordSha256").asText(null);
        CsvRecord csvRow = csvRecordAt(artifactBytes, rowNumber);
        if (result.date() == null || rawCsvRecord == null || csvRow == null || !isSha256(rawRecordSha256)
                || !sha256(rawCsvRecord.getBytes(StandardCharsets.UTF_8)).equalsIgnoreCase(rawRecordSha256)
                || !rawCsvRecord.equals(csvRow.raw())) {
            throw reject("PROJECTED_RESULT_RAW_ROW_DIGEST_INVALID");
        }
        List<CsvRecord> artifactRows = parseCsv(decodeUtf8(artifactBytes).replaceFirst("^\\uFEFF", ""));
        List<String> header = artifactRows.isEmpty() ? List.of() : artifactRows.get(0).fields();
        if (!header.containsAll(REQUIRED_COLUMNS)) throw reject("CSV_REQUIRED_COLUMN_MISSING");
        if (!node.path("divisionCode").asText().equals(value(csvRow, header.indexOf("Div")))
                || !node.path("date").asText().equals(parseDate(value(csvRow, header.indexOf("Date"))).toString())
                || !node.path("homeTeam").asText().equals(value(csvRow, header.indexOf("HomeTeam")))
                || !node.path("awayTeam").asText().equals(value(csvRow, header.indexOf("AwayTeam")))
                || node.path("FTHG").asInt() != parseScore(value(csvRow, header.indexOf("FTHG")))
                || node.path("FTAG").asInt() != parseScore(value(csvRow, header.indexOf("FTAG")))) {
            throw reject("PROJECTED_RESULT_SOURCE_FIELD_MAPPING_MISMATCH");
        }
    }

    private static CsvRecord csvRecordAt(byte[] artifactBytes, int rowNumber) {
        String csv = decodeUtf8(artifactBytes);
        if (csv.startsWith("\uFEFF")) csv = csv.substring(1);
        List<CsvRecord> rows = parseCsv(csv);
        if (rowNumber < 1 || rowNumber > rows.size()) return null;
        return rows.get(rowNumber - 1);
    }

    private static List<CsvRecord> parseCsv(String input) {
        List<CsvRecord> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean afterQuote = false;
        int recordStart = 0;
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < input.length() && input.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                        afterQuote = true;
                    }
                } else {
                    field.append(ch);
                }
                continue;
            }
            if (afterQuote && ch != ',' && ch != '\r' && ch != '\n') {
                throw reject("CSV_QUOTED_FIELD_TRAILING_CONTENT");
            }
            if (ch == '"') {
                if (field.length() == 0 && !afterQuote) {
                    quoted = true;
                } else {
                    throw reject("CSV_QUOTE_IN_UNQUOTED_FIELD");
                }
            } else if (ch == ',') {
                fields.add(field.toString());
                field.setLength(0);
                afterQuote = false;
            } else if (ch == '\r' || ch == '\n') {
                fields.add(field.toString());
                field.setLength(0);
                int end = i;
                if (ch == '\r' && i + 1 < input.length() && input.charAt(i + 1) == '\n') i++;
                records.add(new CsvRecord(List.copyOf(fields), input.substring(recordStart, end)));
                fields.clear();
                afterQuote = false;
                recordStart = i + 1;
            } else {
                field.append(ch);
            }
        }
        if (quoted) throw reject("CSV_UNTERMINATED_QUOTED_FIELD");
        if (recordStart < input.length() || !fields.isEmpty() || field.length() > 0 || afterQuote) {
            fields.add(field.toString());
            records.add(new CsvRecord(List.copyOf(fields), input.substring(recordStart)));
        }
        return records;
    }

    private static String decodeUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException invalid) {
            throw reject("CSV_INVALID_UTF8");
        }
    }

    private static LocalDate parseDate(String raw) {
        try {
            if (raw.matches("[0-9]{2}/[0-9]{2}/[0-9]{4}")) return LocalDate.parse(raw, FOUR_DIGIT_DATE);
            if (raw.matches("[0-9]{1,2}/[0-9]{1,2}/[0-9]{2}")) {
                String normalized = raw.replaceFirst("^([0-9])/","0$1/")
                        .replaceFirst("/([0-9])/", "/0$1/");
                return LocalDate.parse(normalized, TWO_DIGIT_DATE);
            }
        } catch (RuntimeException invalid) {
            throw reject("CSV_DATE_INVALID");
        }
        throw reject("CSV_DATE_FORMAT_UNSUPPORTED");
    }

    private record SeasonBounds(LocalDate startInclusive, LocalDate endExclusive) { }

    private static SeasonBounds defaultSeasonBounds(String seasonCode) {
        int firstYearPart = Integer.parseInt(seasonCode.substring(0, 2));
        int secondYearPart = Integer.parseInt(seasonCode.substring(2, 4));
        boolean pairedSeasonCode = secondYearPart == (firstYearPart + 1) % 100;
        int seasonStartYear = pairedSeasonCode
                ? (firstYearPart >= 90 ? 1900 + firstYearPart : 2000 + firstYearPart)
                : Integer.parseInt(seasonCode) - 1;
        return new SeasonBounds(LocalDate.of(seasonStartYear, 8, 1),
                LocalDate.of(seasonStartYear + 1, 8, 1));
    }

    private static void validateSeasonBounds(LocalDate startInclusive, LocalDate endExclusive) {
        if (startInclusive == null || endExclusive == null || !startInclusive.isBefore(endExclusive)) {
            throw reject("INVENTORY_SEASON_DATE_RANGE_INVALID");
        }
    }

    private static void validateSeason(
            LocalDate date, LocalDate seasonStartInclusive, LocalDate seasonEndExclusive) {
        if (date.isBefore(seasonStartInclusive) || !date.isBefore(seasonEndExclusive)) {
            throw reject("CSV_DATE_OUTSIDE_SEASON");
        }
    }

    private static int parseScore(String raw) {
        try {
            if (!raw.matches("[0-9]{1,2}")) throw new NumberFormatException();
            return Integer.parseInt(raw);
        } catch (NumberFormatException invalid) {
            throw reject("CSV_SCORE_INVALID_OR_MISSING");
        }
    }

    private static String value(CsvRecord row, int index) { return row.fields().get(index).trim(); }
    private static String required(String value, String reason) {
        if (blank(value)) throw reject(reason);
        return value;
    }
    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
    private static boolean isSha256(String value) { return value != null && value.matches("(?i)[0-9a-f]{64}"); }
    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
    private static void requireText(String value, String field) {
        if (blank(value)) throw new IllegalArgumentException(field + " must not be blank");
    }
    private static boolean blank(String value) { return value == null || value.isBlank(); }
    private static IllegalArgumentException reject(String reason) { return new IllegalArgumentException(reason); }
}
