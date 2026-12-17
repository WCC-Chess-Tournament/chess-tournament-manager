package com.chesstournamentmanager;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises the club Swiss pairing rules in {@link SwissPairingService} with controlled scores,
 * colors and opponent histories.
 */
class SwissPairingServiceTest {
    /** Creates a pairing fixture for an in-memory roster and match history. */
    SwissPairingServiceTest() { }

    /** Pairs within two equal-score groups and verifies that every participant is covered once. */
    @Test
    void pairsEqualScoresTogetherWhenPossible() {
        List<Standing> players = List.of(player("a", 4), player("b", 4), player("c", 0), player("d", 0));

        var pairs = SwissPairingService.pair(players, List.of(), 2);

        assertEquals(Set.of(Set.of("a", "b"), Set.of("c", "d")), opponents(pairs));
        assertCoversOnce(players, pairs);
    }

    /** Tests a conflict between equal scores and perfectly balanced color assignments. */
    @Test
    void scoreProximityTakesPriorityOverColorPreferences() {
        List<Standing> players = List.of(
                player("a", 2, 0, 5, 0), player("b", 2, 0, 5, 0),
                player("c", 0, 0, 0, 5), player("d", 0, 0, 0, 5));

        var pairs = SwissPairingService.pair(players, List.of(), 6);

        assertEquals(Set.of(Set.of("a", "b"), Set.of("c", "d")), opponents(pairs));
    }

    /** Excludes a previous opponent even when reversing White and Black would be possible. */
    @Test
    void neverRepeatsOpponentsEvenWithReversedColors() {
        List<Standing> players = List.of(player("a", 2), player("b", 2), player("c", 0), player("d", 0));
        List<TournamentMatch> history = List.of(match("b", "a"), match("d", "c"));

        var pairs = SwissPairingService.pair(players, history, 2);

        assertFalse(opponents(pairs).contains(Set.of("a", "b")));
        assertFalse(opponents(pairs).contains(Set.of("c", "d")));
        assertCoversOnce(players, pairs);
    }

    /** Constructs a graph in which the first available edge would strand two players. */
    @Test
    void findsACompleteRoundWhenGreedyFirstChoiceWouldGetStuck() {
        List<Standing> players = List.of(player("a", 0), player("b", 0), player("c", 0), player("d", 0));
        // Available edges: a-b, a-c, b-d. Choosing a-b first strands c and d.
        List<TournamentMatch> history = List.of(match("a", "d"), match("b", "c"), match("c", "d"));

        var pairs = SwissPairingService.pair(players, history, 4);

        assertEquals(Set.of(Set.of("a", "c"), Set.of("b", "d")), opponents(pairs));
    }

    /** Skips a lower-scoring player who has already received a bye. */
    @Test
    void givesByeToLowestScoringEligiblePlayer() {
        List<Standing> players = List.of(
                player("a", 0, 1, 0, 0), player("b", 1), player("c", 2),
                player("d", 3), player("e", 4));

        var pairs = SwissPairingService.pair(players, List.of(), 2);

        var bye = pairs.stream().filter(pair -> pair.blackUsername() == null).findFirst().orElseThrow();
        assertEquals("b", bye.whiteUsername());
        assertCoversOnce(players, pairs);
    }

    /** Skips the first bye candidate when the remaining players have already met. */
    @Test
    void skipsLowestByeCandidateWhenOthersCannotBePaired() {
        List<Standing> players = List.of(player("a", 0), player("b", 2), player("c", 4));

        var pairs = SwissPairingService.pair(players, List.of(match("b", "c")), 2);

        assertEquals(Set.of(Set.of("a", "c")), opponents(pairs));
        var bye = pairs.get(pairs.size() - 1);
        assertEquals("b", bye.whiteUsername());
        assertNull(bye.blackUsername());
        assertCoversOnce(players, pairs);
    }

    /** Uses a historical bye to rule out a player whose standing alone suggests eligibility. */
    @Test
    void checksByeHistoryAsWellAsStandings() {
        List<Standing> players = List.of(player("a", 0), player("b", 0), player("c", 0));
        TournamentMatch previousBye = new TournamentMatch(1, 1, 1, "a", null, MatchResult.BYE);

        var pairs = SwissPairingService.pair(players, List.of(previousBye), 2);

        var bye = pairs.get(pairs.size() - 1);
        assertEquals("b", bye.whiteUsername());
        assertNull(bye.blackUsername());
    }

    /** Requires a clear failure when the entire odd roster has already received byes. */
    @Test
    void refusesASecondByeWhenEveryPlayerAlreadyHadOne() {
        List<Standing> players = List.of(
                player("a", 2, 1, 0, 0), player("b", 2, 1, 0, 0), player("c", 2, 1, 0, 0));

        var exception = assertThrows(IllegalArgumentException.class,
                () -> SwissPairingService.pair(players, List.of(), 4));

        assertTrue(exception.getMessage().contains("second bye"));
    }

