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
import javafx.util.Duration;

import java.io.File;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.*;

public class ChessReplay extends Application {

    // ================= Chess model =================
    // board[0] = rank 8, board[7] = rank 1; col 0 = file a. Uppercase = white, lowercase = black.
    static class Position {
        char[][] b = new char[8][8];
        boolean whiteToMove = true;
        int epR = -1, epC = -1;

        Position copy() {
            Position p = new Position();
            for (int r = 0; r < 8; r++) p.b[r] = b[r].clone();
            p.whiteToMove = whiteToMove;
            p.epR = epR;
            p.epC = epC;
            return p;
        }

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

    static boolean isWhite(char pc) { return Character.isUpperCase(pc); }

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

    static boolean canMove(Position p, int fr, int fc, int tr, int tc) {
        char pc = p.b[fr][fc];
        char target = p.b[tr][tc];
        boolean white = isWhite(pc);
        if (target != ' ' && isWhite(target) == white) return false;
        char type = Character.toUpperCase(pc);
        if (type != 'P') {
            if (type == 'K' && fr == tr && Math.abs(tc - fc) == 2) return true; // castling
            return reach(p.b, type, fr, fc, tr, tc);
        }
        int dir = white ? -1 : 1, start = white ? 6 : 1;
        int dr = tr - fr, dc = tc - fc;
        if (dc == 0 && dr == dir) return target == ' ';
        if (dc == 0 && dr == 2 * dir && fr == start) return target == ' ' && p.b[fr + dir][fc] == ' ';
        if (Math.abs(dc) == 1 && dr == dir) {
            if (target != ' ') return true;
            return tr == p.epR && tc == p.epC;
        }
        return false;
    }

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

    static boolean inCheck(Position p, boolean white) {
        char k = white ? 'K' : 'k';
        for (int r = 0; r < 8; r++)
            for (int c = 0; c < 8; c++)
                if (p.b[r][c] == k) return attacked(p.b, r, c, !white);
        return false;
    }

