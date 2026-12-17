package com.chesstournamentmanager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises atomic result and notation updates in {@link TournamentRepository}, including
 * migration from older databases.
 */
class GameResultsRepositoryTest {
    /** Creates a fixture before JUnit supplies a fresh database directory. */
    GameResultsRepositoryTest() { }

    /** Isolated directory supplied by JUnit for each test. */
    @TempDir
    Path directory;

    /**
     * Changes one game from a White win to a Black win to a draw and checks that it counts only once.
     *
     * @throws Exception if the test database cannot be prepared or accessed
     */
    @Test
    void savesResultWithoutPgnAndCorrectsScoreWithoutDoubleCounting() throws Exception {
        TournamentRepository repository = repository();
        TournamentMatch match = start(2, TournamentFormat.ROUND_ROBIN, 0).matches().get(0);

        TournamentSnapshot win = repository.saveGame(match.id(), MatchResult.WHITE_WIN, "");
        assertEquals("", game(win, match.id()).pgn());
        assertEquals(2, standing(win, match.whiteUsername()).scoreHalfPoints());
        assertEquals(1, standing(win, match.whiteUsername()).wins());

        TournamentSnapshot loss = repository.saveGame(match.id(), MatchResult.BLACK_WIN, null);
        assertEquals(0, standing(loss, match.whiteUsername()).scoreHalfPoints());
        assertEquals(1, standing(loss, match.whiteUsername()).losses());
        assertEquals(2, standing(loss, match.blackUsername()).scoreHalfPoints());

        TournamentSnapshot draw = repository.saveGame(match.id(), MatchResult.DRAW, "");
        for (Standing player : draw.standings()) {
            assertEquals(1, player.played());
            assertEquals(1, player.draws());
            assertEquals(1, player.scoreHalfPoints());
            assertEquals(0, player.wins());
            assertEquals(0, player.losses());
        }
        assertEquals(draw, repository.saveGame(match.id(), MatchResult.DRAW, ""));
    }

    /**
     * Reopens the event and checks that a result-only update retains the normalized notation.
     *
     * @throws Exception if the test database cannot be prepared or accessed
     */
    @Test
    void preservesPgnAcrossRestartAndResultOnlySaves() throws Exception {
        TournamentMatch match = start(2, TournamentFormat.ROUND_ROBIN, 0).matches().get(0);
        String input = "[Event \"Club\"]\r\n[Result \"1-0\"]\r\n\r\n1. e4 e5 2. Nf3 Nc6 1-0";
        TournamentSnapshot saved = repository().saveGame(match.id(), MatchResult.WHITE_WIN, input);
        String expected = input.replace("\r\n", "\n");

        assertEquals(expected, game(saved, match.id()).pgn());
        assertEquals(saved, repository().load(match.tournamentId()));
        assertEquals(saved, repository().saveResult(match.id(), MatchResult.WHITE_WIN));
        assertEquals(expected, game(repository().load(match.tournamentId()), match.id()).pgn());
    }

    /**
     * Verifies that a PGN ending in {@code *} keeps the administrator's explicit result.
     *
     * @throws Exception if the test database cannot be prepared or accessed
     */
    @Test
    void unknownPgnOutcomeLeavesTheExplicitResultInCharge() throws Exception {
        TournamentMatch match = start(2, TournamentFormat.ROUND_ROBIN, 0).matches().get(0);

        TournamentSnapshot saved = repository().saveGame(match.id(), MatchResult.DRAW, "1. d4 d5 *");

        assertEquals(MatchResult.DRAW, game(saved, match.id()).result());
        assertEquals("1. d4 d5 *", game(saved, match.id()).pgn());
        assertTrue(saved.standings().stream().allMatch(player -> player.scoreHalfPoints() == 1));
    }

    /**
     * Checks that invalid notation or a conflicting outcome leaves the saved snapshot intact.
     *
     * @throws Exception if the test database cannot be prepared or accessed
     */
    @Test
    void contradictoryOrMalformedPgnDoesNotChangeStoredGameOrScores() throws Exception {
        TournamentMatch match = start(2, TournamentFormat.ROUND_ROBIN, 0).matches().get(0);
        TournamentSnapshot saved = repository().saveGame(match.id(), MatchResult.WHITE_WIN, "1. e4 e5 1-0");

        IllegalArgumentException conflict = assertThrows(IllegalArgumentException.class,
                () -> repository().saveGame(match.id(), MatchResult.BLACK_WIN, "1. e4 e5 1-0"));
        assertTrue(conflict.getMessage().contains("does not match"));
        assertThrows(IllegalArgumentException.class,
                () -> repository().saveResult(match.id(), MatchResult.DRAW));
        assertThrows(IllegalArgumentException.class,
                () -> repository().saveGame(match.id(), MatchResult.DRAW, "This is not PGN"));
        assertEquals(saved, repository().load(match.tournamentId()));
    }

