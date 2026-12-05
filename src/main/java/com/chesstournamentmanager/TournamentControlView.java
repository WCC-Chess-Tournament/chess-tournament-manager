package com.chesstournamentmanager;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;

public class TournamentControlView {
    private final SessionContext session;
    private final PlayerRepository players;
    private final TournamentRepository tournaments;
    private final VBox content = new VBox(14);
    private final ScrollPane root = new ScrollPane(content);
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    private final SimpleBooleanProperty canAdvance = new SimpleBooleanProperty();
    private final SimpleBooleanProperty editableMatch = new SimpleBooleanProperty();
    private final SimpleIntegerProperty registeredCount = new SimpleIntegerProperty();
    private final TextField name = new TextField();
    private final ComboBox<TournamentFormat> format = new ComboBox<>();
    private final Spinner<Integer> rounds = new Spinner<>(1, 1, 1);
    private final Button start = new Button("Start tournament");
    private final ComboBox<Tournament> tournamentChoice = new ComboBox<>();
    private final ComboBox<String> playerChoice = new ComboBox<>();
    private final ComboBox<String> opponentChoice = new ComboBox<>();
    private final ComboBox<MatchResult> resultChoice = new ComboBox<>();
    private final Button save = new Button("Save result");
    private final Button nextRound = new Button("Generate next round");
    private final Label status = new Label();
    private final Label summary = new Label("Start a tournament to see games and standings.");
    private final Label roundHelp = new Label();
    private final Label selectedGame = new Label("Select a game to record its result.");
    private final TableView<TournamentMatch> matches = new TableView<>();
    private final TableView<Standing> standings = new TableView<>();
    private final HBox roundRobinControls = new HBox(12);
    private final HBox swissControls = new HBox(12);
    private TitledPane setup;
    private TournamentSnapshot snapshot;
    private boolean updating;

    public TournamentControlView(SessionContext session, PlayerRepository players,
                                 TournamentRepository tournaments) {
        this.session = session;
        this.players = players;
        this.tournaments = tournaments;
        content.getStyleClass().add("registration-screen");
        content.getStylesheets().add(getClass().getResource("player-registration.css").toExternalForm());
        content.getStylesheets().add(getClass().getResource("tournament-control.css").toExternalForm());
        root.setFitToWidth(true);
        root.setId("tournament-control");

        Label title = new Label("Tournament control");
        title.getStyleClass().add("screen-title");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Button refresh = new Button("Refresh");
        refresh.setId("refresh-tournaments");
        refresh.disableProperty().bind(busy);
        refresh.setOnAction(event -> refresh());
        HBox header = new HBox(12, title, spacer, refresh);
        header.setAlignment(Pos.CENTER_LEFT);

        setup = new TitledPane("Start a new tournament", buildSetup());
        setup.setAnimated(false);
        tournamentChoice.setId("tournament-select");
        tournamentChoice.setPromptText("Choose a saved tournament");
        tournamentChoice.setMaxWidth(Double.MAX_VALUE);
        tournamentChoice.setConverter(new StringConverter<>() {
            public String toString(Tournament t) {
                return t == null ? "" : t.name() + " — " + t.format() + (t.complete() ? " · Complete" : "");
            }
            public Tournament fromString(String value) { return null; }
        });
        tournamentChoice.disableProperty().bind(busy);
        tournamentChoice.setOnAction(event -> {
            if (!updating && tournamentChoice.getValue() != null && !busy.get()) {
                long id = tournamentChoice.getValue().id();
                run(() -> tournaments.load(id), this::showSnapshot);
            }
        });
        summary.setWrapText(true);
        status.setId("tournament-status");
        status.setWrapText(true);
        status.setMinHeight(20);
        content.getChildren().addAll(header, setup, tournamentChoice, summary,
                buildGameControls(), buildTables(), status);
        refresh();
    }

