package com.chesstournamentmanager;

import com.chesstournamentmanager.TournamentBrowserData.Game;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Provides a searchable list of saved games for review and single-game PGN export.
 * The table and text preview share a selection. Both replay and export use the
 * complete record from {@link TournamentBrowserData}, independent of the preview length.
 */
final class RecordedGamesView {
    /** Maximum number of UTF-16 code units copied from a game into its preview. */
    private static final int PREVIEW_LIMIT = 4096;
    /** Roster source for the tournament browser data. */
    private final PlayerRepository players;
    /** Source of tournament snapshots and saved notation. */
    private final TournamentRepository tournaments;
    /** Save dialog and write state for the currently requested export. */
    private final PgnExportDialog exporter;
    /** Searchable table, notation preview and game actions. */
    private final VBox root = new VBox(12);
    /** Completed games with saved PGN that match the current search. */
    private final TableView<Game> table = new TableView<>();
    /** Case-insensitive filter for tournament names, player names and usernames. */
    private final TextField search = new TextField();
    /** Number of games left after filtering. */
    private final Label count = new Label();
    /** Selected game identifier and an indication when the preview is shortened. */
    private final Label previewTitle = new Label("Saved PGN");
    /** Read-only excerpt from the selected game's saved PGN. */
    private final TextArea preview = new TextArea();
    /** Selection details and feedback from loading, replay and export. */
    private final Label status = new Label();
    /** Prevents overlapping loads and selection changes while data is read. */
    private final SimpleBooleanProperty loading = new SimpleBooleanProperty();
    /** Keeps search disabled until a successful retry restores recorded games. */
    private final SimpleBooleanProperty loadFailed = new SimpleBooleanProperty();
    /** Unfiltered games from the last successful read, cleared after a failed refresh. */
    private List<Game> games = List.of();

    /**
     * Creates the game list with the native PGN save dialog.
     * Call {@link #refresh()} when the review tab becomes active.
     *
     * @param players source of registered player identities
     * @param tournaments source of tournament games
     */
    RecordedGamesView(PlayerRepository players, TournamentRepository tournaments) {
        this(players, tournaments, PgnExportDialog::chooseFile);
    }

