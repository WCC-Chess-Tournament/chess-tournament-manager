package com.chesstournamentmanager;


import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.beans.binding.Bindings;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.stage.FileChooser;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

import java.io.File;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.*;

/**
 * Reconstructs and displays the main line of a single standard chess game.
 * Tournament views call {@link #openSavedGame(Window, String, String)} on
 * the JavaFX application thread. The standalone application also accepts
 * a UTF-8 file or clipboard text.
 *
 * <p>Replay resolves each move from the usual starting position, including
 * castling, en passant, promotion and SAN disambiguation. It skips variations
 * and annotations. It does not adjudicate the result, verify check or mate
 * suffixes, or run an analysis engine. A rejected replay leaves the stored
 * notation available for viewing and export.
 *
 * @see PgnGame#parse(String)
 */
public class ChessReplay extends Application {

    /** Creates the JavaFX controls for an independent replay before a stage is attached. */
    public ChessReplay() { }

    // ================= Chess model =================
    // board[0] = rank 8, board[7] = rank 1; col 0 = file a. Uppercase = white, lowercase = black.
    /**
     * Board and move rights at a particular half-move. Rows and columns are
     * zero-based. Square a8 is at row 0, column 0 and h1 at row 7, column 7.
     * These coordinates are independent of the orientation of the display.
     */
    static class Position {
        /**
         * Pieces by row and column. Uppercase letters represent White, lowercase
         * letters represent Black and a space denotes an empty square.
         */
        char[][] b = new char[8][8];
        /** True when White is to play the next half-move. */
        boolean whiteToMove = true;
        /** Row and column of the en passant target square, both {@code -1} when absent. */
        int epR = -1, epC = -1;
        /** White's remaining castling rights on the king and queen sides, respectively. */
        boolean whiteKingSide = true, whiteQueenSide = true;
        /** Black's remaining castling rights on the king and queen sides, respectively. */
        boolean blackKingSide = true, blackQueenSide = true;

        /** Allocates an unpopulated board for copying or setup. Use {@link #initial()} to start a game. */
        Position() { }

        /**
         * Copies the board and all move rights before trying or recording a move.
         *
         * @return an independent position with separate storage for each board row
         */
        Position copy() {
            Position p = new Position();
            for (int r = 0; r < 8; r++) p.b[r] = b[r].clone();
            p.whiteToMove = whiteToMove;
            p.epR = epR;
            p.epC = epC;
            p.whiteKingSide = whiteKingSide;
            p.whiteQueenSide = whiteQueenSide;
            p.blackKingSide = blackKingSide;
            p.blackQueenSide = blackQueenSide;
            return p;
        }

        /**
         * Sets up orthodox chess with White to move and all castling rights intact.
         *
         * @return a fresh starting position with no en passant target
         */
        static Position initial() {
            Position p = new Position();
            for (char[] row : p.b) Arrays.fill(row, ' ');
            String back = "RNBQKBNR";
            for (int c = 0; c < 8; c++) {
                p.b[0][c] = Character.toLowerCase(back.charAt(c));
                p.b[1][c] = 'p';
                p.b[6][c] = 'P';
                p.b[7][c] = back.charAt(c);
            }
            return p;
        }
    }

    /**
     * Interprets the case of a piece code.
     *
     * @param pc the letter stored on a board square
     * @return true when the code is uppercase
     */
    static boolean isWhite(char pc) { return Character.isUpperCase(pc); }

    /**
     * Checks the intervening squares of a rank, file or diagonal. The caller
     * must supply aligned endpoints. Neither endpoint is checked for occupancy.
     *
     * @param b the board in {@link Position} coordinates
     * @param fr source row, with zero at rank 8
     * @param fc source column, with zero at file a
     * @param tr destination row
     * @param tc destination column
     * @return true if the intervening squares are empty
     */
    static boolean pathClear(char[][] b, int fr, int fc, int tr, int tc) {
        int sr = Integer.signum(tr - fr), sc = Integer.signum(tc - fc);
        int r = fr + sr, c = fc + sc;
        while (r != tr || c != tc) {
            if (b[r][c] != ' ') return false;
            r += sr;
            c += sc;
        }
        return true;
    }

