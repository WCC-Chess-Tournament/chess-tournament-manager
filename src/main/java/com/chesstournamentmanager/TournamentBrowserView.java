package com.chesstournamentmanager;

import javafx.beans.property.ReadOnlyDoubleWrapper;
import javafx.beans.property.ReadOnlyIntegerWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** Read-only tournament browsing, available to every signed-in user. */
public class TournamentBrowserView {
    private final PlayerRepository players;
    private final TournamentRepository tournaments;
    private final BorderPane root = new BorderPane();
    private final TabPane pages = new TabPane();
    private final ComboBox<Tournament> tournamentChoice = new ComboBox<>();
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    private final Label status = new Label();
    private final Label tournamentSummary = new Label();
    private final Label nextHelp = new Label();
    private final Label byeHelp = new Label();
    private final TableView<Standing> scoreboard = new TableView<>();
    private final TableView<TournamentBrowserData.Game> nextGames = new TableView<>();
    private final TextField search = new TextField();
    private final TableView<Player> playerList = new TableView<>();
    private final Label profileName = new Label("Select a player");
    private final Label profileStats = new Label("Profiles include results from every saved tournament.");
    private final TableView<TournamentBrowserData.PlayerGame> history = new TableView<>();
    private final Button replay = new Button("Replay game");
    private final Button viewPgn = new Button("View PGN");
    private final Button exportPgn = new Button("Export PGN…");
    private final PgnExportDialog exporter = new PgnExportDialog(PgnExportDialog::chooseFile);
    private final Button opponentProfile = new Button("Opponent profile");
    private final Label replayHelp = new Label("Select a past game to see its recorded moves.");
    private TournamentBrowserData data;
    private TournamentSnapshot snapshot;
    private boolean updating;

    public TournamentBrowserView(PlayerRepository players, TournamentRepository tournaments) {
        this.players = players;
        this.tournaments = tournaments;
        root.setId("tournament-browser");
        root.getStyleClass().add("browser-screen");
        root.getStylesheets().add(Objects.requireNonNull(getClass().getResource("tournament-browser.css")).toExternalForm());
        Label title = new Label("Follow the tournament");
        title.getStyleClass().add("screen-title");
        Button refresh = new Button("Refresh");
        refresh.setId("browser-refresh");
        refresh.disableProperty().bind(busy);
        refresh.setOnAction(event -> refresh());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox heading = new HBox(12, title, spacer, refresh);
        heading.setAlignment(Pos.CENTER_LEFT);

        tournamentChoice.setId("browser-tournament");
        tournamentChoice.setPromptText("No tournaments yet");
        tournamentChoice.setMaxWidth(Double.MAX_VALUE);
        tournamentChoice.disableProperty().bind(busy);
        tournamentChoice.setConverter(new StringConverter<>() {
            @Override public String toString(Tournament t) { return t == null ? "" : t.toString(); }
            @Override public Tournament fromString(String text) { return null; }
        });
        tournamentChoice.valueProperty().addListener((observable, old, selected) -> {
            if (!updating) showTournament(selected);
        });
        tournamentSummary.setWrapText(true);
        tournamentSummary.getStyleClass().add("muted-text");
        VBox header = new VBox(10, heading, tournamentChoice, tournamentSummary);
        header.setPadding(new Insets(0, 0, 14, 0));
        root.setTop(header);

        pages.setId("browser-pages");
        pages.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        pages.getTabs().addAll(new Tab("Scoreboard", buildScoreboard()),
                new Tab("Next games", buildNextGames()), new Tab("Players", buildProfiles()));
        pages.disableProperty().bind(busy);
        root.setCenter(pages);
        status.setId("browser-status");
        status.setWrapText(true);
        status.setMinHeight(24);
        BorderPane.setMargin(status, new Insets(8, 0, 0, 0));
        root.setBottom(status);
        refresh();
    }

