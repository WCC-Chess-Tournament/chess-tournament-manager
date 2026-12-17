/**
 * Manages player registration, tournament pairings, results and recorded chess games.
 *
 * <h2>From registration to standings</h2>
 * {@link com.chesstournamentmanager.ChessTournamentApp} starts the JavaFX application.
 * {@link com.chesstournamentmanager.PlayerRepository} assigns each registration a unique
 * username. Starting a tournament copies the current roster into the event, so registering
 * another player later does not change the pairings or standings for an existing event.
 *
 * <p>{@link com.chesstournamentmanager.TournamentRepository} creates every Round Robin
 * pairing at the start. For Swiss events it asks
 * {@link com.chesstournamentmanager.SwissPairingService} for one round at a time, after
 * all games in the previous round have a result. Each write returns a fresh
 * {@link com.chesstournamentmanager.TournamentSnapshot}. Scores use integer half-points
 * internally. A win or bye earns two half-points and a draw earns one.
 *
 * <h2>Reviewing games</h2>
 * {@link com.chesstournamentmanager.TournamentBrowserData} combines tournament snapshots
 * for the scoreboard, pending games and player histories. A result is sufficient for
 * scoring. When a game also has Portable Game Notation (PGN),
 * {@link com.chesstournamentmanager.PgnGame} checks the notation and result marker,
 * {@link com.chesstournamentmanager.ChessReplay} reconstructs main-line board positions,
 * and {@link com.chesstournamentmanager.PgnExport} writes the saved notation to a file.
 * A record can still be exported if the board cannot replay it.
 *
 * <h2>Storage and sessions</h2>
 * Both repositories use the same local SQLite file. The development login selects
 * which screens are available. Player registration and login are separate operations.
 * The JavaFX views perform database work in background tasks and apply the returned
 * snapshots on the application thread.
 */
package com.chesstournamentmanager;
