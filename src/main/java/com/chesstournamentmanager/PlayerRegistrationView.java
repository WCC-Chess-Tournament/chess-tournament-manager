package com.chesstournamentmanager;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/** Registers roster players; this does not create login accounts. */
public class PlayerRegistrationView {
    private final VBox root = new VBox(20);
    private final SessionContext session;
    private final PlayerRepository repository;
    private final ObservableList<Player> players = FXCollections.observableArrayList();
    private final TableView<Player> table = new TableView<>(players);
    private final TextField nameField = new TextField();
    private final TextField usernameField = new TextField();
    private final Button registerButton = new Button("Register player");
    private final Button refreshButton = new Button("Refresh");
    private final Label status = new Label();
    private final Label count = new Label("0 players");
    private final Label emptyRoster = new Label("Loading players...");
    private final SimpleBooleanProperty busy = new SimpleBooleanProperty(false);
    private final SimpleBooleanProperty loaded = new SimpleBooleanProperty(false);

    public PlayerRegistrationView(SessionContext session, PlayerRepository repository) {
        this.session = session;
        this.repository = repository;
        root.getStyleClass().add("registration-screen");
        root.getStylesheets().add(Objects.requireNonNull(getClass().getResource("player-registration.css")).toExternalForm());

        Label title = new Label("Player registration");
        title.getStyleClass().add("screen-title");
        Label subtitle = new Label("Build your roster. Each player needs a name and a unique username.");
        subtitle.getStyleClass().add("muted-text");
        subtitle.setWrapText(true);
        root.getChildren().addAll(new VBox(6, title, subtitle), buildForm(), buildRoster());
        reload();
    }

    private VBox buildForm() {
        nameField.setId("player-name");
        nameField.setPromptText("e.g. Jordan Lee");
        usernameField.setId("player-username");
        usernameField.setPromptText("e.g. jordanlee");
        registerButton.setId("register-player");
        registerButton.getStyleClass().add("primary-button");
        registerButton.setMaxWidth(Double.MAX_VALUE);
        registerButton.setDefaultButton(true);
        SimpleBooleanProperty readOnly = new SimpleBooleanProperty(!session.isAdmin());
        registerButton.disableProperty().bind(busy.or(loaded.not()).or(readOnly));
        nameField.disableProperty().bind(busy.or(readOnly));
        usernameField.disableProperty().bind(busy.or(readOnly));
        nameField.setOnAction(event -> usernameField.requestFocus());
        usernameField.setOnAction(event -> registerButton.fire());
        registerButton.setOnAction(event -> register());

        Label nameLabel = new Label("Full name");
        nameLabel.setLabelFor(nameField);
        Label usernameLabel = new Label("Username");
        usernameLabel.setLabelFor(usernameField);
        GridPane fields = new GridPane();
        fields.setHgap(16);
        fields.setVgap(8);
        for (double width : new double[]{40, 38, 22}) {
            ColumnConstraints column = new ColumnConstraints();
            column.setPercentWidth(width);
            fields.getColumnConstraints().add(column);
        }
        fields.add(nameLabel, 0, 0);
        fields.add(usernameLabel, 1, 0);
        fields.add(nameField, 0, 1);
        fields.add(usernameField, 1, 1);
        fields.add(registerButton, 2, 1);

        Label help = new Label(session.isAdmin()
                ? "Both fields are required. Usernames ignore capitalization and surrounding spaces."
                : "You can view registered players. Only administrators can register a player.");
        help.getStyleClass().add("muted-text");
        help.setWrapText(true);
        status.setId("registration-status");
        status.setWrapText(true);
        status.setMinHeight(22);
        VBox form = new VBox(12, fields, help, status);
        form.getStyleClass().add("registration-card");
        return form;
    }

    private VBox buildRoster() {
        Label rosterTitle = new Label("Registered players");
        rosterTitle.getStyleClass().add("section-title");
        count.setId("player-count");
        count.getStyleClass().add("count-badge");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        refreshButton.setId("refresh-players");
        refreshButton.disableProperty().bind(busy);
        refreshButton.setOnAction(event -> reload());
        HBox heading = new HBox(12, rosterTitle, count, spacer, refreshButton);
        heading.setAlignment(Pos.CENTER_LEFT);

        TableColumn<Player, String> nameColumn = new TableColumn<>("Full name");
        nameColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().fullName()));
        TableColumn<Player, String> usernameColumn = new TableColumn<>("Username");
        usernameColumn.setCellValueFactory(cell -> new ReadOnlyStringWrapper(cell.getValue().username()));
        table.getColumns().add(nameColumn);
        table.getColumns().add(usernameColumn);
        table.setId("player-table");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(emptyRoster);
        table.setMinHeight(140);
        VBox.setVgrow(table, Priority.ALWAYS);
        VBox roster = new VBox(12, heading, table);
        VBox.setVgrow(roster, Priority.ALWAYS);
        return roster;
    }

    private void reload() {
        if (busy.get()) {
            return;
        }
        message("Loading players...", false);
        runInBackground(repository::findAll, result -> {
            players.setAll(result);
            table.sort();
            updateCount();
            loaded.set(true);
            emptyRoster.setText("No players registered yet.");
            message("", false);
        }, failure -> {
            emptyRoster.setText("Players could not be loaded. Select Refresh to try again.");
            message("Could not load the roster. Check access to the data folder, then select Refresh.", true);
        });
    }

    private void register() {
        if (!session.isAdmin() || busy.get() || !loaded.get()) {
            return;
        }
        if (nameField.getText().isBlank()) {
            message("Enter the player's full name.", true);
            nameField.requestFocus();
            return;
        }
        if (usernameField.getText().isBlank()) {
            message("Enter a username for this player.", true);
            usernameField.requestFocus();
            return;
        }
        String name = nameField.getText();
        String username = usernameField.getText();
        message("Registering player...", false);
        runInBackground(() -> repository.register(name, username), player -> {
            players.add(player);
            table.sort();
            table.getSelectionModel().select(player);
            table.scrollTo(player);
            updateCount();
            nameField.clear();
            usernameField.clear();
            message(player.fullName() + " was registered as " + player.username() + ".", false);
            nameField.requestFocus();
        }, failure -> {
            if (failure instanceof DuplicateUsernameException) {
                message("That username is already registered. Choose a different username.", true);
                usernameField.requestFocus();
                usernameField.selectAll();
            } else if (failure instanceof IllegalArgumentException) {
                message(failure.getMessage(), true);
            } else {
                message("The player could not be saved. Your entries are still here; please try again.", true);
            }
        });
    }

    private <T> void runInBackground(Callable<T> operation, Consumer<T> success, Consumer<Throwable> failure) {
        busy.set(true);
        Task<T> task = new Task<>() {
            @Override
            protected T call() throws Exception {
                return operation.call();
            }
        };
        task.setOnSucceeded(event -> {
            busy.set(false);
            success.accept(task.getValue());
        });
        task.setOnFailed(event -> {
            busy.set(false);
            failure.accept(task.getException());
        });
        Thread worker = new Thread(task, "player-registry");
        worker.setDaemon(true);
        worker.start();
    }

    private void updateCount() {
        count.setText(players.size() + (players.size() == 1 ? " player" : " players"));
    }

    private void message(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().removeAll("error-message", "success-message");
        status.getStyleClass().add(error ? "error-message" : "success-message");
    }

    public Parent getRoot() {
        return root;
    }
}
