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

class GameResultsRepositoryTest {
    @TempDir
    Path directory;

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

    @Test
    void unknownPgnOutcomeLeavesTheExplicitResultInCharge() throws Exception {
        TournamentMatch match = start(2, TournamentFormat.ROUND_ROBIN, 0).matches().get(0);

        TournamentSnapshot saved = repository().saveGame(match.id(), MatchResult.DRAW, "1. d4 d5 *");

        assertEquals(MatchResult.DRAW, game(saved, match.id()).result());
        assertEquals("1. d4 d5 *", game(saved, match.id()).pgn());
        assertTrue(saved.standings().stream().allMatch(player -> player.scoreHalfPoints() == 1));
    }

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

    @Test
    void canClearNotationAndCorrectAnOutcomeTogether() throws Exception {
        TournamentMatch match = start(2, TournamentFormat.ROUND_ROBIN, 0).matches().get(0);
        repository().saveGame(match.id(), MatchResult.WHITE_WIN, "1. e4 e5 1-0");

        TournamentSnapshot corrected = repository().saveGame(match.id(), MatchResult.DRAW, "");

        assertEquals("", game(corrected, match.id()).pgn());
        assertEquals(MatchResult.DRAW, game(corrected, match.id()).result());
        assertEquals(corrected, repository().load(match.tournamentId()));
    }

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

    private TournamentSnapshot start(int playerCount, TournamentFormat format, int rounds) throws Exception {
        PlayerRepository players = new PlayerRepository(database());
        for (int i = 0; i < playerCount; i++) players.register("Player " + i, "player" + i);
        return repository().start("Test tournament", format, rounds);
    }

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

    private int pgnColumnCount() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database());
             Statement query = connection.createStatement();
             ResultSet rows = query.executeQuery("PRAGMA table_info(tournament_matches)")) {
            int count = 0;
            while (rows.next()) if ("pgn".equals(rows.getString("name"))) count++;
            return count;
        }
    }

    private static TournamentMatch game(TournamentSnapshot snapshot, long id) {
        return snapshot.matches().stream().filter(match -> match.id() == id).findFirst().orElseThrow();
    }

    private static Standing standing(TournamentSnapshot snapshot, String username) {
        return snapshot.standings().stream().filter(player -> player.username().equals(username)).findFirst().orElseThrow();
    }

    private Path database() { return directory.resolve("games.db"); }
    private TournamentRepository repository() { return new TournamentRepository(database()); }
}