    private VBox buildScoreboard() {
        scoreboard.setId("browser-scoreboard");
        scoreboard.getColumns().add(number("Rank", standing -> snapshot == null ? 0
                : 1 + (int) snapshot.standings().stream()
                .filter(other -> other.scoreHalfPoints() > standing.scoreHalfPoints()).count(), 64));
        scoreboard.getColumns().add(text("Player", s -> s.fullName() + " (@" + s.username() + ")", 300));
        TableColumn<Standing, Number> points = new TableColumn<>("Points");
        points.setCellValueFactory(cell -> new ReadOnlyDoubleWrapper(cell.getValue().scoreHalfPoints() / 2.0));
        points.setPrefWidth(80);
        scoreboard.getColumns().add(points);
        scoreboard.getColumns().add(number("Played", Standing::played, 74));
        scoreboard.getColumns().add(number("Wins", Standing::wins, 64));
        scoreboard.getColumns().add(number("Draws", Standing::draws, 64));
        scoreboard.getColumns().add(number("Losses", Standing::losses, 68));
        scoreboard.getColumns().add(number("Byes", Standing::byes, 64));
        configure(scoreboard, "No tournament has started yet.");
        Button profile = new Button("View player profile");
        profile.setId("scoreboard-profile");
        profile.disableProperty().bind(scoreboard.getSelectionModel().selectedItemProperty().isNull());
        profile.setOnAction(event -> showPlayer(scoreboard.getSelectionModel().getSelectedItem().username()));
        scoreboard.setRowFactory(table -> {
            TableRow<Standing> row = new TableRow<>();
            row.setOnMouseClicked(event -> {
                if (event.getClickCount() == 2 && !row.isEmpty()) showPlayer(row.getItem().username());
            });
            return row;
        });
        Label help = help("Win 1 · Draw ½ · Loss 0 · Bye 1. Equal points share a rank; byes are not played games.");
        return page(help, scoreboard, profile);
    }

    private VBox buildNextGames() {
        nextGames.setId("browser-next-games");
        nextGames.getColumns().add(text("Round", game -> round(game.match()), 70));
        nextGames.getColumns().add(text("White", game -> playerLabel(game.white()), 340));
        nextGames.getColumns().add(text("Black", game -> playerLabel(game.black()), 340));
        configure(nextGames, "No games are awaiting a result.");
        nextHelp.setWrapText(true);
        byeHelp.setWrapText(true);
        byeHelp.getStyleClass().add("muted-text");
        Button white = new Button("White's profile");
        Button black = new Button("Black's profile");
        white.setId("next-white-profile");
        black.setId("next-black-profile");
        white.disableProperty().bind(nextGames.getSelectionModel().selectedItemProperty().isNull());
        black.disableProperty().bind(nextGames.getSelectionModel().selectedItemProperty().isNull());
        white.setOnAction(event -> showPlayer(nextGames.getSelectionModel().getSelectedItem().white().username()));
        black.setOnAction(event -> showPlayer(nextGames.getSelectionModel().getSelectedItem().black().username()));
        return page(nextHelp, byeHelp, nextGames, new HBox(10, white, black));
    }

    private SplitPane buildProfiles() {
        search.setId("browser-player-search");
        search.setPromptText("Search name or username");
        search.textProperty().addListener((observable, old, value) -> filterPlayers());
        playerList.setId("browser-players");
        playerList.getColumns().add(text("Player", Player::fullName, 160));
        playerList.getColumns().add(text("Username", p -> "@" + p.username(), 130));
        configure(playerList, "No matching players.");
        playerList.getSelectionModel().selectedItemProperty().addListener((observable, old, player) -> showProfile(player));
        VBox directory = new VBox(10, search, playerList);
        VBox.setVgrow(playerList, Priority.ALWAYS);
        directory.setMinWidth(230);

        profileName.setId("profile-name");
        profileName.getStyleClass().add("section-title");
        profileName.setWrapText(true);
        profileStats.setId("profile-stats");
        profileStats.setWrapText(true);
        history.setId("profile-history");
        history.getColumns().add(text("Tournament", row -> row.game().tournament().name(), 165));
        history.getColumns().add(text("Round", row -> round(row.game().match()), 62));
        history.getColumns().add(text("Opponent", row -> playerLabel(row.opponent()), 170));
        history.getColumns().add(text("Color", TournamentBrowserData.PlayerGame::color, 62));
        history.getColumns().add(text("Result", TournamentBrowserData.PlayerGame::outcome, 65));
        history.getColumns().add(text("Moves", row -> row.game().match().pgn().isBlank() ? "—" : "PGN", 60));
        configure(history, "No recorded results for this player.");
        history.getSelectionModel().selectedItemProperty().addListener((observable, old, row) -> selectHistory(row));
        replay.setId("profile-replay");
        replay.getStyleClass().add("primary-button");
        replay.setOnAction(event -> replaySelectedGame());
        viewPgn.setId("profile-view-pgn");
        viewPgn.setOnAction(event -> showRecordedPgn());
        exportPgn.setId("profile-export");
        exportPgn.disableProperty().bind(viewPgn.disableProperty().or(exporter.savingProperty()));
        exportPgn.setOnAction(event -> {
            var row = history.getSelectionModel().getSelectedItem();
            if (row != null) exporter.export(root.getScene().getWindow(), row.game(), this::message);
        });
        opponentProfile.setId("profile-opponent");
        opponentProfile.setOnAction(event -> showPlayer(history.getSelectionModel().getSelectedItem().opponent().username()));
        replayHelp.setId("profile-replay-help");
        replayHelp.setWrapText(true);
        replayHelp.getStyleClass().add("muted-text");
        selectHistory(null);
        FlowPane actions = new FlowPane(10, 8, replay, viewPgn, exportPgn, opponentProfile);
        VBox details = new VBox(10, profileName, profileStats, help("Past results · all tournaments"), history, actions, replayHelp);
        details.setMinWidth(400);
        VBox.setVgrow(history, Priority.ALWAYS);
        SplitPane split = new SplitPane(directory, details);
        split.setId("browser-profiles");
        split.setDividerPositions(0.30);
        split.setPadding(new Insets(14, 0, 0, 0));
        return split;
    }

