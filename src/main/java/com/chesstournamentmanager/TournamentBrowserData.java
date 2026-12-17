package com.chesstournamentmanager;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** An immutable, read-only view of registered players and recorded tournaments. */
public final class TournamentBrowserData {
    private final List<TournamentSnapshot> tournaments;
    private final List<Player> players;
    private final List<Game> games;
    private final Map<String, Player> identities;

    public static TournamentBrowserData load(PlayerRepository players, TournamentRepository tournaments)
            throws SQLException {
        return new TournamentBrowserData(players.findAll(), tournaments.findAllSnapshots());
    }

    TournamentBrowserData(List<Player> registrations, List<TournamentSnapshot> snapshots) {
        tournaments = snapshots.stream()
                .sorted(Comparator.comparingLong((TournamentSnapshot s) -> s.tournament().id()).reversed())
                .toList();
        Map<String, Player> people = new LinkedHashMap<>();
        // Current registrations provide the display identity. Frozen tournament rosters
        // keep profiles discoverable even if a registration is no longer present.
        for (Player player : registrations) people.putIfAbsent(key(player.username()), player);
        List<Game> recordedGames = new ArrayList<>();
        for (TournamentSnapshot snapshot : tournaments) {
            Map<String, Player> roster = new LinkedHashMap<>();
            for (Standing standing : snapshot.standings()) {
                Player player = new Player(standing.fullName(), standing.username());
                roster.put(key(player.username()), player);
                people.putIfAbsent(key(player.username()), player);
            }
            for (TournamentMatch match : snapshot.matches()) {
                Player white = Objects.requireNonNull(roster.get(key(match.whiteUsername())),
                        "The game's White player is missing from its roster.");
                Player black = match.blackUsername() == null ? null
                        : Objects.requireNonNull(roster.get(key(match.blackUsername())),
                        "The game's Black player is missing from its roster.");
                recordedGames.add(new Game(snapshot.tournament(), match, white, black));
            }
        }
        identities = Map.copyOf(people);
        players = people.values().stream()
                .sorted(Comparator.comparing(Player::fullName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Player::username, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(Player::username))
                .toList();
        games = List.copyOf(recordedGames);
    }

    public List<TournamentSnapshot> tournaments() { return tournaments; }

    public List<Player> players() { return players; }

    /** One row per saved game, irrespective of which player is being browsed. */
    public List<Game> recordedGames() {
        return games.stream().filter(Game::hasPgn).toList();
    }

    /** All currently generated, unscored real games; no future Swiss pairings are invented. */
    public List<Game> pendingGames(long tournamentId) {
        return games.stream()
                .filter(game -> game.tournament().id() == tournamentId
                        && game.black() != null && game.match().result() == null)
                .sorted(Comparator.comparingInt((Game game) -> game.match().roundNumber())
                        .thenComparingLong(game -> game.match().id()))
                .toList();
    }

    public Optional<PlayerProfile> profile(String username) {
        if (username == null) return Optional.empty();
        String identity = key(username);
        Player player = identities.get(identity);
        if (player == null) return Optional.empty();

        int wins = 0, draws = 0, losses = 0, byes = 0;
        List<PlayerGame> past = new ArrayList<>();
        List<PlayerGame> upcoming = new ArrayList<>();
        for (Game game : games) {
            boolean white = key(game.white().username()).equals(identity);
            boolean black = game.black() != null && key(game.black().username()).equals(identity);
            if (!white && !black) continue;
            Player opponent = white ? game.black() : game.white();
            MatchResult result = game.match().result();
            if (result == MatchResult.BYE) {
                byes++;
                past.add(new PlayerGame(game, null, "—", "Bye"));
            } else if (result == null) {
                if (opponent != null) {
                    upcoming.add(new PlayerGame(game, opponent, white ? "White" : "Black", "Pending"));
                }
            } else {
                String outcome;
                if (result == MatchResult.DRAW) {
                    draws++;
                    outcome = "Draw";
                } else if ((white && result == MatchResult.WHITE_WIN)
                        || (black && result == MatchResult.BLACK_WIN)) {
                    wins++;
                    outcome = "Win";
                } else {
                    losses++;
                    outcome = "Loss";
                }
                past.add(new PlayerGame(game, opponent, white ? "White" : "Black", outcome));
            }
        }
        // IDs reflect tournament creation order, not a claim about game dates.
        past.sort(Comparator.comparingLong((PlayerGame entry) -> entry.game().tournament().id()).reversed()
                .thenComparing(Comparator.comparingInt((PlayerGame entry) -> entry.game().match().roundNumber()).reversed())
                .thenComparing(Comparator.comparingLong((PlayerGame entry) -> entry.game().match().id()).reversed()));
        upcoming.sort(Comparator.comparingLong((PlayerGame entry) -> entry.game().tournament().id()).reversed()
                .thenComparingInt(entry -> entry.game().match().roundNumber())
                .thenComparingLong(entry -> entry.game().match().id()));
        return Optional.of(new PlayerProfile(player, wins + draws + losses, wins, draws, losses, byes,
                past, upcoming));
    }

    // Match registration's Locale.ROOT identity rule, including non-ASCII usernames.
    private static String key(String username) { return username.strip().toLowerCase(Locale.ROOT); }

    public record Game(Tournament tournament, TournamentMatch match, Player white, Player black) {
        public boolean hasPgn() {
            return black != null && match.result() != null && match.result() != MatchResult.BYE
                    && !match.pgn().isBlank();
        }

        public String title() {
            return white.username() + " vs " + black.username() + " · " + tournament.name()
                    + (match.roundNumber() > 0 ? " · Round " + match.roundNumber() : "")
                    + " · " + match.result();
        }
    }

    public record PlayerGame(Game game, Player opponent, String color, String outcome) { }

    public record PlayerProfile(Player player, int played, int wins, int draws, int losses, int byes,
                                List<PlayerGame> pastResults, List<PlayerGame> upcomingGames) {
        public PlayerProfile {
            pastResults = List.copyOf(pastResults);
            upcomingGames = List.copyOf(upcomingGames);
        }
    }
}
