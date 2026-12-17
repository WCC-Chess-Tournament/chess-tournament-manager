package com.chesstournamentmanager;

/** Determines when pairings are created and which results may be amended. */
public enum TournamentFormat {
    /** Each pair meets once, with all games available from the start in any order. */
    ROUND_ROBIN("Round Robin"),
    /** Each new round uses the standings and opponents from previously scored rounds. */
    SWISS("Swiss");

    /** Format name used in tournament selectors. */
    private final String label;

    /**
     * Associates a format with its display name.
     *
     * @param label human-readable name
     */
    TournamentFormat(String label) {
        this.label = label;
    }

    /**
     * Formats the choice for display.
     *
     * @return the format name shown in the user interface
     */
    @Override
    public String toString() {
        return label;
    }
}