    /**
     * Checks movement geometry and obstructions for a non-pawn piece.
     * Destination occupancy, castling and king safety are handled separately.
     *
     * @param b the board in {@link Position} coordinates
     * @param type the uppercase piece letter
     * @param fr source row, with zero at rank 8
     * @param fc source column, with zero at file a
     * @param tr destination row
     * @param tc destination column
     * @return true if the piece can reach a distinct square along an unobstructed path
     */
    static boolean reach(char[][] b, char type, int fr, int fc, int tr, int tc) {
        int dr = tr - fr, dc = tc - fc;
        if (dr == 0 && dc == 0) return false;
        switch (type) {
            case 'N': return (Math.abs(dr) == 1 && Math.abs(dc) == 2) || (Math.abs(dr) == 2 && Math.abs(dc) == 1);
            case 'B': return Math.abs(dr) == Math.abs(dc) && pathClear(b, fr, fc, tr, tc);
            case 'R': return (dr == 0 || dc == 0) && pathClear(b, fr, fc, tr, tc);
            case 'Q': return (Math.abs(dr) == Math.abs(dc) || dr == 0 || dc == 0) && pathClear(b, fr, fc, tr, tc);
            case 'K': return Math.max(Math.abs(dr), Math.abs(dc)) == 1;
            default: return false;
        }
    }

    /**
     * Checks movement, capture restrictions and the en passant target for a
     * candidate source square. The caller checks whose turn it is, king safety,
     * castling and the promotion piece.
     *
     * @param p the position before the proposed move
     * @param fr source row, with zero at rank 8
     * @param fc source column, with zero at file a
     * @param tr destination row
     * @param tc destination column
     * @return true if the piece's movement and the occupied squares permit the move
     */
    static boolean canMove(Position p, int fr, int fc, int tr, int tc) {
        char pc = p.b[fr][fc];
        char target = p.b[tr][tc];
        boolean white = isWhite(pc);
        if (target != ' ' && (isWhite(target) == white || Character.toUpperCase(target) == 'K')) return false;
        char type = Character.toUpperCase(pc);
        if (type != 'P') {
            return reach(p.b, type, fr, fc, tr, tc);
        }
        int dir = white ? -1 : 1, start = white ? 6 : 1;
        int dr = tr - fr, dc = tc - fc;
        if (dc == 0 && dr == dir) return target == ' ';
        if (dc == 0 && dr == 2 * dir && fr == start) return target == ' ' && p.b[fr + dir][fc] == ' ';
        if (Math.abs(dc) == 1 && dr == dir) {
            if (target != ' ') return true;
            return tr == p.epR && tc == p.epC && p.b[fr][tc] == (white ? 'p' : 'P');
        }
        return false;
    }

    /**
     * Tests attacks on a square using pawn capture directions and the movement
     * geometry of other pieces. This includes attacks from pinned pieces.
     *
     * @param b the board in {@link Position} coordinates
     * @param r row of the square to test
     * @param c column of the square to test
     * @param byWhite true to check for attacks by White, false for Black
     * @return true if a piece of the specified side attacks the square
     */
    static boolean attacked(char[][] b, int r, int c, boolean byWhite) {
        for (int fr = 0; fr < 8; fr++)
            for (int fc = 0; fc < 8; fc++) {
                char pc = b[fr][fc];
                if (pc == ' ' || isWhite(pc) != byWhite) continue;
                char t = Character.toUpperCase(pc);
                if (t == 'P') {
                    int dir = byWhite ? -1 : 1;
                    if (r - fr == dir && Math.abs(c - fc) == 1) return true;
                } else if (reach(b, t, fr, fc, r, c)) return true;
            }
        return false;
    }

    /**
     * Locates a king and checks for attacks by its opponent.
     *
     * @param p the current or tentative position
     * @param white true for the White king, false for the Black king
     * @return true if the specified king is present and under attack
     */
    static boolean inCheck(Position p, boolean white) {
        char k = white ? 'K' : 'k';
        for (int r = 0; r < 8; r++)
            for (int c = 0; c < 8; c++)
                if (p.b[r][c] == k) return attacked(p.b, r, c, !white);
        return false;
    }

