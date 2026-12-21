package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsImportStatus;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsBatchArchive;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OddsHarvesterOfflineSpringWiringTest {

    @TempDir
    Path archiveDirectory;

    @Test
    void optInSpringWiringBuildsArchivesAndQueriesBatchWithoutNetworkAccess() {
        new ApplicationContextRunner()
                .withUserConfiguration(OddsHarvesterProductionConfiguration.class)
                .withBean(ObjectMapper.class, () -> new ObjectMapper().findAndRegisterModules())
                .withPropertyValues(
                        "oddsharvester.archive-directory=" + archiveDirectory,
                        "oddsharvester.import.enabled=true",
                        "oddsharvester.import.bookmaker-aliases=Known Book=bookmaker:known|Known Book|provider-known",
                        "oddsharvester.import.registry-version=test-registry-v1",
                        "oddsharvester.import.trusted-timezones=UTC,Europe/London")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(OddsHarvesterImportService.class);

                    OddsHarvesterImportService importer = context.getBean(OddsHarvesterImportService.class);
                    EuropeanOddsBatchArchive archive = context.getBean(EuropeanOddsBatchArchive.class);
                    EuropeanOddsQuoteQueryService query = context.getBean(EuropeanOddsQuoteQueryService.class);

                    String raw = """
                            [{
                              "event_id":"source-77",
                              "home_team":"Alpha",
                              "away_team":"Beta",
                              "1x2_market":[{
                                "bookmaker_name":"Known Book",
                                "period":"FullTime",
                                "1":"2.10","X":"3.20","2":"3.60",
                                "odds_history_data":[
                                  {"opening_odds":{"timestamp":"2026-12-20T10:00:00","odds":2.30},
                                   "odds_history":[{"timestamp":"2026-12-21T10:00:00","odds":2.20}]},
                                  {},{}
                                ]
                              }]
                            }]
                            """;
                    Instant capturedAt = Instant.parse("2026-12-22T10:00:00Z");
                    Instant importedAt = Instant.parse("2026-12-22T10:01:00Z");

                    var preview = importer.buildBatch("spring-wiring-batch", raw,
                            "artifact:offline-fixture.json", "offline-test-v1", capturedAt, importedAt);
                    assertThat(preview.status()).isEqualTo(EuropeanOddsImportStatus.ACCEPTED);
                    assertThat(preview.quotes()).isNotEmpty();
                    assertThat(archive.readAll()).isEmpty();

                    var publishedPath = importer.importAndArchive("spring-wiring-batch", raw,
                            "artifact:offline-fixture.json", "offline-test-v1", capturedAt, importedAt);
                    assertThat(publishedPath).exists();
                    assertThat(archive.readAll()).hasSize(1);

                    var observations = query.query(EuropeanOddsQuoteQuery.forSourceMatch("source-77"), List.of());
                    assertThat(observations).hasSize(preview.quotes().size());
                    assertThat(observations).allSatisfy(row ->
                            assertThat(row.quote().sourceMatchId()).isEqualTo("source-77"));
                });
    }

    @Test
    void importServiceIsAbsentUnlessExplicitlyEnabled() {
        new ApplicationContextRunner()
                .withUserConfiguration(OddsHarvesterProductionConfiguration.class)
                .withBean(ObjectMapper.class, () -> new ObjectMapper().findAndRegisterModules())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(OddsHarvesterImportService.class);
                });
    }

    @Test
    void enabledImportRejectsMissingExplicitBookmakerAliasesAtStartup() {
        new ApplicationContextRunner()
                .withUserConfiguration(OddsHarvesterProductionConfiguration.class)
                .withBean(ObjectMapper.class, () -> new ObjectMapper().findAndRegisterModules())
                .withPropertyValues("oddsharvester.import.enabled=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasMessageContaining(
                            "oddsharvester.import.bookmaker-aliases");
                });
    }

    @Test
    void enabledImportRejectsMalformedBookmakerAliasConfigurationAtStartup() {
        new ApplicationContextRunner()
                .withUserConfiguration(OddsHarvesterProductionConfiguration.class)
                .withBean(ObjectMapper.class, () -> new ObjectMapper().findAndRegisterModules())
                .withPropertyValues(
                        "oddsharvester.import.enabled=true",
                        "oddsharvester.import.bookmaker-aliases=Known Book")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining(
                            "expected alias=bookmakerId|canonicalName|providerId");
                });
    }

    @Test
    void enabledImportRejectsConflictingAliasesAfterNormalizationAtStartup() {
        new ApplicationContextRunner()
                .withUserConfiguration(OddsHarvesterProductionConfiguration.class)
                .withBean(ObjectMapper.class, () -> new ObjectMapper().findAndRegisterModules())
                .withPropertyValues(
                        "oddsharvester.import.enabled=true",
                        "oddsharvester.import.bookmaker-aliases="
                                + "Known Book=bookmaker:one|Known Book|provider-one;"
                                + "known-book=bookmaker:two|Other Book|provider-two")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining(
                            "normalized alias maps to conflicting bookmaker identities");
                });
    }

    @Test
    void enabledImportRejectsInvalidTrustedTimezoneAtStartup() {
        new ApplicationContextRunner()
                .withUserConfiguration(OddsHarvesterProductionConfiguration.class)
                .withBean(ObjectMapper.class, () -> new ObjectMapper().findAndRegisterModules())
                .withPropertyValues(
                        "oddsharvester.import.enabled=true",
                        "oddsharvester.import.bookmaker-aliases=Known Book=bookmaker:known|Known Book|provider-known",
                        "oddsharvester.import.trusted-timezones=UTC,Not/A_Real_Zone")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("Not/A_Real_Zone");
                });
    }
}
