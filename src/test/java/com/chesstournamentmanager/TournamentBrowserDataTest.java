package com.chesstournamentmanager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Checks how {@link TournamentBrowserData} combines registration identities, frozen rosters and
 * saved results.
 */
class TournamentBrowserDataTest {
    /** Creates a browser fixture whose repositories share one temporary database per test. */
    TournamentBrowserDataTest() { }

    /** Isolated directory supplied by JUnit for each test. */
    @TempDir
    Path directory;

    /**
     * Combines results for both colors across tournaments and includes a late registration with no games.
     *
     * @throws Exception if the test data cannot be saved or reloaded
     */
    @Test
    void combinesHistoryAcrossTournamentsAndIncludesPlayersWithoutGames() throws Exception {
        PlayerRepository players = players();
        players.register("Alice Smith", "Alice");
        players.register("Bob Lee", "Bob");
        TournamentRepository repository = tournaments();
        TournamentSnapshot first = repository.start("First event", TournamentFormat.ROUND_ROBIN, 0);
        TournamentMatch firstGame = first.matches().get(0);
        repository.saveGame(firstGame.id(), resultForWinner(firstGame, "Bob"), "1. e4 e5 *");

        players.register("Carol Jones", "Carol");
        TournamentSnapshot second = repository.start("Second event", TournamentFormat.ROUND_ROBIN, 0);
        TournamentMatch secondGame = second.matches().stream()
                .filter(match -> involves(match, "Alice") && involves(match, "Bob"))
                .findFirst().orElseThrow();
        repository.saveResult(secondGame.id(), MatchResult.DRAW);
        players.register("New arrival", "Dana");

        TournamentBrowserData data = TournamentBrowserData.load(players, repository);
        assertEquals(List.of(second.tournament().id(), first.tournament().id()),
                data.tournaments().stream().map(snapshot -> snapshot.tournament().id()).toList());
        assertEquals(4, data.players().size());
        var alice = data.profile("  aLiCe ").orElseThrow();
        assertEquals(2, alice.played());
        assertEquals(0, alice.wins());
        assertEquals(1, alice.draws());
        assertEquals(1, alice.losses());
        assertEquals(0, alice.byes());
        assertEquals(List.of("Draw", "Loss"), alice.pastResults().stream().map(TournamentBrowserData.PlayerGame::outcome).toList());
        assertEquals("Bob", alice.pastResults().get(0).opponent().username());
        assertEquals("", alice.pastResults().get(0).game().match().pgn());
        assertEquals("1. e4 e5 *", alice.pastResults().get(1).game().match().pgn());
        assertEquals(1, alice.upcomingGames().size());
        assertEquals("Carol", alice.upcomingGames().get(0).opponent().username());
        assertEquals(2, data.pendingGames(second.tournament().id()).size());
        assertTrue(data.pendingGames(first.tournament().id()).isEmpty());
        assertTrue(data.pendingGames(999).isEmpty());
        var newcomer = data.profile("Dana").orElseThrow();
        assertEquals(0, newcomer.played());
        assertTrue(newcomer.pastResults().isEmpty());
        assertTrue(newcomer.upcomingGames().isEmpty());
        assertTrue(data.profile("missing").isEmpty());
        assertTrue(data.profile(null).isEmpty());
        assertEquals(1, data.profile("Bob").orElseThrow().wins());
    }

    /**
     * Counts a Swiss bye in the player's history without inflating games played or pending pairings.
     *
     * @throws Exception if the test data cannot be saved or reloaded
     */
    @Test
    void byesAreHistoryButNotPlayedGamesOrUpcomingOpponents() throws Exception {
        for (String name : List.of("Alice", "Bob", "Carol")) players().register(name, name);
        TournamentSnapshot first = tournaments().start("Swiss", TournamentFormat.SWISS, 3);
        TournamentMatch played = first.matches().stream().filter(match -> match.blackUsername() != null)
                .findFirst().orElseThrow();
        tournaments().saveResult(played.id(), MatchResult.DRAW);
        TournamentSnapshot second = tournaments().generateNextRound(first.tournament().id());

        TournamentBrowserData data = TournamentBrowserData.load(players(), tournaments());
        assertEquals(1, data.pendingGames(first.tournament().id()).size());
        assertEquals(2, data.pendingGames(first.tournament().id()).get(0).match().roundNumber());
        int byes = 0, gamesPlayed = 0, pending = 0;
        for (Player player : data.players()) {
            var profile = data.profile(player.username()).orElseThrow();
            byes += profile.byes();
            gamesPlayed += profile.played();
            pending += profile.upcomingGames().size();
            assertEquals(0, profile.wins());
            assertEquals(profile.played(), profile.draws());
            for (var result : profile.pastResults()) {
                if (result.outcome().equals("Bye")) {
                    assertNull(result.opponent());
                    assertEquals("—", result.color());
                    assertEquals(MatchResult.BYE, result.game().match().result());
                } else {
                    assertNotNull(result.opponent());
                }
            }
            assertTrue(profile.upcomingGames().stream().allMatch(game -> game.opponent() != null));
        }
        assertEquals(2, byes);
        assertEquals(2, gamesPlayed);
        assertEquals(2, pending);
        assertEquals(second, data.tournaments().get(0));
    }