    /**
     * Applies a candidate move to a copy, including rook movement during
     * castling, en passant captures and promotion. Updates castling rights,
     * the en passant target and the side to move. Callers may inspect the
     * result for check before accepting the move.
     *
     * @param p the position to leave intact
     * @param fr source row, with zero at rank 8
     * @param fc source column, with zero at file a
     * @param tr destination row
     * @param tc destination column
     * @param promo promotion piece code or zero for an ordinary move
     * @return the position after the candidate move
     */
    static Position makeMove(Position p, int fr, int fc, int tr, int tc, char promo) {
        Position n = p.copy();
        char pc = n.b[fr][fc];
        boolean w = isWhite(pc);
        char t = Character.toUpperCase(pc);
        if (pc == 'K') { n.whiteKingSide = false; n.whiteQueenSide = false; }
        if (pc == 'k') { n.blackKingSide = false; n.blackQueenSide = false; }
        if ((fr == 7 && fc == 0) || (tr == 7 && tc == 0)) n.whiteQueenSide = false;
        if ((fr == 7 && fc == 7) || (tr == 7 && tc == 7)) n.whiteKingSide = false;
        if ((fr == 0 && fc == 0) || (tr == 0 && tc == 0)) n.blackQueenSide = false;
        if ((fr == 0 && fc == 7) || (tr == 0 && tc == 7)) n.blackKingSide = false;
        if (t == 'P' && fc != tc && n.b[tr][tc] == ' ') n.b[fr][tc] = ' '; // en passant
        n.b[tr][tc] = pc;
        n.b[fr][fc] = ' ';
        if (t == 'P' && (tr == 0 || tr == 7)) {
            char pr = promo == 0 ? 'Q' : promo;
            n.b[tr][tc] = w ? Character.toUpperCase(pr) : Character.toLowerCase(pr);
        }
        if (t == 'K' && Math.abs(tc - fc) == 2) {
            if (tc == 6) { n.b[tr][5] = n.b[tr][7]; n.b[tr][7] = ' '; }
            else         { n.b[tr][3] = n.b[tr][0]; n.b[tr][0] = ' '; }
        }
        n.epR = -1;
        n.epC = -1;
        if (t == 'P' && Math.abs(tr - fr) == 2) { n.epR = (fr + tr) / 2; n.epC = fc; }
        n.whiteToMove = !p.whiteToMove;
        return n;
    }

    // ================= PGN =================
    /**
     * Replay data indexed by half-move. Each move at index {@code i} leads
     * from position {@code i} to position {@code i + 1}.
     */
    static class Game {
        /** Decoded PGN tags, including the result from movetext if its tag was absent. */
        Map<String, String> headers = new LinkedHashMap<>();
        /** The initial board followed by an independent position after each half-move. */
        List<Position> positions = new ArrayList<>();
        /** Main-line SAN tokens in display order, retaining their original suffixes. */
        List<String> sans = new ArrayList<>();
        /**
         * Resolved moves in the same order as {@link #sans}. Each array stores
         * source row, source column, destination row, destination column and
         * promotion character code, with zero for no promotion.
         */
        List<int[]> moves = new ArrayList<>(); // {fr, fc, tr, tc, promo}

        /** Starts with no moves or positions. The reader adds the starting board first. */
        Game() { }
    }

    /**
     * Captures piece, optional source file and rank, capture marker, destination
     * and promotion from a move stripped of suffixes. Castling is handled separately.
     */
    static final Pattern SAN = Pattern.compile("^([KQRBN])?([a-h])?([1-8])?(x)?([a-h][1-8])(?:=([QRBN]))?$");

    /**
     * Validates the PGN structure, extracts the main line and resolves at most
     * 10,000 half-moves from the standard initial position. A record containing
     * only a termination marker yields just the initial position.
     *
     * @param text the notation for one game
     * @return complete replay data with one more position than moves
     * @throws IllegalArgumentException for absent or invalid notation, a FEN or
     *         custom setup, an unsupported variant, an illegal or ambiguous
     *         main-line move, or a game exceeding the replay limit
     * @see PgnGame#parse(String)
     */
    static Game parsePgn(String text) {
        text = PgnGame.parse(text).text();
        if (text.isEmpty()) throw new IllegalArgumentException("No recorded moves are available for this game.");
        Game g = new Game();
        List<String> tokens = new MainlineReader(text, g.headers).read();
        if (g.headers.containsKey("FEN") || "1".equals(g.headers.get("SetUp"))) {
            throw new IllegalArgumentException("Replay currently supports games from the standard starting position; FEN setup games are not supported.");
        }
        String variant = g.headers.getOrDefault("Variant", "Standard");
        if (!variant.equalsIgnoreCase("Standard") && !variant.equalsIgnoreCase("Chess")) {
            throw new IllegalArgumentException("Replay does not support the " + variant + " variant.");
        }
        Position pos = Position.initial();
        g.positions.add(pos);
        for (String tok : tokens) {
            if (g.sans.size() == 10_000) throw new IllegalArgumentException("Replay is limited to 10,000 recorded half-moves.");
            String clean = tok.replaceAll("[+#!?]+$", "").replace('0', 'O');
            int[] mv = findMove(pos, clean);
            if (mv == null) {
                throw new IllegalArgumentException("Cannot replay move '" + tok + "' at half-move "
                        + (g.sans.size() + 1) + ": it is illegal or ambiguous in this position. Ask an admin to correct the recorded PGN.");
            }
            pos = makeMove(pos, mv[0], mv[1], mv[2], mv[3], (char) mv[4]);
            g.positions.add(pos);
            g.sans.add(tok);
            g.moves.add(mv);
        }
        return g;
    }

