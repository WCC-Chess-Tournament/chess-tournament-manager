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

/**
 * Presents standings, published pairings and player histories without changing
 * tournament data. The tournament selector scopes the scoreboard and upcoming
 * games. Player profiles combine results across every saved tournament.
 * <p>Construct the view and invoke {@link #refresh()} on the JavaFX application
 * thread. Repository reads run in a background task.
 */
public class TournamentBrowserView {
    /** Roster source, including players who have not entered a tournament yet. */
    private final PlayerRepository players;
    /** Source of historical and current tournament snapshots. */
    private final TournamentRepository tournaments;
    /** Tournament selector, navigation pages and feedback area. */
    private final BorderPane root = new BorderPane();
    /** Navigation between the scoreboard, pending games and player directory. */
    private final TabPane pages = new TabPane();
    /** Saved tournament used by the scoreboard and pending game list. */
    private final ComboBox<Tournament> tournamentChoice = new ComboBox<>();
    /** Prevents concurrent refreshes and disables navigation while loading. */
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    /** Feedback about the most recent load, replay or export. */
    private final Label status = new Label();
    /** Player count, format and progress of the selected tournament. */
    private final Label tournamentSummary = new Label();
    /** Explains remaining pairings or when the next Swiss round can appear. */
    private final Label nextHelp = new Label();
    /** Identifies any current Swiss bye separately from games awaiting a result. */
    private final Label byeHelp = new Label();
    /** Sortable standings with equal rank for players tied on points. */
    private final TableView<Standing> scoreboard = new TableView<>();
    /** Published games in the selected tournament that still need results. */
    private final TableView<TournamentBrowserData.Game> nextGames = new TableView<>();
    /** Player directory filter matching full names or usernames. */
    private final TextField search = new TextField();
    /** Filtered directory of registered and historical tournament players. */
    private final TableView<Player> playerList = new TableView<>();
    /** Full name and username of the player whose history is displayed. */
    private final Label profileName = new Label("Select a player");
    /** Totals for games, outcomes, byes and outstanding pairings across events. */
    private final Label profileStats = new Label("Profiles include results from every saved tournament.");
    /** Past results from the selected player's perspective, including byes. */
    private final TableView<TournamentBrowserData.PlayerGame> history = new TableView<>();
    /** Opens the saved main line of the selected game on a chessboard. */
    private final Button replay = new Button("Replay game");
    /** Shows the original notation in a read-only dialog. */
    private final Button viewPgn = new Button("View PGN");
    /** Saves a copy of the selected game's PGN when no export is in progress. */
    private final Button exportPgn = new Button("Export PGN…");
    /** File chooser and asynchronous write state shared by profile selections. */
    private final PgnExportDialog exporter = new PgnExportDialog(PgnExportDialog::chooseFile);
    /** Navigates to the other player's history when the row represents a game. */
    private final Button opponentProfile = new Button("Opponent profile");
    /** Explains which actions are available for the current history selection. */
    private final Label replayHelp = new Label("Select a past game to see its recorded moves.");
    /** Last successful browser load, or {@code null} before one is available. */
    private TournamentBrowserData data;
    /** Tournament displayed in the first two pages, or {@code null} if absent. */
    private TournamentSnapshot snapshot;
    /** Suppresses selection callbacks while replacing tournament choices. */
    private boolean updating;

    /**
     * Builds the three browsing pages and starts their first asynchronous refresh.
     *
     * @param players roster used to populate the player directory
     * @param tournaments store of saved events, pairings, results and PGN
     */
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

    /**
     * Builds the standings table and links each player to their profile.
     * Ranks count players with strictly higher scores, regardless of table sort order.
     *
     * @return the scoreboard page with scoring guidance and profile navigation
     */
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

    /**
     * Builds the list of unscored games with links to both participants.
     *
     * @return the pairing page with round details and separate bye information
     */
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

    /**
     * Creates the searchable player directory and the selected player's
     * results, opponent links, replay and export actions.
     *
     * @return split pane with the directory beside the profile
     */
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

    /**
     * Reloads the roster and saved tournaments asynchronously when idle.
     * The previous tournament and player are restored when available.
     * A failed read leaves the last successful data visible and offers a retry.
     */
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

    /**
     * Updates standings, pending games and round guidance from the loaded
     * snapshot. The player directory continues to cover all tournaments.
     *
     * @param tournament event to display, or {@code null} to clear event-specific data
     */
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

