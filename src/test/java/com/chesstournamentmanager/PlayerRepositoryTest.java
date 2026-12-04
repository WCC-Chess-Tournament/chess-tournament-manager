package com.chesstournamentmanager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerRepositoryTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void constructorDoesNotCreateDirectoriesOrDatabase() {
        Path database = temporaryDirectory.resolve("data/chess-tournament.db");

        new PlayerRepository(database);

        assertFalse(Files.exists(database.getParent()));
    }

    @Test
    void newDatabaseHasAnEmptyRoster() throws SQLException {
        PlayerRepository repository = repository();

        assertTrue(repository.findAll().isEmpty());
    }

    @Test
    void rejectsMissingOrBlankFieldsBeforeCreatingDatabase() {
        Path database = temporaryDirectory.resolve("data/chess-tournament.db");
        PlayerRepository repository = new PlayerRepository(database);

        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> repository.register(null, "alice")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> repository.register("", "alice")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> repository.register(" \t\n", "alice")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> repository.register("Alice", null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> repository.register("Alice", "")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> repository.register("Alice", " \t\n"))
        );
        assertFalse(Files.exists(database.getParent()));
    }

    @Test
    void stripsEdgesAndPreservesDisplayedSpelling() throws SQLException {
        PlayerRepository repository = repository();

        Player registered = repository.register(" \tAlice Smith\n", "  AliceChess  ");

        assertEquals(new Player("Alice Smith", "AliceChess"), registered);
        assertEquals(List.of(registered), repository.findAll());
    }

    @Test
    void rejectsCaseAndWhitespaceVariantsWithoutChangingRoster() throws SQLException {
        PlayerRepository repository = repository();
        Player original = repository.register("Alice Smith", "AliceChess");

        for (String duplicate : List.of("AliceChess", "alicechess", "  ALICECHESS\t")) {
            assertThrows(DuplicateUsernameException.class,
                    () -> repository.register("Another Player", duplicate));
        }

        assertEquals(List.of(original), repository.findAll());
    }

    @Test
    void persistsPlayersAndEnforcesUniquenessAcrossRepositoryInstances() throws SQLException {
        Path database = temporaryDirectory.resolve("nested/data/chess-tournament.db");
        PlayerRepository firstRepository = new PlayerRepository(database);
        Player firstPlayer = firstRepository.register("Alice Smith", "AliceChess");

        PlayerRepository reopenedRepository = new PlayerRepository(database);

        assertEquals(List.of(firstPlayer), reopenedRepository.findAll());
        assertThrows(DuplicateUsernameException.class,
                () -> reopenedRepository.register("Another Player", " alicechess "));
        Player secondPlayer = reopenedRepository.register("Bob Jones", "BobChess");
        assertEquals(List.of(firstPlayer, secondPlayer), firstRepository.findAll());
    }

    @Test
    void permitsPlayersWithTheSameFullNameAndDifferentUsernames() throws SQLException {
        PlayerRepository repository = repository();

        Player first = repository.register("Alex Smith", "alex1");
        Player second = repository.register("Alex Smith", "alex2");

        assertEquals(List.of(first, second), repository.findAll());
    }

    @Test
    void storesSqlPunctuationAsData() throws SQLException {
        PlayerRepository repository = repository();
        Player registered = repository.register("Pat O'Brien", "player'); DROP TABLE players;--");

        assertEquals(List.of(registered), repository.findAll());
        repository.register("Another Player", "another");
        assertEquals(2, repository.findAll().size());
    }

    @Test
    void reportsDirectoryCreationFailuresAsSqlExceptions() throws IOException {
        Path parentFile = temporaryDirectory.resolve("not-a-directory");
        Files.writeString(parentFile, "file");
        PlayerRepository repository = new PlayerRepository(parentFile.resolve("chess-tournament.db"));

        SQLException exception = assertThrows(SQLException.class, repository::findAll);

        assertInstanceOf(IOException.class, exception.getCause());
    }

    private PlayerRepository repository() {
        return new PlayerRepository(temporaryDirectory.resolve("chess-tournament.db"));
    }
}