    /**
     * Extracts headers and main-line SAN tokens after {@link PgnGame} has
     * validated delimiter pairs, escapes and variation nesting.
     */
    private static final class MainlineReader {
        /** Normalized, structurally validated game text. */
        private final String text;
        /** Destination for unescaped tag values and the result marker. */
        private final Map<String, String> headers;
        /** Index of the next unread PGN character. */
        private int offset;

        /**
         * Starts a single scan of the supplied notation.
         *
         * @param text the validated PGN returned by {@link PgnGame#parse(String)}
         * @param headers map to populate with tag pairs and the game result
         */
        MainlineReader(String text, Map<String, String> headers) {
            this.text = text;
            this.headers = headers;
        }

        /**
         * Populates headers, skips nested alternatives and collects moves up to
         * the main-line result marker.
         *
         * @return SAN tokens in order, without move numbers, comments or numeric annotations
         */
        List<String> read() {
            List<String> moves = new ArrayList<>();
            int depth = 0;
            while (offset < text.length()) {
                skipTrivia();
                if (offset == text.length()) break;
                char c = text.charAt(offset);
                if (c == '[') { readHeader(); continue; }
                if (c == '(') { depth++; offset++; continue; }
                if (c == ')') { depth--; offset++; continue; }
                if (c == '.') { offset++; continue; }
                if (c == '$') {
                    offset++;
                    while (offset < text.length() && Character.isDigit(text.charAt(offset))) offset++;
                    continue;
                }
                int start = offset++;
                if (c != '*') {
                    while (offset < text.length() && !Character.isWhitespace(text.charAt(offset))
                            && "{}();[]$.\"*".indexOf(text.charAt(offset)) < 0) offset++;
                }
                String token = text.substring(start, offset);
                if (depth != 0 || token.chars().allMatch(Character::isDigit)) continue;
                if (Set.of("1-0", "0-1", "1/2-1/2", "*").contains(token)) {
                    headers.putIfAbsent("Result", token);
                    break;
                }
                moves.add(token);
            }
            return moves;
        }

        /** Reads one validated tag pair, unescapes its value and advances past its closing bracket. */
        private void readHeader() {
            offset++;
            skipTrivia();
            int start = offset;
            while (Character.isLetterOrDigit(text.charAt(offset)) || text.charAt(offset) == '_') offset++;
            String name = text.substring(start, offset);
            skipTrivia();
            offset++; // opening quote
            StringBuilder value = new StringBuilder();
            while (true) {
                char c = text.charAt(offset++);
                if (c == '"') break;
                if (c == '\\') c = text.charAt(offset++);
                value.append(c);
            }
            skipTrivia();
            offset++; // closing bracket
            headers.put(name, value.toString());
        }

        /** Advances past whitespace, comments and percent escape lines before reading a token. */
        private void skipTrivia() {
            while (offset < text.length()) {
                char c = text.charAt(offset);
                if (Character.isWhitespace(c)) offset++;
                else if (c == '{') offset = text.indexOf('}', offset + 1) + 1;
                else if (c == ';' || c == '%' && (offset == 0 || text.charAt(offset - 1) == '\n')) {
                    int end = text.indexOf('\n', offset + 1);
                    offset = end < 0 ? text.length() : end + 1;
                } else break;
            }
        }
    }

