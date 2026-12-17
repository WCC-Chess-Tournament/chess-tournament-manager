package com.chesstournamentmanager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exercises {@link TournamentRepository} across full Round Robin and Swiss events, including
 * rollback and concurrent round requests.
 */
class TournamentRepositoryTest {
    /** Creates a tournament fixture before JUnit supplies the isolated data directory. */
    TournamentRepositoryTest() { }

    /** Isolated directory supplied by JUnit for each test. */
    @TempDir
    Path directory;

    /**
     * Rejects incomplete tournament settings and rosters with fewer than two entries without
     * persisting an event.
     *
     * @throws SQLException if an unexpected database operation fails
     */
    @Test
    void requiresANameFormatAndAtLeastTwoPlayers() throws SQLException {
        TournamentRepository repository = repository();
        assertThrows(IllegalArgumentException.class, () -> repository.start(" ", TournamentFormat.ROUND_ROBIN, 0));
        assertThrows(IllegalArgumentException.class, () -> repository.start("Club", null, 0));
        assertThrows(IllegalArgumentException.class, () -> repository.start("Club", TournamentFormat.ROUND_ROBIN, 0));
        players(1);
        assertThrows(IllegalArgumentException.class, () -> repository.start("Club", TournamentFormat.ROUND_ROBIN, 0));
        assertTrue(repository.findAll().isEmpty());
    }

    /**
     * Checks all ten pairings for five players and scores them in reverse creation order.
     *
     * @throws SQLException if an unexpected database operation fails
     */
    @Test
    void roundRobinCreatesEveryUnorderedPairOnceAndAllowsAnyResultOrder() throws SQLException {
        players(5);
        TournamentRepository repository = repository();
        TournamentSnapshot snapshot = repository.start("  Club Night  ", TournamentFormat.ROUND_ROBIN, 99);
        assertEquals("Club Night", snapshot.tournament().name());
        assertEquals(0, snapshot.tournament().roundLimit());
        assertEquals(10, snapshot.matches().size());
        assertEquals(10, pairs(snapshot.matches()).size());
        assertTrue(snapshot.matches().stream().allMatch(match -> match.result() == null && match.roundNumber() == 0));
        for (Standing standing : snapshot.standings()) {
            assertEquals(4, snapshot.matches().stream().filter(match -> includes(match, standing.username())).count());
        }
        List<TournamentMatch> games = snapshot.matches();
        for (int i = games.size() - 1; i >= 0; i--) {
            snapshot = repository.saveResult(games.get(i).id(), MatchResult.DRAW);
        }
        assertTrue(snapshot.tournament().complete());
        assertTrue(snapshot.standings().stream().allMatch(standing -> standing.played() == 4
                && standing.draws() == 4 && standing.scoreHalfPoints() == 4));
        long tournamentId = snapshot.tournament().id();
        assertThrows(IllegalArgumentException.class, () -> repository.generateNextRound(tournamentId));
    }

    /**
     * Corrects a single result repeatedly and verifies the half-point totals and game counts for both
     * players.
     *
     * @throws SQLException if an unexpected database operation fails
     */
    @Test
    void savesWinDrawLossAndCorrectionsWithoutDoubleCounting() throws SQLException {
        players(2);
        TournamentRepository repository = repository();
        TournamentSnapshot initial = repository.start("Final", TournamentFormat.ROUND_ROBIN, 0);
        TournamentMatch match = initial.matches().get(0);
        TournamentSnapshot whiteWins = repository.saveResult(match.id(), MatchResult.WHITE_WIN);
        assertEquals(2, standing(whiteWins, match.whiteUsername()).scoreHalfPoints());
        assertEquals(1, standing(whiteWins, match.whiteUsername()).wins());
        assertEquals(1, standing(whiteWins, match.blackUsername()).losses());
        TournamentSnapshot blackWins = repository.saveResult(match.id(), MatchResult.BLACK_WIN);
        assertEquals(0, standing(blackWins, match.whiteUsername()).scoreHalfPoints());
        assertEquals(2, standing(blackWins, match.blackUsername()).scoreHalfPoints());
        TournamentSnapshot draw = repository.saveResult(match.id(), MatchResult.DRAW);
        for (Standing standing : draw.standings()) {
            assertEquals(1, standing.scoreHalfPoints());
            assertEquals(1, standing.played());
            assertEquals(1, standing.draws());
            assertEquals(0, standing.wins());
            assertEquals(0, standing.losses());
            assertEquals("0.5", standing.pointsLabel());
        }
        assertEquals(draw, repository.saveResult(match.id(), MatchResult.DRAW));
        assertTrue(draw.tournament().complete());
    }

