package com.chesstournamentmanager;

public record Tournament(long id, String name, TournamentFormat format, int roundLimit,
                         int currentRound, boolean complete, int playerCount) {
    @Override
    public String toString() {
        return name + " — " + format + (complete ? " (complete)" : "");
    }
}