    public void refresh() {
        if (busy.get()) return;
        Long selectedTournament = tournamentChoice.getValue() == null ? null : tournamentChoice.getValue().id();
        String selectedPlayer = playerList.getSelectionModel().getSelectedItem() == null ? null
                : playerList.getSelectionModel().getSelectedItem().username();
        busy.set(true);
        message("Loading tournaments and player results…", false);
        Task<TournamentBrowserData> task = new Task<>() {
            @Override protected TournamentBrowserData call() throws Exception {
                return TournamentBrowserData.load(players, tournaments);
            }
        };
        task.setOnSucceeded(event -> {
            data = task.getValue();
            updating = true;
            tournamentChoice.getItems().setAll(data.tournaments().stream().map(TournamentSnapshot::tournament).toList());
            Tournament selected = tournamentChoice.getItems().stream()
                    .filter(t -> selectedTournament != null && t.id() == selectedTournament).findFirst()
                    .orElse(tournamentChoice.getItems().isEmpty() ? null : tournamentChoice.getItems().get(0));
            tournamentChoice.setValue(selected);
            updating = false;
            showTournament(selected);
            filterPlayers();
            if (selectedPlayer != null) selectPlayer(selectedPlayer);
            busy.set(false);
            message("Up to date. Use Refresh to load newly saved results and pairings.", false);
        });
        task.setOnFailed(event -> {
            busy.set(false);
            message("Could not refresh tournament data. "
                    + (data == null ? "" : "The last loaded data is still displayed. ")
                    + "Select Refresh to retry.", true);
        });
        Thread thread = new Thread(task, "tournament-browser-load");
        thread.setDaemon(true);
        thread.start();
    }

    private void showTournament(Tournament tournament) {
        snapshot = data == null || tournament == null ? null : data.tournaments().stream()
                .filter(item -> item.tournament().id() == tournament.id()).findFirst().orElse(null);
        scoreboard.getItems().setAll(snapshot == null ? List.of() : snapshot.standings());
        scoreboard.sort();
        nextGames.getItems().setAll(snapshot == null ? List.of() : data.pendingGames(Objects.requireNonNull(tournament).id()));
        nextGames.sort();
        byeHelp.setText("");
        if (snapshot == null) {
            tournamentSummary.setText("No tournaments yet. You can still browse registered players.");
            nextHelp.setText("Games will appear after an administrator starts a tournament.");
            return;
        }
        tournamentSummary.setText(Objects.requireNonNull(tournament).playerCount() + " players · " + tournament.format()
                + (tournament.complete() ? " · Complete" : " · In progress")
                + ". Scoreboard and next games follow this selection; player profiles include all tournaments.");
        if (tournament.format() == TournamentFormat.ROUND_ROBIN) {
            nextHelp.setText(tournament.complete() ? "All games have recorded results."
                    : "All " + nextGames.getItems().size() + " unplayed pairings are shown. Round Robin games can be played in any order; times are not scheduled.");
        } else {
            nextHelp.setText(tournament.complete() ? "All configured rounds are complete."
                    : "Round " + tournament.currentRound() + " of " + tournament.roundLimit() + " · "
                    + (nextGames.getItems().isEmpty() ? "All results are in. Waiting for the administrator to publish the next round."
                    : nextGames.getItems().size() + " games awaiting results. Later pairings appear when the next round is published."));
            String byes = snapshot.matches().stream()
                    .filter(match -> match.roundNumber() == tournament.currentRound() && match.result() == MatchResult.BYE)
                    .map(match -> displayUsername(match.whiteUsername())).reduce((a, b) -> a + ", " + b).orElse("");
            if (!byes.isEmpty()) byeHelp.setText("Round " + tournament.currentRound() + " bye: " + byes + " · 1 point, no game to play.");
        }
    }

    private String displayUsername(String username) {
        return data.profile(username).map(profile -> playerLabel(profile.player())).orElse("@" + username);
    }

