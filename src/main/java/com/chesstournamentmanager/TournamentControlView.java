package com.chesstournamentmanager;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.ReadOnlyIntegerWrapper;
import javafx.beans.property.ReadOnlyDoubleWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleIntegerProperty;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.util.StringConverter;
import javafx.stage.FileChooser;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Manages tournament setup, pairings, results and optional PGN records.
 * Round Robin players can choose any unscored opponent. Swiss rounds advance
 * after all published games have results. Earlier Swiss outcomes then stay
 * locked while their recorded moves can still be updated.
 * <p>Unsaved edits belong to this view and are keyed by game ID. They survive
 * selection changes and refreshes until the game is saved or the view is
 * discarded. Repository and file operations run outside the JavaFX application
 * thread.
 */
public class TournamentControlView {
    /** Session whose role determines whether tournament data can be changed. */
    private final SessionContext session;
    /** Roster used to check the player count and available Swiss round limits. */
    private final PlayerRepository players;
    /** Store for tournament snapshots, generated pairings and game results. */
    private final TournamentRepository tournaments;
    /** Scrollable stack of setup, result entry, games and standings. */
    private final VBox content = new VBox(14);
    /** Viewport that fits the tournament controls to the available width. */
    private final ScrollPane root = new ScrollPane(content);
    /** Disables conflicting actions during database, file or notation processing. */
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty();
    /** Whether scoring and round limits permit requesting another Swiss round. */
    private final SimpleBooleanProperty canAdvance = new SimpleBooleanProperty();
    /** Whether the selected game's outcome is unlocked, independent of user role. */
    private final SimpleBooleanProperty editableMatch = new SimpleBooleanProperty();
    /** Whether the selection represents a game between two players rather than a bye. */
    private final SimpleBooleanProperty hasGame = new SimpleBooleanProperty();
    /** Size of the current registration roster used for starting new tournaments. */
    private final SimpleIntegerProperty registeredCount = new SimpleIntegerProperty();
    /** Proposed name of a new tournament. */
    private final TextField name = new TextField();
    /** Pairing format chosen for the next tournament. */
    private final ComboBox<TournamentFormat> format = new ComboBox<>();
    /** Requested number of Swiss rounds, bounded by the current roster size. */
    private final Spinner<Integer> rounds = new Spinner<>(1, 1, 1);
    /** Starts an event with the registered roster after the minimum count is met. */
    private final Button start = new Button("Start tournament");
    /** Saved tournament whose pairings and standings are displayed. */
    private final ComboBox<Tournament> tournamentChoice = new ComboBox<>();
    /** Editable username selector for finding Round Robin opponents. */
    private final ComboBox<String> playerChoice = new ComboBox<>();
    /** Unplayed opponents available to the selected Round Robin player. */
    private final ComboBox<String> opponentChoice = new ComboBox<>();
    /** Proposed White win, Black win or draw for the selected game. */
    private final ComboBox<MatchResult> resultChoice = new ComboBox<>();
    /** Commits the selected outcome and optional notation together. */
    private final Button save = new Button("Save game");
    /** Notation editor showing the current draft or the game's saved PGN. */
    private final TextArea pgn = new TextArea();
    /** Explains whether notation can be added without changing a locked result. */
    private final Label pgnStatus = new Label("Moves are optional. A result alone is enough to update the scoreboard.");
    /** Warning shown when the editor differs from the saved record. */
    private final Label draftStatus = new Label();
    /** Unsaved outcomes and notation retained by match ID while navigating. */
    private final Map<Long, GameDraft> drafts = new HashMap<>();
    /** Persisted row against which the editor is compared, or {@code null} without a selection. */
    private TournamentMatch editingGame;
    /** Asks the repository to generate the next Swiss round. */
    private final Button nextRound = new Button("Generate next round");
    /** Feedback about the current operation, validation issue or storage failure. */
    private final Label status = new Label();
    /** Event progress and scoring rules for the selected tournament. */
    private final Label summary = new Label("Start a tournament to see games and standings.");
    /** Explains outstanding results, Swiss round locks or tournament completion. */
    private final Label roundHelp = new Label();
    /** Selected colors and usernames, bye details or a prompt to choose a game. */
    private final Label selectedGame = new Label("Select a game to record its result.");
    /** Pairing and result table that drives game selection. */
    private final TableView<TournamentMatch> matches = new TableView<>();
    /** Sortable scores and statistics calculated from the loaded results. */
    private final TableView<Standing> standings = new TableView<>();
    /** Player and unplayed-opponent selectors shown for Round Robin events. */
    private final HBox roundRobinControls = new HBox(12);
    /** Round progression controls and guidance shown for Swiss events. */
    private final HBox swissControls = new HBox(12);
    /** Collapsible form for creating another tournament. */
    private TitledPane setup;
    /** Last displayed tournament state, or {@code null} before an event is loaded. */
    private TournamentSnapshot snapshot;
    /** Suppresses selection callbacks while synchronizing controls with a snapshot. */
    private boolean updating;

