package com.chesstournamentmanager;

public record Standing(String username, String fullName, int scoreHalfPoints, int played,
                       int wins, int draws, int losses, int byes, int whiteGames, int blackGames) {
    public String pointsLabel() {
        return scoreHalfPoints / 2 + (scoreHalfPoints % 2 == 0 ? "" : ".5");
    }
}