    /**
     * Resolves SAN to a unique move for the side to play. Candidate sources
     * must match the capture marker and any file or rank qualifier and leave
     * the moving king safe. Castling also requires the appropriate rights,
     * rook, clear path and safe king squares.
     *
     * @param p the position before the move
     * @param san one move without check, mate or annotation suffixes, using the letter O for castling
     * @return source row and column, destination row and column, and the promotion
     *         character code (zero for no promotion), or {@code null} if resolution fails
     * @see Game#moves
     */
    static int[] findMove(Position p, String san) {
        boolean white = p.whiteToMove;
        if (san.equals("O-O") || san.equals("O-O-O")) {
            int row = white ? 7 : 0;
            boolean kingSide = san.equals("O-O");
            boolean allowed = white ? (kingSide ? p.whiteKingSide : p.whiteQueenSide)
                    : (kingSide ? p.blackKingSide : p.blackQueenSide);
            if (!allowed || p.b[row][4] != (white ? 'K' : 'k')
                    || p.b[row][kingSide ? 7 : 0] != (white ? 'R' : 'r') || inCheck(p, white)) return null;
            for (int col = kingSide ? 5 : 1; col <= (kingSide ? 6 : 3); col++) {
                if (p.b[row][col] != ' ') return null;
            }
            int through = kingSide ? 5 : 3;
            int destination = kingSide ? 6 : 2;
            if (inCheck(makeMove(p, row, 4, row, through, (char) 0), white)
                    || inCheck(makeMove(p, row, 4, row, destination, (char) 0), white)) return null;
            return new int[]{row, 4, row, destination, 0};
        }
        Matcher m = SAN.matcher(san);
        if (!m.matches()) return null;
        char type = m.group(1) == null ? 'P' : m.group(1).charAt(0);
        int fileF = m.group(2) == null ? -1 : m.group(2).charAt(0) - 'a';
        int rankF = m.group(3) == null ? -1 : 8 - (m.group(3).charAt(0) - '0');
        boolean capture = m.group(4) != null;
        int tc = m.group(5).charAt(0) - 'a';
        int tr = 8 - (m.group(5).charAt(1) - '0');
        char promo = m.group(6) == null ? 0 : m.group(6).charAt(0);
        if (type != 'P' && promo != 0 || type == 'P' && ((tr == 0 || tr == 7) != (promo != 0))) return null;
        int[] found = null;

        for (int r = 0; r < 8; r++)
            for (int c = 0; c < 8; c++) {
                char pc = p.b[r][c];
                if (pc == ' ' || isWhite(pc) != white || Character.toUpperCase(pc) != type) continue;
                if (fileF >= 0 && c != fileF) continue;
                if (rankF >= 0 && r != rankF) continue;
                if (!canMove(p, r, c, tr, tc)) continue;
                boolean actualCapture = p.b[tr][tc] != ' ' || type == 'P' && c != tc;
                if (capture != actualCapture) continue;
                if (inCheck(makeMove(p, r, c, tr, tc, promo), white)) continue;
                if (found != null) return null; // SAN must identify one legal source square.
                found = new int[]{r, c, tr, tc, promo};
            }
        return found;
    }

    // ================= Scalable board =================
    /**
     * Centers a square board within the available area. Every cell carries
     * its display row and column as an {@code int[]} in the node's user data.
     * Flipping the board changes these display coordinates only.
     */
    static class BoardPane extends Pane {
        /** Creates the empty pane whose squares are populated when a position is rendered. */
        BoardPane() { }

        /** User data identifying rank and file labels so they scale separately from pieces. */
        static final String COORD = "coord";

        /** Places the 64 cells and scales the coordinate labels and piece badges to the cell size. */
        @Override
        protected void layoutChildren() {
            double size = Math.min(getWidth(), getHeight());
            double cs = size / 8;
            double ox = (getWidth() - size) / 2, oy = (getHeight() - size) / 2;
            for (Node n : getChildren()) {
                if (!(n instanceof StackPane cell)) continue;
                int[] rc = (int[]) cell.getUserData();
                cell.resizeRelocate(ox + rc[1] * cs, oy + rc[0] * cs, cs, cs);
                for (Node child : cell.getChildren()) {
                    if (!(child instanceof Label l)) continue;
                    if (COORD.equals(l.getUserData())) {
                        l.setFont(Font.font("System", FontWeight.BOLD, Math.max(8, cs * 0.14)));
                    } else {
                        l.setFont(Font.font("System", FontWeight.BOLD, Math.max(8, cs * 0.16)));
                        l.setPadding(new Insets(cs * 0.05, cs * 0.08, cs * 0.05, cs * 0.08));
                    }
                }
            }
        }
    }

    // ================= UI =================
    /** Base colors of light and dark board squares, respectively. */
    static final Color LIGHT = Color.web("#eeeed2"), DARK = Color.web("#769656");
    /** Light and dark square colors used to highlight the most recent move. */
    static final Color HILITE_L = Color.web("#f7f769"), HILITE_D = Color.web("#bbcb2b");

    /** Current replay, initialized with a starting position when the window is built. */
    Game game = new Game();
    /** Number of half-moves displayed, with zero denoting the initial position. */
    int index = 0;
    /** Whether to rotate the display so Black's home rank is at the bottom. */
    boolean flipped = false;
    /** Suppresses selection callbacks while rendering or replacing the move list. */
    boolean updatingList = false;

