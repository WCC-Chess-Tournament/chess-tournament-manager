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

/** Review and export share a selection, always from persisted tournament data. */
final class RecordedGamesView {
    private static final int PREVIEW_LIMIT = 4096;
    private final PlayerRepository players;
    private final TournamentRepository tournaments;
    private final PgnExportDialog exporter;
    private final VBox root = new VBox(12);
    private final TableView<Game> table = new TableView<>();
    private final TextField search = new TextField();
    private final Label count = new Label();
    private final Label previewTitle = new Label("Saved PGN");
    private final TextArea preview = new TextArea();
    private final Label status = new Label();
    private final SimpleBooleanProperty loading = new SimpleBooleanProperty();
    private final SimpleBooleanProperty loadFailed = new SimpleBooleanProperty();
    private List<Game> games = List.of();

    RecordedGamesView(PlayerRepository players, TournamentRepository tournaments) {
        this(players, tournaments, PgnExportDialog::chooseFile);
    }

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

    Parent getRoot() { return root; }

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

    private void replay(Game game) {
        if (game == null || !game.hasPgn()) return;
        try {
            ChessReplay.openSavedGame(root.getScene().getWindow(), game.title(), game.match().pgn());
            message("Opened replay for " + game.title(), false);
        } catch (IllegalArgumentException exception) {
            message(exception.getMessage() + " You can still export the saved PGN.", true);
        }
    }

    private void message(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().removeAll("error-message", "muted-text");
        status.getStyleClass().add(error ? "error-message" : "muted-text");
    }

    private static String playerLabel(Player player) {
        return player.fullName() + " (@" + player.username() + ")";
    }

    private static TableColumn<Game, String> column(String title, Function<Game, String> value, int width) {
        TableColumn<Game, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }
}