    /**
     * Looks up a player's display identity for a bye announcement.
     *
     * @param username username recorded in the pairing
     * @return full player label, falling back to the username prefixed with {@code @}
     */
    private String displayUsername(String username) {
        return data.profile(username).map(profile -> playerLabel(profile.player())).orElse("@" + username);
    }

    /**
     * Applies a case-insensitive name or username search to the loaded directory.
     * Restores the current player if the search still includes that identity.
     */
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

    /**
     * Selects and reveals a matching row in the filtered directory.
     * Uses the registration identity rule to distinguish Unicode usernames.
     *
     * @param username roster username to look up
     */
    private void selectPlayer(String username) {
        String identity = username.strip().toLowerCase(Locale.ROOT);
        playerList.getItems().stream().filter(p -> p.username().toLowerCase(Locale.ROOT).equals(identity)).findFirst().ifPresent(player -> {
            playerList.getSelectionModel().select(player);
            playerList.scrollTo(player);
            showProfile(player);
        });
    }

    /**
     * Opens a linked player's profile, clearing the directory search first.
     *
     * @param username identity from a standing, pairing or past result
     */
    private void showPlayer(String username) {
        search.clear();
        pages.getSelectionModel().select(2);
        selectPlayer(username);
    }

    /**
     * Displays totals and past results across tournaments. Clears the selected
     * history row so replay and export cannot target the previous player's game.
     *
     * @param player directory selection, or {@code null} to clear the profile
     */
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

    /**
     * Updates opponent navigation and recorded-game actions for a past result.
     * A bye has no opponent, and only a game with PGN offers notation actions.
     *
     * @param row selected history entry, or {@code null} when the selection is cleared
     */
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

    /**
     * Opens the selected game's main line in {@link ChessReplay}. If a move
     * cannot be replayed, the saved notation remains available to view and export.
     */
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

    /**
     * Opens the complete saved PGN in a read-only dialog for copying.
     * Does nothing when no game with recorded notation is selected.
     */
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

    /**
     * Displays feedback below the browsing pages.
     *
     * @param text message for the current operation
     * @param error whether to apply the error style
     */
    private void message(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().removeAll("error-message", "muted-text");
        status.getStyleClass().add(error ? "error-message" : "muted-text");
    }

    /**
     * Formats a roster identity for a player or opponent column.
     *
     * @param player participant, or {@code null} for a bye
     * @return the full name and username, or a dash for a missing opponent
     */
    private static String playerLabel(Player player) { return player == null ? "—" : player.fullName() + " (@" + player.username() + ")"; }
    /**
     * Formats the configured round for a game.
     *
     * @param match pairing to display
     * @return the round number, or a dash for a Round Robin pairing
     */
    private static String round(TournamentMatch match) { return match.roundNumber() == 0 ? "—" : Integer.toString(match.roundNumber()); }
    /**
     * Creates a wrapping hint for a page or table placeholder.
     *
     * @param text guidance to display
     * @return label styled as secondary information
     */
    private static Label help(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add("muted-text");
        return label;
    }
    /**
     * Arranges a page vertically and gives its tables the available extra height.
     *
     * @param nodes page contents in display order
     * @return the padded page layout
     */
    private static VBox page(javafx.scene.Node... nodes) {
        VBox box = new VBox(12, nodes);
        box.setPadding(new Insets(14, 0, 0, 0));
        for (var node : nodes) if (node instanceof TableView<?>) VBox.setVgrow(node, Priority.ALWAYS);
        return box;
    }
    /**
     * Configures table sizing and the message shown when the table has no rows.
     *
     * @param <T> row type
     * @param table table to configure
     * @param empty placeholder text
     */
    private static <T> void configure(TableView<T> table, String empty) {
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(help(empty));
        table.setMinHeight(150);
    }
    /**
     * Builds a text column backed by a row formatter.
     *
     * @param <T> table row type
     * @param title column heading
     * @param value conversion from a row to its display text
     * @param width preferred width in pixels
     * @return a read-only text column
     */
    private static <T> TableColumn<T, String> text(String title, Function<T, String> value, double width) {
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }
    /**
     * Builds a column that sorts integer statistics numerically.
     *
     * @param <T> table row type
     * @param title column heading
     * @param value statistic to extract from each row
     * @param width preferred width in pixels
     * @return a read-only numeric column
     */
    private static <T> TableColumn<T, Number> number(String title, ToIntFunction<T> value, double width) {
        TableColumn<T, Number> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyIntegerWrapper(value.applyAsInt(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }
    /**
     * Returns the root node for embedding this view in the dashboard.
     *
     * @return the existing view hierarchy
     */
    public Parent getRoot() { return root; }
}
