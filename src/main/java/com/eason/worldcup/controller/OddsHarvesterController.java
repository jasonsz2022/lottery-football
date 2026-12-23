package com.eason.worldcup.controller;

import com.eason.worldcup.integration.oddsharvester.HeadToHeadOpeningOddsAnalyzer;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterAnalysisService;
import com.eason.worldcup.integration.oddsharvester.OddsHarvesterProductionService;
import com.eason.worldcup.integration.oddsharvester.OddsMovementAnalyzer;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAssociationProjection;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/** Read-only API for archived OddsHarvester observations and analysis. */
@RestController
@RequestMapping("/api/football/odds-harvester")
public class OddsHarvesterController {

    public record HeadToHeadAnalysisRequest(
            HeadToHeadOpeningOddsAnalyzer.Fixture current,
            List<HeadToHeadOpeningOddsAnalyzer.Fixture> verifiedHistory) { }

    private final OddsHarvesterProductionService productionService;
    private final OddsHarvesterAnalysisService analysisService;

    public OddsHarvesterController(
            OddsHarvesterProductionService productionService,
            OddsHarvesterAnalysisService analysisService) {
        this.productionService = productionService;
        this.analysisService = analysisService;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail invalidRequest(IllegalArgumentException exception) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                exception.getMessage() == null ? "Invalid request" : exception.getMessage());
        detail.setTitle("Invalid OddsHarvester request");
        return detail;
    }

    @GetMapping("/batches")
    public List<OddsHarvesterProductionService.BatchSummary> batches() throws IOException {
        return productionService.listBatches();
    }

    @GetMapping("/quotes")
    public List<EuropeanOddsMatchAssociationProjection.AssociatedObservation> quotes(
            @RequestParam(required = false) String applicationMatchId,
            @RequestParam(required = false) String sourceMatchId,
            @RequestParam(required = false) String bookmakerId,
            @RequestParam(required = false) OddsMarketType marketType,
            @RequestParam(required = false) OddsPeriod period,
            @RequestParam(required = false) String outcomeKey,
            @RequestParam(required = false) EuropeanOddsQuoteType quoteType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant sourceTimeFromInclusive,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant sourceTimeToExclusive)
            throws IOException {
        EuropeanOddsQuoteQuery query = new EuropeanOddsQuoteQuery(
                applicationMatchId, sourceMatchId, bookmakerId, marketType, period,
                outcomeKey, quoteType, sourceTimeFromInclusive, sourceTimeToExclusive);
        return productionService.query(query);
    }

    @GetMapping("/coverage")
    public OddsHarvesterProductionService.CoverageReport coverage(
            @RequestParam(required = false) Instant evaluatedAt) throws IOException {
        return productionService.coverage(evaluatedAt == null ? Instant.now() : evaluatedAt);
    }

    @GetMapping("/analysis/movement")
    public OddsMovementAnalyzer.Evaluation movement(
            @RequestParam String applicationMatchId,
            @RequestParam List<String> coreBookmakerIds) throws IOException {
        return analysisService.analyzeMovement(applicationMatchId, coreBookmakerIds);
    }

    /**
     * The legacy verifiedHistory request property contains untrusted fixture claims.
     * The analysis service independently verifies every fixture against the server-owned
     * evidence registry before querying the OddsHarvester archive. No IDs are inferred
     * from names, aliases, translations, or fuzzy matching.
     */
    @PostMapping("/analysis/head-to-head")
    public HeadToHeadOpeningOddsAnalyzer.Evaluation headToHead(
            @RequestBody HeadToHeadAnalysisRequest request) throws IOException {
        if (request == null) {
            throw new IllegalArgumentException("request body is required");
        }
        return analysisService.analyzeHeadToHead(request.current(), request.verifiedHistory());
    }
}
