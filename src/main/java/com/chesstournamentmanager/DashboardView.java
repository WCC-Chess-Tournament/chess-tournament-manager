package com.chesstournamentmanager;



import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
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
    private final PlayerRepository playerRepository;
    private final TournamentRepository tournamentRepository;

    public DashboardView(SessionContext session, Runnable onLogout, PlayerRepository playerRepository,
                         TournamentRepository tournamentRepository) {
        this.session = session;
        this.onLogout = onLogout;
        this.playerRepository = playerRepository;
        this.tournamentRepository = tournamentRepository;
        this.root = new BorderPane();

        root.setTop(buildTopBar());
        TournamentBrowserView browser = new TournamentBrowserView(playerRepository, tournamentRepository);
        root.setCenter(session.isAdmin() ? buildTabPane(browser) : browser.getRoot());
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

    private TabPane buildTabPane(TournamentBrowserView browser) {
        TabPane tabPane = new TabPane();
        tabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        Tab browseTab = new Tab("Tournament views", browser.getRoot());
        browseTab.setOnSelectionChanged(event -> {
            if (browseTab.isSelected()) browser.refresh();
        });
        Tab rosterTab = new Tab("Player Registration",
                new PlayerRegistrationView(session, playerRepository).getRoot());
        TournamentControlView tournamentView = new TournamentControlView(
                session, playerRepository, tournamentRepository);
        Tab controlTab = new Tab("Tournament Control", tournamentView.getRoot());
        controlTab.setOnSelectionChanged(event -> {
            if (controlTab.isSelected()) {
                tournamentView.refresh();
            }
        });
        Tab analysisTab = new Tab("Game Review & Analysis", buildAnalysisTab());
        Tab exportTab = new Tab("PGN Exporter", buildExportTab());

        tabPane.getTabs().addAll(browseTab, rosterTab, controlTab, analysisTab, exportTab);
        return tabPane;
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
