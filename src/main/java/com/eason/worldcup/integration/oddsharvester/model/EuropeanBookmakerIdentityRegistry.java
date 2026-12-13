package com.eason.worldcup.integration.oddsharvester.model;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

 /** Explicit immutable alias registry. Unknown names are never guessed or fuzzy-matched. */
public final class EuropeanBookmakerIdentityRegistry {
    public record Entry(String bookmakerId, String canonicalName, String sourceProviderId) {
        public Entry {
            if (bookmakerId == null || bookmakerId.isBlank() || canonicalName == null || canonicalName.isBlank())
                throw new IllegalArgumentException("bookmakerId and canonicalName are required");
            sourceProviderId = sourceProviderId == null ? "" : sourceProviderId.trim();
        }
    }

    private final String version;
    private final Map<String, Entry> aliases;

    public EuropeanBookmakerIdentityRegistry(String version, Map<String, Entry> aliasEntries) {
        if (version == null || version.isBlank()) throw new IllegalArgumentException("registry version is required");
        if (aliasEntries == null || aliasEntries.isEmpty()) throw new IllegalArgumentException("at least one explicit alias is required");
        this.version = version.trim();
        Map<String, Entry> copy = new LinkedHashMap<>();
        Map<String, String> canonicalById = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> item : aliasEntries.entrySet()) {
            String alias = normalize(item.getKey());
            Entry entry = item.getValue();
            if (alias.isBlank() || entry == null) throw new IllegalArgumentException("alias and entry are required");
            String previousCanonical = canonicalById.putIfAbsent(entry.bookmakerId(), entry.canonicalName());
            if (previousCanonical != null && !previousCanonical.equals(entry.canonicalName()))
                throw new IllegalArgumentException("bookmakerId maps to conflicting canonical names: " + entry.bookmakerId());
            Entry previous = copy.putIfAbsent(alias, entry);
            if (previous != null && !previous.equals(entry))
                throw new IllegalArgumentException("normalized alias maps to conflicting bookmaker identities: " + item.getKey());
        }
        this.aliases = Map.copyOf(copy);
    }

    public String version() { return version; }

    public Optional<EuropeanBookmakerIdentity> resolve(String rawName) {
        Entry entry = aliases.get(normalize(rawName));
        if (entry == null) return Optional.empty();
        return Optional.of(new EuropeanBookmakerIdentity(entry.bookmakerId(), entry.canonicalName(),
                rawName, entry.sourceProviderId(), version));
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String normalized = Normalizer.normalize(value.trim(), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return normalized.codePoints().filter(Character::isLetterOrDigit)
                .mapToObj(Character::toString).collect(Collectors.joining());
    }
}