    /**
     * Registers a late arrival and reopens two events to check their independent rosters and results.
     *
     * @throws SQLException if an unexpected database operation fails
     */
    @Test
    void freezesRostersAndPersistsIndependentTournamentsAcrossRestart() throws SQLException {
        players(3);
        TournamentRepository repository = repository();
        TournamentSnapshot first = repository.start("First", TournamentFormat.ROUND_ROBIN, 0);
        TournamentMatch match = first.matches().get(0);
        first = repository.saveResult(match.id(), MatchResult.WHITE_WIN);
        new PlayerRepository(database()).register("Late Arrival", "late");
        TournamentSnapshot second = repository.start("Second", TournamentFormat.ROUND_ROBIN, 0);
        TournamentRepository reopened = repository();
        assertEquals(first, reopened.load(first.tournament().id()));
        assertEquals(3, reopened.load(first.tournament().id()).tournament().playerCount());
        assertEquals(4, second.tournament().playerCount());
        assertEquals(6, second.matches().size());
        assertTrue(second.standings().stream().allMatch(standing -> standing.scoreHalfPoints() == 0));
        assertEquals(List.of(second.tournament(), first.tournament()), reopened.findAll());
    }

    /**
     * Checks the lower and upper Swiss round limits before accepting a one-round event.
     *
     * @throws SQLException if an unexpected database operation fails
     */
    @Test
    void validatesSwissRoundLimitsWithoutLeavingPartialTournaments() throws SQLException {
        players(4);
        TournamentRepository repository = repository();
        assertThrows(IllegalArgumentException.class, () -> repository.start("Zero", TournamentFormat.SWISS, 0));
        assertThrows(IllegalArgumentException.class, () -> repository.start("Too many", TournamentFormat.SWISS, 4));
        assertTrue(repository.findAll().isEmpty());
        assertEquals(1, repository.start("One round", TournamentFormat.SWISS, 1).tournament().roundLimit());
    }

    /**
     * Scores three full rounds and checks publication gates, earlier score locks and distinct opponent
     * pairs.
     *
     * @throws SQLException if an unexpected database operation fails
     */
    @Test
    void progressesThroughSwissRoundsWithoutRematchesAndLocksEarlierResults() throws SQLException {
        players(4);
        TournamentRepository repository = repository();
        TournamentSnapshot snapshot = repository.start("Swiss", TournamentFormat.SWISS, 3);
        long id = snapshot.tournament().id();
        assertEquals(1, snapshot.tournament().currentRound());
        assertEquals(2, snapshot.matches().size());
        assertThrows(IllegalArgumentException.class, () -> repository.generateNextRound(id));
        long firstMatch = snapshot.matches().get(0).id();
        for (int round = 1; round <= 3; round++) {
            snapshot = finishPending(repository, snapshot);
            if (round < 3) {
                assertFalse(snapshot.tournament().complete());
                snapshot = repository.generateNextRound(id);
                assertEquals(round + 1, snapshot.tournament().currentRound());
                assertThrows(IllegalArgumentException.class,
                        () -> repository.saveResult(firstMatch, MatchResult.WHITE_WIN));
                assertThrows(IllegalArgumentException.class, () -> repository.generateNextRound(id));
            }
        }
        assertTrue(snapshot.tournament().complete());
        assertEquals(6, snapshot.matches().size());
        assertEquals(6, pairs(snapshot.matches()).size());
        assertTrue(snapshot.standings().stream().allMatch(standing -> standing.played() == 3
                && standing.scoreHalfPoints() == 3));
        assertThrows(IllegalArgumentException.class, () -> repository.generateNextRound(id));
    }

