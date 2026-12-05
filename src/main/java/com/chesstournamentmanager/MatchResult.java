package com.chesstournamentmanager;

public enum MatchResult {
    WHITE_WIN("1-0", 2, 0),
    BLACK_WIN("0-1", 0, 2),
    DRAW("1/2-1/2", 1, 1),
    BYE("Bye (1 point)", 2, 0);

    private final String label;
    private final int whiteHalfPoints;
    private final int blackHalfPoints;

    MatchResult(String label, int whiteHalfPoints, int blackHalfPoints) {
        this.label = label;
        this.whiteHalfPoints = whiteHalfPoints;
        this.blackHalfPoints = blackHalfPoints;
    }

    public int whiteHalfPoints() {
        return whiteHalfPoints;
    }

    public int blackHalfPoints() {
        return blackHalfPoints;
    }

    @Override
    public String toString() {
        return label;
    }
}
