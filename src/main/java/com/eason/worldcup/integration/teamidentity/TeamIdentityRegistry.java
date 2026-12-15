package com.eason.worldcup.integration.teamidentity;

import java.time.Instant;
import java.time.LocalDate;
import java.text.Normalizer;
import java.util.*;

/**
 * Offline, immutable, in-memory team identity registry.
 * It accepts only explicitly verified assertions with retained evidence.
 * This class deliberately has no persistence, network, CSV, Spring, or Analyzer dependency.
 */
public final class TeamIdentityRegistry {
    public enum EntityType { SENIOR, RESERVE, YOUTH, NATIONAL, WOMEN, OTHER }
    public enum VerificationState { UNVERIFIED, VERIFIED, REVOKED }
    public enum ResolutionStatus { MATCHED, UNRESOLVED, AMBIGUOUS, CONFLICTING_EVIDENCE }

    public record TeamIdentity(String teamId, EntityType entityType, boolean active) {
        public TeamIdentity {
            require(teamId, "teamId");
            Objects.requireNonNull(entityType, "entityType");
        }
    }

    public record IdentityEvidence(String evidenceId, String evidenceType, String durableReference,
                                   String contentDigest, Instant capturedAt, String verifier,
                                   String verificationMethod, String decisionNote) {
        public IdentityEvidence {
            require(evidenceId, "evidenceId");
            require(evidenceType, "evidenceType");
            require(durableReference, "durableReference");
            Objects.requireNonNull(capturedAt, "capturedAt");
            require(verifier, "verifier");
            require(verificationMethod, "verificationMethod");
            require(decisionNote, "decisionNote");
        }
    }

    public record AliasAssertion(String aliasId, String teamId, String providerNamespace,
                                 String providerEntityId, String alias, String locale,
                                 String competitionScope, String territoryScope,
                                 LocalDate validFrom, LocalDate validUntil,
                                 EntityType entityType, VerificationState state,
                                 List<String> evidenceIds) {
        public AliasAssertion {
            require(aliasId, "aliasId");
            require(teamId, "teamId");
            require(alias, "alias");
            Objects.requireNonNull(entityType, "entityType");
            Objects.requireNonNull(state, "state");
            evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
            if ((providerNamespace == null) != (providerEntityId == null))
                throw new IllegalArgumentException("provider namespace and entity ID must be supplied together");
            if (validFrom != null && validUntil != null && validUntil.isBefore(validFrom))
                throw new IllegalArgumentException("validUntil precedes validFrom");
        }
    }

    public record IdentityAuditEvent(String eventId, String subjectId, String action,
                                     Instant occurredAt, String actor, String reason) {
        public IdentityAuditEvent {
            require(eventId, "eventId"); require(subjectId, "subjectId"); require(action, "action");
            Objects.requireNonNull(occurredAt, "occurredAt"); require(actor, "actor"); require(reason, "reason");
        }
    }

    public record Query(String alias, String providerNamespace, String providerEntityId,
                        String locale, String competition, String territory,
                        EntityType entityType, LocalDate eventDate) {
        public Query {
            require(alias, "alias");
            if ((providerNamespace == null) != (providerEntityId == null))
                throw new IllegalArgumentException("query provider namespace and entity ID must be supplied together");
            Objects.requireNonNull(entityType, "entityType");
            Objects.requireNonNull(eventDate, "eventDate");
        }
    }

    public record Resolution(ResolutionStatus status, String teamId, String reasonCode) {
        public Resolution {
            Objects.requireNonNull(status, "status");
            require(reasonCode, "reasonCode");
            if ((status == ResolutionStatus.MATCHED) != (teamId != null))
                throw new IllegalArgumentException("only MATCHED may contain a teamId");
        }
    }

    private final Map<String, TeamIdentity> teams;
    private final List<AliasAssertion> aliases;
    private final Map<String, IdentityEvidence> evidence;
    private final List<IdentityAuditEvent> auditEvents;

