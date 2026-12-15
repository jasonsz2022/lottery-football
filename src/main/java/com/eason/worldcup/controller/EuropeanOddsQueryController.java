package com.eason.worldcup.controller;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.model.Competition;
import com.eason.worldcup.model.EuropeanOddsQuoteQueryResponse;
import com.eason.worldcup.service.EuropeanOddsApplicationService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

@RestController
@RequestMapping("/api/football/odds-harvester")
public class EuropeanOddsQueryController {
    private final EuropeanOddsApplicationService applicationService;

    public EuropeanOddsQueryController(EuropeanOddsApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    /**
     * Queries archived quotes for one application match.
     * sourceTimeFrom is inclusive; sourceTimeTo is exclusive.
     */
    @GetMapping("/quotes")
    public EuropeanOddsQuoteQueryResponse quotes(
            @RequestParam(value = "competition", defaultValue = "WORLD_CUP") String competition,
            @RequestParam("matchId") String matchId,
            @RequestParam(value = "bookmakerId", required = false) String bookmakerId,
            @RequestParam(value = "marketType", required = false) OddsMarketType marketType,
            @RequestParam(value = "period", required = false) OddsPeriod period,
            @RequestParam(value = "outcomeKey", required = false) String outcomeKey,
            @RequestParam(value = "quoteType", required = false) EuropeanOddsQuoteType quoteType,
            @RequestParam(value = "sourceTimeFrom", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant sourceTimeFrom,
            @RequestParam(value = "sourceTimeTo", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant sourceTimeTo) {
        final Competition parsedCompetition;
        try {
            parsedCompetition = Competition.fromCode(competition);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "不支持的赛事类型：" + competition, ex);
        }
        try {
            return applicationService.query(parsedCompetition, matchId, bookmakerId,
                    marketType, period, outcomeKey, quoteType, sourceTimeFrom, sourceTimeTo);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }
}
