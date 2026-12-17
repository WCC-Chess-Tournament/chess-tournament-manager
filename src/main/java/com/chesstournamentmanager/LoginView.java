package com.chesstournamentmanager;




import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;

import java.util.function.Consumer;

/**
 * Collects a username, password and development role for a prototype session.
 * The form checks that values are present. It does not verify credentials against
 * the roster or persist the password.
 */
public class LoginView {

    /** Login form and validation message shown before the dashboard opens. */
    private final VBox root;

    /**
     * Creates a login form with the administrator role initially selected.
     *
     * @param onAuthenticated receives a {@link SessionContext} on the JavaFX application thread
     *     after submission of a nonempty password and a nonempty trimmed username
     */
    public LoginView(Consumer<SessionContext> onAuthenticated) {
        Label titleLabel = new Label("Tournament Login");
        titleLabel.setStyle("-fx-font-size: 20px; -fx-font-weight: bold;");

        TextField usernameField = new TextField();
        usernameField.setPromptText("Username");

        PasswordField passwordField = new PasswordField();
        passwordField.setPromptText("Password");

        // Temporary role selector for UI prototyping before SQLite auth is wired up
        ComboBox<UserRole> devRoleBox = new ComboBox<>();
        devRoleBox.getItems().addAll(UserRole.ADMIN, UserRole.PLAYER);
        devRoleBox.setValue(UserRole.ADMIN);

        Label statusLabel = new Label();
        statusLabel.setStyle("-fx-text-fill: #b00020;");

        Button loginButton = new Button("Login");
        loginButton.setMaxWidth(Double.MAX_VALUE);
        loginButton.setOnAction(e -> {
            String username = usernameField.getText().trim();
            String password = passwordField.getText();

            if (username.isEmpty() || password.isEmpty()) {
                statusLabel.setText("Please enter both username and password.");
                return;
            }

            // TODO: Replace with SQLite UserDao.authenticate(username, password)
            UserRole role = devRoleBox.getValue();
            onAuthenticated.accept(new SessionContext(username, username, role));
        });

        GridPane form = new GridPane();
        form.setHgap(10);
        form.setVgap(10);
        form.setAlignment(Pos.CENTER);
        form.add(new Label("Username:"), 0, 0);
        form.add(usernameField, 1, 0);
        form.add(new Label("Password:"), 0, 1);
        form.add(passwordField, 1, 1);
        form.add(new Label("Dev Role:"), 0, 2);
        form.add(devRoleBox, 1, 2);

        root = new VBox(14, titleLabel, form, loginButton, statusLabel);
        root.setPadding(new Insets(24));
        root.setAlignment(Pos.CENTER);
    }

    /**
     * Returns the form to display in the login scene.
     *
     * @return the existing login layout
     */
    public Parent getRoot() {
        return root;
    }
}