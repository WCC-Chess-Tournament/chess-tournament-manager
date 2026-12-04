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

public class PlayerRepository {
    private final Path databasePath;

    public PlayerRepository(Path databasePath) {
        this.databasePath = Objects.requireNonNull(databasePath, "databasePath")
                .toAbsolutePath().normalize();
    }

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

    private static String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " is required.");
        }
        return value.strip();
    }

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
