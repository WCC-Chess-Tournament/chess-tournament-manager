package com.chesstournamentmanager;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Checks the board positions and move resolution used by {@link ChessReplay}, without opening a window. */
class ChessReplayTest {
    /** Creates a replay test fixture that needs no JavaFX application window. */
    ChessReplayTest() { }

    /** Steps through a Ruy Lopez opening and checks that later moves leave the initial position intact. */
    @Test
    void replaysMainlineAndKeepsIndependentPositions() {
        var game = ChessReplay.parsePgn("1.e4 e5 2.Nf3 Nc6 3.Bb5 a6 1-0");
        assertEquals(7, game.positions.size());
        assertEquals(List.of("e4", "e5", "Nf3", "Nc6", "Bb5", "a6"), game.sans);
        assertEquals('P', game.positions.get(0).b[6][4]);
        var end = game.positions.get(game.positions.size() - 1);
        assertEquals(' ', end.b[6][4]);
        assertEquals('P', end.b[4][4]);
        assertEquals('B', end.b[3][1]);
        assertEquals("1-0", game.headers.get("Result"));
    }

    /** Distinguishes escaped tag values and main-line moves from annotations and nested alternatives. */
    @Test
    void extractsHeadersAndSkipsNestedVariationsCommentsNagsAndEngineLines() {
        String pgn = "% engine data\n[Event {ignored} \"The \\\"Open\\\"\"] [Result \"1-0\"]\n"
                + "1 . e4$1 { [FEN \"fake\"] and ) } (1.d4 d5 (1...Nf6) 0-1) e5; ignored\n"
                + "% another ignored line\n2 Nf3!? Nc6 1-0";
        var game = ChessReplay.parsePgn(pgn);
        assertEquals("The \"Open\"", game.headers.get("Event"));
        assertFalse(game.headers.containsKey("FEN"));
        assertEquals(List.of("e4", "e5", "Nf3!?", "Nc6"), game.sans);
    }

    /** Checks the final king and rook squares for both colors and both spellings of short castling. */
    @Test
    void replaysBothKingSideCastles() {
        var game = ChessReplay.parsePgn("1.e4 e5 2.Nf3 Nc6 3.Bc4 Bc5 4.O-O Nf6 5.d3 0-0 *");
        var end = game.positions.get(game.positions.size() - 1);
        assertEquals('K', end.b[7][6]);
        assertEquals('R', end.b[7][5]);
        assertEquals('k', end.b[0][6]);
        assertEquals('r', end.b[0][5]);
        assertEquals(' ', end.b[7][4]);
        assertEquals(' ', end.b[0][7]);
    }

    /** Checks both kings on the c-file and both rooks on the d-file after long castling. */
    @Test
    void replaysBothQueenSideCastles() {
        var game = ChessReplay.parsePgn("1.d4 d5 2.Nc3 Nc6 3.Bf4 Bf5 4.Qd2 Qd7 5.O-O-O O-O-O *");
        var end = game.positions.get(game.positions.size() - 1);
        assertEquals('K', end.b[7][2]);
        assertEquals('R', end.b[7][3]);
        assertEquals('k', end.b[0][2]);
        assertEquals('r', end.b[0][3]);
    }

    /** Verifies that en passant clears the captured pawn's square and vacates the source file. */
    @Test
    void enPassantRemovesTheCapturedPawn() {
        var game = ChessReplay.parsePgn("1.e4 a6 2.e5 d5 3.exd6 exd6 *");
        var afterCapture = game.positions.get(5);
        assertEquals('P', afterCapture.b[2][3]);
        assertEquals(' ', afterCapture.b[3][3]);
        assertEquals(' ', afterCapture.b[3][4]);
        assertEquals('p', game.positions.get(game.positions.size() - 1).b[2][3]);
    }

    /** Follows two pawn races through a knight underpromotion and a queen promotion. */
    @Test
    void replaysPromotionAndUnderpromotion() {
        var game = ChessReplay.parsePgn("1.a4 h5 2.a5 h4 3.a6 h3 4.axb7 hxg2 5.bxa8=N gxh1=Q *");
        var end = game.positions.get(game.positions.size() - 1);
        assertEquals('N', end.b[0][0]);
        assertEquals('q', end.b[7][7]);
        assertEquals('R', game.positions.get(0).b[7][7]);
    }

