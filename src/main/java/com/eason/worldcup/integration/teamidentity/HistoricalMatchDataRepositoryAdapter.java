package com.eason.worldcup.integration.teamidentity;

import com.eason.worldcup.model.HistoricalMatch;
import com.eason.worldcup.service.DataRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Read-only bridge from DataRepository's national-team and club history collections
 * to the verified historical-match identity projection.
 *
 * The caller must provide the registry and exact source-competition contexts. This
 * adapter neither creates verification assertions nor mutates repository data.
 */
public final class HistoricalMatchDataRepositoryAdapter {
    private final DataRepository repository;
    private final HistoricalMatchIdentityProjection projection;
    private final Map<String, HistoricalMatchIdentityProjection.CompetitionContext> contexts;

    public HistoricalMatchDataRepositoryAdapter(
            DataRepository repository,
            TeamIdentityRegistry registry,
            Map<String, HistoricalMatchIdentityProjection.CompetitionContext> contexts) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.projection = new HistoricalMatchIdentityProjection(
                Objects.requireNonNull(registry, "registry"));
        this.contexts = Map.copyOf(Objects.requireNonNull(contexts, "contexts"));
    }

    /**
     * Projects a snapshot of both repository collections in deterministic order:
     * national-team rows first, followed by club rows. Source objects are never changed.
     */
    public HistoricalMatchIdentityProjection.Result project() {
        List<HistoricalMatch> rows = new ArrayList<>();
        rows.addAll(repository.getHistoricalMatches());
        rows.addAll(repository.getClubHistoricalMatches());
        return projection.project(rows, contexts);
    }
}
