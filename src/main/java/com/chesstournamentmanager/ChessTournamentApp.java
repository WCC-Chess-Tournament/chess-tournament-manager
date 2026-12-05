package com.chesstournamentmanager;



import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;

import java.nio.file.Path;

public class ChessTournamentApp extends Application {

    private Stage primaryStage;
    private final PlayerRepository playerRepository = new PlayerRepository(
            Path.of("data", "chess-tournament.db"));
    private final TournamentRepository tournamentRepository = new TournamentRepository(
            Path.of("data", "chess-tournament.db"));

    @Override
    public void start(Stage stage) {
        this.primaryStage = stage;
        primaryStage.setTitle("Chess Tournament Manager & Analysis Suite");
        showLoginView();
        primaryStage.show();
    }

    public void showLoginView() {
        LoginView loginView = new LoginView(this::onLoginSuccess);
        Scene scene = new Scene(loginView.getRoot(), 420, 300);
        primaryStage.setScene(scene);
    }

    public void showDashboardView(SessionContext session) {
        DashboardView dashboardView = new DashboardView(
                session, this::showLoginView, playerRepository, tournamentRepository);
        Scene scene = new Scene(dashboardView.getRoot(), 1024, 680);
        primaryStage.setScene(scene);
    }

    private void onLoginSuccess(SessionContext session) {
        showDashboardView(session);
    }

    public static void main(String[] args) {
        launch(args);
    }
}
