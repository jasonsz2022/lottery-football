package com.eason.worldcup.integration.oddsharvester;

import java.util.Objects;

/** Loader-owned capability proving that source-name mappings were independently reviewed. */
public final class VerifiedFootballDataUkH2HSourceIdentityRegistry {
    private final FootballDataUkH2HSourceIdentityRegistry registry;
    private final Object trustAnchor;
    private final FootballDataUkH2HSourceIdentityEvidenceVerifier.VerifiedIdentityDocument evidence;

    VerifiedFootballDataUkH2HSourceIdentityRegistry(
            FootballDataUkH2HSourceIdentityRegistry registry, Object trustAnchor,
            FootballDataUkH2HSourceIdentityEvidenceVerifier.VerifiedIdentityDocument evidence) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.trustAnchor = Objects.requireNonNull(trustAnchor, "trustAnchor");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
    }

    public FootballDataUkH2HSourceIdentityRegistry registry() { return registry; }
    public FootballDataUkH2HSourceIdentityEvidenceVerifier.VerifiedIdentityDocument evidence() {
        return evidence;
    }
    boolean wasIssuedBy(Object expectedTrustAnchor) { return trustAnchor == expectedTrustAnchor; }
}