    /** Rejects impossible moves and false captures, including a move attempted after checkmate. */
    @Test
    void rejectsInvalidMovesAndWrongCaptureMarkersInsteadOfShowingPartialGame() {
        for (String pgn : List.of("1.e4 e4 *", "1.O-O *", "1.Nxf3 *", "1.e4 d5 2.ed5 *",
                "1.f3 e5 2.g4 Qh4# 3.a3 *")) {
            assertThrows(IllegalArgumentException.class, () -> ChessReplay.parsePgn(pgn), pgn);
        }
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> ChessReplay.parsePgn("1.e4 e4 *")).getMessage().contains("half-move 2"));
    }

    /** Rejects custom positions, Chess960 and multiple games while accepting the standard variant. */
    @Test
    void refusesUnsupportedSetupsVariantsAndMultipleGames() {
        for (String pgn : List.of("[FEN \"8/8/8/8/8/8/8/8 w - - 0 1\"] *",
                "[SetUp \"1\"] *", "[Variant \"Chess960\"] *", "1.e4 e5 * 1.d4 d5 *")) {
            assertThrows(IllegalArgumentException.class, () -> ChessReplay.parsePgn(pgn));
        }
        assertDoesNotThrow(() -> ChessReplay.parsePgn("[Variant \"Standard\"] *"));
    }

    /** Distinguishes a result-only record with an initial position from missing notation. */
    @Test
    void acceptsZeroMoveGameButRejectsMissingPgn() {
        assertEquals(1, ChessReplay.parsePgn("1-0").positions.size());
        assertThrows(IllegalArgumentException.class, () -> ChessReplay.parsePgn(" "));
        assertThrows(IllegalArgumentException.class, () -> ChessReplay.parsePgn(null));
    }

    /** Requires a source file when either of two knights could reach the same square. */
    @Test
    void requiresDisambiguationWhenTwoPiecesCanMakeTheMove() {
        var p = emptyPosition();
        p.b[7][1] = 'N';
        p.b[7][5] = 'N';
        assertNull(ChessReplay.findMove(p, "Nd2"));
        assertArrayEquals(new int[]{7, 1, 6, 3, 0}, ChessReplay.findMove(p, "Nbd2"));
    }

    /** Checks the attacked transit square, absent rook and lost castling rights after a rook returns. */
    @Test
    void refusesCastlingThroughCheckWithoutRookOrAfterRookReturned() {
        var p = emptyPosition();
        p.b[7][7] = 'R';
        assertNotNull(ChessReplay.findMove(p, "O-O"));
        p.b[0][5] = 'r';
        assertNull(ChessReplay.findMove(p, "O-O"));
        p.b[0][5] = ' ';
        var moved = ChessReplay.makeMove(p, 7, 7, 6, 7, (char) 0);
        moved = ChessReplay.makeMove(moved, 6, 7, 7, 7, (char) 0);
        moved.whiteToMove = true;
        assertNull(ChessReplay.findMove(moved, "O-O"));
        p.b[7][7] = ' ';
        assertNull(ChessReplay.findMove(p, "O-O"));
    }

    /** Checks that move resolution preserves the moving king's safety and forbids king capture. */
    @Test
    void cannotMovePinnedPieceOrCaptureKing() {
        var p = emptyPosition();
        p.b[0][4] = 'r';
        p.b[0][0] = 'k';
        p.b[6][4] = 'R';
        assertNull(ChessReplay.findMove(p, "Rd2"));
        p.b[0][4] = 'k';
        p.b[0][0] = ' ';
        assertNull(ChessReplay.findMove(p, "Rxe8"));
    }

    /** Requires a promotion piece on the back rank and rejects premature promotions. */
    @Test
    void promotionIsRequiredOnLastRankAndForbiddenElsewhere() {
        var p = emptyPosition();
        p.b[1][0] = 'P';
        assertNull(ChessReplay.findMove(p, "a8"));
        assertNotNull(ChessReplay.findMove(p, "a8=N"));
        p.b[1][0] = ' ';
        p.b[2][0] = 'P';
        assertNull(ChessReplay.findMove(p, "a7=Q"));
    }

    /**
     * Sets up just the two kings so the test can place the relevant attacking and defending pieces.
     *
     * @return a new position with both kings on their home squares
     */
    private static ChessReplay.Position emptyPosition() {
        var p = new ChessReplay.Position();
        for (char[] row : p.b) Arrays.fill(row, ' ');
        p.b[7][4] = 'K';
        p.b[0][4] = 'k';
        return p;
    }
}
