package com.chesstournamentmanager;



import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.nio.file.Path;

/**
 * JavaFX entry point that switches a single window between login and the dashboard.
 * Repositories share the working directory's {@code data/chess-tournament.db} file
 * across sessions. Signing out replaces the scene and keeps saved tournament data.
 */
public class ChessTournamentApp extends Application {

    /** Window supplied by JavaFX when the application starts. */
    private Stage primaryStage;
    /** Roster shared by registration, tournament setup and player profiles. */
    private final PlayerRepository playerRepository = new PlayerRepository(
            Path.of("data", "chess-tournament.db"));
    /** Store for saved tournaments, pairings, results and optional notation. */
    private final TournamentRepository tournamentRepository = new TournamentRepository(
            Path.of("data", "chess-tournament.db"));

    /** Creates the repository handles before JavaFX supplies the primary stage. */
    public ChessTournamentApp() { }

    /**
     * Installs the initial login scene and displays the primary window.
     *
     * @param stage primary window created by the JavaFX runtime
     */
    @Override
    public void start(Stage stage) {
        this.primaryStage = stage;
        primaryStage.setTitle("Chess Tournament Manager & Analysis Suite");
        showLoginView();
        primaryStage.show();
    }

    /** Opens a fresh login form on startup or after the user signs out. */
    public void showLoginView() {
        LoginView loginView = new LoginView(this::onLoginSuccess);
        Scene scene = new Scene(loginView.getRoot(), 420, 300);
        primaryStage.setScene(scene);
    }

    /**
     * Opens the dashboard with the screens appropriate to the selected role.
     *
     * @param session display identity and development role for this login
     */
    public void showDashboardView(SessionContext session) {
        DashboardView dashboardView = new DashboardView(
                session, this::showLoginView, playerRepository, tournamentRepository);
        Scene scene = new Scene(dashboardView.getRoot(), 1024, 680);
        primaryStage.setScene(scene);
    }

    /**
     * Handles the login form's callback on the JavaFX application thread.
     *
     * @param session context created after the form accepts the supplied values
     */
    private void onLoginSuccess(SessionContext session) {
        showDashboardView(session);
    }

    /**
     * Starts the JavaFX runtime and launches the tournament manager.
     *
     * @param args command-line arguments passed through to JavaFX
     */
    public static void main(String[] args) {
        launch(args);
    }
}
