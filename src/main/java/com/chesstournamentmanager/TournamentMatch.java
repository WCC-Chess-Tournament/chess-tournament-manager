package com.chesstournamentmanager;

public record TournamentMatch(long id, long tournamentId, int roundNumber,
                              String whiteUsername, String blackUsername, MatchResult result) {
}
