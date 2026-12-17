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

/**
 * Stores tournaments, frozen rosters, pairings, results and PGN in SQLite.
 * Each update runs in a transaction and returns a fresh snapshot. Standings
 * are derived from the saved games so correcting a result replaces its previous
 * contribution to the score.
 *
 * @see PlayerRepository
 * @see SwissPairingService
 */
public class TournamentRepository {
    /** Absolute path of the database containing both registrations and tournaments. */
    private final Path databasePath;

    /**
     * Resolves the database location without opening a connection.
     *
     * @param databasePath SQLite file shared with the player repository
     * @throws NullPointerException if the path is null
     */
    public TournamentRepository(Path databasePath) {
        this.databasePath = Objects.requireNonNull(databasePath, "databasePath").toAbsolutePath().normalize();
    }

    /**
     * Lists summaries for the tournament selector, including completed events.
     *
     * @return immutable list in descending tournament ID order
     * @throws SQLException if the database cannot be initialized or read
     */
    public List<Tournament> findAll() throws SQLException {
        return findAllSnapshots().stream().map(TournamentSnapshot::tournament).toList();
    }

    /**
     * Reads all events and their games in a single database transaction.
     *
     * @return immutable snapshots ordered by newest tournament first
     * @throws SQLException if the database cannot be initialized or read
     */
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

    /**
     * Reconstructs an event's standings and progress from its roster and saved matches.
     *
     * @param tournamentId database identifier of the event
     * @return current tournament state, including unscored games
     * @throws IllegalArgumentException if the tournament does not exist
     * @throws SQLException if the database cannot be initialized or read
     */
    public TournamentSnapshot load(long tournamentId) throws SQLException {
        return transaction(false, connection -> load(connection, tournamentId));
    }

    /**
     * Starts an event with a copy of every current registration. Later registrations
     * do not change this roster. Round Robin schedules every pair immediately.
     * Swiss schedules its first round and defers subsequent pairings until results
     * are available.
     *
     * @param name nonblank event name, stripped of outer whitespace before storage
     * @param format pairing format to retain throughout the tournament
     * @param roundLimit Swiss round count from one through the roster size for an odd
     *        roster, or one less than the roster size for an even roster. Ignored for Round Robin.
     * @return saved event with its initial pairings
     * @throws IllegalArgumentException if the name, format or Swiss round count is
     *         invalid, fewer than two players are registered, or pairing fails
     * @throws SQLException if the roster cannot be read or the event cannot be saved
     */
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

    /**
     * Creates the next Swiss round from the latest scores and opponent history.
     * Advancing locks outcomes from previous rounds. If a complete round is
     * impossible under the pairing constraints, the tournament stays unchanged.
     *
     * @param tournamentId identifier of the Swiss event
     * @return updated snapshot with the newly generated pairings and any automatic bye
     * @throws IllegalArgumentException if the event is missing, is not Swiss, has
     *         reached its round limit, has pending games or cannot be paired
     * @throws SQLException if reading or saving the event fails
     */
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

    /**
     * Records or corrects an outcome while retaining any saved PGN. Use
     * {@link #saveGame(long, MatchResult, String)} if a correction also requires
     * replacing or removing conflicting notation.
     *
     * @param matchId identifier of the game
     * @param result win for either color or a draw
     * @return updated standings and pairings for the game's tournament
     * @throws IllegalArgumentException if the match or result is invalid, the game
     *         is a bye, an earlier Swiss outcome would change, or the stored PGN
     *         is invalid or conflicts with the requested outcome
     * @throws SQLException if reading or updating the game fails
     */
    public TournamentSnapshot saveResult(long matchId, MatchResult result) throws SQLException {
        requireGameResult(result);
        return transaction(true, connection -> saveGame(connection, matchId, result, null));
    }

    /**
     * Saves an outcome and its notation atomically. A declared PGN result must
     * agree with the selected outcome. The {@code *} marker leaves the selected
     * outcome authoritative. Notation can be revised for a locked Swiss round
     * as long as its outcome stays the same.
     *
     * @param matchId identifier of the game
     * @param result win for either color or a draw
     * @param pgn single-game notation accepted by {@link PgnGame#parse(String)},
     *        or null or blank to clear any saved notation
     * @return tournament state with the updated game and recalculated standings
     * @throws IllegalArgumentException if the match, result or notation is invalid,
     *         the game is a bye, an earlier Swiss outcome would change, or the
     *         notation conflicts with the requested outcome
     * @throws SQLException if reading or updating the game fails
     */
    public TournamentSnapshot saveGame(long matchId, MatchResult result, String pgn) throws SQLException {
        requireGameResult(result);
        PgnGame notation = PgnGame.parse(pgn == null ? "" : pgn);
        requireMatchingResult(result, notation);
        return transaction(true, connection -> saveGame(connection, matchId, result, notation));
    }

    /**
     * Restricts manually entered outcomes to games between two players.
     *
     * @param result requested outcome
     * @throws IllegalArgumentException if the outcome is missing or is a bye
     */
    private static void requireGameResult(MatchResult result) {
        if (result == null || result == MatchResult.BYE) {
            throw new IllegalArgumentException("Choose a win or draw result for the selected match.");
        }
    }

