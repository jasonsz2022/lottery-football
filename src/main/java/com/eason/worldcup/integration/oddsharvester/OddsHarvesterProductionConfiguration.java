package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanBookmakerIdentityRegistry;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsTimestampParser;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Spring wiring for the append-only JSON archive, its rebuildable query projection,
 * and the explicitly opt-in offline import service.
 */
@Configuration
public class OddsHarvesterProductionConfiguration {

    @Bean
    public EuropeanOddsBatchArchive europeanOddsBatchArchive(
            ObjectMapper objectMapper,
            @Value("${oddsharvester.archive-directory:./data/oddsharvester/archive}") String archiveDirectory) {
        return new EuropeanOddsBatchArchive(objectMapper, Path.of(archiveDirectory));
    }

    @Bean
    public EuropeanOddsQuoteQueryService europeanOddsQuoteQueryService(
            EuropeanOddsBatchArchive archive,
            ObjectMapper objectMapper) {
        return new EuropeanOddsQuoteQueryService(archive, objectMapper);
    }

    /**
     * Import is deliberately opt-in. No bookmaker aliases are inferred or bundled:
     * operators must provide an explicit reviewed alias registry before this bean exists.
     *
     * Format: alias=bookmakerId|canonicalName|providerId;another alias=...
     */
    @Bean
    @ConditionalOnProperty(prefix = "oddsharvester.import", name = "enabled", havingValue = "true")
    public OddsHarvesterImportService oddsHarvesterImportService(
            ObjectMapper objectMapper,
            EuropeanOddsBatchArchive archive,
            @Value("${oddsharvester.import.bookmaker-aliases:}") String rawAliases,
            @Value("${oddsharvester.import.registry-version:application-config-v1}") String registryVersion,
            @Value("${oddsharvester.import.trusted-timezones:UTC}") String rawTrustedTimezones) {
        Map<String, EuropeanBookmakerIdentityRegistry.Entry> aliases = parseAliases(rawAliases);
        EuropeanBookmakerIdentityRegistry registry =
                new EuropeanBookmakerIdentityRegistry(registryVersion, aliases);
        Set<String> trustedTimezones = java.util.Arrays.stream(rawTrustedTimezones.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        EuropeanOddsTimestampParser timestampParser = new EuropeanOddsTimestampParser(trustedTimezones);
        return new OddsHarvesterImportService(
                new OddsHarvesterJsonAdapter(objectMapper), registry, timestampParser, objectMapper, archive);
    }

    private static Map<String, EuropeanBookmakerIdentityRegistry.Entry> parseAliases(String rawAliases) {
        if (rawAliases == null || rawAliases.isBlank()) {
            throw new IllegalStateException(
                    "oddsharvester.import.bookmaker-aliases must contain at least one explicit alias");
        }
        Map<String, EuropeanBookmakerIdentityRegistry.Entry> aliases = new LinkedHashMap<>();
        for (String item : rawAliases.split(";")) {
            String[] aliasAndIdentity = item.trim().split("=", 2);
            if (aliasAndIdentity.length != 2 || aliasAndIdentity[0].isBlank()) {
                throw new IllegalStateException("Invalid bookmaker alias entry; expected alias=bookmakerId|canonicalName|providerId");
            }
            String[] identity = aliasAndIdentity[1].split("\\|", -1);
            if (identity.length != 3 || identity[0].isBlank() || identity[1].isBlank()) {
                throw new IllegalStateException("Invalid bookmaker identity for alias " + aliasAndIdentity[0]);
            }
            EuropeanBookmakerIdentityRegistry.Entry previous = aliases.putIfAbsent(
                    aliasAndIdentity[0].trim(),
                    new EuropeanBookmakerIdentityRegistry.Entry(
                            identity[0].trim(), identity[1].trim(), identity[2].trim()));
            if (previous != null) {
                throw new IllegalStateException("Duplicate bookmaker alias configuration: " + aliasAndIdentity[0].trim());
            }
        }
        return Map.copyOf(aliases);
    }
}
