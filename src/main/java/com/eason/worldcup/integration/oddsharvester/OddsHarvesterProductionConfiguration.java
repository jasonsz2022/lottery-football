package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

/** Spring wiring for the append-only JSON archive and its rebuildable query projection. */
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
}
