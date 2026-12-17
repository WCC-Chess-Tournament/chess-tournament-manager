package com.chesstournamentmanager;

/**
 * One player's totals in a single tournament. Color assignments include pending
 * games, while played games and win, draw and loss counts require a result.
 *
 * @param username identifier in the frozen roster
 * @param fullName display name recorded when the event started
 * @param scoreHalfPoints total in half-points, including two for each bye
 * @param played number of scored games against opponents
 * @param wins number of victories against opponents
 * @param draws number of drawn games
 * @param losses number of defeats
 * @param byes number of automatic Swiss byes
 * @param whiteGames number of pairings as White, excluding byes
 * @param blackGames number of pairings as Black
 */
public record Standing(String username, String fullName, int scoreHalfPoints, int played,
                       int wins, int draws, int losses, int byes, int whiteGames, int blackGames) {
    /**
     * Converts the integer score to ordinary chess points for display.
     *
     * @return a whole number or a number ending in {@code .5}
     */
    public String pointsLabel() {
        return scoreHalfPoints / 2 + (scoreHalfPoints % 2 == 0 ? "" : ".5");
    }
}
