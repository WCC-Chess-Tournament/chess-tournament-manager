package com.chesstournamentmanager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the files written by {@link PgnExport} and checks that failed exports preserve existing
 * data.
 */
class PgnExportTest {
    /** Creates a fixture before JUnit assigns the export destination directory. */
    PgnExportTest() { }

    /** Isolated directory supplied by JUnit for each test. */
    @TempDir
    Path directory;

    /**
     * Compares the exported bytes with a saved record containing Unicode, annotations, a variation and
     * an unknown result.
     *
     * @throws Exception if saving or exporting the fixture fails
     */
    @Test
    void exportsExactlyTheSavedUtf8RecordIncludingCommentsAndVariations() throws Exception {
        var players = new PlayerRepository(directory.resolve("games.db"));
        players.register("Noël", "noel");
        players.register("Anna", "anna");
        var tournaments = new TournamentRepository(directory.resolve("games.db"));
        var match = tournaments.start("Club", TournamentFormat.ROUND_ROBIN, 0).matches().get(0);
        String notation = "[Event \"Échecs\"]\n[Result \"*\"]\n\n1. e4 {♟ élégant} (1. d4 d5) e5 $1 *";
        tournaments.saveGame(match.id(), MatchResult.DRAW, notation);
        var selected = TournamentBrowserData.load(players, tournaments).profile("anna").orElseThrow()
                .pastResults().get(0).game();

        Path output = directory.resolve("record.pgn");
        PgnExport.write(output, selected);

        assertArrayEquals(notation.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(output));
        assertEquals(selected.match(), tournaments.load(match.tournamentId()).matches().get(0));
    }

    /**
     * Replaces a longer file with the original movetext even when its moves cannot be replayed.
     *
     * @throws IOException if the temporary files cannot be prepared or inspected
     */
    @Test
    void replacesConfirmedFileWithMovetextEvenWhenTheGameCannotBeReplayed() throws IOException {
        Path output = Files.writeString(directory.resolve("record.pgn"), "Old file content that must be replaced");
        String notation = "1. e4 e4 1-0";
        PgnExport.write(output, game("alice", "bob", MatchResult.WHITE_WIN, notation));
        assertEquals(notation, Files.readString(output));
        assertOnlyFile(output);
    }

    /**
     * Ensures ineligible selections fail before the destination file is changed.
     *
     * @throws IOException if the temporary files cannot be prepared or inspected
     */
    @Test
    void rejectsEmptyPendingAndByeRecordsBeforeTouchingTheDestination() throws IOException {
        Path output = Files.writeString(directory.resolve("record.pgn"), "Existing data");
        for (var invalid : List.of(game("a", "b", MatchResult.DRAW, " \n "),
                game("a", "b", null, "1. e4 *"), game("a", null, MatchResult.BYE, "1-0"))) {
            assertThrows(IllegalArgumentException.class, () -> PgnExport.write(output, invalid));
        }
        assertEquals("Existing data", Files.readString(output));
        assertOnlyFile(output);
    }

    /**
     * Uses an unpaired surrogate to force an encoding failure and checks for leftover files.
     *
     * @throws IOException if the temporary files cannot be prepared or inspected
     */
    @Test
    void failedWritePreservesOriginalAndCleansUpTemporaryFile() throws IOException {
        Path output = Files.writeString(directory.resolve("record.pgn"), "Existing data");
        // An unpaired surrogate cannot be encoded as UTF-8.
        var malformed = game("a", "b", MatchResult.DRAW, "1. e4 {\uD800} *");
        assertThrows(IOException.class, () -> PgnExport.write(output, malformed));
        assertEquals("Existing data", Files.readString(output));
        assertOnlyFile(output);
    }

    /**
     * Attempts to replace a nonempty directory and checks that its contents survive.
     *
     * @throws IOException if the temporary files cannot be prepared or inspected
     */
    @Test
    void failedReplacementLeavesDirectoryIntactAndRemovesTemporaryFile() throws IOException {
        Path folder = Files.createDirectory(directory.resolve("folder.pgn"));
        Path original = Files.writeString(folder.resolve("keep.txt"), "Existing data");
        var game = game("alice", "bob", MatchResult.DRAW, "1. e4 *");
        assertThrows(IOException.class, () -> PgnExport.write(folder, game));
        assertEquals("Existing data", Files.readString(original));
        assertOnlyFile(folder);
    }

    /** Checks portable filenames with punctuation, non-ASCII letters and long supplementary characters. */
    @Test
    void suggestedNameKeepsUsernamesInOnePortablePathComponent() {
        var game = game("../A:名/\\?*<>|\"", "Björk Smith", MatchResult.DRAW, "1. e4 *");
        assertEquals("game-42-A-名-vs-Björk-Smith.pgn", PgnExport.suggestedFilename(game));
        String supplementaryLetter = "\uD801\uDC00";
        String filename = PgnExport.suggestedFilename(game("...", supplementaryLetter.repeat(100),
                MatchResult.WHITE_WIN, "1-0"));
        assertEquals("game-42-white-vs-" + supplementaryLetter.repeat(24) + ".pgn", filename);
    }

    /** Preserves the parent directory and mixed-case PGN suffixes while adding missing extensions. */
    @Test
    void onlyAddsAnExtensionWhenNeededAndPreservesTheParentDirectory() {
        Path base = directory.resolve("Tournament.pgn");
        assertEquals(base.resolve("Final.pgn"), PgnExport.withExtension(base.resolve("Final")));
        assertEquals(base.resolve("Final.PgN"), PgnExport.withExtension(base.resolve("Final.PgN")));
        assertEquals(base.resolve("Final.txt.pgn"), PgnExport.withExtension(base.resolve("Final.txt")));
    }

    /**
     * Checks that no temporary export files remain in the test directory.
     *
     * @param entry the one file or directory that should remain
     * @throws IOException if the directory cannot be listed
     */
    private void assertOnlyFile(Path entry) throws IOException {
        try (var contents = Files.list(directory)) {
            assertEquals(List.of(entry), contents.toList());
        }
    }

    /**
     * Builds an export selection without writing a tournament to disk.
     *
     * @param white White's username or the bye recipient
     * @param black Black's username, or null for a bye
     * @param result recorded outcome, or null for a pending game
     * @param pgn notation to export
     * @return a game with fixed identifiers for filename checks
     */
    private static TournamentBrowserData.Game game(String white, String black, MatchResult result, String pgn) {
        var tournament = new Tournament(1, "Club", TournamentFormat.SWISS, 2, 1, false, 3);
        var match = new TournamentMatch(42, 1, 1, white, black, result, pgn);
        return new TournamentBrowserData.Game(tournament, match, new Player("White", white),
                black == null ? null : new Player("Black", black));
    }
}
