package com.chesstournamentmanager;

import org.jgrapht.Graph;
import org.jgrapht.alg.matching.SparseEdmondsMaximumCardinalityMatching;
import org.jgrapht.alg.matching.blossom.v5.KolmogorovWeightedPerfectMatching;
import org.jgrapht.graph.DefaultWeightedEdge;
import org.jgrapht.graph.SimpleWeightedGraph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Produces club-style Swiss pairings from scores, color assignments and match history.
 * This policy does not implement the official FIDE pairing rules.
 * The caller controls when to generate and persist a round.
 *
 * @see TournamentRepository#generateNextRound(long)
 */
public final class SwissPairingService {
    /** Highest score first, with username order providing stable input for tied players. */
    private static final Comparator<Standing> SCORE_ORDER =
            Comparator.comparingInt(Standing::scoreHalfPoints).reversed()
                    .thenComparing(Standing::username);

    /** All pairing state is supplied to each invocation. */
    private SwissPairingService() {
    }

    /**
     * A proposed game or bye before it has a database identifier.
     *
     * @param whiteUsername username assigned White or receiving a bye
     * @param blackUsername username assigned Black, or null for a bye
     */
    public record Pairing(String whiteUsername, String blackUsername) {
    }

    /**
     * Pairs every player once without rematches or repeated byes.
     * For an odd roster, candidates for the bye are tried in ascending score
     * and username order until all other players can be paired. Among feasible
     * pairings for the remaining roster, minimizing total score differences
     * takes priority over color balance.
     *
     * @param standings current totals for the full roster, with unique usernames
     * @param history previous pairings and byes from the same tournament
     * @param roundNumber one-based round to generate, used to resolve equal color costs
     * @return an immutable list of pairings with any bye last
     * @throws IllegalArgumentException if the roster is missing, too small or contains
     *         duplicate usernames, history is null, the round is not positive, or no
     *         complete pairing meets the constraints
     */
    public static List<Pairing> pair(List<Standing> standings,
                                     List<TournamentMatch> history,
                                     int roundNumber) {
        if (standings == null || standings.size() < 2) {
            throw new IllegalArgumentException("At least two players are required for Swiss pairings.");
        }
        if (history == null || roundNumber < 1) {
            throw new IllegalArgumentException("A valid round and match history are required.");
        }
        List<Standing> ordered = standings.stream().sorted(SCORE_ORDER).toList();
        Set<String> usernames = new HashSet<>();
        for (Standing standing : ordered) {
            if (!usernames.add(standing.username())) {
                throw new IllegalArgumentException("The tournament roster contains a duplicate username.");
            }
        }

        Set<OpponentPair> previousPairs = new HashSet<>();
        Set<String> previousByes = new HashSet<>();
        for (TournamentMatch match : history) {
            if (match.blackUsername() == null) {
                previousByes.add(match.whiteUsername());
            } else {
                previousPairs.add(OpponentPair.of(match.whiteUsername(), match.blackUsername()));
            }
        }

        if (ordered.size() % 2 == 0) {
            List<Pairing> result = pairEvenRoster(ordered, previousPairs, roundNumber);
            if (result != null) {
                return List.copyOf(result);
            }
        } else {
            // A low-scoring bye is preferred, but only if everyone else can be paired.
            List<Standing> byeCandidates = ordered.stream()
                    .filter(player -> player.byes() == 0 && !previousByes.contains(player.username()))
                    .sorted(Comparator.comparingInt(Standing::scoreHalfPoints)
                            .thenComparing(Standing::username))
                    .toList();
            for (Standing bye : byeCandidates) {
                List<Standing> remaining = ordered.stream()
                        .filter(player -> !player.username().equals(bye.username())).toList();
                List<Pairing> result = pairEvenRoster(remaining, previousPairs, roundNumber);
                if (result != null) {
                    result.add(new Pairing(bye.username(), null));
                    return List.copyOf(result);
                }
            }
        }
        throw new IllegalArgumentException(
                "No complete Swiss round is possible without a rematch or a second bye.");
    }

