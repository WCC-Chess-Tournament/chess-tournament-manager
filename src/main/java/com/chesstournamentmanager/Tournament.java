package com.chesstournamentmanager;

/**
 * Summary of one saved tournament. Use {@link TournamentRepository#load(long)}
 * to retrieve the corresponding standings and matches.
 *
 * @param id database identifier, which distinguishes events with identical names
 * @param name event name shown to players and organizers
 * @param format pairing and progression rules
 * @param roundLimit number of planned Swiss rounds, or zero for Round Robin
 * @param currentRound latest generated Swiss round, or zero before pairing or in Round Robin
 * @param complete whether every scheduled game has a result and all planned rounds have been generated
 * @param playerCount number of players in the roster at the start of the event
 */
public record Tournament(long id, String name, TournamentFormat format, int roundLimit,
                         int currentRound, boolean complete, int playerCount) {
    /**
     * Builds the tournament selector label.
     *
     * @return event name, format and a completion marker for finished events
     */
    @Override
    public String toString() {
        return name + " — " + format + (complete ? " (complete)" : "");
    }
}