    /** Assigns White to the player with excess Black games when scores are tied. */
    @Test
    void balancesWhiteAndBlackWherePossible() {
        List<Standing> players = List.of(player("a", 0, 0, 2, 0), player("b", 0, 0, 0, 2));

        var pairs = SwissPairingService.pair(players, List.of(), 3);

        assertEquals(new SwissPairingService.Pairing("b", "a"), pairs.get(0));
    }

    /** Reverses an odd roster and checks that the ordered pairing result stays the same. */
    @Test
    void pairingIsDeterministicRegardlessOfRosterInputOrder() {
        List<Standing> players = new ArrayList<>(List.of(
                player("a", 2), player("b", 2), player("c", 2), player("d", 2),
                player("e", 0), player("f", 0), player("g", 0)));
        var expected = SwissPairingService.pair(players, List.of(), 2);
        Collections.reverse(players);

        assertEquals(expected, SwissPairingService.pair(players, List.of(), 2));
    }

    /** Leaves two disconnected triangles of possible opponents and checks that no partial round is returned. */
    @Test
    void reportsImpossibleRoundInsteadOfReturningPartialPairs() {
        List<Standing> players = List.of(
                player("a", 0), player("b", 0), player("c", 0),
                player("d", 0), player("e", 0), player("f", 0));
        List<TournamentMatch> history = new ArrayList<>();
        // Only two separate triangles remain: every player has opponents left,
        // but there is no way to cover all six players in one round.
        for (String first : List.of("a", "b", "c")) {
            for (String second : List.of("d", "e", "f")) {
                history.add(match(first, second));
            }
        }

        assertThrows(IllegalArgumentException.class, () -> SwissPairingService.pair(players, history, 4));
    }

    /** Requires all 64 players to be paired within the test's time budget. */
    @Test
    void handlesAClubSizedRosterWithoutExponentialSearch() {
        List<Standing> players = new ArrayList<>();
        for (int index = 0; index < 64; index++) {
            players.add(player(String.format("player%02d", index), index % 5));
        }

        var pairs = assertTimeout(Duration.ofSeconds(10),
                () -> SwissPairingService.pair(players, List.of(), 3));

        assertEquals(32, pairs.size());
        assertCoversOnce(players, pairs);
    }

    /** Rejects a one-player roster, duplicate usernames and a nonpositive round number. */
    @Test
    void rejectsInvalidRosterAndRound() {
        assertThrows(IllegalArgumentException.class,
                () -> SwissPairingService.pair(List.of(player("a", 0)), List.of(), 1));
        assertThrows(IllegalArgumentException.class,
                () -> SwissPairingService.pair(List.of(player("a", 0), player("a", 0)), List.of(), 1));
        assertThrows(IllegalArgumentException.class,
                () -> SwissPairingService.pair(List.of(player("a", 0), player("b", 0)), List.of(), 0));
    }

    /**
     * Creates a score row with no previous colors or byes.
     *
     * @param username unique player identifier
     * @param score total in half-points
     * @return a standing for pairing tests
     */
    private static Standing player(String username, int score) {
        return player(username, score, 0, 0, 0);
    }

    /**
     * Creates a row with explicit pairing history.
     *
     * @param username unique player identifier
     * @param score total in half-points
     * @param byes number of prior byes
     * @param white prior White assignments
     * @param black prior Black assignments
     * @return a standing with the specified balance
     */
    private static Standing player(String username, int score, int byes, int white, int black) {
        return new Standing(username, username, score, white + black, 0, 0, 0, byes, white, black);
    }

    /**
     * Creates a historical draw that rules out another meeting.
     *
     * @param first White's username
     * @param second Black's username
     * @return a previous match between the two players
     */
    private static TournamentMatch match(String first, String second) {
        return new TournamentMatch(1, 1, 1, first, second, MatchResult.DRAW);
    }

    /**
     * Discards colors and byes for opponent comparisons.
     *
     * @param pairs generated round
     * @return distinct unordered pairs of usernames
     */
    private static Set<Set<String>> opponents(List<SwissPairingService.Pairing> pairs) {
        Set<Set<String>> opponents = new HashSet<>();
        for (var pair : pairs) {
            if (pair.blackUsername() != null) {
                opponents.add(Set.of(pair.whiteUsername(), pair.blackUsername()));
            }
        }
        return opponents;
    }

    /**
     * Checks that assignments, including the bye, cover the roster size without duplicates.
     *
     * @param players expected tournament roster
     * @param pairs generated round
     */
    private static void assertCoversOnce(List<Standing> players, List<SwissPairingService.Pairing> pairs) {
        Set<String> seen = new HashSet<>();
        for (var pair : pairs) {
            assertTrue(seen.add(pair.whiteUsername()), "White player occurs more than once");
            if (pair.blackUsername() != null) {
                assertTrue(seen.add(pair.blackUsername()), "Black player occurs more than once");
            }
        }
        assertEquals(players.size(), seen.size());
    }
}
