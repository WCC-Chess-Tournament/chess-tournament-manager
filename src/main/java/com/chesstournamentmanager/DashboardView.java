package com.chesstournamentmanager;



import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/**
 * Hosts the browser for all roles and adds tournament management tabs for administrators.
 * The session supplied by {@link LoginView} determines which screens are constructed.
 */
public class DashboardView {

    /** Layout with session controls above the role-specific content. */
    private final BorderPane root;
    /** Session that supplies the displayed identity and role. */
    private final SessionContext session;
    /** Callback that returns control to the login flow. */
    private final Runnable onLogout;
    /** Shared source of registrations for the browser and admin screens. */
    private final PlayerRepository playerRepository;
    /** Shared store for tournament controls, standings and recorded games. */
    private final TournamentRepository tournamentRepository;

    /**
     * Creates the dashboard and starts the initial data loads for its views.
     *
     * @param session current application session
     * @param onLogout action invoked by the logout button
     * @param playerRepository roster used by the tournament screens
     * @param tournamentRepository tournament and result store for the same database
     */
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

    /**
     * Builds the persistent session header.
     *
     * @return the displayed user name, role and logout button
     */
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

    /**
     * Creates the administrator tabs and refreshes the browser, tournament
     * controls and PGN list when their respective tabs become active.
     *
     * @param browser read-only view shared with the player dashboard
     * @return the administrator's non-closable tabs
     */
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
        RecordedGamesView recorded = new RecordedGamesView(playerRepository, tournamentRepository);
        Tab reviewTab = new Tab("Game Review & PGN Export", recorded.getRoot());
        reviewTab.setOnSelectionChanged(event -> {
            if (reviewTab.isSelected()) recorded.refresh();
        });

        tabPane.getTabs().addAll(browseTab, rosterTab, controlTab, reviewTab);
        return tabPane;
    }

    /**
     * Returns the session header and the active role's content.
     *
     * @return the root for the dashboard scene
     */
    public Parent getRoot() {
        return root;
    }
}
