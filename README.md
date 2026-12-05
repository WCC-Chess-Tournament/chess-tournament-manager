# chess-tournament-manager

JavaFX desktop app for managing a chess tournament.

## Run locally

Install JDK 21 and set `JAVA_HOME` to its installation directory. From the
repository root, run:

```powershell
.\mvnw.cmd clean javafx:run
```

On macOS/Linux, use `./mvnw clean javafx:run`. Maven and dependencies are
downloaded on the first run.

## Register players

1. On the prototype login screen, enter any nonempty username and password and
   select the `ADMIN` development role.
2. Open **Player Registration** and enter the player's **Full name** and **Username**.
3. Select **Register player**. The saved player appears in the roster immediately.

Both fields are required. Leading and trailing whitespace is removed. Usernames
must be unique across the local roster, ignoring capitalization: `Alex`, `alex`,
and ` alex ` refer to the same username. Names may repeat when usernames differ.
Other characters, including internal spaces and non-ASCII characters, are accepted;
username comparison uses Java's locale-independent lowercase conversion.
On validation or save failure, entered values are retained. Select **Refresh** to
reload the roster or retry after a load error. The `PLAYER` role can view the
roster but cannot register players.

Registrations are stored in SQLite at `data/chess-tournament.db`, relative to the
working directory. Always launch from the repository root to reuse the same
database. Registrations survive logout and application restart. The data folder
is ignored by Git and is local to this computer; it is not shared through GitHub.

Registering a player creates a roster entry, not login credentials. Login remains
a development mock. Analysis and PGN export remain unfinished starter screens.

## Start and manage tournaments

Open **Tournament Control**, expand **Start a new tournament**, enter a name,
and select **Round Robin** or **Swiss**. Starting includes every currently
registered player (at least two) and freezes that tournament's roster and format.
Later registrations are available for future tournaments. Multiple tournaments
can be saved and reopened using the tournament selector.

### Round Robin

Every player plays every other player once. Games can be played in any order.
Choose or type a player's username, then choose an unplayed opponent. The screen
shows the assigned White and Black players. Select **1-0**, **0-1**, or
**1/2-1/2** and save the result. The opponent is removed from the unplayed list,
and the standings update immediately. Completed games remain in the table and
can be selected to correct their results. The tournament is complete when all
games have results.

### Swiss

Select the number of rounds before starting. Round 1 is generated immediately.
All real games in a round must have results before **Generate next round** is
enabled. The chosen round count is capped at the number of distinct opponents
(or the player count for an odd roster that includes a bye).

This is a simple club-style Swiss system, not an official FIDE pairing system:

- Pairing minimizes total score differences while avoiding previous opponents.
- Color balance is a secondary preference; username order provides stable tie
  handling when no rating or seeding information is available.
- An odd roster receives one automatic one-point bye per round. The lowest-score
  eligible player is preferred, provided the remaining players can all be paired.
  A player cannot receive a second bye in the same tournament.
- A complete matching is computed with JGraphT rather than greedily pairing the
  first available opponents. If the accumulated history makes a complete round
  impossible without rematches or repeated byes, the app reports that and leaves
  the tournament unchanged. The selected round count does not guarantee that
  every later round will remain feasible under these strict rules.
- Results can be corrected in the current round. Generating the next round locks
  earlier results, so pairings continue to reflect the scores used to generate
  them. The tournament completes when the final round is fully scored.

Scoring is **win 1, draw 0.5, loss 0, bye 1**. A bye is not counted as a played
game or a win. Players tied on points remain tied; username sorting is only for
display and does not decide a winner. Changing a saved result recalculates the
standings rather than adding the points a second time.

Only the `ADMIN` development role can start tournaments, generate rounds, or save
results. `PLAYER` can browse saved tournaments, pairings, and standings. Tournament
rosters, games, and results use the same local SQLite database as registration
and survive application restarts.

## Verify

```powershell
.\mvnw.cmd test
```

Tests use temporary databases and cover registration, tournament persistence,
Round Robin games and score corrections, and Swiss pairing and progression.
