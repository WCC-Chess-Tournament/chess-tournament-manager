package com.chesstournamentmanager;

/**
 * A pairing, its outcome and any saved Portable Game Notation (PGN).
 * A bye occupies a pairing slot for one player, with no opponent or played game.
 *
 * @param id unique match identifier in the database
 * @param tournamentId identifier of the owning event
 * @param roundNumber one-based Swiss round, or zero for Round Robin
 * @param whiteUsername White's username or the bye recipient
 * @param blackUsername Black's username, or null for a bye
 * @param result recorded outcome, {@link MatchResult#BYE} for a bye, or null if pending
 * @param pgn saved notation, empty when no moves were supplied
 */
public record TournamentMatch(long id, long tournamentId, int roundNumber,
                              String whiteUsername, String blackUsername, MatchResult result, String pgn) {
    /**
     * Creates a pairing and represents missing notation with an empty string.
     *
     * @param id match identifier
     * @param tournamentId owning event identifier
     * @param roundNumber Swiss round number or zero for Round Robin
     * @param whiteUsername White or the bye recipient
     * @param blackUsername Black, or null for a bye
     * @param result outcome, or null if pending
     * @param pgn saved notation, which may be null
     */
    public TournamentMatch {
        pgn = pgn == null ? "" : pgn;
    }

    /**
     * Creates a pairing without recorded notation.
     *
     * @param id match identifier
     * @param tournamentId owning event identifier
     * @param roundNumber Swiss round number or zero for Round Robin
     * @param whiteUsername White or the bye recipient
     * @param blackUsername Black, or null for a bye
     * @param result outcome, or null if pending
     */
    public TournamentMatch(long id, long tournamentId, int roundNumber,
                           String whiteUsername, String blackUsername, MatchResult result) {
        this(id, tournamentId, roundNumber, whiteUsername, blackUsername, result, "");
    }
}
