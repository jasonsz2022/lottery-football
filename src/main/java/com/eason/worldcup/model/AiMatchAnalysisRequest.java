package com.eason.worldcup.model;

public class AiMatchAnalysisRequest {

    private MatchPredictionResponse match;

    private HeadToHeadOverviewResponse context;

    private String modelMode;

    private String modelProvider;

    public MatchPredictionResponse getMatch() {
        return match;
    }

    public void setMatch(MatchPredictionResponse match) {
        this.match = match;
    }

    public HeadToHeadOverviewResponse getContext() {
        return context;
    }

    public void setContext(HeadToHeadOverviewResponse context) {
        this.context = context;
    }

    public String getModelMode() {
        return modelMode;
    }

    public void setModelMode(String modelMode) {
        this.modelMode = modelMode;
    }

    public String getModelProvider() {
        return modelProvider;
    }

    public void setModelProvider(String modelProvider) {
        this.modelProvider = modelProvider;
    }
}
