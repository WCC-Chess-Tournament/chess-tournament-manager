package com.chesstournamentmanager;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Documents the PGN syntax accepted by {@link PgnGame} independently of board reconstruction. */
class PgnGameTest {
    /** Creates an independent parser test with no database or board dependencies. */
    PgnGameTest() { }

    /** Treats null, whitespace and a lone byte-order mark as absent notation. */
    @Test
    void blankNotationIsOptional() {
        assertEquals(new PgnGame("", null), PgnGame.parse(null));
        assertEquals(new PgnGame("", null), PgnGame.parse(" \r\n\t "));
        assertEquals(new PgnGame("", null), PgnGame.parse("\uFEFF \n"));
    }

    /** Maps each result marker to its outcome, even when no moves precede the marker. */
    @Test
    void readsAllOutcomesIncludingUnknownAndZeroMoveGames() {
        assertEquals(MatchResult.WHITE_WIN, PgnGame.parse("1-0").result());
        assertEquals(MatchResult.BLACK_WIN, PgnGame.parse("0-1").result());
        assertEquals(MatchResult.DRAW, PgnGame.parse("1/2-1/2").result());
        assertNull(PgnGame.parse("*").result());
        assertNull(PgnGame.parse("[Result \"*\"]\n1.e4 e5 *").result());
    }

    /**
     * Checks that normalization strips a leading byte-order mark and converts line endings while
     * preserving headers.
     */
    @Test
    void acceptsHeadersAndPreservesNotationWithNormalizedNewlines() {
        String pgn = "[Event \"Friday Club\"]\n[White \"Jordan Lee\"]\n"
                + "[Black \"Maya Chen\"]\n[Result \"1-0\"]\n\n1. e4 e5 2. Nf3 Nc6 1-0";
        PgnGame parsed = PgnGame.parse("\uFEFF  " + pgn.replace("\n", "\r\n") + "\r\n  ");
        assertEquals(pgn, parsed.text());
        assertEquals(MatchResult.WHITE_WIN, parsed.result());
    }

    /** Accepts quotes and backslashes escaped inside a tag value. */
    @Test
    void supportsEscapedHeaderQuotesAndBackslashes() {
        String pgn = "[Event \"The \\\"Open\\\" at C:\\\\club\"]\n[Result \"1/2-1/2\"]\n1.d4 d5 1/2-1/2";
        assertEquals(MatchResult.DRAW, PgnGame.parse(pgn).result());
    }

    /** Prevents a comment or nested variation from overriding the main-line result. */
    @Test
    void readsMainlineOutcomeRatherThanResultsInAnnotations() {
        String pgn = "[Result \"1-0\"]\n"
                + "1.e4 {A line with 0-1 and [Result \"0-1\"]} e5 ; 1/2-1/2\n"
                + "2.Nf3 (2.Bc4 (2.d4 d5 0-1) Nc6 1/2-1/2) Nc6 $1 1-0 {finished}";
        assertEquals(MatchResult.WHITE_WIN, PgnGame.parse(pgn).result());
    }

    /** Covers disambiguation, captures, promotion, castling and move suffixes in algebraic notation. */
    @Test
    void permitsStandardSanShapesAndTraditionalMoveAnnotations() {
        String pgn = "1.e4 e5 2.Nf3!? Nc6 3.Bb5 a6 4.Ba4 Nf6 5.O-O Be7 "
                + "6.Nbd2 R1e8 7.Qa6xb7# fxg1=Q+ 8.O-O-O!! 0-0-0? *";
        assertNull(PgnGame.parse(pgn).result());
    }

    /** Accepts spaced move numbers, attached numeric glyphs and engine escape lines. */
    @Test
    void acceptsFlexibleMoveNumberSpacingAndNagBoundaries() {
        assertNull(PgnGame.parse("1 . e4$1 1 ... e5 $255 2 Nf3 $0 Nc6 *").result());
        assertEquals(MatchResult.BLACK_WIN, PgnGame.parse("% ignored engine line\n1.e4 e5 0-1\n; trailing note").result());
    }

    /** Rejects duplicate, invalid or conflicting Result tags, including a conflict with {@code *}. */
    @Test
    void rejectsContradictoryOrInvalidResultHeaders() {
        assertThrows(IllegalArgumentException.class, () -> PgnGame.parse("[Result \"1-0\"] 1.e4 e5 0-1"));
        assertThrows(IllegalArgumentException.class, () -> PgnGame.parse("[Result \"*\"] 1.e4 e5 1-0"));
        assertThrows(IllegalArgumentException.class, () -> PgnGame.parse("[Result \"win\"] 1.e4 e5 1-0"));
        assertThrows(IllegalArgumentException.class, () -> PgnGame.parse("[Result \"1-0\"][Result \"1-0\"] 1-0"));
    }

    /** Requires a single result at the end of the main line and rejects a second game. */
    @Test
    void requiresOneConcludingResultForOneGame() {
        for (String pgn : new String[]{"1.e4 e5", "[Result \"1-0\"]", "1.e4 e5 1-0 1.d4 d5 0-1",
                "1.e4 e5 1-0 [Event \"Second\"] 0-1", "1.e4 e5 1-0 0-1", "1.e4 e5 1-0 $1"}) {
            assertThrows(IllegalArgumentException.class, () -> PgnGame.parse(pgn), pgn);
        }
    }

    /** Checks tag delimiters, header placement and balanced comments and variations. */
    @Test
    void rejectsMalformedHeadersAndUnbalancedAnnotations() {
        for (String pgn : new String[]{"[Event Friday] *", "[Event\"Friday\"] *", "[Event \"Friday\" *",
                "[Event \"Friday] *", "[Event \"bad\\q\"] *", "[Event \"line\nbreak\"] *",
                "1.e4 {open e5 *", "1.e4 e5 } *", "1.e4 (1.d4 d5 *", "1.e4 e5) *",
                "1.e4 () e5 *", "(1.e4 e5) *", "1.e4 [White \"Alex\"] *"}) {
            assertThrows(IllegalArgumentException.class, () -> PgnGame.parse(pgn), pgn);
        }
    }

    /** Rejects prose, invalid squares, misplaced move numbers and out-of-range annotation glyphs. */
    @Test
    void rejectsPlainProseBadMovesAndBadAnnotations() {
        for (String pgn : new String[]{"White won the game 1-0", "1.e9 e5 1-0", "1.e4 Pxe5 *",
                "1.e4 e5 $ *", "1.e4 e5 $256 *", "$1 1.e4 e5 *", "1. *", "0.e4 e5 *",
                "1.e4 ... e5 *", "1.e4 (1.d4 0-1 d5) e5 *"}) {
            assertThrows(IllegalArgumentException.class, () -> PgnGame.parse(pgn), pgn);
        }
    }

    /** Applies the length limit before stripping whitespace from the input. */
    @Test
    void rejectsOversizedInputBeforeParsing() {
        assertThrows(IllegalArgumentException.class, () -> PgnGame.parse(" ".repeat(PgnGame.MAX_LENGTH + 1)));
    }

    /** Demonstrates why a record can parse successfully yet fail later during replay. */
    @Test
    void explicitlyDoesNotValidateBoardLegality() {
        // Syntactically valid SAN is retained for later chess-engine validation.
        assertEquals(MatchResult.WHITE_WIN, PgnGame.parse("1.e4 e4 2.Ke8 Qxa1# 1-0").result());
    }
}
