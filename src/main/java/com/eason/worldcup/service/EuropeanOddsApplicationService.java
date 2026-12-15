package com.eason.worldcup.service;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteRecord;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAssociationProjection;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQueryService;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.EuropeanOddsQuoteQueryResponse;
import com.eason.worldcup.model.MatchSchedule;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@Service
public class EuropeanOddsApplicationService {
    private final DataRepository dataRepository;
    private final ObjectProvider<EuropeanOddsQuoteQueryService> queryServiceProvider;
    private final String archivePath;

    public EuropeanOddsApplicationService(
            DataRepository dataRepository,
            ObjectProvider<EuropeanOddsQuoteQueryService> queryServiceProvider,
            @Value("${oddsharvester.archive.path:}") String archivePath) {
        this.dataRepository = Objects.requireNonNull(dataRepository, "dataRepository");
        this.queryServiceProvider = Objects.requireNonNull(queryServiceProvider, "queryServiceProvider");
        this.archivePath = archivePath == null ? "" : archivePath.trim();
    }

    public EuropeanOddsQuoteQueryResponse query(
            Competition competition,
            String matchId,
            String bookmakerId,
            OddsMarketType marketType,
            OddsPeriod period,
            String outcomeKey,
            EuropeanOddsQuoteType quoteType,
            Instant sourceTimeFrom,
            Instant sourceTimeTo) {
        if (competition == null) throw new IllegalArgumentException("competition is required");
        if (matchId == null || matchId.isBlank()) throw new IllegalArgumentException("matchId is required");

        MatchSchedule target = dataRepository.getSchedules(competition).stream()
                .filter(schedule -> matchId.equals(schedule.getMatchId()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "应用比赛不存在：" + matchId));

        if (archivePath.isBlank()) {
            throw unavailable("oddsharvester.archive.path is not configured");
        }
        final Path directory;
        try {
            Path configuredPath = Path.of(archivePath);
            if (!configuredPath.isAbsolute()) {
                throw unavailable("oddsharvester.archive.path must be an absolute path");
            }
            directory = configuredPath.normalize();
        } catch (InvalidPathException ex) {
            throw unavailable("configured OddsHarvester archive path is invalid");
        }
        if (!Files.isDirectory(directory) || !Files.isReadable(directory)) {
            throw unavailable("configured OddsHarvester archive directory is missing or unreadable");
        }

        EuropeanOddsQuoteQueryService queryService = queryServiceProvider.getIfAvailable();
        if (queryService == null) {
            throw unavailable("OddsHarvester archive query is not enabled");
        }

        EuropeanOddsQuoteQuery query = new EuropeanOddsQuoteQuery(
                matchId, null, bookmakerId, marketType, period, outcomeKey,
                quoteType, sourceTimeFrom, sourceTimeTo);
        try {
            List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> associated =
                    queryService.queryAssociated(query, dataRepository.getSchedules(competition));
            List<EuropeanOddsQuoteQueryResponse.Quote> quotes = associated.stream()
                    .map(this::toQuote)
                    .toList();
            return new EuropeanOddsQuoteQueryResponse(toMatchSummary(target), quotes);
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "OddsHarvester archive could not be read completely", ex);
        }
    }

    private EuropeanOddsQuoteQueryResponse.MatchSummary toMatchSummary(MatchSchedule match) {
        return new EuropeanOddsQuoteQueryResponse.MatchSummary(
                match.getCompetition().name(), match.getMatchId(), match.getMatchDate(),
                match.getKickoffTime(), match.getHomeTeamCn(), match.getAwayTeamCn(),
                match.getHomeTeamEn(), match.getAwayTeamEn(), match.getVenue());
    }

    private EuropeanOddsQuoteQueryResponse.Quote toQuote(
            EuropeanOddsMatchAssociationProjection.AssociatedObservation row) {
        EuropeanOddsQuoteRecord quote = row.observation().quote();
        return new EuropeanOddsQuoteQueryResponse.Quote(
                row.observation().batchId(), quote.quoteId(), quote.sourceMatchId(),
                quote.bookmaker().bookmakerId(), quote.bookmaker().canonicalName(),
                quote.marketType(), quote.period(), quote.marketLine(), quote.outcomeKey(),
                quote.quoteType(), quote.odds(), quote.sourceTimestamp(), quote.capturedAt(),
                row.status().name(), row.reason(), row.candidateMatchIds());
    }

    private ResponseStatusException unavailable(String reason) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, reason);
    }
}
