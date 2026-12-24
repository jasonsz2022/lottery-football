package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * Verifies that parsed source records are a one-to-one structural projection of
 * the records array in the exact retained JSON page.
 */
final class H2HPagePayloadBinding {
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private H2HPagePayloadBinding() { }

    /**
     * Returns null when the page and parsed records are bound, otherwise a stable
     * fail-closed rejection reason. Object member order and insignificant JSON
     * whitespace do not affect structural equality.
     */
    static String rejectionReason(String rawPagePayload,
            List<TrustedH2HHistoryImporter.SourceResult> parsedResults,
            FootballDataUkH2HArtifactAdapter.ArtifactDescriptor descriptor, byte[] verifiedArtifactBytes) {
        final JsonNode page;
        try {
            page = JSON.readTree(rawPagePayload);
        } catch (IOException | RuntimeException invalidJson) {
            return "RAW_PAGE_JSON_INVALID";
        }
        if (page == null || !page.isObject()) return "RAW_PAGE_JSON_INVALID";
        if ((descriptor == null) != (verifiedArtifactBytes == null)) {
            return "VERIFIED_ARTIFACT_PAGE_CONTEXT_MISSING";
        }
        if (descriptor != null) {
            try {
                if (!page.path("sourceId").asText().equals(FootballDataUkH2HArtifactAdapter.SOURCE_ID)
                        || !page.path("sourceVersion").asText().equals(descriptor.sourceVersion())
                        || !page.path("seasonCode").asText().equals(descriptor.seasonCode())
                        || !page.path("divisionCode").asText().equals(descriptor.divisionCode())
                        || !page.path("sourceUrl").asText().equals(descriptor.sourceUrl())
                        || !page.path("archiveReference").asText().equals(descriptor.archiveReference())
                        || !page.path("artifactSha256").asText().equalsIgnoreCase(descriptor.expectedSha256())) {
                    return "RAW_PAGE_ARTIFACT_METADATA_MISMATCH";
                }
                byte[] retainedArtifact = Base64.getDecoder().decode(page.path("rawArtifactBase64").asText());
                if (!Arrays.equals(retainedArtifact, verifiedArtifactBytes)) return "RAW_PAGE_ARTIFACT_BYTES_MISMATCH";
            } catch (IllegalArgumentException invalidArtifactEncoding) {
                return "RAW_PAGE_ARTIFACT_ENCODING_INVALID";
            }
        }
        JsonNode pageResults = page.get("results");
        if (pageResults == null || !pageResults.isArray()) return "RAW_PAGE_RESULTS_ARRAY_MISSING";
        if (pageResults.size() != parsedResults.size()) return "PAGE_RESULT_COUNT_MISMATCH";

        boolean[] consumed = new boolean[pageResults.size()];
        for (TrustedH2HHistoryImporter.SourceResult parsed : parsedResults) {
            if (parsed == null || parsed.rawRecordPayload() == null || parsed.rawRecordPayload().isBlank()) {
                // No retained raw record can consume a page node; the final one-to-one
                // check rejects this as PAGE_RESULT_NOT_PARSED before importer field validation.
                continue;
            }
            final JsonNode parsedRecord;
            try {
                parsedRecord = JSON.readTree(parsed.rawRecordPayload());
            } catch (IOException | RuntimeException invalidRecordJson) {
                return "RAW_RESULT_JSON_INVALID";
            }
            if (parsedRecord == null || !parsedRecord.isObject()) return "RAW_RESULT_JSON_INVALID";
            if (descriptor != null) {
                try {
                    FootballDataUkH2HArtifactAdapter.verifyProjectedResult(
                            descriptor, verifiedArtifactBytes, parsed, parsedRecord);
                } catch (IllegalArgumentException invalidProjection) {
                    return invalidProjection.getMessage() == null
                            ? "RESULT_NOT_BOUND_TO_VERIFIED_ARTIFACT" : invalidProjection.getMessage();
                }
            }

            int match = -1;
            for (int i = 0; i < pageResults.size(); i++) {
                if (!consumed[i] && pageResults.get(i).equals(parsedRecord)) {
                    match = i;
                    break;
                }
            }
            if (match < 0) return "RESULT_PAYLOAD_NOT_STRUCTURALLY_BOUND";
            consumed[match] = true;
        }

        for (boolean matched : consumed) {
            if (!matched) return "PAGE_RESULT_NOT_PARSED";
        }
        return null;
    }
}
