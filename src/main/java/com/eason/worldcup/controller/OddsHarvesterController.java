package com.eason.worldcup.controller;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterProductionService;
import com.eason.worldcup.integration.oddsharvester.model.EuropeanOddsQuoteType;
import com.eason.worldcup.integration.oddsharvester.model.OddsMarketType;
import com.eason.worldcup.integration.oddsharvester.model.OddsPeriod;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsQuoteQuery;
import com.eason.worldcup.integration.oddsharvester.persistence.EuropeanOddsMatchAssociationProjection;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/** Read-only API for archived OddsHarvester observations and coverage. */
@RestController
@RequestMapping("/api/football/odds-harvester")
public class OddsHarvesterController {

    private final OddsHarvesterProductionService productionService;

    public OddsHarvesterController(OddsHarvesterProductionService productionService) {
        this.productionService = productionService;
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
}
