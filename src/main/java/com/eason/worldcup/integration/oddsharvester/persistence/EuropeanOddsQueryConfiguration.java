package com.eason.worldcup.integration.oddsharvester.persistence;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterJsonAdapter;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterMatchMatcher;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.time.ZoneId;

/** Registers the archive query stack only when an explicit archive path is configured. */
@Configuration
@ConditionalOnProperty(prefix = "oddsharvester.archive", name = "path")
public class EuropeanOddsQueryConfiguration {
    @Bean
    public EuropeanOddsBatchArchive europeanOddsBatchArchive(
            ObjectMapper mapper,
            @Value("${oddsharvester.archive.path}") String archivePath) {
        if (archivePath == null || archivePath.isBlank()) {
            throw new IllegalArgumentException("oddsharvester.archive.path must not be blank");
        }
        return new EuropeanOddsBatchArchive(mapper, Path.of(archivePath));
    }

    @Bean
    public EuropeanOddsMatchAssociationProjection europeanOddsMatchAssociationProjection(
            @Value("${oddsharvester.association.schedule-zone:Asia/Shanghai}") String scheduleZone) {
        return new EuropeanOddsMatchAssociationProjection(
                new OddsHarvesterMatchMatcher(ZoneId.of(scheduleZone)));
    }

    @Bean
    public EuropeanOddsQuoteQueryService europeanOddsQuoteQueryService(
            EuropeanOddsBatchArchive archive,
            OddsHarvesterJsonAdapter jsonAdapter,
            EuropeanOddsMatchAssociationProjection projection) {
        return new EuropeanOddsQuoteQueryService(archive, jsonAdapter, projection);
    }
}