    /**
     * Builds the control screen and requests an initial asynchronous refresh.
     *
     * @param session current session used to gate administrative actions
     * @param players registration store for the tournament roster
     * @param tournaments tournament store backed by the same database
     */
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
                buildGameControls(), status, buildTables());
        refresh();
    }

    /**
     * Configures the start form, including role restrictions, the minimum
     * roster size and the Swiss-only round selector.
     *
     * @return the contents of the collapsible tournament setup panel
     */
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

    /**
     * Pairs a label with its control in a two-row setup grid.
     *
     * @param grid form receiving both nodes
     * @param text label shown above the control
     * @param control input associated with the label
     * @param column zero-based grid column
     */
    private void addField(GridPane grid, String text, Control control, int column) {
        Label label = new Label(text);
        label.setLabelFor(control);
        grid.add(label, column, 0);
        grid.add(control, column, 1);
    }

    /**
     * Connects pairing selection and Swiss progression to the result editor.
     * The controls distinguish changing an outcome from saving notation for an
     * already locked result.
     *
     * @return the pairing, scoring and notation controls
     */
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
                    rememberDraft();
                    editingGame = null;
                    matches.getSelectionModel().clearSelection();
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
        resultChoice.setConverter(new StringConverter<>() {
            public String toString(MatchResult result) {
                if (result == null) return "Choose result";
                return switch (result) {
                    case WHITE_WIN -> "White wins (1–0)";
                    case BLACK_WIN -> "Black wins (0–1)";
                    case DRAW -> "Draw (½–½)";
                    case BYE -> "Bye (1 point)";
                };
            }
            public MatchResult fromString(String text) { return null; }
        });
        resultChoice.setPrefWidth(190);
        var readOnly = new SimpleBooleanProperty(!session.isAdmin());
        resultChoice.disableProperty().bind(busy.or(readOnly).or(editableMatch.not()));
        save.setId("save-match-result");
        save.disableProperty().bind(busy.or(readOnly).or(hasGame.not()).or(resultChoice.valueProperty().isNull()));
        save.getStyleClass().add("primary-button");
        save.setOnAction(event -> saveResult());
        selectedGame.setId("selected-game");
        selectedGame.setWrapText(true);
        HBox.setHgrow(selectedGame, Priority.ALWAYS);
        Label resultLabel = new Label("Result");
        resultLabel.setLabelFor(resultChoice);
        HBox scoreRow = new HBox(12, selectedGame, resultLabel, resultChoice, save);
        scoreRow.setAlignment(Pos.CENTER_LEFT);
        draftStatus.setId("game-draft-status");
        draftStatus.getStyleClass().add("muted-text");
        resultChoice.valueProperty().addListener((observable, previous, selected) -> updateDraftStatus());
        VBox box = new VBox(12, roundRobinControls, swissControls, scoreRow, draftStatus, buildPgnEditor());
        box.getStyleClass().add("registration-card");
        setShown(roundRobinControls, false);
        setShown(swissControls, false);
        return box;
    }

    /**
     * Builds the optional notation editor. Loading, clearing and using a PGN
     * result update the form without saving the game.
     *
     * @return the initially collapsed PGN pane
     */
    private TitledPane buildPgnEditor() {
        pgn.setId("match-pgn");
        pgn.setPromptText("Paste one game's PGN here, for example:\n[Result \"1-0\"]\n\n1. e4 e5 2. Nf3 Nc6 1-0");
        pgn.setPrefRowCount(5);
        pgn.setWrapText(true);
        pgn.getStyleClass().add("pgn-editor");
        pgn.disableProperty().bind(hasGame.not());
        var readOnly = new SimpleBooleanProperty(!session.isAdmin());
        pgn.editableProperty().bind(busy.not().and(readOnly.not()).and(hasGame));
        pgn.textProperty().addListener((observable, previous, text) -> updateDraftStatus());
        Button importPgn = new Button("Load PGN file");
        importPgn.setId("import-pgn");
        importPgn.disableProperty().bind(busy.or(readOnly).or(hasGame.not()));
        importPgn.setOnAction(event -> importPgn());
        Button useResult = new Button("Use PGN result");
        useResult.setId("use-pgn-result");
        useResult.disableProperty().bind(busy.or(readOnly).or(editableMatch.not()));
        useResult.setOnAction(event -> {
            if (!session.isAdmin() || !editableMatch.get() || busy.get()) return;
            String text = pgn.getText();
            run(() -> PgnGame.parse(text), game -> {
                if (game.result() == null) {
                    message("This PGN does not declare a completed result. Choose White wins, Black wins, or Draw.", true);
                } else {
                    resultChoice.setValue(game.result());
                    message("PGN result selected. Select Save game to store the result and moves.", false);
                }
            });
        });
        Button clear = new Button("Clear moves");
        clear.setId("clear-pgn");
        clear.disableProperty().bind(busy.or(readOnly).or(hasGame.not()));
        clear.setOnAction(event -> pgn.clear());
        pgnStatus.setId("pgn-status");
        pgnStatus.setWrapText(true);
        pgnStatus.getStyleClass().add("muted-text");
        Label help = new Label("Paste or load a single game ending in 1-0, 0-1, 1/2-1/2, or *. A declared result must match the result above.");
        help.setWrapText(true);
        help.getStyleClass().add("muted-text");
        VBox body = new VBox(10, new HBox(10, importPgn, useResult, clear), pgn, pgnStatus, help);
        body.getStyleClass().add("tournament-setup");
        TitledPane pane = new TitledPane("Recorded moves (PGN) · optional", body);
        pane.setId("pgn-pane");
        pane.setAnimated(false);
        pane.setExpanded(false);
        return pane;
    }

    /**
     * Prompts for a UTF-8 file and validates a single game with {@link PgnGame}
     * in the background. Only a successful import replaces the current editor text.
     */
    private void importPgn() {
        if (!session.isAdmin() || !hasGame.get() || busy.get()) return;
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Load PGN for the selected game");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PGN files", "*.pgn"));
        File file = chooser.showOpenDialog(root.getScene().getWindow());
        if (file == null) return;
        run(() -> {
            try {
                if (Files.size(file.toPath()) > PgnGame.MAX_LENGTH * 4L) {
                    throw new IllegalArgumentException("The PGN file is too large. Load one game at a time.");
                }
                return PgnGame.parse(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            } catch (java.io.IOException exception) {
                throw new IllegalArgumentException("Could not read the PGN file. Choose a UTF-8 .pgn file you can open.", exception);
            }
        }, game -> {
            pgn.setText(game.text());
            message("PGN loaded for the selected game. Review the result, then select Save game.", false);
        });
    }

    /**
     * Wires pairing selection to the editor and builds the shared-rank scoreboard.
     *
     * @return the games and standings tables with scoring guidance
     */
    private GridPane buildTables() {
        matches.setId("tournament-matches");
        matches.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        matches.getColumns().add(column("Rd", m -> m.roundNumber() == 0 ? "—" : "" + m.roundNumber(), 40));
        matches.getColumns().add(column("White", TournamentMatch::whiteUsername, 145));
        matches.getColumns().add(column("Black", m -> m.blackUsername() == null ? "Bye" : m.blackUsername(), 145));
        matches.getColumns().add(column("Result", m -> m.result() == null ? "Unplayed" : m.result().toString(), 85));
        matches.getColumns().add(column("Moves", m -> m.pgn().isEmpty() ? "—" : "PGN", 55));
        matches.setPlaceholder(new Label("No games yet."));
        matches.getSelectionModel().selectedItemProperty().addListener((value, old, selected) -> {
            if (!updating) selectMatch(selected);
        });
        matches.disableProperty().bind(busy);

        standings.setId("tournament-standings");
        standings.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        standings.getColumns().add(numberColumn("Rank", s -> snapshot == null ? 0 : 1 + (int) snapshot.standings()
                .stream().filter(other -> other.scoreHalfPoints() > s.scoreHalfPoints()).count(), 45));
        standings.getColumns().add(column("Player", s -> s.fullName() + " (@" + s.username() + ")", 195));
        TableColumn<Standing, Number> pointsColumn = new TableColumn<>("Points");
        pointsColumn.setCellValueFactory(cell -> new ReadOnlyDoubleWrapper(cell.getValue().scoreHalfPoints() / 2.0));
        pointsColumn.setPrefWidth(62);
        standings.getColumns().add(pointsColumn);
        standings.getColumns().add(numberColumn("P", Standing::played, 35));
        standings.getColumns().add(numberColumn("W", Standing::wins, 35));
        standings.getColumns().add(numberColumn("D", Standing::draws, 35));
        standings.getColumns().add(numberColumn("L", Standing::losses, 35));
        standings.getColumns().add(numberColumn("Byes", Standing::byes, 48));
        standings.setPlaceholder(new Label("Start a tournament to see standings."));
        Label gamesTitle = new Label("Games · select any row to view or correct a result");
        gamesTitle.setWrapText(true);
        Label standingsTitle = new Label("Scoreboard · equal points share a rank");
        standingsTitle.setWrapText(true);
        gamesTitle.getStyleClass().add("section-title");
        standingsTitle.getStyleClass().add("section-title");
        matches.setPrefHeight(270);
        standings.setPrefHeight(270);
        VBox gamesBox = new VBox(10, gamesTitle, matches);
        Label legend = new Label("P played · W wins · D draws · L losses · Byes count toward points only");
        legend.setWrapText(true);
        legend.getStyleClass().add("muted-text");
        VBox standingsBox = new VBox(10, standingsTitle, standings, legend);
        GridPane grid = new GridPane();
        grid.setHgap(16);
        for (double width : new double[]{46, 54}) {
            ColumnConstraints column = new ColumnConstraints();
            column.setPercentWidth(width);
            grid.getColumnConstraints().add(column);
        }
        grid.add(gamesBox, 0, 0);
        grid.add(standingsBox, 1, 0);
        return grid;
    }

    /**
     * Creates a numerically sortable column for a whole-number standing statistic.
     *
     * @param title column heading
     * @param value function extracting the statistic from a standing
     * @param width preferred width in pixels
     * @return read-only numeric column
     */
    private TableColumn<Standing, Number> numberColumn(String title, java.util.function.ToIntFunction<Standing> value, double width) {
        TableColumn<Standing, Number> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyIntegerWrapper(value.applyAsInt(cell.getValue())));
        column.setPrefWidth(width);
        column.setMinWidth(30);
        return column;
    }

    /**
     * Creates a table column with formatted text.
     *
     * @param <T> table row type
     * @param title column heading
     * @param value function formatting a row for the cell
     * @param width preferred width in pixels
     * @return read-only text column
     */
    private <T> TableColumn<T, String> column(String title, Function<T, String> value, double width) {
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        column.setPrefWidth(width);
        return column;
    }

    /**
     * Reloads registration counts and saved tournaments in the background.
     * Keeps the selected tournament when possible, otherwise opens the first saved
     * event or expands setup. Requests during an operation are ignored.
     * Call this method on the JavaFX application thread.
     */
    public void refresh() {
        if (busy.get()) return;
        Long selectedId = tournamentChoice.getValue() == null ? null : tournamentChoice.getValue().id();
        run(() -> {
            int count = players.findAll().size();
            List<Tournament> saved = tournaments.findAll();
            Tournament selected = saved.stream().filter(t -> selectedId != null && t.id() == selectedId)
                    .findFirst().orElse(saved.isEmpty() ? null : saved.get(0));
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

    /**
     * Checks the event name and requests creation with the selected format and
     * current roster. On success the new event becomes active and the name is cleared.
     */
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

    /**
     * Replaces the displayed tournament, games and scores from one repository result.
     * Preserves the previous draft and reselects the same game by ID when possible.
     * For Swiss events the fallback selection is the first unscored game.
     *
     * @param result complete tournament state returned by a successful operation
     */
    private void showSnapshot(TournamentSnapshot result) {
        rememberDraft();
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
        else tournamentChoice.getItems().add(0, tournament);
        tournamentChoice.setValue(tournament);
        String chosenPlayer = playerChoice.getValue();
        playerChoice.getItems().setAll(result.standings().stream().map(Standing::username).sorted().toList());
        playerChoice.setValue(canonicalPlayer(chosenPlayer));
        if (playerChoice.getValue() == null && !playerChoice.getItems().isEmpty()) {
            playerChoice.setValue(playerChoice.getItems().get(0));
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
                .findFirst().orElse(null);
        if (selected == null && swiss) selected = result.matches().stream().filter(m -> m.result() == null).findFirst().orElse(null);
        matches.getSelectionModel().select(selected);
        selectMatch(selected);
    }

    /**
     * Rebuilds the opposing player list from unscored, two-player pairings in
     * the active tournament and clears the previous opponent selection.
     */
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

    /**
     * Resolves user input against the frozen tournament roster using the
     * registration rule for case and surrounding whitespace.
     *
     * @param text typed or selected username, possibly {@code null}
     * @return recorded spelling of the username, or {@code null} if no player matches
     */
    private String canonicalPlayer(String text) {
        if (text == null || snapshot == null) return null;
        String key = text.strip().toLowerCase(Locale.ROOT);
        return snapshot.standings().stream().map(Standing::username)
                .filter(u -> u.toLowerCase(Locale.ROOT).equals(key)).findFirst().orElse(null);
    }

    /**
     * Checks whether the specified players form a pairing in either color order.
     *
     * @param m pairing to inspect
     * @param player first canonical username, possibly {@code null}
     * @param opponent second canonical username, possibly {@code null}
     * @return true for a two-player game between the supplied usernames
     */
    private boolean involves(TournamentMatch m, String player, String opponent) {
        if (player == null || opponent == null || m.blackUsername() == null) return false;
        return (m.whiteUsername().equals(player) && m.blackUsername().equals(opponent))
                || (m.whiteUsername().equals(opponent) && m.blackUsername().equals(player));
    }

    /**
     * Stashes the previous editor state and loads the selected game or bye.
     * For a locked Swiss round, only draft notation is restored. The saved outcome
     * takes precedence over any earlier draft.
     *
     * @param match pairing to display, or {@code null} to clear the editor
     */
    private void selectMatch(TournamentMatch match) {
        rememberDraft();
        editingGame = match;
        boolean editable = match != null && match.blackUsername() != null && snapshot != null
                && (snapshot.tournament().format() == TournamentFormat.ROUND_ROBIN
                || match.roundNumber() == snapshot.tournament().currentRound());
        editableMatch.set(editable);
        hasGame.set(match != null && match.blackUsername() != null);
        GameDraft draft = hasGame.get() ? drafts.get(match.id()) : null;
        resultChoice.setValue(hasGame.get() ? (editable && draft != null ? draft.result() : match.result()) : null);
        pgn.setText(hasGame.get() ? (draft == null ? match.pgn() : draft.pgn()) : "");
        pgnStatus.setText(!hasGame.get() ? "Select a game to view or enter recorded moves."
                : editable ? "Moves are optional. A result alone is enough to update the scoreboard."
                : "The earlier Swiss result is locked. You can still save recorded moves without changing it.");
        selectedGame.setText(match == null ? "Select a game to record its result."
                : match.blackUsername() == null ? match.whiteUsername() + " receives a bye (1 point)."
                : "White: " + match.whiteUsername() + "   ·   Black: " + match.blackUsername()
                + (editable ? "" : " · Earlier Swiss round; result is locked."));
        updateDraftStatus();
    }

    /**
     * Caches changes to the current two-player game before switching rows.
     * Removes any prior draft when the form matches the saved values again.
     */
    private void rememberDraft() {
        if (editingGame == null || editingGame.blackUsername() == null) return;
        if (resultChoice.getValue() != editingGame.result() || !pgn.getText().equals(editingGame.pgn())) {
            drafts.put(editingGame.id(), new GameDraft(resultChoice.getValue(), pgn.getText()));
        } else drafts.remove(editingGame.id());
    }

    /**
     * Shows the unsaved-changes warning only while a real game's outcome
     * or PGN differs from its persisted record.
     */
    private void updateDraftStatus() {
        boolean dirty = editingGame != null && editingGame.blackUsername() != null
                && (resultChoice.getValue() != editingGame.result() || !pgn.getText().equals(editingGame.pgn()));
        draftStatus.setText(dirty ? "Unsaved changes · select Save game to keep them." : "");
        draftStatus.setVisible(dirty);
        draftStatus.setManaged(dirty);
    }

    /**
     * Sends the selected game's outcome and notation to
     * {@link TournamentRepository#saveGame(long, MatchResult, String)} together.
     * Clears the draft and refreshes scores only after the write succeeds.
     */
    private void saveResult() {
        if (!session.isAdmin() || busy.get() || !hasGame.get() || resultChoice.getValue() == null) return;
        TournamentMatch selected = matches.getSelectionModel().getSelectedItem();
        if (selected == null) return;
        MatchResult result = resultChoice.getValue();
        String recordedPgn = pgn.getText();
        run(() -> tournaments.saveGame(selected.id(), result, recordedPgn), saved -> {
            drafts.remove(selected.id());
            editingGame = null;
            showSnapshot(saved);
            message("Game saved. The scoreboard has been updated.", false);
        });
    }

    /**
     * Executes one operation on a daemon worker and restores the controls on
     * the JavaFX application thread. A failure displays a validation or storage
     * message without invoking the success handler.
     *
     * @param <T> type of the successful result
     * @param operation background work using values captured from the form
     * @param success handler invoked with the result on the JavaFX application thread
     */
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

    /**
     * Toggles both visibility and participation in layout.
     *
     * @param node section to show or hide
     * @param shown whether the section should occupy space in its parent
     */
    private void setShown(Region node, boolean shown) {
        node.setVisible(shown);
        node.setManaged(shown);
    }

    /**
     * Updates the feedback between game entry and the score tables.
     *
     * @param text feedback to show, or an empty string to clear it
     * @param error whether to apply the error style
     */
    private void message(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().removeAll("error-message", "success-message");
        status.getStyleClass().add(error ? "error-message" : "success-message");
    }

    /**
     * Returns the root node for embedding this view in the dashboard.
     *
     * @return the existing view hierarchy
     */
    public Parent getRoot() { return root; }

    /**
     * Carries the data needed to refresh the setup controls and active event together.
     *
     * @param playerCount number of players currently registered
     * @param saved saved tournaments in repository order
     * @param selected snapshot to display, or {@code null} if no tournament exists
     */
    private record Overview(int playerCount, List<Tournament> saved, TournamentSnapshot selected) { }
    /**
     * Captures the unsaved contents of one game's editor.
     *
     * @param result selected outcome, or {@code null} before a result is chosen
     * @param pgn current notation text, which may be empty or incomplete
     */
    private record GameDraft(MatchResult result, String pgn) { }
}
