package com.chesstournamentmanager;

import java.util.List;

public record TournamentSnapshot(Tournament tournament, List<Standing> standings,
                                 List<TournamentMatch> matches) {
    public TournamentSnapshot {
        standings = List.copyOf(standings);
        matches = List.copyOf(matches);
    }
}