    /**
     * Follows three players through three rounds, each receiving one point for a bye and playing two games.
     *
     * @throws SQLException if an unexpected database operation fails
     */
    @Test
    void oddSwissRosterGetsOnePointByesWithoutRepeatedByesOrFakeWins() throws SQLException {
        players(3);
        TournamentRepository repository = repository();
        TournamentSnapshot snapshot = repository.start("Odd Swiss", TournamentFormat.SWISS, 3);
        Set<String> byeRecipients = new HashSet<>();
        for (int round = 1; round <= 3; round++) {
            int currentRound = round;
            List<TournamentMatch> byes = snapshot.matches().stream()
                    .filter(match -> match.roundNumber() == currentRound && match.blackUsername() == null).toList();
            assertEquals(1, byes.size());
            TournamentMatch bye = byes.get(0);
            assertEquals(MatchResult.BYE, bye.result());
            assertTrue(byeRecipients.add(bye.whiteUsername()));
            assertThrows(IllegalArgumentException.class, () -> repository.saveResult(bye.id(), MatchResult.DRAW));
            snapshot = finishPending(repository, snapshot);
            if (round < 3) {
                snapshot = repository.generateNextRound(snapshot.tournament().id());
            }
        }
        assertTrue(snapshot.tournament().complete());
        assertEquals(3, byeRecipients.size());
        assertEquals(3, pairs(snapshot.matches()).size());
        for (Standing standing : snapshot.standings()) {
            assertEquals(1, standing.byes());
            assertEquals(2, standing.played());
            assertEquals(2, standing.draws());
            assertEquals(0, standing.wins());
            assertEquals(4, standing.scoreHalfPoints());
            assertEquals(2, standing.whiteGames() + standing.blackGames());
        }
    }

    /**
     * Rejects missing tournaments and matches, empty results and administrator-assigned byes.
     *
     * @throws SQLException if an unexpected database operation fails
     */
    @Test
    void rejectsInvalidMatchSelectionsAndManualByes() throws SQLException {
        players(2);
        TournamentRepository repository = repository();
        TournamentSnapshot snapshot = repository.start("Club", TournamentFormat.ROUND_ROBIN, 0);
        long match = snapshot.matches().get(0).id();
        assertThrows(IllegalArgumentException.class, () -> repository.load(999));
        assertThrows(IllegalArgumentException.class, () -> repository.saveResult(999, MatchResult.DRAW));
        assertThrows(IllegalArgumentException.class, () -> repository.saveResult(match, null));
        assertThrows(IllegalArgumentException.class, () -> repository.saveResult(match, MatchResult.BYE));
        assertEquals(snapshot, repository.load(snapshot.tournament().id()));
    }