    /**
     * Checks that a fresh read sees a corrected result while the earlier browser snapshot remains
     * unchanged.
     *
     * @throws Exception if the test data cannot be saved or reloaded
     */
    @Test
    void reloadReflectsResultCorrectionsWithoutMutatingExistingSnapshot() throws Exception {
        players().register("Alice", "Alice");
        players().register("Bob", "Bob");
        TournamentMatch game = tournaments().start("Club", TournamentFormat.ROUND_ROBIN, 0).matches().get(0);
        tournaments().saveResult(game.id(), resultForWinner(game, "Alice"));
        TournamentBrowserData before = TournamentBrowserData.load(players(), tournaments());
        tournaments().saveResult(game.id(), MatchResult.DRAW);
        TournamentBrowserData after = TournamentBrowserData.load(players(), tournaments());
        assertEquals(1, before.profile("Alice").orElseThrow().wins());
        assertEquals(0, before.profile("Alice").orElseThrow().draws());
        var updated = after.profile("Alice").orElseThrow();
        assertEquals(1, updated.played());
        assertEquals(0, updated.wins());
        assertEquals(1, updated.draws());
        assertEquals(1, updated.pastResults().size());
    }

    /**
     * Distinguishes games in identically named tournaments and reflects changed or removed PGN after
     * reload.
     *
     * @throws Exception if the test data cannot be saved or reloaded
     */
    @Test
    void recordedGamesListsEachSavedGameOnceAndReloadsCorrectionsAndClearedPgn() throws Exception {
        var players = players();
        players.register("Alice", "alice");
        players.register("Bob", "bob");
        players.register("Carol", "carol");
        var repository = tournaments();
        var first = repository.start("Club", TournamentFormat.ROUND_ROBIN, 0);
        var firstMatch = first.matches().get(0);
        repository.saveGame(firstMatch.id(), MatchResult.DRAW, "1. e4 e5 *");
        repository.saveResult(first.matches().get(1).id(), MatchResult.WHITE_WIN);
        var second = repository.start("Club", TournamentFormat.SWISS, 2);
        var secondMatch = second.matches().stream().filter(game -> game.blackUsername() != null)
                .findFirst().orElseThrow();
        repository.saveGame(secondMatch.id(), MatchResult.BLACK_WIN, "1. d4 d5 0-1");

        var games = TournamentBrowserData.load(players, repository).recordedGames();
        assertEquals(List.of(secondMatch.id(), firstMatch.id()), games.stream().map(g -> g.match().id()).toList());
        assertEquals(secondMatch.whiteUsername(), games.get(0).white().username());
        assertEquals(secondMatch.blackUsername(), games.get(0).black().username());
        assertEquals("1. d4 d5 0-1", games.get(0).match().pgn());
        assertEquals("1. e4 e5 *", games.get(1).match().pgn());

        repository.saveGame(secondMatch.id(), MatchResult.BLACK_WIN, "");
        repository.saveGame(firstMatch.id(), MatchResult.WHITE_WIN, "1. Nf3 d5 1-0");
        var refreshed = TournamentBrowserData.load(players, repository).recordedGames();
        assertEquals(1, refreshed.size());
        assertEquals(firstMatch.id(), refreshed.get(0).match().id());
        assertEquals("1. Nf3 d5 1-0", refreshed.get(0).match().pgn());
    }

    /** Prefers the current registration name in the directory and preserves historical names on past games. */
    @Test
    void historicalPlayersRemainDiscoverableAndCurrentRegistrationNamesTakePrecedence() {
        TournamentSnapshot old = snapshot(1, List.of(new Player("Old name", "aLEX"), new Player("Former player", "Gone")),
                List.of(new TournamentMatch(1, 1, 0, "aLEX", "Gone", MatchResult.BLACK_WIN, "1. e4 e5 0-1")));
        TournamentBrowserData data = new TournamentBrowserData(List.of(new Player("Current name", "Alex")), List.of(old));
        assertEquals(2, data.players().size());
        var alex = data.profile("ALEX").orElseThrow();
        assertEquals("Current name", alex.player().fullName());
        assertEquals(1, alex.losses());
        assertEquals("Old name", alex.pastResults().get(0).game().white().fullName());
        assertEquals(1, data.profile("gone").orElseThrow().wins());
    }

