package com.chesstournamentmanager;

public enum TournamentFormat {
    ROUND_ROBIN("Round Robin"),
    SWISS("Swiss");

    private final String label;

    TournamentFormat(String label) {
        this.label = label;
    }

    @Override
    public String toString() {
        return label;
    }
}