    static Position makeMove(Position p, int fr, int fc, int tr, int tc, char promo) {
        Position n = p.copy();
        char pc = n.b[fr][fc];
        boolean w = isWhite(pc);
        char t = Character.toUpperCase(pc);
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
    static class Game {
        Map<String, String> headers = new LinkedHashMap<>();
        List<Position> positions = new ArrayList<>();
        List<String> sans = new ArrayList<>();
        List<int[]> moves = new ArrayList<>(); // {fr, fc, tr, tc, promo}
        String error = null;
    }

    static final Pattern SAN = Pattern.compile("^([KQRBN])?([a-h])?([1-8])?x?([a-h][1-8])(?:=?([QRBN]))?$");

    static Game parsePgn(String text) {
        Game g = new Game();
        text = text.replace("\r", "");
        int second = text.indexOf("\n[Event ", 1);
        if (second > 0) text = text.substring(0, second);

        Matcher hm = Pattern.compile("\\[(\\w+)\\s+\"(.*?)\"\\]").matcher(text);
        while (hm.find()) g.headers.put(hm.group(1), hm.group(2));

        String mt = text.replaceAll("(?m)^\\[.*\\]\\s*$", " ");
        mt = mt.replaceAll("\\{[^}]*\\}", " ").replaceAll(";[^\n]*", " ");
        String prev;
        do { prev = mt; mt = mt.replaceAll("\\([^()]*\\)", " "); } while (!mt.equals(prev));
        mt = mt.replaceAll("\\$\\d+", " ").replaceAll("\\d+\\.(\\.\\.)?", " ");

        Position pos = Position.initial();
        g.positions.add(pos);
        for (String tok : mt.trim().split("\\s+")) {
            if (tok.isEmpty()) continue;
            if (tok.equals("1-0") || tok.equals("0-1") || tok.equals("1/2-1/2") || tok.equals("*")) break;
            String clean = tok.replaceAll("[+#!?]+$", "").replace('0', 'O');
            int[] mv = findMove(pos, clean);
            if (mv == null) {
                g.error = "Could not parse move '" + tok + "' at ply " + (g.sans.size() + 1);
                break;
            }
            pos = makeMove(pos, mv[0], mv[1], mv[2], mv[3], (char) mv[4]);
            g.positions.add(pos);
            g.sans.add(tok);
            g.moves.add(mv);
        }
        return g;
    }

    static int[] findMove(Position p, String san) {
        boolean white = p.whiteToMove;
        if (san.equals("O-O") || san.equals("O-O-O")) {
            int row = white ? 7 : 0;
            return new int[]{row, 4, row, san.equals("O-O") ? 6 : 2, 0};
        }
        Matcher m = SAN.matcher(san);
        if (!m.matches()) return null;
        char type = m.group(1) == null ? 'P' : m.group(1).charAt(0);
        int fileF = m.group(2) == null ? -1 : m.group(2).charAt(0) - 'a';
        int rankF = m.group(3) == null ? -1 : 8 - (m.group(3).charAt(0) - '0');
        int tc = m.group(4).charAt(0) - 'a';
        int tr = 8 - (m.group(4).charAt(1) - '0');
        char promo = m.group(5) == null ? 0 : m.group(5).charAt(0);

        for (int r = 0; r < 8; r++)
            for (int c = 0; c < 8; c++) {
                char pc = p.b[r][c];
                if (pc == ' ' || isWhite(pc) != white || Character.toUpperCase(pc) != type) continue;
                if (fileF >= 0 && c != fileF) continue;
                if (rankF >= 0 && r != rankF) continue;
                if (!canMove(p, r, c, tr, tc)) continue;
                if (inCheck(makeMove(p, r, c, tr, tc, promo), white)) continue;
                return new int[]{r, c, tr, tc, promo};
            }
        return null;
    }

    // ================= Scalable board =================
    /** Square board that fills available space; cells carry userData = {displayRow, displayCol}. */
    static class BoardPane extends Pane {
        static final String COORD = "coord";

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
    static final Color LIGHT = Color.web("#eeeed2"), DARK = Color.web("#769656");
    static final Color HILITE_L = Color.web("#f7f769"), HILITE_D = Color.web("#bbcb2b");

    Game game = new Game();
    int index = 0;
    boolean flipped = false;
    boolean updatingList = false;

    final BoardPane board = new BoardPane();
    final ListView<String> moveList = new ListView<>();
    final Label title = new Label("Open a PGN file to begin");
    final Label subtitle = new Label();
    final Label status = new Label();
    final ToggleButton playBtn = new ToggleButton("Play");
    Timeline autoplay;
    Stage stage;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        game.positions.add(Position.initial());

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

        FlowPane controls = new FlowPane(8, 6, open, paste, first, prev, next, last, playBtn, flip);
        controls.setAlignment(Pos.CENTER);
        controls.setPadding(new Insets(8));

        // Header
        title.setFont(Font.font("System", FontWeight.BOLD, 20));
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
        stage.centerOnScreen();
        stage.show();
        render();
    }

    void openFile() {
        FileChooser fc = new FileChooser();
        fc.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("PGN files", "*.pgn"),
                new FileChooser.ExtensionFilter("All files", "*.*"));
        File f = fc.showOpenDialog(stage);
        if (f == null) return;
        try {
            loadPgn(Files.readString(f.toPath()));
        } catch (Exception ex) {
            status.setText("Failed to read file: " + ex.getMessage());
        }
    }

    void loadPgn(String text) {
        playBtn.setSelected(false);
        game = parsePgn(text);
        index = 0;
        title.setText(game.headers.getOrDefault("White", "?") + " vs " + game.headers.getOrDefault("Black", "?"));
        subtitle.setText((game.headers.getOrDefault("Event", "") + "  " +
                game.headers.getOrDefault("Date", "") + "  " +
                game.headers.getOrDefault("Result", "")).trim());

        List<String> rows = new ArrayList<>();
        for (int i = 0; i < game.sans.size(); i++)
            rows.add((i / 2 + 1) + (i % 2 == 0 ? ". " : "... ") + game.sans.get(i));
        updatingList = true;
        moveList.getItems().setAll(rows);
        updatingList = false;
        render();
    }

    void goTo(int i) {
        index = Math.max(0, Math.min(i, game.positions.size() - 1));
        render();
    }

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

        if (game.error != null && index == game.positions.size() - 1) status.setText(game.error);
        else if (index == 0) status.setText("Start position");
        else status.setText("Move " + index + " / " + (game.positions.size() - 1) + ": " + game.sans.get(index - 1));

        updatingList = true;
        if (index == 0) moveList.getSelectionModel().clearSelection();
        else {
            moveList.getSelectionModel().select(index - 1);
            moveList.scrollTo(Math.max(0, index - 4));
        }
        updatingList = false;
    }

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

    public static void main(String[] args) { launch(args); }}
