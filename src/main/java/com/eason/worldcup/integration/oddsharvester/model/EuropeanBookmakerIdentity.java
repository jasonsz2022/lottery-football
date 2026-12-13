package com.eason.worldcup.integration.oddsharvester.model;

/** Stable internal bookmaker identity, separate from the source display name. */
public record EuropeanBookmakerIdentity(String bookmakerId, String canonicalName, String rawName,
        String sourceProviderId, String identityRegistryVersion) {
    public EuropeanBookmakerIdentity {
        requireText(bookmakerId, "bookmakerId");
        requireText(canonicalName, "canonicalName");
        requireText(rawName, "rawName");
        requireText(identityRegistryVersion, "identityRegistryVersion");
        sourceProviderId = sourceProviderId == null ? "" : sourceProviderId.trim();
    }
    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " must not be blank");
    }
}