    /**
     * Distinguishes dotted and plain lowercase i using the same locale-independent conversion as
     * registration.
     */
    @Test
    void unicodeUsernameIdentityUsesTheRegistrationRuleRatherThanEqualsIgnoreCase() {
        // Locale.ROOT lowercases capital dotted I to i + combining dot; plain i remains distinct.
        Player dotted = new Player("Dotted", "İ");
        Player plain = new Player("Plain", "i");
        TournamentSnapshot snapshot = snapshot(1, List.of(new Player("Dotted history", "i\u0307"), plain),
                List.of(new TournamentMatch(1, 1, 0, "i\u0307", "i", MatchResult.WHITE_WIN)));
        TournamentBrowserData data = new TournamentBrowserData(List.of(dotted, plain), List.of(snapshot));
        assertEquals(2, data.players().size());
        assertEquals(1, data.profile("İ").orElseThrow().wins());
        assertEquals(0, data.profile("İ").orElseThrow().losses());
        assertEquals(1, data.profile("i").orElseThrow().losses());
        assertEquals(0, data.profile("i").orElseThrow().wins());
    }

    /**
     * Checks the empty database and a roster with no tournaments.
     *
     * @throws Exception if the test data cannot be saved or reloaded
     */
    @Test
    void noTournamentsAndNoPlayersProduceUsableEmptyViews() throws Exception {
        TournamentBrowserData empty = TournamentBrowserData.load(players(), tournaments());
        assertTrue(empty.tournaments().isEmpty());
        assertTrue(empty.players().isEmpty());
        assertTrue(empty.pendingGames(1).isEmpty());
        players().register("First player", "first");
        TournamentBrowserData registrationsOnly = TournamentBrowserData.load(players(), tournaments());
        assertEquals(1, registrationsOnly.players().size());
        assertTrue(registrationsOnly.tournaments().isEmpty());
        assertEquals(0, registrationsOnly.profile("first").orElseThrow().played());
    }

    /** Checks that mutating a caller's source lists cannot change the browser's published collections. */
    @Test
    void returnedCollectionsAndInputSnapshotsCannotBeMutatedThroughTheBrowserData() {
        List<Player> registrations = new ArrayList<>(List.of(new Player("Alice", "alice")));
        List<TournamentSnapshot> snapshots = new ArrayList<>();
        TournamentBrowserData data = new TournamentBrowserData(registrations, snapshots);
        registrations.clear();
        snapshots.add(snapshot(1, List.of(new Player("Bob", "bob")), List.of()));
        assertEquals(1, data.players().size());
        assertTrue(data.tournaments().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> data.players().clear());
        assertThrows(UnsupportedOperationException.class, () -> data.tournaments().add(snapshots.get(0)));
        var profile = data.profile("alice").orElseThrow();
        assertThrows(UnsupportedOperationException.class, () -> profile.pastResults().add(null));
        assertThrows(UnsupportedOperationException.class, () -> profile.upcomingGames().add(null));
    }

    /**
     * Builds a historical roster with zeroed totals for identity tests.
     *
     * @param id tournament identifier
     * @param roster player identities at the time of the event
     * @param games saved games for this event
     * @return a Round Robin snapshot
     */
    private TournamentSnapshot snapshot(long id, List<Player> roster, List<TournamentMatch> games) {
        return new TournamentSnapshot(new Tournament(id, "Event " + id, TournamentFormat.ROUND_ROBIN, 0, 0, false, roster.size()),
                roster.stream().map(player -> new Standing(player.username(), player.fullName(), 0, 0, 0, 0, 0, 0, 0, 0)).toList(), games);
    }

    /**
     * Checks either side of a pairing, allowing an absent Black player.
     *
     * @param match game or bye to examine
     * @param username player being located
     * @return whether the player appears in the match
     */
    private boolean involves(TournamentMatch match, String username) {
        return username.equals(match.whiteUsername()) || username.equals(match.blackUsername());
    }

    /**
     * Converts the chosen winner into a color-specific result.
     *
     * @param match pairing being scored
     * @param username username of the winning participant
     * @return the win result for that player's color
     */
    private MatchResult resultForWinner(TournamentMatch match, String username) {
        return match.whiteUsername().equals(username) ? MatchResult.WHITE_WIN : MatchResult.BLACK_WIN;
    }

    /** {@return a registration repository sharing the browser's test database} */
    private PlayerRepository players() { return new PlayerRepository(directory.resolve("browser.db")); }
    /** {@return a tournament repository sharing the browser's test database} */
    private TournamentRepository tournaments() { return new TournamentRepository(directory.resolve("browser.db")); }
}
