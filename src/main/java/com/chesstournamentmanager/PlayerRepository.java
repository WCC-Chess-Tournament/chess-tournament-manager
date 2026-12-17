package com.chesstournamentmanager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Stores player registrations in SQLite. Each operation opens its own connection.
 * {@link TournamentRepository#start(String, TournamentFormat, int)} copies registrations
 * from the same database when starting an event.
 */
public class PlayerRepository {
    /** Absolute database location shared with the tournament repository. */
    private final Path databasePath;

    /**
     * Resolves the database path now and defers opening the file until the first operation.
     *
     * @param databasePath path of the SQLite database
     * @throws NullPointerException if the path is null
     */
    public PlayerRepository(Path databasePath) {
        this.databasePath = Objects.requireNonNull(databasePath, "databasePath")
                .toAbsolutePath().normalize();
    }

    /**
     * Reads the current registration list in insertion order.
     *
     * @return a new list, empty if no players have registered
     * @throws SQLException if the registration database cannot be initialized or read
     */
    public List<Player> findAll() throws SQLException {
        List<Player> players = new ArrayList<>();
        try (Connection connection = openConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT full_name, username FROM players ORDER BY id");
             ResultSet rows = query.executeQuery()) {
            while (rows.next()) {
                players.add(new Player(rows.getString("full_name"), rows.getString("username")));
            }
        }
        return players;
    }

    /**
     * Registers one player after stripping outer whitespace from both fields.
     * The database enforces uniqueness on the username lowercased with
     * {@link Locale#ROOT}, including when registrations are submitted concurrently.
     *
     * @param fullName name to display in rosters and standings
     * @param username identifier to use for tournament entries
     * @return the stored player with the original capitalization
     * @throws IllegalArgumentException if either field is null or blank
     * @throws DuplicateUsernameException if the normalized identifier is taken
     * @throws SQLException if the database cannot be initialized or updated
     */
    public Player register(String fullName, String username) throws SQLException {
        String cleanedName = requireNonBlank(fullName, "Full name");
        String cleanedUsername = requireNonBlank(username, "Username");
        String usernameKey = cleanedUsername.toLowerCase(Locale.ROOT);

        try (Connection connection = openConnection();
             PreparedStatement insert = connection.prepareStatement("""
                     INSERT INTO players (full_name, username, username_key)
                     VALUES (?, ?, ?)
                     ON CONFLICT (username_key) DO NOTHING
                     """)) {
            insert.setString(1, cleanedName);
            insert.setString(2, cleanedUsername);
            insert.setString(3, usernameKey);
            if (insert.executeUpdate() == 0) {
                throw new DuplicateUsernameException(cleanedUsername);
            }
        }
        return new Player(cleanedName, cleanedUsername);
    }

    /**
     * Validates a required registration field and removes its outer whitespace.
     *
     * @param value submitted text
     * @param fieldName display label to include in the validation message
     * @return the stripped value
     * @throws IllegalArgumentException if the value is null or blank
     */
    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " is required.");
        }
        return value.strip();
    }

    /**
     * Creates the database directory and registration table if necessary.
     *
     * @return an initialized connection that the caller must close
     * @throws SQLException if the directory, database or table cannot be prepared
     */
    private Connection openConnection() throws SQLException {
        try {
            Files.createDirectories(databasePath.getParent());
        } catch (IOException exception) {
            throw new SQLException("Unable to create the player database directory.", exception);
        }

        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS players (
                        id INTEGER PRIMARY KEY,
                        full_name TEXT NOT NULL,
                        username TEXT NOT NULL,
                        username_key TEXT NOT NULL UNIQUE
                    )
                    """);
            return connection;
        } catch (SQLException exception) {
            try {
                connection.close();
            } catch (SQLException closeException) {
                exception.addSuppressed(closeException);
            }
            throw exception;
        }
    }
}
