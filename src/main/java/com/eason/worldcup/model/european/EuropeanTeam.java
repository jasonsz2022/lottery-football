package com.eason.worldcup.model.european;

/** Team identity owned by the European-odds data domain. */
public record EuropeanTeam(String teamId, String name, String country) {
    public EuropeanTeam {
        if (teamId == null || teamId.isBlank()) throw new IllegalArgumentException("teamId is required");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("name is required");
    }
}
