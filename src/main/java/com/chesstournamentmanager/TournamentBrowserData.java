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

/**
 * Combines current registrations and frozen tournament rosters into a read-only
 * directory, game list and player histories. Reload to see newly saved results.
 */
public final class TournamentBrowserData {
    /** Snapshots ordered by descending tournament identifier. */
    private final List<TournamentSnapshot> tournaments;
    /** Searchable directory of current and historical players ordered by name. */
    private final List<Player> players;
    /** Pairings from all snapshots, each with the names used in that tournament. */
    private final List<Game> games;
    /** Preferred display identity for each normalized username. */
    private final Map<String, Player> identities;

    /**
     * Reads current registrations, then loads all tournament snapshots together.
     *
     * @param players source of current player names
     * @param tournaments source of historical rosters and matches
     * @return an independent browser view of the saved data
     * @throws SQLException if the roster or tournament data cannot be read
     */
    public static TournamentBrowserData load(PlayerRepository players, TournamentRepository tournaments)
            throws SQLException {
        return new TournamentBrowserData(players.findAll(), tournaments.findAllSnapshots());
    }

    /**
     * Builds the directory, preferring a current registration over a historical
     * name and otherwise the most recently created tournament's entry.
     *
     * @param registrations current player identities
     * @param snapshots saved events and their rosters
     * @throws NullPointerException if a game refers to a player absent from its tournament roster
     */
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

    /**
     * Lists saved events in creation order, newest first.
     *
     * @return immutable snapshots including completed tournaments
     */
    public List<TournamentSnapshot> tournaments() { return tournaments; }

    /**
     * Lists each known player once, including players without games.
     *
     * @return immutable directory ordered by full name and then username
     */
    public List<Player> players() { return players; }

    /**
     * Lists games eligible for PGN review or export across all events.
     *
     * @return each scored game with saved notation once, including games in ongoing events
     * @see Game#hasPgn()
     */
    public List<Game> recordedGames() {
        return games.stream().filter(Game::hasPgn).toList();
    }

    /**
     * Finds generated games awaiting a result, excluding byes and ungenerated Swiss rounds.
     *
     * @param tournamentId event to inspect
     * @return pending games ordered by round and match ID, empty for an unknown or completed event
     */
    public List<Game> pendingGames(long tournamentId) {
        return games.stream()
                .filter(game -> game.tournament().id() == tournamentId
                        && game.black() != null && game.match().result() == null)
                .sorted(Comparator.comparingInt((Game game) -> game.match().roundNumber())
                        .thenComparingLong(game -> game.match().id()))
                .toList();
    }

    /**
     * Aggregates one player's results across tournaments, from the player's perspective.
     * Recorded byes appear in the history and are counted separately from games played.
     *
     * @param username player identifier, normalized as for registration
     * @return the player's profile, or empty for a null or unknown username
     */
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

    /**
     * Applies the same identity rule as {@link PlayerRepository#register(String, String)}.
     *
     * @param username identifier from the current or historical roster
     * @return stripped username in locale-independent lowercase
     */
    private static String key(String username) { return username.strip().toLowerCase(Locale.ROOT); }

    /**
     * A pairing joined to the event and its original player identities.
     *
     * @param tournament event in which the pairing was created
     * @param match stored game or bye
     * @param white White or the bye recipient
     * @param black Black, or null for a bye
     */
    public record Game(Tournament tournament, TournamentMatch match, Player white, Player black) {
        /**
         * Checks availability of saved notation without attempting a board replay.
         *
         * @return true for a completed two-player game containing nonblank PGN
         */
        public boolean hasPgn() {
            return black != null && match.result() != null && match.result() != MatchResult.BYE
                    && !match.pgn().isBlank();
        }

        /**
         * Identifies a two-player game for the replay and notation windows.
         *
         * @return usernames in color order, event, any Swiss round and the result
         * @throws NullPointerException if invoked for a bye, which has no Black player
         */
        public String title() {
            return white.username() + " vs " + black.username() + " · " + tournament.name()
                    + (match.roundNumber() > 0 ? " · Round " + match.roundNumber() : "")
                    + " · " + match.result();
        }
    }

    /**
     * One pairing as shown on a particular player's profile.
     *
     * @param game shared game details
     * @param opponent the other player, or null for a bye
     * @param color the profiled player's side or a dash for a bye
     * @param outcome win, loss, draw, bye or pending status for the profiled player
     */
    public record PlayerGame(Game game, Player opponent, String color, String outcome) { }

    /**
     * A player's record across the saved events, grouped by newest tournament first.
     *
     * @param player preferred identity for the profile
     * @param played completed games against opponents
     * @param wins games the player won
     * @param draws games the player drew
     * @param losses games the player lost
     * @param byes automatic Swiss byes, excluded from the played count
     * @param pastResults outcomes and byes in descending round and match order within each event
     * @param upcomingGames unscored games in ascending round and match order within each event
     */
    public record PlayerProfile(Player player, int played, int wins, int draws, int losses, int byes,
                                List<PlayerGame> pastResults, List<PlayerGame> upcomingGames) {
        /**
         * Copies both game lists so callers cannot change the profile's history.
         *
         * @param player identity shown on the profile
         * @param played scored games excluding byes
         * @param wins victories against opponents
         * @param draws drawn games
         * @param losses defeats
         * @param byes awarded byes
         * @param pastResults completed games and byes
         * @param upcomingGames generated games awaiting results
         * @throws NullPointerException if either list is null or contains a null element
         */
        public PlayerProfile {
            pastResults = List.copyOf(pastResults);
            upcomingGames = List.copyOf(upcomingGames);
        }
    }
}