    /**
     * Checks for a conflict only when the notation declares a definite result.
     *
     * @param result requested outcome
     * @param notation parsed record, possibly empty or marked {@code *}
     * @throws IllegalArgumentException if the declared and requested outcomes differ
     */
    private static void requireMatchingResult(MatchResult result, PgnGame notation) {
        if (notation.result() != null && notation.result() != result) {
            throw new IllegalArgumentException("The PGN result (" + notation.result()
                    + ") does not match the selected result (" + result
                    + "). Correct the PGN or the selected result before saving.");
        }
    }

    /**
     * Checks the current game and Swiss round under the write lock, updates both
     * fields together, then reloads the tournament in the same transaction.
     *
     * @param connection active write transaction
     * @param matchId identifier of the game being edited
     * @param result validated win or draw
     * @param submittedNotation replacement record, an empty record to clear it,
     *        or null to retain and validate the saved PGN
     * @return recalculated snapshot for the owning event
     * @throws IllegalArgumentException if the game is missing or a bye, a locked
     *         result would change, or the notation is invalid or inconsistent
     * @throws SQLException if the game cannot be read or updated
     */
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

    /**
     * Checks that the proposed round covers the roster exactly once, then stores
     * all pairings and advances the round counter in the caller's transaction.
     *
     * @param connection active write transaction
     * @param snapshot roster, scores and history before the new round
     * @param round one-based number of the round to add
     * @throws IllegalArgumentException if the service cannot produce a valid complete round
     * @throws SQLException if pairings or the new round counter cannot be saved
     */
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

    /**
     * Inserts an unscored game or an already awarded bye. The separate sorted
     * opponent key lets the database reject rematches even when colors reverse.
     *
     * @param connection active write transaction
     * @param tournamentId event containing the pairing
     * @param round Swiss round number, or zero for Round Robin
     * @param white White's username or the bye recipient
     * @param black Black's username, or null for a bye
     * @throws SQLException if the insert fails, including a pairing constraint violation
     */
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

    /**
     * Rebuilds totals from a tournament's frozen entries and match rows in the
     * current transaction. Scores determine rank. Username order only stabilizes
     * the display of tied players.
     *
     * @param connection active transaction, including any uncommitted updates
     * @param tournamentId identifier of the event to read
     * @return standings in descending score order and matches in round and ID order
     * @throws IllegalArgumentException if the event does not exist
     * @throws SQLException if reading the tournament state fails
     */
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

    /**
     * Opens SQLite with foreign key checks and a busy timeout, then initializes
     * the tournament schema and upgrades older match tables if needed.
     *
     * @return an initialized connection that the caller must close
     * @throws SQLException if the directory, connection or schema cannot be prepared
     */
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

    /**
     * Adds the PGN column to a legacy match table, giving existing games empty
     * notation. A second check under the write lock handles concurrent openers.
     *
     * @param connection initialized connection outside an application transaction
     * @throws SQLException if inspecting or migrating the table fails
     */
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

    /**
     * Inspects the stored match schema before deciding whether to migrate it.
     *
     * @param connection connection to the tournament database
     * @return true if the match table already has a PGN column
     * @throws SQLException if SQLite cannot report the table columns
     */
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

    /**
     * Runs an operation on a dedicated connection, committing on success and
     * attempting a rollback on SQL or runtime errors. Write transactions reserve
     * the writer lock before reading the state used to make changes.
     *
     * @param <T> type returned to the repository caller
     * @param write whether to begin an immediate write transaction
     * @param operation work to perform within the transaction
     * @return operation result after a successful commit
     * @throws SQLException if database access, the operation or commit fails
     */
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

    /**
     * A database operation whose transaction and connection lifetime are managed by the repository.
     *
     * @param <T> type of value computed by the operation
     */
    @FunctionalInterface
    private interface SqlOperation<T> {
        /**
         * Performs the work without closing or committing the supplied connection.
         *
         * @param connection active transaction
         * @return value to expose after commit
         * @throws SQLException if a database operation fails
         */
        T run(Connection connection) throws SQLException;
    }

    /** Accumulates one player's tournament totals during a single snapshot load. */
    private static final class PlayerTotals {
        /** Identity in the event roster. */
        private final String username;
        /** Name captured when the tournament started. */
        private final String name;
        /** Half-points from scored games and automatic byes. */
        private int score;
        /** Completed games against an opponent. */
        private int played;
        /** Victories against opponents, excluding byes. */
        private int wins;
        /** Games tied with an opponent. */
        private int draws;
        /** Games won by the opponent. */
        private int losses;
        /** Rounds in which this player received a bye. */
        private int byes;
        /** White assignments, including unscored games and excluding byes. */
        private int whites;
        /** Black assignments, including unscored games. */
        private int blacks;

        /**
         * Starts the tally at zero for a roster entry.
         *
         * @param username player identifier
         * @param name frozen display name
         */
        private PlayerTotals(String username, String name) {
            this.username = username;
            this.name = name;
        }

        /**
         * Adds one played game to the score and win, draw or loss count.
         *
         * @param halfPoints score for this player, zero for a loss, one for a draw or two for a win
         * @throws IllegalArgumentException if the award is outside the three possible scores
         */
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

        /**
         * Freezes the accumulated totals for sorting and display.
         *
         * @return a standing independent of subsequent changes to the tally
         */
        private Standing standing() {
            return new Standing(username, name, score, played, wins, draws, losses, byes, whites, blacks);
        }
    }
}
