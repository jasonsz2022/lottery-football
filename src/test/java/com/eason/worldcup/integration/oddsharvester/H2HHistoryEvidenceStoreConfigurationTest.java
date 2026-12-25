package com.eason.worldcup.integration.oddsharvester;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

class H2HHistoryEvidenceStoreConfigurationTest {
    @Test
    void safeFallbackIsRegisteredWhenNoStoreIsConfigured() {
        try (var context = new AnnotationConfigApplicationContext(H2HHistoryEvidenceStoreConfiguration.class)) {
            assertInstanceOf(FailClosedH2HHistoryEvidenceStore.class,
                    context.getBean(VerifiedH2HHistoryEvidence.EvidenceStore.class));
        }
    }

    @Test
    void configuredServerOwnedStoreSuppressesFallback() {
        var custom = new VerifiedH2HHistoryEvidence.EvidenceStore() {
            @Override
            public Optional<VerifiedH2HHistoryEvidence.WindowManifest> findWindowManifest(
                    String fixture, String competition, String home, String away, LocalDate from, LocalDate to) {
                return Optional.empty();
            }

            @Override
            public Optional<VerifiedH2HHistoryEvidence.FixtureResultEvidence> findFixtureResult(String fixtureId) {
                return Optional.empty();
            }
        };
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(VerifiedH2HHistoryEvidence.EvidenceStore.class, () -> custom);
            context.register(H2HHistoryEvidenceStoreConfiguration.class);
            context.refresh();
            assertSame(custom, context.getBean(VerifiedH2HHistoryEvidence.EvidenceStore.class));
        }
    }
}