    /**
     * Finds a minimum-weight perfect matching on the graph of eligible opponents.
     * Edge costs prioritize score differences, then the imbalance after assigning
     * colors, then distance in the ordered roster. When either color assignment
     * costs the same, the earlier username receives White in odd rounds.
     *
     * @param players even roster in score order, excluding any bye recipient
     * @param previousPairs pairs to exclude in either color order
     * @param roundNumber one-based round to generate
     * @return mutable game list to which a bye can be appended, or null if no complete matching exists
     */
    private static List<Pairing> pairEvenRoster(List<Standing> players,
                                               Set<OpponentPair> previousPairs,
                                               int roundNumber) {
        int size = players.size();
        Graph<Integer, DefaultWeightedEdge> graph = new SimpleWeightedGraph<>(DefaultWeightedEdge.class);
        for (int index = 0; index < size; index++) {
            graph.addVertex(index);
        }

        // Integer priorities are scaled from this roster, not arbitrary huge constants.
        // The sum of all tie costs cannot outweigh one colour penalty; all colour
        // penalties together cannot outweigh one half-point of score difference.
        double maxBalance = players.stream()
                .mapToDouble(player -> Math.abs((double) player.whiteGames() - player.blackGames()))
                .max().orElse(0);
        double colorScale = (double) size * size + 1;
        double scoreScale = colorScale * (size * (maxBalance + 1) + 1);
        for (int first = 0; first < size; first++) {
            for (int second = first + 1; second < size; second++) {
                Standing a = players.get(first);
                Standing b = players.get(second);
                if (previousPairs.contains(OpponentPair.of(a.username(), b.username()))) {
                    continue;
                }
                double scoreDifference = Math.abs((double) a.scoreHalfPoints() - b.scoreHalfPoints());
                double colorPenalty = Math.min(colorPenalty(a, b), colorPenalty(b, a));
                DefaultWeightedEdge edge = graph.addEdge(first, second);
                graph.setEdgeWeight(edge,
                        scoreDifference * scoreScale + colorPenalty * colorScale + second - first);
            }
        }

        // Check feasibility separately so an impossible history produces a domain
        // message instead of a library exception or an incomplete round.
        var cardinality = new SparseEdmondsMaximumCardinalityMatching<>(graph).getMatching();
        if (cardinality.getEdges().size() * 2 != size) {
            return null;
        }
        var matching = new KolmogorovWeightedPerfectMatching<>(graph).getMatching();
        List<DefaultWeightedEdge> edges = new ArrayList<>(matching.getEdges());
        edges.sort(Comparator.comparingInt(edge ->
                Math.min(graph.getEdgeSource(edge), graph.getEdgeTarget(edge))));
        List<Pairing> result = new ArrayList<>();
        for (DefaultWeightedEdge edge : edges) {
            Standing a = players.get(graph.getEdgeSource(edge));
            Standing b = players.get(graph.getEdgeTarget(edge));
            double aWhite = colorPenalty(a, b);
            double bWhite = colorPenalty(b, a);
            if (aWhite < bWhite) {
                result.add(new Pairing(a.username(), b.username()));
            } else if (bWhite < aWhite) {
                result.add(new Pairing(b.username(), a.username()));
            } else {
                // Equal colour histories: stable username order, alternating by round.
                boolean aFirst = a.username().compareTo(b.username()) < 0;
                boolean aIsWhite = roundNumber % 2 == 1 ? aFirst : !aFirst;
                result.add(aIsWhite ? new Pairing(a.username(), b.username())
                        : new Pairing(b.username(), a.username()));
            }
        }
        return result;
    }

    /**
     * Measures the combined color imbalance after a proposed assignment.
     *
     * @param white player proposed for White
     * @param black player proposed for Black
     * @return sum of both players' absolute differences between White and Black counts
     */
    private static double colorPenalty(Standing white, Standing black) {
        return Math.abs((double) white.whiteGames() - white.blackGames() + 1)
                + Math.abs((double) black.whiteGames() - black.blackGames() - 1);
    }

    /**
     * Color-independent key for looking up prior opponents.
     *
     * @param first lexicographically earlier username
     * @param second lexicographically later username
     */
    private record OpponentPair(String first, String second) {
        /**
         * Orders two usernames so reversing colors leaves the lookup key unchanged.
         *
         * @param a one opponent's username
         * @param b the other opponent's username
         * @return the pair in canonical order
         */
        static OpponentPair of(String a, String b) {
            return a.compareTo(b) < 0 ? new OpponentPair(a, b) : new OpponentPair(b, a);
        }
    }
}