    private VBox buildSetup() {
        name.setId("tournament-name");
        name.setPromptText("e.g. Friday chess club");
        format.setId("tournament-format");
        format.getItems().setAll(TournamentFormat.values());
        format.setValue(TournamentFormat.ROUND_ROBIN);
        format.setMaxWidth(Double.MAX_VALUE);
        rounds.setId("swiss-rounds");
        rounds.setEditable(false);
        rounds.setMaxWidth(Double.MAX_VALUE);
        start.setId("start-tournament");
        start.getStyleClass().add("primary-button");
        start.setMaxWidth(Double.MAX_VALUE);
        var readOnly = new SimpleBooleanProperty(!session.isAdmin());
        name.disableProperty().bind(busy.or(readOnly));
        format.disableProperty().bind(busy.or(readOnly));
        rounds.disableProperty().bind(busy.or(readOnly).or(format.valueProperty().isNotEqualTo(TournamentFormat.SWISS)));
        start.disableProperty().bind(busy.or(readOnly).or(registeredCount.lessThan(2)));
        start.setOnAction(event -> startTournament());
        GridPane fields = new GridPane();
        fields.setHgap(12);
        fields.setVgap(7);
        for (double width : new double[]{38, 25, 15, 22}) {
            ColumnConstraints column = new ColumnConstraints();
            column.setPercentWidth(width);
            fields.getColumnConstraints().add(column);
        }
        addField(fields, "Tournament name", name, 0);
        addField(fields, "Format", format, 1);
        addField(fields, "Swiss rounds", rounds, 2);
        fields.add(start, 3, 1);
        Label roster = new Label();
        roster.textProperty().bind(registeredCount.asString("%d registered players · At least 2 are required."));
        Label help = new Label(session.isAdmin()
                ? "All currently registered players join. The tournament roster and format are fixed when you start."
                : "Only administrators can start tournaments, generate rounds, or record results.");
        help.setWrapText(true);
        help.getStyleClass().add("muted-text");
        VBox box = new VBox(10, fields, roster, help);
        box.getStyleClass().add("tournament-setup");
        return box;
    }

    private void addField(GridPane grid, String text, Control control, int column) {
        Label label = new Label(text);
        label.setLabelFor(control);
        grid.add(label, column, 0);
        grid.add(control, column, 1);
    }

    private VBox buildGameControls() {
        playerChoice.setId("round-robin-player");
        playerChoice.setEditable(true);
        playerChoice.setPromptText("Type or choose a username");
        playerChoice.setPrefWidth(230);
        opponentChoice.setId("round-robin-opponent");
        opponentChoice.setPromptText("Choose an unplayed opponent");
        opponentChoice.setPrefWidth(250);
        playerChoice.disableProperty().bind(busy);
        opponentChoice.disableProperty().bind(busy);
        playerChoice.setOnAction(event -> {
            if (!updating) {
                matches.getSelectionModel().clearSelection();
                updateOpponents();
            }
        });
        opponentChoice.setOnAction(event -> {
            if (!updating && snapshot != null) {
                String player = canonicalPlayer(playerChoice.getValue());
                String opponent = opponentChoice.getValue();
                snapshot.matches().stream().filter(m -> m.result() == null && involves(m, player, opponent))
                        .findFirst().ifPresent(m -> {
                            matches.getSelectionModel().select(m);
                            matches.scrollTo(m);
                        });
            }
        });
        roundRobinControls.getChildren().addAll(new Label("Player"), playerChoice,
                new Label("Opponent"), opponentChoice);
        roundRobinControls.setAlignment(Pos.CENTER_LEFT);
        nextRound.setId("next-swiss-round");
        nextRound.getStyleClass().add("primary-button");
        nextRound.disableProperty().bind(busy.or(canAdvance.not()).or(new SimpleBooleanProperty(!session.isAdmin())));
        nextRound.setOnAction(event -> {
            if (session.isAdmin() && snapshot != null && canAdvance.get() && !busy.get()) {
                long id = snapshot.tournament().id();
                run(() -> tournaments.generateNextRound(id), result -> {
                    showSnapshot(result);
                    message("Round " + result.tournament().currentRound() + " pairings are ready.", false);
                });
            }
        });
        roundHelp.setWrapText(true);
        HBox.setHgrow(roundHelp, Priority.ALWAYS);
        swissControls.getChildren().addAll(nextRound, roundHelp);
        swissControls.setAlignment(Pos.CENTER_LEFT);

        resultChoice.setId("match-result");
        resultChoice.getItems().setAll(MatchResult.WHITE_WIN, MatchResult.DRAW, MatchResult.BLACK_WIN);
        resultChoice.setPromptText("Choose result");
        resultChoice.setPrefWidth(135);
        var readOnly = new SimpleBooleanProperty(!session.isAdmin());
        resultChoice.disableProperty().bind(busy.or(readOnly).or(editableMatch.not()));
        save.setId("save-match-result");
        save.disableProperty().bind(busy.or(readOnly).or(editableMatch.not()).or(resultChoice.valueProperty().isNull()));
        save.setOnAction(event -> saveResult());
        selectedGame.setId("selected-game");
        selectedGame.setWrapText(true);
        HBox.setHgrow(selectedGame, Priority.ALWAYS);
        HBox scoreRow = new HBox(12, selectedGame, resultChoice, save);
        scoreRow.setAlignment(Pos.CENTER_LEFT);
        VBox box = new VBox(12, roundRobinControls, swissControls, scoreRow);
        box.getStyleClass().add("registration-card");
        setShown(roundRobinControls, false);
        setShown(swissControls, false);
        return box;
    }