    public TeamIdentityRegistry(Collection<TeamIdentity> teams, Collection<AliasAssertion> aliases,
                                Collection<IdentityEvidence> evidence,
                                Collection<IdentityAuditEvent> auditEvents) {
        this.teams = uniqueMap(teams, TeamIdentity::teamId, "teamId");
        this.evidence = uniqueMap(evidence, IdentityEvidence::evidenceId, "evidenceId");
        this.aliases = aliases == null ? List.of() : List.copyOf(aliases);
        this.auditEvents = auditEvents == null ? List.of() : List.copyOf(auditEvents);
        Set<String> aliasIds = new HashSet<>();
        for (AliasAssertion a : this.aliases) {
            if (!aliasIds.add(a.aliasId())) throw new IllegalArgumentException("duplicate aliasId: " + a.aliasId());
            if (!this.teams.containsKey(a.teamId())) throw new IllegalArgumentException("unknown teamId: " + a.teamId());
            for (String evidenceId : a.evidenceIds())
                if (!this.evidence.containsKey(evidenceId)) throw new IllegalArgumentException("missing evidence: " + evidenceId);
            if (a.state() == VerificationState.VERIFIED && a.evidenceIds().isEmpty())
                throw new IllegalArgumentException("verified alias requires evidence: " + a.aliasId());
        }
    }

    public List<IdentityAuditEvent> auditEvents() { return auditEvents; }
    public List<AliasAssertion> aliasAssertions() { return aliases; }

    public Resolution resolve(Query query) {
        Objects.requireNonNull(query, "query");
        List<AliasAssertion> candidates = aliases.stream()
                .filter(a -> a.state() == VerificationState.VERIFIED)
                .filter(a -> normalize(a.alias()).equals(normalize(query.alias())))
                .filter(a -> a.entityType() == query.entityType())
                .filter(a -> scopeMatches(a.competitionScope(), query.competition()))
                .filter(a -> scopeMatches(a.territoryScope(), query.territory()))
                .filter(a -> a.locale() == null || Objects.equals(a.locale(), query.locale()))
                .filter(a -> a.validFrom() == null || !query.eventDate().isBefore(a.validFrom()))
                .filter(a -> a.validUntil() == null || !query.eventDate().isAfter(a.validUntil()))
                .filter(a -> providerMatches(a, query))
                .filter(a -> teams.get(a.teamId()).active())
                .toList();

        if (query.providerNamespace() != null) {
            Set<String> providerTeams = aliases.stream()
                    .filter(a -> a.state() == VerificationState.VERIFIED)
                    .filter(a -> Objects.equals(a.providerNamespace(), query.providerNamespace()))
                    .filter(a -> Objects.equals(a.providerEntityId(), query.providerEntityId()))
                    // Provider IDs are unique within provider namespace + entity type,
                    // not within a competition/territory scope. Scope filtering here would
                    // hide cross-competition identity collisions.
                    .filter(a -> a.entityType() == query.entityType())
                    .filter(a -> a.validFrom() == null || !query.eventDate().isBefore(a.validFrom()))
                    .filter(a -> a.validUntil() == null || !query.eventDate().isAfter(a.validUntil()))
                    .map(AliasAssertion::teamId).collect(java.util.stream.Collectors.toSet());
            if (providerTeams.size() > 1)
                return new Resolution(ResolutionStatus.CONFLICTING_EVIDENCE, null, "PROVIDER_ID_ASSIGNED_TO_MULTIPLE_TEAMS");
        }

        Set<String> teamIds = candidates.stream().map(AliasAssertion::teamId)
                .collect(java.util.stream.Collectors.toCollection(TreeSet::new));
        if (teamIds.isEmpty()) return new Resolution(ResolutionStatus.UNRESOLVED, null, "NO_VERIFIED_IN_SCOPE_ALIAS");
        if (teamIds.size() > 1) return new Resolution(ResolutionStatus.AMBIGUOUS, null, "MULTIPLE_VERIFIED_TEAMS_MATCH");
        return new Resolution(ResolutionStatus.MATCHED, teamIds.iterator().next(), "EXACT_VERIFIED_ALIAS");
    }

    private static boolean providerMatches(AliasAssertion a, Query q) {
        if (q.providerNamespace() == null) return true;
        return Objects.equals(a.providerNamespace(), q.providerNamespace())
                && Objects.equals(a.providerEntityId(), q.providerEntityId());
    }

    private static boolean scopeMatches(String assertionScope, String queryScope) {
        if (assertionScope == null || assertionScope.equals("*")) return true;
        return queryScope != null && assertionScope.equals(queryScope);
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }

    private static void require(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
    }

    private static <T> Map<String, T> uniqueMap(Collection<T> values,
                                                 java.util.function.Function<T, String> key,
                                                 String field) {
        Map<String, T> result = new LinkedHashMap<>();
        if (values != null) for (T value : values) {
            Objects.requireNonNull(value, field + " entry");
            if (result.putIfAbsent(key.apply(value), value) != null)
                throw new IllegalArgumentException("duplicate " + field + ": " + key.apply(value));
        }
        return Map.copyOf(result);
    }
}
