package com.chesstournamentmanager;

public record TournamentMatch(long id, long tournamentId, int roundNumber,
                              String whiteUsername, String blackUsername, MatchResult result, String pgn) {
    public TournamentMatch {
        pgn = pgn == null ? "" : pgn;
    }

    public TournamentMatch(long id, long tournamentId, int roundNumber,
                           String whiteUsername, String blackUsername, MatchResult result) {
        this(id, tournamentId, roundNumber, whiteUsername, blackUsername, result, "");
    }
}