    /**
     * Creates a review screen with a caller-supplied destination chooser.
     *
     * @param players source of registered player identities
     * @param tournaments source of tournament games
     * @param chooseFile function receiving the owner window and suggested filename,
     *     returning the chosen path or {@code null} to cancel
     */
    RecordedGamesView(PlayerRepository players, TournamentRepository tournaments,
                      BiFunction<Window, String, Path> chooseFile) {
        this.players = players;
        this.tournaments = tournaments;
        exporter = new PgnExportDialog(chooseFile);
        root.getStyleClass().add("browser-screen");
        root.getStylesheets().add(getClass().getResource("tournament-browser.css").toExternalForm());

        Label title = new Label("Recorded games");
        title.getStyleClass().add("screen-title");
        count.getStyleClass().add("recorded-count");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Button refresh = new Button("Refresh");
        refresh.setId("recorded-refresh");
        refresh.disableProperty().bind(loading.or(exporter.savingProperty()));
        refresh.setOnAction(event -> refresh());
        HBox header = new HBox(12, title, count, spacer, refresh);
        header.setAlignment(Pos.CENTER_LEFT);

        search.setId("recorded-search");
        search.setPromptText("Search by tournament, player name or username");
        search.disableProperty().bind(loading.or(loadFailed));
        search.textProperty().addListener((observable, old, query) -> filter());
        table.setId("recorded-games");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getColumns().add(column("Tournament", game -> game.tournament().name(), 235));
        var round = column("Round", game -> game.match().roundNumber() == 0
                ? "—" : Integer.toString(game.match().roundNumber()), 80);
        round.setComparator(java.util.Comparator.comparingInt(value -> "—".equals(value) ? 0 : Integer.parseInt(value)));
        table.getColumns().add(round);
        table.getColumns().add(column("White", game -> playerLabel(game.white()), 245));
        table.getColumns().add(column("Black", game -> playerLabel(game.black()), 245));
        table.getColumns().add(column("Result", game -> game.match().result().toString(), 100));
        table.disableProperty().bind(loading);
        table.setMinHeight(125);
        VBox.setVgrow(table, Priority.ALWAYS);
        table.setRowFactory(view -> {
            TableRow<Game> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2 && !row.isEmpty()) {
                    replay(row.getItem());
                }
            });
            return row;
        });
        var selected = table.getSelectionModel().selectedItemProperty();
        selected.addListener((observable, old, game) -> showPreview(game));

        previewTitle.getStyleClass().add("recorded-title");
        preview.setId("recorded-preview");
        preview.setEditable(false);
        preview.setWrapText(true);
        preview.setPromptText("Select a game to preview the recorded moves.");
        preview.setPrefRowCount(4);
        preview.setMinHeight(104);
        preview.setMaxHeight(120);
        Button replay = new Button("Replay game");
        replay.setId("recorded-replay");
        replay.getStyleClass().add("primary-button");
        replay.disableProperty().bind(loading.or(selected.isNull()));
        replay.setOnAction(event -> replay(selected.get()));
        Button export = new Button("Export PGN…");
        export.setId("recorded-export");
        export.disableProperty().bind(loading.or(selected.isNull()).or(exporter.savingProperty()));
        export.setOnAction(event -> exporter.export(root.getScene().getWindow(), selected.get(), this::message));
        status.setId("recorded-status");
        status.setWrapText(true);
        status.setMinHeight(20);
        HBox actions = new HBox(10, replay, export);
        actions.setAlignment(Pos.CENTER_LEFT);
        root.getChildren().addAll(header, search, table, previewTitle, preview, actions, status);
    }

    /**
     * Returns the root node for embedding this view in the dashboard.
     *
     * @return the existing view hierarchy
     */
    Parent getRoot() { return root; }

    /**
     * Loads completed games with PGN on a background thread, ignoring requests
     * during a load. A failed read clears the old list and disables search until
     * a retry succeeds.
     */
    void refresh() {
        if (loading.get()) return;
        loading.set(true);
        message("Loading recorded games…", false);
        Task<List<Game>> load = new Task<>() {
            @Override protected List<Game> call() throws Exception {
                return TournamentBrowserData.load(players, tournaments).recordedGames();
            }
        };
        load.setOnSucceeded(event -> {
            games = load.getValue();
            loadFailed.set(false);
            loading.set(false);
            filter();
        });
        load.setOnFailed(event -> {
            games = List.of();
            loadFailed.set(true);
            loading.set(false);
            filter();
            table.setPlaceholder(new Label("Recorded games could not be loaded."));
            message("Check the tournament database and select Refresh to try again.", true);
        });
        Thread thread = new Thread(load, "recorded-games-load");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * Reapplies the search and column sort order. Restores the selection by
     * match ID only if that game is still visible, then updates the preview.
     */
    private void filter() {
        Game previous = table.getSelectionModel().getSelectedItem();
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        table.getSelectionModel().clearSelection();
        table.getItems().setAll(games.stream().filter(game -> query.isEmpty()
                || game.tournament().name().toLowerCase(Locale.ROOT).contains(query)
                || playerLabel(game.white()).toLowerCase(Locale.ROOT).contains(query)
                || playerLabel(game.black()).toLowerCase(Locale.ROOT).contains(query)).toList());
        table.sort();
        table.setPlaceholder(new Label(games.isEmpty() ? "No saved games with PGN yet." : "No games match this search."));
        int size = table.getItems().size();
        count.setText(size + (size == 1 ? " game" : " games"));
        if (previous != null) {
            table.getItems().stream().filter(game -> game.match().id() == previous.match().id())
                    .findFirst().ifPresent(game -> table.getSelectionModel().select(game));
        }
        showPreview(table.getSelectionModel().getSelectedItem());
    }

    /**
     * Displays a bounded excerpt without splitting a UTF-16 surrogate pair.
     * An export in progress retains its status message when the selection changes.
     *
     * @param game selected recorded game, or {@code null} to clear the preview
     */
    private void showPreview(Game game) {
        String notation = game == null ? "" : game.match().pgn();
        boolean shortened = notation.length() > PREVIEW_LIMIT;
        previewTitle.setText(game == null ? "Saved PGN" : "Game #" + game.match().id()
                + (shortened ? " · PGN preview (export for the complete record)" : " · Saved PGN"));
        int end = shortened && Character.isHighSurrogate(notation.charAt(PREVIEW_LIMIT - 1))
                ? PREVIEW_LIMIT - 1 : PREVIEW_LIMIT;
        preview.setText(shortened ? notation.substring(0, end) + "…" : notation);
        preview.positionCaret(0);
        if (!exporter.savingProperty().get()) {
            message(games.isEmpty() ? "Save a result with PGN in Tournament Control to see it here."
                    : game == null ? "Select a recorded game to replay or export it." : game.title(), false);
        }
    }

    /**
     * Opens the saved main line in {@link ChessReplay}. A replay error leaves
     * the original PGN available for export.
     *
     * @param game selected game, ignored if absent or lacking recorded notation
     */
    private void replay(Game game) {
        if (game == null || !game.hasPgn()) return;
        try {
            ChessReplay.openSavedGame(root.getScene().getWindow(), game.title(), game.match().pgn());
            message("Opened replay for " + game.title(), false);
        } catch (IllegalArgumentException exception) {
            message(exception.getMessage() + " You can still export the saved PGN.", true);
        }
    }

    /**
     * Updates the feedback below the game actions.
     *
     * @param text selection details or operation feedback
     * @param error whether to apply the error style
     */
    private void message(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().removeAll("error-message", "muted-text");
        status.getStyleClass().add(error ? "error-message" : "muted-text");
    }

    /**
     * Formats a player's identity for both the table and the search filter.
     *
     * @param player participant from the tournament roster
     * @return full name followed by the username in parentheses
     */
    private static String playerLabel(Player player) {
        return player.fullName() + " (@" + player.username() + ")";
    }

    /**
     * Creates a text column for a recorded game's metadata.
     *
     * @param title column heading
     * @param value conversion from the saved game to its cell text
     * @param width preferred width in pixels
     * @return configured read-only column
     */
    private static TableColumn<Game, String> column(String title, Function<Game, String> value, int width) {
        TableColumn<Game, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }
}