    /** Board whose children represent the squares of the displayed position. */
    final BoardPane board = new BoardPane();
    /** Selectable SAN rows, each corresponding to the position after one half-move. */
    final ListView<String> moveList = new ListView<>();
    /** Heading derived from the selected tournament match or imported player tags. */
    final Label title = new Label("Open a PGN file to begin");
    /** Event, date and result metadata for the displayed main line. */
    final Label subtitle = new Label();
    /** Position counter, most recent move or an explanation of a failed import. */
    final Label status = new Label();
    /** Playback toggle that starts from the beginning when pressed at the end of a game. */
    final ToggleButton playBtn = new ToggleButton("Play");
    /** Advances one half-move per second until playback stops or the window is hidden. */
    Timeline autoplay;
    /** Replay window that owns the standalone file chooser. */
    Stage stage;
    /** Tournament-provided heading, or {@code null} when importing a standalone game. */
    String savedTitle;

    /**
     * Opens a separate replay window for a saved match on the JavaFX application
     * thread. The entire main line is resolved before a window is created.
     * File and clipboard import controls are omitted in this mode.
     *
     * @param owner parent window, or {@code null} to open an unowned window
     * @param title heading supplied by the tournament view
     * @param pgn the selected game's saved notation
     * @return the visible replay window, initially showing the starting position
     * @throws IllegalArgumentException if the record cannot be replayed by {@link #parsePgn(String)}
     * @throws IllegalStateException if the window is created outside the JavaFX application thread
     */
    public static Stage openSavedGame(Window owner, String title, String pgn) {
        Game parsed = parsePgn(pgn);
        ChessReplay replay = new ChessReplay();
        replay.savedTitle = title;
        Stage window = new Stage();
        if (owner != null) window.initOwner(owner);
        replay.buildWindow(window, false);
        replay.showGame(parsed);
        window.setTitle(title + " — Replay");
        return window;
    }

    /**
     * Starts the standalone viewer with file and clipboard imports enabled.
     *
     * @param stage the primary window supplied by JavaFX
     */
    @Override
    public void start(Stage stage) {
        buildWindow(stage, true);
    }