    /**
     * Removes a conflicting record and changes the result in a single save.
     *
     * @throws Exception if the test database cannot be prepared or accessed
     */
    @Test
    void canClearNotationAndCorrectAnOutcomeTogether() throws Exception {
        TournamentMatch match = start(2, TournamentFormat.ROUND_ROBIN, 0).matches().get(0);
        repository().saveGame(match.id(), MatchResult.WHITE_WIN, "1. e4 e5 1-0");

        TournamentSnapshot corrected = repository().saveGame(match.id(), MatchResult.DRAW, "");

        assertEquals("", game(corrected, match.id()).pgn());
        assertEquals(MatchResult.DRAW, game(corrected, match.id()).result());
        assertEquals(corrected, repository().load(match.tournamentId()));
    }

    /**
     * Checks that publishing the next Swiss round locks the previous score but still permits notation
     * edits.
     *
     * @throws Exception if the test database cannot be prepared or accessed
     */
    @Test
    void earlierSwissResultsStayLockedButTheirPgnCanBeUpdatedOrCleared() throws Exception {
        TournamentSnapshot initial = start(4, TournamentFormat.SWISS, 3);
        TournamentMatch old = initial.matches().get(0);
        for (TournamentMatch match : initial.matches()) {
            repository().saveResult(match.id(), MatchResult.DRAW);
        }
        repository().generateNextRound(initial.tournament().id());

        TournamentSnapshot withPgn = repository().saveGame(old.id(), MatchResult.DRAW, "1. e4 e5 1/2-1/2");
        assertEquals("1. e4 e5 1/2-1/2", game(withPgn, old.id()).pgn());
        assertEquals(2, withPgn.tournament().currentRound());
        assertThrows(IllegalArgumentException.class,
                () -> repository().saveGame(old.id(), MatchResult.WHITE_WIN, "1. e4 e5 1-0"));
        assertEquals(withPgn, repository().load(initial.tournament().id()));

        TournamentSnapshot cleared = repository().saveGame(old.id(), MatchResult.DRAW, "");
        assertEquals("", game(cleared, old.id()).pgn());
        assertEquals(withPgn.standings(), cleared.standings());
    }

