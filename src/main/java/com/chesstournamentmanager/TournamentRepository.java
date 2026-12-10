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
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Persists frozen rosters, pairings and results in the same database as registrations. */
public class TournamentRepository {
    private final Path databasePath;

    public TournamentRepository(Path databasePath) {
        this.databasePath = Objects.requireNonNull(databasePath, "databasePath").toAbsolutePath().normalize();
    }

    public List<Tournament> findAll() throws SQLException {
        return findAllSnapshots().stream().map(TournamentSnapshot::tournament).toList();
    }

    /** Reads all tournaments and their games in one consistent database transaction. */
    public List<TournamentSnapshot> findAllSnapshots() throws SQLException {
        return transaction(false, connection -> {
            List<Long> ids = new ArrayList<>();
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("SELECT id FROM tournaments ORDER BY id DESC")) {
                while (rows.next()) {
                    ids.add(rows.getLong(1));
                }
            }
            List<TournamentSnapshot> tournaments = new ArrayList<>();
            for (long id : ids) {
                tournaments.add(load(connection, id));
            }
            return List.copyOf(tournaments);
        });
    }

    public TournamentSnapshot load(long tournamentId) throws SQLException {
        return transaction(false, connection -> load(connection, tournamentId));
    }

    public TournamentSnapshot start(String name, TournamentFormat format, int roundLimit) throws SQLException {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Enter a tournament name.");
        }
        if (format == null) {
            throw new IllegalArgumentException("Choose a tournament format.");
        }
        // Ensure the registration schema exists; read its current rows inside the write transaction below.
        new PlayerRepository(databasePath).findAll();
        return transaction(true, connection -> {
            List<Player> roster = new ArrayList<>();
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery(
                         "SELECT full_name, username FROM players ORDER BY username COLLATE NOCASE, username")) {
                while (rows.next()) {
                    roster.add(new Player(rows.getString(1), rows.getString(2)));
                }
            }
            if (roster.size() < 2) {
                throw new IllegalArgumentException("Register at least two players before starting a tournament.");
            }
            int maximumRounds = roster.size() % 2 == 0 ? roster.size() - 1 : roster.size();
            if (format == TournamentFormat.SWISS && (roundLimit < 1 || roundLimit > maximumRounds)) {
                throw new IllegalArgumentException("Choose between 1 and " + maximumRounds + " Swiss rounds.");
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO tournaments (name, format, round_limit, current_round) VALUES (?, ?, ?, 0)")) {
                insert.setString(1, name.strip());
                insert.setString(2, format.name());
                insert.setInt(3, format == TournamentFormat.SWISS ? roundLimit : 0);
                insert.executeUpdate();
            }
            long tournamentId;
            try (Statement statement = connection.createStatement();
                 ResultSet row = statement.executeQuery("SELECT last_insert_rowid()")) {
                row.next();
                tournamentId = row.getLong(1);
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO tournament_entries (tournament_id, username, full_name, seed) VALUES (?, ?, ?, ?)")) {
                for (int i = 0; i < roster.size(); i++) {
                    insert.setLong(1, tournamentId);
                    insert.setString(2, roster.get(i).username());
                    insert.setString(3, roster.get(i).fullName());
                    insert.setInt(4, i);
                    insert.addBatch();
                }
                insert.executeBatch();
            }
            if (format == TournamentFormat.ROUND_ROBIN) {
                for (int i = 0; i < roster.size(); i++) {
                    for (int j = i + 1; j < roster.size(); j++) {
                        Player white = roster.get((i + j) % 2 == 0 ? i : j);
                        Player black = roster.get((i + j) % 2 == 0 ? j : i);
                        insertMatch(connection, tournamentId, 0, white.username(), black.username());
                    }
                }
            } else {
                addSwissRound(connection, load(connection, tournamentId), 1);
            }
            return load(connection, tournamentId);
        });
    }

    public TournamentSnapshot generateNextRound(long tournamentId) throws SQLException {
        return transaction(true, connection -> {
            TournamentSnapshot snapshot = load(connection, tournamentId);
            Tournament tournament = snapshot.tournament();
            if (tournament.format() != TournamentFormat.SWISS) {
                throw new IllegalArgumentException("Round Robin games can be selected in any order; there are no rounds to generate.");
            }
            if (tournament.currentRound() >= tournament.roundLimit()) {
                throw new IllegalArgumentException("All configured Swiss rounds have already been generated.");
            }
            if (snapshot.matches().stream().anyMatch(match -> match.result() == null)) {
                throw new IllegalArgumentException("Record every result in the current round before generating the next round.");
            }
            addSwissRound(connection, snapshot, tournament.currentRound() + 1);
            return load(connection, tournamentId);
        });
    }

    public TournamentSnapshot saveResult(long matchId, MatchResult result) throws SQLException {
        requireGameResult(result);
        return transaction(true, connection -> saveGame(connection, matchId, result, null));
    }

    /** Saves the explicit outcome and optional notation as one atomic change. */
    public TournamentSnapshot saveGame(long matchId, MatchResult result, String pgn) throws SQLException {
        requireGameResult(result);
        PgnGame notation = PgnGame.parse(pgn == null ? "" : pgn);
        requireMatchingResult(result, notation);
        return transaction(true, connection -> saveGame(connection, matchId, result, notation));
    }

    private static void requireGameResult(MatchResult result) {
        if (result == null || result == MatchResult.BYE) {
            throw new IllegalArgumentException("Choose a win or draw result for the selected match.");
        }
    }

    private static void requireMatchingResult(MatchResult result, PgnGame notation) {
        if (notation.result() != null && notation.result() != result) {
            throw new IllegalArgumentException("The PGN result (" + notation.result()
                    + ") does not match the selected result (" + result
                    + "). Correct the PGN or the selected result before saving.");
        }
    }

    // A null notation means the result-only API must preserve the stored PGN.
    private TournamentSnapshot saveGame(Connection connection, long matchId, MatchResult result,
                                        PgnGame submittedNotation) throws SQLException {
        long tournamentId;
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT tournament_id FROM tournament_matches WHERE id = ?")) {
            query.setLong(1, matchId);
            try (ResultSet row = query.executeQuery()) {
                if (!row.next()) {
                    throw new IllegalArgumentException("Select an existing match.");
                }
                tournamentId = row.getLong(1);
            }
        }
        TournamentSnapshot snapshot = load(connection, tournamentId);
        TournamentMatch match = snapshot.matches().stream().filter(item -> item.id() == matchId).findFirst().orElseThrow();
        if (match.blackUsername() == null) {
            throw new IllegalArgumentException("A bye is awarded automatically and cannot be edited.");
        }
        if (snapshot.tournament().format() == TournamentFormat.SWISS
                && match.roundNumber() < snapshot.tournament().currentRound()
                && match.result() != result) {
            throw new IllegalArgumentException("Earlier Swiss rounds are locked after the next round has been generated.");
        }
        PgnGame notation = submittedNotation == null ? PgnGame.parse(match.pgn()) : submittedNotation;
        requireMatchingResult(result, notation);
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE tournament_matches SET result = ?, pgn = ? WHERE id = ?")) {
            update.setString(1, result.name());
            update.setString(2, notation.text());
            update.setLong(3, matchId);
            update.executeUpdate();
        }
        return load(connection, tournamentId);
    }

    private void addSwissRound(Connection connection, TournamentSnapshot snapshot, int round) throws SQLException {
        List<SwissPairingService.Pairing> pairings = SwissPairingService.pair(
                snapshot.standings(), snapshot.matches(), round);
        Set<String> expected = new HashSet<>();
        snapshot.standings().forEach(standing -> expected.add(standing.username()));
        Set<String> paired = new HashSet<>();
        int byes = 0;
        for (SwissPairingService.Pairing pairing : pairings) {
            if (!expected.contains(pairing.whiteUsername()) || !paired.add(pairing.whiteUsername())) {
                throw new IllegalArgumentException("The round does not pair each player exactly once.");
            }
            if (pairing.blackUsername() == null) {
                byes++;
            } else if (!expected.contains(pairing.blackUsername()) || !paired.add(pairing.blackUsername())) {
                throw new IllegalArgumentException("The round does not pair each player exactly once.");
            }
        }
        if (!paired.equals(expected) || byes != expected.size() % 2) {
            throw new IllegalArgumentException("A complete round could not be generated.");
        }
        for (SwissPairingService.Pairing pairing : pairings) {
            insertMatch(connection, snapshot.tournament().id(), round, pairing.whiteUsername(), pairing.blackUsername());
        }
        try (PreparedStatement update = connection.prepareStatement("UPDATE tournaments SET current_round = ? WHERE id = ?")) {
            update.setInt(1, round);
            update.setLong(2, snapshot.tournament().id());
            update.executeUpdate();
        }
    }

    private void insertMatch(Connection connection, long tournamentId, int round,
                             String white, String black) throws SQLException {
        String first = black == null || white.compareTo(black) < 0 ? white : black;
        String second = black == null ? null : (first.equals(white) ? black : white);
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO tournament_matches
                    (tournament_id, round_number, white_username, black_username, result, pair_first, pair_second)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """)) {
            insert.setLong(1, tournamentId);
            insert.setInt(2, round);
            insert.setString(3, white);
            insert.setString(4, black);
            insert.setString(5, black == null ? MatchResult.BYE.name() : null);
            insert.setString(6, first);
            insert.setString(7, second);
            insert.executeUpdate();
        }
    }

    private TournamentSnapshot load(Connection connection, long tournamentId) throws SQLException {
        String name;
        TournamentFormat format;
        int roundLimit;
        int currentRound;
        try (PreparedStatement query = connection.prepareStatement("SELECT * FROM tournaments WHERE id = ?")) {
            query.setLong(1, tournamentId);
            try (ResultSet row = query.executeQuery()) {
                if (!row.next()) {
                    throw new IllegalArgumentException("Select an existing tournament.");
                }
                name = row.getString("name");
                format = TournamentFormat.valueOf(row.getString("format"));
                roundLimit = row.getInt("round_limit");
                currentRound = row.getInt("current_round");
            }
        }
        Map<String, PlayerTotals> totals = new LinkedHashMap<>();
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT username, full_name FROM tournament_entries WHERE tournament_id = ? ORDER BY seed")) {
            query.setLong(1, tournamentId);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    totals.put(rows.getString(1), new PlayerTotals(rows.getString(1), rows.getString(2)));
                }
            }
        }
        List<TournamentMatch> matches = new ArrayList<>();
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT * FROM tournament_matches WHERE tournament_id = ? ORDER BY round_number, id")) {
            query.setLong(1, tournamentId);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    String result = rows.getString("result");
                    TournamentMatch match = new TournamentMatch(rows.getLong("id"), tournamentId,
                            rows.getInt("round_number"), rows.getString("white_username"),
                            rows.getString("black_username"), result == null ? null : MatchResult.valueOf(result),
                            rows.getString("pgn"));
                    matches.add(match);
                    PlayerTotals white = totals.get(match.whiteUsername());
                    if (match.blackUsername() == null) {
                        white.byes++;
                        white.score += 2;
                    } else {
                        PlayerTotals black = totals.get(match.blackUsername());
                        white.whites++;
                        black.blacks++;
                        if (match.result() != null) {
                            white.record(match.result().whiteHalfPoints());
                            black.record(match.result().blackHalfPoints());
                        }
                    }
                }
            }
        }
        List<Standing> standings = totals.values().stream().map(PlayerTotals::standing)
                .sorted(Comparator.comparingInt(Standing::scoreHalfPoints).reversed()
                        .thenComparing(Standing::username, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Standing::username)).toList();
        boolean allScored = !matches.isEmpty() && matches.stream().allMatch(match -> match.result() != null);
        boolean complete = allScored && (format == TournamentFormat.ROUND_ROBIN || currentRound == roundLimit);
        return new TournamentSnapshot(new Tournament(tournamentId, name, format, roundLimit, currentRound,
                complete, totals.size()), standings, matches);
    }

    private Connection openConnection() throws SQLException {
        try {
            Files.createDirectories(databasePath.getParent());
        } catch (IOException exception) {
            throw new SQLException("Unable to create the tournament database directory.", exception);
        }
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA busy_timeout = 5000");
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS tournaments (
                        id INTEGER PRIMARY KEY,
                        name TEXT NOT NULL,
                        format TEXT NOT NULL CHECK (format IN ('ROUND_ROBIN', 'SWISS')),
                        round_limit INTEGER NOT NULL,
                        current_round INTEGER NOT NULL DEFAULT 0
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS tournament_entries (
                        tournament_id INTEGER NOT NULL REFERENCES tournaments(id),
                        username TEXT NOT NULL,
                        full_name TEXT NOT NULL,
                        seed INTEGER NOT NULL,
                        PRIMARY KEY (tournament_id, username)
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS tournament_matches (
                        id INTEGER PRIMARY KEY,
                        tournament_id INTEGER NOT NULL REFERENCES tournaments(id),
                        round_number INTEGER NOT NULL CHECK (round_number >= 0),
                        white_username TEXT NOT NULL,
                        black_username TEXT,
                        result TEXT,
                        pgn TEXT NOT NULL DEFAULT '',
                        pair_first TEXT NOT NULL,
                        pair_second TEXT,
                        UNIQUE (tournament_id, pair_first, pair_second),
                        FOREIGN KEY (tournament_id, white_username) REFERENCES tournament_entries(tournament_id, username),
                        FOREIGN KEY (tournament_id, black_username) REFERENCES tournament_entries(tournament_id, username),
                        CHECK (black_username IS NULL OR white_username <> black_username),
                        CHECK ((black_username IS NULL AND result = 'BYE') OR
                               (black_username IS NOT NULL AND (result IS NULL OR result IN ('WHITE_WIN', 'BLACK_WIN', 'DRAW'))))
                    )
                    """);
            statement.executeUpdate("""
                    CREATE UNIQUE INDEX IF NOT EXISTS one_bye_per_player
                    ON tournament_matches(tournament_id, white_username) WHERE black_username IS NULL
                    """);
            ensurePgnColumn(connection);
            return connection;
        } catch (SQLException exception) {
            try {
                connection.close();
            } catch (SQLException closing) {
                exception.addSuppressed(closing);
            }
            throw exception;
        }
    }

    private void ensurePgnColumn(Connection connection) throws SQLException {
        if (hasPgnColumn(connection)) {
            return;
        }
        // Recheck under the database write lock: another process may have migrated
        // between the first inspection and acquiring this lock.
        try (Statement migration = connection.createStatement()) {
            migration.execute("BEGIN IMMEDIATE");
            try {
                if (!hasPgnColumn(connection)) {
                    migration.executeUpdate("ALTER TABLE tournament_matches ADD COLUMN pgn TEXT NOT NULL DEFAULT ''");
                }
                migration.execute("COMMIT");
            } catch (SQLException exception) {
                try {
                    migration.execute("ROLLBACK");
                } catch (SQLException rollback) {
                    exception.addSuppressed(rollback);
                }
                throw exception;
            }
        }
    }

    private boolean hasPgnColumn(Connection connection) throws SQLException {
        try (Statement query = connection.createStatement();
             ResultSet columns = query.executeQuery("PRAGMA table_info(tournament_matches)")) {
            while (columns.next()) {
                if ("pgn".equals(columns.getString("name"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private <T> T transaction(boolean write, SqlOperation<T> operation) throws SQLException {
        try (Connection connection = openConnection(); Statement transaction = connection.createStatement()) {
            transaction.execute(write ? "BEGIN IMMEDIATE" : "BEGIN");
            try {
                T result = operation.run(connection);
                transaction.execute("COMMIT");
                return result;
            } catch (SQLException | RuntimeException exception) {
                try {
                    transaction.execute("ROLLBACK");
                } catch (SQLException rollback) {
                    exception.addSuppressed(rollback);
                }
                throw exception;
            }
        }
    }

    @FunctionalInterface
    private interface SqlOperation<T> {
        T run(Connection connection) throws SQLException;
    }

    private static final class PlayerTotals {
        private final String username;
        private final String name;
        private int score;
        private int played;
        private int wins;
        private int draws;
        private int losses;
        private int byes;
        private int whites;
        private int blacks;

        private PlayerTotals(String username, String name) {
            this.username = username;
            this.name = name;
        }

        private void record(int halfPoints) {
            score += halfPoints;
            played++;
            switch (halfPoints) {
                case 2 -> wins++;
                case 1 -> draws++;
                case 0 -> losses++;
                default -> throw new IllegalArgumentException("Invalid score.");
            }
        }

        private Standing standing() {
            return new Standing(username, name, score, played, wins, draws, losses, byes, whites, blacks);
        }
    }
}
