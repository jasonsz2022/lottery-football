package com.eason.worldcup.integration.oddsharvester;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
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
            List<TrustedH2HHistoryImporter.SourceResult> parsedResults) {
        final JsonNode page;
        try {
            page = JSON.readTree(rawPagePayload);
        } catch (IOException | RuntimeException invalidJson) {
            return "RAW_PAGE_JSON_INVALID";
        }
        if (page == null || !page.isObject()) return "RAW_PAGE_JSON_INVALID";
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
