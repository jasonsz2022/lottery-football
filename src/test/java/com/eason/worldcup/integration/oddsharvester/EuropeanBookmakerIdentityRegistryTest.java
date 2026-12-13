package com.eason.worldcup.integration.oddsharvester;

import com.eason.worldcup.integration.oddsharvester.model.EuropeanBookmakerIdentityRegistry;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class EuropeanBookmakerIdentityRegistryTest {
    private EuropeanBookmakerIdentityRegistry registry() {
        return new EuropeanBookmakerIdentityRegistry("registry-v1", Map.of(
                "Betclic.fr", new EuropeanBookmakerIdentityRegistry.Entry("bookmaker:betclic", "Betclic", "provider-1"),
                "Betclic", new EuropeanBookmakerIdentityRegistry.Entry("bookmaker:betclic", "Betclic", "provider-1")));
    }
    @Test void resolvesOnlyExplicitAliasesAndRetainsRawNameAndVersion() {
        var resolved = registry().resolve("  BETCLIC.FR ").orElseThrow();
        assertEquals("bookmaker:betclic", resolved.bookmakerId());
        assertEquals("  BETCLIC.FR ", resolved.rawName());
        assertEquals("registry-v1", resolved.identityRegistryVersion());
    }
    @Test void preservesUnicodeLettersDuringAliasNormalization() {
        var registry = new EuropeanBookmakerIdentityRegistry("v1", Map.of(
                "CaféBet", new EuropeanBookmakerIdentityRegistry.Entry("id-cafe", "CaféBet", "")));
        assertEquals("id-cafe", registry.resolve("CAFÉBET").orElseThrow().bookmakerId());
    }
    @Test void unknownNamesRemainUnresolved() { assertTrue(registry().resolve("Bet Click Official").isEmpty()); }
    @Test void rejectsNormalizedAliasCollision() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanBookmakerIdentityRegistry("v1", Map.of(
                "Bet-clic", new EuropeanBookmakerIdentityRegistry.Entry("id-1", "Betclic", ""),
                "Bet clic", new EuropeanBookmakerIdentityRegistry.Entry("id-2", "Other", ""))));
    }
    @Test void rejectsOneIdWithConflictingCanonicalNames() {
        assertThrows(IllegalArgumentException.class, () -> new EuropeanBookmakerIdentityRegistry("v1", Map.of(
                "alias-a", new EuropeanBookmakerIdentityRegistry.Entry("same-id", "Name A", ""),
                "alias-b", new EuropeanBookmakerIdentityRegistry.Entry("same-id", "Name B", ""))));
    }
    @Test void versionUpgradeIsExplicitAndChangesIdentityEvidenceVersion() {
        var v1 = registry();
        var v2 = new EuropeanBookmakerIdentityRegistry("registry-v2", Map.of(
                "Betclic.fr", new EuropeanBookmakerIdentityRegistry.Entry("bookmaker:betclic", "Betclic", "provider-1")));
        assertEquals("registry-v1", v1.resolve("Betclic.fr").orElseThrow().identityRegistryVersion());
        assertEquals("registry-v2", v2.resolve("Betclic.fr").orElseThrow().identityRegistryVersion());
    }
}