    /**
     * Builds and shows the board, move list, keyboard navigation and playback
     * controls. Hiding the window stops its playback timer.
     *
     * @param stage the window to initialize
     * @param allowImport true to include file and clipboard controls
     */
    private void buildWindow(Stage stage, boolean allowImport) {
        this.stage = stage;
        game.positions.add(Position.initial());
        board.setId("replay-board");
        moveList.setId("replay-moves");
        status.setId("replay-status");

        // Buttons
        Button open = new Button("Open PGN...");
        open.setOnAction(e -> openFile());
        Button paste = new Button("Paste PGN");
        paste.setOnAction(e -> {
            String t = Clipboard.getSystemClipboard().getString();
            if (t != null && !t.isBlank()) loadPgn(t);
            else status.setText("Clipboard is empty");
        });
        Button flip = new Button("Flip");
        flip.setOnAction(e -> { flipped = !flipped; render(); });
        Button first = new Button("|<");
        Button prev = new Button("<");
        Button next = new Button(">");
        Button last = new Button(">|");
        first.setId("replay-first");
        prev.setId("replay-previous");
        next.setId("replay-next");
        last.setId("replay-last");
        playBtn.setId("replay-play");
        flip.setId("replay-flip");
        first.setTooltip(new Tooltip("Starting position (Home)"));
        prev.setTooltip(new Tooltip("Previous move (Left arrow)"));
        next.setTooltip(new Tooltip("Next move (Right arrow)"));
        last.setTooltip(new Tooltip("Final position (End)"));
        first.setOnAction(e -> goTo(0));
        prev.setOnAction(e -> goTo(index - 1));
        next.setOnAction(e -> goTo(index + 1));
        last.setOnAction(e -> goTo(game.positions.size() - 1));
        for (Button b : new Button[]{first, prev, next, last}) {
            b.setMinWidth(56);
            b.setFont(Font.font("Monospaced", FontWeight.BOLD, 15));
        }

        autoplay = new Timeline(new KeyFrame(Duration.seconds(1), e -> {
            if (index >= game.positions.size() - 1) playBtn.setSelected(false);
            else goTo(index + 1);
        }));
        autoplay.setCycleCount(Timeline.INDEFINITE);
        playBtn.selectedProperty().addListener((o, a, sel) -> {
            if (sel) {
                if (index >= game.positions.size() - 1) goTo(0);
                autoplay.play();
            } else autoplay.stop();
        });

        FlowPane controls = new FlowPane(8, 6);
        if (allowImport) controls.getChildren().addAll(open, paste);
        controls.getChildren().addAll(first, prev, next, last, playBtn, flip);
        controls.setAlignment(Pos.CENTER);
        controls.setPadding(new Insets(8));

        // Header
        title.setFont(Font.font("System", FontWeight.BOLD, 20));
        title.setWrapText(true);
        subtitle.setWrapText(true);
        status.setWrapText(true);
        VBox top = new VBox(2, title, subtitle);
        top.setPadding(new Insets(10, 12, 0, 12));

        // Move list
        moveList.setMinWidth(150);
        moveList.getSelectionModel().selectedIndexProperty().addListener((o, a, sel) -> {
            if (!updatingList && sel.intValue() >= 0) goTo(sel.intValue() + 1);
        });

        // Board holder: board is a square that tracks the smaller side of the center area
        StackPane holder = new StackPane(board);
        holder.setMinSize(0, 0);
        holder.setPadding(new Insets(10));
        var side = Bindings.max(0, Bindings.min(holder.widthProperty(), holder.heightProperty()).subtract(20));
        board.prefWidthProperty().bind(side);
        board.prefHeightProperty().bind(side);
        board.maxWidthProperty().bind(side);
        board.maxHeightProperty().bind(side);
        board.setMinSize(0, 0);

        VBox bottom = new VBox(2, controls, status);
        bottom.setAlignment(Pos.CENTER);
        bottom.setPadding(new Insets(0, 0, 8, 0));

        BorderPane root = new BorderPane();
        root.setTop(top);
        root.setCenter(holder);
        root.setRight(moveList);
        root.setBottom(bottom);

        // Size to screen, then center
        Rectangle2D vb = Screen.getPrimary().getVisualBounds();
        double w = Math.max(760, vb.getWidth() * 0.70);
        double h = Math.max(560, vb.getHeight() * 0.85);
        Scene scene = new Scene(root, Math.min(w, vb.getWidth()), Math.min(h, vb.getHeight()));
        moveList.prefWidthProperty().bind(scene.widthProperty().multiply(0.20));

        scene.setOnKeyPressed(e -> {
            switch (e.getCode()) {
                case LEFT -> goTo(index - 1);
                case RIGHT -> goTo(index + 1);
                case HOME, UP -> goTo(0);
                case END, DOWN -> goTo(game.positions.size() - 1);
                case SPACE -> playBtn.setSelected(!playBtn.isSelected());
                default -> { return; }
            }
            e.consume();
        });

        stage.setTitle("PGN Replay");
        stage.setScene(scene);
        stage.setMinWidth(640);
        stage.setMinHeight(480);
        stage.setOnHidden(event -> {
            playBtn.setSelected(false);
            autoplay.stop();
        });
        stage.centerOnScreen();
        stage.show();
        render();
    }

    /**
     * Prompts for a UTF-8 game in standalone mode. Rejects files larger than
     * four bytes per allowed input character before reading them. Cancellation
     * leaves the board intact and read errors appear in the status label.
     * @see PgnGame#MAX_LENGTH
     */
    void openFile() {
        FileChooser fc = new FileChooser();
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("PGN files", "*.pgn"),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        File f = fc.showOpenDialog(stage);
        if (f == null) return;
        try {
            if (Files.size(f.toPath()) > 4L * PgnGame.MAX_LENGTH) {
                throw new IllegalArgumentException("PGN file is too large. Choose a single game.");
            }
            loadPgn(Files.readString(f.toPath()));
        } catch (Exception ex) {
            status.setText("Failed to read file: " + ex.getMessage());
        }
    }

    /**
     * Stops autoplay and attempts to replace the current game. An invalid import
     * leaves the previous game in place and displays the error.
     *
     * @param text notation supplied by a file or the clipboard
     */
    void loadPgn(String text) {
        playBtn.setSelected(false);
        try {
            showGame(parsePgn(text));
        } catch (IllegalArgumentException exception) {
            status.setText(exception.getMessage());
        }
    }

    /**
     * Installs a parsed game, rebuilds the numbered move list and displays the
     * starting position with tournament or PGN header information.
     *
     * @param parsed the fully resolved game to display
     */
    private void showGame(Game parsed) {
        game = parsed;
        index = 0;
        title.setText(savedTitle == null ? game.headers.getOrDefault("White", "White") + " vs "
                + game.headers.getOrDefault("Black", "Black") : savedTitle);
        subtitle.setText((game.headers.getOrDefault("Event", "") + "  " +
                game.headers.getOrDefault("Date", "") + "  " +
                game.headers.getOrDefault("Result", "")).trim() + " · Main line");

        List<String> rows = new ArrayList<>();
        for (int i = 0; i < game.sans.size(); i++)
            rows.add((i / 2 + 1) + (i % 2 == 0 ? ". " : "... ") + game.sans.get(i));
        updatingList = true;
        moveList.getItems().setAll(rows);
        updatingList = false;
        render();
    }