    /**
     * Releases two round-generation requests together and checks that exactly one publishes the next round.
     *
     * @throws Exception if a worker fails or does not finish within the timeout
     */
    @Test
    void concurrentNextRoundRequestsCannotGenerateTwoRoundsOrDuplicateMatches() throws Exception {
        players(4);
        TournamentRepository repository = repository();
        TournamentSnapshot initial = repository.start("Concurrent", TournamentFormat.SWISS, 3);
        TournamentSnapshot finished = finishPending(repository, initial);
        long id = finished.tournament().id();
        CountDownLatch gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> requestRoundAfter(gate, id));
            var second = pool.submit(() -> requestRoundAfter(gate, id));
            gate.countDown();
            assertNotEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        TournamentSnapshot saved = repository.load(id);
        assertEquals(2, saved.tournament().currentRound());
        assertEquals(4, saved.matches().size());
        assertEquals(2, saved.matches().stream().filter(match -> match.result() == null).count());
    }

    /**
     * Leaves two disjoint odd groups of eligible opponents and checks that the failed round is rolled back.
     *
     * @throws SQLException if an unexpected database operation fails
     */
    @Test
    void failedSwissPairingDoesNotAdvanceOrPartiallyWriteTheNextRound() throws SQLException {
        players(6);
        TournamentRepository repository = repository();
        TournamentSnapshot initial = repository.start("Blocked", TournamentFormat.SWISS, 5);
        long id = initial.tournament().id();
        // Completed cross-group games leave two disjoint odd triangles of unplayed opponents.
        // There is no complete fourth round without a rematch.
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database());
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM tournament_matches WHERE tournament_id = " + id);
            statement.executeUpdate("UPDATE tournaments SET current_round = 3 WHERE id = " + id);
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO tournament_matches
                        (tournament_id, round_number, white_username, black_username, result, pair_first, pair_second)
                    VALUES (?, ?, ?, ?, 'DRAW', ?, ?)
                    """)) {
                for (int round = 0; round < 3; round++) {
                    for (int first = 0; first < 3; first++) {
                        String white = "player" + first;
                        String black = "player" + (3 + (first + round) % 3);
                        insert.setLong(1, id);
                        insert.setInt(2, round + 1);
                        insert.setString(3, white);
                        insert.setString(4, black);
                        insert.setString(5, white);
                        insert.setString(6, black);
                        insert.addBatch();
                    }
                }
                insert.executeBatch();
            }
        }
        TournamentSnapshot before = repository.load(id);
        assertThrows(IllegalArgumentException.class, () -> repository.generateNextRound(id));
        assertEquals(before, repository.load(id));
        assertEquals(3, before.tournament().currentRound());
        assertEquals(9, before.matches().size());
    }

    /**
     * Waits for a shared signal before requesting the next round.
     *
     * @param gate latch synchronizing both competing requests
     * @param id tournament identifier
     * @return true if the request advanced the event, false if the round was rejected
     * @throws Exception if waiting or reading the database fails
     */
    private boolean requestRoundAfter(CountDownLatch gate, long id) throws Exception {
        gate.await();
        try {
            repository().generateNextRound(id);
            return true;
        } catch (IllegalArgumentException expected) {
            return false;
        }
    }

    /**
     * Scores all pending games as draws, leaving completed results and byes alone.
     *
     * @param repository store accepting results
     * @param snapshot tournament state before the draws
     * @return the last saved snapshot, or the original if no games were pending
     * @throws SQLException if a result cannot be stored
     */
    private TournamentSnapshot finishPending(TournamentRepository repository, TournamentSnapshot snapshot) throws SQLException {
        TournamentSnapshot result = snapshot;
        for (TournamentMatch match : snapshot.matches()) {
            if (match.result() == null) {
                result = repository.saveResult(match.id(), MatchResult.DRAW);
            }
        }
        return result;
    }

    /**
     * Looks up one score row in a saved snapshot.
     *
     * @param snapshot tournament state under test
     * @param username registered spelling of the player's username
     * @return the matching standing
     */
    private static Standing standing(TournamentSnapshot snapshot, String username) {
        return snapshot.standings().stream().filter(row -> row.username().equals(username)).findFirst().orElseThrow();
    }

    /**
     * Collects unordered opponent pairs so rematches can be detected across rounds.
     *
     * @param matches tournament games and byes
     * @return unique pairs of real opponents
     */
    private static Set<Set<String>> pairs(List<TournamentMatch> matches) {
        Set<Set<String>> pairs = new HashSet<>();
        for (TournamentMatch match : matches) {
            if (match.blackUsername() != null) {
                pairs.add(Set.of(match.whiteUsername(), match.blackUsername()));
            }
        }
        return pairs;
    }

    /**
     * Checks both colors of a game or the recipient of a bye.
     *
     * @param match pairing to inspect
     * @param username player being counted
     * @return whether the player is assigned to this pairing
     */
    private static boolean includes(TournamentMatch match, String username) {
        return match.whiteUsername().equals(username) || username.equals(match.blackUsername());
    }

    /**
     * Populates the temporary roster with distinct numbered usernames.
     *
     * @param count number of players to register
     * @throws SQLException if a registration cannot be persisted
     */
    private void players(int count) throws SQLException {
        PlayerRepository repository = new PlayerRepository(database());
        for (int i = 0; i < count; i++) {
            repository.register("Player " + i, "player" + i);
        }
    }

    /** {@return the SQLite path reserved for this test} */
    private Path database() {
        return directory.resolve("data/chess-tournament.db");
    }

    /**
     * Opens an independent repository on the same test database.
     *
     * @return a fresh tournament repository
     */
    private TournamentRepository repository() {
        return new TournamentRepository(database());
    }
}