    private void filterPlayers() {
        String selected = playerList.getSelectionModel().getSelectedItem() == null ? null
                : playerList.getSelectionModel().getSelectedItem().username();
        String query = search.getText().strip().toLowerCase(Locale.ROOT);
        playerList.getItems().setAll(data == null ? List.of() : data.players().stream()
                .filter(p -> p.fullName().toLowerCase(Locale.ROOT).contains(query)
                        || p.username().toLowerCase(Locale.ROOT).contains(query)
                        || ("@" + p.username()).toLowerCase(Locale.ROOT).contains(query)).toList());
        playerList.sort();
        if (selected != null) selectPlayer(selected);
        if (playerList.getSelectionModel().getSelectedItem() == null) showProfile(null);
    }

    private void selectPlayer(String username) {
        String identity = username.strip().toLowerCase(Locale.ROOT);
        playerList.getItems().stream().filter(p -> p.username().toLowerCase(Locale.ROOT).equals(identity)).findFirst().ifPresent(player -> {
            playerList.getSelectionModel().select(player);
            playerList.scrollTo(player);
            showProfile(player);
        });
    }

    private void showPlayer(String username) {
        search.clear();
        pages.getSelectionModel().select(2);
        selectPlayer(username);
    }

    private void showProfile(Player player) {
        var profile = player == null || data == null ? null : data.profile(player.username()).orElse(null);
        profileName.setText(profile == null ? "Select a player" : playerLabel(profile.player()));
        profileStats.setText(profile == null ? "Profiles include results from every saved tournament."
                : profile.played() + " played · " + profile.wins() + " wins · " + profile.draws() + " draws · "
                + profile.losses() + " losses · " + profile.byes() + " byes · " + profile.upcomingGames().size() + " games awaiting results");
        history.getItems().setAll(profile == null ? List.of() : profile.pastResults());
        history.sort();
        history.getSelectionModel().clearSelection();
        selectHistory(null);
    }

    private void selectHistory(TournamentBrowserData.PlayerGame row) {
        boolean hasPgn = row != null && row.game().hasPgn();
        replay.setDisable(!hasPgn);
        viewPgn.setDisable(!hasPgn);
        opponentProfile.setDisable(row == null || row.opponent() == null);
        replayHelp.setText(row == null ? "Select a past game to see its recorded moves."
                : row.opponent() == null ? "A bye awards a point without a game."
                : hasPgn ? "Replay the main line, view the notation or export the saved PGN."
                : "No PGN was recorded for this game. Its result still counts in the scoreboard.");
    }

    private void replaySelectedGame() {
        var row = history.getSelectionModel().getSelectedItem();
        if (row == null || replay.isDisabled()) return;
        try {
            ChessReplay.openSavedGame(root.getScene().getWindow(), row.game().title(), row.game().match().pgn());
            message("Opened saved game replay.", false);
        } catch (IllegalArgumentException exception) {
            message("Cannot replay this game: " + exception.getMessage() + " The result is unchanged; View PGN shows the saved record.", true);
        }
    }

    private void showRecordedPgn() {
        var row = history.getSelectionModel().getSelectedItem();
        if (row == null || viewPgn.isDisabled()) return;
        Dialog<Void> dialog = new Dialog<>();
        dialog.setTitle("Recorded PGN");
        dialog.setHeaderText(row.game().title());
        dialog.initOwner(root.getScene().getWindow());
        TextArea notation = new TextArea(row.game().match().pgn());
        notation.setEditable(false);
        notation.setWrapText(true);
        notation.setPrefSize(640, 360);
        dialog.getDialogPane().setContent(notation);
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);
        dialog.setResizable(true);
        dialog.show();
    }

    private void message(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().removeAll("error-message", "muted-text");
        status.getStyleClass().add(error ? "error-message" : "muted-text");
    }

    private static String playerLabel(Player player) { return player == null ? "—" : player.fullName() + " (@" + player.username() + ")"; }
    private static String round(TournamentMatch match) { return match.roundNumber() == 0 ? "—" : Integer.toString(match.roundNumber()); }
    private static Label help(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add("muted-text");
        return label;
    }
    private static VBox page(javafx.scene.Node... nodes) {
        VBox box = new VBox(12, nodes);
        box.setPadding(new Insets(14, 0, 0, 0));
        for (var node : nodes) if (node instanceof TableView<?>) VBox.setVgrow(node, Priority.ALWAYS);
        return box;
    }
    private static <T> void configure(TableView<T> table, String empty) {
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(help(empty));
        table.setMinHeight(150);
    }
    private static <T> TableColumn<T, String> text(String title, Function<T, String> value, double width) {
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }
    private static <T> TableColumn<T, Number> number(String title, ToIntFunction<T> value, double width) {
        TableColumn<T, Number> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyIntegerWrapper(value.applyAsInt(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }
    public Parent getRoot() { return root; }
}
