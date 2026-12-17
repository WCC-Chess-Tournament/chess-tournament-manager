package com.chesstournamentmanager;

import java.util.List;

/**
 * Immutable tournament state from a single read or update.
 *
 * @param tournament event summary and progress
 * @param standings player totals, ordered by descending score when loaded from the repository
 * @param matches generated pairings and byes, including games awaiting results
 */
public record TournamentSnapshot(Tournament tournament, List<Standing> standings,
                                 List<TournamentMatch> matches) {
    /**
     * Copies both lists so later changes to the supplied collections cannot affect this snapshot.
     *
     * @param tournament summary of the event
     * @param standings player totals at snapshot time
     * @param matches pairings at snapshot time
     * @throws NullPointerException if either list is null or contains a null element
     */
    public TournamentSnapshot {
        standings = List.copyOf(standings);
        matches = List.copyOf(matches);
    }
}