    /**
     * Displays the requested half-move, clamped to the available positions.
     *
     * @param i number of half-moves to apply, starting at zero
     */
    void goTo(int i) {
        index = Math.max(0, Math.min(i, game.positions.size() - 1));
        render();
    }

    /**
     * Redraws the current position with the selected orientation and highlights
     * the move's origin and destination. Synchronizes selection in the move
     * list without triggering another navigation event.
     */
    void render() {
        Position p = game.positions.get(index);
        int[] lm = index > 0 ? game.moves.get(index - 1) : null;
        board.getChildren().clear();

        for (int r = 0; r < 8; r++)
            for (int c = 0; c < 8; c++) {
                int dr = flipped ? 7 - r : r, dc = flipped ? 7 - c : c;
                boolean light = (r + c) % 2 == 0;
                boolean hl = lm != null && ((r == lm[0] && c == lm[1]) || (r == lm[2] && c == lm[3]));
                Color col = hl ? (light ? HILITE_L : HILITE_D) : (light ? LIGHT : DARK);

                StackPane cell = new StackPane();
                cell.setUserData(new int[]{dr, dc});
                cell.setBackground(new Background(new BackgroundFill(col, null, null)));

                Color coord = light ? DARK : LIGHT;
                if (dc == 0) cell.getChildren().add(coordLabel(String.valueOf(8 - r), coord, Pos.TOP_LEFT));
                if (dr == 7) cell.getChildren().add(coordLabel(String.valueOf((char) ('a' + c)), coord,
                        Pos.BOTTOM_RIGHT));

                char pc = p.b[r][c];
                if (pc != ' ') cell.getChildren().add(piece(pc));
                board.getChildren().add(cell);
            }
        board.requestLayout();

        if (index == 0) status.setText(game.sans.isEmpty() ? "Starting position · No moves were recorded" : "Starting position");
        else status.setText("Move " + index + " / " + (game.positions.size() - 1) + ": " + game.sans.get(index - 1));

        updatingList = true;
        if (index == 0) moveList.getSelectionModel().clearSelection();
        else {
            moveList.getSelectionModel().select(index - 1);
            moveList.scrollTo(Math.max(0, index - 4));
        }
        updatingList = false;
    }

    /**
     * Builds a small rank or file label for an edge square.
     *
     * @param text the rank number or file letter
     * @param color foreground color contrasting with the square
     * @param pos corner alignment inside the cell
     * @return a label marked for coordinate sizing by {@link BoardPane}
     */
    Label coordLabel(String text, Color color, Pos pos) {
        Label l = new Label(text);
        l.setTextFill(color);
        l.setUserData(BoardPane.COORD);
        l.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        StackPane.setAlignment(l, pos);
        StackPane.setMargin(l, new Insets(2, 3, 2, 3));
        return l;
    }

    // Stand-in for piece models: replace this with an ImageView later.
    /**
     * Builds a named piece badge whose background identifies the side.
     *
     * @param pc a nonempty piece code from {@link Position#b}
     * @return a label for the piece at the current board scale
     */
    Label piece(char pc) {
        boolean white = isWhite(pc);
        String name = switch (Character.toUpperCase(pc)) {
            case 'P' -> "Pawn";
            case 'N' -> "Knight";
            case 'B' -> "Bishop";
            case 'R' -> "Rook";
            case 'Q' -> "Queen";
            default -> "King";
        };
        Label l = new Label(name);
        l.setTextFill(white ? Color.BLACK : Color.WHITE);
        l.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        l.setBackground(new Background(new BackgroundFill(
                white ? Color.WHITE : Color.web("#222222"), new CornerRadii(8), null)));
        l.setBorder(new Border(new BorderStroke(white ? Color.BLACK : Color.WHITE,
                BorderStrokeStyle.SOLID, new CornerRadii(8), new BorderWidths(1.5))));
        return l;
    }

    /**
     * Launches the standalone JavaFX viewer. Tournament screens use
     * {@link #openSavedGame(Window, String, String)} within the running app.
     *
     * @param args command-line arguments forwarded to JavaFX
     */
    public static void main(String[] args) { launch(args); }}