    /**
     * Rejects missing game IDs, missing results and attempts to assign or change a bye manually.
     *
     * @throws Exception if the test database cannot be prepared or accessed
     */
    @Test
    void rejectsMissingOutcomesInvalidMatchesAndByeEdits() throws Exception {
        TournamentSnapshot initial = start(3, TournamentFormat.SWISS, 2);
        TournamentMatch bye = initial.matches().stream().filter(match -> match.blackUsername() == null).findFirst().orElseThrow();
        TournamentMatch game = initial.matches().stream().filter(match -> match.blackUsername() != null).findFirst().orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> repository().saveGame(game.id(), null, ""));
        assertThrows(IllegalArgumentException.class, () -> repository().saveGame(game.id(), MatchResult.BYE, ""));
        assertThrows(IllegalArgumentException.class, () -> repository().saveGame(bye.id(), MatchResult.WHITE_WIN, "1-0"));
        assertThrows(IllegalArgumentException.class, () -> repository().saveGame(9999, MatchResult.DRAW, ""));
        assertEquals(initial, repository().load(initial.tournament().id()));
    }

    /**
     * Opens a database without a PGN column twice and checks the original standings and new notation.
     *
     * @throws Exception if the test database cannot be prepared or accessed
     */
    @Test
    void migratesOldDatabaseWithoutLosingResultsAndIsSafeToReopen() throws Exception {
        createLegacyDatabase();
        TournamentSnapshot legacy = repository().load(1);
        assertEquals("", legacy.matches().get(0).pgn());
        assertEquals(MatchResult.WHITE_WIN, legacy.matches().get(0).result());
        assertEquals(2, standing(legacy, "alice").scoreHalfPoints());
        assertTrue(legacy.tournament().complete());

        TournamentSnapshot updated = repository().saveGame(1, MatchResult.WHITE_WIN, "1. e4 e5 1-0");
        assertEquals(updated, repository().load(1));
        assertEquals(updated.standings(), legacy.standings());
        assertEquals(1, pgnColumnCount());
    }

    /**
     * Starts two readers together and checks that migration adds exactly one column and retains the result.
     *
     * @throws Exception if a worker fails or does not finish within the timeout
     */
    @Test
    void concurrentOpenersMigrateTheOldSchemaExactlyOnce() throws Exception {
        createLegacyDatabase();
        CountDownLatch gate = new CountDownLatch(1);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(() -> { gate.await(); return repository().load(1); });
            var second = workers.submit(() -> { gate.await(); return repository().load(1); });
            gate.countDown();
            assertEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        } finally {
            workers.shutdownNow();
        }
        assertEquals(1, pgnColumnCount());
        assertEquals(MatchResult.WHITE_WIN, repository().load(1).matches().get(0).result());
    }

    /**
     * Registers a numbered roster and starts an event in the isolated database.
     *
     * @param playerCount number of players to register
     * @param format pairing format
     * @param rounds requested Swiss round limit, ignored for Round Robin
     * @return the newly started tournament
     * @throws Exception if registration or tournament creation fails
     */
    private TournamentSnapshot start(int playerCount, TournamentFormat format, int rounds) throws Exception {
        PlayerRepository players = new PlayerRepository(database());
        for (int i = 0; i < playerCount; i++) players.register("Player " + i, "player" + i);
        return repository().start("Test tournament", format, rounds);
    }

    /**
     * Creates the pre-PGN tables with one completed game for migration tests.
     *
     * @throws Exception if the legacy schema or fixture rows cannot be written
     */
    private void createLegacyDatabase() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database());
             Statement sql = connection.createStatement()) {
            sql.executeUpdate("CREATE TABLE tournaments (id INTEGER PRIMARY KEY, name TEXT, format TEXT, round_limit INTEGER, current_round INTEGER)");
            sql.executeUpdate("CREATE TABLE tournament_entries (tournament_id INTEGER, username TEXT, full_name TEXT, seed INTEGER, PRIMARY KEY(tournament_id, username))");
            sql.executeUpdate("CREATE TABLE tournament_matches (id INTEGER PRIMARY KEY, tournament_id INTEGER, round_number INTEGER, white_username TEXT, black_username TEXT, result TEXT, pair_first TEXT, pair_second TEXT)");
            sql.executeUpdate("INSERT INTO tournaments VALUES (1, 'Legacy event', 'ROUND_ROBIN', 0, 0)");
            sql.executeUpdate("INSERT INTO tournament_entries VALUES (1, 'alice', 'Alice', 0), (1, 'bob', 'Bob', 1)");
            sql.executeUpdate("INSERT INTO tournament_matches VALUES (1, 1, 0, 'alice', 'bob', 'WHITE_WIN', 'alice', 'bob')");
        }
    }

    /**
     * Inspects the match table after one or more migrations.
     *
     * @return the number of columns named {@code pgn}
     * @throws Exception if the table metadata cannot be read
     */
    private int pgnColumnCount() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database());
             Statement query = connection.createStatement();
             ResultSet rows = query.executeQuery("PRAGMA table_info(tournament_matches)")) {
            int count = 0;
            while (rows.next()) if ("pgn".equals(rows.getString("name"))) count++;
            return count;
        }
    }

    /**
     * Finds a persisted game after a save or reload.
     *
     * @param snapshot saved tournament state
     * @param id expected match identifier
     * @return the match with that ID
     */
    private static TournamentMatch game(TournamentSnapshot snapshot, long id) {
        return snapshot.matches().stream().filter(match -> match.id() == id).findFirst().orElseThrow();
    }

    /**
     * Looks up one score row in a saved snapshot.
     *
     * @param snapshot tournament state under test
     * @param username registered spelling of the player's username
     * @return the matching standing
     */
    private static Standing standing(TournamentSnapshot snapshot, String username) {
        return snapshot.standings().stream().filter(player -> player.username().equals(username)).findFirst().orElseThrow();
    }

    /** {@return the SQLite path reserved for this test} */
    private Path database() { return directory.resolve("games.db"); }
    /**
     * Opens an independent repository on the same test database.
     *
     * @return a fresh tournament repository
     */
    private TournamentRepository repository() { return new TournamentRepository(database()); }
}
