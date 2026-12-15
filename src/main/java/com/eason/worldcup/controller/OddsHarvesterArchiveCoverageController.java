package com.eason.worldcup.controller;

import com.eason.worldcup.integration.oddsharvester.OddsHarvesterArchiveCoverageService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only OddsHarvester archive inventory endpoint. */
@RestController
@RequestMapping("/api/football/oddsharvester")
public final class OddsHarvesterArchiveCoverageController {
    private final OddsHarvesterArchiveCoverageService coverageService;

    public OddsHarvesterArchiveCoverageController(OddsHarvesterArchiveCoverageService coverageService) {
        this.coverageService = coverageService;
    }

    @GetMapping("/archive-coverage")
    public OddsHarvesterArchiveCoverageService.Report archiveCoverage() {
        return coverageService.report();
    }
}