    private GridPane buildTables() {
        matches.setId("tournament-matches");
        matches.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        matches.getColumns().add(column("Round", m -> m.roundNumber() == 0 ? "—" : "" + m.roundNumber(), 55));
        matches.getColumns().add(column("White", TournamentMatch::whiteUsername, 170));
        matches.getColumns().add(column("Black", m -> m.blackUsername() == null ? "Bye" : m.blackUsername(), 170));
        matches.getColumns().add(column("Result", m -> m.result() == null ? "Unplayed" : m.result().toString(), 85));
        matches.setPlaceholder(new Label("No games yet."));
        matches.getSelectionModel().selectedItemProperty().addListener((value, old, selected) -> selectMatch(selected));
        matches.disableProperty().bind(busy);

        standings.setId("tournament-standings");
        standings.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        standings.getColumns().add(column("Player", s -> s.fullName() + " (@" + s.username() + ")", 220));
        standings.getColumns().add(column("Points", s -> points(s.scoreHalfPoints()), 65));
        standings.getColumns().add(column("Played", s -> "" + s.played(), 65));
        standings.setPlaceholder(new Label("Start a tournament to see standings."));
        Label gamesTitle = new Label("Games · select any row to view or correct a result");
        gamesTitle.setWrapText(true);
        Label standingsTitle = new Label("Standings · tied points remain tied");
        standingsTitle.setWrapText(true);
        gamesTitle.getStyleClass().add("section-title");
        standingsTitle.getStyleClass().add("section-title");
        matches.setPrefHeight(270);
        standings.setPrefHeight(270);
        VBox gamesBox = new VBox(10, gamesTitle, matches);
        VBox standingsBox = new VBox(10, standingsTitle, standings);
        GridPane grid = new GridPane();
        grid.setHgap(16);
        for (double width : new double[]{58, 42}) {
            ColumnConstraints column = new ColumnConstraints();
            column.setPercentWidth(width);
            grid.getColumnConstraints().add(column);
        }
        grid.add(gamesBox, 0, 0);
        grid.add(standingsBox, 1, 0);
        return grid;
    }

    private <T> TableColumn<T, String> column(String title, Function<T, String> value, double width) {
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }

    public void refresh() {
        if (busy.get()) return;
        Long selectedId = tournamentChoice.getValue() == null ? null : tournamentChoice.getValue().id();
        run(() -> {
            int count = players.findAll().size();
            List<Tournament> saved = tournaments.findAll();
            Tournament selected = saved.stream().filter(t -> selectedId != null && t.id() == selectedId)
                    .findFirst().orElse(saved.isEmpty() ? null : saved.getFirst());
            return new Overview(count, saved, selected == null ? null : tournaments.load(selected.id()));
        }, overview -> {
            registeredCount.set(overview.playerCount());
            int maxRounds = Math.max(1, overview.playerCount() % 2 == 0
                    ? overview.playerCount() - 1 : overview.playerCount());
            int chosenRounds = Math.min(rounds.getValue(), maxRounds);
            rounds.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(1, maxRounds, chosenRounds));
            updating = true;
            tournamentChoice.getItems().setAll(overview.saved());
            updating = false;
            if (overview.selected() != null) showSnapshot(overview.selected());
            else setup.setExpanded(true);
            message("", false);
        });
    }

    private void startTournament() {
        if (!session.isAdmin() || busy.get()) return;
        if (name.getText().isBlank()) {
            message("Enter a name for the tournament.", true);
            name.requestFocus();
            return;
        }
        String title = name.getText();
        TournamentFormat chosenFormat = format.getValue();
        int limit = rounds.getValue();
        run(() -> tournaments.start(title, chosenFormat, limit), result -> {
            showSnapshot(result);
            name.clear();
            message("Tournament started with " + result.tournament().playerCount() + " players.", false);
        });
    }

    private void showSnapshot(TournamentSnapshot result) {
        Long matchId = matches.getSelectionModel().getSelectedItem() == null ? null
                : matches.getSelectionModel().getSelectedItem().id();
        snapshot = result;
        Tournament tournament = result.tournament();
        updating = true;
        int existing = -1;
        for (int i = 0; i < tournamentChoice.getItems().size(); i++) {
            if (tournamentChoice.getItems().get(i).id() == tournament.id()) existing = i;
        }
        if (existing >= 0) tournamentChoice.getItems().set(existing, tournament);
        else tournamentChoice.getItems().addFirst(tournament);
        tournamentChoice.setValue(tournament);
        String chosenPlayer = playerChoice.getValue();
        playerChoice.getItems().setAll(result.standings().stream().map(Standing::username).sorted().toList());
        playerChoice.setValue(canonicalPlayer(chosenPlayer));
        if (playerChoice.getValue() == null && !playerChoice.getItems().isEmpty()) {
            playerChoice.setValue(playerChoice.getItems().getFirst());
        }
        matches.getItems().setAll(result.matches());
        matches.sort();
        standings.getItems().setAll(result.standings());
        standings.sort();
        updating = false;
        updateOpponents();
        boolean swiss = tournament.format() == TournamentFormat.SWISS;
        setShown(roundRobinControls, !swiss);
        setShown(swissControls, swiss);
        long remaining = result.matches().stream().filter(m -> m.result() == null).count();
        canAdvance.set(swiss && !tournament.complete() && remaining == 0
                && tournament.currentRound() < tournament.roundLimit());
        summary.setText(tournament.playerCount() + " players · "
                + (swiss ? "Round " + tournament.currentRound() + " of " + tournament.roundLimit()
                : (result.matches().size() - remaining) + " of " + result.matches().size() + " games completed")
                + (tournament.complete() ? " · Tournament complete" : " · " + remaining + " unplayed games")
                + "\nWin 1 · Draw ½ · Loss 0 · Bye 1");
        roundHelp.setText(tournament.complete() ? "All scheduled rounds are complete."
                : remaining == 0 ? "Round complete. Generating the next round locks these results."
                : "Record all " + remaining + " remaining results before generating the next round.");
        setup.setExpanded(false);
        TournamentMatch selected = result.matches().stream().filter(m -> matchId != null && m.id() == matchId)
                .filter(m -> !swiss || m.roundNumber() == tournament.currentRound()).findFirst().orElse(null);
        if (selected == null && swiss) selected = result.matches().stream().filter(m -> m.result() == null).findFirst().orElse(null);
        matches.getSelectionModel().select(selected);
        selectMatch(selected);
    }

    private void updateOpponents() {
        if (snapshot == null) return;
        String player = canonicalPlayer(playerChoice.getValue());
        updating = true;
        opponentChoice.getItems().setAll(snapshot.matches().stream()
                .filter(m -> m.result() == null && m.blackUsername() != null)
                .filter(m -> m.whiteUsername().equals(player) || m.blackUsername().equals(player))
                .map(m -> m.whiteUsername().equals(player) ? m.blackUsername() : m.whiteUsername()).sorted().toList());
        opponentChoice.setValue(null);
        opponentChoice.setPromptText(player == null ? "Choose a registered player first"
                : opponentChoice.getItems().isEmpty() ? "No unplayed opponents" : "Choose an unplayed opponent");
        updating = false;
    }

    private String canonicalPlayer(String text) {
        if (text == null || snapshot == null) return null;
        String key = text.strip().toLowerCase(Locale.ROOT);
        return snapshot.standings().stream().map(Standing::username)
                .filter(u -> u.toLowerCase(Locale.ROOT).equals(key)).findFirst().orElse(null);
    }

    private boolean involves(TournamentMatch m, String player, String opponent) {
        if (player == null || opponent == null || m.blackUsername() == null) return false;
        return (m.whiteUsername().equals(player) && m.blackUsername().equals(opponent))
                || (m.whiteUsername().equals(opponent) && m.blackUsername().equals(player));
    }

    private void selectMatch(TournamentMatch match) {
        boolean editable = match != null && match.blackUsername() != null && snapshot != null
                && (snapshot.tournament().format() == TournamentFormat.ROUND_ROBIN
                || match.roundNumber() == snapshot.tournament().currentRound());
        editableMatch.set(editable);
        resultChoice.setValue(editable ? match.result() : null);
        selectedGame.setText(match == null ? "Select a game to record its result."
                : match.blackUsername() == null ? match.whiteUsername() + " receives a bye (1 point)."
                : "White: " + match.whiteUsername() + "   ·   Black: " + match.blackUsername()
                + (editable ? "" : " · Earlier Swiss round; result is locked."));
    }

    private void saveResult() {
        if (!session.isAdmin() || busy.get() || !editableMatch.get() || resultChoice.getValue() == null) return;
        TournamentMatch selected = matches.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        MatchResult result = resultChoice.getValue();
        run(() -> tournaments.saveResult(selected.id(), result), saved -> {
            showSnapshot(saved);
            message("Result saved. Standings have been updated.", false);
        });
    }

    private <T> void run(Callable<T> operation, Consumer<T> success) {
        busy.set(true);
        message("Working...", false);
        Task<T> task = new Task<>() {
            protected T call() throws Exception { return operation.call(); }
        };
        task.setOnSucceeded(event -> {
            busy.set(false);
            message("", false);
            success.accept(task.getValue());
        });
        task.setOnFailed(event -> {
            busy.set(false);
            Throwable failure = task.getException();
            message(failure instanceof IllegalArgumentException ? failure.getMessage()
                    : "Could not load or save tournament data. Check access to the data folder and try Refresh.", true);
        });
        Thread worker = new Thread(task, "tournament-storage");
        worker.setDaemon(true);
        worker.start();
    }

    private void setShown(Region node, boolean shown) {
        node.setVisible(shown);
        node.setManaged(shown);
    }

    private String points(int halves) { return halves % 2 == 0 ? "" + halves / 2 : halves / 2 + ".5"; }

    private void message(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().removeAll("error-message", "success-message");
        status.getStyleClass().add(error ? "error-message" : "success-message");
    }

    public Parent getRoot() { return root; }

    private record Overview(int playerCount, List<Tournament> saved, TournamentSnapshot selected) { }
}
