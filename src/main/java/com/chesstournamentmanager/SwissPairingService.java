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

/** Simple score-based Swiss pairing, not an implementation of official FIDE rules. */
public final class SwissPairingService {
    private static final Comparator<Standing> SCORE_ORDER =
            Comparator.comparingInt(Standing::scoreHalfPoints).reversed()
                    .thenComparing(Standing::username);

    private SwissPairingService() {
    }

    public record Pairing(String whiteUsername, String blackUsername) {
    }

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

    private static double colorPenalty(Standing white, Standing black) {
        return Math.abs((double) white.whiteGames() - white.blackGames() + 1)
                + Math.abs((double) black.whiteGames() - black.blackGames() - 1);
    }

    private record OpponentPair(String first, String second) {
        static OpponentPair of(String a, String b) {
            return a.compareTo(b) < 0 ? new OpponentPair(a, b) : new OpponentPair(b, a);
        }
    }
}
