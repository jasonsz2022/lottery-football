package com.eason.worldcup.model.european;

/** Bookmaker identity and source metadata for the European-odds domain. */
public record EuropeanBookmaker(String bookmakerId, String name, String source) {
    public EuropeanBookmaker {
        if (bookmakerId == null || bookmakerId.isBlank()) throw new IllegalArgumentException("bookmakerId is required");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("name is required");
    }
}
