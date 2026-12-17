package com.chesstournamentmanager;

/**
 * A recorded outcome with scores expressed in half-points. A game awaiting a
 * result has a null {@link TournamentMatch#result()}.
 */
public enum MatchResult {
    /** White earns one point. */
    WHITE_WIN("1-0", 2, 0),
    /** Black earns one point. */
    BLACK_WIN("0-1", 0, 2),
    /** Each player earns half a point. */
    DRAW("1/2-1/2", 1, 1),
    /** An unpaired Swiss player earns one point without playing or recording a win. */
    BYE("Bye (1 point)", 2, 0);

    /** Score notation or the display text for a bye. */
    private final String label;
    /** Score increment for White or the player receiving the bye. */
    private final int whiteHalfPoints;
    /** Score increment for Black, zero when there is no opponent. */
    private final int blackHalfPoints;

    /**
     * Associates the score displayed for the outcome with each side's award.
     *
     * @param label text shown in the results table
     * @param whiteHalfPoints award to White in half-points
     * @param blackHalfPoints award to Black in half-points
     */
    MatchResult(String label, int whiteHalfPoints, int blackHalfPoints) {
        this.label = label;
        this.whiteHalfPoints = whiteHalfPoints;
        this.blackHalfPoints = blackHalfPoints;
    }

    /**
     * Returns the award for the first entry in the pairing.
     *
     * @return half-points earned by White or by the bye recipient
     */
    public int whiteHalfPoints() {
        return whiteHalfPoints;
    }

    /**
     * Returns the award for the second entry in the pairing.
     *
     * @return half-points earned by Black, or zero for a bye
     */
    public int blackHalfPoints() {
        return blackHalfPoints;
    }

    /**
     * Formats the outcome for display.
     *
     * @return the PGN result marker for a played game or a descriptive bye label
     */
    @Override
    public String toString() {
        return label;
    }
}
