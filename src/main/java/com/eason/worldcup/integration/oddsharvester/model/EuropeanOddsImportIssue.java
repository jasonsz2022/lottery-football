package com.eason.worldcup.integration.oddsharvester.model;

/** A durable, machine-readable explanation for a batch import decision. */
public record EuropeanOddsImportIssue(String code, String message, String sourceMatchId,
        String bookmakerRawName, Severity severity) {
    public enum Severity { WARNING, ERROR }
    public EuropeanOddsImportIssue {
        if (code == null || code.isBlank()) throw new IllegalArgumentException("issue code is required");
        if (message == null || message.isBlank()) throw new IllegalArgumentException("issue message is required");
        sourceMatchId = sourceMatchId == null ? "" : sourceMatchId.trim();
        bookmakerRawName = bookmakerRawName == null ? "" : bookmakerRawName;
        if (severity == null) throw new IllegalArgumentException("issue severity is required");
    }
}
