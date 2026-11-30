package com.chesstournamentmanager;



import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

import java.io.File;

public class DashboardView {

    private final BorderPane root;
    private final SessionContext session;
    private final Runnable onLogout;

    public DashboardView(SessionContext session, Runnable onLogout) {
        this.session = session;
        this.onLogout = onLogout;
        this.root = new BorderPane();

        root.setTop(buildTopBar());
        root.setCenter(buildTabPane());
    }

    private HBox buildTopBar() {
        Label userInfo = new Label(
                "Logged in: " + session.getFullName() + " [" + session.getRole() + "]"
        );
        userInfo.setStyle("-fx-font-weight: bold;");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button logoutButton = new Button("Logout");
        logoutButton.setOnAction(e -> onLogout.run());

        HBox topBar = new HBox(12, userInfo, spacer, logoutButton);
        topBar.setPadding(new Insets(10, 16, 10, 16));
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.setStyle("-fx-background-color: #f0f2f5; -fx-border-color: #d9dde3; -fx-border-width: 0 0 1 0;");
        return topBar;
    }

    private TabPane buildTabPane() {
        TabPane tabPane = new TabPane();
        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        Tab rosterTab = new Tab("Roster Management", buildRosterTab());
        Tab controlTab = new Tab("Tournament Control", buildTournamentControlTab());
        Tab analysisTab = new Tab("Game Review & Analysis", buildAnalysisTab());
        Tab exportTab = new Tab("PGN Exporter", buildExportTab());

        tabPane.getTabs().addAll(rosterTab, controlTab, analysisTab, exportTab);
        return tabPane;
    }

    private VBox buildRosterTab() {
        TextField nameField = new TextField();
        nameField.setPromptText("Player Full Name");

        TextField ratingField = new TextField();
        ratingField.setPromptText("Initial Elo (e.g., 1500)");
        ratingField.setPrefWidth(150);

        Button addButton = new Button("Add Player");
        Button importCsvButton = new Button("Import CSV");

        // Restrict roster mutations to ADMINs
        boolean isAdmin = session.isAdmin();
        nameField.setDisable(!isAdmin);
        ratingField.setDisable(!isAdmin);
        addButton.setDisable(!isAdmin);
        importCsvButton.setDisable(!isAdmin);

        HBox controls = new HBox(10, nameField, ratingField, addButton, importCsvButton);
        controls.setAlignment(Pos.CENTER_LEFT);

        TableView<String> rosterTable = new TableView<>();
        rosterTable.setPlaceholder(new Label("No players loaded yet. Connect PlayerDao to populate."));
        VBox.setVgrow(rosterTable, Priority.ALWAYS);

        addButton.setOnAction(e -> {
            // TODO: Validate inputs, call PlayerDao.insert(...), and refresh rosterTable
            nameField.clear();
            ratingField.clear();
        });

        importCsvButton.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle("Import Players CSV");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV Files", "*.csv"));
            File file = chooser.showOpenDialog(root.getScene().getWindow());
            if (file != null) {
                // TODO: Parse CSV and batch-insert players
            }
        });

        VBox box = new VBox(12, controls, rosterTable);
        box.setPadding(new Insets(16));
        return box;
    }

    private VBox buildTournamentControlTab() {
        ComboBox<String> formatBox = new ComboBox<>();
        formatBox.getItems().addAll("Swiss", "Round-Robin");
        formatBox.setValue("Swiss");

        Button generatePairingsBtn = new Button("Generate Round Pairings");

        ComboBox<String> resultBox = new ComboBox<>();
        resultBox.getItems().addAll("1-0", "0-1", "1/2-1/2");
        resultBox.setValue("1-0");

        Button saveResultBtn = new Button("Save Result");

        boolean isAdmin = session.isAdmin();
        formatBox.setDisable(!isAdmin);
        generatePairingsBtn.setDisable(!isAdmin);
        resultBox.setDisable(!isAdmin);
        saveResultBtn.setDisable(!isAdmin);

        HBox topControls = new HBox(10, new Label("Format:"), formatBox, generatePairingsBtn);
        topControls.setAlignment(Pos.CENTER_LEFT);

        HBox scoreControls = new HBox(10, new Label("Match Result:"), resultBox, saveResultBtn);
        scoreControls.setAlignment(Pos.CENTER_LEFT);

        TableView<String> pairingsTable = new TableView<>();
        pairingsTable.setPlaceholder(new Label("Pairings and standings will appear here."));
        VBox.setVgrow(pairingsTable, Priority.ALWAYS);

        generatePairingsBtn.setOnAction(e -> {
            // TODO: Run Swiss or Round-Robin pairing service and save matches
        });

        saveResultBtn.setOnAction(e -> {
            // TODO: Persist selected match result ("1-0", "0-1", "1/2-1/2") and recompute standings
        });

        VBox box = new VBox(12, topControls, scoreControls, pairingsTable);
        box.setPadding(new Insets(16));
        return box;
    }

    private VBox buildAnalysisTab() {
        ListView<String> matchList = new ListView<>();
        Button analyzeButton = new Button("Run Post-Event Analysis");
        ProgressBar progressBar = new ProgressBar(0);
        progressBar.setPrefWidth(260);

        Label analysisSummary = new Label("Select a completed match to run Stockfish UCI analysis.");

        analyzeButton.setOnAction(e -> {
            // TODO: Launch a javafx.concurrent.Task running Stockfish via ProcessBuilder
            // and bind progressBar.progressProperty() to the task
            progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
            analysisSummary.setText("Queued Stockfish analysis task...");
        });

        HBox actionRow = new HBox(12, analyzeButton, progressBar);
        actionRow.setAlignment(Pos.CENTER_LEFT);

        VBox box = new VBox(12, new Label("Completed Matches:"), matchList, actionRow, analysisSummary);
        box.setPadding(new Insets(16));
        return box;
    }

    private VBox buildExportTab() {
        ListView<String> exportableMatches = new ListView<>();
        Button exportButton = new Button("Export PGN File");
        Label exportStatus = new Label();

        exportButton.setOnAction(e -> {
            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Save Match PGN");
            fileChooser.setInitialFileName("match.pgn");
            fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PGN Files", "*.pgn"));
            File target = fileChooser.showSaveDialog(root.getScene().getWindow());
            if (target != null) {
                // TODO: Format PGN headers, moves, and engine annotations from SQLite and write to target
                exportStatus.setText("Ready to write PGN to: " + target.getAbsolutePath());
            }
        });

        VBox box = new VBox(12, new Label("Select Match to Export:"), exportableMatches, exportButton, exportStatus);
        box.setPadding(new Insets(16));
        return box;
    }

    public Parent getRoot() {
        return root;
    }
}